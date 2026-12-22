package energy.ftw.shared.charts

import energy.ftw.shared.VectorFiles
import energy.ftw.shared.Words
import energy.ftw.shared.Words.Language
import energy.ftw.shared.charts.ChartGeometryTests.Companion.at
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * History and the hours ahead on the engine (WP7 of the polish release):
 * holes, one scale for several series, Today's fixed day, the ahead
 * picture, and calm on the home box's own days. Ported from
 * FTWSharedTests/HistoryRecipeTests.swift.
 */
class HistoryRecipeTests {
    companion object {
        val clock: ZoneClock = ChartGeometryTests.clock
        val words: ReadoutWords = ChartGeometryTests.words
        val size = CGSize(350.0, 240.0)

        fun day(day: Int): Pair<Double, Double> = HistoryPicture.day(at(day, 12), clock = clock)

        fun samples(from: Double, count: Int, value: (Int) -> Double?): List<ChartSample> =
            (0 until count).map { ChartSample(startMs = from + it * 300_000.0, value = value(it)) }

        /** The home box's days, 12 and 13 October 2026, read in place from FTWSharedTests/Resources. */
        data class Days(val t0Ms: Double, val series: Map<String, List<List<Double>>>)

        fun recorded(): Days {
            val root = Json.parseToJsonElement(VectorFiles.text("sungrow-days.json")).jsonObject
            val series = root.getValue("series").jsonObject.mapValues { (_, rows) -> rows.jsonArray.map { row -> row.jsonArray.map { it.jsonPrimitive.double } } }
            return Days(root.getValue("t0_ms").jsonPrimitive.double, series)
        }
    }

    // Holes

    @Test
    fun aHoleOnItsWayIsDashedAndOneWithNoRecordIsNot() = Words.withLanguage(Language.EN) {
        val (from, to) = day(13)
        val samples = samples(from = from, count = 288) { 500 + (it % 7) * 30.0 }.toMutableList()
        // 02:00–03:00 on its way; 06:00–07:00 not on record.
        for (i in 24 until 36) samples[i] = ChartSample(startMs = samples[i].startMs, value = null, fetching = true)
        for (i in 72 until 84) samples[i] = ChartSample(startMs = samples[i].startMs, value = null)
        val series = ChartSeries.history(samples, fromMs = from, toMs = to, nowMs = to, size = size, clock = clock, words = words)
        assertEquals(1_800_000.0, series.grid.stepMs)
        assertEquals(listOf(4..5), series.fetching)
        assertEquals(listOf(12..13), series.missing)
        // One straight estimate across the hole on its way, from slot 3 to 6.
        assertEquals(listOf(ChartPath.Element.Move(series.points[3]!!), ChartPath.Element.Line(series.points[6]!!)), series.estimate.elements)
        assertTrue(series.points[4] == null && series.points[12] == null)
        // As on the live trace, a finger feels each end of a run of data.
        assertTrue(series.readouts.landmarks.containsAll(listOf(0, 3, 6, 11, 14, 47)))
        assertTrue(4 !in series.readouts.landmarks && 12 !in series.readouts.landmarks)
    }

    @Test
    fun noEstimateWithoutAMeasuredSlotOnEachSide() = Words.withLanguage(Language.EN) {
        val (from, to) = day(13)
        fun series(missing: IntRange, fetching: IntRange): ChartSeries {
            val samples = (0 until 288).map {
                ChartSample(startMs = from + it * 300_000.0, value = if (it in missing || it in fetching) null else 500.0, fetching = it in fetching)
            }
            return ChartSeries.history(samples, fromMs = from, toMs = to, nowMs = to, size = size, clock = clock, words = words)
        }
        val head = series(missing = IntRange.EMPTY, fetching = 0 until 12)
        assertEquals(listOf(0..1), head.fetching)
        assertTrue(head.estimate.isEmpty)
        val tail = series(missing = IntRange.EMPTY, fetching = 276 until 288)
        assertEquals(listOf(46..47), tail.fetching)
        assertTrue(tail.estimate.isEmpty)
        // Nor from across a hole the box has no record for.
        val afterHole = series(missing = 24 until 36, fetching = 36 until 48)
        assertEquals(listOf(4..5), afterHole.missing)
        assertEquals(listOf(6..7), afterHole.fetching)
        assertTrue(afterHole.estimate.isEmpty)
    }

    @Test
    fun slotsAfterNowAreNeitherHolesNorData() = Words.withLanguage(Language.EN) {
        val (from, to) = day(13)
        val now = from + 9 * 3_600_000 + 10 * 60_000
        val samples = samples(from = from, count = 110) { 800.0 }
        val series = ChartSeries.history(samples, fromMs = from, toMs = to, nowMs = now, size = size, clock = clock, words = words)
        assertEquals(48, series.grid.count)
        assertTrue(series.missing.isEmpty() && series.fetching.isEmpty())
        assertEquals(18, series.lastData)
    }

    // One scale for several series

