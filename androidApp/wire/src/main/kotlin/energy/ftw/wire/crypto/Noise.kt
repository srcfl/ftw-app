package energy.ftw.wire.crypto

import energy.ftw.wire.support.concat
import energy.ftw.wire.support.wipe

/**
 * Noise_IK_25519_ChaChaPoly_SHA256.
 *
 * IK because the initiator already knows the responder's static key: the
 * app reads it off the box's QR code, so the trust anchor never travels
 * through Sourceful's cloud. A hostile carrier, FTW Cloud included, can
 * drop frames but cannot present itself as a box.
 *
 * ```
 * IK:
 *   <- s
 *   ...
 *   -> e, es, s, ss
 *   <- e, ee, se
 * ```
 *
 * Byte-identical to the Swift, TypeScript and Go implementations, and
 * checked against the Cacophony vectors and the shared interop vectors.
 */
public object Noise {
    public const val PROTOCOL_NAME: String = "Noise_IK_25519_ChaChaPoly_SHA256"
    public const val DH_BYTES: Int = 32
    public const val HASH_BYTES: Int = 32
    public const val TAG_BYTES: Int = 16

    /** 2^64 - 1 is reserved by the spec and must never encrypt. */
    public const val MAX_NONCE: ULong = ULong.MAX_VALUE

    public const val MESSAGE1_OVERHEAD: Int = DH_BYTES + DH_BYTES + TAG_BYTES + TAG_BYTES
    public const val MESSAGE2_OVERHEAD: Int = DH_BYTES + TAG_BYTES

    /**
     * A local failure; it never crosses the wire. [code] says which thing
     * went wrong, such as `E_NOISE_AUTH`; the carrier turns it into prose.
     */
    public class NoiseException(public val code: String, message: String) : Exception(message)

    /**
     * Noise HKDF: one extract over the chaining key, then expand with empty
     * info. Splitting one expand is byte-identical to the chained HMACs.
     */
    internal fun hkdf2(chainingKey: ByteArray, ikm: ByteArray): Pair<ByteArray, ByteArray> {
        val prk = Primitives.hmacSha256(chainingKey, ikm)
        val t1 = Primitives.hmacSha256(prk, byteArrayOf(1))
        val t2 = Primitives.hmacSha256(prk, concat(t1, byteArrayOf(2)))
        wipe(prk)
        return t1 to t2
    }

    internal fun dh(secret: ByteArray, peer: ByteArray): ByteArray = try {
        Primitives.x25519(secret, peer)
    } catch (_: Primitives.CryptoException) {
        throw NoiseException("E_NOISE_DH", "X25519 failed")
    }

    /**
     * ChaChaPoly's 96-bit nonce, Noise-encoded: four zero bytes, then the
     * 64-bit counter little-endian.
     */
    internal fun nonceBytes(n: ULong): ByteArray = ByteArray(12).also { writeNonce(n, it) }

    internal fun writeNonce(n: ULong, into: ByteArray) {
        for (i in 0 until 4) into[i] = 0
        for (i in 0 until 8) into[4 + i] = (n shr (8 * i)).toByte()
    }
}

/**
 * One direction's key and counter.
 *
 * The counter never wraps. Reusing a (key, nonce) pair under
 * ChaCha20-Poly1305 hands an observer the XOR of two plaintexts and makes
 * the authenticator forgeable, so exhaustion throws and the session dies.
 * Not safe to share between threads.
 */
public class CipherState(key: ByteArray? = null) {
    private var key: ByteArray? = key?.copyOf()
    private var aead: ChaChaPoly? = null
    private val nonceBuffer = ByteArray(12)
    private var counter: ULong = 0uL
    private var destroyed = false

    /** The counter the next message takes. */
    public val nonce: ULong get() = counter

    public val hasKey: Boolean get() = key != null

