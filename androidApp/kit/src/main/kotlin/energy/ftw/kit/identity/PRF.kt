package energy.ftw.kit.identity

import energy.ftw.wire.crypto.Primitives

/**
 * The passkey as a key derivation function.
 *
 * There is no account and nothing verifies an assertion. The credential
 * exists because the PRF extension hands back a secret only after the user
 * verifies, and that secret is turned into keys here, the same way the web
 * app turns it into keys. Same RP ID, same salt, same HKDF: a passkey that
 * wraps a device key in the web app unwraps it in this app, and the
 * reverse.
 */
public object PRF {
    /** One fixed salt, forever. The authenticator is only ever asked for it. */
    public val vaultSalt: ByteArray get() = VAULT_SALT.encodeToByteArray()

    private const val VAULT_SALT = "ftw.prf.v1.vault"
    private const val WRAP_INFO = "ftw.wrap.v1"

    /** The AES-256-GCM key that wraps the device key, from one PRF output. */
    public fun wrappingKey(credentialID: String, prfOutput: ByteArray): WrappingKey = WrappingKey(
        credentialID,
        WrappingSource.PRF,
        Primitives.hkdf(prfOutput, VAULT_SALT.encodeToByteArray(), WRAP_INFO.encodeToByteArray(), 32),
    )
}

/** Where a wrapping key came from. The UI states this; it never hides it. */
public enum class WrappingSource(public val rawValue: String) {
    PRF("prf"),
    LOCAL("local"),
    ;

    internal companion object {
        fun of(raw: String): WrappingSource? = entries.firstOrNull { it.rawValue == raw }
    }
}

/** A key that opens one wrapped copy of the device key. Its bytes stay in this module. */
public class WrappingKey internal constructor(
    /** Base64url credential id, or [Vault.LOCAL_CREDENTIAL_ID]. */
    public val credentialID: String,
    public val source: WrappingSource,
    key: ByteArray,
) {
    /** 32 bytes of AES-256-GCM key. */
    internal val key: ByteArray = key.copyOf()

    override fun toString(): String = "WrappingKey(credentialID=$credentialID, source=$source)"
}

/**
 * The platform side of a passkey ceremony, injected so `:kit` never
 * touches Credential Manager. `:app` fills it in with `CredentialManager`
 * and the PRF extension, against [Origin.RP_ID]. Call it from the main
 * thread; a ceremony shows the system sheet.
 */
public interface PasskeyAuthenticator {
    /**
     * Register a new passkey and ask for PRF over [PRF.vaultSalt].
     * `prfOutput` is null when the platform registered the passkey but gave
     * no PRF. Throws [PasskeyCancelled] when the person dismissed the sheet.
     */
    public suspend fun register(label: String, userHandle: ByteArray, excludeCredentialIDs: List<String>): PasskeyOutcome

    /**
     * Assert with PRF over [PRF.vaultSalt]. An empty list means any
     * discoverable credential for the RP, which is what a fresh install
     * recovering its home needs. Throws [PasskeyCancelled] when the person
     * dismissed the sheet.
     */
    public suspend fun assert(credentialIDs: List<String>): PasskeyOutcome

    /** Whether this device can run a ceremony at all. */
    public val isAvailable: Boolean
}

public class PasskeyOutcome(
    public val credentialID: String,
    prfOutput: ByteArray?,
    /**
     * At registration: the platform says PRF is supported even though it
     * gave no output yet, so an assertion will produce one.
     */
    public val prfEnabled: Boolean = false,
) {
    private val prf = prfOutput?.copyOf()

    /** A copy, or null when the platform gave none. */
    public val prfOutput: ByteArray? get() = prf?.copyOf()

    override fun toString(): String = "PasskeyOutcome(credentialID=$credentialID, prf=${prf != null}, prfEnabled=$prfEnabled)"
}

/**
 * The person dismissed the sheet. A decline is an answer, not a fault, and
 * the two need different sentences.
 */
public class PasskeyCancelled : Exception("passkey ceremony cancelled") {
    override fun equals(other: Any?): Boolean = other is PasskeyCancelled

    override fun hashCode(): Int = 1
}
