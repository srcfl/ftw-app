package energy.ftw.kit.protocol

import energy.ftw.kit.carrier.CarrierStatus
import energy.ftw.kit.carrier.NoiseCarrier
import energy.ftw.kit.carrier.RelayCarrier
import energy.ftw.kit.carrier.Rendezvous
import energy.ftw.kit.carrier.Rig
import energy.ftw.kit.support.parseJson
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SessionPhase
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.protocol.TerminateReason
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The path of a URI, split into its parts, as Swift's `path.split(separator: "/")`. */
private fun parts(url: java.net.URI): List<String> = url.path.split("/").filter { it.isNotEmpty() }

/**
 * The twin of SessionTests.swift: the whole stack (relay, Noise, session)
 * against a box in this process. The box is [energy.ftw.kit.carrier.TestBox],
 * which stands in for the iPhone's `SimulatedBox` until `:demo` has it.
 */
class SessionTests {
    @Test
    fun theWholeStackReachesAStream() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val s = rig.session.state
        assertEquals(SessionPhase.STREAMING, s.phase)
        assertEquals(CarrierKind.RELAY, s.carrier)
        assertTrue(s.heardFromBox)
        assertTrue(Contract.CAP_API_PASSTHROUGH in s.caps)
        assertNotNull(s.fields[Contract.FID.GRID_W])
        assertEquals("planner_passive_arbitrage", s.modes.firstOrNull()?.key)
        // The pairing code travelled, encrypted, in message 1.
        assertContentEquals(rig.pairingCode, rig.endpoint.handshakePayloads.first())

