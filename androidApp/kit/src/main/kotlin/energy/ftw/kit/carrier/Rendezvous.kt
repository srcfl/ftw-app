package energy.ftw.kit.carrier

import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.hex

/**
 * Rendezvous handles: the name the box and the app use to find each other
 * on the relay, and the one piece of metadata the relay unavoidably sees.
 *
 *     handle = HKDF-SHA256(secret, info = "ftw/rendezvous/v1/<epoch>")[0..16]
 *
 * The secret arrives optically in the QR and never travels through
 * Sourceful. Without it two epochs' handles are unrelated strings, so the
 * relay cannot follow a household across months from an identifier.
 */
public object Rendezvous {
    /**
     * An hour: short enough not to be a household identifier, long enough
     * that rotations are rare beside ordinary reconnects.
     */
    public const val EPOCH_MS: Long = 3_600_000
    public const val HANDLE_BYTES: Int = 16

    /** The epoch this device's clock guesses. The relay corrects a wrong one. */
    public fun epoch(nowMs: Long): Long = Math.floorDiv(nowMs, EPOCH_MS)

    /** Throws [Primitives.CryptoException] for a secret under 16 bytes. */
    public fun handle(secret: ByteArray, epoch: Long): String {
        if (secret.size < 16) throw Primitives.CryptoException("rendezvous secret is too short to be a secret")
        return Primitives.hkdf(secret, ByteArray(0), "ftw/rendezvous/v1/$epoch".encodeToByteArray(), HANDLE_BYTES).hex
    }
}
