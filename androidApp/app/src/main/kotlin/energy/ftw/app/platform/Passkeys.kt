package energy.ftw.app.platform

import android.app.Activity
import android.util.Log
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import energy.ftw.kit.identity.PasskeyAuthenticator
import energy.ftw.kit.identity.PasskeyCancelled
import energy.ftw.kit.identity.PasskeyOutcome
import energy.ftw.kit.identity.WebAuthn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

/**
 * The passkey ceremony, with PRF, against the web app's relying party,
 * through Credential Manager: the twin of the iPhone's `Passkeys`. The same
 * passkey and the same salt give the same PRF output on the web, the
 * iPhone and here, which is what lets one passkey open a home in every
 * app. `:kit`'s [WebAuthn] writes the request and reads the answer; this
 * only hands them over.
 *
 * Android 13 reaches Google Password Manager through Play services
 * (`credentials-play-services-auth`); newer Android asks the platform. A
 * provider checks that `app.ftw.energy` vouches for this app in
 * `/.well-known/assetlinks.json` before it makes a passkey.
 *
 * What a ceremony comes to, as on iPhone: a closed sheet is
 * [PasskeyCancelled]; anything else, no provider and a refused RP among
 * it, is a failure, which the vault answers with the local key at
 * enrolment and the local copy at unlock; a passkey with no PRF output is
 * an outcome without one, which does the same. Each failure is logged
 * under [TAG] with its type, so a refusal on a device can be read.
 *
 * [activity] is the screen the sheet rises over. Use it from the main
 * thread.
 */
class Passkeys(private val activity: () -> Activity?) : PasskeyAuthenticator {
    private val sheets = OneSheet()

    override val isAvailable: Boolean get() = true

    override suspend fun register(label: String, userHandle: ByteArray, excludeCredentialIDs: List<String>): PasskeyOutcome {
        val request = CreatePublicKeyCredentialRequest(WebAuthn.registration(label, userHandle, excludeCredentialIDs))
        val answer = perform("create") { CredentialManager.create(it).createCredential(it, request) }
        val created = answer as? CreatePublicKeyCredentialResponse ?: throw UnexpectedCredential(answer.type)
        return WebAuthn.registered(created.registrationResponseJson)
    }

    override suspend fun assert(credentialIDs: List<String>): PasskeyOutcome {
        val request = GetCredentialRequest(listOf(GetPublicKeyCredentialOption(WebAuthn.assertion(credentialIDs))))
        val answer = perform("get") { CredentialManager.create(it).getCredential(it, request) }
        val credential = answer.credential as? PublicKeyCredential ?: throw UnexpectedCredential(answer.credential.type)
        return WebAuthn.asserted(credential.authenticationResponseJson)
    }

    private suspend fun <T> perform(what: String, ceremony: suspend (Activity) -> T): T {
        val screen = activity() ?: throw NoScreen()
        return sheets.run({ meaning(what, it) }) { ceremony(screen) }
    }

    /**
     * One sheet at a time: a second ask while one is up is the same ask,
     * so the first is called off and its caller hears it was cancelled, as
     * the iPhone's `perform` cancels the pending controller. Use it from
     * the main thread.
     */
    internal class OneSheet {
        private var pending: Deferred<*>? = null

        /** [ceremony], with any failure but a cancel passed through [meaning]. */
        suspend fun <T> run(meaning: (Exception) -> Exception, ceremony: suspend () -> T): T {
            pending?.cancel()
            return supervisorScope {
                val mine = async { ceremony() }
                pending = mine
                try {
                    mine.await()
                } catch (e: CancellationException) {
                    // Called off by the next ask, not by our own caller.
                    if (mine.isCancelled && pending !== mine) throw PasskeyCancelled()
                    throw e
                } catch (e: Exception) {
                    throw meaning(e)
                } finally {
                    if (pending === mine) pending = null
                }
            }
        }
    }

    /** The platform answered with a credential of a kind this app never asked for. */
    class UnexpectedCredential(type: String) : Exception("unexpected credential: $type")

    /** No screen to show the sheet over; a ceremony starts from a button on one. */
    class NoScreen : Exception("passkey ceremony with no activity")

    companion object {
        const val TAG: String = "FTWPasskeys"

        /**
         * A closed sheet is an answer, not a fault, and gets its own type;
         * everything else stays itself, logged once with what Credential
         * Manager called it.
         */
        internal fun meaning(what: String, e: Exception): Exception = when (e) {
            is CreateCredentialCancellationException, is GetCredentialCancellationException -> PasskeyCancelled()
            // No passkey for the RP on this phone: the vault opens with its
            // local copy, as on iPhone. Nothing to log; it is expected.
            is NoCredentialException -> e
            else -> {
                val type = (e as? CreateCredentialException)?.type ?: (e as? GetCredentialException)?.type
                runCatching { Log.w(TAG, "$what refused: ${e.javaClass.simpleName} type=$type message=${e.message}") }
                e
            }
        }
    }
}
