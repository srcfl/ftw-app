package energy.ftw.wire.protocol

import energy.ftw.wire.support.hex
import java.nio.charset.CharacterCodingException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.truncate

/**
 * A CBOR value, as much of RFC 8949 as the box and the web app use.
 *
 * Maps keep their order. The web app's encoder writes keys in insertion
 * order and the box accepts any order, so keeping order is what lets this
 * encoder produce the same bytes as the web app for the same message, and
 * the shared interop vectors prove it.
 *
 * Values compare as data: a [Double] equals another when the bits agree
 * the way [kotlin.Double.equals] says, so NaN equals NaN and 0.0 does not
 * equal -0.0. The decoder's duplicate-key check compares as numbers instead,
 * as the Swift twin does.
 */
public sealed interface Cbor {
    public data class Unsigned(public val value: ULong) : Cbor

    /** The value is `-1 - value`. */
    public data class Negative(public val value: ULong) : Cbor

    /** A byte string. It keeps its own copy; [value] hands out another. */
    public class Bytes(value: ByteArray) : Cbor {
        internal val raw: ByteArray = value.copyOf()

        public val value: ByteArray get() = raw.copyOf()

        override fun equals(other: Any?): Boolean = other is Bytes && raw.contentEquals(other.raw)

        override fun hashCode(): Int = raw.contentHashCode()

        override fun toString(): String = "Bytes(${raw.hex})"
    }

    public data class Text(public val value: String) : Cbor

    /** Keeps its own copy of [items], so a later change to the caller's list cannot change the bytes. */
    public class Array(items: List<Cbor>) : Cbor {
        public val items: List<Cbor> = items.toList()

        override fun equals(other: Any?): Boolean = other is Array && items == other.items

        override fun hashCode(): Int = items.hashCode()

        override fun toString(): String = "Array(items=$items)"
    }

    /** Keeps its own copy of [entries], as [Array] does. */
    public class Map(entries: List<Entry>) : Cbor {
        override val entries: List<Entry> = entries.toList()

        override fun equals(other: Any?): Boolean = other is Map && entries == other.entries

        override fun hashCode(): Int = entries.hashCode()

        override fun toString(): String = "Map(entries=$entries)"
    }

    public data class Tagged(public val tag: ULong, public val value: Cbor) : Cbor

    public data class Bool(public val value: Boolean) : Cbor

    public data object Null : Cbor

    public data object Undefined : Cbor

    public data class Double(public val value: kotlin.Double) : Cbor

    public data class Entry(public val key: Cbor, public val value: Cbor)

    /** The bytes are not one well-formed value this decoder accepts. */
    public class DecodeException(message: String) : Exception(message)

    // Reading

    /**
     * The value under a text key, or null. Unknown keys are simply never
     * asked for, which is the protocol's forward-compatibility rule.
     */
    public operator fun get(key: String): Cbor? =
        entries?.firstOrNull { (it.key as? Text)?.value == key }?.value

    /**
     * The integer, as a 64-bit Long. The twin of Swift's `int64`, and of
     * Swift's `int` too, since Swift's Int is 64 bits: read times in
     * milliseconds, sequence numbers and anything that can pass 2^31 here.
     */
    public val int64: Long?
        get() = when (this) {
            is Unsigned -> if (value <= Long.MAX_VALUE.toULong()) value.toLong() else null
            is Negative -> if (value <= Long.MAX_VALUE.toULong()) -1L - value.toLong() else null
            is Double -> if (value == floor(value) && abs(value) < 9.2e18) value.toLong() else null
            is Tagged -> value.int64
            else -> null
        }

    /**
     * [int64] when it fits 32 bits, else null. Swift has no twin: it stands
     * for Swift's `int` (64 bits) only where the value is known to be small,
     * a count or a percentage. Never read a time or a sequence number with it.
     */
    public val int32: Int?
        get() = int64?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

    public val double: kotlin.Double?
        get() = when (this) {
            is Unsigned -> value.toDouble()
            is Negative -> -1.0 - value.toDouble()
            is Double -> value
            is Tagged -> value.double
            else -> null
        }

    public val string: String? get() = (this as? Text)?.value

    /** A copy of the byte string, or null. */
    public val byteString: ByteArray? get() = (this as? Bytes)?.value

    public val bool: Boolean? get() = (this as? Bool)?.value

    public val array: List<Cbor>? get() = (this as? Array)?.items

    public val entries: List<Entry>? get() = null

    public val isNull: Boolean get() = this == Null || this == Undefined

