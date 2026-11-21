package energy.ftw.shared.charts

import energy.ftw.shared.StringsTables
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.VectorFiles
import energy.ftw.shared.Words
import energy.ftw.shared.Words.Language
import energy.ftw.shared.charts.ChartGeometryTests.Companion.at
import energy.ftw.shared.charts.ChartGeometryTests.Dice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * How a line looks, in numbers: how often it turns and how much ink it
 * spends. A turn counts once the line travels more than one stroke width
 * back from its last extreme; ink is line length per 100 pt of width.
 */
object Calm {
    const val STROKE: Double = 2.5

    fun turnsPer100(pts: List<CGPoint>, travel: Double = STROKE): Double {
        if (pts.size <= 1) return 0.0
        val first = pts.first()
        val last = pts.last()
        if (!(last.x > first.x)) return 0.0
        var dir = 0
        var ext = first.y
        var lo = first.y
        var hi = first.y
        var turns = 0
        for (p in pts.drop(1)) {
            when (dir) {
                1 -> if (p.y > ext) ext = p.y else if (ext - p.y > travel) {
                    dir = -1
                    ext = p.y
                    turns += 1
                }
                -1 -> if (p.y < ext) ext = p.y else if (p.y - ext > travel) {
                    dir = 1
                    ext = p.y
                    turns += 1
                }
                else -> {
                    lo = min(lo, p.y)
                    hi = max(hi, p.y)
                    if (p.y - lo > travel) {
                        dir = 1
                        ext = p.y
                    } else if (hi - p.y > travel) {
                        dir = -1
                        ext = p.y
                    }
                }
            }
        }
        return turns.toDouble() / (last.x - first.x) * 100
    }

    fun inkPer100(pts: List<CGPoint>): Double {
        if (pts.size <= 1) return 0.0
        val first = pts.first()
        val last = pts.last()
        if (!(last.x > first.x)) return 0.0
        var length = 0.0
        for (i in 1 until pts.size) length += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        return length / (last.x - first.x) * 100
    }
}

/**
 * The research's recipe for calm, honest lines (WP3 of the polish release):
 * the band, a domain that holds it, the live series and the price chart.
 * Ported from FTWSharedTests/ChartRecipeTests.swift.
 */
