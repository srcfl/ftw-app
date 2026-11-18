package energy.ftw.shared.charts

import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.Words
import energy.ftw.shared.Words.Language
import energy.ftw.shared.charts.ChartGeometryTests.Companion.at
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * UX pass 3, U4: a tap enlarges, the edge goes back, no empty plot. The
 * finger's rules, the live scale from its own five minutes, Today's ghost
 * of the rest of the day, the forecast's curve, the car's fixed scale, the
 * gutter, the corner words and the price view's plan line. Ported from
 * FTWSharedTests/ChartFingerTests.swift.
 */
class ChartFingerTests {
    companion object {
        val clock: ZoneClock = ChartGeometryTests.clock
        val words: ReadoutWords = ChartGeometryTests.words
        val size = CGSize(350.0, 240.0)
        val liveSize = CGSize(350.0, 280.0)

        fun steady(seconds: Int = 300, now: Double = 1_000_000.0, watts: (Int) -> Double): List<LiveSample> =
            (0 until seconds).map { LiveSample(t = now - (seconds - 1 - it) * 1_000.0, v = watts(it)) }

        fun build(frames: List<LiveSample>, previous: YDomain? = null): LiveSeries =
            LiveSeries.build(frames, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = frames.last().t, size = liveSize, previous = previous, floor = 3_000.0, restW = 42.0)

        fun quarters(from: Double, count: Int, watts: (Int) -> Double): List<AheadPicture.Mark> =
            (0 until count).map { AheadPicture.Mark(startMs = from + it * 900_000.0, endMs = from + (it + 1) * 900_000.0, watts = watts(it)) }

        fun hours(from: Double, count: Int, watts: (Int) -> Double): List<AheadPicture.Mark> =
            (0 until count).map { AheadPicture.Mark(startMs = from + it * 3_600_000.0, endMs = from + (it + 1) * 3_600_000.0, watts = watts(it)) }
    }

    /** Swift's mutating `TouchIntent`, held in one place for a test. */
    private class Touch(var intent: TouchIntent) {
        fun moved(p: CGPoint, atMs: Double, fingers: Int = 1): TouchIntent.State {
            intent = intent.moved(p, atMs, fingers)
            return intent.state
        }

        fun held(atMs: Double): TouchIntent.State {
            intent = intent.held(atMs)
            return intent.state
        }

        fun lifted(): TouchIntent.State {
            intent = intent.lifted()
            return intent.state
        }
    }

    // Tap or scrub

    @Test
    fun aTouchThatLiftsSoonAndStillIsATapAndNeverAScrub() {
        val touch = Touch(TouchIntent(start = CGPoint(100.0, 80.0), startMs = 1_000.0))
        assertEquals(TouchIntent.State.WAITING, touch.moved(CGPoint(103.0, 82.0), atMs = 1_060.0))
        assertEquals(TouchIntent.State.WAITING, touch.held(atMs = 1_140.0))
        assertEquals(TouchIntent.State.TAP, touch.lifted())
    }

    @Test
    fun sixPointsOrAHundredAndFiftyMillisecondsStartTheScrub() {
        val moved = Touch(TouchIntent(start = CGPoint(100.0, 80.0), startMs = 0.0))
        assertEquals(TouchIntent.State.WAITING, moved.moved(CGPoint(105.9, 80.0), atMs = 40.0))
        assertEquals(TouchIntent.State.SCRUB, moved.moved(CGPoint(106.0, 80.0), atMs = 50.0))
        // Once it scrubs, a lift is the end of a scrub, not a tap.
        assertEquals(TouchIntent.State.SCRUB, moved.lifted())

        val held = Touch(TouchIntent(start = CGPoint(100.0, 80.0), startMs = 0.0))
        assertEquals(TouchIntent.State.WAITING, held.held(atMs = 149.0))
        assertEquals(TouchIntent.State.SCRUB, held.held(atMs = 150.0))

        val two = Touch(TouchIntent(start = CGPoint(100.0, 80.0), startMs = 0.0))
        assertEquals(TouchIntent.State.SCRUB, two.moved(CGPoint(100.0, 80.0), atMs = 10.0, fingers = 2))
    }

