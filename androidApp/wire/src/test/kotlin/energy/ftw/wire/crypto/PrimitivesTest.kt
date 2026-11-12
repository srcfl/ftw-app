package energy.ftw.wire.crypto

import energy.ftw.wire.checks.KnownAnswers
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

/** The primitives against their RFCs, and the edges Swift's CryptoKit sets. */
class PrimitivesTest {
    @Test
    fun sha256Fips180() = KnownAnswers.sha256Fips180()

    @Test
    fun x25519Rfc7748() = KnownAnswers.x25519Rfc7748()

    @Test
    fun x25519RefusesLowOrderPoints() = KnownAnswers.x25519RefusesLowOrderPoints()

    @Test
    fun chaCha20Poly1305Rfc8439() = KnownAnswers.chaCha20Poly1305Rfc8439()

    @Test
    fun hkdfRfc5869() = KnownAnswers.hkdfRfc5869()

    @Test
    fun aes256GcmSpec() = KnownAnswers.aes256GcmSpec()

    @Test
    fun keysAreThirtyTwoBytes() {
        val e = assertFailsWith<Primitives.CryptoException> { Primitives.keyPairFromSecret(ByteArray(31)) }
        assertEquals("static key is 31 bytes, need 32", e.message)
        assertFailsWith<Primitives.CryptoException> { Primitives.x25519(ByteArray(32), ByteArray(33)) }
        assertFailsWith<Primitives.CryptoException> { Primitives.chachaSeal(ByteArray(16), ByteArray(12), ByteArray(0), ByteArray(0)) }
        assertFailsWith<Primitives.CryptoException> { Primitives.chachaSeal(ByteArray(32), ByteArray(8), ByteArray(0), ByteArray(0)) }
    }

    @Test
    fun aKeyPairHandsOutCopies() {
        val pair = Primitives.generateKeyPair()
        val pub = pair.publicKey
        pub[0] = (pub[0].toInt() xor 1).toByte()
        assertNotEquals(pub.hex, pair.publicKey.hex)
        assertEquals("KeyPair(publicKey=${pair.publicKey.hex})", pair.toString())
        val secret = bytesFromHex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val fromSecret = Primitives.keyPairFromSecret(secret)
        secret.fill(0)
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", fromSecret.publicKey.hex)
        assertEquals("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a", fromSecret.secretKey.hex)
    }

    @Test
    fun anEmptyHmacKeyIsAKeyOfZeros() {
        // CryptoKit takes an empty key; the JCA does not, so the port passes zeros.
        val data = byteArrayOf(1, 2, 3)
        assertContentEquals(Primitives.hmacSha256(ByteArray(32), data), Primitives.hmacSha256(ByteArray(0), data))
        // RFC 4231 test case 2 pins the HMAC itself.
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            Primitives.hmacSha256("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray()).hex,
        )
    }

    @Test
    fun aesGcmOpensWhatItSealsAndRefusesATamperedTag() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(12) { (0xa0 + it).toByte() }
        val ad = "vault".encodeToByteArray()
        val sealed = Primitives.aesGcmSeal(key, nonce, ad, "secret".encodeToByteArray())
        assertEquals(6 + 16, sealed.size)
        assertEquals("secret", Primitives.aesGcmOpen(key, nonce, ad, sealed).decodeToString())
        sealed[sealed.size - 1] = (sealed[sealed.size - 1].toInt() xor 1).toByte()
        assertFailsWith<Primitives.CryptoException> { Primitives.aesGcmOpen(key, nonce, ad, sealed) }
        assertFailsWith<Primitives.CryptoException> { Primitives.aesGcmOpen(key, nonce, ad, ByteArray(15)) }
    }

    @Test
    fun aesGcmTakesTheNoncesCryptoKitTakes() {
        val key = ByteArray(16)
        assertFailsWith<Primitives.CryptoException> { Primitives.aesGcmSeal(key, ByteArray(8), plaintext = byteArrayOf(1)) }
        val sealed = Primitives.aesGcmSeal(key, ByteArray(16), plaintext = byteArrayOf(1))
        assertContentEquals(byteArrayOf(1), Primitives.aesGcmOpen(key, ByteArray(16), ciphertext = sealed))
        // NIST's GCM test case 2: a zero key, nonce and block.
        assertEquals(
            "0388dace60b6a392f328c2b971b2fe78ab6e47d42cec13bdf53a67b21257bddf",
            Primitives.aesGcmSeal(key, ByteArray(12), plaintext = ByteArray(16)).hex,
        )
    }
}
