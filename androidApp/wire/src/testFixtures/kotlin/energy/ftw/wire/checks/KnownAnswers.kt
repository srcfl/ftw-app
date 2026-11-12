package energy.ftw.wire.checks

import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Known answers for the primitives, from their RFCs. The JVM tests and
 * :devicecheck both run these, so the JDK's JCA and Android's Conscrypt
 * answer the same questions.
 */
public object KnownAnswers {
    /** FIPS 180-2's "abc", and the empty string. */
    public fun sha256Fips180() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Primitives.sha256("abc".encodeToByteArray()).hex,
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Primitives.sha256(ByteArray(0)).hex,
        )
    }

    /** RFC 7748 section 5.2: two single vectors, the iterated vector to 1000, and section 6.1's exchange. */
    public fun x25519Rfc7748() {
        assertEquals(
            "c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552",
            Primitives.x25519(
                bytesFromHex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"),
                bytesFromHex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c"),
            ).hex,
        )
        // This u-coordinate has its top bit set, which X25519 must ignore.
        assertEquals(
            "95cbde9476e8907d7aade45cb4b873f88b595a68799fa152e6f8f7647aac7957",
            Primitives.x25519(
                bytesFromHex("4b66e9d4d1b4673c5ad22691957d6af5c11b6421e0ea01d42ca4169e7918ba0d"),
                bytesFromHex("e5210f12786811d3f4b7959d0538ae2c31dbe7106fc03c3efc4cd549c715a493"),
            ).hex,
        )

        // k and u start at 9; each round sets k to X25519(k, u) and u to the old k.
        var k = ByteArray(32).also { it[0] = 9 }
        var u = k.copyOf()
        for (round in 1..1000) {
            val next = Primitives.x25519(k, u)
            u = k
            k = next
            if (round == 1) assertEquals("422c8e7a6227d7bca1350b3e2bb7279f7897b87bb6854b783c60e80311ae3079", k.hex)
        }
        assertEquals("684cf59ba83309552800ef566f2f4d3c1c3887c49360e3875f2eb94d99532c51", k.hex)

        val alice = Primitives.keyPairFromSecret(bytesFromHex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a"))
        val bob = Primitives.keyPairFromSecret(bytesFromHex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb"))
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", alice.publicKey.hex)
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", bob.publicKey.hex)
        val shared = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"
        assertEquals(shared, Primitives.x25519(alice.secretKey, bob.publicKey).hex)
        assertEquals(shared, Primitives.x25519(bob.secretKey, alice.publicKey).hex)
    }

    /**
     * Points of small order give an all-zero secret with any key. Each must
     * throw, as it throws in Swift, whichever platform refuses it first.
     */
    public fun x25519RefusesLowOrderPoints() {
        val secret = bytesFromHex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4")
        for (point in LOW_ORDER_POINTS) {
            assertFailsWith<Primitives.CryptoException>(point) { Primitives.x25519(secret, bytesFromHex(point)) }
        }
    }

    /** RFC 8439 section 2.8.2 (seal) and appendix A.5 (open), and a tag that is one bit off. */
    public fun chaCha20Poly1305Rfc8439() {
        val key = bytesFromHex("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f")
        val nonce = bytesFromHex("070000004041424344454647")
        val ad = bytesFromHex("50515253c0c1c2c3c4c5c6c7")
        val plaintext = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
            .encodeToByteArray()
        val sealed = Primitives.chachaSeal(key, nonce, ad, plaintext)
        assertEquals(
            "d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d63dbea45e8ca9671282fafb69da92728b" +
                "1a71de0a9e060b2905d6a5b67ecd3b3692ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc" +
                "3ff4def08e4b7a9de576d26586cec64b6116" + "1ae10b594f09e26a7e902ecbd0600691",
            sealed.hex,
        )
        assertContentEquals(plaintext, Primitives.chachaOpen(key, nonce, ad, sealed))

        val a5 = Primitives.chachaOpen(
            key = bytesFromHex("1c9240a5eb55d38af333888604f6b5f0473917c1402b80099dca5cbc207075c0"),
            nonce = bytesFromHex("000000000102030405060708"),
            ad = bytesFromHex("f33388860000000000004e91"),
            ciphertext = bytesFromHex(
                "64a0861575861af460f062c79be643bd5e805cfd345cf389f108670ac76c8cb24c6cfc18755d43eea09ee94e382d26b0" +
                    "bdb7b73c321b0100d4f03b7f355894cf332f830e710b97ce98c8a84abd0b948114ad176e008d33bd60f982b1ff37c855" +
                    "9797a06ef4f0ef61c186324e2b3506383606907b6a7c02b0f9f6157b53c867e4b9166c767b804d46a59b5216cde7a4e9" +
                    "9040c5a40433225ee282a1b0a06c523eaf4534d7f83fa1155b0047718cbc546a0d072b04b3564eea1b422273f548271a" +
                    "0bb2316053fa76991955ebd63159434ecebb4e466dae5a1073a6727627097a1049e617d91d361094fa68f0ff77987130" +
                    "305beaba2eda04df997b714d6c6f2c29a6ad5cb4022b02709b" + "eead9d67890cbb22392336fea1851f38",
            ),
        )
        // "Internet-Drafts are draft documents valid for a maximum of six months ..."
        assertEquals(
            "496e7465726e65742d4472616674732061726520647261667420646f63756d656e74732076616c696420666f722061206d" +
                "6178696d756d206f6620736978206d6f6e74687320616e64206d617920626520757064617465642c207265706c616365" +
                "642c206f72206f62736f6c65746564206279206f7468657220646f63756d656e747320617420616e792074696d652e20" +
                "497420697320696e617070726f70726961746520746f2075736520496e7465726e65742d447261667473206173207265" +
                "666572656e6365206d6174657269616c206f7220746f2063697465207468656d206f74686572207468616e206173202f" +
                "e2809c776f726b20696e2070726f67726573732e2fe2809d",
            a5.hex,
        )

        val forged = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<Primitives.CryptoException> { Primitives.chachaOpen(key, nonce, ad, forged) }
    }

    /**
     * AES-256-GCM, test cases 13 to 16 of McGrew and Viega's GCM
     * specification (the NIST submission), each with a 12-byte nonce, the
     * only size Conscrypt takes and the size every Swift caller seals with.
     * Case 16 has associated data. Each sealed box opens again, and a tag
     * one bit off is refused.
     */
    public fun aes256GcmSpec() {
        val zeroKey = ByteArray(32)
        val zeroNonce = ByteArray(12)
        assertEquals("530f8afbc74536b9a963b4f1c4cb738b", Primitives.aesGcmSeal(zeroKey, zeroNonce, plaintext = ByteArray(0)).hex)
        assertEquals(
            "cea7403d4d606b6e074ec5d3baf39d18" + "d0d1c8a799996bf0265b98b5d48ab919",
            Primitives.aesGcmSeal(zeroKey, zeroNonce, plaintext = ByteArray(16)).hex,
        )

        val key = bytesFromHex("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308")
        val nonce = bytesFromHex("cafebabefacedbaddecaf888")
        val plaintext = bytesFromHex(
            "d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a72" +
                "1c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b391aafd255",
        )
        val ciphertext = "522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa" +
            "8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662898015ad"
        val case15 = Primitives.aesGcmSeal(key, nonce, plaintext = plaintext)
        assertEquals(ciphertext + "b094dac5d93471bdec1a502270e3cc6c", case15.hex)
        assertContentEquals(plaintext, Primitives.aesGcmOpen(key, nonce, ciphertext = case15))

        val ad = bytesFromHex("feedfacedeadbeeffeedfacedeadbeefabaddad2")
        val case16 = Primitives.aesGcmSeal(key, nonce, ad, plaintext.copyOf(60))
        assertEquals(ciphertext.take(120) + "76fc6ece0f4e1768cddf8853bb2d551b", case16.hex)
        assertContentEquals(plaintext.copyOf(60), Primitives.aesGcmOpen(key, nonce, ad, case16))

        val forged = case16.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<Primitives.CryptoException> { Primitives.aesGcmOpen(key, nonce, ad, forged) }
        assertFailsWith<Primitives.CryptoException> { Primitives.aesGcmOpen(key, nonce, ByteArray(0), case16) }
    }

    /** RFC 5869 appendix A.1 to A.3, the SHA-256 cases; A.3 has an empty salt. */
    public fun hkdfRfc5869() {
        val ikm = bytesFromHex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b")
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            Primitives.hkdf(ikm, bytesFromHex("000102030405060708090a0b0c"), bytesFromHex("f0f1f2f3f4f5f6f7f8f9"), 42).hex,
        )
        assertEquals(
            "b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c59045a99cac7827271cb41c65e590e09" +
                "da3275600c2f09b8367793a9aca3db71cc30c58179ec3e87c14c01d5c1f3434f1d87",
            Primitives.hkdf(
                ikm = ByteArray(80) { it.toByte() },
                salt = ByteArray(80) { (0x60 + it).toByte() },
                info = ByteArray(80) { (0xb0 + it).toByte() },
                length = 82,
            ).hex,
        )
        assertEquals(
            "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8",
            Primitives.hkdf(ikm, ByteArray(0), ByteArray(0), 42).hex,
        )
    }

    /**
     * The u-coordinates of small order, and the same reduced mod p: 0, 1,
     * two points of order 8, p - 1, p and p + 1.
     */
    private val LOW_ORDER_POINTS = listOf(
        "0000000000000000000000000000000000000000000000000000000000000000",
        "0100000000000000000000000000000000000000000000000000000000000000",
        "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
        "5f9c95bca3508c24b1d0b1559c83ef5b04445cc4581c8e86d8224eddd09f1157",
        "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
        "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
        "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
    )
}