    @Test
    fun theTouchesNearTheLeadingEdgeAreTheBackSwipes() {
        // The node chart sits 4 pt in, the price 16, the style scale 16.
        assertEquals(16.0, EdgeRule.inset(minX = 4.0))
        assertEquals(4.0, EdgeRule.inset(minX = 16.0))
        assertEquals(0.0, EdgeRule.inset(minX = 20.0))
        assertEquals(0.0, EdgeRule.inset(minX = 120.0))
        assertEquals(0.0, EdgeRule.inset(minX = Double.NaN))
    }

    @Test
    fun theRingScrubsAlongItAndTheScrollTakesUpAndDown() {
        val c = CGPoint(170.0, 170.0)
        val top = CGPoint(170.0, 20.0)
        val left = CGPoint(20.0, 170.0)
        val upperRight = CGPoint(276.0, 64.0)
        val scrub = RingIntent.Decision.SCRUB
        val pass = RingIntent.Decision.PASS
        // Too soon to tell.
        assertNull(RingIntent.decide(start = top, now = CGPoint(173.0, 21.0), centre = c, heldMs = 40.0))
        // Along the ring at the top: sideways.
        assertEquals(scrub, RingIntent.decide(start = top, now = CGPoint(180.0, 21.0), centre = c, heldMs = 40.0))
        // At the top, straight down is across the ring: the page's.
        assertEquals(pass, RingIntent.decide(start = top, now = CGPoint(171.0, 34.0), centre = c, heldMs = 40.0))
        // At the left, up or down runs along the ring but is a scroll.
        assertEquals(pass, RingIntent.decide(start = left, now = CGPoint(21.0, 150.0), centre = c, heldMs = 40.0))
        // Half way round, along the ring and as much sideways as down.
        assertEquals(scrub, RingIntent.decide(start = upperRight, now = CGPoint(284.0, 72.0), centre = c, heldMs = 40.0))
        // A finger that rests 0.1 s scrubs, wherever it goes next.
        assertEquals(scrub, RingIntent.decide(start = left, now = left, centre = c, heldMs = 100.0))
        assertEquals(scrub, RingIntent.decide(start = left, now = CGPoint(21.0, 150.0), centre = c, heldMs = 120.0))
    }

    // The live scale

    @Test
    fun a450WattBatteryFillsMostOfThePlot() {
        val series = build(steady { 440 + (it % 3) * 5.0 })
        assertEquals(YDomain(lower = 0.0, upper = 500.0), series.domain)
        assertFalse(series.atRest)
        val head = assertNotNull(series.head)
        // The reading spans at least half the plot, from zero at the foot.
        assertTrue(series.map.baseline - head.y >= liveSize.height / 2)
        // The old rule, on the node's 3 kW floor, kept it in the bottom sixth.
        val floored = LiveSeries.build(steady { 440 + (it % 3) * 5.0 }, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 1_000_000.0, size = liveSize, floor = 3_000.0)
        assertEquals(3_000.0, floored.domain.upper)
    }

    @Test
    fun oneSignKeepsZeroAtTheEdgeAndABlipAtRestOpensNoSecondSide() {
        val series = build(steady { if (it == 120) -6.0 else 2_400.0 })
        assertTrue(series.domain.lower == 0.0 && series.domain.upper == 3_000.0)
        val both = build(steady { if (it < 150) 1_200.0 else -800.0 })
        assertEquals(YDomain(lower = -1_000.0, upper = 1_500.0), both.domain)
    }

