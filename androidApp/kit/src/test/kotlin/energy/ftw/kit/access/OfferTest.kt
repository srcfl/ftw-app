@file:OptIn(DebugBuildOnly::class)

package energy.ftw.kit.access

import energy.ftw.kit.HttpReply
import energy.ftw.kit.HttpRequest
import energy.ftw.kit.HttpSend
import energy.ftw.kit.VectorFiles
import energy.ftw.kit.runNow
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * OfferTests.swift: the signed offer from FTW Cloud's consent page, checked
 * against the pinned offer keys before anything is shown, and refused when
 * it is unsigned, expired, malformed, support from anyone but Sourceful,
 * or from a host in look-alike letters.
 *
 * Ported: every test of the offer itself, its link, its code and its
 * keys. Two flow tests come over as tests of the lookup the flow calls
 * (`anAnsweredOfferIsRefused`, `aCodeFetchesItsOffer`), and
 * `theBoxSaysHowLongItTakes` reads `AgentList`. The rest drive OfferFlow,
 * AccessModel, AccessWords or Grant.from, which are not ported.
 */
class OfferTest {
    private val v = VectorFiles.approval.offer

    private val pinned: OfferKeys get() = OfferKeys(listOf("${v.kid}:${Base64url.encode(bytesFromHex(v.pubHex))}"))
    private val signed: SignedOffer get() = SignedOffer.parse(Base64url.encode(bytesFromHex(v.signedOfferHex)))

    private fun refused(error: OfferError, block: () -> Unit) {
        assertEquals(error, assertFailsWith<OfferException> { block() }.error)
    }

    /** The box's vector opens here, field for field, and the bytes match. */
    @Test
    fun theVectorOpens() {
        assertEquals(v.kid, OfferKeys.kid(bytesFromHex(v.pubHex)))
        val s = signed
        assertEquals(v.oHex, s.o.hex)
        assertEquals(v.signedBytesHex, SignedOffer.signedBytes(s.o).hex)
        val o = s.open(pinned, v.nowMs)
        assertTrue(o.v == 1uL && o.home.isEmpty() && o.key.size == 32)
        assertEquals(AccessWire.ROLE_AGENT, o.role)
        assertTrue(o.code.isNotEmpty())
        // Re-encoded, it is the bytes FTW Cloud signed.
        assertEquals(v.oHex, encodeDeterministic(o.cbor).hex)
        assertEquals(Base64url.encode(bytesFromHex(v.signedOfferHex)), s.base64url)
    }

    @Test
    fun aBuildThatPinsNoKeyOpensNoOffer() {
        refused(OfferError.NO_PINNED_KEY) { signed.open(OfferKeys(emptyList()), v.nowMs) }
    }

    @Test
    fun theReleasePinsTheCloudOfferKeyUnderItsKid() {
        val keys = OfferKeys.current
        assertEquals(OfferKeys(OfferKeys.releasePins), keys)
        val pub = assertNotNull(keys.pub("s0xLrCPjFa-AoMMl"))
        assertEquals("s0xLrCPjFa-AoMMl", OfferKeys.kid(pub))
        assertEquals(1, OfferKeys.releasePins.size)
    }

    @Test
    fun anOfferNoPinnedKeySignedIsRefused() {
        val other = SoftwareSigner()
        val keys = OfferKeys(listOf("${OfferKeys.kid(other.publicKey)}:${Base64url.encode(other.publicKey)}"))
        refused(OfferError.UNSIGNED) { signed.open(keys, v.nowMs) }
        // Signed by the pinned kid, but with bytes changed after.
        val s = signed
        val o = s.o.also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        refused(OfferError.UNSIGNED) { SignedOffer(o, s.kid, s.sig).open(pinned, v.nowMs) }
        // A kid that is not its key's is no pin.
        assertTrue(OfferKeys(listOf("AAAAAAAAAAAAAAAA:${Base64url.encode(bytesFromHex(v.pubHex))}")).isEmpty)
    }

