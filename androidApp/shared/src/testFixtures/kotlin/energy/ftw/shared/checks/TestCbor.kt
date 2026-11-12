package energy.ftw.shared.checks

/** Just enough CBOR to write events, in the order given: the twin of TestCBOR in PushAlertTests.swift. */
public sealed class TestCbor {
    public class U(public val n: ULong) : TestCbor()

    public class Neg(public val n: ULong) : TestCbor()

    public class B(public val b: ByteArray) : TestCbor()

    public class T(public val s: String) : TestCbor()

    /** Text whose bytes are given as they are, UTF-8 or not. Swift's helper has no twin; the device check needs it. */
    public class RawText(public val utf8: ByteArray) : TestCbor()

    public class A(public val items: List<TestCbor>) : TestCbor()

    public class M(public val pairs: List<Pair<String, TestCbor>>) : TestCbor()

    public val encoded: ByteArray
        get() = when (this) {
            is U -> head(0, n)
            is Neg -> head(1, n)
            is B -> head(2, b.size.toULong()) + b
            is T -> RawText(s.encodeToByteArray()).encoded
            is RawText -> head(3, utf8.size.toULong()) + utf8
            is A -> items.fold(head(4, items.size.toULong())) { acc, item -> acc + item.encoded }
            is M -> pairs.fold(head(5, pairs.size.toULong())) { acc, (k, v) -> acc + T(k).encoded + v.encoded }
        }

    private fun head(major: Int, n: ULong): ByteArray {
        val m = major shl 5
        val (info, count) = when {
            n < 24uL -> return byteArrayOf((m or n.toInt()).toByte())
            n <= 0xffuL -> 24 to 1
            n <= 0xffffuL -> 25 to 2
            n <= 0xffff_ffffuL -> 26 to 4
            else -> 27 to 8
        }
        return byteArrayOf((m or info).toByte()) + ByteArray(count) { (n shr (8 * (count - 1 - it))).toByte() }
    }
}
