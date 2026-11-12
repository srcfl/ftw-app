package energy.ftw.wire.crypto

import energy.ftw.wire.support.readBigEndian
import energy.ftw.wire.support.writeBigEndian

/**
 * The encrypted channel once the handshake is done.
 *
 * ```
 * offset  field       note
 * 0       seq   u64BE cleartext, authenticated as associated data
 * 8       body        ChaCha20-Poly1305 over the frame, tag included
 * ```
 *
 * The sequence number is on the wire so a carrier that reorders or drops
 * costs one frame instead of the session. Eight bytes of monotonic counter
 * and nothing else, so frame size stays constant. Not safe to share between
 * threads.
 */
public class NoiseTransport(result: HandshakeResult) {
    private val send: CipherState = result.send
    private val recv: CipherState = result.recv
    private val handshakeHashBytes = result.handshakeHashBytes.copyOf()
    private val remoteStaticBytes = result.remoteStaticBytes.copyOf()

    /** Set once a frame has opened; until then [highestSeq] means nothing. */
    private var anySeen = false
    private var highestSeq: ULong = 0uL

    /**
     * A bit for each sequence number in the window: bit i (word i/64, bit
     * i%64) is highestSeq-i, set once that frame opened.
     */
    private val seen = LongArray(SEEN_WORDS)
    private var closed = false

    public val handshakeHash: ByteArray get() = handshakeHashBytes.copyOf()

    /** The box's static key as authenticated, not as claimed. */
    public val remoteStatic: ByteArray get() = remoteStaticBytes.copyOf()

    public val nextSeq: ULong get() = send.nonce

    public fun encrypt(frame: ByteArray): ByteArray {
        assertOpen()
        val out = ByteArray(OVERHEAD + frame.size)
        send.nonce.writeBigEndian(out, 0)
        // The sequence number at the front is the associated data; the body
        // is sealed straight in behind it.
        send.encryptInto(out, SEQ_BYTES, frame, out, SEQ_BYTES)
        return out
    }

    public fun decrypt(bytes: ByteArray): ByteArray {
        assertOpen()
        if (bytes.size < OVERHEAD) {
            throw Noise.NoiseException("E_NOISE_MESSAGE", "transport message is ${bytes.size} bytes")
        }
        val seq = readBigEndian(bytes, 0, SEQ_BYTES)
        checkReplay(seq)
        recv.setNonce(seq)
        // The sequence number is authenticated with the frame, so nobody can
        // renumber a captured message into the window.
        val frame = recv.decryptFrom(bytes, SEQ_BYTES, bytes, SEQ_BYTES)
        // Only an authenticated frame moves the window; otherwise anyone who
        // can inject bytes could burn numbers and lock out the real box.
        markSeen(seq)
        return frame
    }

    /** Drop both keys. After this the session is unusable, which is the point. */
    public fun close() {
        closed = true
        send.destroy()
        recv.destroy()
    }

    private fun assertOpen() {
        if (closed) throw Noise.NoiseException("E_NOISE_CLOSED", "session is closed")
    }

    private fun checkReplay(seq: ULong) {
        if (!anySeen || seq > highestSeq) return
        val behind = highestSeq - seq
        if (behind >= REPLAY_WINDOW) {
            throw Noise.NoiseException("E_NOISE_REPLAY", "sequence $seq is outside the replay window")
        }
        if ((seen[(behind / 64u).toInt()] ushr (behind % 64u).toInt()) and 1L == 1L) {
            throw Noise.NoiseException("E_NOISE_REPLAY", "sequence $seq was already accepted")
        }
    }

    private fun markSeen(seq: ULong) {
        if (!anySeen) {
            anySeen = true
            highestSeq = seq
            seen[0] = 1L
            return
        }
        if (seq > highestSeq) {
            shiftSeen(seq - highestSeq)
            seen[0] = seen[0] or 1L
            highestSeq = seq
        } else {
            val behind = highestSeq - seq
            val word = (behind / 64u).toInt()
            seen[word] = seen[word] or (1L shl (behind % 64u).toInt())
        }
    }

    /** Age the window by n: bit i moves to bit i+n, and bits that move past the window are gone. */
    private fun shiftSeen(n: ULong) {
        if (n >= REPLAY_WINDOW) {
            seen.fill(0L)
            return
        }
        val words = (n / 64u).toInt()
        val bits = (n % 64u).toInt()
        for (i in SEEN_WORDS - 1 downTo 0) {
            var w = 0L
            val j = i - words
            if (j >= 0) {
                w = seen[j] shl bits
                if (bits > 0 && j > 0) w = w or (seen[j - 1] ushr (64 - bits))
            }
            seen[i] = w
        }
    }

    public companion object {
        public const val SEQ_BYTES: Int = 8
        public const val OVERHEAD: Int = SEQ_BYTES + Noise.TAG_BYTES

        /**
         * How far out of order a frame may arrive and still open. Through FTW
         * Cloud lane 0 goes up to five a second, while the box's link holds a
         * paced bulk frame at most about 9 s (srcfl/ftw `cloudlink.MaxBulkWait`).
         * Over QUIC one session's frames also travel on two streams and in
         * datagrams, so a burst of bulk frames, a few hundred at most, can
         * overtake a frame on the control stream. 1024 covers both in 128
         * bytes. The same as appwire.ReplayWindow in srcfl/ftw.
         */
        public const val REPLAY_WINDOW: ULong = 1024uL

        private val SEEN_WORDS = (REPLAY_WINDOW / 64uL).toInt()
    }
}
