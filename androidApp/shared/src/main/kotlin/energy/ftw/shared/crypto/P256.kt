package energy.ftw.shared.crypto

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.NoSuchAlgorithmException
import java.security.Provider
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * ES256 on P-256 with SHA-256, from the platform's own JCA: the JDK in
 * tests, Conscrypt on Android 13 and newer. No crypto library is bundled.
 * `:shared` cannot see `:wire`, so this stands on its own, as FTWShared
 * calls CryptoKit itself on iPhone.
 *
 * It takes and refuses what CryptoKit's `P256.Signing` takes and refuses
 * (checked against CryptoKit on macOS 27): a public key is the 65-byte
 * SEC1 uncompressed point on the curve; a signature is raw `r‖s`, 64 bytes,
 * with r and s from 1 to n - 1. A high s is accepted, as CryptoKit and
 * Go's crypto/ecdsa accept it: neither side normalises to low s, and the
 * box's signatures are not normalised.
 */
public object P256 {
    /** A key, a signature or an encoding was refused. The message names what, never a secret. */
    public class P256Exception(message: String, cause: Throwable? = null) : Exception(message, cause)

    public const val PUBLIC_KEY_BYTES: Int = 65
    public const val SIGNATURE_BYTES: Int = 64
    public const val SCALAR_BYTES: Int = 32

    /**
     * Whether [signature], raw `r‖s`, is [publicKey]'s ES256 signature over
     * [message], which this hashes with SHA-256. False for a key that is
     * not an uncompressed point on the curve, a signature of the wrong
     * length, or r or s of zero or not below the group order.
     */
    public fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (!isPublicKey(publicKey) || signature.size != SIGNATURE_BYTES) return false
        val der = try {
            rawToDer(signature)
        } catch (_: P256Exception) {
            return false
        }
        return try {
            val verifier = Jca.signature()
            verifier.initVerify(Jca.publicKey(publicKey))
            verifier.update(message)
            verifier.verify(der)
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Whether [publicKey] is a 65-byte SEC1 uncompressed point on P-256, coordinates below p. */
    public fun isPublicKey(publicKey: ByteArray): Boolean {
        if (publicKey.size != PUBLIC_KEY_BYTES || publicKey[0] != 0x04.toByte()) return false
        val x = unsigned(publicKey, 1, 32)
        val y = unsigned(publicKey, 33, 32)
        return Curve.onCurve(x, y)
    }

    /**
     * Raw `r‖s` to the DER `SEQUENCE { INTEGER r, INTEGER s }` the JCA
     * takes. Throws for the wrong length, and for r or s of zero or not
     * below the group order.
     */
    public fun rawToDer(raw: ByteArray): ByteArray {
        if (raw.size != SIGNATURE_BYTES) throw P256Exception("signature is ${raw.size} bytes, need 64")
        val r = derInteger(scalar(unsigned(raw, 0, 32), "r"))
        val s = derInteger(scalar(unsigned(raw, 32, 32), "s"))
        // At most 2 × 35 bytes inside, so the length always takes one byte.
        return byteArrayOf(0x30, (r.size + s.size).toByte()) + r + s
    }

    /**
     * DER back to raw `r‖s`, strictly: one SEQUENCE of two INTEGERs in
     * their shortest form, short lengths, nothing after it, and r and s
     * from 1 to n - 1. Leading zeros the DER form drops come back.
     */
    public fun derToRaw(der: ByteArray): ByteArray {
        var at = 0
        fun byte(): Int {
            if (at >= der.size) throw P256Exception("DER signature is cut short")
            return der[at++].toInt() and 0xff
        }

        fun length(): Int {
            val n = byte()
            // A length of 128 or more never occurs here, so a long form is never the shortest.
            if (n >= 0x80) throw P256Exception("DER length is not in its short form")
            if (n > der.size - at) throw P256Exception("DER length runs past the end")
            return n
        }

        fun integer(name: String): BigInteger {
            if (byte() != 0x02) throw P256Exception("DER $name is not an INTEGER")
            val n = length()
            if (n == 0) throw P256Exception("DER $name is empty")
            val first = der[at].toInt() and 0xff
            if (first >= 0x80) throw P256Exception("DER $name is negative")
            if (first == 0 && n > 1 && (der[at + 1].toInt() and 0x80) == 0) throw P256Exception("DER $name is not in its shortest form")
            val value = BigInteger(1, der.copyOfRange(at, at + n))
            at += n
            return scalar(value, name)
        }

        if (byte() != 0x30) throw P256Exception("DER signature is not a SEQUENCE")
        if (length() != der.size - at) throw P256Exception("DER signature has bytes after it")
        val r = integer("r")
        val s = integer("s")
        if (at != der.size) throw P256Exception("DER signature has more than r and s")
        return fixed(r) + fixed(s)
    }

    /**
     * A P-256 signing key held in software, from its 32-byte scalar, which
     * must be from 1 to n - 1 (CryptoKit refuses the rest). It derives its
     * public key itself and signs through the JCA.
     *
     * For simulated boxes and tests, never for a person's key: those live in
     * the Android Keystore. The scalar sits in the heap, and the public key
     * comes from arithmetic that is not constant time.
     */
    public class SigningKey(scalar: ByteArray) {
        private val secret: ByteArray
        private val point: ByteArray

        init {
            if (scalar.size != SCALAR_BYTES) throw P256Exception("P-256 scalar is ${scalar.size} bytes, need 32")
            val d = unsigned(scalar, 0, SCALAR_BYTES)
            if (d.signum() == 0 || d >= Curve.n) throw P256Exception("P-256 scalar is not from 1 to n - 1")
            secret = scalar.copyOf()
            point = Curve.publicKey(d)
        }

        /** The 65-byte SEC1 uncompressed point; a copy. */
        public val publicKey: ByteArray get() = point.copyOf()

        /** ES256 over [message], hashed here with SHA-256, as raw `r‖s`. A fresh random k each time. */
        public fun sign(message: ByteArray): ByteArray = try {
            val signer = Jca.signature()
            signer.initSign(Jca.privateKey(secret))
            signer.update(message)
            derToRaw(signer.sign())
        } catch (e: GeneralSecurityException) {
            throw P256Exception("signing failed", e)
        }

        override fun toString(): String = "P256.SigningKey(publicKey=${point.joinToString("") { "%02x".format(it) }})"
    }

    private fun scalar(v: BigInteger, name: String): BigInteger {
        if (v.signum() == 0 || v >= Curve.n) throw P256Exception("$name is not from 1 to n - 1")
        return v
    }

    private fun unsigned(bytes: ByteArray, from: Int, count: Int): BigInteger = BigInteger(1, bytes.copyOfRange(from, from + count))

    /** The shortest DER INTEGER for a positive value: a zero byte in front when the top bit is set. */
    private fun derInteger(v: BigInteger): ByteArray {
        val body = v.toByteArray() // Big-endian two's complement: already shortest, with a 0x00 only when needed.
        return byteArrayOf(0x02, body.size.toByte()) + body
    }

    /** Exactly 32 bytes, big-endian, zeros in front. */
    internal fun fixed(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        val take = minOf(raw.size, 32)
        raw.copyInto(out, 32 - take, raw.size - take)
        return out
    }

    /**
     * The curve's arithmetic in affine coordinates over BigInteger: enough
     * to check a point and derive a public key. Not constant time.
     */
    internal object Curve {
        val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val n = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
        private val a = p - BigInteger.valueOf(3)
        private val b = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
        private val gx = BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16)
        private val gy = BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16)

