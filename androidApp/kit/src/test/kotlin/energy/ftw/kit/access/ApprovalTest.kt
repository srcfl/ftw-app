package energy.ftw.kit.access

import energy.ftw.kit.AgentAdd
import energy.ftw.kit.AgentRequest
import energy.ftw.kit.AgentWiden
import energy.ftw.kit.Caps
import energy.ftw.kit.Principal
import energy.ftw.kit.VectorFiles
import energy.ftw.kit.checks.ApprovalVectors
import energy.ftw.kit.checks.IdentityChecks
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.protocol.encodeCbor
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * ApprovalTests.swift, whole. srcfl/ftw `go/protocol/testdata/approval-vectors.json`:
 * the box made these with the code it checks approvals with, so building
 * the same bytes here is what lets a phone's signature verify at a box.
 */
class ApprovalTest {
    private val v = VectorFiles.approval
    private val signedFor = SignedFor(bytesFromHex(v.boxKeyHex), v.deviceId)

    /** The bytes this phone would sign for each body the box signed, the box's own context added: equal to the box's, byte for byte. */
    @Test
    fun theSignedBytesAreTheBoxs() {
        assertEquals(5, v.cases.size)
        for (c in v.cases) {
            val body = decodeCbor(bytesFromHex(c.bodyHex))
            val built = signedBytes(c, body)
            assertEquals(c.signedHex, built.hex, c.what)
            assertEquals(c.sha256Hex, Primitives.sha256(built).hex, c.what)
        }
    }

    /** The box's signatures verify here over those bytes, and nothing else does. */
    @Test
    fun theBoxsSignaturesVerify() {
        val pub = bytesFromHex(v.pubHex)
        for (c in v.cases) {
            val signed = bytesFromHex(c.signedHex)
            val sig = bytesFromHex(c.sigHex)
            assertTrue(Approval.verify(pub, signed, sig), c.what)
            val flipped = sig.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
            assertFalse(Approval.verify(pub, signed, flipped), c.what)
            assertFalse(Approval.verify(pub, signed + 0, sig), c.what)
        }
    }

    /** A body this app sends is the box's bytes when it says the same. */
    @Test
    fun theBodiesAreTheBoxs() {
        val keySet = v.cases.first { it.what == Approval.KEY_SET }
        val ks = decodeCbor(bytesFromHex(keySet.bodyHex))
        val sent = Cbor.map("pub" to ks["pub"]!!, "atMs" to ks["atMs"]!!, "sig" to ks["sig"]!!).deterministic
        assertEquals(keySet.bodyHex, encodeCbor(sent).hex)

        val addCase = v.cases.first { it.what == Approval.ADD }
        val b = decodeCbor(bytesFromHex(addCase.bodyHex))
        val add = agentAdd(b).withSig(b["sig"]!!.byteString!!)
        assertEquals(addCase.bodyHex, encodeCbor(add.cbor).hex)
    }

    /** A signature made here verifies under the same rules: r ‖ s over SHA-256 of the bytes, as the signer hashes them itself. */
    @Test
    fun aSignatureMadeHereVerifies() {
        val signer = SoftwareSigner()
        val msg = Approval.keySetBytes(signedFor, 1_792_000_000_000, signer.publicKey)
        val sig = signer.sign(msg)
        assertEquals(Approval.SIG_BYTES, sig.size)
        assertTrue(signer.publicKey.size == Approval.PUB_BYTES && signer.publicKey[0] == 4.toByte())
        assertTrue(Approval.verify(signer.publicKey, msg, sig))
        // Bound to the box and the phone.
        val other = signedFor.copy(deviceID = "otherPh1")
        assertFalse(Approval.verify(signer.publicKey, Approval.keySetBytes(other, 1_792_000_000_000, signer.publicKey), sig))
    }

    /** Not in Swift: the device check's own case, a fixed software key, on the JVM too. */
    @Test
    fun aFixedSoftwareKeySignsWhatTheBoxVerifies() = IdentityChecks.approvalSignedAndVerified(v)

    /** The box refuses a list that is not sorted or repeats; so does the phone, before biometrics. */
    @Test
    fun anUnsortedListIsNoApproval() {
        val add = AgentAdd(ByteArray(32) { 1 }, "agent", listOf("ftw.plan.read", "ftw.live.read"), emptyList(), Caps(), 2, Principal(), 1)
        assertFailsWith<Approval.Unsorted> { Approval.addBytes(signedFor, add) }
        assertFalse(Approval.isSortedUnique(listOf("a", "a")))
        assertTrue(Approval.isSortedUnique(listOf("ftw.live.read", "ftw.plan.read")))
        assertEquals(listOf("a", "b"), Approval.sorted(listOf("b", "a", "b")))
    }

    /** Deterministic CBOR orders a map's keys by their encoding: shorter text first, then bytewise, at every depth. */
    @Test
    fun mapsAreInTheBoxsOrder() {
        val m = Cbor.map("args" to Cbor.map("zz" to Cbor.int(1), "a" to Cbor.int(2)), "op" to Cbor.Text("x"), "why" to Cbor.Text(""))
        assertEquals(listOf("op", "why", "args"), m.deterministic.entries!!.map { it.key.string!! })
        assertEquals(listOf("a", "zz"), m.deterministic["args"]!!.entries!!.map { it.key.string!! })
        // Floats in their shortest exact form, as the box writes them.
        assertEquals("f93800", encodeDeterministic(Cbor.Double(0.5)).hex)
        assertEquals("fb3fb999999999999a", encodeDeterministic(Cbor.Double(0.1)).hex)
    }

    // Building the bytes from a body, as the phone does

    private fun signedBytes(c: ApprovalVectors.Case, b: Cbor): ByteArray {
        val atMs = b["atMs"]!!.int64!!
        return when (c.what) {
            Approval.KEY_SET -> Approval.keySetBytes(signedFor, atMs, b["pub"]!!.byteString!!)
            Approval.ADD -> Approval.addBytes(signedFor, agentAdd(b))
            Approval.WIDEN -> {
                val m = AgentWiden(
                    b["id"]!!.string!!, b["epoch"]!!.int64!!.toULong(), b["scopes"]?.stringArray ?: emptyList(),
                    b["ops"]?.stringArray ?: emptyList(), Caps(b["caps"]), b["expiresAtMs"]!!.int64!!, atMs,
                )
                Approval.widenBytes(signedFor, m, bytesFromHex(c.contextHex!!))
            }
            Approval.CONFIRM -> {
                val req = AgentRequest.decode(decodeCbor(bytesFromHex(c.contextHex!!))) ?: fail("no request in ${c.what}")
                Approval.confirmBytes(signedFor, b["reqId"]!!.string!!, atMs, req)
            }
            else -> fail("unknown case ${c.what}")
        }
    }

    private fun agentAdd(b: Cbor): AgentAdd = AgentAdd(
        b["key"]!!.byteString!!, b["role"]!!.string!!, b["scopes"]?.stringArray ?: emptyList(),
        b["ops"]?.stringArray ?: emptyList(), Caps(b["caps"]), b["expiresAtMs"]!!.int64!!,
        Principal(b["principal"]), b["atMs"]!!.int64!!,
    )
}
