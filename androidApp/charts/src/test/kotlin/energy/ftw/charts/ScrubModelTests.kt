package energy.ftw.charts

import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.SlotGrid
import energy.ftw.shared.charts.YDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The finger on a chart: work only on a new slot, a tick at most every
 * 40 ms, a light impact at every landmark and as a span forms, and the
 * marker kept where it was as it fades out.
 */
class ScrubModelTests {
    @Test
    fun aNewSlotTicksAndTheSameSlotDoesNothing() {
        val m = ScrubModel()
        m.move(3, landmark = false, atMs = 0.0)
        assertEquals(3, m.index)
        assertEquals(1L, m.ticks)
        m.move(3, landmark = false, atMs = 100.0)
        assertEquals(1L, m.ticks)
        assertEquals(ScrubModel.Shown.Slot(3), m.shown)
        assertTrue(m.isDown)
    }

    @Test
    fun ticksComeAtMostAbout25ASecond() {
        val m = ScrubModel()
        for (i in 0 until 10) m.move(i, landmark = false, atMs = i * 10.0)
        // 0, 40 and 80 ms tick; the slots between move without a tick.
        assertEquals(3L, m.ticks)
        assertEquals(9, m.index)
    }

    @Test
    fun aLandmarkGivesALightImpactEveryTime() {
        val m = ScrubModel()
        m.move(1, landmark = true, atMs = 0.0)
        m.move(2, landmark = true, atMs = 1.0)
        assertEquals(2L, m.bumps)
        assertEquals(0L, m.ticks)
    }

    @Test
    fun aSpanFormsWithAnImpactAndAMovedEndTicks() {
        val m = ScrubModel()
        m.move(4, landmark = false, atMs = 0.0)
        m.spread(9, 2, atMs = 100.0)
        assertNull(m.index)
        assertEquals(2..9, m.span)
        assertEquals(1L, m.bumps)
        m.spread(2, 10, atMs = 200.0)
        assertEquals(2L, m.ticks)
        m.spread(10, 2, atMs = 300.0)
        assertEquals(2L, m.ticks)
        assertEquals(ScrubModel.Shown.Span(2..10), m.shown)
    }

    @Test
    fun everyMovedEndTicksHoweverFarTheSlotsReach() {
        val m = ScrubModel()
        m.spread(1, 65_536, atMs = 0.0)
        m.spread(0, 131_072, atMs = 100.0)
        // Packed into one Int the two spans were the same number, and this was silent.
        assertEquals(1L, m.ticks)
        assertEquals(0..131_072, m.span)
    }

    @Test
    fun bothHapticsPlayWhenBothCountersMove() {
        val m = ScrubModel()
        assertEquals(emptyList(), ScrubHaptics.after(m.ticks, m.bumps, m))
        m.move(2, landmark = true, atMs = 0.0)
        assertEquals(listOf(ScrubHaptics.Kind.IMPACT), ScrubHaptics.after(0, 0, m))
        m.move(3, landmark = false, atMs = 100.0)
        assertEquals(listOf(ScrubHaptics.Kind.IMPACT, ScrubHaptics.Kind.SELECTION), ScrubHaptics.after(0, 0, m))
    }

    @Test
    fun androidThirteenTicksWithTheClockAndClicksForTheImpact() {
        // The segment ticks came in API 34; on 33 they play nothing.
        assertEquals(android.view.HapticFeedbackConstants.CLOCK_TICK, ScrubHaptics.constant(ScrubHaptics.Kind.SELECTION, sdk = 33))
        assertEquals(android.view.HapticFeedbackConstants.CONTEXT_CLICK, ScrubHaptics.constant(ScrubHaptics.Kind.IMPACT, sdk = 33))
        assertEquals(android.view.HapticFeedbackConstants.SEGMENT_FREQUENT_TICK, ScrubHaptics.constant(ScrubHaptics.Kind.SELECTION, sdk = 34))
        assertEquals(android.view.HapticFeedbackConstants.SEGMENT_TICK, ScrubHaptics.constant(ScrubHaptics.Kind.IMPACT, sdk = 37))
    }

    @Test
    fun aDragAlongTheChartIsItsAndOneUpOrDownIsLeftToThePage() {
        val g = FingerGate()
        g.begin(CGPoint(100.0, 50.0), atMs = 0.0, pans = false)
        assertFalse(g.keeps(CGPoint(101.0, 50.0), fingers = 1), "waiting: nothing kept yet")
        assertEquals(FingerGate.Act.SCRUB, g.changed(CGPoint(108.0, 52.0), atMs = 20.0, fingers = 1))
        assertTrue(g.keeps(CGPoint(108.0, 52.0), fingers = 1))
        assertFalse(g.keeps(CGPoint(104.0, 70.0), fingers = 1), "more up or down than along")
        assertTrue(g.keeps(CGPoint(104.0, 70.0), fingers = 2), "two fingers stay the chart's")
        val rested = FingerGate()
        rested.begin(CGPoint(100.0, 50.0), atMs = 0.0, pans = false)
        assertTrue(rested.rested(150.0))
        assertFalse(rested.keeps(CGPoint(100.0, 90.0), fingers = 1), "a rested finger that goes up scrolls the page")
    }

