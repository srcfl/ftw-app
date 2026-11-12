package energy.ftw.wire.crypto

import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.concat
import energy.ftw.wire.support.hex
import energy.ftw.wire.support.randomBytes
import energy.ftw.wire.support.wipe
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.Provider
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.NoSuchPaddingException
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The primitives the protocol needs, from the platform's own JCA.
 *
 * The same code runs on the JDK and on Android 13 and newer, where
 * Conscrypt provides X25519 and ChaCha20-Poly1305. No crypto library is
 * bundled. Ed25519 is not here: nothing uses it yet, and Android 13's JCA
 * has no Ed25519 for raw keys.
 */
public object Primitives {
    /** A primitive refused its input. The message names what, never a secret. */
    public class CryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

    // SHA-256 and HMAC

    public fun sha256(data: ByteArray): ByteArray = Jca.sha256().digest(data)

    /** HMAC-SHA256. An empty key works, as a key of zeros, which is what HMAC makes of it. */
    public fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray = Jca.hmacSha256(key).doFinal(data)

    /**
     * RFC 5869 HKDF with SHA-256. An empty salt is a salt of zeros, as the
     * RFC and WebCrypto both say. At most 255 blocks of 32 bytes.
     */
    public fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 0..255 * 32) { "HKDF-SHA256 gives 0 to 8160 bytes, not $length" }
        val prk = hmacSha256(salt, ikm)
        val mac = Jca.hmacSha256(prk)
        wipe(prk)
        val out = ByteArray(length)
        var block = ByteArray(0)
        var at = 0
        var counter = 1
        while (at < length) {
            mac.update(block)
            mac.update(info)
            mac.update(counter.toByte())
            block = mac.doFinal()
            val take = minOf(block.size, length - at)
            block.copyInto(out, at, 0, take)
            at += take
            counter++
        }
        return out
    }

    // X25519

    /** An X25519 key pair. Both getters return copies; [toString] shows only the public key. */
    public class KeyPair internal constructor(
        internal val secretBytes: ByteArray,
        internal val publicBytes: ByteArray,
    ) {
        public val secretKey: ByteArray get() = secretBytes.copyOf()
        public val publicKey: ByteArray get() = publicBytes.copyOf()

        override fun toString(): String = "KeyPair(publicKey=${publicBytes.hex})"
    }

    public fun generateKeyPair(): KeyPair = keyPairFromSecret(randomBytes(X25519_BYTES))

    /** The pair for a 32-byte secret; the public key is the secret times the base point. */
    public fun keyPairFromSecret(secret: ByteArray): KeyPair {
        if (secret.size != X25519_BYTES) {
            throw CryptoException("static key is ${secret.size} bytes, need 32")
        }
        val own = secret.copyOf()
        return KeyPair(own, x25519(own, BASE_POINT))
    }

    /**
     * X25519 over raw 32-byte keys. Throws on a low-order peer key. The
     * platform refuses one before any shared secret leaves it, as CryptoKit
     * does on iPhone, and the all-zero check below catches a platform that
     * would not. The spec permits accepting it; refusing is strictly safer.
     */
    public fun x25519(secret: ByteArray, peer: ByteArray): ByteArray {
        if (secret.size != X25519_BYTES || peer.size != X25519_BYTES) throw CryptoException("X25519 failed")
        val shared = try {
            Jca.x25519(secret, peer)
        } catch (e: GeneralSecurityException) {
            throw CryptoException("X25519 failed", e)
        } catch (e: RuntimeException) {
            // A provider may refuse a low-order key with a runtime exception
            // (Conscrypt's own); it is the same refusal.
            throw CryptoException("X25519 failed", e)
        }
        if (shared.all { it == 0.toByte() }) throw CryptoException("low-order peer key")
        return shared
    }

    // ChaCha20-Poly1305

    /** Ciphertext followed by the 16-byte tag. */
    public fun chachaSeal(key: ByteArray, nonce: ByteArray, ad: ByteArray, plaintext: ByteArray): ByteArray {
        val out = ByteArray(plaintext.size + TAG_BYTES)
        ChaChaPoly(key).seal(nonce, ad, ad.size, plaintext, out, 0)
        return out
    }

    public fun chachaOpen(key: ByteArray, nonce: ByteArray, ad: ByteArray, ciphertext: ByteArray): ByteArray =
        ChaChaPoly(key).open(nonce, ad, ad.size, ciphertext, 0)

    // AES-256-GCM

    /**
     * Ciphertext followed by the 16-byte tag, the layout WebCrypto returns,
     * so a blob sealed by the web app opens here and the reverse.
     */
    public fun aesGcmSeal(key: ByteArray, nonce: ByteArray, ad: ByteArray = ByteArray(0), plaintext: ByteArray): ByteArray =
        aesGcm(Cipher.ENCRYPT_MODE, key, nonce, ad, plaintext)

    public fun aesGcmOpen(key: ByteArray, nonce: ByteArray, ad: ByteArray = ByteArray(0), ciphertext: ByteArray): ByteArray {
        if (ciphertext.size < TAG_BYTES) throw CryptoException("ciphertext shorter than its tag")
        return aesGcm(Cipher.DECRYPT_MODE, key, nonce, ad, ciphertext)
    }

    private fun aesGcm(mode: Int, key: ByteArray, nonce: ByteArray, ad: ByteArray, input: ByteArray): ByteArray {
        // CryptoKit takes a nonce of 12 bytes or more; so does this.
        if (nonce.size < 12) throw CryptoException("AES-GCM nonce is ${nonce.size} bytes, need at least 12")
        return try {
            // Not pinned to one provider: on Android, Conscrypt takes only a
            // 12-byte nonce and the platform hands a longer one to another.
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            cipher.updateAAD(ad)
            cipher.doFinal(input)
        } catch (e: AEADBadTagException) {
            throw CryptoException("authentication failed", e)
        } catch (e: GeneralSecurityException) {
            throw CryptoException("AES-GCM failed", e)
        }
    }

    internal const val X25519_BYTES = 32
    internal const val TAG_BYTES = 16

    /** u = 9, the curve's base point. */
    private val BASE_POINT = ByteArray(X25519_BYTES).also { it[0] = 9 }
}