class ChartRecipeTests {
    companion object {
        val clock: ZoneClock = ChartGeometryTests.clock
        val words: ReadoutWords = ChartGeometryTests.words

        /** A heater that switches inside each half hour, with holes. */
        fun heaterDay(from: Double, seed: ULong = 3u): List<ChartSample> {
            val dice = Dice(seed)
            return (0 until 288).map { i ->
                val on = (i / 3) % 2 == 0
                val v = if (i in 96 until 102) null else 300 + (if (on) 1_800.0 else 0.0) + dice.next() * 80
                ChartSample(startMs = from + i * 300_000.0, value = v)
            }
        }

        /** The research's live trace and how many times its heater switched. */
        data class Heater(val frames: List<LiveSample>, val edges: Int)

        /**
         * The research's live trace: house 450 W, meter noise ±25 W, a 2 kW
         * heater 40 s on and 50 s off, five minutes at 1 Hz.
         */
        fun liveHeater(seconds: Int = 300, seed: ULong = 9u): Heater {
            val dice = Dice(seed)
            var edges = 0
            var was = false
            val frames = (0 until seconds).map { s ->
                val on = s % 90 < 40
                if (s > 0 && on != was) edges += 1
                was = on
                LiveSample(t = s * 1_000.0, v = 450 + (if (on) 2_000.0 else 0.0) + (dice.next() - 0.5) * 50)
            }
            return Heater(frames, edges)
        }

        val liveSize = CGSize(350.0, 280.0)

        fun live(frames: List<LiveSample>, nowMs: Double? = null, gapMs: Double = 3_500.0, periodMs: Double? = 1_000.0): LiveSeries =
            LiveSeries.build(frames, sourceGapMs = gapMs, periodMs = periodMs, windowMs = 300_000.0, nowMs = nowMs ?: frames.last().t, size = liveSize, floor = 3_000.0)

        /**
         * An inverter read every 5 s, its value in every 1 Hz frame, or only
         * every 5 s over FTW Cloud.
         */
        fun slowDevice(every: Double, frameEvery: Double, seconds: Double, seed: ULong = 4u): List<LiveSample> {
            val dice = Dice(seed)
            val out = ArrayList<LiveSample>()
            var value = 1_000.0
            var t = 0.0
            var read = 0.0
            while (t <= seconds * 1_000) {
                if (t >= read) {
                    value = 800 + dice.next() * 600
                    read += every * 1_000
                }
                out.add(LiveSample(t = t, v = value))
                t += frameEvery * 1_000
            }
            return out
        }

        /**
         * Two hours from the home box on 14 Oct 2026: the Sungrow battery,
         * its panels and its grid meter, read over Modbus about every 5 s.
         * Read in place from FTWSharedTests/Resources.
         */
        fun recorded(): Map<String, List<List<Double>>> {
            val root = Json.parseToJsonElement(VectorFiles.text("sungrow-trace.json")).jsonObject
            return root.getValue("series").jsonObject.mapValues { (_, rows) -> rows.jsonArray.map { row -> row.jsonArray.map { it.jsonPrimitive.double } } }
        }

        /** A device's readings as lane 0 carries them: a frame each second, holding the last reading. */
        fun frames(readings: List<List<Double>>): List<LiveSample> {
            val first = readings.firstOrNull()?.get(0) ?: return emptyList()
            val last = readings.last()[0]
            val out = ArrayList<LiveSample>()
            var k = 0
            var t = first
            while (t <= last) {
                while (k + 1 < readings.size && readings[k + 1][0] <= t) k += 1
                out.add(LiveSample(t = t, v = readings[k][1]))
                t += 1_000
            }
            return out
        }

        /**
         * Big steps between neighbouring readings: more than a twentieth of
         * the plot's height, per 100 pt of width.
         */
        fun edgesPer100(series: LiveSeries): Double {
            val map = series.map
            var edges = 0
            for (run in series.runs) {
                for ((a, b) in run.zip(run.drop(1))) if (abs(map.y(a.v) - map.y(b.v)) > series.size.height / 20) edges += 1
            }
            return edges.toDouble() / series.size.width * 100
        }

        fun quarters(from: Double, count: Int, price: (Int) -> Double): List<PriceSlot> =
            (0 until count).map { PriceSlot(startMs = from + it * 900_000.0, durationMs = 900_000.0, spotMinor = price(it), totalMinor = price(it)) }
    }

    private fun moves(path: ChartPath): Int = path.elements.count { it is ChartPath.Element.Move }

    // Band and domain

    @Test
    fun everySlotMeanSitsInsideItsBandAndTheDomainHoldsEveryEdge() = Words.withLanguage(Language.EN) {
        val from = at(13, 0)
        val series = ChartSeries.history(heaterDay(from), fromMs = from, toMs = from + 86_400_000, size = CGSize(350.0, 280.0), clock = clock, words = words)
        assertEquals(1_800_000.0, series.grid.stepMs)
        assertEquals(48, series.grid.count)
        val map = YMap(series.domain, height = 280.0)
        for ((b, p) in series.buckets.zip(series.points)) {
            val m = b.mean ?: continue
            val lo = b.low ?: continue
            val hi = b.high ?: continue
            if (p == null) continue
            assertTrue(lo <= m && m <= hi)
            assertTrue(map.y(hi) <= p.y + 1e-9 && p.y <= map.y(lo) + 1e-9)
            assertTrue(series.domain.lower <= lo && hi <= series.domain.upper)
        }
        // One closed band per run: the hole makes two.
        val closes = series.band.elements.count { it == ChartPath.Element.Close }
        assertTrue(moves(series.band) == 2 && closes == 2)
        // The band's vertices are the slot highs and lows, nothing past them.
        val ys = series.band.flattened().map { it.y }
        val edges = series.buckets.mapNotNull { b -> b.low?.let { map.y(b.high!!) to map.y(it) } }
        assertTrue((ys.minOrNull() ?: 0.0) >= (edges.minOfOrNull { it.first } ?: 0.0) - 1e-6)
        assertTrue((ys.maxOrNull() ?: 0.0) <= (edges.maxOfOrNull { it.second } ?: 0.0) + 1e-6)
    }

