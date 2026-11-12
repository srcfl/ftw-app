package energy.ftw.wire.support

/**
 * Unpadded base64url, strict on the way in.
 *
 * Strict because every value decoded here came off a QR code or a box, and
 * a lenient decoder turns a misread character into a different key rather
 * than into an error anyone would see.
 */
public object Base64url {
    /** The text is not canonical unpadded base64url. */
    public class DecodeException(message: String) : Exception(message)

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val lookup = IntArray(256) { -1 }.also { table ->
        ALPHABET.forEachIndexed { i, c -> table[c.code] = i }
    }

    public fun encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 4 + 2) / 3)
        var i = 0
        while (i + 3 <= bytes.size) {
            val n = bytes.u(i) shl 16 or (bytes.u(i + 1) shl 8) or bytes.u(i + 2)
            out.append(ALPHABET[n shr 18 and 63])
            out.append(ALPHABET[n shr 12 and 63])
            out.append(ALPHABET[n shr 6 and 63])
            out.append(ALPHABET[n and 63])
            i += 3
        }
        when (bytes.size - i) {
            1 -> {
                val n = bytes.u(i) shl 16
                out.append(ALPHABET[n shr 18 and 63])
                out.append(ALPHABET[n shr 12 and 63])
            }
            2 -> {
                val n = bytes.u(i) shl 16 or (bytes.u(i + 1) shl 8)
                out.append(ALPHABET[n shr 18 and 63])
                out.append(ALPHABET[n shr 12 and 63])
                out.append(ALPHABET[n shr 6 and 63])
            }
        }
        return out.toString()
    }

    /** Decodes, or throws [DecodeException] on padding, a foreign character or stray bits. */
    public fun decode(text: String): ByteArray {
        // Counted in UTF-8 bytes, as the Swift twin counts, so a non-ASCII
        // character fails the same check there and here.
        val chars = text.encodeToByteArray()
        if (chars.size % 4 == 1) {
            throw DecodeException("length ${chars.size} is not a base64url length")
        }
        val values = IntArray(chars.size)
        for (k in chars.indices) {
            val v = lookup[chars.u(k)]
            if (v < 0) throw DecodeException("character ${chars.u(k).toChar()} is not base64url")
            values[k] = v
        }
        val out = ByteArray(values.size * 3 / 4)
        var size = 0
        var i = 0
        while (i + 4 <= values.size) {
            val n = values[i] shl 18 or (values[i + 1] shl 12) or (values[i + 2] shl 6) or values[i + 3]
            out[size++] = (n shr 16).toByte()
            out[size++] = (n shr 8).toByte()
            out[size++] = n.toByte()
            i += 4
        }
        when (values.size - i) {
            2 -> {
                val n = values[i] shl 18 or (values[i + 1] shl 12)
                // Bits past the last whole byte must be zero, or two strings
                // decode to the same bytes and the encoding stops being unique.
                if (n and 0xffff != 0) throw DecodeException("trailing bits are not zero")
                out[size++] = (n shr 16).toByte()
            }
            3 -> {
                val n = values[i] shl 18 or (values[i + 1] shl 12) or (values[i + 2] shl 6)
                if (n and 0xff != 0) throw DecodeException("trailing bits are not zero")
                out[size++] = (n shr 16).toByte()
                out[size++] = (n shr 8).toByte()
            }
        }
        return out
    }

    private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xff
}
