package energy.ftw.charts

import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartPath
import energy.ftw.shared.charts.LiveSample
import energy.ftw.shared.charts.LiveSeries
import energy.ftw.shared.charts.SlotGrid
import energy.ftw.shared.charts.YMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What the history and live drawings work out before they draw. */
class HistoryChartsTests {
    private val grid = SlotGrid(firstMs = 0.0, stepMs = 300_000.0, count = 288, fromMs = 0.0, toMs = 288 * 300_000.0)

    @Test
    fun theWordsOverAHoleNeedTheRoomTheLiveReadingsLeave() {
        val width = 288.0
        // 0–10 pt of a 40 pt hole is covered by a run.
        val runs = listOf(grid.x(atMs = 0.0, width = width)..grid.x(atMs = 10 * 300_000.0, width = width)).map { a ->
            grid.startMs(0)..grid.startMs(10)
        }
        assertEquals(30.0, HistoryDrawing.uncovered(0.0..40.0, runs, grid, width), 1e-9)
        assertEquals(40.0, HistoryDrawing.uncovered(0.0..40.0, emptyList(), grid, width))
        assertEquals(0.0, HistoryDrawing.uncovered(0.0..5.0, runs, grid, width))
    }

    @Test
    fun theStoredMeansShowWhereNoObservedRunCoversThem() {
        val width = 288.0
        val runs = listOf(grid.startMs(10)..grid.startMs(20), grid.startMs(200)..grid.startMs(288))
        val spans = HistoryDrawing.visible(runs, grid, width)
        assertEquals(listOf(0.0..10.0, 20.0..200.0), spans)
        assertEquals(listOf(0.0..width), HistoryDrawing.visible(emptyList(), grid, width))
    }

    @Test
    fun aPlotWithNoWidthShowsNothingAndNamesNoHole() {
        val runs = listOf(grid.startMs(10)..grid.startMs(20))
        assertEquals(emptyList(), HistoryDrawing.visible(runs, grid, 0.0))
        assertEquals(0.0, HistoryDrawing.uncovered(0.0..0.0, runs, grid, 0.0))
        val frames = steady(0.0, 300_000.0) { 500.0 }
        val trace = LiveSeries.build(frames, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 300_000.0, size = CGSize(0.0, 0.0), inset = 0.0)
        val head = TimelineDrawing.head(trace, 300_000.0, YMap(trace.domain, 0.0))
        assertTrue(head == null || (head.x.isFinite() && head.y.isFinite()), "$head")
    }

    @Test
    fun aTimelineHeadIsTheLastReadingSeenAndFresh() {
        val frames = steady(0.0, 300_000.0) { 500.0 }
        val trace = LiveSeries.build(frames, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 300_000.0, size = CGSize(300.0, 100.0), inset = 0.0)
        val map = YMap(trace.domain, 100.0)
        assertEquals(CGPoint(trace.x(300_000.0), map.y(500.0)), TimelineDrawing.head(trace, 300_000.0, map))
        assertNull(TimelineDrawing.head(trace, 300_000.0 + trace.gapMs + 1, map), "stale")
        assertNull(TimelineDrawing.head(trace, null, map))
    }

    @Test
    fun aTraceThatIsNotLiveStillScrollsAndOnlyPausedHoldsIt() {
        assertFalse(TraceClock.still(reduceMotion = false, frozen = false, onScreen = true, paused = false))
        assertTrue(TraceClock.still(reduceMotion = false, frozen = false, onScreen = true, paused = true))
        assertTrue(TraceClock.still(reduceMotion = true, frozen = false, onScreen = true, paused = false))
        assertEquals(0L, TraceClock.everyMs(sinceMoveMs = 100.0, lowPower = false))
        assertEquals(66L, TraceClock.everyMs(sinceMoveMs = 400.0, lowPower = false))
        assertEquals(100L, TraceClock.everyMs(sinceMoveMs = 100.0, lowPower = true))
    }

    @Test
    fun aHatchRunsFourPointsApartAcrossItsRect() {
        val hatch = HistoryDrawing.hatch(CGRect(10.0, 0.0, 20.0, 8.0))
        val moves = hatch.elements.filterIsInstance<ChartPath.Element.Move>()
        assertEquals(listOf(2.0, 6.0, 10.0, 14.0, 18.0, 22.0, 26.0), moves.map { it.to.x })
        assertTrue(moves.all { it.to.y == 8.0 })
    }

    private fun steady(from: Double, to: Double, everyMs: Double = 1_000.0, seenFrom: Double = from, skip: ClosedFloatingPointRange<Double>? = null, watts: (Double) -> Double): List<LiveSample> {
        val out = ArrayList<LiveSample>()
        var t = from
        while (t <= to) {
            if (skip == null || t !in skip) out.add(LiveSample(t, watts(t), seen = t >= seenFrom))
            t += everyMs
        }
        return out
    }

    @Test
    fun aTraceMarksItsHighItsLowAndTheEdgesOfEachSilence() {
        val frames = steady(0.0, 300_000.0, skip = 100_000.0..140_000.0) { 500 + 400 * kotlin.math.sin(it / 30_000) }
        val series = LiveSeries.build(frames, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 300_000.0, size = CGSize(350.0, 200.0))
        val frame = TraceFrame(series, previous = null, arrivedAtMs = 0.0)
        assertEquals(2, series.runs.size, "the silence breaks the line")
        val all = frame.readings
        val hi = all.indices.maxBy { all[it].v }
        val lo = all.indices.minBy { all[it].v }
        val first = series.runs[0].size
        assertEquals(setOf(hi, lo, 0, first - 1, first, all.size - 1), frame.landmarks)
        assertTrue(!frame.paths.gaps.isEmpty, "a dotted baseline crosses the silence")
        assertTrue(frame.paths.beforeLine.isEmpty, "no slide without a reading before")
    }

    @Test
    fun aReadingThatLandsMidSlideCarriesOnFromWhereTheHeadIs() {
        val frames = steady(0.0, 60_000.0) { 1_000.0 }
        val a = LiveSeries.build(frames, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 60_000.0, size = CGSize(350.0, 200.0))
        val b = LiveSeries.build(frames + LiveSample(61_000.0, 2_000.0), sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 61_000.0, size = CGSize(350.0, 200.0))
        val c = LiveSeries.build(frames + LiveSample(61_000.0, 2_000.0) + LiveSample(62_000.0, 500.0), sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 62_000.0, size = CGSize(350.0, 200.0))
        val first = TraceFrame.after(null, a, arrivedAtMs = 0.0)
        val second = TraceFrame.after(first, b, arrivedAtMs = 1_000.0)
        assertSame(a, second.previous)
        // 100 ms into the second's slide: the third starts from mid-way.
        val third = TraceFrame.after(second, c, arrivedAtMs = 1_100.0)
        assertEquals(b.midSlide(a, TraceInk.ease(0.1, TraceInk.SLIDE)), third.previous)
        // A slide that has ended starts from the reading itself.
        assertSame(b, TraceFrame.after(second, c, arrivedAtMs = 2_000.0).previous)
    }
}
