package energy.ftw.shared

import java.nio.charset.CharacterCodingException

/**
 * The CBOR a push carries: the box's envelope and the event inside it.
 *
 * `:shared` does not see `:wire`, so it reads with this small reader
 * instead of `:wire`'s `Cbor`, as FTWShared does on iPhone. It is strict
 * where `:wire`'s is lenient: definite lengths only, text must be UTF-8
 * (a byte order mark is kept, as Swift's `String(validating:as:)` keeps
 * it), a key may appear once, and nothing may follow the value. The box
 * writes core-deterministic CBOR, so a genuine event never needs more;
 * anything else is shown as the generic line.
 */
internal sealed interface PushCbor {
    data class Unsigned(val value: ULong) : PushCbor

    /** The value is `-1 - value`. */
    data class Negative(val value: ULong) : PushCbor

    /** A byte string; it keeps its own copy. */
    class Bytes(value: ByteArray) : PushCbor {
        private val raw = value.copyOf()

        val value: ByteArray get() = raw.copyOf()

        override fun equals(other: Any?): Boolean = other is Bytes && raw.contentEquals(other.raw)

        override fun hashCode(): Int = raw.contentHashCode()
    }

    data class Text(val value: String) : PushCbor

    data class Array(val items: List<PushCbor>) : PushCbor

    data class Map(val entries: List<Entry>) : PushCbor

    data class Tagged(val tag: ULong, val value: PushCbor) : PushCbor

    /** Null and undefined. Go reads either as "not there". */
    data object Null : PushCbor

    /** Booleans, floats and other simple values: skipped, never read. Any two are equal, as in Swift. */
    data object Simple : PushCbor

    data class Entry(val key: PushCbor, val value: PushCbor)

    class Malformed : Exception("malformed push CBOR")

    /**
     * A map whose keys are all text, as a map. Null for anything else; a
     * duplicate key never gets this far.
     */
    val textMap: kotlin.collections.Map<String, PushCbor>?
        get() {
            if (this !is Map) return null
            val out = LinkedHashMap<String, PushCbor>()
            for (e in entries) {
                val key = e.key as? Text ?: return null
                out[key.value] = e.value
            }
            return out
        }

    val uint: ULong? get() = (this as? Unsigned)?.value

    val int64: Long?
        get() = when (this) {
            is Unsigned -> if (value <= Long.MAX_VALUE.toULong()) value.toLong() else null
            is Negative -> if (value <= Long.MAX_VALUE.toULong()) -1L - value.toLong() else null
            else -> null
        }

    val text: String? get() = (this as? Text)?.value

    val byteString: ByteArray? get() = (this as? Bytes)?.value

    /** A list of text, as Go's []string. */
    val textList: List<String>?
        get() {
            if (this !is Array) return null
            return items.map { (it as? Text)?.value ?: return null }
        }

    /** A text-to-text map. A null value reads as empty text, as in Go. */
    val textOfText: kotlin.collections.Map<String, String>?
        get() {
            val m = textMap ?: return null
            val out = LinkedHashMap<String, String>()
            for ((k, v) in m) {
                out[k] = when (v) {
                    is Text -> v.value
                    Null -> ""
                    else -> return null
                }
            }
            return out
        }

    companion object {
        /** Deeper than any event, shallow enough that a hostile one cannot exhaust the stack. */
        private const val MAX_DEPTH = 16

        /** Exactly one value, and nothing after it. */
        fun decode(bytes: ByteArray): PushCbor {
            val r = Reader(bytes)
            val value = r.read(0)
            if (r.at != bytes.size) throw Malformed()
            return value
        }

        /**
         * The bytes an envelope's signature covers: "ftw.cloud.v1", a zero
         * byte, then the deterministic array [home, t, b]. The home id is
         * inside, so an event signed for one home never verifies for another.
         */
        fun signedInput(home: String, t: String, b: ByteArray): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            out.write("ftw.cloud.v1\u0000".encodeToByteArray())
            out.write(0x83)
            val homeUtf8 = home.encodeToByteArray()
            head(3, homeUtf8.size.toULong(), out)
            out.write(homeUtf8)
            val tUtf8 = t.encodeToByteArray()
            head(3, tUtf8.size.toULong(), out)
            out.write(tUtf8)
            head(2, b.size.toULong(), out)
            out.write(b)
            return out.toByteArray()
        }

        /** A head in its shortest form, as deterministic encoding asks. */
        private fun head(major: Int, n: ULong, out: java.io.ByteArrayOutputStream) {
            val m = major shl 5
            val (info, count) = when {
                n < 24uL -> return out.write(m or n.toInt())
                n <= 0xffuL -> 24 to 1
                n <= 0xffffuL -> 25 to 2
                n <= 0xffff_ffffuL -> 26 to 4
                else -> 27 to 8
            }
            out.write(m or info)
            for (i in count - 1 downTo 0) out.write((n shr (8 * i)).toInt() and 0xff)
        }
    }

    private class Reader(private val bytes: ByteArray) {
        var at = 0

        private val remaining: ULong get() = (bytes.size - at).toULong()

        private fun byte(): Int {
            if (at >= bytes.size) throw Malformed()
            return bytes[at++].toInt() and 0xff
        }

        private fun take(n: ULong): ByteArray {
            if (n > remaining) throw Malformed()
            val end = at + n.toInt()
            return bytes.copyOfRange(at, end).also { at = end }
        }

        private fun bigEndian(count: Int): ULong = take(count.toULong()).fold(0uL) { acc, b -> acc shl 8 or (b.toULong() and 0xffuL) }

        private fun argument(info: Int): ULong = when (info) {
            in 0 until 24 -> info.toULong()
            24 -> byte().toULong()
            25 -> bigEndian(2)
            26 -> bigEndian(4)
            27 -> bigEndian(8)
            // 28 to 30 are reserved; 31 is an indefinite length.
            else -> throw Malformed()
        }

        fun read(depth: Int): PushCbor {
            if (depth >= MAX_DEPTH) throw Malformed()
            val initial = byte()
            val info = initial and 0x1f
            return when (initial shr 5) {
                0 -> Unsigned(argument(info))
                1 -> Negative(argument(info))
                2 -> Bytes(take(argument(info)))
                3 -> try {
                    Text(take(argument(info)).decodeToString(throwOnInvalidSequence = true))
                } catch (_: CharacterCodingException) {
                    throw Malformed()
                }
                4 -> {
                    val n = argument(info)
                    // Each item takes at least a byte.
                    if (n > remaining) throw Malformed()
                    Array(List(n.toInt()) { read(depth + 1) })
                }
                5 -> {
                    val n = argument(info)
                    if (n > remaining / 2uL) throw Malformed()
                    val entries = ArrayList<Entry>(n.toInt())
                    repeat(n.toInt()) {
                        val key = read(depth + 1)
                        // Two claims about one field: the box refuses these too.
                        if (entries.any { it.key == key }) throw Malformed()
                        entries.add(Entry(key, read(depth + 1)))
                    }
                    Map(entries)
                }
                6 -> {
                    val tag = argument(info)
                    Tagged(tag, read(depth + 1))
                }
                else -> when (info) {
                    22, 23 -> Null
                    in 0 until 24 -> Simple
                    24 -> Simple.also { take(1uL) }
                    25 -> Simple.also { take(2uL) }
                    26 -> Simple.also { take(4uL) }
                    27 -> Simple.also { take(8uL) }
                    else -> throw Malformed()
                }
            }
        }
    }
}