    /**
     * Jump the counter, for a carrier that may reorder or drop. Replay
     * protection lives in the transport, which decides what is acceptable.
     */
    public fun setNonce(n: ULong) {
        if (n >= Noise.MAX_NONCE) {
            throw Noise.NoiseException("E_NOISE_NONCE_EXHAUSTED", "nonce $n is out of range")
        }
        counter = n
    }

    /** Ciphertext and tag. Before the first key the spec passes data through, so this returns a copy of [plaintext]. */
    public fun encrypt(ad: ByteArray, plaintext: ByteArray): ByteArray {
        assertUsable()
        // A destroyed cipher is a separate flag, so it can never quietly
        // emit plaintext.
        if (key == null) return plaintext.copyOf()
        val out = ByteArray(plaintext.size + Noise.TAG_BYTES)
        encryptInto(ad, ad.size, plaintext, out, 0)
        return out
    }

    public fun decrypt(ad: ByteArray, ciphertext: ByteArray): ByteArray {
        assertUsable()
        if (key == null) return ciphertext.copyOf()
        return decryptFrom(ad, ad.size, ciphertext, 0)
    }

    /** Wipe the key. A closed session must not leave one reachable. */
    public fun destroy() {
        key?.let(::wipe)
        key = null
        aead = null
        destroyed = true
    }

    /** Seals under the next nonce, straight into [output]: the transport's path, with a key. */
    internal fun encryptInto(ad: ByteArray, adLength: Int, plaintext: ByteArray, output: ByteArray, outputOffset: Int) {
        assertUsable()
        val n = take()
        Noise.writeNonce(n, nonceBuffer)
        cipher().seal(nonceBuffer, ad, adLength, plaintext, output, outputOffset)
    }

    /** Opens [ciphertext] from [offset] under the next nonce: the transport's path, with a key. */
    internal fun decryptFrom(ad: ByteArray, adLength: Int, ciphertext: ByteArray, offset: Int): ByteArray {
        assertUsable()
        val n = take()
        Noise.writeNonce(n, nonceBuffer)
        return try {
            cipher().open(nonceBuffer, ad, adLength, ciphertext, offset)
        } catch (_: Primitives.CryptoException) {
            // Never say more than this. Which check failed is exactly what a
            // chosen-ciphertext attacker is probing for.
            throw Noise.NoiseException("E_NOISE_AUTH", "authentication failed")
        }
    }

    internal fun copy(): CipherState {
        val c = CipherState(key)
        c.counter = counter
        c.destroyed = destroyed
        return c
    }

    private fun cipher(): ChaChaPoly {
        aead?.let { return it }
        val k = checkNotNull(key) { "no key yet" }
        return ChaChaPoly(k).also { aead = it }
    }

    private fun assertUsable() {
        if (destroyed) throw Noise.NoiseException("E_NOISE_CLOSED", "cipher was destroyed")
    }

    private fun take(): ULong {
        if (counter >= Noise.MAX_NONCE) {
            throw Noise.NoiseException("E_NOISE_NONCE_EXHAUSTED", "nonce space exhausted")
        }
        return counter++
    }
}

/** Chaining key, handshake hash, and the cipher over handshake payloads. */
internal class SymmetricState private constructor(
    var ck: ByteArray,
    var h: ByteArray,
    var cipher: CipherState,
) {
    constructor() : this(initialHash(), initialHash(), CipherState())

    fun mixHash(data: ByteArray) {
        h = Primitives.sha256(concat(h, data))
    }

    fun mixKey(ikm: ByteArray) {
        val (next, temp) = Noise.hkdf2(ck, ikm)
        ck = next
        cipher = CipherState(temp)
        wipe(temp)
    }

    fun encryptAndHash(plaintext: ByteArray): ByteArray {
        val ct = cipher.encrypt(h, plaintext)
        mixHash(ct)
        return ct
    }

    fun decryptAndHash(ciphertext: ByteArray): ByteArray {
        val pt = cipher.decrypt(h, ciphertext)
        mixHash(ciphertext)
        return pt
    }

    fun copy(): SymmetricState = SymmetricState(ck.copyOf(), h.copyOf(), cipher.copy())

    fun split(): Pair<CipherState, CipherState> {
        val (k1, k2) = Noise.hkdf2(ck, ByteArray(0))
        val pair = CipherState(k1) to CipherState(k2)
        wipe(k1)
        wipe(k2)
        return pair
    }

    private companion object {
        /** The name is exactly 32 bytes, so it is used verbatim; a longer one would be hashed. */
        fun initialHash(): ByteArray {
            val name = Noise.PROTOCOL_NAME.encodeToByteArray()
            return if (name.size <= Noise.HASH_BYTES) name.copyOf(Noise.HASH_BYTES) else Primitives.sha256(name)
        }
    }
}

