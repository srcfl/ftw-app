package energy.ftw.kit.format

import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.strideTo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The draw loop's way through the ring: `advance` and `forEachRingLine`
 * keep no frame and build no list, and give exactly what `step` and
 * `ringLines` give, so the tests of those hold for the screen too.
 */
class FlowAdvanceTests {
    private fun target(kw: Double, live: Boolean = true, toward: Boolean = true): Flow.BeamTarget =
        Flow.BeamTarget(node = EnergyNode.BATTERY, kw = kw, live = live, flowing = kw * 1000 > Flow.IDLE_W, towardHome = toward)

    /**
     * Two arcs, one stepped and one advanced, through the same minute of
     * readings: a reading each second, live ending and coming back, power
     * rising and falling, a node going idle, and Reduce Motion for a while.
     * Every frame matches, the swell included.
     */
    @Test
    fun advanceGivesWhatStepGives() {
        val stepped = Flow.RingMotion(target(1.2), reading = 0.0, at = 0.0)
        val advanced = Flow.RingMotion(target(1.2), reading = 0.0, at = 0.0)
        var swells = 0
        for (t in strideTo(0.0, 60.0, 1.0 / 60)) {
            val second = t.toInt()
            val kw = when {
                second < 10 -> 1.2
                second < 20 -> 6.0
                second < 30 -> 0.03
                else -> 2.4
            }
            val live = second !in 35..40
            val reduce = second in 45..48
            val reading = second * 1_000.0
            val tg = target(kw, live = live, toward = second % 2 == 0)
            val f = stepped.step(tg, reading = reading, at = t, reduceMotion = reduce)
            advanced.advance(tg, reading = reading, at = t, reduceMotion = reduce)
            val b = advanced.beam
            assertEquals(f.beam.width, b.frameWidth)
            assertEquals(f.beam.phase, b.framePhase)
            assertEquals(f.beam.light, b.frameLight)
            assertEquals(f.beam.idle, b.frameIdle)
            assertEquals(f.beam.alpha, b.frameAlpha)
            assertEquals(f.fill, advanced.frameFill)
            assertEquals(f.swell != null, advanced.frameSwells)
            if (f.swell != null) {
                assertEquals(f.swell, advanced.frameSwell)
                swells++
            }
        }
        // The run had swells to compare.
        assertTrue(swells > 100)
    }

    /** No reading is NaN to `advance`, and sends no swell, as null does to `step`. */
    @Test
    fun noReadingSendsNoSwell() {
        val m = Flow.RingMotion(target(2.0), at = 0.0)
        for (t in strideTo(0.0, 2.0, 1.0 / 60)) {
            m.advance(target(2.0), reading = Double.NaN, at = t, reduceMotion = false)
            assertFalse(m.frameSwells)
        }
    }

    /** The lines one at a time are the lines as a list, in the same order. */
    @Test
    fun eachLineIsTheListsLine() {
        for (toward in listOf(true, false)) {
            for (length in listOf(0.0, 11.3, 30.4, 61.0)) {
                for (phase in strideTo(0.0, 3.0, 0.07) + Double.NaN) {
                    val each = ArrayList<Double>()
                    Flow.forEachRingLine(phase, length, toward) { each += it }
                    assertEquals(Flow.ringLines(phase, length, toward), each)
                }
            }
        }
    }
}

/** When the ring's light runs, and how often it draws. */
class FlowRingRunsTests {
    private fun target(kw: Double, live: Boolean): Flow.BeamTarget =
        Flow.BeamTarget(node = EnergyNode.SOLAR, kw = kw, live = live, flowing = kw * 1000 > Flow.IDLE_W, towardHome = true)

    @Test
    fun theLightRunsOnlyWhileAnArcIsLiveAndSomeoneLooks() {
        val live = listOf(target(0.0, live = true), target(2.0, live = true))
        val cached = listOf(target(2.0, live = false))
        val idle = listOf(target(0.03, live = true))
        assertTrue(Flow.ringRuns(live, onScreen = true, reduceMotion = false, settling = false))
        // Not on screen, or the app in the background: nothing ticks.
        assertFalse(Flow.ringRuns(live, onScreen = false, reduceMotion = false, settling = true))
        // Reduce Motion ("Remove animations"): nothing runs.
        assertFalse(Flow.ringRuns(live, onScreen = true, reduceMotion = true, settling = true))
        // A cache and a node at 42 W or less never run the light on their own.
        assertFalse(Flow.ringRuns(cached, onScreen = true, reduceMotion = false, settling = false))
        assertFalse(Flow.ringRuns(idle, onScreen = true, reduceMotion = false, settling = false))
        // A change runs it for a moment, so an arc can grow or cool.
        assertTrue(Flow.ringRuns(cached, onScreen = true, reduceMotion = false, settling = true))
    }

    @Test
    fun savingPowerDrawsTwentyFramesASecond() {
        assertEquals(0L, Flow.ringFrameMs(powerSave = false))
        assertEquals(50L, Flow.ringFrameMs(powerSave = true))
    }
}
