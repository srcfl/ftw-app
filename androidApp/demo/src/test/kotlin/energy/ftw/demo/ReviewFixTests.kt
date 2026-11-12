@file:OptIn(DebugBuildOnly::class)

package energy.ftw.demo

import energy.ftw.kit.support.ManualScheduler
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.protocol.Frame
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Not in Swift: what the review of the demo's port found, held. */
class ReviewFixTests {
    /** The support offer asks for the scopes SimulatedAccess.swift gives it, in its order. */
    @Test
    fun theSupportOfferAsksForWhatTheIPhonesDoes() {
        val now = 1_791_799_200_000.0
        val support = SimulatedAccess.offer(support = true, nowMs = now).open(SimulatedAccess.offerKeys, now.toLong())
        assertEquals(
            listOf(
                "ftw.setup.write", "ftw.config.read", "ftw.diag.run", "ftw.dispatch.hold", "ftw.events.read", "ftw.goals.request",
                "ftw.health.read", "ftw.history.read", "ftw.live.read", "ftw.logs.read", "ftw.plan.read",
            ),
            support.scopes,
        )
        val agent = SimulatedAccess.offer(nowMs = now).open(SimulatedAccess.offerKeys, now.toLong())
        assertEquals(
            listOf(
                "ftw.setup.write", "ftw.config.read", "ftw.diag.run", "ftw.dispatch.hold", "ftw.events.read", "ftw.goals.request",
                "ftw.health.read", "ftw.history.read", "ftw.live.read", "ftw.plan.read",
            ),
            agent.scopes,
        )
    }

    /** The lookup reads the box's clock: on one far from the wall clock, its offer is fresh and its code lives ten minutes. */
    @Test
    fun theLookupReadsTheBoxsClock() = runBlocking {
        val scheduler = ManualScheduler(1_000_000_000_000.0)
        val box = SimulatedBox(scheduler)
        val signed = box.access.lookup.byCode("K7QF2MXD")
        val offer = signed.open(SimulatedAccess.offerKeys, scheduler.nowMs.toLong())
        assertEquals("Claude", offer.client)
        val alias = box.access.lookup.publishInvitation("invitation")
        assertEquals(scheduler.nowMs.toLong() + 600_000, alias.expiresAtMs)
    }

    /** A zone name is read as Foundation's TimeZone(identifier:) reads it: a bare offset is refused, a tz name taken. */
    @Test
    fun aProposedZoneReadsAsOnIPhone() {
        val box = SimulatedBox(ManualScheduler(), SimulatedHouse(ZoneId.of("UTC")))
        val results = mutableListOf<CmdResult>()
        box.send = { f -> Frame.decode(f).envelope.takeIf { it.t == "cmd.result" }?.b?.let { results += CmdResult.from(it) } }
        fun propose(tz: String): CmdResult {
            val cmd = Cbor.map("cmdId" to Cbor.Text("c-$tz"), "op" to Cbor.Text(Contract.OP_SITE_TIME_ZONE_PROPOSE), "args" to Cbor.map("tz" to Cbor.Text(tz)))
            box.receive(Frame.encodeBulk(Envelope("cmd", b = cmd)))
            return assertNotNull(results.lastOrNull { it.cmdId == "c-$tz" })
        }

        val offset = propose("+02:00")
        assertEquals(CmdResult.State.REJECTED, offset.state)
        assertEquals("E_UNKNOWN_OP", offset.errorCode)
        assertEquals("UTC", box.house.timeZone.identifier)

        val stockholm = propose("Europe/Stockholm")
        assertEquals(CmdResult.State.APPLIED, stockholm.state)
        assertEquals("Europe/Stockholm", box.house.timeZone.identifier)
    }
}