    /**
     * A text-keyed map as a map. Non-text keys are dropped; a duplicate
     * keeps the first, though the box never sends one.
     */
    public val textMap: kotlin.collections.Map<String, Cbor>?
        get() {
            val entries = entries ?: return null
            val out = LinkedHashMap<String, Cbor>()
            for (e in entries) {
                val key = e.key
                if (key is Text && key.value !in out) out[key.value] = e.value
            }
            return out
        }

    public val stringArray: List<String>? get() = array?.mapNotNull { it.string }

    // Building

    public companion object {
        public val EMPTY_MAP: Cbor = Map(emptyList())

        public fun int(v: Long): Cbor = if (v >= 0) Unsigned(v.toULong()) else Negative((-1L - v).toULong())

        public fun int(v: Int): Cbor = int(v.toLong())

        /**
         * A time in whole milliseconds. The box decodes every time into an
         * int64 and refuses a fraction, where JavaScript's clock never has one.
         * Halves round away from zero, as Swift's `rounded()` does.
         *
         * Throws [IllegalArgumentException] for NaN, an infinity or a value
         * past a Long, where Swift's `Int64(_:)` traps. Clamping instead would
         * send a NaN time as 0 and make an overflowing expiry never expire.
         */
        public fun ms(v: kotlin.Double): Cbor {
            val whole = roundHalfAway(v)
            // -2^63 is a Long, 2^63 is not; NaN fails both comparisons.
            require(whole >= -9.223372036854775808e18 && whole < 9.223372036854775808e18) { "time $v ms does not fit a Long" }
            return int(whole.toLong())
        }

        /**
         * A number as JavaScript would put it on the wire: an integer when it
         * is one, a double otherwise. The web app sends `hz: 1` and `hz: 0.2`,
         * and the box reads either into a float.
         */
        public fun number(v: kotlin.Double): Cbor =
            if (v == floor(v) && abs(v) < 9_007_199_254_740_992.0) int(v.toLong()) else Double(v)

        /** A text-keyed map, in the order given. */
        public fun map(vararg pairs: Pair<String, Cbor>): Cbor = map(pairs.asList())

        public fun map(pairs: List<Pair<String, Cbor>>): Cbor = Map(pairs.map { Entry(Text(it.first), it.second) })

        private fun roundHalfAway(v: kotlin.Double): kotlin.Double {
            val whole = truncate(v)
            return if (abs(v - whole) >= 0.5) whole + (if (v < 0) -1.0 else 1.0) else whole
        }
    }
}

// Encoding

/** The value's bytes, deterministic: the same value gives the same bytes on every client. */
public fun encodeCbor(value: Cbor): ByteArray {
    val out = CborOut()
    out.value(value)
    return out.toByteArray()
}

private class CborOut {
    private var buf = ByteArray(64)
    private var size = 0

    fun toByteArray(): ByteArray = buf.copyOf(size)

    fun value(value: Cbor) {
        when (value) {
            is Cbor.Unsigned -> head(0, value.value)
            is Cbor.Negative -> head(1, value.value)
            is Cbor.Bytes -> {
                head(2, value.raw.size.toULong())
                bytes(value.raw)
            }
            is Cbor.Text -> {
                val utf8 = value.value.encodeToByteArray()
                head(3, utf8.size.toULong())
                bytes(utf8)
            }
            is Cbor.Array -> {
                head(4, value.items.size.toULong())
                for (i in value.items) value(i)
            }
            is Cbor.Map -> {
                head(5, value.entries.size.toULong())
                for (e in value.entries) {
                    value(e.key)
                    value(e.value)
                }
            }
            is Cbor.Tagged -> {
                head(6, value.tag)
                value(value.value)
            }
            is Cbor.Bool -> byte(if (value.value) 0xf5 else 0xf4)
            Cbor.Null -> byte(0xf6)
            Cbor.Undefined -> byte(0xf7)
            is Cbor.Double -> double(value.value)
        }
    }

    private fun head(major: Int, n: ULong) {
        val m = major shl 5
        when {
            n < 24uL -> byte(m or n.toInt())
            n <= 0xffuL -> {
                byte(m or 24)
                byte(n.toInt())
            }
            n <= 0xffffuL -> {
                byte(m or 25)
                big(n, 2)
            }
            n <= 0xffff_ffffuL -> {
                byte(m or 26)
                big(n, 4)
            }
            else -> {
                byte(m or 27)
                big(n, 8)
            }
        }
    }

    // Shortest form that keeps the value exactly, as preferred serialisation
    // asks. Lengths never matter to lane 0, which is padded, but agreeing
    // with the other encoders byte for byte is what makes a vector test
    // worth having.
    private fun double(d: kotlin.Double) {
        val f = d.toFloat()
        if (f.toDouble() == d || d.isNaN()) {
            val half = float16Bits(f)
            if (half != null) {
                byte(0xf9)
                big(half.toULong(), 2)
            } else {
                byte(0xfa)
                big(f.toRawBits().toUInt().toULong(), 4)
            }
        } else {
            byte(0xfb)
            big(d.toRawBits().toULong(), 8)
        }
    }

