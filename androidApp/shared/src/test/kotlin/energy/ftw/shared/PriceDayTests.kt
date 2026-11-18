package energy.ftw.shared

import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.PriceScale
import energy.ftw.shared.charts.PriceWord
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.TouchIntent
import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * History's price row, the window a day's prices are drawn in, and the
 * finger that moves a chart through time. In English unless a test says
 * otherwise. Ported from FTWSharedTests/PriceDayTests.swift.
 */
class PriceDayTests {
    companion object {
        val stockholm: ZoneClock = ZoneClock.of(ZoneId.of("Europe/Stockholm"))

        fun local(day: Int, hour: Int, minute: Int = 0): Double =
            ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, stockholm.zone).toInstant().toEpochMilli().toDouble()

        /**
         * Quarter hours across one day, as the Nordic market has priced
         * since October 2025. [total] is what the household pays.
         */
        fun quarters(day: Int, hours: IntRange = 0 until 24, total: (Int) -> Double): List<PriceSlot> = hours.flatMap { hour ->
            (0 until 4).map { q ->
                PriceSlot(startMs = local(day, hour) + q * 900_000.0, durationMs = 900_000.0, spotMinor = total(hour) * 0.6, totalMinor = total(hour))
            }
        }

        fun day(slots: List<PriceSlot>, day: Int = 20): PriceDay =
            PriceDay.make(slots, fromMs = local(day, 0), toMs = local(day + 1, 0), currency = "SEK", clock = stockholm)
    }

    @Test
    fun aWholeDayAveragesByHowLongEachPriceHeld() = Words.withLanguage(Words.Language.EN) {
        // 50 öre until 06, 150 after it: a quarter of the day cheap.
        val d = day(quarters(20) { if (it < 6) 50.0 else 150.0 })
        assertTrue(d.known)
        assertEquals(125.0, d.meanMinor)
        assertEquals(50.0, d.lowMinor)
        assertEquals(local(20, 0), d.lowAtMs)
        assertEquals(150.0, d.highMinor)
        assertEquals(1.0, d.covered)
        assertNull(d.note)
        assertEquals(96, d.bars.size)
        // The whole day, midnight to midnight, each quarter a 96th of it.
        assertTrue(abs(d.bars[0].at) < 1e-9)
        assertTrue(abs(d.bars[0].width - 1.0 / 96) < 1e-9)
        assertTrue(abs((d.bars.last().at + d.bars.last().width) - 1) < 1e-9)
        // Ink by the day's own thirds: 50 is cheap, 150 dear.
        assertEquals(PriceChart.Third.CHEAP, d.bars[0].third)
        assertEquals(PriceChart.Third.DEAR, d.bars.last().third)
    }

    /**
     * The Swedish of every price word is checked with the word tables; the
     * figures here take the running language's decimal mark. Swift reads
     * `Price.strings` from its bundle; here its twin is `PriceWord.sv`.
     */
    @Test
    fun theWordsGiveTheAverageAndTheCheapestSlotWithItsTime() = Words.withLanguage(Words.Language.EN) {
        val d = day(quarters(20) { if (it == 3) 11.0 else 100.0 })
        assertEquals("Average ${Words.decimal("96.3")} öre · lowest ${Words.decimal("11.0")} at 03:00", d.line)
        assertEquals("Snitt %@ · lägst %@ kl %@", PriceWord.sv["Average %@ · lowest %@ at %@"])
        assertEquals("%@ utan pris", PriceWord.sv["%@ with no price"])
    }

    /**
     * A day the box only partly fetched. The hours it has no price for
     * weigh nothing in the average, draw no bar, and are said in words — a
     * hole is never a day that cost nothing.
     */
    @Test
    fun holesAreHolesAndNeverZero() = Words.withLanguage(Words.Language.EN) {
        val d = day(quarters(20, hours = 0 until 6) { 40.0 } + quarters(20, hours = 12 until 24) { 100.0 })
        assertEquals(80.0, d.meanMinor)
        assertEquals(72, d.bars.size)
        // Nothing is drawn between 06:00 and 12:00.
        assertFalse(d.bars.any { it.at > 6.0 / 24 && it.at < 11.9 / 24 })
        assertTrue(abs(d.covered - 0.75) < 1e-9)
        assertEquals("6 h with no price", d.note)
    }

    @Test
    fun aDayTheBoxHasNoPriceForSaysSo() = Words.withLanguage(Words.Language.EN) {
        val d = day(emptyList())
        assertFalse(d.known)
        assertNull(d.meanMinor)
        assertTrue(d.bars.isEmpty())
        assertEquals("No prices for this day", d.line)
        assertNull(d.note)
        assertEquals(0.0, d.covered)
        // Before the box has said anything the row holds this shape, and
        // the view redacts it.
        assertEquals("Average 0 öre · lowest 0 at 00:00", PriceDay.shape(currency = "SEK"))
    }

    @Test
    fun aSlotAcrossMidnightWeighsOnlyThePartInsideTheDay() = Words.withLanguage(Words.Language.EN) {
        // One hour slot from 23:30 the day before, and one from 23:30 this
        // day: each gives the day half an hour.
        val slots = listOf(
            PriceSlot(startMs = local(19, 23, 30), durationMs = 3_600_000.0, spotMinor = 0.0, totalMinor = 0.0),
            PriceSlot(startMs = local(20, 0, 30), durationMs = 23 * 3_600_000.0, spotMinor = 60.0, totalMinor = 100.0),
            PriceSlot(startMs = local(20, 23, 30), durationMs = 3_600_000.0, spotMinor = 120.0, totalMinor = 200.0),
        )
        val d = day(slots)
        // 0.5 h at 0, 23 h at 100, 0.5 h at 200: the ends cancel.
        assertEquals(100.0, d.meanMinor)
        assertEquals(1.0, d.covered)
        assertTrue(abs(d.bars[0].width - 0.5 / 24) < 1e-9)
        assertTrue(abs((d.bars.last().at + d.bars.last().width) - 1) < 1e-9)
    }

    /**
     * The figures carry no minus sign, as nothing in the app does, so the
     * words beside them say the market went below zero. Without that,
     * "lowest 13,0" reads as a cost — and the row hands the same string to
     * a screen reader.
     */
    @Test
    fun belowZeroIsSaidInWordsBesideTheUnsignedFigures() = Words.withLanguage(Words.Language.EN) {
        val d = day(quarters(20) { if (it == 2) -13.0 else 90.0 })
        assertEquals(-13.0, d.lowMinor)
        assertEquals(PriceChart.Third.CHEAP, d.bars.firstOrNull { it.minor < 0 }?.third)
        assertEquals("Average ${Words.decimal("85.7")} öre · lowest ${Words.decimal("13.0")} at 02:00", d.line)
        assertEquals("Below zero: you are paid to use power", d.note)

        // A whole day below zero says it too, from the average alone.
        val paid = day(quarters(20) { -4.0 })
        assertEquals("Below zero: you are paid to use power", paid.note)
        // A day that never went below zero says nothing.
        assertNull(day(quarters(20) { 90.0 }).note)
        // Both at once, in one line.
        val both = day(quarters(20, hours = 0 until 12) { if (it == 2) -13.0 else 90.0 })
        assertEquals("Below zero: you are paid to use power · 12 h with no price", both.note)
    }

    // The window a day is drawn in

    @Test
    fun aDayBehindTodayIsItsOwnWindowAndDoesNotFollowNow() {
        val now = local(20, 14, 32)
        var yesterday = TimelineWindow.day(ofMs = local(19, 9), nowMs = now, clock = stockholm)
        assertEquals(local(19, 0), yesterday.fromMs)
        assertEquals(local(20, 0), yesterday.toMs)
        assertFalse(yesterday.isToday)
        assertFalse(yesterday.followsNow)
        val held = yesterday
        yesterday = yesterday.follow(nowMs = now + 3_600_000, clock = stockholm)
        assertEquals(held, yesterday)
        // The day now is in is today's window, which rolls at midnight.
        val today = TimelineWindow.day(ofMs = now, nowMs = now, clock = stockholm)
        assertEquals(TimelineWindow.today(nowMs = now, clock = stockholm), today)
        assertTrue(today.isToday)
    }

    /**
     * The window the price chart already draws, as one a finger can move: a
     * chart that opened at the slot now is in does not jump when the move
     * begins.
     */
    @Test
    fun aDrawnWindowBecomesOneThatCanBeMoved() {
        val now = local(20, 14, 32)
        val drawn = TimelineWindow.drawn(fromMs = local(20, 14, 30), toMs = local(21, 14, 30), nowMs = now)
        assertEquals(local(20, 14, 30), drawn.fromMs)
        assertEquals(24 * 3_600_000.0, drawn.spanMs)
        assertTrue(drawn.followsNow)
        // Dragged a quarter of the width to the right: six hours earlier,
        // and the time under the finger goes with it. Now is still in the
        // window, so it keeps following now.
        val moved = drawn.transformed(anchor = 0.25, destination = 0.5, magnification = 1.0, nowMs = now)
        assertEquals(drawn.time(0.25), moved.time(0.5))
        assertTrue(moved.followsNow)
        // A whole width back leaves now behind, and the window holds still.
        val back = drawn.transformed(anchor = 0.0, destination = 1.0, magnification = 1.0, nowMs = now)
        assertEquals(drawn.fromMs, back.toMs)
        assertFalse(back.followsNow)
        // Never past the two days the box is asked for.
        val far = drawn.transformed(anchor = 1.0, destination = 0.0, magnification = 1.0, nowMs = now)
        assertEquals(now + TimelineWindow.AHEAD_MS - drawn.spanMs, far.fromMs)
        val farBack = drawn.transformed(anchor = 0.0, destination = 10.0, magnification = 1.0, nowMs = now)
        assertEquals(now - TimelineWindow.HISTORY_MS, farBack.fromMs)
    }

    // A finger that moves a chart rather than reading it

    @Test
    fun aMoveBeforeTheHoldMovesAChartThatCanBeMoved() {
        var pan = TouchIntent(start = CGPoint(100.0, 50.0), startMs = 0.0, pans = true)
        pan = pan.moved(CGPoint(93.0, 51.0), atMs = 40.0)
        assertEquals(TouchIntent.State.PAN, pan.state)
        // Once it has decided it keeps the decision: a finger that runs on
        // and rests never starts reading mid-move.
        pan = pan.moved(CGPoint(40.0, 51.0), atMs = 400.0)
        assertEquals(TouchIntent.State.PAN, pan.state)
        assertEquals(TouchIntent.State.PAN, pan.lifted().state)
    }

    @Test
    fun aChartThatCannotBeMovedStillReadsOnTheMove() {
        val read = TouchIntent(start = CGPoint(100.0, 50.0), startMs = 0.0)
        assertEquals(TouchIntent.State.SCRUB, read.moved(CGPoint(93.0, 51.0), atMs = 40.0).state)
    }

    @Test
    fun aFingerThatRestsReadsAndASecondFingerReadsAtOnce() {
        var held = TouchIntent(start = CGPoint(100.0, 50.0), startMs = 0.0, pans = true)
        held = held.held(atMs = TouchIntent.HOLD_MS)
        assertEquals(TouchIntent.State.SCRUB, held.state)
        assertEquals(TouchIntent.State.SCRUB, held.moved(CGPoint(40.0, 50.0), atMs = 400.0).state)

        val span = TouchIntent(start = CGPoint(100.0, 50.0), startMs = 0.0, pans = true)
        assertEquals(TouchIntent.State.SCRUB, span.moved(CGPoint(120.0, 50.0), atMs = 20.0, fingers = 2).state)

        // A touch that lifts without moving is still a tap.
        val tap = TouchIntent(start = CGPoint(100.0, 50.0), startMs = 0.0, pans = true)
        assertEquals(TouchIntent.State.TAP, tap.lifted().state)
    }

    // The chart of a day behind now

    @Test
    fun aWindowBehindNowDrawsItsOwnDayWithNoNowAndNothingPending() = Words.withLanguage(Words.Language.EN) {
        val now = local(20, 14, 32)
        val chart = PriceChart.build(
            quarters(19) { if (it < 6) 50.0 else 150.0 },
            currency = "SEK", nowMs = now, fromMs = local(19, 0), spanMs = 24 * 3_600_000.0, clock = stockholm,
        )
        assertEquals(local(19, 0), chart.grid.fromMs)
        assertEquals(local(20, 0), chart.grid.toMs)
        assertEquals(96, chart.grid.count)
        assertNull(chart.nowIndex)
        // Nothing is waiting for tomorrow's rates in a day that is over.
        assertNull(chart.pending)
        assertTrue(chart.pendingText.isEmpty())
        assertEquals("125", chart.meanText)
        // The hour labels are there: a window with no now has no label to
        // keep clear of.
        assertEquals(listOf("06", "12", "18"), chart.hours.map { it.label })
        assertEquals("CHEAPEST 00:00–02:00 · ${Words.decimal("50.0")} ÖRE", chart.cheapestText)
    }

    /**
     * A day the box has only part of: the slots it has no price for stay
     * null, and nothing claims the market said zero.
     */
    @Test
    fun aPastDayWithAHoleKeepsTheHoleAndIsNotPending() = Words.withLanguage(Words.Language.EN) {
        val now = local(20, 14, 32)
        val chart = PriceChart.build(
            quarters(19, hours = 0 until 12) { 80.0 },
            currency = "SEK", nowMs = now, fromMs = local(19, 0), spanMs = 24 * 3_600_000.0, clock = stockholm,
        )
        assertEquals(80.0, chart.minor[0])
        assertNull(chart.minor[48])
        assertNull(chart.minor[95])
        assertNull(chart.pending)
        assertEquals("—", chart.figure[48])
        assertEquals(Words.decimal("80.0"), chart.meanText)
    }

    /**
     * Nothing about the window ahead moved: the chart still starts at the
     * slot now is in when no window is given.
     */
    @Test
    fun withNoWindowTheChartStillOpensAtTheSlotNowIsIn() = Words.withLanguage(Words.Language.EN) {
        val now = local(20, 14, 32)
        val chart = PriceChart.build(quarters(20) { 90.0 } + quarters(21) { 110.0 }, currency = "SEK", nowMs = now, clock = stockholm)
        assertEquals(local(20, 14, 30), chart.grid.fromMs)
        assertEquals(0, chart.nowIndex)
        assertEquals(96, chart.grid.count)
    }
}