/** What a finished handshake hands over, once. */
public class HandshakeResult internal constructor(
    /** Encrypts what we send. */
    public val send: CipherState,
    /** Decrypts what we receive. */
    public val recv: CipherState,
    internal val handshakeHashBytes: ByteArray,
    internal val remoteStaticBytes: ByteArray,
) {
    public val handshakeHash: ByteArray get() = handshakeHashBytes.copyOf()

    /** The peer's static key, now authenticated rather than merely claimed. */
    public val remoteStatic: ByteArray get() = remoteStaticBytes.copyOf()
}

/**
 * The IK state machine. Anything out of order throws rather than producing
 * a message the peer cannot read. Not safe to share between threads.
 */
public class HandshakeState private constructor(
    private val initiator: Boolean,
    private val s: Primitives.KeyPair,
    private var rs: ByteArray?,
    prologue: ByteArray,
    private val fixedEphemeral: Primitives.KeyPair?,
) {
    private enum class Step { WRITE1, READ1, WRITE2, READ2, DONE, SPLIT }

    private var sym = SymmetricState()
    private var e: Primitives.KeyPair? = null
    private var re: ByteArray? = null
    private var step = if (initiator) Step.WRITE1 else Step.READ1

    init {
        sym.mixHash(prologue)
        // IK's pre-message `<- s`: both ends hash the responder's static key
        // before a byte moves, so a carrier substituting its own key fails at
        // the first decryption.
        sym.mixHash(rs ?: s.publicBytes)
    }

    public val isComplete: Boolean get() = step == Step.DONE

    public fun writeMessage(payload: ByteArray = ByteArray(0)): ByteArray = when {
        initiator && step == Step.WRITE1 -> writeMessage1(payload)
        !initiator && step == Step.WRITE2 -> writeMessage2(payload)
        else -> throw Noise.NoiseException("E_NOISE_STATE", "cannot write at this step")
    }

    public fun readMessage(message: ByteArray): ByteArray = when {
        !initiator && step == Step.READ1 -> readMessage1(message)
        initiator && step == Step.READ2 -> readMessage2(message)
        else -> throw Noise.NoiseException("E_NOISE_STATE", "cannot read at this step")
    }

    /**
     * Ends the handshake and hands over the keys, once. Splitting twice
     * would mint two send ciphers with the same key at nonce 0.
     */
    public fun split(): HandshakeResult {
        if (step != Step.DONE) {
            throw Noise.NoiseException(
                "E_NOISE_STATE",
                if (step == Step.SPLIT) "handshake already split" else "handshake is not done",
            )
        }
        val (c1, c2) = sym.split()
        step = Step.SPLIT
        return HandshakeResult(
            send = if (initiator) c1 else c2,
            recv = if (initiator) c2 else c1,
            handshakeHashBytes = sym.h.copyOf(),
            remoteStaticBytes = rs?.copyOf() ?: ByteArray(0),
        )
    }

    // -> e, es, s, ss
    private fun writeMessage1(payload: ByteArray): ByteArray {
        val e = fixedEphemeral ?: Primitives.generateKeyPair()
        this.e = e
        val rs = checkNotNull(rs)
        sym.mixHash(e.publicBytes)
        sym.mixKey(Noise.dh(e.secretBytes, rs))
        val encStatic = sym.encryptAndHash(s.publicBytes)
        sym.mixKey(Noise.dh(s.secretBytes, rs))
        val encPayload = sym.encryptAndHash(payload)
        step = Step.READ2
        return concat(e.publicBytes, encStatic, encPayload)
    }

    private fun readMessage1(message: ByteArray): ByteArray {
        val encStaticEnd = Noise.DH_BYTES + Noise.DH_BYTES + Noise.TAG_BYTES
        if (message.size < encStaticEnd + Noise.TAG_BYTES) {
            throw Noise.NoiseException("E_NOISE_MESSAGE", "handshake message 1 is ${message.size} bytes")
        }
        // Commit on success: a message that fails to authenticate must leave
        // no trace, or one stray frame ends every handshake still waiting.
        val sym = this.sym.copy()
        val re = message.copyOfRange(0, Noise.DH_BYTES)
        sym.mixHash(re)
        sym.mixKey(Noise.dh(s.secretBytes, re))
        val rs = sym.decryptAndHash(message.copyOfRange(Noise.DH_BYTES, encStaticEnd))
        sym.mixKey(Noise.dh(s.secretBytes, rs))
        val payload = sym.decryptAndHash(message.copyOfRange(encStaticEnd, message.size))
        this.sym = sym
        this.re = re
        this.rs = rs
        step = Step.WRITE2
        return payload
    }

    // <- e, ee, se
    private fun writeMessage2(payload: ByteArray): ByteArray {
        val e = fixedEphemeral ?: Primitives.generateKeyPair()
        this.e = e
        sym.mixHash(e.publicBytes)
        sym.mixKey(Noise.dh(e.secretBytes, checkNotNull(re)))
        sym.mixKey(Noise.dh(e.secretBytes, checkNotNull(rs)))
        val encPayload = sym.encryptAndHash(payload)
        step = Step.DONE
        return concat(e.publicBytes, encPayload)
    }

    private fun readMessage2(message: ByteArray): ByteArray {
        if (message.size < Noise.DH_BYTES + Noise.TAG_BYTES) {
            throw Noise.NoiseException("E_NOISE_MESSAGE", "handshake message 2 is ${message.size} bytes")
        }
        // Mixing runs against a copy that becomes the state only once the tag
        // verifies. Mixing a stray 48-byte reply, as two phones in one room
        // of the retired relay once read each other's, would poison the
        // state and the genuine reply could never authenticate.
        val sym = this.sym.copy()
        val re = message.copyOfRange(0, Noise.DH_BYTES)
        sym.mixHash(re)
        sym.mixKey(Noise.dh(checkNotNull(e).secretBytes, re))
        sym.mixKey(Noise.dh(s.secretBytes, re))
        val payload = sym.decryptAndHash(message.copyOfRange(Noise.DH_BYTES, message.size))
        this.sym = sym
        this.re = re
        step = Step.DONE
        return payload
    }

    public companion object {
        /**
         * The app's side. [ephemeral] is for test vectors only: generating it
         * is the whole source of forward secrecy.
         */
        public fun initiator(
            staticKey: Primitives.KeyPair,
            remoteStatic: ByteArray,
            prologue: ByteArray = ByteArray(0),
            ephemeral: Primitives.KeyPair? = null,
        ): HandshakeState {
            if (remoteStatic.size != Noise.DH_BYTES) {
                throw Noise.NoiseException("E_NOISE_KEY", "IK needs the responder static key up front")
            }
            return HandshakeState(true, staticKey, remoteStatic.copyOf(), prologue, ephemeral)
        }

        /** The box's side. [ephemeral] is for test vectors only, as above. */
        public fun responder(
            staticKey: Primitives.KeyPair,
            prologue: ByteArray = ByteArray(0),
            ephemeral: Primitives.KeyPair? = null,
        ): HandshakeState = HandshakeState(false, staticKey, null, prologue, ephemeral)
    }
}
