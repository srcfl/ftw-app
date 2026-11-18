package energy.ftw.kit.identity

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.kit.store.writeJson
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.base64Encode
import energy.ftw.kit.support.data
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.parseJson
import energy.ftw.kit.support.string
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.concat
import energy.ftw.wire.support.randomBytes
import energy.ftw.wire.support.wipe
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.cancellation.CancellationException

/**
 * The device key and the copies that unlock it.
 *
 *     device key    X25519 static for Noise, stored AES-GCM wrapped once per
 *                   credential.
 *     wrapping key  from passkey PRF, at enrollment and before privileged
 *                   acts. Never stored.
 *     local key     random, in the secure store, no prompt in front of it. It
 *                   is what lets reading the house cost no biometric prompt.
 *
 * The local copy is the cache key's claim and no more: it resists an
 * offline read of the disk, not someone holding the unlocked phone, who can
 * simply open the app and look. PRF still guards enrollment and the writes
 * that need a step-up.
 *
 * The sealed plaintext is PKCS#8, the same bytes the web app seals, so a
 * record either one writes opens in the other given the same passkey.
 * Use it from one thread, the main one in the app.
 *
 * A store that cannot answer, such as a Keystore key not yet unlocked or
 * invalidated, never reads as an empty vault: everything that reads the
 * record throws [SecureStoreUnavailable] then, and a record that is there
 * but does not read throws [VaultError] (`E_VAULT_UNREADABLE`). A new
 * device key is made only when the store says there is none, so the key a
 * box trusts is never written over. Everything a box holds this phone to is
 * written with [SecureStore.write], so a write the store did not keep
 * throws [SecureStoreUnavailable] rather than passing for done.
 */
public class Vault(private val store: SecureStore) {
    /** An error with a sentence for the person holding the phone. */
    public class VaultError(public val code: String, message: String, override val help: String) : Exception(message), HelpfulError {
        override val message: String get() = super.message ?: ""

        override fun equals(other: Any?): Boolean = other is VaultError && code == other.code && message == other.message && help == other.help

        override fun hashCode(): Int = listOf(code, message, help).hashCode()
    }

    private class Copy(val credentialId: String, val source: WrappingSource, val iv: ByteArray, val ct: ByteArray) {
        val json: JsonElement
            get() = buildJsonObject {
                put("credentialId", credentialId)
                put("source", source.rawValue)
                put("iv", base64Encode(iv))
                put("ct", base64Encode(ct))
            }
    }

    private class Record(val publicKey: ByteArray, val copies: List<Copy>) {
        val json: JsonElement
            get() = buildJsonObject {
                put("publicKey", base64Encode(publicKey))
                put("copies", buildJsonArray { copies.forEach { add(it.json) } })
            }

        companion object {
            /** The record, or null for one JSONDecoder would refuse. */
            fun decode(e: JsonElement?): Record? {
                val m = e as? JsonObject ?: return null
                return try {
                    val copies = (m.optArray("copies") ?: throw JsonShape("copies is missing")).map { c ->
                        val o = c as? JsonObject ?: throw JsonShape("a copy is not an object")
                        Copy(
                            o.string("credentialId"),
                            WrappingSource.of(o.string("source")) ?: throw JsonShape("source is not known"),
                            o.data("iv"),
                            o.data("ct"),
                        )
                    }
                    Record(m.data("publicKey"), copies)
                } catch (_: JsonShape) {
                    null
                }
            }
        }
    }

    // Reads that never prompt. Each throws SecureStoreUnavailable when the
    // store cannot answer, and VaultError when the record does not read.

    public val isEnrolled: Boolean get() = record != null

    public val devicePublic: ByteArray? get() = record?.publicKey

    /**
     * The name this phone answers to on the box's list of paired phones,
     * worked out locally so it is here exactly when the box is not.
     */
    public val deviceIDOnBox: String? get() = devicePublic?.let { Base64url.encode(it).take(BOX_DEVICE_ID_CHARS) }

    public val credentialIDs: List<String> get() = record?.copies?.map { it.credentialId } ?: emptyList()

    /** Only the copies a passkey stands behind. The local copy is not one. */
    public val passkeyCredentialIDs: List<String>
        get() = record?.copies?.filter { it.source == WrappingSource.PRF }?.map { it.credentialId } ?: emptyList()