    @Test
    fun aSourceAtRestPutsZeroMidPlot() {
        val night = build(steady { 0.0 })
        assertTrue(night.atRest)
        assertEquals(YDomain(lower = -50.0, upper = 50.0), night.domain)
        assertTrue(abs(night.map.baseline - liveSize.height / 2) < 1e-9)
        // A battery that idles a few watts either way rests too.
        assertTrue(build(steady { (it % 7) * 6.0 - 18 }).atRest)
        // The rest scale is not held once the source moves; the scale grows
        // at once and holds while the data fills it.
        val woke = build(steady { if (it < 280) 0.0 else 900.0 }, previous = night.domain)
        assertTrue(!woke.atRest && woke.domain == YDomain(lower = 0.0, upper = 1_000.0))
        val held = build(steady { 700.0 }, previous = woke.domain)
        assertEquals(woke.domain, held.domain)
        // The trace without a rest keeps the node's floor: the watch's.
        val watch = LiveSeries.build(steady { 0.0 }, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = 1_000_000.0, size = liveSize, floor = 3_000.0)
        assertTrue(!watch.atRest && watch.domain == YDomain(lower = 0.0, upper = 3_000.0))
    }

    // Gutter and corner words

    @Test
    fun theGutterHoldsTheWidestLabelWhole() = Words.withLanguage(Language.EN) {
        // 0.4.3 gave 32 pt at 10 pt, and "20 kW" lost its W.
        val gutter = ChartGutter.trailing(ChartGutter.scaleLabels(YDomain(lower = -15_000.0, upper = 20_000.0)), size = 10.0)
        assertTrue(gutter >= ChartGutter.GAP + 5 * 6.18)
        assertTrue(gutter < 40)
        assertEquals(listOf("3 kW", "1 kW", "2 kW"), ChartGutter.scaleLabels(YDomain(lower = 0.0, upper = 3_000.0)))
        assertTrue(ChartGutter.trailing(listOf("1,5 kW"), size = 10.0) > ChartGutter.trailing(listOf("3 kW"), size = 10.0))
    }

    /**
     * Anders, 28 Oct 2026: "a few lines on the y-axis". Up to two round
     * rungs between the ends, never zero, never an end.
     */
    @Test
    fun aScaleIsMarkedAtUpToTwoRoundRungs() {
        assertEquals(listOf(2_500.0, 5_000.0), YDomain(lower = -2_000.0, upper = 7_500.0).rungs)
        assertEquals(listOf(1_000.0, 2_000.0), YDomain(lower = 0.0, upper = 3_000.0).rungs)
        assertEquals(listOf(500.0), YDomain(lower = 0.0, upper = 1_000.0).rungs)
        assertEquals(listOf(2_500.0, 5_000.0), YDomain(lower = 0.0, upper = 7_500.0).rungs)
        assertEquals(listOf(-10_000.0, 10_000.0), YDomain(lower = -15_000.0, upper = 20_000.0).rungs)
        assertEquals(listOf(-500.0, 500.0), YDomain(lower = -1_000.0, upper = 1_000.0).rungs)
        // −2.5 kW would sit on top of the −3 kW end.
        assertEquals(listOf(2_500.0), YDomain(lower = -3_000.0, upper = 5_000.0).rungs)
        assertTrue(YDomain(lower = 0.0, upper = 0.0).rungs.isEmpty())
        // Under 10 W a rung would round: 2.5 W would read "3 W".
        assertTrue(YDomain(lower = 0.0, upper = 7.5).rungs.isEmpty())
        assertEquals(listOf(5.0), YDomain(lower = 0.0, upper = 10.0).rungs)
        for (d in listOf(YDomain(lower = -2_000.0, upper = 7_500.0), YDomain(lower = 0.0, upper = 150.0), YDomain(lower = -300.0, upper = 20_000.0))) {
            assertTrue(d.rungs.size <= 2)
            assertTrue(d.rungs.all { it != 0.0 && it > d.lower && it < d.upper })
        }
    }

