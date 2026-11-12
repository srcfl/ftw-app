package energy.ftw.wire.protocol

import energy.ftw.wire.checks.CborChecks
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The twin of CBORTests in FrameTests.swift, test for test, then the edges the port must keep. */
class CborTest {
    // The web app's own bytes, as the Kotlin suite pinned them.
    @Test
    fun encodesTheAppsOwnHello() {
        val hello = Cbor.map(
            "t" to Cbor.Text("hello"),
            "b" to Cbor.map(
                "proto" to Cbor.map("min" to Cbor.int(0), "max" to Cbor.int(1)),
                "app" to Cbor.map("build" to Cbor.Text("test"), "ua" to Cbor.Text("pwa")),
                "locales" to Cbor.Array(listOf(Cbor.Text("sv"))),
            ),
        )
        assertEquals(
            "a261746568656c6c6f6162a36570726f746fa2636d696e00636d61780163617070a2656275696c64647465737462756163707761676c6f63616c657381627376",
            encodeCbor(hello).hex,
        )
    }

    @Test
    fun encodesSub() {
        val sub = Cbor.map("t" to Cbor.Text("sub"), "b" to Cbor.map("bucket" to Cbor.int(512), "hz" to Cbor.number(1.0)))
        assertEquals("a26174637375626162a2666275636b657419020062687a01", encodeCbor(sub).hex)
    }

    @Test
    fun floatsTakeTheShortestExactForm() {
        // What cbor2, the web app's encoder, writes for the same numbers.
        assertEquals("a162687afb3fc999999999999a", encodeCbor(Cbor.map("hz" to Cbor.number(0.2))).hex)
        assertEquals("a162687af93e00", encodeCbor(Cbor.map("hz" to Cbor.number(1.5))).hex)
        assertEquals("a16176f93800", encodeCbor(Cbor.map("v" to Cbor.number(0.5))).hex)
        assertEquals("a1617622", encodeCbor(Cbor.map("v" to Cbor.number(-3.0))).hex)
        assertEquals("a161761b00000002540be400", encodeCbor(Cbor.map("v" to Cbor.number(1e10))).hex)
        assertEquals("a161761b0000000100000000", encodeCbor(Cbor.map("v" to Cbor.number(4_294_967_296.0))).hex)
    }

    @Test
    fun roundTripsEveryKind() {
        val value = Cbor.map(
            "u" to Cbor.int(UInt.MAX_VALUE.toLong() + 5),
            "n" to Cbor.int(-1_000_000),
            "b" to Cbor.Bytes(byteArrayOf(0, 1, 2, -1)),
            "s" to Cbor.Text("åäö"),
            "a" to Cbor.Array(listOf(Cbor.Bool(true), Cbor.Bool(false), Cbor.Null)),
            "d" to Cbor.Double(0.1),
            "f" to Cbor.Double(3.5),
        )
        val decoded = decodeCbor(encodeCbor(value))
        assertEquals(value, decoded)
        assertEquals(-1_000_000L, decoded["n"]?.int64)
        assertEquals(3.5, decoded["f"]?.double)
    }

