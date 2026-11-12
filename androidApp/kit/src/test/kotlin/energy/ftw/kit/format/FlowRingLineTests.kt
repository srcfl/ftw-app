package energy.ftw.kit.format

import energy.ftw.kit.assertNear
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.strideThrough
import energy.ftw.kit.strideTo
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Steady flow (J): lines of light on the way between an arc and the home,
 * and the swell each reading from the box sends along the arc. Ported from
 * FTWKitTests/FormatTests.swift, `FlowRingLineTests`.
 */
class FlowRingLineTests {
    private fun target(kw: Double, live: Boolean = true): Flow.BeamTarget =
        Flow.BeamTarget(node = EnergyNode.SOLAR, kw = kw, live = live, flowing = kw * 1000 > Flow.IDLE_W, towardHome = true)

    /**
     * The lines sit a wavelength apart along the way, inside it, and move
     * toward the home for power coming into it and toward the arc for power
     * leaving it as the phase grows.
     */
    @Test
    fun theLinesRunTheWayThePowerFlows() {
        val length = 30.4
        for (toward in listOf(true, false)) {
            for (phase in strideTo(0.0, 3.0, 0.07)) {
                val ps = Flow.ringLines(phase = phase, length = length, towardHome = toward)
                assertTrue(ps.all { it in 0.0..1.0 })
                for ((a, b) in ps.zipWithNext()) assertNear(Flow.WAVELENGTH, abs(b - a) * length, 1e-9)
                assertTrue(ps.size == 2 || ps.size == 3)
            }
            val a = Flow.ringLines(phase = 0.2, length = length, towardHome = toward)[0]
            val b = Flow.ringLines(phase = 0.3, length = length, towardHome = toward)[0]
            // Toward the home's circle (1) when the power comes in, toward
            // the arc (0) when it goes out.
            assertNear((if (toward) 1 else -1) * 0.1 * Flow.WAVELENGTH, (b - a) * length, 1e-9)
            // Whole wavelengths later the lines are where they were.
            assertEquals(
                Flow.ringLines(phase = 0.25, length = length, towardHome = toward),
                Flow.ringLines(phase = 7.25, length = length, towardHome = toward),
            )
        }
        // The least ring's way is shorter than a wavelength: one line or none.
        for (phase in strideTo(0.0, 1.0, 0.05)) {
            assertTrue(Flow.ringLines(phase = phase, length = 11.3, towardHome = true).size <= 1)
        }
        assertTrue(Flow.ringLines(phase = 0.4, length = 0.0, towardHome = true).isEmpty())
        assertTrue(Flow.ringLines(phase = Double.NaN, length = length, towardHome = true).isEmpty())
    }

    /** Faster with more power: the lines take the beam's phase, which runs at the wave's speed. */
    @Test
    fun theLinesRunFasterWithMorePower() {
        val slow = Flow.RingMotion(target(0.3), at = 0.0)
        val fast = Flow.RingMotion(target(6.0), at = 0.0)
        var t = 0.0
        var a = 0.0
        var b = 0.0
        while (t <= 2) {
            a = slow.step(target(0.3), at = t, reduceMotion = false).beam.phase
            b = fast.step(target(6.0), at = t, reduceMotion = false).beam.phase
            t += 1.0 / 120
        }
        assertNear(2 * Flow.waveSpeed(kw = 0.3) / Flow.WAVELENGTH, a, 0.02)
        assertTrue(b > a * 1.5)
    }

    /** The arc is brightest over its middle third and eases to its ends. */
    @Test
    fun theArcHasNoHotEnds() {
        assertEquals(1.0, Flow.ringEase(0.0, end = 0.14))
        assertEquals(1.0, Flow.ringEase(0.3, end = 0.14))
        assertEquals(1.0, Flow.ringEase(-0.3, end = 0.14))
        assertNear(0.14, Flow.ringEase(1.0, end = 0.14), 1e-12)
        assertNear(0.0, Flow.ringEase(-1.0, end = 0.0), 1e-12)
        var last = 1.0
        for (u in strideThrough(0.3, 1.0, 0.05)) {
            val e = Flow.ringEase(u, end = 0.32)
            assertTrue(e <= last + 1e-12)
            last = e
        }
    }

