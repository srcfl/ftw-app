package energy.ftw.shared.charts

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A chart's scale on a spring. Ported from
 * FTWSharedTests/ScaleSpringTests.swift. Swift's spring is a mutating
 * struct; here it is a value, held in [Held] so each test reads as the
 * Swift one does, and copied by assignment where the Swift copies it.
 */
class ScaleSpringTests {
    /** Swift's `var spring`: each call keeps the spring it gives back. */
    private class Held(var spring: ScaleSpring = ScaleSpring()) {
        val resting: Boolean get() = spring.resting

        fun target(domain: YDomain, at: Double, still: Boolean): Boolean {
            val next = spring.target(domain, at, still)
            spring = next.spring
            return next.moves
        }

        fun shown(at: Double): YDomain? {
            val next = spring.shown(at)
            spring = next.spring
            return next.domain
        }

        fun copy(): Held = Held(spring)
    }

    /** The scales a run showed, and when it came to rest. */
    private data class Run(val shown: List<YDomain>, val restsAt: Double?)

    private fun domain(upper: Double, lower: Double = 0.0): YDomain = YDomain(lower = lower, upper = upper)

    /** The spring from rest at [from] to [to], stepped at [hz]: the scales it showed and when it came to rest. */
    private fun run(from: YDomain, to: YDomain, hz: Double, limit: Double = 2.0): Run {
        val spring = Held()
        spring.target(from, at = 0.0, still = false)
        val moves = spring.target(to, at = 0.0, still = false)
        assertTrue(moves)
        val shown = ArrayList<YDomain>()
        var t = 0.0
        while (t < limit) {
            t += 1 / hz
            shown.add(spring.shown(at = t)!!)
            if (spring.resting) return Run(shown, t)
        }
        return Run(shown, null)
    }

    /** One end's path from [from] to [to]: one way only and never past. */
    private fun expectOneWay(path: List<Double>, from: Double, to: Double) {
        for ((a, b) in (listOf(from) + path).zip(path)) {
            assertTrue(if (to < from) b <= a else b >= a)
            assertTrue(if (to < from) b >= to else b <= to)
        }
    }

    /** Swift's `FloatingPointSign`: minus for every negative number and for −0. */
    private fun minus(x: Double): Boolean = x.toRawBits() < 0

    @Test
    fun theFirstScaleAndOneUnderReduceMotionAreThereAtOnce() {
        val spring = Held()
        val none = spring.shown(at = 0.0)
        assertNull(none)
        val first = spring.target(domain(5_000.0), at = 0.0, still = false)
        assertTrue(!first && spring.resting)
        val shown = spring.shown(at = 0.01)
        assertEquals(domain(5_000.0), shown)
        val still = spring.target(domain(500.0), at = 0.02, still = true)
        assertTrue(!still && spring.resting)
        val night = spring.shown(at = 0.03)
        assertEquals(domain(500.0), night)
    }

    /**
     * A day peak of 11 kW falling to a night of 500 W, and the other way:
     * the scale moves one way only, never past its target, and then rests
     * exactly on it, whatever the display's rate.
     */
    @Test
    fun aBigChangeLandsWithoutOvershootAndRestsOnTheTarget() {
        for ((from, to) in listOf(15_000.0 to 750.0, 750.0 to 15_000.0, 100_000.0 to 1_000.0, 3_000.0 to 2_000.0)) {
            for (hz in listOf(60.0, 120.0, 37.0)) {
                val run = run(domain(from), domain(to), hz = hz)
                val restsAt = assertNotNull(run.restsAt)
                assertTrue(restsAt < 0.9)
                assertEquals(domain(to), run.shown.last())
                expectOneWay(run.shown.map { it.upper }, from = from, to = to)
            }
        }
    }

    /**
     * Export or charging moves the scale below zero too, and a home can go
     * from drawing to exporting: both ends move, each on its own.
     */
    @Test
    fun bothEndsMoveOnTheirOwnAndRest() {
        val pairs = listOf(
            domain(750.0, -750.0) to domain(15_000.0, -15_000.0),
            domain(750.0) to domain(0.0, -750.0),
            domain(5_000.0, -3_000.0) to domain(0.0, -3_000.0),
        )
        for ((from, to) in pairs) {
            val run = run(from, to, hz = 60.0)
            assertTrue(assertNotNull(run.restsAt) < 0.9)
            assertEquals(to, run.shown.last())
            expectOneWay(run.shown.map { it.upper }, from = from.upper, to = to.upper)
            expectOneWay(run.shown.map { it.lower }, from = from.lower, to = to.lower)
        }
        // An end with nowhere to go stays put while the other moves.
        val still = run(domain(5_000.0, -3_000.0), domain(0.0, -3_000.0), hz = 60.0)
        assertTrue(still.shown.all { it.lower == -3_000.0 })
    }

    /**
     * The spring rests only when the scale is also nearly still, not when
     * it merely passes near the target, so the last step onto the target is
     * a small fraction of a point.
     */
    @Test
    fun itRestsOnlyWhenNearlyStill() {
        val spring = Held()
        spring.target(domain(1_000.0), at = 0.0, still = false)
        spring.target(domain(2_000.0), at = 0.0, still = false)
        var t = 0.0
        var before = 1_000.0
        while (t < 2) {
            t += 1.0 / 240
            val upper = spring.shown(at = t)!!.upper
            if (spring.resting) break
            before = upper
        }
        assertTrue(spring.resting)
        assertTrue(abs(2_000 - before) <= 2_000 * 0.0007)
    }

