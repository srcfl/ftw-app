package energy.ftw.app.platform

import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.SecurityError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import energy.ftw.kit.identity.PasskeyCancelled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * What a ceremony comes to, as on iPhone: a closed sheet is a cancel, and
 * everything else stays a failure the vault answers with the local key.
 */
class PasskeysTest {
    @Test
    fun aClosedSheetIsACancelAndNothingElseIs() {
        assertTrue(Passkeys.meaning("create", CreateCredentialCancellationException()) is PasskeyCancelled)
        assertTrue(Passkeys.meaning("get", GetCredentialCancellationException()) is PasskeyCancelled)
        // No provider, no passkey, and an RP that does not vouch for this app
        // (no assetlinks.json yet) are failures, never a cancel.
        for (e in listOf(
            CreateCredentialNoCreateOptionException(),
            CreateCredentialProviderConfigurationException(),
            NoCredentialException(),
            CreatePublicKeyCredentialDomException(SecurityError(), "RP ID cannot be validated"),
        )) {
            assertSame(e, Passkeys.meaning("x", e))
        }
    }

    /** A second ask while a sheet is up calls the first off: its caller hears a cancel, the second goes on. */
    @Test
    fun aSecondAskCancelsTheFirst() = runTest {
        val sheets = Passkeys.OneSheet()
        val firstUp = CompletableDeferred<Unit>()
        val first = async {
            runCatching {
                sheets.run({ it }) {
                    firstUp.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        firstUp.await()
        val second = async { sheets.run({ it }) { "second" } }
        assertEquals("second", second.await())
        assertTrue(first.await().exceptionOrNull() is PasskeyCancelled, "${first.await()}")
    }

    /** A caller that goes away is a cancelled coroutine, not a person who closed the sheet. */
    @Test
    fun aCallerThatGoesAwayIsNotACancelledSheet() = runTest {
        val sheets = Passkeys.OneSheet()
        var thrown: Throwable? = null
        val job = launch {
            try {
                sheets.run({ it }) { awaitCancellation() }
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        testScheduler.runCurrent()
        job.cancelAndJoin()
        assertTrue(thrown is CancellationException && thrown !is PasskeyCancelled, "$thrown")
        // A failure goes through the meaning given, and the next ask runs.
        val failed = runCatching { sheets.run({ IllegalStateException("meant", it) }) { throw NoCredentialException() } }
        assertEquals("meant", failed.exceptionOrNull()?.message)
        assertEquals(1, sheets.run({ it }) { 1 })
    }
}