    /** A swell starts in the arc's middle, runs out past both ends and fades as it goes. */
    @Test
    fun aSwellRunsFromTheMiddleOut() {
        val half = 60.0
        assertNear(1.0, Flow.ringSwell(0.0, k = 0.0, half = half), 1e-12)
        fun peak(k: Double): Double = strideThrough(0.0, 140.0, 0.5).maxBy { Flow.ringSwell(it, k = k, half = half) }
        assertTrue(peak(0.2) < peak(0.5))
        assertTrue(peak(0.5) < peak(0.9))
        assertTrue(peak(0.9) > half)
        assertTrue(Flow.ringSwell(peak(0.8), k = 0.8, half = half) < Flow.ringSwell(peak(0.3), k = 0.3, half = half))
        assertEquals(Flow.ringSwell(-10.0, k = 0.4, half = half), Flow.ringSwell(10.0, k = 0.4, half = half))
        assertEquals(0.0, Flow.ringSwell(0.0, k = 1.01, half = half))
        assertEquals(0.0, Flow.ringSwell(0.0, k = -0.01, half = half))
    }

    /** Strength grows with power and stops at full. */
    @Test
    fun strengthGrowsAndStops() {
        assertEquals(0.65, Flow.ringStrength(kw = 0.0))
        assertEquals(1.0, Flow.ringStrength(kw = 5.0))
        assertEquals(1.0, Flow.ringStrength(kw = 22.0))
        assertEquals(Flow.ringStrength(kw = 1.0), Flow.ringStrength(kw = -1.0))
        assertTrue(Flow.ringStrength(kw = 1.0) > 0.65 && Flow.ringStrength(kw = 1.0) < 1)
    }

    /**
     * Steps an arc at 60 Hz from [from] to [to] seconds with [reading], as a
     * live screen draws it, giving the frame at [to].
     */
    private fun run(
        m: Flow.RingMotion,
        t: Flow.BeamTarget,
        reading: Double,
        from: Double,
        to: Double,
        reduceMotion: Boolean = false,
        animating: Boolean = true,
    ): Flow.RingFrame {
        var s = from
        var f = m.step(t, reading = reading, at = s, reduceMotion = reduceMotion, animating = animating)
        while (s < to - 1e-9) {
            s = minOf(to, s + 1.0 / 60)
            f = m.step(t, reading = reading, at = s, reduceMotion = reduceMotion, animating = animating)
        }
        return f
    }

    /**
     * Each new reading from the box starts one swell, from the frame it is
     * first drawn on, that ends before the next reading at its cadence.
     */
    @Test
    fun eachReadingSendsOneSwell() {
        val m = Flow.RingMotion(target(2.0), reading = 1_000.0, at = 0.0)
        // The first frame and a reading already seen never swell.
        assertNull(m.step(target(2.0), reading = 1_000.0, at = 0.0, reduceMotion = false).swell)
        assertNull(run(m, target(2.0), reading = 1_000.0, from = 0.0, to = 1.0).swell)
        // A reading a second later swells for 0.95 s.
        val first = m.step(target(2.0), reading = 2_000.0, at = 1 + 1.0 / 60, reduceMotion = false)
        assertEquals(0.0, first.swell)
        val mid = run(m, target(2.0), reading = 2_000.0, from = 1 + 2.0 / 60, to = 1 + 1.0 / 60 + 0.475)
        assertNear(0.5, mid.swell ?: -1.0, 1e-6)
        assertNull(run(m, target(2.0), reading = 2_000.0, from = 1.5, to = 2.0).swell)
        // Five seconds apart, it runs its longest, 1.5 s.
        run(m, target(2.0), reading = 2_000.0, from = 2.0, to = 6.0)
        m.step(target(2.0), reading = 7_000.0, at = 6 + 1.0 / 60, reduceMotion = false)
        val long = run(m, target(2.0), reading = 7_000.0, from = 6 + 2.0 / 60, to = 6 + 1.0 / 60 + 0.75)
        assertNear(0.5, long.swell ?: -1.0, 1e-6)
        // A new reading starts the swell again from the middle.
        assertEquals(0.0, m.step(target(2.0), reading = 7_400.0, at = 6.8, reduceMotion = false).swell)
        assertEquals(0.475, Flow.ringSwellDuration(gap = 0.1))
        assertEquals(0.95, Flow.ringSwellDuration(gap = Double.NaN))
    }