    // The device key

    /**
     * The device key, created on first use. It is this phone's identity, so
     * pairing a second box reuses it rather than orphaning the first.
     * Throws [VaultError], and [SecureStoreUnavailable] when the store
     * cannot answer or did not keep a new key.
     */
    public fun deviceKey(wrapping: WrappingKey): Primitives.KeyPair {
        val record = record ?: return create(wrapping)
        val copy = record.copies.firstOrNull { it.credentialId == wrapping.credentialID } ?: throw noCopy(wrapping.credentialID)
        val pkcs8 = unseal(wrapping.key, copy)
        try {
            return Primitives.keyPairFromSecret(pkcs8.copyOfRange(maxOf(0, pkcs8.size - 32), pkcs8.size))
        } finally {
            wipe(pkcs8)
        }
    }

    /**
     * The raw scalar, for the one caller allowed to copy it off this device:
     * the sealed recovery copy. The caller wipes what it gets.
     */
    public fun exportDeviceSecret(wrapping: WrappingKey): ByteArray {
        val record = record ?: throw emptyVault()
        val copy = record.copies.firstOrNull { it.credentialId == wrapping.credentialID } ?: throw noCopy(wrapping.credentialID)
        val pkcs8 = unseal(wrapping.key, copy)
        try {
            return pkcs8.copyOfRange(maxOf(0, pkcs8.size - 32), pkcs8.size)
        } finally {
            wipe(pkcs8)
        }
    }

    /**
     * Put back a device key from a sealed copy: the Noise static the box
     * already trusts, which is why no pairing code is needed. Refuses to sit
     * on top of a different identity.
     */
    public fun restoreDeviceKey(wrapping: WrappingKey, scalar: ByteArray): Primitives.KeyPair {
        val pair = Primitives.keyPairFromSecret(scalar)
        val existing = record
        if (existing != null && !existing.publicKey.contentEquals(pair.publicKey)) {
            throw VaultError(
                "E_VAULT_OTHER_KEY", "a different device key is already stored",
                AppWords.text("This phone is already set up for a home. Sign out of it first."),
            )
        }
        val pkcs8 = concat(PKCS8_PREFIX, scalar)
        try {
            val copies = (existing?.copies ?: emptyList()).filter { it.credentialId != wrapping.credentialID } + seal(wrapping, pkcs8)
            write(Record(pair.publicKey, copies))
        } finally {
            wipe(pkcs8)
        }
        return pair
    }

    /**
     * Wrap the device key under another credential. [current] must already
     * open it: prove you can unlock before you widen access.
     */
    public fun addCredential(current: WrappingKey, next: WrappingKey) {
        val record = record ?: throw emptyVault()
        val copy = record.copies.firstOrNull { it.credentialId == current.credentialID } ?: throw noCopy(current.credentialID)
        val pkcs8 = unseal(current.key, copy)
        try {
            val copies = record.copies.filter { it.credentialId != next.credentialID } + seal(next, pkcs8)
            write(Record(record.publicKey, copies))
        } finally {
            wipe(pkcs8)
        }
    }

    /** Refuses the last copy, which would strand the device key for good. */
    public fun removeCredential(credentialID: String) {
        val record = record ?: throw emptyVault()
        val copies = record.copies.filter { it.credentialId != credentialID }
        if (copies.size == record.copies.size) return
        if (copies.isEmpty()) {
            throw VaultError(
                "E_VAULT_LAST_COPY", "refusing to remove the only wrapped copy",
                AppWords.text("That is the only passkey that can unlock this device. Add another one first."),
            )
        }
        write(Record(record.publicKey, copies))
    }

    /**
     * Forget this device's identity. Callers leaving a home clear the sites
     * and the cached readings as well (`AppModel.leave` on iPhone).
     */
    public fun reset() {
        store.remove(VAULT_KEY)
        store.remove(LOCAL_WRAP_KEY)
        store.remove(USER_HANDLE_KEY)
    }

    // Wrapping keys

