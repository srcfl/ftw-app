package energy.ftw.kit.state

import energy.ftw.demo.LoopbackCarrier
import energy.ftw.demo.SimulatedBox
import energy.ftw.demo.SimulatedHouse
import energy.ftw.kit.access.AccessWire
import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.ZoneId
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The twin of HouseholdClockTests.swift. */
class HouseholdClockTests {
    private val owner = setOf("ftw.live.read", "ftw.setup.write")

    @Test
    fun aBoxOnUTCIsOfferedThePhonesZone() {
        assertEquals("Europe/Stockholm", HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = "Europe/Stockholm", scopes = owner))
        assertEquals("Europe/Stockholm", HouseholdClock.zoneToOffer(boxTZ = "Etc/UTC", phoneTZ = "Europe/Stockholm", scopes = owner))
    }

    @Test
    fun aBoxWithAZoneOfItsOwnIsOfferedNothing() {
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "Europe/Stockholm", phoneTZ = "America/New_York", scopes = owner))
    }

    @Test
    fun aPhoneOnUTCOrWithoutSetupOffersNothing() {
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = "GMT", scopes = owner))
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = null, scopes = owner))
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = "Europe/Stockholm", scopes = setOf("ftw.live.read")))
    }

    /**
     * Android's own. The scopes AccessWire names are written by hand, on
     * iPhone too; each must be one the registry has, so a name the box
     * does not know never gates the offer or a grant.
     */
    @Test
    fun theScopesAccessWireNamesAreTheRegistrys() {
        for (scope in listOf(AccessWire.SCOPE_SETUP, AccessWire.SCOPE_HOLD, AccessWire.SCOPE_REQUEST)) {
            assertTrue(scope in Contract.SCOPES, scope)
        }
    }
}

/** Erik's box (31 October 2026): Docker on UTC, so 17:00 was met at 18:00. */
class HouseholdClockFlowTests {
    private data class Started(val app: AppModel, val box: SimulatedBox, val scheduler: ManualScheduler)

    private fun TestScope.start(boxZone: ZoneId): Started {
        val scheduler = ManualScheduler(CarTextTests.t)
        var made: SimulatedBox? = null
        val app = AppModel(
            MemoryStore(), files = null, passkeys = null, scope = backgroundScope, scheduler = scheduler,
            build = "test", ua = "test", makeSocket = noSockets,
            demo = { s ->
                val box = SimulatedBox(s, SimulatedHouse(timeZone = boxZone))
                made = box
                LoopbackCarrier(box, s)
            },
        )
        app.startDemo()
        val site = assertNotNull(app.site)
        site.phoneTimeZone = { "Europe/Stockholm" }
        return Started(app, assertNotNull(made), scheduler)
    }

    /** Runs the clock for [ms], or until [done] holds. */
    private fun TestScope.run(scheduler: ManualScheduler, ms: Double, done: () -> Boolean = { false }) {
        var left = ms
        while (left > 0 && !done()) {
            runCurrent()
            scheduler.advance(min(50.0, left))
            left -= 50
        }
        runCurrent()
    }

    @Test
    fun aBoxOnUTCTakesThePhonesZoneOnce() = runTest {
        val (_, box, scheduler) = start(ZoneId.of("UTC"))
        run(scheduler, 2_000.0) { box.house.timeZone.id == "Europe/Stockholm" }
        run(scheduler, 2_000.0)
        assertEquals(1, box.receivedCommands.count { it == Contract.OP_SITE_TIME_ZONE_PROPOSE })
        assertEquals("Europe/Stockholm", box.house.timeZone.id)
    }

    @Test
    fun aBoxThatKeepsAZoneIsNotOfferedOne() = runTest {
        val (_, box, scheduler) = start(CarTextTests.stockholm)
        run(scheduler, 2_000.0) { Contract.OP_SITE_TIME_ZONE_PROPOSE in box.receivedCommands }
        assertFalse(Contract.OP_SITE_TIME_ZONE_PROPOSE in box.receivedCommands)
    }
}