    /** A cache, a node at rest and Reduce Motion never swell. */
    @Test
    fun onlyALiveFlowingArcSwells() {
        for ((t, still) in listOf(target(2.0, live = false) to false, target(0.02) to false, target(2.0) to true)) {
            val m = Flow.RingMotion(t, reading = 1_000.0, at = 0.0)
            run(m, t, reading = 1_000.0, from = 0.0, to = 1.0, reduceMotion = still)
            assertNull(m.step(t, reading = 2_000.0, at = 1 + 1.0 / 60, reduceMotion = still).swell)
        }
        // Turned on in the middle of a swell, Reduce Motion ends it.
        val m = Flow.RingMotion(target(2.0), reading = 1_000.0, at = 0.0)
        run(m, target(2.0), reading = 1_000.0, from = 0.0, to = 1.0)
        assertEquals(0.0, m.step(target(2.0), reading = 2_000.0, at = 1 + 1.0 / 60, reduceMotion = false).swell)
        assertNull(m.step(target(2.0), reading = 2_000.0, at = 1 + 2.0 / 60, reduceMotion = true).swell)
        assertNull(m.step(target(2.0), reading = 2_000.0, at = 1 + 3.0 / 60, reduceMotion = false).swell)
    }

    /**
     * A swell that cannot run would stand still at its brightest: a reading
     * drawn once while the timeline rests, or first drawn after the ring was
     * away, sends none.
     */
    @Test
    fun aSwellNeverStandsStill() {
        // The timeline at rest: a frame drawn for each reading, a second
        // apart, never swells.
        val resting = Flow.RingMotion(target(2.0), reading = 1_000.0, at = 0.0)
        for (i in 1..5) {
            val f = resting.step(target(2.0), reading = 1_000.0 + i * 1_000.0, at = i.toDouble(), reduceMotion = false, animating = false)
            assertNull(f.swell)
        }
        // Not animating, even drawn often, it sends none.
        val quiet = Flow.RingMotion(target(2.0), reading = 1_000.0, at = 0.0)
        run(quiet, target(2.0), reading = 1_000.0, from = 0.0, to = 1.0, animating = false)
        assertNull(quiet.step(target(2.0), reading = 2_000.0, at = 1 + 1.0 / 60, reduceMotion = false, animating = false).swell)
        // Back on screen after a minute away: the newest reading is old news
        // and sends none; the next one does.
        val back = Flow.RingMotion(target(2.0), reading = 1_000.0, at = 0.0)
        run(back, target(2.0), reading = 1_000.0, from = 0.0, to = 1.0)
        assertNull(back.step(target(2.0), reading = 61_000.0, at = 61.0, reduceMotion = false).swell)
        run(back, target(2.0), reading = 61_000.0, from = 61 + 1.0 / 60, to = 62.0)
        assertEquals(0.0, back.step(target(2.0), reading = 62_000.0, at = 62 + 1.0 / 60, reduceMotion = false).swell)
        // A swell under way stops when the ring stops animating.
        assertNull(back.step(target(2.0), reading = 62_000.0, at = 62 + 2.0 / 60, reduceMotion = false, animating = false).swell)
    }
}