    @Test
    fun theDomainFitsTheHighestFiveMinuteMeanNotJustTheSlotMean() = Words.withLanguage(Language.EN) {
        val from = at(13, 0)
        // One spike of 4 kW in a quiet half hour: its slot mean is 1 kW.
        val samples = (0 until 6).map { ChartSample(startMs = from + it * 300_000.0, value = if (it == 2) 4_000.0 else 400.0) }
        val series = ChartSeries.history(samples, fromMs = from, toMs = from + 1_800_000, size = CGSize(10.0, 100.0), clock = clock, words = words)
        assertTrue(series.domain.upper >= 4_000)
    }

    @Test
    fun aHoleNeverCountsAsZeroInABand() {
        val from = at(13, 0)
        val samples = listOf(500.0, null, 700.0, null, 600.0, 650.0).mapIndexed { i, v -> ChartSample(startMs = from + i * 300_000.0, value = v) }
        val b = DisplayBucket.buckets(samples, stepMs = 1_800_000.0, fromMs = from, toMs = from + 1_800_000, clock = clock)
        assertEquals(1, b.size)
        assertTrue(b[0].low == 500.0 && b[0].high == 700.0 && b[0].count == 4)
    }

    @Test
    fun aReversedPathDrawsTheSameShapeTheOtherWay() {
        val p = ChartPaths.monotone(listOf(CGPoint(0.0, 10.0), CGPoint(5.0, 2.0), CGPoint(9.0, 7.0), CGPoint(14.0, 7.0))) +
            ChartPath(listOf(ChartPath.Element.Quad(CGPoint(20.0, 0.0), control = CGPoint(17.0, 9.0))))
        val back = p.reversed()
        assertEquals(p, back.reversed())
        val a = p.flattened()
        val b = back.flattened()
        assertEquals(a.size, b.size)
        for ((x, y) in a.zip(b.reversed())) assertTrue(hypot(x.x - y.x, x.y - y.y) < 1e-9)
        // Two subpaths come back in the other order, a closed one closed.
        val two = ChartPath(
            listOf(
                ChartPath.Element.Move(CGPoint(0.0, 0.0)), ChartPath.Element.Line(CGPoint(1.0, 1.0)), ChartPath.Element.Close,
                ChartPath.Element.Move(CGPoint(5.0, 5.0)), ChartPath.Element.Line(CGPoint(6.0, 5.0)),
            ),
        )
        assertEquals(
            listOf(
                ChartPath.Element.Move(CGPoint(6.0, 5.0)), ChartPath.Element.Line(CGPoint(5.0, 5.0)),
                ChartPath.Element.Move(CGPoint(0.0, 0.0)), ChartPath.Element.Line(CGPoint(1.0, 1.0)), ChartPath.Element.Line(CGPoint(0.0, 0.0)), ChartPath.Element.Close,
            ),
            two.reversed().elements,
        )
    }

    // Live

    @Test
    fun theLiveLineIsCalmOnAnOnOffLoad() {
        val (frames, edges) = liveHeater()
        val series = live(frames)
        val line = series.wholeLine.flattened(steps = 8)
        val edgesPer100 = edges.toDouble() / liveSize.width * 100
        val turns = Calm.turnsPer100(line)
        // Every frame drawn raw, as 0.3.2 did, for comparison.
        val map = YMap(series.domain, height = liveSize.height)
        val raw = frames.map { CGPoint(series.x(it.t), map.y(it.v)) }
        assertTrue(turns <= 2 * edgesPer100 + 2, "live turns $turns per 100 pt, edges $edgesPer100")
        assertTrue(Calm.turnsPer100(raw) > 5 * turns, "raw ${Calm.turnsPer100(raw)} against $turns")
        assertTrue(Calm.inkPer100(line) < Calm.inkPer100(raw))
    }

    @Test
    fun theHeadIsTheLastRawReadingAndTheLineEndsOnIt() {
        val (frames, _) = liveHeater()
        val series = live(frames)
        val last = frames.last()
        val map = YMap(series.domain, height = liveSize.height)
        val head = assertNotNull(series.head)
        assertEquals(CGPoint(series.x(last.t), map.y(last.v)), head)
        assertTrue(abs(head.x - (liveSize.width - LiveSeries.HEAD_INSET)) < 1e-9)
        val end = assertNotNull(series.line.flattened().lastOrNull())
        assertTrue(hypot(end.x - head.x, end.y - head.y) < 1e-9)
    }

