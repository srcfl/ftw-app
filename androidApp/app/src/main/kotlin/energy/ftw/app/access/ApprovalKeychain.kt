package energy.ftw.app.access

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import energy.ftw.kit.access.AccessWords
import energy.ftw.kit.access.ApprovalCancelled
import energy.ftw.kit.access.ApprovalKeyLost
import energy.ftw.kit.access.ApprovalKeyNotKept
import energy.ftw.kit.access.ApprovalKeyring
import energy.ftw.kit.access.ApprovalLocked
import energy.ftw.kit.access.ApprovalSigner
import energy.ftw.kit.access.ApprovalSigningFailed
import energy.ftw.kit.access.ApprovalUnlock
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.shared.crypto.P256
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.hex
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.suspendCancellableCoroutine
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * This phone's approval keys (docs/agents.md in srcfl/ftw, The approval
 * signature), the twin of the iPhone's `ApprovalKeychain`: one P-256 key
 * per home in the Android Keystore, in StrongBox when the phone has one
 * and in the TEE otherwise. The private half never leaves it; the secure
 * store keeps the key's alias under the home, as the Keychain keeps the
 * enclave's handle.
 *
 * Each key asks for a strong biometric on every use and is void once a
 * fingerprint or face is enrolled (`setInvalidatedByBiometricEnrollment`,
 * the iPhone's `biometryCurrentSet`). Every signature shows one
 * `BiometricPrompt` with a `CryptoObject` over that signature alone. The
 * iPhone's one Face ID covers every signature of an approval; on Android
 * an approval that signs twice, as a first grant that also registers the
 * key does, asks twice.
 *
 * A replacement waits in a second slot until the box is known to hold it,
 * so neither key is stranded by an answer that never came. A key made in
 * an approval and never kept is deleted when the approval ends.
 *
 * What an error means for the owner, as on iPhone: only a key the system
 * no longer accepts is a lost key ([ApprovalKeyLost]); a closed sheet is
 * [ApprovalCancelled], a lockout [ApprovalLocked], no strong biometric
 * [BiometricMissing], and anything else [ApprovalSigningFailed].
 *
 * Use it from the main thread.
 */
class ApprovalKeychain internal constructor(
    private val store: SecureStore,
    private val keys: Keys,
    private val sheet: Sheet,
) : ApprovalKeyring {
    constructor(context: Context, store: SecureStore, activity: () -> Activity?) :
        this(store, AndroidKeys(context), BiometricSheet(activity))

    /** The Keystore, as the keychain uses it. */
    internal interface Keys {
        /** Why this phone cannot approve, or null when it can. */
        fun missing(): Exception?

        /** A new key under [alias]; its public half, SEC1 uncompressed. */
        fun make(alias: String): ByteArray

        /** The public half of the key under [alias], or null when there is none. */
        fun publicKey(alias: String): ByteArray?

        /** A signature started with the key under [alias]; a void key throws here. */
        fun startSigning(alias: String): Signature

        fun delete(alias: String)

        /** Every alias the Keystore holds for this app. */
        fun aliases(): List<String>
    }

    /** The system's sheet, over one signature. Returns once the person has said yes. */
    internal fun interface Sheet {
        suspend fun authorize(signature: Signature, reason: String)
    }

    override suspend fun unlock(home: String, reason: String): ApprovalUnlock {
        keys.missing()?.let { throw it }
        return Unlock(home, reason)
    }

    /**
     * Each home's keys carry the home in their alias, so they go from the
     * Keystore even when the store cannot say which alias it kept: a store
     * that cannot answer leaves no key behind. Its entries are removed all
     * the same, as on iPhone.
     */
    override fun forget(home: String) {
        for (account in listOf(account(home), pendingAccount(home))) {
            val alias = try {
                store.read(account)?.decodeToString()
            } catch (_: SecureStoreUnavailable) {
                null
            }
            if (alias != null) runCatching { keys.delete(alias) }
            store.remove(account)
        }
        val prefix = homePrefix(home)
        runCatching { keys.aliases().filter { it.startsWith(prefix) }.forEach { runCatching { keys.delete(it) } } }
    }

    private inner class Unlock(private val home: String, private val reason: String) : ApprovalUnlock {
        private var ended = false

        /** Keys made in this approval and not kept, which go when it ends. */
        private val loose = mutableSetOf<String>()

        override fun existing(): ApprovalSigner? = signer(account(home))

        override fun pending(): ApprovalSigner? = signer(pendingAccount(home))

        private fun signer(account: String): ApprovalSigner? {
            val alias = store.read(account)?.decodeToString() ?: return null
            val publicKey = try {
                keys.publicKey(alias)
            } catch (e: Exception) {
                throw meaning(e)
            } ?: throw ApprovalKeyLost() // The handle outlived its key, as errSecItemNotFound.
            // A key a new enrolment voided refuses to start, before any sheet.
            try {
                keys.startSigning(alias)
            } catch (e: Exception) {
                throw meaning(e)
            }
            return KeystoreSigner(alias, publicKey)
        }

        override fun make(): ApprovalSigner {
            val alias = homePrefix(home) + randomBytes(12).hex
            val publicKey = try {
                keys.make(alias)
            } catch (e: Exception) {
                throw meaning(e)
            }
            loose += alias
            return KeystoreSigner(alias, publicKey)
        }

        override fun keep(signer: ApprovalSigner) = put(account(home), signer)

        override fun keepPending(signer: ApprovalSigner) = put(pendingAccount(home), signer)

        private fun put(account: String, signer: ApprovalSigner) {
            val alias = (signer as? KeystoreSigner)?.alias ?: throw ApprovalKeyNotKept()
            val before = store.read(account)?.decodeToString()
            store.write(account, alias.encodeToByteArray())
            loose -= alias
            if (before != null && before != alias) runCatching { keys.delete(before) }
        }

        override fun promote() {
            val next = store.read(pendingAccount(home)) ?: return
            val before = store.read(account(home))?.decodeToString()
            store.write(account(home), next)
            store.remove(pendingAccount(home))
            if (before != null && before != next.decodeToString()) runCatching { keys.delete(before) }
        }

        override fun dropPending() {
            val alias = store.get(pendingAccount(home))?.decodeToString()
            store.remove(pendingAccount(home))
            if (alias != null) runCatching { keys.delete(alias) }
        }

        override fun end() {
            ended = true
            for (alias in loose) runCatching { keys.delete(alias) }
            loose.clear()
        }

        /** A Keystore key, signing under a sheet of its own. */
        private inner class KeystoreSigner(val alias: String, publicKey: ByteArray) : ApprovalSigner {
            private val point = publicKey.copyOf()

            override val publicKey: ByteArray get() = point.copyOf()

            override suspend fun sign(message: ByteArray): ByteArray {
                // The approval is over: nothing more may be signed through it.
                if (ended) throw ApprovalSigningFailed()
                val signature = try {
                    keys.startSigning(alias)
                } catch (e: Exception) {
                    throw meaning(e)
                }
                sheet.authorize(signature, reason)
                return try {
                    signature.update(message)
                    P256.derToRaw(signature.sign())
                } catch (e: Exception) {
                    throw meaning(e)
                }
            }

            override fun toString(): String = "KeystoreSigner($alias)"
        }
    }

    companion object {
        /** The store's names, as the iPhone's Keychain accounts. */
        fun account(home: String): String = "approval-$home"

        fun pendingAccount(home: String): String = "approval-next-$home"

        internal const val ALIAS_PREFIX = "ftw-approval-"

        /** Where a home's aliases start: the prefix and 16 hex of the home's SHA-256, then a dash. */
        internal fun homePrefix(home: String): String = ALIAS_PREFIX + Primitives.sha256(home.encodeToByteArray()).hex.take(16) + "-"

        /**
         * A key made in StrongBox when the phone has one, and in the TEE when
         * StrongBox will not take it: it says so with
         * `StrongBoxUnavailableException`, and some phones with a plain
         * `ProviderException`.
         */
        internal fun <T> strongBoxOrTee(strongBox: Boolean, make: (strongBox: Boolean) -> T): T {
            if (!strongBox) return make(false)
            return try {
                make(true)
            } catch (_: StrongBoxUnavailableException) {
                make(false)
            } catch (_: ProviderException) {
                make(false)
            }
        }

        /** What an error from the sheet or the Keystore means for the owner. */
        internal fun meaning(e: Exception): Exception = when (e) {
            is ApprovalCancelled, is ApprovalLocked, is ApprovalKeyLost, is ApprovalSigningFailed, is ApprovalKeyNotKept, is BiometricMissing -> e
            is SecureStoreUnavailable -> e
            // A new enrolment voided the key, or the Keystore no longer has it.
            is KeyPermanentlyInvalidatedException, is UnrecoverableKeyException -> ApprovalKeyLost()
            else -> ApprovalSigningFailed()
        }

        /** What `BiometricPrompt`'s error means, as `LAError` maps on iPhone. */
        internal fun sheetError(code: Int): Exception = when (code) {
            // The sheet's own Cancel button reaches its listener, not here.
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED -> ApprovalCancelled()
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT, BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT -> ApprovalLocked()
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS, BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE, BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL,
            BiometricPrompt.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            -> BiometricMissing()
            else -> ApprovalSigningFailed()
        }

        /** SEC1 uncompressed: 0x04, then x and y in 32 bytes each. */
        internal fun sec1(key: ECPublicKey): ByteArray = byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)

        private fun fixed(v: BigInteger): ByteArray {
            val b = v.toByteArray()
            return when {
                b.size == 32 -> b
                b.size == 33 && b[0] == 0.toByte() -> b.copyOfRange(1, 33)
                b.size < 32 -> ByteArray(32 - b.size) + b
                else -> throw ApprovalSigningFailed()
            }
        }
    }
}