    @Test
    fun aDirectionWordStaysOffTheLine() {
        val map = YMap(YDomain(lower = -1_000.0, upper = 1_000.0), height = 200.0)
        // A grid that sells 950 W at the left runs through "↓ SELLING".
        val selling = (0 until 40).map { ChartReach(x = it * 9.0, low = if (it < 8) -950.0 else 100.0, high = if (it < 8) -950.0 else 100.0) }
        assertFalse(CornerWords.clear("↓ SELLING", size = 10.0, top = false, data = selling, map = map))
        assertTrue(CornerWords.clear("↑ BUYING", size = 10.0, top = true, data = selling, map = map))
        // The same dip further right leaves the word alone.
        val later = (0 until 40).map { ChartReach(x = it * 9.0, low = if (it > 20) -950.0 else 100.0, high = 100.0) }
        assertTrue(CornerWords.clear("↓ SELLING", size = 10.0, top = false, data = later, map = map))
    }

    // Today's ghost

    @Test
    fun todayAtSixShowsTheWholeDayInOnePicture() = Words.withLanguage(Language.EN) {
        val (from, to) = HistoryPicture.day(at(14, 12), clock = clock)
        val now = at(14, 6, 7)
        val measured = (0 until 73).map { ChartSample(startMs = from + it * 300_000.0, value = 300.0) }
        // The battery stores 09–15 at 2.5 kW and gives 17–21 at 3 kW; the
        // sun peaks at 4 kW, the home at 1.2 kW.
        val battery = quarters(from = at(14, 6), count = 72) { i -> if (i in 12 until 36) 2_500.0 else if (i in 44 until 60) -3_000.0 else 0.0 }
        val sun = hours(from = from, count = 24) { h -> max(0.0, 4_000 - abs(h - 12) * 700.0) }
        val picture = HistoryPicture.build(
            listOf(HistoryPicture.Input("battery", measured), HistoryPicture.Input("solar", emptyList())),
            ahead = mapOf(
                "battery" to TimelineReading.Ahead(AheadPicture.Kind.PLAN, battery),
                "solar" to TimelineReading.Ahead(AheadPicture.Kind.FORECAST, sun),
            ),
            fromMs = from, toMs = to, nowMs = now, size = size, floor = 3_000.0, clock = clock, words = words,
        )
        // One scale for the measured night and the planned day.
        assertTrue(picture.domain.upper >= 4_000 && picture.domain.lower <= -3_000)
        val plan = assertNotNull(picture.layers[0].ghost)
        assertTrue(plan.kind == AheadPicture.Kind.PLAN && plan.grid.stepMs == 900_000.0)
        assertTrue(plan.grid.fromMs == from && plan.grid.toMs == to)
        assertEquals(at(14, 6), plan.grid.firstMs)
        val at10 = assertNotNull(plan.grid.index(atMs = at(14, 10)))
        assertEquals(2_500.0, plan.values[at10])
        // On the chart's own x: 10:00 sits at 10/24 of the width.
        assertTrue(abs(plan.grid.x(atMs = at(14, 10), width = 240.0) - 100) < 1e-9)
        val forecast = assertNotNull(picture.layers[1].ghost)
        assertTrue(forecast.kind == AheadPicture.Kind.FORECAST && !forecast.line.isEmpty)
        // The finger still stops at the last measured slot: a plan is not a
        // reading.
        assertEquals(12, picture.limit)
        // No plan, no ghost; and 48 h, which ends at now, has none.
        val bare = HistoryPicture.build(listOf(HistoryPicture.Input("battery", measured)), fromMs = from, toMs = to, nowMs = now, size = size, clock = clock, words = words)
        assertNull(bare.layers[0].ghost)
        val twoDays = HistoryPicture.twoDays(now)
        val past = HistoryPicture.build(
            listOf(HistoryPicture.Input("battery", measured)),
            ahead = mapOf("battery" to TimelineReading.Ahead(AheadPicture.Kind.PLAN, battery.filter { it.endMs <= now })),
            fromMs = twoDays.first, toMs = twoDays.second, nowMs = now, size = size, clock = clock, words = words,
        )
        assertNull(past.layers[0].ghost)
    }

    // Ahead