    @Test
    fun theLiveLineNeverLeavesTheReadingsNearIt() {
        val (frames, _) = liveHeater(seed = 21u)
        val series = live(frames)
        val map = YMap(series.domain, height = liveSize.height)
        val raw = series.readings.map { CGPoint(series.x(it.t), map.y(it.v)) }
        val reach = 3 * LiveSeries.SIGMA + LiveSeries.STEP
        for (p in series.line.flattened(steps = 6)) {
            val near = raw.filter { abs(it.x - p.x) <= reach }.map { it.y }
            val lo = near.minOrNull() ?: continue
            val hi = near.maxOrNull() ?: continue
            assertTrue(p.y >= lo - 1e-6 && p.y <= hi + 1e-6, "at x ${p.x}: ${p.y} outside $lo…$hi")
        }
    }

    @Test
    fun theBandSitsOnTheClockNotOnTheWindowEdge() {
        val (frames, _) = liveHeater(seconds = 400)
        val a = live(frames, nowMs = 380_000.0)
        val b = live(frames, nowMs = 380_300.0)
        // Frames inside both windows hold the same readings.
        val from = 380_300 - 300_000 + LiveSeries.BAND_FRAME_MS
        val fa = a.runs.flatMap { LiveSeries.bandFrames(it, frameMs = LiveSeries.BAND_FRAME_MS) }.filter { it.startMs >= from && it.startMs < 378_000 }
        val fb = b.runs.flatMap { LiveSeries.bandFrames(it, frameMs = LiveSeries.BAND_FRAME_MS) }.filter { it.startMs >= from && it.startMs < 378_000 }
        assertTrue(fa.isNotEmpty() && fa == fb)
        assertTrue(fa.all { it.startMs.rem(LiveSeries.BAND_FRAME_MS) == 0.0 })
        // And they draw at the same place once the 0.3 s scroll is taken off.
        for ((x, y) in fa.zip(fb)) assertTrue(abs(a.x(x.startMs) - (b.x(y.startMs) + 300 * b.ptPerMs)) < 1e-9)
    }

    @Test
    fun aSilenceBreaksTheLineAndIsNeverBridged() {
        val frames = liveHeater().frames.filterNot { it.t > 100_000 && it.t < 112_000 }
        val series = live(frames)
        assertEquals(2, series.runs.size)
        assertEquals(2, moves(series.line))
        val lower = series.x(100_000.0)
        val upper = series.x(112_000.0)
        // Nothing drawn inside the silence but the ends of the two runs.
        val inside = series.line.flattened().filter { it.x in lower..upper && it.x > lower + 0.01 && it.x < upper - 0.01 }
        assertTrue(inside.isEmpty())
    }

    @Test
    fun oneReadingPerValueAndASteadyValueStaysFlat() {
        // A device read every 10 s, its value in every 1 Hz frame.
        val values = listOf(100.0, 300.0, 300.0, 200.0)
        val frames = (0 until 40).map { LiveSample(t = it * 1_000.0, v = values[it / 10]) }
        val runs = LiveSeries.readings(frames, periodMs = 10_000.0, gapMs = 3_500.0)
        assertEquals(1, runs.size)
        // 100 at 0; 300 at 10 s, held until one period before 200 arrives;
        // 200 at 30 s and its last frame at the head.
        assertEquals(
            listOf(LiveSample(0.0, 100.0), LiveSample(10_000.0, 300.0), LiveSample(20_000.0, 300.0), LiveSample(30_000.0, 200.0), LiveSample(39_000.0, 200.0)),
            runs[0],
        )
        // At 1 Hz an equal neighbour is a reading of its own, kept as a flat.
        val steady = listOf(5.0, 5.0, 5.0, 5.0, 9.0).mapIndexed { i, v -> LiveSample(t = i * 1_000.0, v = v) }
        assertEquals(listOf(0.0, 3_000.0, 4_000.0), LiveSeries.readings(steady, periodMs = 1_000.0, gapMs = 3_500.0)[0].map { it.t })
    }

