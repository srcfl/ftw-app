package energy.ftw.shared.checks

import energy.ftw.shared.crypto.P256
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P-256 known answers and refusals. The JVM tests and :devicecheck both run
 * these, so the JDK's JCA and Android's Conscrypt answer the same
 * questions. What is accepted and refused was checked against CryptoKit.
 */
public object P256Checks {
    // RFC 6979 appendix A.2.5: the P-256 key.
    private const val X = "c9afa9d845ba75166b5c215767b1d6934e50c3db36e89b127b8a622b120f6721"
    private const val U = "04" +
        "60fed4ba255a9d31c961eb74c6356d68c049b8923b61fa6ce669622e60f29fb6" +
        "7903fe1008b8bc99a41ae9e95628bc64f2f1b20c2d7e9f5177a3c294d4462299"

    // Its deterministic signatures with SHA-256. The s of "sample" is high.
    private const val SAMPLE_R = "efd48b2aacb6a8fd1140dd9cd45e81d69d2c877b56aaf991c34d0ea84eaf3716"
    private const val SAMPLE_S = "f7cb1c942d657c41d436c7a1b6e29f65f3e900dbb9aff4064dc4ab2f843acda8"
    private const val TEST_R = "f1abb023518351cd71d881567b1ea663ed3efcf6c5132b354f28d3b0b7d38367"
    private const val TEST_S = "019f4113742a2b14bd25926b49c649155f267e60d3814b4c0cc84250e46f0083"

    /** The group order n, and n - 1. */
    private const val N = "ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551"
    private const val N_MINUS_1 = "ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632550"

    /** The base point G, the public key of the scalar 1. */
    private const val G = "04" +
        "6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296" +
        "4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5"

    /**
     * RFC 6979 A.2.5: the key derives its public key, and both signatures
     * verify. "sample" has a high s, which CryptoKit accepts, and so does
     * its low-s twin n - s. A changed message or key does not verify.
     */
    public fun rfc6979() {
        val key = P256.SigningKey(hexBytes(X))
        assertEquals(U, key.publicKey.hex)
        val u = hexBytes(U)
        val sample = "sample".encodeToByteArray()
        assertTrue(P256.verify(u, sample, hexBytes(SAMPLE_R + SAMPLE_S)))
        assertTrue(P256.verify(u, "test".encodeToByteArray(), hexBytes(TEST_R + TEST_S)))
        val lowS = (java.math.BigInteger(N, 16) - java.math.BigInteger(SAMPLE_S, 16)).toString(16).padStart(64, '0')
        assertTrue(P256.verify(u, sample, hexBytes(SAMPLE_R + lowS)))
        assertFalse(P256.verify(u, "Sample".encodeToByteArray(), hexBytes(SAMPLE_R + SAMPLE_S)))
        assertFalse(P256.verify(hexBytes(G), sample, hexBytes(SAMPLE_R + SAMPLE_S)))
    }

    /** The software key signs, and what it signs verifies with its key alone and over its message alone. */
    public fun signThenVerify() {
        val one = P256.SigningKey(hexBytes("00".repeat(31) + "01"))
        assertEquals(G, one.publicKey.hex)
        val keys = listOf(P256.SigningKey(hexBytes(X)), one, P256.SigningKey(hexBytes(N_MINUS_1)))
        for (key in keys) {
            for (message in listOf(ByteArray(0), "ftw".encodeToByteArray(), ByteArray(1000) { it.toByte() })) {
                val sig = key.sign(message)
                assertEquals(64, sig.size)
                assertTrue(P256.verify(key.publicKey, message, sig))
                assertContentEquals(sig, P256.derToRaw(P256.rawToDer(sig)))
                assertFalse(P256.verify(key.publicKey, message + 0, sig))
                for (other in keys.filter { it !== key }) assertFalse(P256.verify(other.publicKey, message, sig))
                val flipped = sig.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
                assertFalse(P256.verify(key.publicKey, message, flipped))
            }
        }
    }