/**
 * Approving from this phone needs a strong biometric set up: the twin of
 * the iPhone's `FaceIDMissing`.
 */
class BiometricMissing : Exception("no strong biometric"), HelpfulError {
    override val help: String
        get() = AccessWords.format("Set up %@ on this phone to approve from it, or approve on your box's page.", AccessWords.biometry)

    override fun equals(other: Any?): Boolean = other is BiometricMissing

    override fun hashCode(): Int = 6
}

/** The Android Keystore behind [ApprovalKeychain]. */
private class AndroidKeys(private val context: Context) : ApprovalKeychain.Keys {
    private val keystore: KeyStore by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    override fun missing(): Exception? {
        val manager = context.getSystemService(BiometricManager::class.java) ?: return BiometricMissing()
        return when (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> null
            else -> BiometricMissing()
        }
    }

    override fun make(alias: String): ByteArray {
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val pair = ApprovalKeychain.strongBoxOrTee(strongBox) { generate(alias, it) }
        return ApprovalKeychain.sec1(pair.public as ECPublicKey)
    }

    private fun generate(alias: String, strongBox: Boolean) = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
        initialize(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true)
                // Every use: one biometric per signature, never a window of time.
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .setIsStrongBoxBacked(strongBox)
                .build(),
        )
        generateKeyPair()
    }

    override fun publicKey(alias: String): ByteArray? {
        val certificate = keystore.getCertificate(alias) ?: return null
        return ApprovalKeychain.sec1(certificate.publicKey as ECPublicKey)
    }

    override fun startSigning(alias: String): Signature {
        val key = keystore.getKey(alias, null) as? PrivateKey ?: throw UnrecoverableKeyException("no key under $alias")
        return Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
    }

    override fun delete(alias: String) {
        keystore.deleteEntry(alias)
    }

    override fun aliases(): List<String> = keystore.aliases().toList()

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
    }
}