    @Test
    fun anExpiredOfferIsRefused() {
        val o = signed.open(pinned, v.nowMs)
        refused(OfferError.EXPIRED) { signed.open(pinned, o.expMs) }
        // One that claims to live longer than ten minutes was not made by FTW Cloud.
        refused(OfferError.EXPIRED) { signed.open(pinned, o.expMs - GrantOffer.TTL_MS - 1) }
    }

    /** Support counts only from Sourceful's own client. */
    @Test
    fun supportFromAStrangerIsRefused() {
        val key = SoftwareSigner()
        val keys = keysFor(key)
        var o = offer().copy(role = AccessWire.ROLE_SUPPORT, ticket = "FTW-1", clientId = "https://evil.example/clients/sourceful-support")
        refused(OfferError.NOT_FROM_SOURCEFUL) { sign(o, key).open(keys, 1_000) }
        o = o.copy(clientId = AccessWire.SUPPORT_CLIENT_ID)
        assertEquals("FTW-1", sign(o, key).open(keys, 1_000).ticket)
    }

    /** A host in look-alike letters is no host; punycode stays as it is. */
    @Test
    fun aLookAlikeHostIsRefused() {
        val key = SoftwareSigner()
        val keys = keysFor(key)
        refused(OfferError.STRANGE_HOST) { sign(offer().copy(clientHost = "claude.аi"), key).open(keys, 1_000) }
        refused(OfferError.STRANGE_HOST) { sign(offer().copy(clientHost = "claude.ai‮"), key).open(keys, 1_000) }
        refused(OfferError.STRANGE_HOST) { sign(offer().copy(clientHost = ""), key).open(keys, 1_000) }
        assertEquals("xn--clude-0ve.ai", sign(offer().copy(clientHost = "xn--clude-0ve.ai"), key).open(keys, 1_000).clientHost)
        sign(offer().copy(clientHost = "127.0.0.1:18943"), key).open(keys, 1_000)
    }

    /** No release client is pinned, so no release offer opens. */
    @Test
    fun aReleaseOfferIsRefused() {
        val key = SoftwareSigner()
        val o = offer().copy(role = AccessWire.ROLE_RELEASE, scopes = listOf("ftw.health.read"))
        refused(OfferError.NOT_FROM_SOURCEFUL) { sign(o, key).open(keysFor(key), 1_000) }
    }

    /**
     * An offer FTW Cloud no longer holds open is answered already. Swift
     * checks it through OfferFlow, which is not ported; this checks the
     * lookup the flow calls.
     */
    @Test
    fun anAnsweredOfferIsRefused() {
        val key = SoftwareSigner()
        val wire = sign(offer(), key).base64url
        val lookup = lookup { reply(200, """{"offer":"$wire","status":"approved"}""") }
        refused(OfferError.USED) { runNow { lookup.byCode("K7QF2MXD") } }
    }

    /** Strict, as the box reads it. */
    @Test
    fun aFieldTheBoxDoesNotKnowIsNoOffer() {
        val key = SoftwareSigner()
        val entries = offer().cbor.entries!! + Cbor.Entry(Cbor.Text("admin"), Cbor.Bool(true))
        val raw = encodeDeterministic(Cbor.Map(entries))
        val s = SignedOffer(raw, OfferKeys.kid(key.publicKey), key.signNow(SignedOffer.signedBytes(raw)))
        refused(OfferError.MALFORMED) { s.open(keysFor(key), 1_000) }
        refused(OfferError.MALFORMED) { SignedOffer.parse("not-cbor") }
    }

    @Test
    fun theLinksFTWCloudMakesAreRead() {
        assertEquals(OfferLink("rid_1", "b2ZmZXI"), OfferLink.parse("https://app.ftw.energy/a#rid_1.b2ZmZXI"))
        // Only the fragment carries a request: a path would reach a log.
        assertNull(OfferLink.parse("https://app.ftw.energy/a/rid_1#b2ZmZXI"))
        assertNull(OfferLink.parse("https://app.ftw.energy/a/rid_1"))
        assertNull(OfferLink.parse("https://app.ftw.energy/a?x=1#rid_1.b2ZmZXI"))
        assertNull(OfferLink.parse("https://app.ftw.energy/p#AAAA"))
        assertNull(OfferLink.parse("https://evil.example/a#rid.offer"))
        assertNull(OfferLink.parse("http://app.ftw.energy/a#rid.offer"))
        assertNull(OfferLink.parse("https://app.ftw.energy/a#rid"))
    }