    @Test
    fun aPlotWithNoWidthHasNoSlotUnderTheFinger() {
        val grid = SlotGrid(firstMs = 0.0, stepMs = 900_000.0, count = 96, fromMs = 0.0, toMs = 96 * 900_000.0)
        val track = ScrubTrack(grid, YDomain(0.0, 1.0), values = List(96) { 1.0 }, tags = List(96) { "" }, landmarks = emptySet())
        val plot = CGRect(8.0, 20.0, 0.0, 100.0)
        assertNull(track.slot(50.0, plot))
        assertEquals(8.0, track.x(10, plot))
    }

    @Test
    fun liftingKeepsWhatWasShownSoTheMarkerFadesWhereItWas() {
        val m = ScrubModel()
        m.move(5, landmark = false, atMs = 0.0)
        m.lift()
        assertFalse(m.isDown)
        assertEquals(ScrubModel.Shown.Slot(5), m.shown)
        // The counters keep counting, so the next touch's first tick still moves them.
        m.move(5, landmark = false, atMs = 1_000.0)
        assertEquals(2L, m.ticks)
    }

    @Test
    fun aTouchThatLiftsSoonAndStillIsATap() {
        val g = FingerGate()
        g.begin(CGPoint(100.0, 50.0), atMs = 0.0, pans = false)
        assertEquals(FingerGate.Act.WAIT, g.changed(CGPoint(102.0, 51.0), atMs = 60.0, fingers = 1))
        assertTrue(g.ended())
    }

    @Test
    fun sixPointsOrAHundredAndFiftyMillisecondsStartTheScrub() {
        val moved = FingerGate()
        moved.begin(CGPoint(100.0, 50.0), atMs = 0.0, pans = false)
        assertEquals(FingerGate.Act.SCRUB, moved.changed(CGPoint(106.0, 50.0), atMs = 30.0, fingers = 1))
        assertTrue(moved.began)
        assertEquals(FingerGate.Act.SCRUB, moved.changed(CGPoint(140.0, 50.0), atMs = 60.0, fingers = 1))
        assertFalse(moved.began)
        assertFalse(moved.ended())

        val rested = FingerGate()
        rested.begin(CGPoint(100.0, 50.0), atMs = 0.0, pans = false)
        assertEquals(151L, rested.waitMs(0.0))
        assertFalse(rested.rested(100.0))
        assertTrue(rested.rested(150.0))
        assertNull(rested.waitMs(150.0))
        assertFalse(rested.ended())
    }

    @Test
    fun whereAChartPansAMoveFirstPansAndTwoFingersRead() {
        val g = FingerGate()
        g.begin(CGPoint(100.0, 50.0), atMs = 0.0, pans = true)
        assertEquals(FingerGate.Act.PAN, g.changed(CGPoint(110.0, 50.0), atMs = 20.0, fingers = 1))
        assertEquals(100.0, g.startX)
        val two = FingerGate()
        two.begin(CGPoint(100.0, 50.0), atMs = 0.0, pans = true)
        assertEquals(FingerGate.Act.SCRUB, two.changed(CGPoint(100.0, 50.0), atMs = 10.0, fingers = 2))
        two.cancelled()
        assertFalse(two.ended())
    }

    @Test
    fun aFingerPastEitherEndStillHasASlotUpToTheLimit() {
        val grid = SlotGrid(firstMs = 0.0, stepMs = 900_000.0, count = 96, fromMs = 0.0, toMs = 96 * 900_000.0)
        val track = ScrubTrack(grid, YDomain(0.0, 1.0), values = List(96) { 1.0 }, tags = List(96) { "" }, landmarks = emptySet(), limit = 40)
        val plot = CGRect(8.0, 20.0, 300.0, 100.0)
        assertEquals(0, track.slot(-50.0, plot))
        assertEquals(40, track.slot(500.0, plot))
        assertEquals(12, track.slot(8.0 + 300.0 * 12.5 / 96, plot))
    }

    @Test
    fun theBracketsCloseOnTheDotFromFourCorners() {
        val path = LockOn.brackets(CGPoint(50.0, 40.0), half = 11.0, arm = 5.0)
        assertEquals(12, path.elements.size)
        // The top left: down the arm to the corner, then along it.
        assertEquals(
            listOf(CGPoint(39.0, 34.0), CGPoint(39.0, 29.0), CGPoint(44.0, 29.0)),
            path.elements.take(3).map {
                when (it) {
                    is energy.ftw.shared.charts.ChartPath.Element.Move -> it.to
                    is energy.ftw.shared.charts.ChartPath.Element.Line -> it.to
                    else -> error("only moves and lines")
                }
            },
        )
    }
}