    @Test
    fun refusesDuplicateKeysAndTrailingBytes() {
        assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("a2617401617402")) }
        assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("0102")) }
    }

    @Test
    fun refusesLengthsPastTheInput() {
        assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("5bffffffffffffffff")) }
        assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("9bffffffffffffffff")) }
    }

    @Test
    fun readsIndefiniteLengths() {
        assertEquals(Cbor.Array(listOf(Cbor.int(1), Cbor.int(2))), decodeCbor(bytesFromHex("9f0102ff")))
        assertEquals(Cbor.int(1), decodeCbor(bytesFromHex("bf616101ff"))["a"])
    }

    // Beyond the Swift suite.

    @Test
    fun textIsStrictUtf8() = CborChecks.textIsStrictUtf8()

    @Test
    fun headsTakeTheShortestForm() {
        val cases = listOf(
            0L to "00", 23L to "17", 24L to "1818", 255L to "18ff", 256L to "190100", 65535L to "19ffff",
            65536L to "1a00010000", 4_294_967_295L to "1affffffff", Long.MAX_VALUE to "1b7fffffffffffffff",
            -1L to "20", -24L to "37", -25L to "3818", Long.MIN_VALUE to "3b7fffffffffffffff",
        )
        for ((v, hex) in cases) {
            assertEquals(hex, encodeCbor(Cbor.int(v)).hex, "$v")
            assertEquals(v, decodeCbor(bytesFromHex(hex)).int64)
        }
        assertEquals("1bffffffffffffffff", encodeCbor(Cbor.Unsigned(ULong.MAX_VALUE)).hex)
        assertNull(decodeCbor(bytesFromHex("1bffffffffffffffff")).int64)
        assertNull(decodeCbor(bytesFromHex("3bffffffffffffffff")).int64)
        assertEquals(-18446744073709551616.0, decodeCbor(bytesFromHex("3bffffffffffffffff")).double)
    }

    @Test
    fun halfAndSingleFormsRoundTrip() {
        val cases = listOf(
            0.0 to "f90000", -0.0 to "f98000", 1.0 to "f93c00", 65504.0 to "f97bff",
            5.960464477539063e-8 to "f90001", 6.103515625e-5 to "f90400",
            Double.POSITIVE_INFINITY to "f97c00", Double.NEGATIVE_INFINITY to "f9fc00", Double.NaN to "f97e00",
            100000.0 to "fa47c35000", 3.4028234663852886e38 to "fa7f7fffff",
            1.1 to "fb3ff199999999999a",
        )
        for ((v, hex) in cases) {
            assertEquals(hex, encodeCbor(Cbor.Double(v)).hex, "$v")
            assertEquals(Cbor.Double(v), decodeCbor(bytesFromHex(hex)), hex)
        }
    }

    @Test
    fun numbersAndTimesAreWholeWhereTheyCanBe() {
        assertEquals(Cbor.int(0), Cbor.number(-0.0))
        assertEquals(Cbor.Double(9_007_199_254_740_992.0), Cbor.number(9_007_199_254_740_992.0))
        assertEquals(Cbor.int(9_007_199_254_740_991), Cbor.number(9_007_199_254_740_991.0))
        assertEquals(Cbor.Double(Double.NaN), Cbor.number(Double.NaN))
        // Halves round away from zero, as Swift's rounded() does.
        assertEquals(Cbor.int(3), Cbor.ms(2.5))
        assertEquals(Cbor.int(-3), Cbor.ms(-2.5))
        assertEquals(Cbor.int(0), Cbor.ms(0.49999999999999994))
        assertEquals(Cbor.int(1_731_400_000_123), Cbor.ms(1_731_400_000_123.4))
    }

    /** Where Swift's Int64(_:) traps, ms throws: a NaN time is not 0, an overflowing expiry is not forever. */
    @Test
    fun aTimeThatIsNotALongThrows() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 9.223372036854775807e18, 1e19, -1e19)) {
            assertFailsWith<IllegalArgumentException>("$bad") { Cbor.ms(bad) }
        }
        // The edges that do fit: -2^63 exactly, and the largest double below 2^63.
        assertEquals(Cbor.int(Long.MIN_VALUE), Cbor.ms(-9.223372036854775808e18))
        assertEquals(Cbor.int(9_223_372_036_854_774_784), Cbor.ms(9.223372036854774784e18))
    }

    /** A list handed to Array or Map is copied: changing it afterwards changes no bytes. */
    @Test
    fun arraysAndMapsKeepTheirOwnLists() {
        val items = mutableListOf<Cbor>(Cbor.int(1))
        val array = Cbor.Array(items)
        val entries = mutableListOf(Cbor.Entry(Cbor.Text("a"), Cbor.int(1)))
        val map = Cbor.Map(entries)
        val before = encodeCbor(Cbor.Array(listOf(array, map))).hex
        items += Cbor.int(2)
        entries += Cbor.Entry(Cbor.Text("b"), Cbor.int(2))
        assertEquals(before, encodeCbor(Cbor.Array(listOf(array, map))).hex)
        assertEquals("828101a1616101", before)
    }

    @Test
    fun readersFollowSwift() {
        assertEquals(42L, Cbor.Double(42.0).int64)
        assertNull(Cbor.Double(42.5).int64)
        assertNull(Cbor.Double(9.3e18).int64)
        assertEquals(7L, Cbor.Tagged(1uL, Cbor.int(7)).int64)
        assertEquals(2.0, Cbor.Tagged(1uL, Cbor.Double(2.0)).double)
        // Swift's int is 64 bits; its twin is int64, and int32 is for small values only.
        assertEquals(3_000_000_000L, Cbor.int(3_000_000_000L).int64)
        assertEquals(1_731_400_000_123L, Cbor.int(1_731_400_000_123L).int64)
        assertNull(Cbor.int(3_000_000_000L).int32, "past 32 bits")
        assertEquals(-1, Cbor.int(-1).int32)
        assertEquals(Int.MIN_VALUE, Cbor.int(Int.MIN_VALUE.toLong()).int32)
        assertTrue(Cbor.Null.isNull && Cbor.Undefined.isNull)
        val map = Cbor.Map(
            listOf(
                Cbor.Entry(Cbor.Text("a"), Cbor.int(1)),
                Cbor.Entry(Cbor.int(5), Cbor.int(2)),
                Cbor.Entry(Cbor.Text("s"), Cbor.Array(listOf(Cbor.Text("x"), Cbor.int(1), Cbor.Text("y")))),
            ),
        )
        assertEquals(listOf("a", "s"), map.textMap?.keys?.toList())
        assertEquals(listOf("x", "y"), map["s"]?.stringArray)
        assertNull(map["missing"])
        assertNull(Cbor.Text("a")["a"])
    }

    @Test
    fun aByteStringKeepsItsOwnCopy() {
        val raw = byteArrayOf(1, 2, 3)
        val value = Cbor.Bytes(raw)
        raw[0] = 9
        assertContentEquals(byteArrayOf(1, 2, 3), value.value)
        value.value[1] = 9
        assertContentEquals(byteArrayOf(1, 2, 3), value.byteString)
        assertEquals(Cbor.Bytes(byteArrayOf(1, 2, 3)), value)
    }

    @Test
    fun duplicateKeysCompareAsSwiftDoes() {
        // 0.0 and -0.0 are one key; NaN is never equal to itself, so never a duplicate.
        assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("a2f9000001f9800002")) }
        decodeCbor(bytesFromHex("a2f97e0001f97e0002"))
        // 1.0 as a half and as a double are one key; 1 and 1.0 are not.
        assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("a2f93c0001fb3ff000000000000002")) }
        decodeCbor(bytesFromHex("a20101f93c0002"))
        // The same rule holds in a map of indefinite length.
        assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("bf616101616102ff")) }
    }

    @Test
    fun refusesWhatSwiftRefuses() {
        val refused = listOf(
            "" to "unexpected end",
            "1c" to "reserved additional info 28",
            "fc" to "unsupported simple value 28",
            "ff" to "indefinite length on major type 7",
            "1f" to "indefinite length on major type 0",
            "5f41016161ff" to "mixed chunk in an indefinite string",
            "9f01" to "unexpected end",
            "f900" to "unexpected end",
            "a1" to "map overruns the input",
            "a1f6" to "unexpected end",
            "a201020102" to "duplicate map key",
        )
        for ((hex, message) in refused) {
            assertEquals(message, assertFailsWith<Cbor.DecodeException>(hex) { decodeCbor(bytesFromHex(hex)) }.message, hex)
        }
        // 64 levels of nesting are too deep; 63 are not.
        decodeCbor(bytesFromHex("81".repeat(63) + "00"))
        assertEquals(
            "nested too deeply",
            assertFailsWith<Cbor.DecodeException> { decodeCbor(bytesFromHex("81".repeat(64) + "00")) }.message,
        )
    }

    @Test
    fun simpleValuesReadAsSwiftReadsThem() {
        assertEquals(Cbor.Bool(false), decodeCbor(bytesFromHex("f4")))
        assertEquals(Cbor.Bool(true), decodeCbor(bytesFromHex("f5")))
        assertEquals(Cbor.Null, decodeCbor(bytesFromHex("f6")))
        assertEquals(Cbor.Undefined, decodeCbor(bytesFromHex("f7")))
        assertEquals(Cbor.Undefined, decodeCbor(bytesFromHex("e0")))
        assertEquals(Cbor.Undefined, decodeCbor(bytesFromHex("f820")))
        assertEquals(Cbor.Bytes(byteArrayOf(1, 2, 3)), decodeCbor(bytesFromHex("5f4101420203ff")))
        assertEquals(Cbor.Text("ab"), decodeCbor(bytesFromHex("7f61616162ff")))
        assertEquals(Cbor.Tagged(1uL, Cbor.int(1_700_000_000)), decodeCbor(bytesFromHex("c11a6553f100")))
    }
}
