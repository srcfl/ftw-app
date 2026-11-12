package energy.ftw.kit.protocol

import energy.ftw.kit.format.Loadpoint
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.support.bytesFromHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The decoding test of PlanPushTests.swift. The rest of that file follows
 * a pushed plan through the chargers' model and the demo box, and comes
 * with them.
 */
class PlanPushTests {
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
}