    /**
     * The local key: random, in the secure store, no ceremony in front of
     * it. Made only when the store says there is none; one it cannot read,
     * as before the first unlock, throws rather than being replaced.
     */
    public fun localWrappingKey(): WrappingKey {
        val existing = store.read(LOCAL_WRAP_KEY)
        if (existing != null && existing.size == 32) return WrappingKey(LOCAL_CREDENTIAL_ID, WrappingSource.LOCAL, existing)
        val key = randomBytes(32)
        store.write(LOCAL_WRAP_KEY, key)
        return WrappingKey(LOCAL_CREDENTIAL_ID, WrappingSource.LOCAL, key)
    }

    /**
     * The key for connecting, without a prompt, or null when only passkey
     * copies exist. Reading your own house is not a privilege.
     */
    public fun silentWrappingKey(): WrappingKey? {
        val record = record ?: throw emptyVault()
        return if (record.copies.any { it.credentialId == LOCAL_CREDENTIAL_ID }) localWrappingKey() else null
    }

    /** Add the local copy, so the next start never prompts. */
    public fun ensureLocalCopy(current: WrappingKey) {
        val record = record ?: throw emptyVault()
        if (record.copies.any { it.credentialId == LOCAL_CREDENTIAL_ID }) return
        addCredential(current, localWrappingKey())
    }