    @Test
    fun seriesShareOneScaleAndAHiddenOneChangesNothingTheOthersSay() = Words.withLanguage(Language.EN) {
        val (from, to) = day(13)
        val battery = samples(from = from, count = 288) { (it % 12) * 100.0 - 400 }
        val solar = samples(from = from, count = 288) { if (it > 80 && it < 200) 4_500.0 else 0.0 }
        val both = HistoryPicture.build(listOf(HistoryPicture.Input("battery", battery), HistoryPicture.Input("solar", solar)), fromMs = from, toMs = to, nowMs = to, size = size, clock = clock, words = words)
        val alone = HistoryPicture.build(listOf(HistoryPicture.Input("battery", battery)), fromMs = from, toMs = to, nowMs = to, size = size, clock = clock, words = words)
        assertTrue(both.domain.upper >= 4_500 && alone.domain.upper < 4_500)
        assertEquals(listOf("battery", "solar"), both.layers.map { it.key })
        assertTrue(both.layers.all { it.series.domain == both.domain })
        // The battery's readout is the same whether the sun is shown or not.
        val a = assertNotNull(both.layers.firstOrNull()?.series?.readouts)
        val b = assertNotNull(alone.layers.firstOrNull()?.series?.readouts)
        assertTrue(a.what == b.what && a.`when` == b.`when` && a.inWh == b.inWh)
        // Each series keeps its own band.
        assertTrue(both.layers.all { !it.series.band.isEmpty })
    }

    @Test
    fun aTileThatLandsMovesEachSlotFromItsOldMeanToItsNewOne() = Words.withLanguage(Language.EN) {
        val (from, to) = day(13)
        val before = samples(from = from, count = 120) { 500.0 }
        val after = before.mapIndexed { i, s -> if (i in 108 until 120) s.copy(value = 1_500.0) else s }
        val a = ChartSeries.history(before, fromMs = from, toMs = to, nowMs = to, size = size, clock = clock, domain = YDomain(lower = 0.0, upper = 2_000.0), words = words)
        val b = ChartSeries.history(after, fromMs = from, toMs = to, nowMs = to, size = size, clock = clock, domain = YDomain(lower = 0.0, upper = 2_000.0), words = words)
        val start = assertNotNull(b.blended(a, progress = 0.0))
        assertEquals(ChartSeries.paths(points = a.points, highs = a.highs, lows = a.lows, baseline = YMap(a.domain, size.height).baseline).line, start.line)
        val half = assertNotNull(b.blended(a, progress = 0.5))
        val ys = half.line.flattened().map { it.y }
        val y500 = YMap(b.domain, size.height).y(500.0)
        val y1500 = YMap(b.domain, size.height).y(1_500.0)
        assertTrue((ys.minOrNull() ?: 0.0) > y1500 - 1e-6 && (ys.maxOrNull() ?: 0.0) < y500 + 1e-6)
        assertNull(b.blended(a, progress = 1.0))
        // Another window or scale morphs nothing: it cross-fades.
        val other = ChartSeries.history(after, fromMs = from, toMs = to, nowMs = to, size = size, clock = clock, domain = YDomain(lower = 0.0, upper = 3_000.0), words = words)
        assertNull(other.blended(a, progress = 0.5))
    }

    @Test
    fun todayIsAFixedDayFromMidnightToMidnight() = Words.withLanguage(Language.EN) {
        val (from, to) = day(13)
        assertEquals(86_400_000.0, to - from)
        // The day the clocks go back is 25 hours long.
        val (a, b) = HistoryPicture.day(at(25, 12), clock = clock)
        assertEquals(25 * 3_600_000.0, b - a)
        val now = from + 15 * 3_600_000 + 20 * 60_000
        val picture = HistoryPicture.build(listOf(HistoryPicture.Input("home", samples(from = from, count = 184) { 600.0 })), fromMs = from, toMs = to, nowMs = now, size = size, clock = clock, words = words)
        assertEquals(listOf("00", "06", "12", "18"), picture.ticks.map { it.label })
        assertEquals(30, picture.limit)
        assertNull(picture.asOfMs)
        // An hour without tiles before now says where the data ends.
        val stale = HistoryPicture.build(listOf(HistoryPicture.Input("home", samples(from = from, count = 160) { 600.0 })), fromMs = from, toMs = to, nowMs = now, size = size, clock = clock, words = words)
        assertEquals(from + 160 * 300_000, stale.asOfMs)
        val window = HistoryPicture.twoDays(now)
        assertTrue(window.second - window.first == 48 * 3_600_000.0 && window.second.rem(300_000.0) == 0.0)
    }

    @Test
    fun twoDaysNameEachMidnight() = Words.withLanguage(Language.EN) {
        val now = at(14, 10, 3)
        val (from, to) = HistoryPicture.twoDays(now)
        val picture = HistoryPicture.build(
            listOf(HistoryPicture.Input("grid", samples(from = from, count = 576) { 100.0 })),
            fromMs = from, toMs = to, nowMs = now, size = size, clock = clock, everyHours = 12, weekday = { "MON" }, words = words,
        )
        assertEquals(3_600_000.0, picture.grid.stepMs)
        assertEquals(listOf("12", "MON", "12", "MON"), picture.ticks.map { it.label })
    }