        fun onCurve(x: BigInteger, y: BigInteger): Boolean {
            if (x >= p || y >= p) return false
            return y.multiply(y).mod(p) == x.multiply(x).multiply(x).add(a.multiply(x)).add(b).mod(p)
        }

        /** d × G as a SEC1 uncompressed point, for d from 1 to n - 1 (never the point at infinity). */
        fun publicKey(d: BigInteger): ByteArray {
            var acc: Pair<BigInteger, BigInteger>? = null
            var add: Pair<BigInteger, BigInteger>? = gx to gy
            for (i in 0 until d.bitLength()) {
                if (d.testBit(i)) acc = sum(acc, add)
                add = sum(add, add)
            }
            val (x, y) = checkNotNull(acc)
            return byteArrayOf(0x04) + fixed(x) + fixed(y)
        }

        /** P + Q, null being the point at infinity. */
        private fun sum(pt: Pair<BigInteger, BigInteger>?, qt: Pair<BigInteger, BigInteger>?): Pair<BigInteger, BigInteger>? {
            if (pt == null) return qt
            if (qt == null) return pt
            val (x1, y1) = pt
            val (x2, y2) = qt
            val slope = if (x1 == x2) {
                if ((y1 + y2).mod(p).signum() == 0) return null
                x1.multiply(x1).multiply(BigInteger.valueOf(3)).add(a).multiply(y1.shiftLeft(1).modInverse(p)).mod(p)
            } else {
                (y2 - y1).multiply((x2 - x1).mod(p).modInverse(p)).mod(p)
            }
            val x3 = (slope.multiply(slope) - x1 - x2).mod(p)
            val y3 = (slope.multiply(x1 - x3) - y1).mod(p)
            return x3 to y3
        }
    }

    /**
     * Where ECDSA and EC keys live on this platform, resolved once, as
     * `:wire`'s Primitives resolve theirs: the first name that resolves wins,
     * with its provider, so later calls skip the search. The JDK and
     * Conscrypt share these names.
     *
     * Keys travel as raw bytes and reach the JCA through the standard
     * encodings, an X.509 SubjectPublicKeyInfo and a PKCS#8 PrivateKeyInfo
     * for id-ecPublicKey on prime256v1, which differ from the raw key only
     * by these fixed prefixes. The PKCS#8 form carries no public key; both
     * platforms derive it.
     */
    private object Jca {
        private class Service(val algorithm: String, val provider: Provider)

        private val signatureService by lazy { resolve("SHA256withECDSA") { Signature.getInstance(it).provider } }
        private val keyService by lazy { resolve("EC") { KeyFactory.getInstance(it).provider } }

        private val x509Prefix = hex("3059301306072a8648ce3d020106082a8648ce3d030107034200")
        private val pkcs8Prefix = hex("304102010030130607" + "2a8648ce3d0201" + "0608" + "2a8648ce3d030107" + "0427" + "3025" + "020101" + "0420")

        fun signature(): Signature = Signature.getInstance(signatureService.algorithm, signatureService.provider)

        fun publicKey(raw: ByteArray) = keys().generatePublic(X509EncodedKeySpec(x509Prefix + raw))

        fun privateKey(scalar: ByteArray) = keys().generatePrivate(PKCS8EncodedKeySpec(pkcs8Prefix + scalar))

        private fun keys(): KeyFactory = KeyFactory.getInstance(keyService.algorithm, keyService.provider)

        private fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

        private fun resolve(vararg names: String, provider: (String) -> Provider): Service {
            for (name in names) {
                try {
                    return Service(name, provider(name))
                } catch (_: NoSuchAlgorithmException) {
                    // Try the next name.
                }
            }
            throw IllegalStateException("this platform has none of ${names.joinToString()}")
        }
    }
}