    @Test
    fun theLiveDomainHoldsTheBandOnTheNodesFloor() {
        val quiet = (0 until 120).map { LiveSample(t = it * 1_000.0, v = (it % 7) * 20.0 - 60) }
        val series = live(quiet)
        assertTrue(series.domain.upper == 3_000.0 && series.domain.lower == -3_000.0)
    }

    // Live, Fredrik's notes on 0.3.2

    @Test
    fun theLiveLineIsCalmOnRecordedTraces() {
        val trace = recorded()
        for (name in listOf("battery_w", "pv_w", "meter_w")) {
            val frames = frames(assertNotNull(trace[name]))
            var windows = 0
            var breaks = 0
            var t = frames[0].t + 300_000
            while (t <= frames[frames.size - 1].t) {
                val series = LiveSeries.build(frames, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = t, size = liveSize, floor = 3_000.0)
                val turns = Calm.turnsPer100(series.wholeLine.flattened(steps = 8))
                val allowed = 2 * edgesPer100(series) + 2
                assertTrue(turns <= allowed, "$name at ${((t - frames[0].t) / 60_000).toInt()} min: $turns turns per 100 pt, allowed $allowed")
                windows += 1
                breaks += series.gaps.size
                // The device reads every 5 s: that is no gap. A window in
                // which the value never changed cannot tell.
                if (LiveSeries.period(frames.filter { it.t > t - 300_000 && it.t <= t }) != null) {
                    assertEquals(5_000.0, series.periodMs, "$name: period ${series.periodMs}")
                }
                t += 60_000
            }
            assertTrue(windows > 100)
            assertEquals(0, breaks, "$name: $breaks breaks")
        }
    }

    @Test
    fun theReadPeriodComesFromHowOftenTheValueChanges() {
        assertEquals(5_000.0, LiveSeries.period(slowDevice(every = 5.0, frameEvery = 1.0, seconds = 120.0)))
        assertEquals(1_000.0, LiveSeries.period(slowDevice(every = 1.0, frameEvery = 1.0, seconds = 120.0)))
        assertNull(LiveSeries.period(slowDevice(every = 60.0, frameEvery = 1.0, seconds = 120.0)))
    }

    @Test
    fun aSilenceOfAFewReadPeriodsIsJoinedAndALongerOneBreaks() {
        // Over FTW Cloud: a reading every 5 s, no frame between.
        var frames = slowDevice(every = 5.0, frameEvery = 5.0, seconds = 290.0)
        var series = live(frames, periodMs = null)
        assertTrue(series.periodMs == 5_000.0 && series.gapMs == 15_000.0)
        assertTrue(series.runs.size == 1 && series.gaps.isEmpty())
        // 10 s missing is joined; 20 s is a break, and only that.
        frames = frames.filterNot { it.t > 100_000 && it.t < 110_000 }
        frames = frames.filterNot { it.t > 200_000 && it.t < 220_000 }
        series = live(frames, periodMs = null)
        assertEquals(2, series.runs.size)
        assertEquals(listOf(LiveSeries.Gap(fromMs = 200_000.0, toMs = 220_000.0)), series.gaps)
        // A stream that falls quiet longer than the rule gaps up to now.
        val quiet = live(frames, nowMs = frames.last().t + 20_000, periodMs = null)
        assertEquals(LiveSeries.Gap(fromMs = frames.last().t, toMs = frames.last().t + 20_000), quiet.gaps.last())
    }

    @Test
    fun whatThisPhoneDidNotSeeLiveDrawsInInkOnTheSameCurve() {
        val heater = liveHeater().frames
        // The first two minutes came back from before a kill.
        val frames = heater.map { LiveSample(t = it.t, v = it.v, seen = it.t >= 120_000) }
        val series = live(frames)
        assertEquals(1, series.runs.size)
        assertTrue(!series.line.isEmpty && !series.lineUnseen.isEmpty)
        assertTrue(!series.body.isEmpty && !series.bodyUnseen.isEmpty)
        // The ink part ends where the phosphor part starts: one curve.
        val inkEnd = assertNotNull(series.lineUnseen.flattened().lastOrNull())
        val liveStart = assertNotNull(series.line.flattened().firstOrNull())
        assertTrue(hypot(inkEnd.x - liveStart.x, inkEnd.y - liveStart.y) < 1e-9)
        assertTrue(inkEnd.x < series.x(121_500.0) && inkEnd.x > series.x(118_000.0))
    }