        // The relay only ever saw the rotating handle, never a key.
        val p = parts(rig.relay.dialled.first())
        assertEquals(4, p.size)
        assertEquals("r", p[0])
        assertEquals("app", p[3])
        assertEquals(Rendezvous.handle(ByteArray(32) { 9 }, p[1].toLong()), p[2])
    }

    @Test
    fun laneZeroFramesAreOneSizeOnTheWire() = runTest {
        val rig = Rig(this)
        rig.run(5_000.0, step = 100.0)
        // Everything the app sent after the handshake on lane 0: hello, sub.
        val sent = assertNotNull(rig.relay.current?.sent)
        val transport = sent.drop(1)
        assertTrue(transport.isNotEmpty())
        assertEquals(setOf(512 + NoiseTransport.OVERHEAD), transport.map { it.size }.toSet())
    }

    @Test
    fun telemetryKeepsArriving() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val before = rig.session.state.uptimeMs
        rig.run(3_000.0, step = 100.0)
        assertTrue(rig.session.state.uptimeMs > before)
    }

    @Test
    fun theBoxsOwnAPIAnswersInJSON() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val task = task { rig.session.api(ApiRequest(ApiMethod.GET, "/api/status")) }
        rig.run(200.0)
        val response = task.value
        assertEquals(200, response.status)
        val json = assertNotNull(parseJson(response.body))
        assertEquals(25.0, json["fuse"]?.get("max_amps")?.number)
    }

    @Test
    fun aLargeAnswerArrivesInOrderedChunks() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        // Ninety days of ledger is several chunks.
        val task = task { rig.session.api(ApiRequest(ApiMethod.GET, "/api/energy/daily", mapOf("days" to "90"))) }
        rig.run(300.0)
        val response = task.value
        assertTrue(response.body.size > 12_288)
        assertEquals(90, parseJson(response.body)?.get("days")?.array?.size)
    }

    @Test
    fun refusalsArriveAsCodesAndNoHandlerRan() = runTest {
        val rig = Rig(this, requireStepUp = true)
        rig.run(200.0)
        for ((req, code) in listOf(
            ApiRequest(ApiMethod.DELETE, "/api/loadpoints/garage/schedule") to "E_NEEDS_STEP_UP",
            ApiRequest(ApiMethod.POST, "/api/mode") to "E_USE_CMD",
            ApiRequest(ApiMethod.GET, "/api/config") to "E_LOCAL_ONLY",
            ApiRequest(ApiMethod.GET, "/api/nothing/here") to "E_UNKNOWN_OP",
        )) {
            val task = task { rig.session.api(req) }
            rig.run(100.0)
            val refusal = assertFailsWith<BoxRefusal>("${req.path} answered") { task.value }
            assertEquals(code, refusal.detail.code)
        }
        // The same request with the flag goes through.
        val task = task { rig.session.api(ApiRequest(ApiMethod.DELETE, "/api/loadpoints/garage/schedule", stepUp = true)) }
        rig.run(100.0)
        assertEquals(200, task.value.status)
    }

    @Test
    fun oneAPICallIsOnTheWireAtATime() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val a = task { rig.session.api(ApiRequest(ApiMethod.GET, "/api/status")) }
        val b = task { rig.session.api(ApiRequest(ApiMethod.GET, "/api/loadpoints")) }
        rig.run(400.0)
        assertEquals(200, a.value.status)
        assertEquals(200, b.value.status)
    }

    @Test
    fun aModeCommandIsAckedAndApplied() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val task = task { rig.session.command(Contract.OP_SET_MODE, listOf("mode" to Cbor.Text("self_consumption"))) }
        rig.run(200.0)
        val result = task.value
        assertEquals(CmdResult.State.APPLIED, result.state)
        assertEquals(3.0, result.observedValue)
        rig.run(1_500.0, step = 100.0)
        assertEquals(3.0, rig.session.state.fields[Contract.FID.MODE])
    }

    @Test
    fun noAckMeansItNeverReachedTheBox() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.box.mute = true
        val task = task { rig.session.command(Contract.OP_SET_MODE, listOf("mode" to Cbor.Text("idle"))) }
        rig.run(Session.CMD_ACK_TIMEOUT_MS + 100, step = 100.0)
        val e = assertFailsWith<CommandError>("a silent box confirmed") { task.value }
        assertEquals("E_NO_ACK", e.code)
    }

    @Test
    fun ackedButNeverConfirmedIsItsOwnAnswer() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.box.neverConfirm = true
        val task = task { rig.session.command(Contract.OP_SET_MODE, listOf("mode" to Cbor.Text("idle"))) }
        rig.run(Session.CMD_CONFIRM_TIMEOUT_MS + 200, step = 100.0)
        assertEquals(CmdResult.State.UNCONFIRMED, task.value.state)
    }

    @Test
    fun aDropSettlesEveryRequestInFlight() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.box.mute = true
        val task = task { rig.session.prices(rig.scheduler.nowMs, rig.scheduler.nowMs + 3_600_000) }
        rig.run(50.0)
        rig.relay.closeCurrent(1006, "")
        rig.run(20.0)
        assertFailsWith<SessionError.CarrierClosed> { task.value }
        assertEquals(SessionPhase.FAILED, rig.session.state.phase)
        // Readings stay, older.
        assertTrue(rig.session.state.fields.isNotEmpty())
    }

    @Test
    fun theSessionComesBackAfterADrop() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.relay.closeCurrent(1006, "")
        // Full-jitter backoff at the scheduler's 0.5: 250 ms, then a new
        // socket, a new handshake and a new stream.
        rig.endpoint.dropSession()
        rig.run(1_000.0, step = 20.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
        assertEquals(2, rig.relay.dialled.size)
    }

    @Test
    fun theBoxLeavingAndReturningKeepsOneSocket() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.relay.boxLeaves()
        rig.run(20.0)
        assertEquals(SessionPhase.FAILED, rig.session.state.phase)
        rig.relay.boxReturns()
        rig.run(300.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
        assertEquals(1, rig.relay.dialled.size)
    }

    @Test
    fun aRelayEpochCorrectionIsTakenOnlyWhenSmall() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val ours = Rendezvous.epoch(rig.scheduler.nowMs.toLong())
        rig.relay.closeCurrent(RelayCarrier.CLOSE_EPOCH, (ours + 1).toString())
        rig.run(100.0)
        assertEquals((ours + 1).toString(), parts(rig.relay.dialled.last())[1])

        // A relay naming an epoch a year away is not a clock correction.
        rig.relay.closeCurrent(RelayCarrier.CLOSE_EPOCH, (ours + 9_000).toString())
        rig.run(100.0)
        assertEquals((ours + 1).toString(), parts(rig.relay.dialled.last())[1])
    }

    @Test
    fun aSilentBoxEndsTheHandshakeAndItIsRetried() = runTest {
        val rig = Rig(this, connect = false)
        rig.endpoint.refuse = true
        rig.session.connect(rig.noise)
        rig.run(NoiseCarrier.HANDSHAKE_DEADLINE_MS + 100, step = 200.0)
        val status = assertIs<CarrierStatus.Closed>(rig.noise.status, "still ${rig.noise.status}")
        assertEquals("the box did not answer", status.reason)
        assertTrue(status.retryable)
        rig.endpoint.refuse = false
        rig.run(20_000.0, step = 200.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
    }

    @Test
    fun aForeignFrameOnTheRoomIsIgnored() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.relay.current?.deliver(randomBytes(528))
        rig.relay.current?.deliver(randomBytes(48))
        rig.run(1_500.0, step = 100.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
    }

    @Test
    fun aStartingBoxIsAskedAgainOnItsOwnTimer() = runTest {
        val rig = Rig(this, connect = false)
        rig.box.booting = true
        rig.session.connect(rig.noise)
        rig.run(200.0)
        assertEquals(SessionPhase.BOOTING, rig.session.state.phase)
        assertEquals("vacuum", rig.session.state.boot?.phase)
        rig.box.booting = false
        rig.run(Session.BOOT_RETRY_MS + 200, step = 100.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
    }

    @Test
    fun timesGoOutAsWholeMilliseconds() = runTest {
        // A real box drops a query whose times carry a fraction, and a
        // phone's clock has one. Found against a live box.
        val rig = Rig(this)
        rig.run(200.0)
        val at = rig.scheduler.nowMs + 0.25
        val task = task { rig.session.prices(at, at + 3_600_000.5) }
        rig.run(200.0)
        assertFalse(task.value.slots.isEmpty())
    }

    @Test
    fun pricesAreAsked() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val prices = task { rig.session.prices(rig.scheduler.nowMs, rig.scheduler.nowMs + 86_400_000) }
        rig.run(200.0)
        assertEquals("SEK", prices.value.currency)
    }

    /**
     * The relay serves four streams a home. A fifth phone is turned away
     * with 4429 before it reaches the box, and that is not a fault.
     */
    @Test
    fun aFullRelayIsBusyNotBroken() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.relay.closeCurrent(RelayCarrier.CLOSE_BUSY, "streams")
        rig.run(20.0)
        assertTrue(rig.session.state.busy)
        assertEquals(SessionPhase.FAILED, rig.session.state.phase)
        // The readings stay, and the next stream clears it.
        assertTrue(rig.session.state.fields.isNotEmpty())
        rig.endpoint.dropSession()
        rig.run(1_000.0, step = 20.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
        assertFalse(rig.session.state.busy)
    }

    @Test
    fun revocationTerminatesAndSaysWhy() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val frame = Frame.encodeBulk(Envelope("session.terminate", b = Cbor.map("reason" to Cbor.Text("revoked"))))
        rig.box.send?.invoke(frame)
        rig.run(50.0)
        assertEquals(SessionPhase.TERMINATED, rig.session.state.phase)
        assertEquals(TerminateReason.REVOKED, rig.session.state.terminated)
    }

    @Test
    fun cachedReadingsNeverOverwriteALiveCarrier() = runTest {
        val rig = Rig(this)
        // Until the handshake to the box completes, the cache is honestly
        // what is on screen.
        val old = SessionState(fields = mapOf(Contract.FID.GRID_W to 1_234.0))
        repeat(20) {
            if (rig.session.state.phase != SessionPhase.HANDSHAKING) rig.run(5.0, step = 5.0)
        }
        assertEquals(SessionPhase.HANDSHAKING, rig.session.state.phase)
        // Mid-handshake: the cache paints data, never the phase or carrier.
        rig.session.restore(CachedSnapshot("s", 0.0, old))
        assertEquals(SessionPhase.HANDSHAKING, rig.session.state.phase)
        assertEquals(CarrierKind.RELAY, rig.session.state.carrier)
        assertEquals(1_234.0, rig.session.state.fields[Contract.FID.GRID_W])
        rig.run(200.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
        rig.session.restore(CachedSnapshot("s", 0.0, old))
        assertNotEquals(1_234.0, rig.session.state.fields[Contract.FID.GRID_W])
    }
}
