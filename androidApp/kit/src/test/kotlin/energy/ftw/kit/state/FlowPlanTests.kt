package energy.ftw.kit.state

import energy.ftw.kit.state.EnergyNode.BATTERY
import energy.ftw.kit.state.EnergyNode.CAR
import energy.ftw.kit.state.EnergyNode.GRID
import energy.ftw.kit.state.EnergyNode.HOME
import energy.ftw.kit.state.EnergyNode.SOLAR
import energy.ftw.kit.state.FlowPlan.Spot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where the flow's parts sit, by the box's own rules. Ported from
 * FTWKitTests/FormatTests.swift, `FlowPlanTests`.
 */
class FlowPlanTests {
    private val all = listOf(SOLAR, BATTERY, HOME, GRID, CAR)

    @Test
    fun eachNodeHasItsCornerAndAMissingPartnerMovesItOntoTheAxis() {
        assertEquals(
            listOf(Spot.TOP_LEADING, Spot.TOP_TRAILING, Spot.CENTER, Spot.BOTTOM_LEADING, Spot.BOTTOM_TRAILING),
            all.map { FlowPlan.spot(it, all) },
        )
        // No car: a Y with the grid under the home.
        val noCar = listOf(SOLAR, BATTERY, HOME, GRID)
        assertEquals(Spot.BOTTOM, FlowPlan.spot(GRID, noCar))
        assertEquals(Spot.TOP_LEADING, FlowPlan.spot(SOLAR, noCar))
        // Only the sun and the grid: a straight line.
        val line = listOf(SOLAR, HOME, GRID)
        assertEquals(Spot.TOP, FlowPlan.spot(SOLAR, line))
        assertEquals(Spot.BOTTOM, FlowPlan.spot(GRID, line))
        // The axis needs more height than the corners.
        assertEquals(NowLayout.MIN_FLOW, FlowPlan.least(all))
        assertTrue(FlowPlan.least(noCar) > NowLayout.MIN_FLOW)
        assertEquals(FlowPlan.least(noCar), FlowPlan.least(line))
    }

    /** The lit half a draw loop reads is the lit arc's, for every fill. */
    @Test
    fun theLitHalfIsTheArcs() {
        for (i in -2..24) {
            val fill = i / 20.0
            val half = FlowPlan.ringLitHalf(fill)
            val lit = FlowPlan.ringArc(Spot.BOTTOM_TRAILING, fill).lit
            if (lit == null) {
                assertEquals(0.0, half)
            } else {
                assertEquals((lit.upper - lit.lower) / 2, half, 1e-12)
            }
        }
        assertEquals(FlowPlan.RING_HALF, FlowPlan.ringLitHalf(1.0))
    }
}
