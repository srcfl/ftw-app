package energy.ftw.kit.format

import energy.ftw.kit.assertNear
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.NodeFreshness
import energy.ftw.kit.state.NodeReading
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.SourceState
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A beam's light, width, speed and rest, and the figures on Now. Ported
 * from FTWKitTests/FormatTests.swift, `FlowBeamTests`.
 */
class FlowBeamTests {
    private fun target(kw: Double, live: Boolean, node: EnergyNode = EnergyNode.BATTERY): Flow.BeamTarget =
        Flow.BeamTarget(node = node, kw = kw, live = live, flowing = kw * 1000 > Flow.IDLE_W, towardHome = true)

    /** Steps a beam at 120 Hz from [from] to [to] seconds, giving each frame. */
    private fun run(m: Flow.BeamMotion, t: Flow.BeamTarget, from: Double, to: Double, reduceMotion: Boolean = false): List<Flow.BeamFrame> {
        val out = ArrayList<Flow.BeamFrame>()
        var s = from
        while (s <= to + 1e-9) {
            out += m.step(t, at = s, reduceMotion = reduceMotion)
            s += 1.0 / 120
        }
        return out
    }

    @Test
    fun figuresStepAsTheirDigitsDo() {
        assertEquals(0.0, Flow.quantised(3.0))
        assertEquals(990.0, Flow.quantised(994.0))
        assertEquals(1_000.0, Flow.quantised(996.0))
        assertEquals(2_300.0, Flow.quantised(2_349.0))
        assertEquals(2_400.0, Flow.quantised(2_351.0))
        assertEquals(9_900.0, Flow.quantised(9_949.0))
        assertEquals(10_000.0, Flow.quantised(9_951.0))
        assertEquals(12_000.0, Flow.quantised(12_340.0))
        assertEquals(-630.0, Flow.quantised(-634.0))
        assertEquals(0.0, Flow.quantised(Double.NaN))
        // The value changes exactly when the digits on screen do, so a
        // figure rolls only when it says something new.
        var w = 0.0
        while (w < 20_000) {
            val a = Flow.quantised(w)
            val b = Flow.quantised(w + 3)
            assertEquals(PowerFormat.parts(a).text == PowerFormat.parts(b).text, a == b, "$w")
            w += 3
        }
    }

    /** A figure on a rounding edge holds still: the one shown changes only when the reading moves more than 60 % of a step away from it. */
    @Test
    fun aFigureHoldsStillOnARoundingEdge() {
        // 1.45 kW read as 1,449, 1,451 and 1,446 W: 1.4 or 1.5, but not both.
        var shown: Double? = null
        val seen = HashSet<Double>()
        for (w in listOf(1_449.0, 1_451.0, 1_446.0, 1_452.0, 1_448.0, 1_455.0, 1_445.0)) {
            val next = Flow.quantised(w, holding = shown)
            shown = next
            seen += next
        }
        assertEquals(setOf(1_400.0), seen)
        // Past 60 % of a step it moves, to where the reading rounds.
        assertEquals(1_500.0, Flow.quantised(1_461.0, holding = 1_400.0))
        assertEquals(1_400.0, Flow.quantised(1_460.0, holding = 1_400.0))
        assertEquals(1_300.0, Flow.quantised(1_339.0, holding = 1_400.0))
        // Nothing shown yet, or nothing finite: as without a hold.
        assertEquals(1_400.0, Flow.quantised(1_449.0, holding = null))
        assertEquals(1_400.0, Flow.quantised(1_449.0, holding = Double.NaN))
        // Across a step size the larger step counts.
        assertEquals(990.0, Flow.quantised(1_040.0, holding = 990.0))
        assertEquals(1_100.0, Flow.quantised(1_060.0, holding = 990.0))
        // Idle stays idle under a few watts of noise.
        assertEquals(0.0, Flow.quantised(5.0, holding = 0.0))
        assertEquals(10.0, Flow.quantised(7.0, holding = 0.0))
    }

    @Test
    fun widthAndSpeedFollowThePower() {
        assertEquals(1.25, Flow.beamWidth(kw = 0.0))
        assertNear(2.35, Flow.beamWidth(kw = 1.0), 1e-9)
        assertEquals(Flow.beamWidth(kw = 1.0), Flow.beamWidth(kw = -1.0))
        assertEquals(6.0, Flow.beamWidth(kw = 10.0))
        assertNear(19.2, Flow.waveSpeed(kw = 0.1), 0.1)
        assertNear(31.4, Flow.waveSpeed(kw = 1.0), 0.1)
        assertNear(51.5, Flow.waveSpeed(kw = 10.0), 0.1)
    }

    @Test
    fun aFollowSwellsWithoutOvershootAndStepsExactly() {
        val f = Flow.Follow(1.0)
        var peak = 1.0
        repeat(120 * 3) {
            f.step(toward = 3.0, dt = 1.0 / 120, tau = 0.4)
            peak = maxOf(peak, f.value)
        }
        assertTrue(peak <= 3)
        assertNear(3.0, f.value, 0.01)
        // One long frame lands where many short ones would.
        val long = Flow.Follow(1.0)
        val short = Flow.Follow(1.0)
        long.step(toward = 3.0, dt = 0.5, tau = 0.4)
        repeat(60) { short.step(toward = 3.0, dt = 0.5 / 60, tau = 0.4) }
        assertNear(short.value, long.value, 1e-9)
    }