/**
 * One ChaCha20-Poly1305 key and the cipher object that serves it, made
 * once and kept, so a stream of frames costs no provider lookups. Not safe
 * to share between threads.
 */
internal class ChaChaPoly(key: ByteArray) {
    init {
        if (key.size != 32) throw Primitives.CryptoException("ChaCha20-Poly1305 key is ${key.size} bytes, need 32")
    }

    private val key = SecretKeySpec(key, "ChaCha20")
    private val cipher: Cipher = Jca.chaCha20Poly1305()

    /** Seals [plaintext] under the first [adLength] bytes of [ad], into [output] from [outputOffset]. */
    fun seal(nonce: ByteArray, ad: ByteArray, adLength: Int, plaintext: ByteArray, output: ByteArray, outputOffset: Int) {
        checkNonce(nonce)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(nonce))
            cipher.updateAAD(ad, 0, adLength)
            cipher.doFinal(plaintext, 0, plaintext.size, output, outputOffset)
        } catch (e: GeneralSecurityException) {
            throw Primitives.CryptoException("ChaCha20-Poly1305 failed", e)
        }
    }

    /** Opens [ciphertext] from [offset] to its end, tag last, under the first [adLength] bytes of [ad]. */
    fun open(nonce: ByteArray, ad: ByteArray, adLength: Int, ciphertext: ByteArray, offset: Int): ByteArray {
        checkNonce(nonce)
        val length = ciphertext.size - offset
        if (length < Primitives.TAG_BYTES) throw Primitives.CryptoException("ciphertext shorter than its tag")
        return try {
            cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(nonce))
            cipher.updateAAD(ad, 0, adLength)
            cipher.doFinal(ciphertext, offset, length)
        } catch (e: AEADBadTagException) {
            throw Primitives.CryptoException("authentication failed", e)
        } catch (e: GeneralSecurityException) {
            throw Primitives.CryptoException("ChaCha20-Poly1305 failed", e)
        }
    }

    private fun checkNonce(nonce: ByteArray) {
        if (nonce.size != 12) throw Primitives.CryptoException("ChaCha20-Poly1305 nonce is ${nonce.size} bytes, need 12")
    }
}

