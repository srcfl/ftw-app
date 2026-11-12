package energy.ftw.kit.access

import energy.ftw.kit.Caps
import energy.ftw.kit.Grant
import energy.ftw.kit.VectorFiles
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.protocol.encodeCbor
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * InvitationTests.swift's own suite. Its AccessFlowTests extension drives
 * AccessModel and the simulated box, neither of them ported yet.
 */
class InvitationTest {
    @Test
    fun codeHashAndApprovalMatchCore() {
        val v = Json.parseToJsonElement(VectorFiles.text("invitation-vectors.json")).jsonObject
        fun text(key: String) = v.getValue(key).jsonPrimitive.content
        val home = text("home")
        val secret = bytesFromHex(text("secretHex"))
        val box = bytesFromHex(text("boxHex"))
        assertContentEquals(bytesFromHex(text("hashHex")), InvitationWire.hash(home, secret))
        assertEquals(text("code"), InvitationWire.code(home, box, secret))
        val m = InvitationCreate(
            id = Base64url.encode(ByteArray(16) { 0x55 }), home = home, label = "Hannes",
            hash = bytesFromHex(text("hashHex")),
            grant = Grant(listOf("ftw.diag.run", "ftw.live.read"), emptyList(), Caps(), 86_400_000),
            claimUntilMs = 1_792_000_060_000, expiresAtMs = 1_792_086_400_000, atMs = 1_792_000_000_000,
        )
        assertEquals(text("signedHex"), m.signedBytes(SignedFor(box, text("deviceId"))).hex)
    }

    /** Not in Swift: a request read back from its own CBOR is the same request, and a draft shows no code until the box holds it pending. */
    @Test
    fun aRequestReadsBackAndADraftWaitsForTheBox() {
        val m = InvitationCreate(
            id = "VVVVVVVVVVVVVVVVVVVVVQ", home = "abcdefghijklmnopqrstuvwx23", label = "Hannes", hash = ByteArray(32) { 8 },
            grant = Grant(listOf("ftw.live.read", "ftw.diag.run"), emptyList(), Caps(), 86_400_000),
            claimUntilMs = 1_792_000_060_000, expiresAtMs = 1_792_086_400_000, atMs = 1_792_000_000_000,
        ).withSig(ByteArray(64) { 1 })
        assertEquals(m, InvitationCreate.decode(decodeCbor(encodeCbor(m.cbor))))
        assertEquals(listOf("ftw.diag.run", "ftw.live.read"), m.grant.scopes)

        val draft = InvitationDraft()
        assertEquals(32, draft.secret.size)
        assertEquals(22, draft.id.length)
        draft.alias = InvitationAlias("K7M-4PX", 1)
        assertNull(draft.code)
        val row = assertNotNull(
            AgentInvitation.decode(
                Cbor.map(
                    "id" to Cbor.Text(draft.id),
                    "home" to Cbor.Text("abcdefghijklmnopqrstuvwx23"),
                    "box" to Cbor.Bytes(ByteArray(32)),
                    "state" to Cbor.Text("pending"),
                    "claimUntilMs" to Cbor.int(2L),
                    "expiresAtMs" to Cbor.int(3L),
                ),
            ),
        )
        draft.receipt = row
        assertEquals("K7M-4PX", draft.code)
    }
}