    @Test
    fun aCacheNeverGlows() {
        // A beam drawn from the cache, frame after frame, never lights.
        val m = Flow.BeamMotion(target(2.3, live = false), at = 0.0)
        for (f in run(m, target(2.3, live = false), from = 0.0, to = 10.0)) {
            assertEquals(0.0, f.light)
            assertEquals(0.35, f.alpha)
            assertEquals(0.0, f.phase)
        }
        // A reading kept on the phone reads back as the cache, not live.
        val kept = NodeReading(
            node = EnergyNode.BATTERY, watts = 2_300.0, word = "", tone = Flow.Tone.DISCHARGING, towardHome = true, levelPct = 61.0,
            levelAssumed = false, freshness = NodeFreshness(CarrierKind.CACHE, SourceState.LIVE, 4_000.0, null),
        )
        assertFalse(Flow.BeamTarget(kept).live)
        assertEquals(0.0, Flow.Light(live = false, at = 0.0).level(at = 100.0))
    }

    @Test
    fun theFirstLiveFrameIgnitesWithTheSpringAndLiveEndingDecays() {
        val m = Flow.BeamMotion(target(2.3, live = false), at = 0.0)
        run(m, target(2.3, live = false), from = 0.0, to = 1.0)
        val lit = run(m, target(2.3, live = true), from = 1.0, to = 3.0)
        // Up together: not at once, nearly full after the spring's 0.35 s,
        // a brief flash at most.
        assertTrue(lit[0].light < 0.05)
        assertTrue(lit[(0.4 * 120).toInt()].light > 0.98)
        assertTrue((lit.maxOfOrNull { it.light } ?: 0.0) < 1.08)
        assertTrue(lit.last().phase > 0, "the wave never ran")
        // Decay: exponential, τ 0.4 s, and the wave at rest in 0.35 s.
        val light = Flow.Light(live = true, at = 0.0)
        light.set(live = false, at = 10.0)
        assertNear(exp(-1.0), light.level(at = 10.4), 1e-9)
        assertTrue(light.motion(at = 10.35) < 1e-9)
        assertEquals(0.0, light.motion(at = 10.5))
        val cooled = run(m, target(2.3, live = false), from = 3.0, to = 4.0)
        assertNear(exp(-1.0), cooled[(0.4 * 120).toInt()].light, 0.02)
        val rest = cooled[(0.35 * 120).toInt() + 1].phase
        assertEquals(rest, cooled.last().phase, "the wave kept running after its rest")
    }

    @Test
    fun theLightRunsSourceToSinkAtThePowersSpeed() {
        val m = Flow.BeamMotion(target(1.0, live = true), at = 0.0)
        val frames = run(m, target(1.0, live = true), from = 0.0, to = 2.0)
        val expected = 2 * Flow.waveSpeed(kw = 1.0) / Flow.WAVELENGTH
        assertNear(expected, frames.last().phase, 0.01)
        // Phase grows: crests at s = λ(φ + j) move away from the source.
        assertTrue(frames.zipWithNext().all { (a, b) -> a.phase < b.phase })
    }

    @Test
    fun aNewReadingSwellsTheBeamRatherThanSnapping() {
        val m = Flow.BeamMotion(target(0.5, live = true), at = 0.0)
        val frames = run(m, target(3.0, live = true), from = 0.0, to = 3.0)
        assertTrue(frames[1].width < Flow.beamWidth(kw = 0.5) + 0.05)
        assertTrue(frames.zipWithNext().all { (a, b) -> a.width <= b.width + 1e-9 })
        assertTrue(frames.all { it.width <= Flow.beamWidth(kw = 3.0) + 1e-9 })
        assertNear(Flow.beamWidth(kw = 3.0), frames.last().width, 0.02)
    }

    @Test
    fun aNodeAtRestIsAStillHairlineAndCrossFadesIntoABeam() {
        val m = Flow.BeamMotion(target(0.02, live = true), at = 0.0)
        assertEquals(1.0, m.step(target(0.02, live = true), at = 0.0, reduceMotion = false).idle)
        val start = run(m, target(1.5, live = true), from = 0.0, to = 1.5)
        assertTrue(start[1].idle > 0.9)
        assertTrue(start.last().idle < 0.01)
    }

    @Test
    fun reduceMotionHoldsTheLightStillAndSnaps() {
        val m = Flow.BeamMotion(target(0.5, live = false), at = 0.0)
        val frames = run(m, target(3.0, live = true), from = 0.0, to = 1.0, reduceMotion = true)
        assertTrue(frames.all { it.phase == 0.0 })
        assertEquals(Flow.beamWidth(kw = 3.0), frames[0].width)
        // Live still shows, at once.
        assertEquals(1.0, frames[0].light)
        val off = run(m, target(3.0, live = false), from = 1.0, to = 1.1, reduceMotion = true)
        assertEquals(0.0, off[0].light)
    }
}