/**
 * The price view's y axis: three to five round prices from zero to the
 * round top, four when they can be (xorath, 11 Nov 2026). The second suite
 * of PriceDayTests.swift.
 */
class PriceScaleTicksTests {
    @Test
    fun roundStepsUnderEachTop() = Words.withLanguage(Words.Language.EN) {
        fun ticks(hi: Double): List<Double> = PriceScale(listOf(hi), currency = "SEK").ticks
        assertEquals(listOf(25.0, 50.0, 75.0, 100.0), ticks(95.0))
        assertEquals(listOf(50.0, 100.0, 150.0), ticks(140.0))
        assertEquals(listOf(50.0, 100.0, 150.0, 200.0), ticks(179.0))
        assertEquals(listOf(50.0, 100.0, 150.0, 200.0, 250.0), ticks(240.0))
        assertEquals(listOf(100.0, 200.0, 300.0), ticks(290.0))
        assertEquals(listOf(100.0, 200.0, 300.0, 400.0), ticks(390.0))
        assertEquals(listOf(200.0, 400.0, 600.0), ticks(560.0))
        assertEquals(listOf(200.0, 400.0, 600.0, 800.0), ticks(790.0))
        assertEquals("150", PriceScale(listOf(179.0), currency = "SEK").label(150.0))
    }
}
