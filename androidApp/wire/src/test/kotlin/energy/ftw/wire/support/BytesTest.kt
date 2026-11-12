package energy.ftw.wire.support

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BytesTest {
    @Test
    fun hexReadsLikeSwiftAndWritesLowercase() {
        assertContentEquals(byteArrayOf(0x0a, 0xbc.toByte(), 0xde.toByte()), bytesFromHex("0aBC de"))
        // Anything that is not a hex digit is skipped, and an odd last digit is dropped.
        assertContentEquals(byteArrayOf(0x12, 0x34), bytesFromHex("12:34:5"))
        assertEquals("00ff7f80", byteArrayOf(0, -1, 0x7f, -0x80).hex)
        assertEquals("", ByteArray(0).hex)
    }

    @Test
    fun concatJoinsInOrder() {
        assertContentEquals(byteArrayOf(1, 2, 3), concat(byteArrayOf(1), ByteArray(0), byteArrayOf(2, 3)))
    }

    @Test
    fun constantTimeEqualComparesContent() {
        assertTrue(constantTimeEqual(byteArrayOf(1, 2), byteArrayOf(1, 2)))
        assertFalse(constantTimeEqual(byteArrayOf(1, 2), byteArrayOf(1, 3)))
        assertFalse(constantTimeEqual(byteArrayOf(1, 2), byteArrayOf(1)))
    }

    @Test
    fun countersAreBigEndian() {
        assertEquals("0102030405060708", 0x0102030405060708uL.bigEndianBytes().hex)
        assertEquals(ULong.MAX_VALUE, readBigEndian(ByteArray(8) { -1 }, 0, 8))
    }

    @Test
    fun randomBytesAndWipe() {
        val bytes = randomBytes(32)
        assertEquals(32, bytes.size)
        wipe(bytes)
        assertTrue(bytes.all { it == 0.toByte() })
    }
}
