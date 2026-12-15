package energy.ftw.shared.charts

import energy.ftw.shared.Haptic
import energy.ftw.shared.Words
import energy.ftw.shared.Words.Language
import energy.ftw.shared.rounded
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The chart engine's geometry: the rules WP1 of the polish release must
 * prove before any chart draws with it. Ported from
 * FTWSharedTests/ChartGeometryTests.swift.
 */
class ChartGeometryTests {
    companion object {
        val stockholm: ZoneId = ZoneId.of("Europe/Stockholm")
        val clock: ZoneClock = ZoneClock.of(stockholm)
        val words = ReadoutWords(value = { "${it.rounded().toLong()} W" }, range = { a, b -> "${a.rounded().toLong()}–${b.rounded().toLong()}" }, none = "no data")

        /** Wall clock in Stockholm, as ms. */
        fun at(day: Int, hour: Int, minute: Int = 0): Double =
            ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, stockholm).toInstant().toEpochMilli().toDouble()

        /**
         * A home with an on/off heater and noise: the shape that looked like
         * a saw in 0.3.0, one point every 1.2 pt.
         */
        fun heater(n: Int, seed: ULong = 7u): List<CGPoint> {
            val dice = Dice(seed)
            var on = false
            return (0 until n).map { i ->
                if (dice.next() < 0.08) on = !on
                val w = (if (on) 1_000.0 else 0.0) + dice.next() * 60
                CGPoint(i * 1.2, 200 - w / 6)
            }
        }

