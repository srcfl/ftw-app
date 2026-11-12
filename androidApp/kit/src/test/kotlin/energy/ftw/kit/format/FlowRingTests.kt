package energy.ftw.kit.format

import energy.ftw.kit.assertNear
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.FlowPlan
import energy.ftw.kit.state.FlowPlan.Spot
import energy.ftw.kit.state.NowLayout
import energy.ftw.kit.state.RingGeometry
import energy.ftw.kit.strideThrough
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The ring on Now (Ring / Quiet): each node's quarter, how much of it a
 * flow lights, and that its light follows the same rules as a beam's.
 * Ported from FTWKitTests/FormatTests.swift, `FlowRingTests`.
 */
class FlowRingTests {
    private fun target(kw: Double, live: Boolean, node: EnergyNode = EnergyNode.SOLAR): Flow.BeamTarget =
        Flow.BeamTarget(node = node, kw = kw, live = live, flowing = kw * 1000 > Flow.IDLE_W, towardHome = true)

    /**
     * One curve for every node: nothing at rest, a quarter of the quarter up
     * to 0.7 kW, half at 1.8 kW, never past the whole quarter.
     */
    @Test
    fun anArcGrowsWithPowerAndSaturates() {
        assertEquals(0.0, Flow.ringFill(kw = 0.0))
        assertEquals(0.0, Flow.ringFill(kw = 0.04))
        assertEquals(0.25, Flow.ringFill(kw = 0.05))
        assertEquals(0.25, Flow.ringFill(kw = 0.7))
        assertTrue(Flow.ringFill(kw = 0.8) > 0.25)
        assertNear(0.513, Flow.ringFill(kw = 1.8), 0.001)
        assertNear(0.909, Flow.ringFill(kw = 6.0), 0.001)
        assertTrue(Flow.ringFill(kw = 22.0) <= 1)
        assertEquals(Flow.ringFill(kw = 2.4), Flow.ringFill(kw = -2.4))
        assertEquals(0.0, Flow.ringFill(kw = Double.NaN))
        assertEquals(0.0, Flow.ringFill(kw = Double.POSITIVE_INFINITY))
        var last = 0.0
        for (kw in strideThrough(0.1, 12.0, 0.1)) {
            val f = Flow.ringFill(kw = kw)
            assertTrue(f >= last)
            last = f
        }
    }

    /**
     * Each node's quarter faces its corner, the quarters never touch, and
     * the lit part grows from the quarter's middle and stays inside it.
     */
    @Test
    fun eachQuarterFacesItsNode() {
        assertEquals(225.0, FlowPlan.ringAngle(Spot.TOP_LEADING))
        assertEquals(315.0, FlowPlan.ringAngle(Spot.TOP_TRAILING))
        assertEquals(45.0, FlowPlan.ringAngle(Spot.BOTTOM_TRAILING))
        assertEquals(135.0, FlowPlan.ringAngle(Spot.BOTTOM_LEADING))
        assertEquals(270.0, FlowPlan.ringAngle(Spot.TOP))
        assertEquals(90.0, FlowPlan.ringAngle(Spot.BOTTOM))
        val corners = listOf(Spot.TOP_LEADING, Spot.TOP_TRAILING, Spot.BOTTOM_TRAILING, Spot.BOTTOM_LEADING)
        val tracks = corners.map { FlowPlan.ringArc(it, fill = 1.0).track }
        for ((i, a) in tracks.withIndex()) {
            assertNear(90 - FlowPlan.RING_GAP, a.upper - a.lower, 1e-9)
            // No quarter crosses three o'clock, so one sweep gradient from
            // its start covers it.
            assertTrue(a.lower >= 0 && a.upper <= 360)
            for (b in tracks.drop(i + 1)) assertTrue(!a.overlaps(b))
        }
        for (fill in listOf(0.1, 0.5, 1.0)) {
            val arc = FlowPlan.ringArc(Spot.TOP_TRAILING, fill = fill)
            val lit = assertNotNull(arc.lit)
            assertNear(315.0, (lit.lower + lit.upper) / 2, 1e-9)
            assertTrue(lit.lower in arc.track && lit.upper in arc.track)
        }
        assertNull(FlowPlan.ringArc(Spot.TOP_TRAILING, fill = 0.0).lit)
        assertEquals(FlowPlan.ringArc(Spot.TOP_TRAILING, fill = 1.0).lit, FlowPlan.ringArc(Spot.TOP_TRAILING, fill = 2.0).lit)
    }

    /** An arc drawn from the cache never lights, as a beam never does. */
    @Test
    fun aCachedArcNeverGlows() {
        val m = Flow.RingMotion(target(3.2, live = false), at = 0.0)
        var t = 0.0
        while (t <= 5) {
            val f = m.step(target(3.2, live = false), at = t, reduceMotion = false)
            assertEquals(0.0, f.beam.light)
            assertEquals(0.0, f.beam.phase)
            assertNear(Flow.ringFill(kw = 3.2), f.fill, 1e-9)
            t += 1.0 / 60
        }
    }