    @Test
    fun aCodeIsReadAsAnOwnerTypesIt() {
        assertEquals("K7QF2MXD", OfferCode.normalize("k7qf-2mxd"))
        assertEquals("K7QF2MXD", OfferCode.normalize(" K7QF 2MXD "))
        assertNull(OfferCode.normalize("K7QF2MX0"))
        assertNull(OfferCode.normalize("K7QF2MX"))
        assertEquals("K7QF-2MXD", OfferCode.show("K7QF2MXD"))
        val o = GrantOffer().copy(code = "K7QF2MXD")
        assertTrue(OfferCode.matches("k7qf-2mxd", o))
        assertFalse(OfferCode.matches("K7QF2MXE", o))
    }

    /**
     * Typed with no link, the code fetches the offer from FTW Cloud. Swift
     * checks it through OfferFlow, which is not ported; this checks the
     * lookup the flow calls: the URL it asks, the offer it gives, and that
     * a code FTW Cloud does not hold is not found.
     */
    @Test
    fun aCodeFetchesItsOffer() {
        val key = SoftwareSigner()
        val wire = sign(offer(), key).base64url
        val lookup = lookup { req ->
            assertEquals("https://cloud.test/oauth/requests?code=K7QF2MXD", req.url)
            assertEquals("https://app.ftw.energy", req.header("origin"))
            reply(200, """{"offer":"$wire","status":"pending"}""")
        }
        val s = runNow { lookup.byCode("K7QF2MXD") }
        assertEquals("Claude", s.open(keysFor(key), 1_000).client)

        refused(OfferError.NOT_FOUND) { runNow { lookup { reply(404, "") }.byCode("K7QF2MXD") } }
        refused(OfferError.NOT_FOUND) { runNow { lookup { reply(410, "") }.byCode("K7QF2MXD") } }
        refused(OfferError.UNREACHABLE) { runNow { lookup { reply(500, "") }.byCode("K7QF2MXD") } }
        refused(OfferError.UNREACHABLE) { runNow { lookup { throw java.io.IOException("offline") }.byCode("K7QF2MXD") } }
        refused(OfferError.MALFORMED) { runNow { lookup { reply(200, "{}") }.byCode("K7QF2MXD") } }
    }

    /** Not in Swift's own tests: publishing an invitation takes only a well-formed alias. */
    @Test
    fun anInvitationsAliasIsChecked() {
        val bodies = mutableListOf<String>()
        val ok = lookup { req ->
            bodies.add(req.body!!.decodeToString())
            assertEquals("POST", req.method)
            assertEquals("https://cloud.test/oauth/invitations", req.url)
            reply(200, """{"code":"K7M-4PX","expiresAtMs":1792000600000}""")
        }
        assertEquals(InvitationAlias("K7M-4PX", 1_792_000_600_000), runNow { ok.publishInvitation("abc") })
        assertEquals(listOf("""{"invitation":"abc"}"""), bodies)
        refused(OfferError.MALFORMED) { runNow { lookup { reply(200, """{"code":"K7M-4P0","expiresAtMs":1}""") }.publishInvitation("abc") } }
        refused(OfferError.UNREACHABLE) { runNow { lookup { reply(503, "") }.publishInvitation("abc") } }
    }

    /**
     * Not in Swift, where `#if DEBUG` does this: without DebugBuildOnly a
     * caller reaches the release lookup and keys alone. The debug entries
     * fall back to them when the override does not read.
     */
    @Test
    fun onlyADebugBuildMayPointElsewhere() {
        val fetch = HttpSend { reply(404, "") }
        assertEquals("https://cloud.ftw.energy", OfferLookup.current(fetch).base)
        assertEquals("https://127.0.0.1:18443", OfferLookup.debug("https://127.0.0.1:18443", fetch).base)
        for (base in listOf("ftp://x", "not a url", null)) {
            assertEquals("https://cloud.ftw.energy", OfferLookup.debug(base, fetch).base, "$base")
        }
        assertFalse(OfferKeys.current.isEmpty)
        assertEquals(OfferKeys.current, OfferKeys.debug(null))
        val other = SoftwareSigner()
        val pin = "${OfferKeys.kid(other.publicKey)}:${Base64url.encode(other.publicKey)}"
        assertEquals(keysFor(other), OfferKeys.debug("$pin,"))
        assertNull(OfferKeys.debug(pin).pub("s0xLrCPjFa-AoMMl"))
        assertTrue(OfferKeys.debug("").isEmpty)
    }