        /**
         * Distance from [p] to the nearest piece of a polyline that runs
         * left to right, looking only at pieces within [near] of it across.
         */
        fun distance(p: CGPoint, line: List<CGPoint>, near: Double = 4.0): Double {
            if (line.size <= 1) return line.firstOrNull()?.let { hypot(it.x - p.x, it.y - p.y) } ?: Double.POSITIVE_INFINITY
            var lo = 0
            var hi = line.size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (line[mid].x < p.x - near) lo = mid + 1 else hi = mid
            }
            var best = Double.POSITIVE_INFINITY
            var i = max(lo, 1)
            while (i < line.size) {
                best = min(best, ChartPaths.distance2(p, line[i - 1], line[i]))
                if (line[i - 1].x > p.x + near) break
                i += 1
            }
            return sqrt(best)
        }

        /** How often a line turns from rising to falling or back. */
        fun turns(pts: List<CGPoint>, tolerance: Double = 1e-6): Int {
            var count = 0
            var last = 0.0
            for (i in 1 until pts.size) {
                val dy = pts[i].y - pts[i - 1].y
                if (!(abs(dy) > tolerance)) continue
                if (last != 0.0 && (dy > 0) != (last > 0)) count += 1
                last = dy
            }
            return count
        }

        /** The best of a few runs, in ms, so a busy machine does not decide. */
        fun cost(body: () -> Unit): Double {
            var best = 1_000.0
            repeat(9) {
                val began = System.nanoTime()
                body()
                best = min(best, (System.nanoTime() - began) / 1e6)
            }
            return best
        }

        /**
         * Swift's debug build gets 20 ms, its release build 2 ms. A JVM test
         * runs unwarmed beside other suites, as Swift's debug build does,
         * so the bound is the debug one: it catches a slip in kind, such as
         * a loop inside a loop.
         */
        const val BUDGET_MS: Double = 20.0
    }

    /** The same numbers on every run. */
    class Dice(var state: ULong) {
        fun next(): Double {
            state = state * 6_364_136_223_846_793_005uL + 1_442_695_040_888_963_407uL
            return (state shr 11).toDouble() / (1uL shl 53).toDouble()
        }
    }

    private fun moves(path: ChartPath): Int = path.elements.count { it is ChartPath.Element.Move }

    // Steffen

    @Test
    fun steffenNeverLeavesItsNeighboursRange() {
        val dice = Dice(42u)
        val series = mutableListOf(heater(300))
        series.add((0 until 200).map { CGPoint(it * 3.85, dice.next() * 240) })
        series.add(listOf(0.0, 0.0, 0.0, 100.0, 100.0, 100.0, 20.0, 20.0, 240.0).mapIndexed { i, v -> CGPoint(i * 4.0, v) })
        // Uneven steps, as a bucket still filling sits nearer its data.
        series.add((0 until 50).map { val x = it * 4.0 + dice.next() * 3; CGPoint(x, dice.next() * 100) })
        for (pts in series) {
            val path = ChartPaths.monotone(pts)
            assertEquals(pts.size, path.elements.size)
            for (k in 1 until pts.size) {
                val e = path.elements[k] as? ChartPath.Element.Curve ?: fail("element $k is not a curve")
                val to = e.to
                val c1 = e.control1
                val c2 = e.control2
                val a = pts[k - 1]
                val lo = min(a.y, to.y) - 1e-9
                val hi = max(a.y, to.y) + 1e-9
                for (step in 0..32) {
                    val s = step / 32.0
                    val r = 1 - s
                    val x = r * r * r * a.x + 3 * r * r * s * c1.x + 3 * r * s * s * c2.x + s * s * s * to.x
                    val y = r * r * r * a.y + 3 * r * r * s * c1.y + 3 * r * s * s * c2.y + s * s * s * to.y
                    assertTrue(y >= lo && y <= hi)
                    assertTrue(x >= a.x - 1e-9 && x <= to.x + 1e-9)
                }
            }
        }
    }

    @Test
    fun aStepBetweenFlatsTurnsWithLevelShoulders() {
        val pts = listOf(0.0, 0.0, 100.0, 100.0).mapIndexed { i, v -> CGPoint(i * 10.0, v) }
        val path = ChartPaths.monotone(pts)
        val e = path.elements[2] as? ChartPath.Element.Curve ?: fail("no curve over the step")
        // Both control points level with their ends: no overshoot, soft turn.
        assertEquals(0.0, e.control1.y)
        assertEquals(100.0, e.control2.y)
    }

    @Test
    fun aLonePointIsADotAndAGapIsABreak() {
        val p = CGPoint(5.0, 5.0)
        assertEquals(listOf(ChartPath.Element.Move(p), ChartPath.Element.Line(p)), ChartPaths.monotone(listOf(p)).elements)
        val path = ChartPath.build {
            addMonotone(listOf(CGPoint(0.0, 0.0), CGPoint(4.0, 1.0)))
            addMonotone(listOf(CGPoint(12.0, 0.0), CGPoint(16.0, 1.0)))
        }
        assertEquals(2, moves(path))
    }

    // RDP and the rounded polyline

    @Test
    fun simplifyingKeepsEverySampleWithinEpsilon() {
        val pts = heater(300)
        for (epsilon in listOf(0.25, 0.5)) {
            val kept = ChartPaths.simplify(pts, epsilon = epsilon)
            assertTrue(kept.first() == pts.first() && kept.last() == pts.last())
            assertTrue(kept.size < pts.size)
            for (p in pts) assertTrue(distance(p, kept) <= epsilon + 1e-9)
        }
        val straight = (0 until 50).map { CGPoint(it.toDouble(), it * 2.0) }
        assertEquals(2, ChartPaths.simplify(straight, epsilon = 0.5).size)
    }

    @Test
    fun theRoundedPolylineMovesNoPointMoreThanHalfAPointAndAddsNoExtreme() {
        for (seed in listOf(1uL, 7uL, 99uL)) {
            val pts = ChartPaths.simplify(heater(300, seed = seed), epsilon = 0.5)
            val drawn = ChartPaths.roundedPolyline(pts).flattened(steps = 64)
            for (p in pts) assertTrue(distance(p, drawn) <= 0.5 + 1e-6)
            assertTrue(turns(drawn) <= turns(pts))
            val ys = pts.map { it.y }
            val drawnYs = drawn.map { it.y }
            assertTrue(drawnYs.min() >= ys.min() - 1e-9 && drawnYs.max() <= ys.max() + 1e-9)
        }
    }

    @Test
    fun theTraceKeepsEverySampleWithinHalfAPoint() {
        val samples = heater(300)
        val drawn = ChartPaths.trace(samples).flattened(steps = 64)
        for (p in samples) assertTrue(distance(p, drawn) <= 0.5 + 1e-6)
        assertTrue(turns(drawn) <= turns(samples))
    }

    @Test
    fun aCornerIsRoundedWithinItsCaps() {
        // A gentle bend: the 5 pt radius caps it, not the shift.
        val gentle = listOf(CGPoint(0.0, 0.0), CGPoint(100.0, 0.0), CGPoint(200.0, 10.0))
        val a = (ChartPaths.roundedPolyline(gentle).elements[1] as? ChartPath.Element.Line)?.to ?: fail("no rounded corner")
        val turn = atan2(10.0, 100.0)
        assertTrue(abs((100 - a.x) - 5 * tan(turn / 2)) < 1e-6)
        // A right angle: the shift caps it, and the corner is cut.
        val square = listOf(CGPoint(0.0, 0.0), CGPoint(100.0, 0.0), CGPoint(100.0, 100.0))
        val drawn = ChartPaths.roundedPolyline(square).flattened(steps = 256)
        val corner = distance(CGPoint(100.0, 0.0), drawn)
        assertTrue(corner > 0.4 && corner <= 0.5 + 1e-6)
        // Short segments: half of each, so two corners never overlap.
        val zig = listOf(CGPoint(0.0, 0.0), CGPoint(1.0, 40.0), CGPoint(2.0, 0.0))
        val b = (ChartPaths.roundedPolyline(zig).elements[1] as? ChartPath.Element.Line)?.to ?: return
        assertTrue(hypot(b.x - 1, b.y - 40) <= hypot(1.0, 40.0) / 2 + 1e-9)
    }

    // Rounded steps and merged runs

    @Test
    fun roundedStepsHoldEachSlotsValueAndBreakAtAGap() {
        val steps = listOf(ChartPath.Step(0.0, 10.0, 50.0), ChartPath.Step(10.0, 20.0, 20.0), ChartPath.Step(20.0, 30.0, 20.0), ChartPath.Step(40.0, 50.0, 80.0))
        val path = ChartPaths.roundedSteps(steps)
        val drawn = path.flattened()
        for (s in steps) {
            val mid = CGPoint((s.x0 + s.x1) / 2, s.y)
            assertTrue(distance(mid, drawn.filter { abs(it.x - mid.x) <= 6 }) < 1e-9)
        }
        assertTrue(drawn.all { it.y >= 20 && it.y <= 80 })
        assertEquals(2, moves(path))
    }

    @Test
    fun equalSlotsMergeIntoOnePixelSnappedRun() {
        val grid = SlotGrid(firstMs = 0.0, stepMs = 900_000.0, count = 8, fromMs = 0.0, toMs = 8 * 900_000.0)
        val map = YMap(YDomain(lower = -3_000.0, upper = 3_000.0), height = 100.0)
        val values = listOf(2_000.0, 2_000.0, 2_000.0, null, -1_000.0, -1_000.0, 0.0, 1_500.0)
        val runs = ChartPaths.runs(values, grid = grid, width = 301.0, map = map, scale = 3.0, maxRadius = 4.0)
        assertEquals(listOf(0, 4, 7), runs.map { it.first })
        assertEquals(listOf(3, 2, 1), runs.map { it.count })
        for (r in runs) {
            for (edge in listOf(r.rect.minX, r.rect.maxX, r.rect.minY, r.rect.maxY)) {
                assertTrue(abs(edge * 3 - (edge * 3).rounded()) < 1e-9)
            }
            assertTrue(r.radius <= 4 && r.radius <= r.rect.width / 2)
        }
        // One device pixel between a run and the next slot's start.
        assertTrue(abs((runs[0].rect.maxX + 1.0 / 3) - (301.0 * 3 / 8 * 3).rounded() / 3) < 1e-9)
        // A negative run hangs below zero.
        assertEquals((map.baseline * 3).rounded() / 3, runs[1].rect.minY)
    }

    // The domain

    @Test
    fun theDomainGrowsAtOnceShrinksBelowFiftyFivePercentAndEndsOnNiceSteps() {
        val first = YDomain.stable(low = 0.0, high = 900.0)
        assertEquals(YDomain(lower = 0.0, upper = 1_000.0), first)
        // More than fits: it grows in the same step.
        assertEquals(1_500.0, YDomain.stable(low = 0.0, high = 1_200.0, previous = first).upper)
        // Down to 60 % and to 55 %: it holds.
        assertEquals(first, YDomain.stable(low = 0.0, high = 600.0, previous = first))
        assertEquals(first, YDomain.stable(low = 0.0, high = 550.0, previous = first))
        // Under 55 %: it shrinks to fit.
        assertEquals(750.0, YDomain.stable(low = 0.0, high = 540.0, previous = first).upper)
        // Each side on its own; a side with no data is zero.
        val signed = YDomain.stable(low = -2_600.0, high = 400.0, previous = null)
        assertEquals(YDomain(lower = -3_000.0, upper = 500.0), signed)
        assertEquals(-3_000.0, YDomain.stable(low = -1_800.0, high = 400.0, previous = signed).lower)
        assertEquals(-150.0, YDomain.stable(low = -100.0, high = 400.0, previous = signed).lower)
        assertTrue(YDomain.stable(low = 0.0, high = 400.0, previous = signed).lower == 0.0)
        // No data at all: the floor.
        assertEquals(YDomain(lower = 0.0, upper = 100.0), YDomain.stable(low = 0.0, high = 0.0, floor = 100.0))
        assertEquals(YDomain(lower = -100.0, upper = 100.0), YDomain.stable(low = -4.0, high = 3.0, floor = 100.0))

        val nice = setOf(1.0, 1.5, 2.0, 3.0, 5.0, 7.5)
        val dice = Dice(3u)
        var previous: YDomain? = null
        repeat(2_000) {
            val peak = 10.0.pow(dice.next() * 6)
            val d = YDomain.stable(low = -peak * dice.next(), high = peak, previous = previous)
            for (side in listOf(d.upper, -d.lower)) {
                if (!(side > 0)) continue
                val mantissa = side / 10.0.pow(floor(log10(side)))
                assertTrue((mantissa * 1e6).rounded() / 1e6 in nice)
            }
            assertTrue(d.upper >= peak)
            previous = d
        }
    }

    // Slots under a finger

    @Test
    fun theIndexClampsAtBothEdgesAndInGaps() = Words.withLanguage(Language.EN) {
        val grid = SlotGrid(firstMs = 0.0, stepMs = 900_000.0, count = 4, fromMs = 0.0, toMs = 3_600_000.0)
        assertEquals(0, grid.index(atX = -40.0, width = 300.0))
        assertEquals(0, grid.index(atX = 0.0, width = 300.0))
        assertEquals(3, grid.index(atX = 300.0, width = 300.0))
        assertEquals(3, grid.index(atX = 900.0, width = 300.0))
        assertEquals(0, grid.index(atMs = Double.NEGATIVE_INFINITY))
        assertEquals(3, grid.index(atMs = Double.POSITIVE_INFINITY))
        assertEquals(0, grid.index(atMs = Double.NaN))
        assertNull(SlotGrid(firstMs = 0.0, stepMs = 1.0, count = 0, fromMs = 0.0, toMs = 1.0).index(atMs = 0.0))

        // A gap keeps its slot: the rule stays, the dot does not, the
        // readout says so.
        val from = at(13, 0)
        val samples = (0 until 12).map { ChartSample(startMs = from + it * 300_000.0, value = if (it in 3 until 6) null else 500.0) }
        val series = ChartSeries.history(samples, fromMs = from, toMs = from + 3_600_000, size = CGSize(40.0, 100.0), clock = clock, words = words)
        assertEquals(900_000.0, series.grid.stepMs)
        val gap = series.grid.index(atMs = from + 1_200_000)
        assertEquals(1, gap)
        assertNull(series.points[1])
        assertEquals("no data", series.readouts.what[1])
        assertEquals(3, series.grid.index(atX = 1_000.0, width = 40.0))

        // The live curve: one binary search, clamped, nearest either way.
        val times = listOf(0.0, 1_000.0, 2_000.0, 9_000.0)
        assertEquals(0, SlotGrid.nearest(times, -500.0))
        assertEquals(3, SlotGrid.nearest(times, 1e12))
        assertEquals(2, SlotGrid.nearest(times, 5_000.0))
        assertEquals(3, SlotGrid.nearest(times, 5_600.0))
        assertNull(SlotGrid.nearest(emptyList(), 0.0))
    }

    // Buckets

    @Test
    fun displayBucketsAreTheSmallestThatLeaveSixPoints() {
        val day = 86_400_000.0
        // About 48 slots of 7 pt across a phone, the plan strip's rule.
        assertEquals(1_800_000.0, DisplayBucket.stepMs(spanMs = day, width = 370.0))
        assertEquals(3_600_000.0, DisplayBucket.stepMs(spanMs = 2 * day, width = 370.0))
        assertEquals(900_000.0, DisplayBucket.stepMs(spanMs = day, width = 800.0))
        assertEquals(300_000.0, DisplayBucket.stepMs(spanMs = 3_600_000.0, width = 370.0))
        assertEquals(3_600_000.0, DisplayBucket.stepMs(spanMs = 30 * day, width = 370.0))
    }

    @Test
    fun aBucketIsTheExactMeanOfItsFiveMinuteMeans() = Words.withLanguage(Language.EN) {
        val from = at(13, 0)
        val to = at(14, 0)
        val dice = Dice(11u)
        val samples = (0 until 288).map { i ->
            ChartSample(startMs = from + i * 300_000.0, value = if (dice.next() < 0.1) null else (dice.next() - 0.4) * 5_000)
        }
        val buckets = DisplayBucket.buckets(samples, stepMs = 900_000.0, fromMs = from, toMs = to, clock = clock)
        assertEquals(96, buckets.size)
        var inWh = 0.0
        var outWh = 0.0
        for (b in buckets) {
            val held = samples.filter { it.startMs >= b.startMs && it.startMs < b.endMs }.mapNotNull { it.value }
            assertEquals(held.size, b.count)
            if (held.isEmpty()) {
                assertNull(b.mean)
                continue
            }
            assertEquals(held.fold(0.0) { a, v -> a + v } / held.size, b.mean)
            assertTrue(b.low == held.min() && b.high == held.max())
            inWh += held.filter { it >= 0 }.fold(0.0) { a, v -> a + v } / 12
            outWh -= held.filter { it < 0 }.fold(0.0) { a, v -> a + v } / 12
        }
        // 15-minute slots need 8 pt each: an iPad's or a landscape width.
        val series = ChartSeries.history(samples, fromMs = from, toMs = to, size = CGSize(800.0, 200.0), clock = clock, words = words)
        assertEquals(buckets, series.buckets)
        val all = series.readouts.soFar(95)
        assertTrue(abs(all.inWh - inWh) < 1e-6 && abs(all.outWh - outWh) < 1e-6)
    }

    @Test
    fun bucketsSitOnTheLocalClockAndAnOpenOneWhereItsDataIs() {
        // India is 5:30 ahead: an hour still starts at :00 there.
        val kolkataZone = ZoneId.of("Asia/Kolkata")
        val kolkata = ZoneClock.of(kolkataZone)
        val from = ZonedDateTime.of(2026, 10, 13, 9, 10, 0, 0, kolkataZone).toInstant().toEpochMilli().toDouble()
        val buckets = DisplayBucket.buckets(emptyList(), stepMs = 3_600_000.0, fromMs = from, toMs = from + 7_200_000, clock = kolkata)
        assertEquals(9 * 60, kolkata.minuteOfDay(buckets[0].startMs))
        // A bucket with two of its three means sits between those two.
        val open = DisplayBucket.buckets(
            listOf(ChartSample(startMs = 0.0, value = 1.0), ChartSample(startMs = 300_000.0, value = 3.0)),
            stepMs = 900_000.0, fromMs = 0.0, toMs = 900_000.0, clock = ZoneClock.of(ZoneId.of("UTC")),
        )
        assertEquals(300_000.0, open[0].atMs)
        assertEquals(2.0, open[0].mean)
    }

    // Readouts

    @Test
    fun theReadoutTableSaysWhenWhatAndSoFar() = Words.withLanguage(Language.EN) {
        val from = at(13, 14)
        val values = listOf(0.0, 600.0, 1_100.0, 1_000.0, null, null, -2_000.0, -1_000.0, -1_500.0)
        val samples = values.mapIndexed { i, v -> ChartSample(startMs = from + i * 300_000.0, value = v) }
        val series = ChartSeries.history(samples, fromMs = from, toMs = from + 2_700_000, nowMs = from + 2_000_000, size = CGSize(20.0, 100.0), clock = clock, words = words)
        val t = series.readouts
        assertEquals(listOf("14:00–14:15", "14:15–14:30", "14:30–14:45"), t.`when`)
        assertEquals(listOf("567 W · 0–1100", "1000 W", "-1500 W · -2000–-1000"), t.what)
        assertEquals(1_700.0 / 12, t.soFar(0).inWh)
        assertEquals(4_500.0 / 12, t.between(2, 1).outWh)
        // The highest mean, the lowest, now, and the ends of the run.
        assertEquals(setOf(0, 2), t.landmarks)
        assertEquals(2, series.grid.index(atMs = from + 2_000_000))
    }

    // Scrub rules

    @Test
    fun aTickOnlyOnACrossingAtMostOnePer40Ms() {
        var step = ScrubStep()
        fun move(next: Int, landmark: Boolean, at: Double): Haptic? {
            val moved = step.move(next, landmark, at)
            step = moved.step
            return moved.haptic
        }
        val t0 = 1_000_000.0
        assertEquals(Haptic.SELECTION, move(3, false, t0))
        assertNull(move(3, false, t0 + 100))
        assertNull(move(4, false, t0 + 10))
        assertEquals(4, step.index)
        assertEquals(Haptic.SELECTION, move(5, false, t0 + 45))
        // A landmark always lands, and holds the next tick off.
        assertEquals(Haptic.SNAP, move(6, true, t0 + 50))
        assertNull(move(7, false, t0 + 60))
        assertTrue(step.ticks == 2L && step.bumps == 1L)
        step = step.lift()
        assertNull(step.index)
        assertEquals(Haptic.SELECTION, move(7, false, t0 + 1_000))
    }

    @Test
    fun aChoiceTicksWhenItMovesAndNotOnItsFirstValue() {
        assertNull(Haptic.step<Int>(null, null))
        assertEquals(Haptic.SELECTION, Haptic.step(null, 1))
        assertNull(Haptic.step(1, 1))
        assertEquals(Haptic.SELECTION, Haptic.step(1, 2))
        assertNull(Haptic.step(2, null))
    }

    @Test
    fun aPinchSnapsOnceAtEachEndOfTheZoom() {
        val now = at(24, 12)
        val day = TimelineWindow.today(now, ZoneClock.of(stockholm))
        assertNull(day.zoomEnd)
        val closest = day.transformed(anchor = 0.5, destination = 0.5, magnification = 10_000.0, nowMs = now)
        assertEquals(TimelineWindow.ZoomEnd.CLOSEST, closest.zoomEnd)
        val widest = day.transformed(anchor = 0.5, destination = 0.5, magnification = 0.001, nowMs = now)
        assertEquals(TimelineWindow.ZoomEnd.WIDEST, widest.zoomEnd)
        assertEquals(Haptic.SNAP, TimelineWindow.zoomHaptic(null, TimelineWindow.ZoomEnd.CLOSEST))
        assertNull(TimelineWindow.zoomHaptic(TimelineWindow.ZoomEnd.CLOSEST, TimelineWindow.ZoomEnd.CLOSEST))
        assertNull(TimelineWindow.zoomHaptic(TimelineWindow.ZoomEnd.CLOSEST, null))
        assertEquals(Haptic.SNAP, TimelineWindow.zoomHaptic(TimelineWindow.ZoomEnd.CLOSEST, TimelineWindow.ZoomEnd.WIDEST))
    }

    // The clock

    @Test
    fun theZoneClockReadsAsTheCalendarDoesAcrossTheTurnOfTheClocks() {
        // Summer time ends in Stockholm on 25 October 2026.
        val start = at(24, 0)
        for (k in 0 until 96 * 3) {
            val ms = start + k * 900_000.0 + 37_000
            val d = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms.toLong()), stockholm)
            assertEquals(String.format(java.util.Locale.ROOT, "%02d:%02d", d.hour, d.minute), clock.label(ms))
            assertEquals(String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", d.hour, d.minute, d.second), clock.seconds(ms))
        }
        assertEquals("23:59", ZoneClock.label(minute = 1_439))
        assertEquals("07:00", ZoneClock.label(minute = 1_440 + 7 * 60))
        assertEquals("23:59", ZoneClock.label(minute = -1))
        // Swift compares the clocks' calendars; here a zone's clock is made once.
        assertSame(clock, ZoneClock.of(stockholm))
    }

    // Cost

    @Test
    fun geometryForSevenHundredTwentyPointsBuildsInUnderTwoMilliseconds() = Words.withLanguage(Language.EN) {
        val from = at(13, 0)
        val dice = Dice(5u)
        val samples = (0 until 720).map { ChartSample(startMs = from + it * 300_000.0, value = if (dice.next() < 0.05) null else (dice.next() - 0.3) * 4_000) }
        // 6 pt a point: 720 five-minute points, more than any phone chart
        // draws.
        var points = 0
        val history = cost {
            val series = ChartSeries.history(samples, fromMs = from, toMs = from + 720 * 300_000.0, nowMs = from + 600 * 300_000.0, size = CGSize(4_320.0, 300.0), clock = clock, words = words)
            points = series.points.size
        }
        assertEquals(720, points)
        assertTrue(history < BUDGET_MS, "history built in $history ms")
        // The live trace at 720 samples, more than twice its 300.
        val noisy = heater(720)
        val trace = cost { ChartPaths.trace(noisy) }
        assertTrue(trace < BUDGET_MS, "trace built in $trace ms")
        // The live series at 720 frames: readings, Gaussian, Steffen, band.
        val frames = (0 until 720).map { LiveSample(t = it * 1_000.0, v = (200 - noisy[it].y) * 6) }
        val live = cost { LiveSeries.build(frames, sourceGapMs = 3_500.0, windowMs = 720_000.0, nowMs = 719_000.0, size = CGSize(350.0, 300.0)) }
        assertTrue(live < BUDGET_MS, "live series built in $live ms")
    }
}
