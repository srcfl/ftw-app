package energy.ftw.kit.access

// The head of AccessModel.swift: the approval key's seam and what it
// throws. The access model itself comes with Settings and access (A7).

/**
 * The phone's approval key for one home, behind the fingerprint or face.
 *
 * The app makes it in the Android Keystore, in StrongBox where the phone
 * has one, usable only after a strong biometric with the current
 * enrolment, and keeps its alias in the secure store under the home. Each
 * home has its own key, so replacing it at one box leaves the others
 * alone. The iPhone makes it in the Secure Enclave behind Face ID
 * (`biometryCurrentSet`).
 */
public interface ApprovalKeyring {
    /**
     * Ready to sign for [home], with [reason] on the system's sheet.
     * Throws when this phone cannot approve, as when no biometric is set
     * up. On iPhone this is the one Face ID every signature through the
     * answer is covered by; on Android each signature asks for its own
     * (see [ApprovalSigner.sign]).
     */
    public suspend fun unlock(home: String, reason: String): ApprovalUnlock

    /** Drop a home's key, when the phone forgets the home. */
    public fun forget(home: String)
}

public interface ApprovalUnlock {
    /**
     * This home's key, or null when the phone has none. Throws
     * [ApprovalKeyLost] when the key is there but can no longer sign: a
     * new fingerprint or face voids it.
     */
    public fun existing(): ApprovalSigner?

    /**
     * A replacement made but not yet known to have reached the box, kept
     * beside the current key so neither is stranded.
     */
    public fun pending(): ApprovalSigner?

    /** A new key, not yet kept anywhere. */
    public fun make(): ApprovalSigner

    /**
     * Keep [signer] as this home's key. Done before the box hears of it,
     * so a key the box took is never one the phone lost.
     */
    public fun keep(signer: ApprovalSigner)

    /** Keep a replacement beside the current key. */
    public fun keepPending(signer: ApprovalSigner)

    /** The replacement reached the box: it becomes this home's key. */
    public fun promote()

    /** The box refused the replacement: it goes. */
    public fun dropPending()

    /** The approval is over; nothing more may be signed through it. */
    public fun end()
}

/** The person backed out of the biometric sheet. Nothing was sent. */
public class ApprovalCancelled : Exception("approval cancelled") {
    override fun equals(other: Any?): Boolean = other is ApprovalCancelled

    override fun hashCode(): Int = 1
}

/** The key is there but cannot sign: a fingerprint or face was enrolled again. */
public class ApprovalKeyLost : Exception("approval key lost") {
    override fun equals(other: Any?): Boolean = other is ApprovalKeyLost

    override fun hashCode(): Int = 2
}

/** The biometric is locked after too many tries; the screen lock opens it again. */
public class ApprovalLocked : Exception("biometric locked") {
    override fun equals(other: Any?): Boolean = other is ApprovalLocked

    override fun hashCode(): Int = 3
}

/** The phone could not sign, for a reason that is not a lost key. */
public class ApprovalSigningFailed : Exception("approval signing failed") {
    override fun equals(other: Any?): Boolean = other is ApprovalSigningFailed

    override fun hashCode(): Int = 4
}

/** The phone could not keep a key, so it sent nothing that would need it. */
public class ApprovalKeyNotKept : Exception("approval key not kept") {
    override fun equals(other: Any?): Boolean = other is ApprovalKeyNotKept

    override fun hashCode(): Int = 5
}