    /** Not in Swift: no printed form of these carries the capability it holds. */
    @Test
    fun nothingPrintsACapability() {
        val link = OfferLink("REQUEST-ID", "SIGNED-OFFER")
        assertFalse("REQUEST-ID" in link.toString() || "SIGNED-OFFER" in link.toString(), link.toString())
        val alias = InvitationAlias("K7M-4PX", 1_792_000_600_000)
        assertFalse("K7M-4PX" in alias.toString(), alias.toString())
        val o = offer().copy(ticket = "TICKET-1")
        assertFalse("K7QF2MXD" in o.toString() || "TICKET-1" in o.toString(), o.toString())
        val principal = Principal("Claude", "https://claude.ai/x", "TICKET-1")
        assertFalse("TICKET-1" in principal.toString(), principal.toString())
        val request = HttpRequest("https://cloud.test/oauth/requests?code=ABCDEFGH", headers = mapOf("Authorization" to "Bearer pw"), timeoutMs = 1)
        assertEquals("HttpRequest(GET https://cloud.test/oauth/requests)", request.toString())
    }

    /**
     * agent.list's longestMs, read as the box sent it; a box from before it
     * sends none.
     */
    @Test
    fun theBoxSaysHowLongItTakes() {
        val year: Long = 365 * 86_400_000L
        val newer = AgentList.decode(
            Cbor.map(
                "agents" to Cbor.Array(emptyList()),
                "longestMs" to Cbor.Map(
                    listOf(
                        Cbor.Entry(Cbor.Text(Contract.ROLE_AGENT), Cbor.int(year)),
                        Cbor.Entry(Cbor.Text(Contract.ROLE_SUPPORT), Cbor.int(14 * 86_400_000L)),
                    ),
                ),
            ),
        )
        assertEquals(mapOf(Contract.ROLE_AGENT to year, Contract.ROLE_SUPPORT to 14 * 86_400_000L), newer.longestMs)
        val older = AgentList.decode(Cbor.map("agents" to Cbor.Array(emptyList()), "requests" to Cbor.Array(emptyList()), "keys" to Cbor.Array(emptyList())))
        assertTrue(older.longestMs.isEmpty())
    }

    // Helpers

    private fun offer(): GrantOffer = GrantOffer().copy(
        v = 1uL,
        key = ByteArray(32) { 0xa0.toByte() },
        role = AccessWire.ROLE_AGENT,
        client = "Claude",
        clientId = "https://claude.ai/oauth/mcp-oauth-client-metadata",
        clientHost = "claude.ai",
        verified = true,
        scopes = listOf("ftw.live.read", "ftw.plan.read"),
        ttlS = 30uL * 86_400uL,
        code = "K7QF2MXD",
        expMs = 1_000L + 9 * 60_000,
    )

    private fun keysFor(key: SoftwareSigner) = OfferKeys(listOf("${OfferKeys.kid(key.publicKey)}:${Base64url.encode(key.publicKey)}"))

    private fun sign(o: GrantOffer, key: SoftwareSigner): SignedOffer {
        val raw = encodeDeterministic(o.cbor)
        return SignedOffer(raw, OfferKeys.kid(key.publicKey), key.signNow(SignedOffer.signedBytes(raw)))
    }

    private fun reply(status: Int, json: String) = HttpReply(status, json.encodeToByteArray())

    private fun lookup(answer: (energy.ftw.kit.HttpRequest) -> HttpReply) = OfferLookup("https://cloud.test", HttpSend { answer(it) })
}