    @Test
    fun aSlideMovesEachPointBetweenItsOldAndNewValueAndTheHeadAlongItsSegment() {
        val (frames, _) = liveHeater(seconds = 200)
        val old = live(frames.dropLast(1))
        val new = live(frames)
        val oldRun = assertNotNull(old.curves.lastOrNull())
        val newRun = assertNotNull(new.curves.lastOrNull())
        val start = assertNotNull(new.sliding(old, progress = 0.0))
        val oldHead = assertNotNull(oldRun.lastOrNull())
        val newHead = assertNotNull(newRun.lastOrNull())
        assertEquals(LiveSeries.Point(t = oldHead.t, v = oldHead.v, seen = true), start.last())
        val before = LinkedHashMap<Double, Double>().apply { for (q in oldRun) putIfAbsent(q.t, q.v) }
        val after = LinkedHashMap<Double, Double>().apply { for (q in newRun) putIfAbsent(q.t, q.v) }
        for (p in listOf(0.1, 0.5, 0.9)) {
            val mid = assertNotNull(new.sliding(old, progress = p))
            for (q in mid.dropLast(1)) {
                val a = before[q.t] ?: after.getValue(q.t)
                val b = after.getValue(q.t)
                assertTrue(q.v >= min(a, b) - 1e-9 && q.v <= max(a, b) + 1e-9)
            }
            val head = assertNotNull(mid.lastOrNull())
            assertTrue(abs(head.t - (oldHead.t + (newHead.t - oldHead.t) * p)) < 1e-9)
            assertTrue(head.v >= min(oldHead.v, newHead.v) - 1e-9 && head.v <= max(oldHead.v, newHead.v) + 1e-9)
        }
        assertNull(new.sliding(old, progress = 1.0))
        // The thinning sits on the clock: the points the two share are the
        // same readings.
        val shared = oldRun.dropLast(4).map { it.t }.toSet()
        assertTrue(newRun.map { it.t }.toSet().containsAll(shared))
    }

    // Price

