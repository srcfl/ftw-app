package energy.ftw.kit.protocol

import energy.ftw.demo.SimulatedBox
import energy.ftw.demo.SimulatedHouse
import energy.ftw.kit.format.CarFlowTests
import energy.ftw.kit.format.Loadpoint
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.support.bytesFromHex
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The plan reaches the car the moment the box replans. A box that pushes
 * its plan redraws each car from the push; an older box is read once when
 * FTW Cloud says a cable went in, each quarter while a car is plugged in,
 * and every 15 s while it says the plan is being made.
 *
 * Left out: `anOldBoxIsReadOnceWhenFTWCloudSaysTheCableWentIn`, whose
 * cable comes as FTW Cloud's car record (`site.cloudCars`, `CarEntry`: A9).
 */
class PlanPushTests {
    private fun reads(box: SimulatedBox): Int = box.receivedRequests.count { it == "GET /api/loadpoints" }

    /** The bytes srcfl/ftw pins in TestThePlanWithChargersVector. */
    @Test
    fun thePlanWithChargersDecodesFromTheBoxsBytes() {
        val hex = "a6637265760765736c6f747381a765677269645719012c66726561736f6e70657870656e736976655f696d706f72746773746172744d731b000001a131ea48806862617474657279573904af6a6475726174696f6e4d731a000dbba06a70726963654d696e6f7218576b736f635065726d696c6c65190280657374616c65f4686365696c696e6757f668636861726765727382a962696465656173656567676f616c5265761acafebabe6770656e64696e67f467746f74616c5768191ce86777696e646f777381a3627768191ce865656e644d731b000001a1325825806773746172744d731b000001a131ea4880686f75746461746564f469706c7567676564496ef56b73686f727466616c6c57681904b06c677269644465666572726564f5a9626964666761726167656563617249647820303132333435363738396162636465663031323334353637383961626364656667676f616c526576076770656e64696e67f567746f74616c5768006777696e646f777380686f75746461746564f569706c7567676564496ef46c677269644465666572726564f468757074696d654d731a0036ee80"
        val plan = Plan.from(decodeCbor(bytesFromHex(hex)))
        assertEquals(7uL, plan.rev)
        assertEquals(640.0, plan.slots.firstOrNull()?.socPermille)
        val chargers = assertNotNull(plan.chargers)
        assertEquals(
            listOf(
                PlanCharger(
                    id = "easee", pluggedIn = true, gridDeferred = true, goalRev = 3_405_691_582u,
                    windows = listOf(Loadpoint.Window(1_791_838_800_000.0, 1_791_846_000_000.0, null, 7_400.0)), totalWh = 7_400.0, shortfallWh = 1_200.0,
                ),
                PlanCharger(id = "garage", carId = "0123456789abcdef0123456789abcdef", pluggedIn = false, pending = true, outdated = true, goalRev = 7u, windows = emptyList(), totalWh = 0.0),
            ),
            chargers,
        )
        // A plan from a box without chargers says so with null, not an
        // empty list.
        assertNull(Plan.from(Plan(rev = 1uL, uptimeMs = 0.0, slots = emptyList(), stale = false, ceilingW = null).wire).chargers)
        assertEquals(plan, Plan.from(plan.wire))
    }

    @Test
    fun aPushedPlanMovesTheCarsWindowsWithoutARead() = runTest {
        val rig = CarFlowTests.Rig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        home.loadpoints.activate()
        rig.run(1_500.0)
        assertEquals(1, reads(box))
        val before = assertNotNull(home.loadpoints.windows["garage"]?.firstOrNull())

        // The car's level moves on the box, its goal stays: the box replans
        // and pushes, pending at once and then the new plan.
        box.house.carSocFraction = 0.05
        box.replan()
        rig.run(150.0)
        assertEquals(true, home.loadpoints.points.firstOrNull()?.planPending)
        // The box goes on with the plan it has while it makes the next.
        assertEquals(false, home.loadpoints.windows["garage"]?.isEmpty())
        rig.run(850.0)
        val after = assertNotNull(home.loadpoints.windows["garage"]?.firstOrNull())
        assertTrue(after.toMs > before.toMs)
        assertEquals(1, reads(box))
        val car = assertNotNull(home.loadpoints.points.firstOrNull())
        assertEquals(listOf(after), car.planWindows)
        assertFalse(car.planPending)
        assertNotNull(home.loadpoints.shortfallWh["garage"])
        // Now's strip, the plan view and the watch draw from PlanShare.
        assertEquals(after.toMs, home.nodes.planShare.entry.charges.firstOrNull()?.toMs)
        assertEquals(home.site.session.plan?.rev, home.nodes.plan.plan?.rev)

        // Nothing reads the car again while the plan holds.
        rig.run(60_000.0, step = 500.0)
        assertEquals(1, reads(box))
    }