/** The system's biometric sheet, strong biometrics only, over one signature. */
private class BiometricSheet(private val activity: () -> Activity?) : ApprovalKeychain.Sheet {
    override suspend fun authorize(signature: Signature, reason: String) {
        val screen = activity() ?: throw ApprovalSigningFailed()
        val executor = screen.mainExecutor
        suspendCancellableCoroutine { done ->
            val cancel = CancellationSignal()
            val answer = SheetAnswer { error -> if (error == null) done.resume(Unit) else done.resumeWithException(error) }
            done.invokeOnCancellation { cancel.cancel() }
            val prompt = BiometricPrompt.Builder(screen)
                .setTitle(reason)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton(AccessWords.text("Cancel"), executor) { _, _ -> answer.cancelled() }
                // A face needs no second tap, as Face ID needs none.
                .setConfirmationRequired(false)
                .build()
            prompt.authenticate(
                BiometricPrompt.CryptoObject(signature),
                cancel,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer.succeeded()

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = answer.error(errorCode)

                    // A finger not recognised: the sheet stays up for another try.
                },
            )
        }
    }
}

/**
 * What the sheet said, once: its Cancel button, a success and an error
 * can all arrive, and only the first answers the signature. Null is a
 * yes.
 */
internal class SheetAnswer(private val answer: (Exception?) -> Unit) {
    private var answered = false

    fun succeeded() = finish(null)

    fun error(code: Int) = finish(ApprovalKeychain.sheetError(code))

    /** The sheet's own Cancel button, which reaches its listener and not the callback. */
    fun cancelled() = finish(ApprovalCancelled())

    private fun finish(error: Exception?) {
        if (answered) return
        answered = true
        answer(error)
    }
}