    /**
     * A key for a device enrolling now: one prompt, no questions. Where PRF
     * is missing this still returns a key, the local one, and `source` says
     * so. A decline is rethrown as [PasskeyCancelled]; any other platform
     * failure falls back.
     */
    public suspend fun enrollWrappingKey(passkeys: PasskeyAuthenticator?, label: String = Origin.RP_NAME): WrappingKey {
        if (passkeys == null || !passkeys.isAvailable) return localWrappingKey()
        try {
            val outcome = passkeys.register(label, userHandle(), credentialIDs)
            outcome.prfOutput?.let { return PRF.wrappingKey(outcome.credentialID, it) }
            // Some platforms register the passkey and only evaluate PRF on an
            // assertion. One more prompt now, while the person is looking,
            // beats a vault nothing can open later.
            if (!outcome.prfEnabled) return localWrappingKey()
            val asserted = passkeys.assert(listOf(outcome.credentialID))
            asserted.prfOutput?.let { return PRF.wrappingKey(asserted.credentialID, it) }
            return localWrappingKey()
        } catch (e: PasskeyCancelled) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return localWrappingKey()
        }
    }

    /**
     * The key for a device already enrolled: one prompt, or the local copy
     * when no passkey can answer.
     */
    public suspend fun unlockWrappingKey(passkeys: PasskeyAuthenticator?): WrappingKey {
        val record = record ?: throw emptyVault()
        val ids = passkeyCredentialIDs
        if (ids.isNotEmpty() && passkeys != null && passkeys.isAvailable) {
            try {
                val outcome = passkeys.assert(ids)
                outcome.prfOutput?.let { return PRF.wrappingKey(outcome.credentialID, it) }
            } catch (e: PasskeyCancelled) {
                // A decline stays a decline. "Set this device up again" would
                // tell someone who tapped cancel to throw away a working phone.
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Falls back to the local copy below.
            }
        }
        if (record.copies.any { it.credentialId == LOCAL_CREDENTIAL_ID }) return localWrappingKey()
        throw locked()
    }

    /**
     * Proving, right now, that the person holding the phone is its owner.
     *
     * The box cannot verify a ceremony happened; `stepUp: true` is this
     * app's word. What it stops is a phone left unlocked on a table being
     * used to reconfigure a house, because this app will not say `true`
     * without the ceremony below running. It never falls back to the local key.
     */
    public suspend fun stepUp(passkeys: PasskeyAuthenticator?): StepUpOutcome {
        if (passkeys == null || !passkeys.isAvailable) return StepUpOutcome.UNAVAILABLE
        val ids = passkeyCredentialIDs
        if (ids.isEmpty()) return StepUpOutcome.UNAVAILABLE
        return try {
            // The ceremony is what is asked for, not its PRF output: reaching
            // the next line without throwing is what says it ran.
            passkeys.assert(ids)
            StepUpOutcome.DONE
        } catch (_: PasskeyCancelled) {
            StepUpOutcome.DECLINED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            StepUpOutcome.UNAVAILABLE
        }
    }

    // Private

    /**
     * The record, null only when the store says there is none. Swift reads
     * it with `get`, where a store that cannot answer looks empty; here that
     * throws [SecureStoreUnavailable]. A record that is there but does not
     * decode is not absence either: it throws, and only [reset] clears it.
     */
    private val record: Record?
        get() {
            val bytes = store.read(VAULT_KEY) ?: return null
            return Record.decode(parseJson(bytes)) ?: throw unreadable()
        }

    private fun write(record: Record) {
        store.writeJson(VAULT_KEY, record.json)
    }

    internal fun userHandle(): ByteArray {
        store.read(USER_HANDLE_KEY)?.let { return it }
        // Stable per install, so a second passkey replaces the first in the
        // platform's list instead of stacking up identical entries.
        val handle = randomBytes(16)
        store.write(USER_HANDLE_KEY, handle)
        return handle
    }

    private fun create(wrapping: WrappingKey): Primitives.KeyPair {
        val pair = Primitives.generateKeyPair()
        val pkcs8 = concat(PKCS8_PREFIX, pair.secretKey)
        try {
            write(Record(pair.publicKey, listOf(seal(wrapping, pkcs8))))
        } finally {
            wipe(pkcs8)
        }
        return pair
    }

    private fun seal(wrapping: WrappingKey, plain: ByteArray): Copy {
        val iv = randomBytes(12)
        val ct = Primitives.aesGcmSeal(wrapping.key, iv, ByteArray(0), plain)
        return Copy(wrapping.credentialID, wrapping.source, iv, ct)
    }

    private fun unseal(key: ByteArray, copy: Copy): ByteArray = try {
        Primitives.aesGcmOpen(key, copy.iv, ByteArray(0), copy.ct)
    } catch (_: Primitives.CryptoException) {
        throw locked()
    }

    private fun locked(): VaultError = VaultError("E_VAULT_LOCKED", "no wrapping key opens the stored copy", AppWords.text(LOCKED_HELP))

    private fun noCopy(credentialID: String): VaultError = VaultError(
        "E_VAULT_NO_COPY", "no wrapped copy for credential $credentialID",
        AppWords.text("This passkey has not been given access yet. Unlock with the one you set up first."),
    )

    private fun unreadable(): VaultError = VaultError(
        "E_VAULT_UNREADABLE", "the stored device key does not decode",
        AppWords.text(UNREADABLE_HELP),
    )

    private fun emptyVault(): VaultError = VaultError(
        "E_VAULT_EMPTY", "no device key has been created",
        AppWords.text("Open your box's local dashboard, then Settings → FTW app → Show pairing code, and scan the QR."),
    )

    public companion object {
        public const val LOCAL_CREDENTIAL_ID: String = "local"

        /** The box names a phone by this many characters of its key. */
        public const val BOX_DEVICE_ID_CHARS: Int = 8

        internal const val VAULT_KEY = "device-key"
        internal const val LOCAL_WRAP_KEY = "local-wrap-key"
        internal const val USER_HANDLE_KEY = "user-handle"

        /** DER header of a PKCS#8 X25519 private key; the scalar is the last 32 bytes. */
        internal val PKCS8_PREFIX: ByteArray = bytesFromHex("302e020100300506032b656e04220420")

        /**
         * What to do when no key opens the stored copy. The shell says the
         * same when a connect fails for a reason it cannot name.
         */
        internal const val LOCKED_HELP =
            "This device can no longer unlock its key. Open your box's local dashboard, then Settings → FTW app → Show pairing code, and scan a new QR."

        /**
         * What to do when the stored key no longer reads: Settings' Remove
         * this phone, then a new pairing (the iPhone's words since
         * srcfl/ftw-app#190).
         */
        internal const val UNREADABLE_HELP = "This phone can no longer read its key. Choose Remove this phone, then pair it again."
    }
}

/** What a step-up came to. */
public enum class StepUpOutcome {
    DONE,
    DECLINED,
    UNAVAILABLE,
    ;

    /** The sentence for the person holding the phone, or null when it worked. */
    public val help: String?
        get() = when (this) {
            DONE -> null
            DECLINED -> "That needs your face or fingerprint. Try again when you are ready."
            UNAVAILABLE -> "This phone cannot confirm it is yours. Changes have to be made on your box."
        }
}