    // Ahead

    @Test
    fun thePlanAheadIsGhostSlotsAndAForecastIsAnEstimatedLine() {
        val now = at(14, 10, 7)
        val start = at(14, 10)
        fun watts(i: Int): Double = if (i < 8) 3_000.0 else if (i < 20) -2_000.0 else 0.0
        val slots = ArrayList<AheadPicture.Slot>()
        val prices = ArrayList<AheadPicture.Price>()
        for (i in 0 until 48) {
            val a = start + i * 900_000.0
            slots.add(AheadPicture.Slot(a, a + 900_000, watts(i)))
            prices.add(AheadPicture.Price(a, a + 900_000, 40.0 + i))
        }
        val plan = AheadPicture.build(kind = AheadPicture.Kind.PLAN, slots = slots, prices = prices, nowMs = now, size = size, floor = 3_000.0, clock = clock)
        assertTrue(plan.grid.firstMs == start && plan.grid.count == 48)
        assertTrue(plan.values[0] == 3_000.0 && plan.values[10] == -2_000.0)
        assertTrue(plan.domain.lower <= -2_000 && plan.domain.upper >= 3_000)
        assertTrue(plan.line.isEmpty)
        assertTrue(plan.priceThirds[0] == PriceChart.Third.CHEAP && plan.priceThirds[47] == PriceChart.Third.DEAR)
        assertTrue(plan.priceLevels[0] == 1 && plan.priceLevels[47] == 8)
        assertEquals(listOf("12", "15", "18", "21"), plan.ticks.map { it.label })
        val made = slots.map { AheadPicture.Slot(it.startMs, it.endMs, abs(it.watts ?: 0.0)) }
        val forecast = AheadPicture.build(kind = AheadPicture.Kind.FORECAST, slots = made, prices = emptyList(), nowMs = now, size = size, clock = clock)
        assertFalse(forecast.line.isEmpty)
        assertTrue(forecast.priceThirds.all { it == null })
    }

    @Test
    fun aNewPlanForTheSameSlotsMovesEachSlotToItsNewValue() {
        val now = at(14, 10, 7)
        val start = at(14, 10)
        fun slots(w: (Int) -> Double?): List<AheadPicture.Slot> =
            (0 until 48).map { i -> AheadPicture.Slot(start + i * 900_000.0, start + (i + 1) * 900_000.0, w(i)) }
        val old = AheadPicture.build(kind = AheadPicture.Kind.FORECAST, slots = slots { 1_000.0 }, prices = emptyList(), nowMs = now, size = size, floor = 3_000.0, clock = clock)
        val new = AheadPicture.build(kind = AheadPicture.Kind.FORECAST, slots = slots { if (it == 5) null else 2_000.0 }, prices = emptyList(), nowMs = now, size = size, previous = old.domain, floor = 3_000.0, clock = clock)
        val half = assertNotNull(new.blended(old, progress = 0.5))
        assertTrue(half.values[0] == 1_500.0 && half.values[5] == null)
        assertFalse(half.line.isEmpty)
        assertNull(new.blended(old, progress = 1.0))
        // A window that moved on draws at once.
        val later = AheadPicture.build(kind = AheadPicture.Kind.FORECAST, slots = slots { 2_000.0 }, prices = emptyList(), nowMs = now + 900_000, size = size, floor = 3_000.0, clock = clock)
        assertNull(later.blended(old, progress = 0.5))
    }

    // Calm on the home box's days

    /**
     * Today on the home box, 12 and 13 October 2026, drawn as WP7 does
     * (30-minute means) and as 0.3.2 did (every five-minute mean through a
     * monotone curve).
     */
    @Test
    fun todayIsCalmOnTheHomeBoxsOwnDays() = Words.withLanguage(Language.EN) {
        val days = recorded()
        for (name in listOf("battery_w", "pv_w", "meter_w")) {
            val rows = assertNotNull(days.series[name])
            val samples = rows.map { ChartSample(startMs = days.t0Ms + it[0] * 1_000, value = it[1]) }
            for (d in listOf(12, 13)) {
                val (from, to) = day(d)
                val series = ChartSeries.history(samples, fromMs = from, toMs = to, nowMs = to, size = CGSize(350.0, 280.0), floor = 3_000.0, clock = clock, words = words)
                val turns = Calm.turnsPer100(series.line.flattened(steps = 8))
                val map = YMap(series.domain, height = 280.0)
                val fine = samples.filter { it.startMs >= from && it.startMs < to }.mapNotNull { s -> s.value?.let { CGPoint(series.grid.x(atMs = s.startMs + 150_000, width = 350.0), map.y(it)) } }
                val before = Calm.turnsPer100(ChartPaths.monotone(fine).flattened(steps = 8))
                assertTrue(turns <= 12, "$name on $d Oct: $turns turns per 100 pt")
                assertTrue(turns < before / 2 || before < 4, "$name on $d Oct: $turns against $before in 0.3.2")
            }
        }
    }
}