    /** Raw to DER and back: leading zeros dropped and restored, a zero byte before a high bit. */
    public fun conversions() {
        val small = "00".repeat(31) + "01"
        assertEquals("3026020101022100$N_MINUS_1", P256.rawToDer(hexBytes(small + N_MINUS_1)).hex)
        val r = "00ff" + "11".repeat(30)
        val s = "0000" + "7f" + "22".repeat(29)
        val der = "3042" + "022000ff" + "11".repeat(30) + "021e7f" + "22".repeat(29)
        assertEquals(der, P256.rawToDer(hexBytes(r + s)).hex)
        assertEquals(r + s, P256.derToRaw(hexBytes(der)).hex)
        assertEquals(small + N_MINUS_1, P256.derToRaw(hexBytes("3026020101022100$N_MINUS_1")).hex)
        assertEquals(SAMPLE_R + SAMPLE_S, P256.derToRaw(P256.rawToDer(hexBytes(SAMPLE_R + SAMPLE_S))).hex)
    }

    /** Every refusal: lengths, zero, the order and past it, and DER that is not strict. */
    public fun refusals() {
        val u = hexBytes(U)
        val sample = "sample".encodeToByteArray()
        val good = SAMPLE_R + SAMPLE_S
        val zero = "00".repeat(32)
        val ff = "ff".repeat(32)
        for (raw in listOf(good.dropLast(2), good + "00", "", zero + SAMPLE_S, SAMPLE_R + zero, N + SAMPLE_S, SAMPLE_R + N, ff + SAMPLE_S, SAMPLE_R + ff)) {
            assertFailsWith<P256.P256Exception>(raw) { P256.rawToDer(hexBytes(raw)) }
            assertFalse(P256.verify(u, sample, hexBytes(raw)), raw)
        }
        val rDer = "022100$SAMPLE_R"
        val sDer = "022100$SAMPLE_S"
        assertContentEquals(hexBytes(good), P256.derToRaw(hexBytes("3046$rDer$sDer")))
        for (der in listOf(
            "",
            "3146$rDer$sDer", // not a SEQUENCE
            "3046$rDer${sDer}00", // a byte after it
            "3045$rDer$sDer", // a length that does not reach the end
            "308146$rDer$sDer", // a long-form length
            "3047${rDer}02220000$SAMPLE_S", // s with a leading zero it does not need
            "304702220000$SAMPLE_R$sDer", // r the same
            "30450220$SAMPLE_R$sDer", // r negative: its top bit is set
            "3006020100020101", // r zero
            "3006020101020100", // s zero
            "3024020101021f" + "00".repeat(31), // s zero, padded
            "3026020101022100$N", // s equal to n
            "3026020101022200$N_MINUS_1", // an INTEGER that runs past the end
            "3049$rDer${sDer}020101", // a third INTEGER
            "3025${rDer}0200", // an empty INTEGER
            "3046${rDer.replaceFirst("02", "04")}$sDer", // r not an INTEGER
        )) {
            assertFailsWith<P256.P256Exception>(der) { P256.derToRaw(hexBytes(der)) }
        }

        // Keys: lengths, the compressed form, a point off the curve, coordinates of p or more.
        val p = "ffffffff00000001000000000000000000000000ffffffffffffffffffffffff"
        val offCurve = u.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }
        for (key in listOf(ByteArray(0), u.copyOf(64), u + 0, hexBytes("02" + U.substring(2, 66)), offCurve, ByteArray(65) { 4 },
            hexBytes("04$p" + U.substring(66)), hexBytes("04" + U.substring(2, 66) + p), hexBytes("05" + U.substring(2)),
        )) {
            assertFalse(P256.isPublicKey(key), key.hex)
            assertFalse(P256.verify(key, sample, hexBytes(good)), key.hex)
        }
        assertTrue(P256.isPublicKey(u))

        // Scalars: lengths, zero, the order and past it.
        for (scalar in listOf("", "01".repeat(31), "01".repeat(33), zero, N, ff)) {
            assertFailsWith<P256.P256Exception>(scalar) { P256.SigningKey(hexBytes(scalar)) }
        }
    }
}