    @Test
    fun anHourlyForecastBendsThroughItsHoursInsteadOfStepping() {
        val now = at(14, 10, 7)
        val sun = hours(from = at(14, 10), count = 12) { h -> 600 + h * 300.0 }
        val prices = quarters(from = at(14, 10), count = 48) { 50.0 }.map { AheadPicture.Price(startMs = it.startMs, endMs = it.endMs, minor = it.watts) }
        val picture = AheadPicture.build(
            kind = AheadPicture.Kind.FORECAST, slots = sun.map { AheadPicture.Slot(it.startMs, it.endMs, it.watts) }, prices = prices,
            nowMs = now, size = size, clock = clock,
        )
        // The grid is the prices' quarters; the line is the forecast's hours.
        assertEquals(900_000.0, picture.grid.stepMs)
        val points = picture.line.elements.count { it !is ChartPath.Element.Move }
        // One point at the left edge, then one per hour: 12 curves, not 47.
        assertEquals(12, points)
        assertEquals(12, picture.marks.size)
    }

    @Test
    fun theCarsScaleIsTheChargersMostWithOrWithoutAPlan() {
        val now = at(14, 10, 7)
        val night = listOf(AheadPicture.Slot(at(14, 18), at(14, 21), 11_000.0))
        val planned = AheadPicture.build(kind = AheadPicture.Kind.PLAN, slots = night, prices = emptyList(), nowMs = now, size = size, floor = 3_700.0, top = 11_000.0, clock = clock)
        val none = AheadPicture.build(kind = AheadPicture.Kind.PLAN, slots = emptyList(), prices = emptyList(), nowMs = now, size = size, floor = 3_700.0, top = 11_000.0, clock = clock)
        assertEquals(YDomain(lower = 0.0, upper = 11_000.0), planned.domain)
        assertEquals(planned.domain, none.domain)
        // Without a charger's most, the scale fits the plan as before.
        val fitted = AheadPicture.build(kind = AheadPicture.Kind.PLAN, slots = night, prices = emptyList(), nowMs = now, size = size, floor = 3_700.0, clock = clock)
        assertEquals(15_000.0, fitted.domain.upper)
    }

    // The price view's plan line

    @Test
    fun thePlanLineSaysWhenTheBatteryStoresAndGivesAndAtWhatPrice() = Words.withLanguage(Language.EN) {
        val from = at(14, 9)
        val slots = (0 until 96).map { i ->
            val p = if (i < 26) 58.0 + i else if (i >= 32 && i < 44) 150.0 + (i - 32) * 2 else 120.0
            PriceSlot(startMs = from + i * 900_000.0, durationMs = 900_000.0, spotMinor = p, totalMinor = p)
        }
        // Stores 09:15–15:30, gives 17:00–20:00.
        val battery = (1 until 26).map { PlanEntry.Slot(startMs = from + it * 900_000.0, durationMs = 900_000.0, batteryW = 2_500.0, reason = "") } +
            (32 until 44).map { PlanEntry.Slot(startMs = from + it * 900_000.0, durationMs = 900_000.0, batteryW = -3_000.0, reason = "") }
        val plan = PlanEntry(battery = battery, charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false)
        val chart = PriceChart.build(slots, currency = "SEK", nowMs = from, plan = plan, clock = clock)
        val unit = PriceUnits.unit("SEK").label.uppercase(Locale.ROOT)
        assertEquals(PriceWord.STORES.format("09:15–15:30", "59–83") + " · " + PriceWord.GIVES.format("17–20", "150–172") + " " + unit, chart.planLine)
        // Where both do not fit, the first part alone, never "…".
        assertEquals(PriceWord.STORES.format("09:15–15:30", "59–83") + " " + unit, chart.planLineShort)
        assertTrue(PriceChart.build(slots, currency = "SEK", nowMs = from, clock = clock).planLine.isEmpty())
        assertTrue(PriceChart.build(slots, currency = "SEK", nowMs = from, clock = clock).planLineShort.isEmpty())
        val idle = PlanEntry(battery = emptyList(), charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false)
        assertTrue(PriceChart.build(slots, currency = "SEK", nowMs = from, plan = idle, clock = clock).planLine.isEmpty())
    }
}