    /**
     * A cable plugged in arrives on the pushed plan: the windows at once,
     * and one read for the rest of the car.
     */
    @Test
    fun aPlugInOnThePushIsReadOnceForTheRestOfTheCar() = runTest {
        val rig = CarFlowTests.Rig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        box.setCarPluggedIn(false)
        rig.run(1_000.0)
        home.loadpoints.activate()
        rig.run(1_500.0)
        assertEquals(1, reads(box))
        assertEquals(false, home.loadpoints.points.firstOrNull()?.pluggedIn)

        box.setCarPluggedIn(true)
        // The box says pending as the replan starts; the loopback takes
        // 120 ms. The cable has landed, and the read it asks for has not
        // reached the box yet.
        rig.run(150.0)
        assertEquals(1, reads(box))
        assertEquals(true, home.loadpoints.points.firstOrNull()?.pluggedIn)
        assertEquals(true, home.loadpoints.points.firstOrNull()?.planPending)
        rig.run(1_500.0)
        assertEquals(2, reads(box))
        assertEquals(false, home.loadpoints.points.firstOrNull()?.planPending)
        assertEquals(false, home.loadpoints.windows["garage"]?.isEmpty())
        rig.run(60_000.0, step = 500.0)
        assertEquals(2, reads(box))
    }

    /**
     * A goal changed elsewhere (the box's page, another phone) moves the
     * goal revision on the push: the car is read once for its new goal.
     */
    @Test
    fun aGoalChangedElsewhereIsReadOnce() = runTest {
        val rig = CarFlowTests.Rig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        home.loadpoints.activate()
        rig.run(1_500.0)
        // A first push gives the goal's revision.
        box.replan()
        rig.run(1_000.0)
        assertEquals(1, reads(box))

        box.house.schedule = SimulatedHouse.Schedule(0.95, 6 * 60, true, 0b0011111, 0.0)
        box.replan()
        rig.run(1_500.0)
        assertEquals(2, reads(box))
        assertEquals(95.0, home.loadpoints.points.firstOrNull()?.schedule?.socPct)
        rig.run(60_000.0, step = 500.0)
        assertEquals(2, reads(box))
    }

    /**
     * A read the box answered before the cable went in, landing after the
     * push that says it is in, leaves the cable in.
     */
    @Test
    fun aReadOnTheWireKeepsTheCableANewerPushGave() = runTest {
        val rig = CarFlowTests.Rig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        box.setCarPluggedIn(false)
        rig.run(1_000.0)
        home.loadpoints.activate()
        rig.run(1_500.0)
        assertEquals(false, home.loadpoints.points.firstOrNull()?.pluggedIn)

        box.answerDelayMs = 2_000.0
        home.loadpoints.reread()
        rig.run(300.0)
        assertEquals(2, reads(box))
        box.setCarPluggedIn(true)
        rig.run(1_000.0)
        assertEquals(true, home.loadpoints.points.firstOrNull()?.pluggedIn)
        // The answer made before the cable went in lands now.
        rig.run(1_500.0)
        assertEquals(true, home.loadpoints.points.firstOrNull()?.pluggedIn)
    }

    /**
     * An older box that says its plan is being made is asked again about
     * every 15 s, and no longer once the plan is there.
     */
    @Test
    fun anOldBoxMakingItsPlanIsAskedEvery15s() = runTest {
        val rig = CarFlowTests.Rig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        box.pushesPlan = false
        box.replanMs = 40_000.0
        // Now asks for the plan, which comes without chargers: an older box.
        home.nodes.plan.activate()
        home.loadpoints.activate()
        rig.run(2_000.0)
        assertNotNull(home.site.session.plan)
        assertNull(home.site.session.plan?.chargers)

        box.house.schedule = SimulatedHouse.Schedule(0.95, 7 * 60, true, 0b0011111, 0.0)
        box.replan()
        home.loadpoints.reread()
        rig.run(1_000.0)
        assertEquals(true, home.loadpoints.points.firstOrNull()?.planPending)
        val pending = reads(box)
        rig.run(30_000.0, step = 250.0)
        assertTrue(reads(box) - pending >= 2)
        assertTrue(reads(box) - pending <= 3)

        // The plan is made at 40 s: the next ask finds it, and that is all.
        rig.run(16_000.0, step = 250.0)
        assertEquals(false, home.loadpoints.points.firstOrNull()?.planPending)
        assertEquals(false, home.loadpoints.windows["garage"]?.isEmpty())
        val done = reads(box)
        rig.run(60_000.0, step = 500.0)
        assertTrue(reads(box) <= done + 1)
    }
}