    @Test
    fun thePriceChartStartsAtTheCurrentSlotAndCoversADay() = Words.withLanguage(Language.EN) {
        val midnight = at(14, 0)
        // Today only: tomorrow is not published yet.
        val slots = quarters(from = midnight, count = 96) { 20.0 + it }
        val now = at(14, 10, 7)
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = now, clock = clock)
        assertTrue(chart.grid.count == 96 && chart.grid.stepMs == 900_000.0)
        assertEquals(at(14, 10), chart.grid.firstMs)
        assertEquals(0, chart.nowIndex)
        // From midnight on, nothing is published: hatched, with its hint.
        assertEquals(56..95, chart.pending)
        assertTrue(chart.pendingText.isNotEmpty())
        assertTrue(chart.minor[55] == 115.0 && chart.minor[56] == null)
        assertTrue(chart.landmarks.containsAll(listOf(0, 4, 8, 95)))
        assertFalse(1 in chart.landmarks)
        // Hour labels at 12 and 18 local, never within 1.5 h of now's label
        // or an hour of the right edge.
        assertEquals(listOf("12", "18", "00", "06"), chart.hours.map { it.label })
        assertEquals("10:00–10:15", chart.`when`[0])
        assertTrue(chart.tag[0] == "10:00  60.0 öre" || chart.tag[0] == "10:00  60,0 öre")
    }

    @Test
    fun hourlyPricesTickPerSlotAndBumpOnlyAtTheirLandmarks() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        val slots = (0 until 48).map { PriceSlot(startMs = from + it * 3_600_000.0, durationMs = 3_600_000.0, spotMinor = 50.0, totalMinor = (40 + it % 5).toDouble()) }
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = at(14, 9, 30), clock = clock)
        assertTrue(chart.grid.count == 24 && chart.grid.stepMs == 3_600_000.0)
        assertTrue(chart.landmarks.size <= 5)
        assertTrue(chart.landmarks.containsAll(listOf(0, 23)))
    }

    @Test
    fun barsAreInkByThirdsOfTheRange() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        val slots = quarters(from = from, count = 96) { listOf(10.0, 39.0, 40.0, 69.0, 70.0, 100.0)[it % 6] }
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = from, clock = clock)
        val cheap = PriceChart.Third.CHEAP
        val middle = PriceChart.Third.MIDDLE
        val dear = PriceChart.Third.DEAR
        assertEquals(listOf(cheap, cheap, middle, middle, dear, dear), chart.thirds.take(6))
        assertTrue(chart.domain.upper >= 100 && chart.domain.lower == 0.0)
        assertEquals(54.666666666666664, chart.meanShown)
    }

    @Test
    fun aNegativePriceHangsBelowZeroAndIsSaidInWords() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        val slots = quarters(from = from, count = 96) { if (it == 8) -12.5 else 40.0 }
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = from, clock = clock)
        assertTrue(chart.domain.lower < -12.5)
        for (s in chart.figure + chart.tag) assertTrue(!s.contains("-") && !s.contains("−"))
        assertTrue(chart.doing[8].startsWith(PriceWord.PAID.text))
        assertTrue(chart.doing[9].isEmpty())
    }

    @Test
    fun hourlyPricesFillTheQuarterGridAndTheCheapestTwoHoursAreFound() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        // Quarters today, hours tomorrow, as some markets publish.
        val today = quarters(from = from, count = 96) { if (it >= 80 && it < 88) 5.0 else 50.0 }
        val tomorrow = (0 until 24).map { PriceSlot(startMs = from + 86_400_000 + it * 3_600_000.0, durationMs = 3_600_000.0, spotMinor = 60.0, totalMinor = 60.0) }
        val chart = PriceChart.build(today + tomorrow, currency = "SEK", nowMs = at(14, 18), clock = clock)
        assertTrue(chart.grid.stepMs == 900_000.0 && chart.pending == null)
        assertEquals(60.0, chart.minor[95])
        val cheap = assertNotNull(chart.cheapest)
        assertTrue(chart.`when`[cheap.first].startsWith("20:00") && chart.`when`[cheap.last].endsWith("22:00"))
        assertTrue(cheap.first in chart.landmarks && cheap.last in chart.landmarks)
        assertTrue(chart.cheapestText.contains("20:00–22:00"))
    }

    @Test
    fun thePlanSaysWhatHappensInEachSlot() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        val slots = quarters(from = from, count = 96) { 40.0 }
        val plan = PlanEntry(battery = listOf(PlanEntry.Slot(startMs = from + 3_600_000, durationMs = 900_000.0, batteryW = 3_000.0, reason = "")), charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false)
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = from, plan = plan, clock = clock)
        assertEquals(PlanGlance.what(PlanGlance.Event(kind = PlanGlance.Kind.CHARGE, startMs = 0.0, endMs = 1.0)), chart.doing[4])
        assertTrue(chart.doing[3].isEmpty() && chart.doing[5].isEmpty())
    }

    /**
     * Erik and xorath, 21 Nov 2026: the chart Now's price opens was grey
     * where Now's strip showed the plan. Each slot carries what the plan
     * does then: the battery's run first, then the car; nothing for a slot
     * gone by.
     */
    @Test
    fun thePlanColoursTheBarsItActsIn() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        val hour = 3_600_000.0
        val slots = quarters(from = from - hour, count = 100) { 40.0 }
        val plan = PlanEntry(
            battery = listOf(
                PlanEntry.Slot(startMs = from - hour, durationMs = hour, batteryW = 3_000.0, reason = ""),
                PlanEntry.Slot(startMs = from + hour, durationMs = 900_000.0, batteryW = 3_000.0, reason = ""),
                PlanEntry.Slot(startMs = from + 2 * hour, durationMs = 900_000.0, batteryW = -3_000.0, reason = ""),
                PlanEntry.Slot(startMs = from + 3 * hour, durationMs = 900_000.0, batteryW = -3_000.0, reason = "", gridW = -2_500.0),
                PlanEntry.Slot(startMs = from + 4 * hour, durationMs = 900_000.0, batteryW = 0.0, reason = ""),
                PlanEntry.Slot(startMs = from + 5 * hour, durationMs = 900_000.0, batteryW = 3_000.0, reason = ""),
            ),
            charges = listOf(
                PlanEntry.Charge(loadpointID = "lp", fromMs = from + 4 * hour, toMs = from + 4 * hour + 900_000, energyWh = null, targetPct = null),
                PlanEntry.Charge(loadpointID = "lp", fromMs = from + 5 * hour, toMs = from + 5 * hour + 900_000, energyWh = null, targetPct = null),
            ),
            prices = emptyList(), currency = "SEK", boxStale = false,
        )
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = from, fromMs = from - hour, spanMs = 8 * hour, plan = plan, clock = clock)
        // The hour before now charged, but it has gone by.
        assertTrue((0..4).all { chart.planned[it] == null })
        assertEquals(PriceChart.Planned.STORES, chart.planned[8])
        assertEquals(PriceChart.Planned.GIVES, chart.planned[12])
        assertEquals(PriceChart.Planned.SELLS, chart.planned[16])
        // An idle battery leaves the slot to the car; a running one keeps it.
        assertEquals(PriceChart.Planned.CAR, chart.planned[20])
        assertEquals(PriceChart.Planned.STORES, chart.planned[24])
        assertTrue(chart.planned[9] == null && chart.planned[21] == null)
        // Without a plan, as the widgets build it, nothing is coloured.
        assertTrue(PriceChart.build(slots, currency = "SEK", nowMs = from, clock = clock).planned.all { it == null })
        // The line names each run with its kind, so its words take the bars' colours.
        assertEquals(listOf(PriceChart.Planned.STORES, PriceChart.Planned.GIVES), chart.planParts.map { it.kind })
        assertTrue(chart.planLine.startsWith(chart.planParts[0].text + " · " + chart.planParts[1].text))
    }

    /**
     * xorath, 21 Nov 2026, from elklocka: the day's high and low, each
     * marked by its bar and bumped under a finger. A flat day has neither.
     */
    @Test
    fun theDearestAndTheCheapestSlotAreMarked() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        val chart = PriceChart.build(quarters(from = from, count = 96) { if (it == 30) 290.0 else if (it == 70) 150.0 else if (it == 80) 290.0 else 200.0 }, currency = "SEK", nowMs = from, clock = clock)
        assertEquals(30, chart.high)
        assertEquals(70, chart.low)
        assertTrue(30 in chart.landmarks && 70 in chart.landmarks)
        val flat = PriceChart.build(quarters(from = from, count = 96) { 90.0 }, currency = "SEK", nowMs = from, clock = clock)
        assertTrue(flat.high == null && flat.low == null)
    }

    /**
     * The audit found the price marker vanished at the right edge and in a
     * hole. Past either edge the finger keeps the edge's slot; a hole keeps
     * its own slot and says it has no price.
     */
    @Test
    fun aFingerAlwaysHasAPriceSlot() = Words.withLanguage(Language.EN) {
        val from = at(14, 0)
        val slots = quarters(from = from, count = 96) { 50.0 + it }.toMutableList()
        slots.removeAt(2)
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = from, clock = clock)
        assertEquals(0, chart.grid.index(atX = -40.0, width = 300.0))
        assertEquals(95, chart.grid.index(atX = 340.0, width = 300.0))
        assertTrue(chart.minor[2] == null && chart.minor[1] == 51.0 && chart.minor[3] == 53.0)
        assertTrue(chart.figure[2] == "—" && chart.doing[2] == PriceWord.NO_PRICE_YET.text)
        assertNull(chart.pending)
        // Two fingers over the hole average the prices that exist.
        assertEquals(52.0, chart.mean(1..3))
        assertNull(chart.mean(2..2))
        assertEquals("00:00–02:00", chart.`when`(0..7))
    }

    @Test
    fun everyPriceWordHasSwedish() {
        val sv = StringsTables.sv("Price")
        for (word in PriceWord.entries) {
            val swedish = assertNotNull(sv[word.raw], "no Swedish for \"${word.raw}\"")
            assertTrue(swedish.isNotEmpty())
            assertEquals(word.raw.split("%@").size, swedish.split("%@").size, word.raw)
        }
    }
}
