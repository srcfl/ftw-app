package energy.ftw.wire.protocol

/**
 * The frame codec.
 *
 * Each Noise transport message carries exactly one frame:
 *
 * ```
 * offset  field    type     note
 * 0       ver      u8       frame layout version
 * 1       lane     u8       0 = telemetry/control, 1 = bulk
 * 2       flags    u8       0x02 TRUNC
 * 3       rsvd     u8       0
 * 4       len      u16 BE   payload bytes
 * 6       payload  u8[len]  CBOR
 * 6+len   pad      u8[]     zeros to the bucket size
 * ```
 *
 * The padding is a privacy control. A 1 Hz power stream whose frame length
 * varied with what happened in the house would hand whoever carries it,
 * FTW Cloud included, the household's load pattern through perfect
 * encryption, so lane 0 frames are always exactly one bucket and never
 * fragment.
 */
public object Frame {
    public const val VERSION: Int = 1
    public const val HEADER_BYTES: Int = 6
    public const val MAX_PAYLOAD: Int = 0xffff

    public const val LANE_CONTROL: Int = 0
    public const val LANE_BULK: Int = 1

    /** The delta did not fit its bucket; the rest follows next tick. */
    public const val FLAG_TRUNC: Int = 0x02

    /** Lane 0 is one fixed size for the life of a session. */
    public val CONTROL_BUCKETS: List<Int> = listOf(256, 512)

    /** Lane 1 steps, because bulk already leaks that a transfer is happening. */
    public val BULK_BUCKETS: List<Int> = listOf(1024, 4096, 16384)

    /** One decoded frame. [lane] and [flags] are the header's bytes, 0 to 255. */
    public data class Decoded(
        public val lane: Int,
        public val flags: Int,
        public val envelope: Envelope,
    ) {
        public val truncated: Boolean get() = flags and FLAG_TRUNC != 0
    }

    /** [code] says what is wrong, such as `E_FRAME_EXCEEDS_BUCKET`. */
    public class FrameException(public val code: String, message: String) : Exception(message)

    /**
     * Encode one frame, zero-padded to [bucket].
     *
     * Throws rather than growing the bucket: a larger frame than asked for
     * would defeat the padding entirely.
     */
    public fun encode(lane: Int, flags: Int = 0, envelope: Envelope, bucket: Int): ByteArray =
        frame(lane, flags, encodeCbor(envelope.cbor), bucket)

    /** The smallest bulk bucket the envelope fits, encoded. */
    public fun encodeBulk(envelope: Envelope): ByteArray {
        val payload = encodeCbor(envelope.cbor)
        val bucket = BULK_BUCKETS.firstOrNull { it >= payload.size + HEADER_BYTES }
            ?: throw FrameException("E_FRAME_EXCEEDS_BUCKET", "bulk payload exceeds the largest bucket")
        return frame(LANE_BULK, 0, payload, bucket)
    }

    /**
     * Decode one frame. Everything past `len` is ignored without inspection:
     * the padding is already covered by the AEAD, so checking it would only
     * add a way to reject a frame that is fine.
     */
    public fun decode(bytes: ByteArray): Decoded {
        if (bytes.size < HEADER_BYTES) {
            throw FrameException("E_FRAME_SHORT", "frame is ${bytes.size} bytes")
        }
        val version = bytes[0].toInt() and 0xff
        if (version != VERSION) {
            throw FrameException("E_FRAME_VERSION", "unsupported frame version $version")
        }
        val len = (bytes[4].toInt() and 0xff) shl 8 or (bytes[5].toInt() and 0xff)
        if (HEADER_BYTES + len > bytes.size) {
            throw FrameException("E_FRAME_TRUNCATED", "declared length $len overruns the frame")
        }
        val value = try {
            decodeCbor(bytes, HEADER_BYTES, HEADER_BYTES + len)
        } catch (_: Cbor.DecodeException) {
            throw FrameException("E_FRAME_CBOR", "payload is not valid CBOR")
        }
        val envelope = Envelope.from(value)
            ?: throw FrameException("E_FRAME_ENVELOPE", "envelope must be a map with a string type")
        return Decoded(bytes[1].toInt() and 0xff, bytes[2].toInt() and 0xff, envelope)
    }

    private fun frame(lane: Int, flags: Int, payload: ByteArray, bucket: Int): ByteArray {
        require(lane in 0..0xff && flags in 0..0xff) { "lane and flags are single bytes" }
        if (payload.size > MAX_PAYLOAD) {
            throw FrameException("E_FRAME_TOO_LARGE", "payload ${payload.size} exceeds u16 length field")
        }
        val needed = HEADER_BYTES + payload.size
        if (needed > bucket) {
            throw FrameException("E_FRAME_EXCEEDS_BUCKET", "frame needs $needed bytes, bucket is $bucket")
        }
        val out = ByteArray(bucket)
        out[0] = VERSION.toByte()
        out[1] = lane.toByte()
        out[2] = flags.toByte()
        out[3] = 0
        out[4] = (payload.size shr 8).toByte()
        out[5] = payload.size.toByte()
        payload.copyInto(out, HEADER_BYTES)
        return out
    }
}

/** One message: a type, an optional request id, an optional body. */
public data class Envelope(
    public val t: String,
    public val id: UInt? = null,
    public val b: Cbor? = null,
) {
    /** Keys in the web app's order: t, id, b. */
    internal val cbor: Cbor
        get() = Cbor.map(
            buildList {
                add("t" to Cbor.Text(t))
                if (id != null) add("id" to Cbor.Unsigned(id.toULong()))
                if (b != null) add("b" to b)
            },
        )

    internal companion object {
        /**
         * Unknown keys are ignored: that rule is what lets a newer box talk
         * to an older app and the reverse.
         */
        fun from(value: Cbor): Envelope? {
            val t = value["t"]?.string ?: return null
            val id = value["id"]?.int64?.takeIf { it in 0..UInt.MAX_VALUE.toLong() }?.toUInt()
            return Envelope(t, id, value["b"])
        }
    }
}