    /** A new reading grows the arc smoothly, never past the new length, and at once under Reduce Motion. */
    @Test
    fun anArcGrowsToANewReadingWithoutOvershoot() {
        val m = Flow.RingMotion(target(0.6, live = true), at = 0.0)
        val goal = Flow.ringFill(kw = 6.0)
        var t = 0.0
        var last = Flow.ringFill(kw = 0.6)
        // Ten time constants: a critically damped spring is there.
        while (t <= 4) {
            val f = m.step(target(6.0, live = true), at = t, reduceMotion = false)
            assertTrue(f.fill >= last - 1e-9)
            assertTrue(f.fill <= goal + 1e-9)
            last = f.fill
            t += 1.0 / 120
        }
        assertNear(goal, last, 0.001)
        val still = Flow.RingMotion(target(0.6, live = true), at = 0.0)
        assertEquals(goal, still.step(target(6.0, live = true), at = 0.01, reduceMotion = true).fill)
    }

    /**
     * On every phone from the SE to the Pro Max, at every height Now can
     * give the flow and up to the largest standard text, the corner labels
     * clear the ring by 10: the ring shrinks first, then the labels, and the
     * box never leaves the frame. Only at the labels' least size may they
     * come closer.
     */
    @Test
    fun theCornerLabelsNeverTouchTheRing() {
        // The flow's width on each phone, less the page's 16 sides.
        for (width in listOf(343.0, 370.0, 370.0, 408.0)) {
            for (k in listOf(1.0, 1.15, 1.35)) {
                val label = RingGeometry.labelHeight(name = 15 * k, figure = 30 * k, word = 14 * k)
                val labelWidth = minOf(140.0, maxOf(92.0, width * 0.38))
                for (axis in listOf(false, true)) {
                    for (height in strideThrough(NowLayout.MIN_FLOW, NowLayout.MAX_FLOW, 2.0)) {
                        val g = RingGeometry.of(width = width, height = height, label = label, labelWidth = labelWidth, axis = axis)
                        assertTrue(g.box <= height + 0.001)
                        assertTrue(g.diameter >= RingGeometry.LEAST)
                        assertEquals(g.diameter * 0.62, g.hub)
                        // A top label's inner lower corner, from the ring's
                        // middle; on the axis, the middle of its foot.
                        val x = if (axis) 0.0 else width / 2 - labelWidth
                        val y = g.box / 2 - label * g.labelScale
                        val clear = sqrt(x * x + y * y) - (g.radius + g.thickness / 2)
                        if (g.labelScale > RingGeometry.LEAST_SCALE) {
                            assertTrue(clear >= 10 - 0.01, "width $width height $height text ×$k: $clear")
                        }
                        if (g.labelScale < 1) assertEquals(RingGeometry.LEAST, g.diameter)
                    }
                }
            }
        }
    }

    /** Where there is room, the labels keep their size. */
    @Test
    fun theLabelsKeepTheirSizeWhereThereIsRoom() {
        val label = RingGeometry.labelHeight(name = 15.0, figure = 30.0, word = 14.0)
        val pro = RingGeometry.of(width = 370.0, height = 386.0, label = label, labelWidth = 140.0, axis = false)
        assertEquals(1.0, pro.labelScale)
        assertTrue(pro.diameter > 200)
    }

    /**
     * A reading that went out while nothing was drawn, the phone away or the
     * timeline at rest, is dark on the first frame back: a glow that cooled
     * unseen never cools on screen. One that goes out on screen still
     * cools, and one that comes back still ignites.
     */
    @Test
    fun aGlowThatWentOutUnseenIsGoneOnTheFirstFrame() {
        val m = Flow.RingMotion(target(3.2, live = true), at = 0.0)
        m.step(target(3.2, live = true), at = 1.0 / 60, reduceMotion = false)
        val back = m.step(target(3.2, live = false), at = 600.0, reduceMotion = false)
        assertEquals(0.0, back.beam.light)

        val seen = Flow.RingMotion(target(3.2, live = true), at = 0.0)
        seen.step(target(3.2, live = true), at = 1.0 / 60, reduceMotion = false)
        val cooling = seen.step(target(3.2, live = false), at = 2.0 / 60, reduceMotion = false)
        assertTrue(cooling.beam.light > 0.9)

        val lit = Flow.RingMotion(target(3.2, live = false), at = 0.0)
        val first = lit.step(target(3.2, live = true), at = 600.0, reduceMotion = false)
        val later = lit.step(target(3.2, live = true), at = 600.2, reduceMotion = false)
        assertTrue(first.beam.light < 0.05)
        assertTrue(later.beam.light > first.beam.light)
    }
}
