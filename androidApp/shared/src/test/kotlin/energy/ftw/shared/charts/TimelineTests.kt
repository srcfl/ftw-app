package energy.ftw.shared.charts

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A node's one timeline: the window, what a finger reads in it and what
 * its past adds up to. Ported from FTWSharedTests/TimelineTests.swift.
 * Swift's `TimelineWindow(nowMs:)` is [TimelineWindow.around], and its
 * mutating `follow` and `returnToToday` give the next window here.
 */
class TimelineTests {
    companion object {
        const val NOW: Double = 1_800_000_000_000.0
        val stockholm: ZoneClock = ZoneClock.of(ZoneId.of("Europe/Stockholm"))
        val gmt: ZoneClock = ZoneClock.of(ZoneId.of("GMT"))

        fun local(day: Int, hour: Int, minute: Int = 0): Double =
            ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, stockholm.zone).toInstant().toEpochMilli().toDouble()

        val words = ReadoutWords(value = { it.toString() }, range = { a, b -> "$a–$b" }, none = "no data")
    }

    @Test
    fun aPanKeepsTheTimeUnderTheMovingFinger() {
        val original = TimelineWindow.around(NOW)
        val next = original.transformed(anchor = 0.25, destination = 0.75, magnification = 1.0, nowMs = NOW)
        assertEquals(original.time(0.25), next.time(0.75))
        assertFalse(next.followsNow)
    }

    @Test
    fun aPinchKeepsItsCentroidTimeWhileItMoves() {
        val original = TimelineWindow.around(NOW)
        val next = original.transformed(anchor = 0.3, destination = 0.6, magnification = 2.0, nowMs = NOW)
        assertEquals(original.spanMs / 2, next.spanMs)
        assertEquals(original.time(0.3), next.time(0.6))
    }

    @Test
    fun readingsAndLateHistoryAnswersCannotMoveAPannedWindow() {
        var window = TimelineWindow.around(NOW).transformed(anchor = 0.0, destination = 0.5, magnification = 1.0, nowMs = NOW)
        val held = window
        window = window.follow(nowMs = NOW + 120_000, clock = stockholm)
        assertEquals(held, window)
        window = window.returnToToday(nowMs = NOW + 120_000, clock = stockholm)
        assertTrue(window.isToday)
        assertEquals(TimelineWindow.today(nowMs = NOW + 120_000, clock = stockholm), window)
    }

    /**
     * A node opens on today, midnight to midnight on the household's clock,
     * holds through the day and rolls at midnight, into a 25-hour day when
     * the clock turns back.
     */
    @Test
    fun aNodeOpensOnTodayAndRollsAtMidnight() {
        val now = local(24, 15, 13)
        var window = TimelineWindow.today(nowMs = now, clock = stockholm)
        assertEquals(local(24, 0), window.fromMs)
        assertEquals(local(25, 0), window.toMs)
        assertTrue(window.isToday && window.followsNow)
        val held = window
        window = window.follow(nowMs = local(24, 23, 59), clock = stockholm)
        assertEquals(held, window)
        window = window.follow(nowMs = local(25, 0, 1), clock = stockholm)
        assertEquals(local(25, 0), window.fromMs)
        assertEquals(local(26, 0), window.toMs)
        assertEquals(25 * 3_600_000.0, window.spanMs)
        assertTrue(window.isToday)
    }

    /**
     * In the first hour of the 25-hour day the clock turns back, a gesture
     * that moves nothing leaves today as it is: its end is in reach.
     */
    @Test
    fun theLongDayIsInReachFromItsFirstHour() {
        val now = local(25, 0, 30)
        val today = TimelineWindow.today(nowMs = now, clock = stockholm)
        assertEquals(25 * 3_600_000.0, today.spanMs)
        val still = today.transformed(anchor = 0.5, destination = 0.5, magnification = 1.0, nowMs = now)
        assertEquals(today, still)
        assertTrue(still.isToday)
    }

    /**
     * Pinched in on now, the window follows now, so it is live; dragged to
     * yesterday it holds still. A gesture that moves nothing keeps today.
     */
    @Test
    fun aWindowWithNowInItFollowsAndYesterdayHoldsStill() {
        val now = local(24, 15)
        val today = TimelineWindow.today(nowMs = now, clock = stockholm)
        val f = (now - today.fromMs) / today.spanMs
        var live = today.transformed(anchor = f, destination = f, magnification = 24.0, nowMs = now)
        assertFalse(live.isToday)
        assertTrue(abs(live.spanMs - 3_600_000) < 1)
        assertNotNull(live.nowFraction)
        val from = live.fromMs
        live = live.follow(nowMs = now + 60_000, clock = stockholm)
        assertTrue(abs(live.fromMs - (from + 60_000)) < 1)
        var yesterday = today.transformed(anchor = 0.0, destination = 1.0, magnification = 1.0, nowMs = now)
        assertEquals(local(23, 0), yesterday.fromMs)
        assertFalse(yesterday.followsNow)
        val held = yesterday
        yesterday = yesterday.follow(nowMs = now + 60_000, clock = stockholm)
        assertEquals(held, yesterday)
        assertTrue(today.transformed(anchor = 0.3, destination = 0.3, magnification = 1.0, nowMs = now).isToday)
    }

    @Test
    fun theAvailablePastAndZoomAreBounded() {
        val initial = TimelineWindow.around(NOW)
        val oldest = initial.transformed(anchor = 0.0, destination = 1_000.0, magnification = 0.0001, nowMs = NOW)
        assertEquals(NOW - TimelineWindow.HISTORY_MS, oldest.fromMs)
        assertEquals(TimelineWindow.MAXIMUM_SPAN_MS, oldest.spanMs)
        val closest = initial.transformed(anchor = 0.5, destination = 0.5, magnification = 1_000.0, nowMs = NOW)
        assertEquals(TimelineWindow.MINIMUM_SPAN_MS, closest.spanMs)
        val future = initial.transformed(anchor = 0.0, destination = -1_000.0, magnification = 1.0, nowMs = NOW)
        assertEquals(NOW + TimelineWindow.AHEAD_MS, future.toMs)
        assertFalse(future.followsNow)
        assertEquals(initial, initial.transformed(anchor = Double.NaN, destination = 0.0, magnification = 1.0, nowMs = NOW))
    }

    @Test
    fun elapsedTimeAndTheFingerStayCorrectAcrossBothClockChanges() {
        val zone = ZoneId.of("Europe/Stockholm")
        for (parts in listOf(ZonedDateTime.of(2026, 3, 29, 4, 0, 0, 0, zone), ZonedDateTime.of(2026, 10, 25, 4, 0, 0, 0, zone))) {
            val now = parts.toInstant().toEpochMilli().toDouble()
            val window = TimelineWindow.around(now, spanMs = 6 * 3_600_000.0)
            val zoomed = window.transformed(anchor = 0.4, destination = 0.6, magnification = 2.0, nowMs = now)
            assertEquals(window.time(0.4), zoomed.time(0.6))
            assertEquals(3 * 3_600_000.0, zoomed.spanMs)
        }
    }

    @Test
    fun aSourceObservationWinsWithoutRewritingTheStoredMean() {
        val history = listOf(ChartSample(startMs = 0.0, value = 1_000.0))
        val observation = LiveSample(t = 210_000.0, v = 4_000.0)
        assertEquals(
            TimelineReading.Observation(atMs = 210_000.0, watts = 4_000.0, seen = true),
            TimelineReading.at(210_100.0, history = history, observations = listOf(observation), gapMs = 3_500.0, nowMs = 240_000.0),
        )
        assertEquals(listOf(ChartSample(startMs = 0.0, value = 1_000.0)), history)
        assertEquals(
            TimelineReading.Mean(startMs = 0.0, endMs = 300_000.0, watts = 1_000.0),
            TimelineReading.at(30_000.0, history = history, observations = listOf(observation), gapMs = 3_500.0, nowMs = 300_000.0),
        )
    }

    @Test
    fun aConfirmedHoleIsNeitherZeroNorAnInterpolatedReading() {
        val history = listOf(ChartSample(startMs = 0.0, value = null), ChartSample(startMs = 300_000.0, value = 0.0))
        val observations = listOf(LiveSample(t = 20_000.0, v = 1_000.0), LiveSample(t = 40_000.0, v = 3_000.0))
        assertEquals(TimelineReading.Missing, TimelineReading.at(30_000.0, history = history, observations = observations, gapMs = 3_500.0, nowMs = 600_000.0))
        assertEquals(
            TimelineReading.Mean(startMs = 300_000.0, endMs = 600_000.0, watts = 0.0),
            TimelineReading.at(310_000.0, history = history, observations = emptyList(), gapMs = 3_500.0, nowMs = 600_000.0),
        )
        assertEquals(
            TimelineReading.Fetching,
            TimelineReading.at(30_000.0, history = listOf(ChartSample(startMs = 0.0, value = null, fetching = true)), observations = emptyList(), gapMs = 3_500.0, nowMs = 600_000.0),
        )
    }

    @Test
    fun restoredPointsStaySavedAndFuturePointsAreNeverReadAsLive() {
        val observations = listOf(LiveSample(t = 20_000.0, v = 1_000.0, seen = false), LiveSample(t = 40_000.0, v = 3_000.0))
        assertEquals(
            TimelineReading.Observation(atMs = 20_000.0, watts = 1_000.0, seen = false),
            TimelineReading.at(20_000.0, history = emptyList(), observations = observations, gapMs = 3_500.0, nowMs = 30_000.0),
        )
        assertEquals(TimelineReading.Missing, TimelineReading.at(40_000.0, history = emptyList(), observations = observations, gapMs = 3_500.0, nowMs = 30_000.0))
    }

    @Test
    fun theFutureIsExplicitAndCannotReplaceTheMeasuredPast() {
        val marks = listOf(AheadPicture.Mark(startMs = 0.0, endMs = 3_600_000.0, watts = 5_000.0))
        val history = listOf(ChartSample(startMs = 0.0, value = 1_000.0))
        val forecast = TimelineReading.Ahead(AheadPicture.Kind.FORECAST, marks)
        val plan = TimelineReading.Ahead(AheadPicture.Kind.PLAN, marks)
        assertEquals(
            TimelineReading.Mean(startMs = 0.0, endMs = 300_000.0, watts = 1_000.0),
            TimelineReading.at(150_000.0, history = history, observations = emptyList(), gapMs = 3_500.0, nowMs = 300_000.0, ahead = forecast),
        )
        assertEquals(
            TimelineReading.Forecast(startMs = 300_000.0, endMs = 3_600_000.0, watts = 5_000.0),
            TimelineReading.at(400_000.0, history = history, observations = emptyList(), gapMs = 3_500.0, nowMs = 300_000.0, ahead = forecast),
        )
        assertEquals(
            TimelineReading.Plan(startMs = 300_000.0, endMs = 3_600_000.0, watts = 5_000.0),
            TimelineReading.at(400_000.0, history = history, observations = emptyList(), gapMs = 3_500.0, nowMs = 300_000.0, ahead = plan),
        )
    }

    @Test
    fun livePeaksFitWithoutChangingTheHistorysValuesOrEnergy() {
        val history = listOf(ChartSample(startMs = 0.0, value = 1_000.0), ChartSample(startMs = 300_000.0, value = 2_000.0))
        val a = HistoryPicture.build(listOf(HistoryPicture.Input("home", history)), fromMs = 0.0, toMs = 600_000.0, nowMs = 600_000.0, size = CGSize(350.0, 200.0), clock = gmt, words = words)
        val b = HistoryPicture.build(
            listOf(HistoryPicture.Input("home", history)), fromMs = 0.0, toMs = 600_000.0, nowMs = 600_000.0, size = CGSize(350.0, 200.0), clock = gmt,
            observationExtent = 0.0..8_000.0, words = words,
        )
        assertTrue(b.domain.upper >= 8_000)
        assertEquals(a.layers[0].series.readouts.inWh, b.layers[0].series.readouts.inWh)
        assertEquals(a.layers[0].series.buckets.map { it.mean }, b.layers[0].series.buckets.map { it.mean })
    }

    @Test
    fun anHourlyLedgerMeanIsNotTwelveFiveMinuteObservations() {
        val picture = HistoryPicture.build(
            listOf(HistoryPicture.Input("car", listOf(ChartSample(startMs = 0.0, value = 3_000.0)))), fromMs = 0.0, toMs = 3_600_000.0, nowMs = 3_600_000.0,
            size = CGSize(350.0, 200.0), clock = gmt, sampleSteps = mapOf("car" to 3_600_000.0), words = words,
        )
        assertEquals(3_600_000.0, picture.grid.stepMs)
        assertEquals(1, picture.layers[0].series.buckets.size)
        assertEquals(1, picture.layers[0].series.buckets[0].count)
        assertEquals(3_000.0, picture.layers[0].series.readouts.inWh.last())
    }

    @Test
    fun onePointDoesNotHideHistoryAndSourceSilencesStayUncovered() {
        fun series(points: List<LiveSample>): LiveSeries =
            LiveSeries.build(points, sourceGapMs = 3_500.0, periodMs = 1_000.0, windowMs = 300_000.0, nowMs = 300_000.0, size = CGSize(350.0, 200.0))
        assertTrue(series(listOf(LiveSample(t = 100_000.0, v = 2_000.0))).observedRanges.isEmpty())
        val runs = series(listOf(LiveSample(100_000.0, 2_000.0), LiveSample(101_000.0, 2_100.0), LiveSample(200_000.0, 1_000.0), LiveSample(201_000.0, 900.0)))
        assertEquals(listOf(100_000.0..101_000.0, 200_000.0..201_000.0), runs.observedRanges)
    }

    @Test
    fun visibleEnergyClipsThePastAndNeverIncludesFutureOrLiveTwice() {
        val samples = listOf(ChartSample(startMs = 0.0, value = 1_200.0), ChartSample(startMs = 300_000.0, value = null), ChartSample(startMs = 600_000.0, value = 9_000.0))
        val energy = TimelineEnergy.recorded(samples, fromMs = 150_000.0, toMs = 900_000.0, nowMs = 600_000.0)
        assertEquals(50.0, energy.inWh)
        assertEquals(150_000.0, energy.knownMs)
        assertEquals(300_000.0, energy.missingMs)
        assertTrue(energy.prorated)
        val future = TimelineEnergy.recorded(samples, fromMs = 600_000.0, toMs = 900_000.0, nowMs = 600_000.0)
        assertTrue(future.inWh == 0.0 && future.knownMs == 0.0 && future.missingMs == 0.0)
    }

    @Test
    fun allMissingIsUnknownButARecordedZeroIsKnown() {
        val absent = TimelineEnergy.recorded(listOf(ChartSample(startMs = 0.0, value = null)), fromMs = 0.0, toMs = 300_000.0, nowMs = 300_000.0)
        assertTrue(absent.knownMs == 0.0 && absent.missingMs == 300_000.0)
        val pending = TimelineEnergy.recorded(listOf(ChartSample(startMs = 0.0, value = null, fetching = true)), fromMs = 0.0, toMs = 300_000.0, nowMs = 300_000.0)
        assertTrue(pending.knownMs == 0.0 && pending.missingMs == 0.0 && pending.fetchingMs == 300_000.0)
        val zero = TimelineEnergy.recorded(listOf(ChartSample(startMs = 0.0, value = 0.0)), fromMs = 0.0, toMs = 300_000.0, nowMs = 300_000.0)
        assertTrue(zero.inWh == 0.0 && zero.knownMs == 300_000.0 && zero.missingMs == 0.0)
    }

    @Test
    fun anOpenBucketsSmallMeanDoesNotPretendTheLiveLoadFellToZero() {
        // Energy recorded during the first second, divided by the whole
        // five-minute bucket, can round near zero while power is 3 kW.
        val partial = listOf(ChartSample(startMs = 300_000.0, value = 10.0))
        assertEquals(TimelineReading.Fetching, TimelineReading.at(300_500.0, history = partial, observations = emptyList(), gapMs = 3_500.0, nowMs = 301_000.0))
        assertEquals(
            TimelineReading.Observation(atMs = 300_500.0, watts = 3_000.0, seen = true),
            TimelineReading.at(300_500.0, history = partial, observations = listOf(LiveSample(t = 300_500.0, v = 3_000.0)), gapMs = 3_500.0, nowMs = 301_000.0),
        )
        val energy = TimelineEnergy.recorded(partial, fromMs = 300_000.0, toMs = 600_000.0, nowMs = 301_000.0)
        assertTrue(energy.knownMs == 0.0 && energy.inWh == 0.0 && energy.fetchingMs == 1_000.0 && energy.missingMs == 0.0)
        assertEquals(
            TimelineReading.Mean(startMs = 300_000.0, endMs = 600_000.0, watts = 10.0),
            TimelineReading.at(300_500.0, history = partial, observations = emptyList(), gapMs = 3_500.0, nowMs = 600_000.0),
        )
    }

    @Test
    fun aShortFutureViewportKeepsItsHourlyForecastAndClipsItAtNow() {
        val domain = YDomain(lower = 0.0, upper = 4_000.0)
        val marks = listOf(AheadPicture.Mark(startMs = 0.0, endMs = 3_600_000.0, watts = 2_000.0))
        val path = AheadPicture.forecastLine(marks, fromMs = 1_800_000.0, toMs = 2_400_000.0, domain = domain, size = CGSize(300.0, 100.0), intervalMeans = true, notBeforeMs = 2_100_000.0)
        assertEquals(listOf(ChartPath.Element.Move(CGPoint(150.0, 50.0)), ChartPath.Element.Line(CGPoint(300.0, 50.0))), path.elements)
        val beforeNow = AheadPicture.forecastLine(marks, fromMs = 1_800_000.0, toMs = 2_000_000.0, domain = domain, size = CGSize(300.0, 100.0), intervalMeans = true, notBeforeMs = 2_100_000.0)
        assertTrue(beforeNow.isEmpty)
    }

    /**
     * An hourly forecast is one stepped line: each hour at its own mean,
     * joined where the hours meet, and broken where the forecast is.
     */
    @Test
    fun anHourlyForecastIsOneSteppedLine() {
        val domain = YDomain(lower = 0.0, upper = 4_000.0)
        val marks = listOf(
            AheadPicture.Mark(startMs = 0.0, endMs = 3_600_000.0, watts = 2_000.0),
            AheadPicture.Mark(startMs = 3_600_000.0, endMs = 7_200_000.0, watts = 1_000.0),
            AheadPicture.Mark(startMs = 10_800_000.0, endMs = 14_400_000.0, watts = 3_000.0),
        )
        val path = AheadPicture.forecastLine(marks, fromMs = 0.0, toMs = 14_400_000.0, domain = domain, size = CGSize(400.0, 100.0), intervalMeans = true)
        assertEquals(
            listOf(
                ChartPath.Element.Move(CGPoint(0.0, 50.0)), ChartPath.Element.Line(CGPoint(100.0, 50.0)),
                ChartPath.Element.Line(CGPoint(100.0, 75.0)), ChartPath.Element.Line(CGPoint(200.0, 75.0)),
                ChartPath.Element.Move(CGPoint(300.0, 25.0)), ChartPath.Element.Line(CGPoint(400.0, 25.0)),
            ),
            path.elements,
        )
    }

    @Test
    fun aFutureWindowScalesOnlyItsVisiblePlan() {
        val marks = listOf(
            AheadPicture.Mark(startMs = 0.0, endMs = 3_600_000.0, watts = 20_000.0),
            AheadPicture.Mark(startMs = 3_600_000.0, endMs = 7_200_000.0, watts = 1_000.0),
        )
        val picture = HistoryPicture.build(
            listOf(HistoryPicture.Input("home", emptyList())), ahead = mapOf("home" to TimelineReading.Ahead(AheadPicture.Kind.PLAN, marks)),
            fromMs = 3_600_000.0, toMs = 7_200_000.0, nowMs = 0.0, size = CGSize(300.0, 100.0),
            clock = ZoneClock.of(ZoneId.of("UTC")), words = ReadoutWords(value = { "$it" }, range = { a, b -> "$a–$b" }, none = "none"),
        )
        assertTrue(picture.domain.upper < 20_000)
        assertTrue(picture.domain.upper >= 1_000)
    }

    /**
     * Fifteen minutes at five readings a second on a whole day: the bins
     * keep the trace's shape, its first reading and its head, and leave a
     * short window's readings as they were.
     */
    @Test
    fun aLongWindowBinsTheLiveTraceAndKeepsItsShape() {
        val now = NOW
        val run = (0 until 4_500).map { i ->
            val t = now - 900_000 + i * 200.0
            LiveSample(t = t, v = 2_000 + 1_500 * sin(i / 400.0), seen = i > 100)
        }
        val sigmaMs = 660_000.0
        val bins = LiveSeries.binned(run, widthMs = sigmaMs / 4, periodMs = 200.0)
        assertTrue(bins.samples.size < 20)
        assertTrue(bins.samples.first() == run.first() && bins.samples.last() == run.last())
        assertFalse(bins.samples[1].seen)
        assertEquals(run.size.toDouble(), bins.weights?.fold(0.0) { a, w -> a + w })
        val raw = LiveSeries.smoothed(run, sigmaMs = sigmaMs)
        val fast = LiveSeries.smoothed(bins.samples, sigmaMs = sigmaMs, weights = bins.weights)
        // The smoothed curves agree where both have a point.
        for (p in fast.drop(1).dropLast(1)) {
            val i = raw.indexOfFirst { it.t >= p.t }.let { if (it < 0) raw.size - 1 else it }
            assertTrue(abs(raw[i].v - p.v) < 60, "at ${p.t - now}")
        }
        val short = LiveSeries.binned(run.take(300), widthMs = 300.0, periodMs = 200.0)
        assertTrue(short.samples == run.take(300) && short.weights == null)
    }

    /**
     * On the plan's lanes a sideways move or a rest scrubs, a move up or
     * down scrolls the page, and a touch too short to tell waits.
     */
    @Test
    fun aFingerOnTheLanesScrubsSidewaysAndScrollsUpAndDown() {
        val at = CGPoint(100.0, 100.0)
        assertNull(LaneIntent.decide(start = at, now = CGPoint(103.0, 101.0), heldMs = 30.0))
        assertEquals(RingIntent.Decision.SCRUB, LaneIntent.decide(start = at, now = CGPoint(112.0, 104.0), heldMs = 30.0))
        assertEquals(RingIntent.Decision.PASS, LaneIntent.decide(start = at, now = CGPoint(102.0, 120.0), heldMs = 30.0))
        assertEquals(RingIntent.Decision.SCRUB, LaneIntent.decide(start = at, now = at, heldMs = RingIntent.HOLD_MS))
        // A swipe up whose first event comes after a stall still scrolls.
        assertEquals(RingIntent.Decision.PASS, LaneIntent.decide(start = at, now = CGPoint(101.0, 40.0), heldMs = 400.0))
    }
}
