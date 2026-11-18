package energy.ftw.kit.checks

import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.SignedFor
import energy.ftw.kit.access.SoftwareSigner
import energy.ftw.kit.identity.PRF
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.identity.WrappingSource
import energy.ftw.kit.store.MemoryStore
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.concat
import energy.ftw.wire.support.hex
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The identity's byte formats against the web app's and the box's vectors.
 * The JVM tests and :devicecheck both run these, so the JDK's JCA and
 * Android's Conscrypt answer the same questions.
 */
public object IdentityChecks {
    /**
     * HKDF-SHA256 over the vector's PRF output, salt "ftw.prf.v1.vault",
     * info "ftw.wrap.v1", 32 bytes: worked out apart from this code, with
     * Python's hmac and hashlib (RFC 5869, one block).
     */
    private const val WRAP_KEY = "218f07e92f1e242561dda9f7bc7ce0b54f68446b8d88987e4f43cf3a3b9c1c90"

    /** A fixed P-256 scalar for the software signer, so a failure can be replayed. */
    private const val SIGNER_SCALAR = "c9afa9d845ba75166b5c215767b1d6934e50c3db36e89b127b8a622b120f6721"

    /** The PRF output becomes the wrap key the web app derives from it. */
    public fun prfWrapKey(v: IdentityVectors) {
        val wrapping = PRF.wrappingKey(v.prf.credentialId, bytesFromHex(v.prf.output))
        assertEquals(WRAP_KEY, wrapping.key.hex)
        assertEquals(v.prf.credentialId, wrapping.credentialID)
        assertEquals(WrappingSource.PRF, wrapping.source)
        assertEquals("ftw.prf.v1.vault", PRF.vaultSalt.decodeToString())
    }

    /**
     * A vault copy the web app sealed opens under the same passkey: its
     * plaintext is the PKCS#8 form of the device key, and the vault, given
     * that copy, hands back the device key the web app had.
     */
    public fun vaultCopyOpens(v: IdentityVectors) {
        val wrapping = PRF.wrappingKey(v.prf.credentialId, bytesFromHex(v.prf.output))
        val plain = Primitives.aesGcmOpen(wrapping.key, bytesFromHex(v.vaultCopy.iv), ByteArray(0), bytesFromHex(v.vaultCopy.ct))
        assertContentEquals(concat(Vault.PKCS8_PREFIX, bytesFromHex(v.vaultCopy.scalar)), plain)

        val b64 = Base64.getEncoder()
        val record = """{"publicKey":"${b64.encodeToString(bytesFromHex(v.vaultCopy.publicKey))}","copies":[""" +
            """{"credentialId":"${v.prf.credentialId}","source":"prf","iv":"${b64.encodeToString(bytesFromHex(v.vaultCopy.iv))}",""" +
            """"ct":"${b64.encodeToString(bytesFromHex(v.vaultCopy.ct))}"}]}"""
        val store = MemoryStore()
        store.put(Vault.VAULT_KEY, record.encodeToByteArray())
        val vault = Vault(store)
        assertTrue(vault.isEnrolled)
        assertEquals(v.vaultCopy.publicKey, vault.deviceKey(wrapping).publicKey.hex)
        assertEquals(v.vaultCopy.scalar, vault.exportDeviceSecret(wrapping).hex)
        assertEquals(v.enrollment.deviceIdOnBox, vault.deviceIDOnBox)
    }

    /**
     * The box's `approval.key.set` bytes are built here byte for byte, its
     * signature verifies, and a software key's signature over the same kind
     * of bytes verifies under its key alone, for its box and phone alone.
     */
    public fun approvalSignedAndVerified(a: ApprovalVectors) {
        val f = SignedFor(bytesFromHex(a.boxKeyHex), a.deviceId)
        val keySet = a.cases.first { it.what == Approval.KEY_SET }
        val body = decodeCbor(bytesFromHex(keySet.bodyHex))
        val atMs = checkNotNull(body["atMs"]?.int64)
        val built = Approval.keySetBytes(f, atMs, checkNotNull(body["pub"]?.byteString))
        assertEquals(keySet.signedHex, built.hex)
        assertEquals(keySet.sha256Hex, Primitives.sha256(built).hex)
        assertTrue(Approval.verify(bytesFromHex(a.pubHex), built, bytesFromHex(keySet.sigHex)))

        val signer = SoftwareSigner(bytesFromHex(SIGNER_SCALAR))
        val message = Approval.keySetBytes(f, 1_792_000_000_000, signer.publicKey)
        val sig = signer.signNow(message)
        assertEquals(Approval.SIG_BYTES, sig.size)
        assertEquals(Approval.PUB_BYTES, signer.publicKey.size)
        assertTrue(Approval.verify(signer.publicKey, message, sig))
        val flipped = sig.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertFalse(Approval.verify(signer.publicKey, message, flipped))
        assertFalse(Approval.verify(bytesFromHex(a.pubHex), message, sig))
        val other = Approval.keySetBytes(f.copy(deviceID = "otherPh1"), 1_792_000_000_000, signer.publicKey)
        assertFalse(Approval.verify(signer.publicKey, other, sig))
    }
}