/**
 * Where each algorithm lives on this platform, resolved once.
 *
 * The JDK and Android name two of them differently: the JDK's SunJCE has
 * `ChaCha20-Poly1305`, Conscrypt has `ChaCha20/Poly1305/NoPadding` (and,
 * from Android 13, the other name as an alias); Conscrypt has `XDH` but not
 * the JDK's alias `X25519`. The first name that resolves wins, together with
 * its provider, so later calls skip the search through every provider.
 */
internal object Jca {
    private class Service(val algorithm: String, val provider: Provider)

    private val chaChaService by lazy { resolve("ChaCha20-Poly1305", "ChaCha20/Poly1305/NoPadding") { Cipher.getInstance(it).provider } }
    private val agreementService by lazy { resolve("XDH", "X25519") { KeyAgreement.getInstance(it).provider } }
    private val keyService by lazy { resolve("XDH", "X25519") { KeyFactory.getInstance(it).provider } }
    private val sha256Service by lazy { resolve("SHA-256") { MessageDigest.getInstance(it).provider } }
    private val hmacService by lazy { resolve("HmacSHA256") { Mac.getInstance(it).provider } }

    /**
     * X25519 keys travel as raw 32 bytes. Both platforms read them through
     * the standard encodings, an X.509 SubjectPublicKeyInfo and a PKCS#8
     * PrivateKeyInfo for OID 1.3.101.110, which differ from the raw key only
     * by these fixed prefixes.
     */
    private val x509Prefix = bytesFromHex("302a300506032b656e032100")
    private val pkcs8Prefix = bytesFromHex("302e020100300506032b656e04220420")

    fun chaCha20Poly1305(): Cipher = Cipher.getInstance(chaChaService.algorithm, chaChaService.provider)

    fun sha256(): MessageDigest = MessageDigest.getInstance(sha256Service.algorithm, sha256Service.provider)

    fun hmacSha256(key: ByteArray): Mac {
        val mac = Mac.getInstance(hmacService.algorithm, hmacService.provider)
        // A SecretKeySpec cannot be empty. HMAC pads a short key with zeros
        // to its block, so 32 zero bytes are the same key as none.
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, hmacService.algorithm))
        return mac
    }

    fun x25519(secret: ByteArray, peer: ByteArray): ByteArray {
        val keys = KeyFactory.getInstance(keyService.algorithm, keyService.provider)
        val encodedSecret = concat(pkcs8Prefix, secret)
        val privateKey = try {
            keys.generatePrivate(PKCS8EncodedKeySpec(encodedSecret))
        } finally {
            wipe(encodedSecret)
        }
        val publicKey = keys.generatePublic(X509EncodedKeySpec(concat(x509Prefix, peer)))
        val agreement = KeyAgreement.getInstance(agreementService.algorithm, agreementService.provider)
        agreement.init(privateKey)
        agreement.doPhase(publicKey, true)
        return agreement.generateSecret()
    }

    private fun resolve(vararg names: String, provider: (String) -> Provider): Service {
        for (name in names) {
            try {
                return Service(name, provider(name))
            } catch (_: NoSuchAlgorithmException) {
                // Try the next name.
            } catch (_: NoSuchPaddingException) {
                // Try the next name.
            }
        }
        throw IllegalStateException("this platform has none of ${names.joinToString()}")
    }
}