    private fun big(n: ULong, count: Int) {
        for (i in count - 1 downTo 0) byte((n shr (8 * i)).toInt())
    }

    private fun byte(b: Int) {
        ensure(1)
        buf[size++] = b.toByte()
    }

    private fun bytes(b: ByteArray) {
        ensure(b.size)
        b.copyInto(buf, size)
        size += b.size
    }

    private fun ensure(more: Int) {
        if (size + more > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + more))
    }
}

/**
 * The IEEE half-precision bits for a float that half precision holds
 * exactly, or null when it would lose anything.
 */
private fun float16Bits(f: Float): Int? {
    if (f.isNaN()) return 0x7e00
    val bits = f.toRawBits()
    val sign = (bits ushr 16) and 0x8000
    val exp = (bits ushr 23) and 0xff
    val mant = bits and 0x7f_ffff
    if (exp == 0xff) return sign or 0x7c00 // infinity
    if (exp == 0 && mant == 0) return sign
    val e = exp - 127
    if (e in -14..15) {
        // Normal half: 10 mantissa bits.
        if (mant and 0x1fff != 0) return null
        return sign or ((e + 15) shl 10) or (mant ushr 13)
    }
    if (e in -24 until -14) {
        // Subnormal half.
        val full = mant or 0x80_0000
        val shift = -e - 14 + 13
        if (full and ((1 shl shift) - 1) != 0) return null
        return sign or (full ushr shift)
    }
    return null
}

// Decoding

/**
 * Decode exactly one value. Trailing bytes are an error: a frame's payload
 * length is explicit, so anything left over means the length was wrong.
 */
public fun decodeCbor(bytes: ByteArray): Cbor = decodeCbor(bytes, 0, bytes.size)

/** Decode the one value in `bytes[from until to]`, without copying the slice first. */
internal fun decodeCbor(bytes: ByteArray, from: Int, to: Int): Cbor {
    val reader = CborReader(bytes, from, to)
    val value = reader.read(0)
    if (reader.at != to) throw Cbor.DecodeException("${to - reader.at} trailing bytes")
    return value
}

private class CborReader(private val bytes: ByteArray, var at: Int, private val end: Int) {
    private fun fail(message: String): Nothing = throw Cbor.DecodeException(message)

    private fun remaining(): Int = end - at

    private fun byte(): Int {
        if (at >= end) fail("unexpected end")
        return bytes[at++].toInt() and 0xff
    }

    private fun take(n: Int): ByteArray {
        if (n < 0 || n > remaining()) fail("unexpected end")
        return bytes.copyOfRange(at, at + n).also { at += n }
    }

    private fun bigEndian(count: Int): ULong {
        if (count > remaining()) fail("unexpected end")
        var n = 0uL
        repeat(count) { n = n shl 8 or (bytes[at++].toULong() and 0xffuL) }
        return n
    }

    private fun argument(info: Int): ULong = when (info) {
        in 0 until 24 -> info.toULong()
        24 -> byte().toULong()
        25 -> bigEndian(2)
        26 -> bigEndian(4)
        27 -> bigEndian(8)
        else -> fail("reserved additional info $info")
    }

    private fun count(n: ULong): Int {
        if (n > remaining().toULong()) fail("length $n overruns the input")
        return n.toInt()
    }

    fun read(depth: Int): Cbor {
        // Deep enough for every message in the protocol, shallow enough that
        // a hostile frame cannot exhaust the stack.
        if (depth >= MAX_DEPTH) fail("nested too deeply")
        val initial = byte()
        val major = initial ushr 5
        val info = initial and 0x1f

        if (info == 31) return readIndefinite(major, depth)

        return when (major) {
            0 -> Cbor.Unsigned(argument(info))
            1 -> Cbor.Negative(argument(info))
            2 -> Cbor.Bytes(take(count(argument(info))))
            3 -> Cbor.Text(utf8(take(count(argument(info)))))
            4 -> {
                val n = argument(info)
                if (n > remaining().toULong()) fail("array overruns the input")
                Cbor.Array(List(n.toInt()) { read(depth + 1) })
            }
            5 -> {
                val n = argument(info)
                if (n > remaining().toULong()) fail("map overruns the input")
                val entries = ArrayList<Cbor.Entry>(n.toInt())
                repeat(n.toInt()) { entries.addEntry(read(depth + 1), read(depth + 1)) }
                Cbor.Map(entries)
            }
            6 -> {
                val tag = argument(info)
                Cbor.Tagged(tag, read(depth + 1))
            }
            else -> when (info) {
                20 -> Cbor.Bool(false)
                21 -> Cbor.Bool(true)
                22 -> Cbor.Null
                23 -> Cbor.Undefined
                25 -> Cbor.Double(halfToFloat(bigEndian(2).toInt()).toDouble())
                26 -> Cbor.Double(Float.fromBits(bigEndian(4).toInt()).toDouble())
                27 -> Cbor.Double(kotlin.Double.fromBits(bigEndian(8).toLong()))
                24 -> {
                    byte()
                    Cbor.Undefined
                }
                else -> if (info < 20) Cbor.Undefined else fail("unsupported simple value $info")
            }
        }
    }