    @Test
    fun aScaleOrTimeThatIsNotANumberChangesNothing() {
        val spring = Held()
        spring.target(domain(5_000.0), at = 0.0, still = false)
        val nan = spring.target(YDomain(lower = 0.0, upper = Double.NaN), at = 0.1, still = false)
        val infinite = spring.target(YDomain(lower = Double.NEGATIVE_INFINITY, upper = 0.0), at = 0.1, still = false)
        val never = spring.target(domain(750.0), at = Double.POSITIVE_INFINITY, still = false)
        assertTrue(!nan && !infinite && !never && spring.resting)
        spring.target(domain(750.0), at = 0.2, still = false)
        val held = spring.shown(at = Double.POSITIVE_INFINITY)
        assertEquals(true, held?.upper?.isFinite())
        spring.shown(at = 2.0)
        assertTrue(spring.resting && spring.shown(at = 2.1) == domain(750.0))
    }

    @Test
    fun thePathIsTheSameAtAnyFrameRate() {
        fun upper(at: Double, steps: Int): Double {
            val spring = Held()
            spring.target(domain(15_000.0), at = 0.0, still = false)
            spring.target(domain(750.0), at = 0.0, still = false)
            var shown = 0.0
            for (i in 1..steps) shown = spring.shown(at = at * i / steps)!!.upper
            return shown
        }
        assertTrue(abs(upper(at = 0.1, steps = 1) - upper(at = 0.1, steps = 12)) < 1e-6)
        assertTrue(abs(upper(at = 0.2, steps = 3) - upper(at = 0.2, steps = 48)) < 1e-6)
    }

    @Test
    fun aClockThatStepsBackMovesNothingAndCountsTimeOnce() {
        val straight = Held()
        straight.target(domain(15_000.0), at = 0.0, still = false)
        straight.target(domain(750.0), at = 0.0, still = false)
        val late = straight.copy()
        val before = late.shown(at = 0.05)
        val held = late.shown(at = 0.04)
        val again = late.shown(at = 0.05)
        assertTrue(held == before && again == before)
        val lateEnd = late.shown(at = 0.1)!!.upper
        val straightEnd = straight.shown(at = 0.1)!!.upper
        assertTrue(abs(lateEnd - straightEnd) < 1e-6)
    }

    /**
     * A pinch through several steps of scale: the end keeps its speed into
     * the next step, and a turn back stops it at once.
     */
    @Test
    fun aRetargetKeepsSpeedOnwardAndStopsOnATurn() {
        val spring = Held()
        spring.target(domain(5_000.0), at = 0.0, still = false)
        spring.target(domain(10_000.0), at = 0.0, still = false)
        val a = spring.shown(at = 0.05)!!.upper
        val b = spring.shown(at = 0.06)!!.upper
        val onward = spring.copy()
        onward.target(domain(15_000.0), at = 0.06, still = false)
        val speed = (b - a) / 0.01
        val next = (onward.shown(at = 0.061)!!.upper - b) / 0.001
        assertTrue(abs(next - speed) / speed < 0.05)

        val back = spring.copy()
        back.target(domain(5_000.0), at = 0.06, still = false)
        val turned = back.shown(at = 0.061)!!.upper
        assertTrue(turned <= b)
    }

    /**
     * Random retargets mid-flight: between two targets an end only ever
     * closes on the one it has, and never passes it.
     */
    @Test
    fun noRetargetCarriesAnEndPastItsTarget() {
        var seed: ULong = 0x2026_1024uL
        fun random(): Double {
            seed = seed * 6_364_136_223_846_793_005uL + 1_442_695_040_888_963_407uL
            return (seed shr 11).toDouble() / (1uL shl 53).toDouble()
        }
        val steps = listOf(500.0, 750.0, 1_000.0, 1_500.0, 2_000.0, 3_000.0, 5_000.0, 7_500.0, 10_000.0, 15_000.0)
        repeat(300) {
            val spring = Held()
            var index = (random() * 10).toInt()
            spring.target(domain(steps[index]), at = 0.0, still = false)
            var t = 0.0
            repeat(6) {
                index = minOf(9, maxOf(0, index + (if (random() < 0.5) -1 else 1)))
                // The lower end steps on its own, sometimes to zero.
                val lower = if (random() < 0.3) 0.0 else -steps[(random() * 10).toInt()]
                val target = domain(steps[index], lower)
                spring.target(target, at = t, still = false)
                val start = spring.shown(at = t)!!
                var gapUpper = abs(start.upper - target.upper)
                var gapLower = abs(start.lower - target.lower)
                val sideUpper = minus(start.upper - target.upper)
                val sideLower = minus(start.lower - target.lower)
                val hold = 0.02 + random() * 0.3
                val end = t + hold
                while (t < end) {
                    t += 1.0 / 120
                    val shown = spring.shown(at = t)!!
                    assertTrue(abs(shown.upper - target.upper) <= gapUpper + 1e-9)
                    assertTrue(abs(shown.lower - target.lower) <= gapLower + 1e-9)
                    assertTrue(shown.upper == target.upper || minus(shown.upper - target.upper) == sideUpper)
                    assertTrue(shown.lower == target.lower || minus(shown.lower - target.lower) == sideLower)
                    gapUpper = abs(shown.upper - target.upper)
                    gapLower = abs(shown.lower - target.lower)
                }
            }
        }
    }
}
