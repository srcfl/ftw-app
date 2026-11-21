package energy.ftw.kit.state

import energy.ftw.kit.assertNear
import energy.ftw.kit.state.EnergyNode.BATTERY
import energy.ftw.kit.state.EnergyNode.CAR
import energy.ftw.kit.state.EnergyNode.GRID
import energy.ftw.kit.state.EnergyNode.HOME
import energy.ftw.kit.state.EnergyNode.SOLAR
import energy.ftw.kit.strideThrough
import energy.ftw.shared.charts.PlanStrip
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Now's fixed page: the flow's size and place come from the screen and the
 * home's shape alone. Ported from FTWKitTests/StatusLineTests.swift,
 * `NowLayoutTests`.
 */
class NowLayoutTests {
    /** 60 % of the room, from 232 to 420, centred: the ground above the flow and the ground below it match. */
    @Test
    fun theFlowTakesItsShareOfTheRoomCentred() {
        // A small room: the floor, centred.
        val small = NowLayout.of(room = 300.0)
        assertEquals(232.0, small.flow)
        // A middle room: 60 % of the room, then the ground past the air.
        val se = NowLayout.of(room = 444.0)
        assertTrue(se.flow > 444 * 0.6)
        assertNear(444 - se.grow - 2 * NowLayout.AIR, se.flow, 0.001)
        val pro = NowLayout.of(room = 520.0)
        assertNear(520 - pro.grow - 2 * NowLayout.AIR, pro.flow, 0.001)
        // A Pro Max reaches the cap: never more than 420.
        val pm = NowLayout.of(room = 731.0)
        assertEquals(420.0, pm.flow)
        assertEquals(420.0, NowLayout.of(room = 2_000.0).flow)
        for (l in listOf(se, pm, NowLayout.of(room = 2_000.0), NowLayout.of(room = 300.0))) {
            val room = l.flow + l.grow + 2 * l.above
            val below = room - l.above - l.flow - l.grow
            assertNear(l.above, below, 0.001, "$l")
        }
    }

    /** What the flow's 60 % leaves, the price row takes 60 % of, from 20 to 140, and never the gap the flow keeps from the plan. */
    @Test
    fun thePriceRowGrowsWithTheGround() {
        val pm = NowLayout.of(room = 731.0)
        assertEquals(140.0, pm.price)
        val se = NowLayout.of(room = 444.0)
        assertNear((444 - 444 * 0.6) * 0.6, se.price, 0.001)
        assertEquals(140.0, NowLayout.of(room = 2_000.0).price)
        assertNear((300.0 - 232) * 0.6, NowLayout.of(room = 300.0).price, 0.001)
        assertEquals(20.0, NowLayout.of(room = 240.0).price)
        assertEquals(0.0, NowLayout.of(room = 240.0).grow)
    }

    /**
     * At every height the flow, the grown strip and the ground around them
     * fill the room exactly, the ground below is at least the gap, and the
     * strip never asks for a price row its drawing cannot reach.
     */
    @Test
    fun everyRoomFitsAndTheStripCanReachWhatItIsGiven() {
        for (room in strideThrough(232.0, 1_200.0, 7.0)) {
            val l = NowLayout.of(room = room)
            val below = room - l.above - l.flow - l.grow
            assertTrue(below >= NowLayout.GAP - 0.001, "$room")
            assertTrue(l.above >= 0 && l.flow > 0, "$room")
            assertTrue(l.price >= PlanStrip.LEAST_PRICE && l.price <= PlanStrip.MOST_PRICE, "$room")
        }
    }

    /**
     * Past 32 dp above the flow and below it, the ground goes to the flow up
     * to its cap, so the ring is as large as the page allows; the price row
     * keeps what it had (Fredrik, 21 Nov 2026).
     */
    @Test
    fun theFlowTakesTheGroundPastTheAir() {
        for (room in strideThrough(232.0, 1_200.0, 7.0)) {
            val l = NowLayout.of(room = room)
            val below = room - l.above - l.flow - l.grow
            assertTrue(l.above <= NowLayout.AIR + 0.001 || l.flow == NowLayout.MAX_FLOW, "$room")
            assertTrue(below <= NowLayout.AIR + 0.001 || l.flow == NowLayout.MAX_FLOW, "$room")
            assertTrue(
                l.flow >= min(NowLayout.MAX_FLOW, max(NowLayout.MIN_FLOW, room * NowLayout.SHARE)) - 0.001 ||
                    l.flow == room - NowLayout.GAP,
                "$room",
            )
        }
        // A middle room: the ground is 32 dp each side.
        assertNear(NowLayout.AIR, NowLayout.of(room = 444.0).above, 0.001)
        // A small phone has no ground to spare and is as it was.
        assertEquals(232.0, NowLayout.of(room = 300.0).flow)
        // A Pro Max is at the cap already.
        assertEquals(NowLayout.MAX_FLOW, NowLayout.of(room = 731.0).flow)
    }

    /** A small room: the flow gives way before the gap does, and nothing is ever below zero. */
    @Test
    fun aSmallRoomKeepsTheGap() {
        assertEquals(200 - NowLayout.GAP, NowLayout.of(room = 200.0).flow)
        assertEquals(0.0, NowLayout.of(room = 200.0).above)
        assertEquals(0.0, NowLayout.of(room = 240.0).above)
        assertEquals(0.0, NowLayout.of(room = -5.0).flow)
        assertEquals(0.0, NowLayout.of(room = -5.0).above)
        assertEquals(20.0, NowLayout.of(room = -5.0).price)
    }

    /** A node on the axis asks for more, past the cap, within the room. */
    @Test
    fun aNodeOnTheAxisAsksForMore() {
        val y = FlowPlan.least(listOf(SOLAR, BATTERY, HOME, GRID))
        assertTrue(y > NowLayout.MIN_FLOW)
        // Where 60 % of the room is less than the axis needs.
        assertEquals(y, NowLayout.of(room = 400.0, least = y).flow)
        assertEquals(max(y, 420.0), NowLayout.of(room = 2_000.0, least = y).flow)
        assertEquals(250 - NowLayout.GAP, NowLayout.of(room = 250.0, least = y).flow)
        assertEquals(NowLayout.MIN_FLOW, FlowPlan.least(listOf(SOLAR, BATTERY, HOME, GRID, CAR)))
    }
}