    private fun readIndefinite(major: Int, depth: Int): Cbor = when (major) {
        2, 3 -> {
            val chunks = java.io.ByteArrayOutputStream()
            while (!atBreak()) {
                when (val chunk = read(depth + 1)) {
                    is Cbor.Bytes -> if (major == 2) chunks.write(chunk.raw) else fail("mixed chunk in an indefinite string")
                    is Cbor.Text -> if (major == 3) chunks.write(chunk.value.encodeToByteArray()) else fail("mixed chunk in an indefinite string")
                    else -> fail("mixed chunk in an indefinite string")
                }
            }
            if (major == 2) Cbor.Bytes(chunks.toByteArray()) else Cbor.Text(utf8(chunks.toByteArray()))
        }
        4 -> {
            val items = ArrayList<Cbor>()
            while (!atBreak()) items.add(read(depth + 1))
            Cbor.Array(items)
        }
        5 -> {
            val entries = ArrayList<Cbor.Entry>()
            while (!atBreak()) entries.addEntry(read(depth + 1), read(depth + 1))
            Cbor.Map(entries)
        }
        else -> fail("indefinite length on major type $major")
    }

    /** Steps over a break byte when one is next. */
    private fun atBreak(): Boolean {
        if (at < end && bytes[at] == 0xff.toByte()) {
            at++
            return true
        }
        return false
    }

    private fun MutableList<Cbor.Entry>.addEntry(key: Cbor, value: Cbor) {
        // Two claims about one field, and no safe way to pick: the box
        // refuses these too.
        if (any { sameKey(it.key, key) }) fail("duplicate map key")
        add(Cbor.Entry(key, value))
    }

    /**
     * UTF-8 text, refused when malformed. Swift's decoder drops one leading
     * byte order mark, so this does too, and both read the same string.
     */
    private fun utf8(raw: ByteArray): String {
        val start = if (raw.size >= 3 && raw[0] == 0xEF.toByte() && raw[1] == 0xBB.toByte() && raw[2] == 0xBF.toByte()) 3 else 0
        return try {
            raw.decodeToString(start, raw.size, throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            fail("text is not UTF-8")
        }
    }

    private companion object {
        const val MAX_DEPTH = 64
    }
}

/**
 * Key equality as Swift's `==` on its CBOR enum has it: doubles compare as
 * numbers, so 0.0 and -0.0 are one key and NaN is never a duplicate.
 * Text keys compare by code unit, as Go and TypeScript compare bytes, where
 * Swift's `String ==` treats canonically equivalent text as equal: two keys
 * that differ only by Unicode normalisation are a duplicate in Swift and not here.
 */
private fun sameKey(a: Cbor, b: Cbor): Boolean = when {
    a is Cbor.Double && b is Cbor.Double -> a.value == b.value
    a is Cbor.Array && b is Cbor.Array ->
        a.items.size == b.items.size && a.items.indices.all { sameKey(a.items[it], b.items[it]) }
    a is Cbor.Map && b is Cbor.Map ->
        a.entries.size == b.entries.size &&
            a.entries.indices.all { sameKey(a.entries[it].key, b.entries[it].key) && sameKey(a.entries[it].value, b.entries[it].value) }
    a is Cbor.Tagged && b is Cbor.Tagged -> a.tag == b.tag && sameKey(a.value, b.value)
    else -> a == b
}

private fun halfToFloat(h: Int): Float {
    val sign = if (h and 0x8000 != 0) -1f else 1f
    val exp = (h ushr 10) and 0x1f
    val mant = (h and 0x3ff).toFloat()
    return when (exp) {
        0 -> sign * Math.scalb(mant, -24)
        31 -> if (mant == 0f) sign * Float.POSITIVE_INFINITY else Float.NaN
        else -> sign * (1 + mant / 1024) * Math.scalb(1f, exp - 15)
    }
}
