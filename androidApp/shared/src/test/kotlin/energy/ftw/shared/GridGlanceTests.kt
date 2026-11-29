package energy.ftw.shared

import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartPath
import energy.ftw.shared.charts.YMap
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The grid widget, worked out from a [GridTodayEntry] alone. Times are
 * Stockholm's; 13 October 2026 is a Tuesday, and summer time ends on 25
 * October. Ported from FTWSharedTests/GridGlanceTests.swift; Swift's
 * calendar is its zone.
 */
class GridGlanceTests {
    private companion object {
        const val QUARTER: Double = 900_000.0
    }

    private val zone: ZoneId = ZoneId.of("Europe/Stockholm")

    private fun at(day: Int, hour: Int, minute: Int = 0): Double =
        ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli().toDouble()

    /**
     * A day that sold more than it bought: 400 W bought through the night, a
     * hole from 10:00 to 10:30, 3 kW sold around noon, bought again from
     * 16:00. Read at 16:55.
     */
    private fun entry(importWh: Double = 6_500.0, exportWh: Double = 8_300.0, costMinor: Double? = -420.0, coverage: Double = 1.0): GridTodayEntry {
        val start = at(13, 0)
        val quarters = (0 until 68).map { i ->
            val t = start + i * QUARTER
            when (i) {
                in 40 until 42 -> GridTodayEntry.Quarter(startMs = t, importW = null, exportW = null)
                in 44 until 60 -> GridTodayEntry.Quarter(startMs = t, importW = 0.0, exportW = if (i == 52) 3_000.0 else 1_500.0)
                in 60..Int.MAX_VALUE -> GridTodayEntry.Quarter(startMs = t, importW = 900.0, exportW = 0.0)
                else -> GridTodayEntry.Quarter(startMs = t, importW = 400.0, exportW = 0.0)
            }
        }
        return GridTodayEntry(
            day = "2026-10-13", dayStartMs = start, dayEndMs = at(14, 0), importWh = importWh, exportWh = exportWh, costMinor = costMinor,
            pricedCoverage = coverage, currency = "SEK", timeZone = "Europe/Stockholm", quarters = quarters,
        )
    }

    private fun read(e: GridTodayEntry, readAtMs: Double): CacheRead<GridTodayEntry> =
        CacheRead(CacheRecord(siteId = "home", carrier = CarrierKind.TUNNEL, srcState = SourceState.LIVE, readAtMs = readAtMs, value = e), CacheOrigin.APP)

    private fun moment(e: GridTodayEntry, language: GridLanguage, readAtMs: Double? = null, t: Double? = null): GridGlance.Moment {
        val read = read(e, readAtMs ?: at(13, 16, 55))
        return GridGlance.moment(read, atMs = t ?: at(13, 17), zone = zone, language = language)
    }

    // Figures

    @Test
    fun swedishTakesACommaAndEnglishAPoint() {
        val sv = moment(entry(), GridLanguage.sv)
        assertEquals(GridGlance.State.TODAY, sv.state)
        assertEquals("1,8", sv.netText)
        assertEquals("kWh", sv.unit)
        assertEquals("in 6,5 · ut 8,3 kWh", sv.inOutText)
        assertEquals("kl 16:55", sv.timeText)

        val en = moment(entry(), GridLanguage.en)
        assertEquals("1.8", en.netText)
        assertEquals("in 6.5 · out 8.3 kWh", en.inOutText)
        assertEquals("at 16:55", en.timeText)

        // One decimal however large: the line never changes its shape.
        val big = moment(entry(importWh = 14_000.0, exportWh = 2_000.0), GridLanguage.sv)
        assertEquals("12,0", big.netText)
        assertEquals("in 14,0 · ut 2,0 kWh", big.inOutText)
    }

    /**
     * Net is a magnitude with a word, never a signed figure: bought when the
     * home took more than it gave, sold when it gave more.
     */
    @Test
    fun theWordSaysWhichWayAndTheFigureNeverCarriesASign() {
        val selling = moment(entry(importWh = 6_500.0, exportWh = 8_300.0), GridLanguage.sv)
        assertEquals(GridGlance.Direction.TO_GRID, selling.direction)
        assertEquals("sålt netto", selling.netWord)

        val buying = moment(entry(importWh = 8_300.0, exportWh = 6_500.0, costMinor = 1_240.0), GridLanguage.sv)
        assertEquals(GridGlance.Direction.FROM_GRID, buying.direction)
        assertEquals("köpt netto", buying.netWord)
        assertEquals("1,8", buying.netText)
        assertEquals("bought, net", moment(entry(importWh = 8_300.0, exportWh = 6_500.0), GridLanguage.en).netWord)

        // Even to the tenth.
        val even = moment(entry(importWh = 5_000.0, exportWh = 5_040.0), GridLanguage.en)
        assertEquals(GridGlance.Direction.EVEN, even.direction)
        assertEquals("even, net", even.netWord)
        assertEquals("0.0", even.netText)

        for (m in listOf(selling, buying, even)) {
            assertTrue(!(m.netText ?: "").contains("-") && !(m.netText ?: "").contains("−"))
            // Both sides are always there beside the net.
            assertNotNull(m.inOutText)
        }
        assertEquals("↑ KÖPER", GridGlance.upWord(GridLanguage.sv))
        assertEquals("↓ SELLING", GridGlance.downWord(GridLanguage.en))
    }

    /**
     * The box's `actual_cost_ore / 100`. Money earned carries a minus sign,
     * a real one, and is marked as earned so the view can colour it.
     */
    @Test
    fun aDayThatEarnedShowsAMinusAndSaysSo() {
        val earned = moment(entry(costMinor = -420.0), GridLanguage.sv)
        assertEquals("−4,20", earned.costText)
        assertEquals("kr", earned.costUnit)
        assertTrue(earned.earned)
        assertEquals("−4.20", moment(entry(costMinor = -420.0), GridLanguage.en).costText)

        val paid = moment(entry(costMinor = 1_240.0), GridLanguage.sv)
        assertEquals("12,40", paid.costText)
        assertFalse(paid.earned)

        // Two decimals under a hundred kronor, none from there.
        assertEquals("123", moment(entry(costMinor = 12_345.0), GridLanguage.sv).costText)
        assertEquals("−123", moment(entry(costMinor = -12_345.0), GridLanguage.en).costText)
        // A minus on a figure that rounds to nothing would claim money that
        // was not earned.
        val nothing = moment(entry(costMinor = -0.4), GridLanguage.sv)
        assertEquals("0,00", nothing.costText)
        assertFalse(nothing.earned)
        assertEquals("€", GridGlance.currencyUnit("EUR"))
        assertEquals("PLN", GridGlance.currencyUnit("PLN"))
    }

    @Test
    fun voiceOverHearsTheDirectionInWords() {
        val en = moment(entry(), GridLanguage.en)
        assertEquals("1.8 kWh net to the grid today. in 6.5 · out 8.3 kWh. earned 4.20 kr. at 16:55", en.spoken)
        val sv = moment(entry(importWh = 8_300.0, exportWh = 6_500.0, costMinor = 1_240.0, coverage = 0.5), GridLanguage.sv)
        assertEquals("1,8 kWh netto från nätet i dag. in 8,3 · ut 6,5 kWh. kostnad 12,40 kr. delvis. kl 16:55", sv.spoken)
    }

    // The cost's mark

    @Test
    fun aCostTheBoxCouldNotFullyPriceIsMarkedPartial() {
        val partial = moment(entry(coverage = 0.94), GridLanguage.sv)
        assertTrue(partial.partial)
        assertEquals("delvis", partial.costNote)
        assertEquals("partial", moment(entry(coverage = 0.94), GridLanguage.en).costNote)

        val whole = moment(entry(coverage = 0.95), GridLanguage.sv)
        assertFalse(whole.partial)
        assertNull(whole.costNote)

        // No prices at all: no cost, said in words, not a zero.
        val none = moment(entry(costMinor = null, coverage = 0.0), GridLanguage.sv)
        assertNull(none.costText)
        assertFalse(none.partial)
        assertEquals("inga priser", none.costNote)
        assertEquals("no prices", moment(entry(costMinor = null, coverage = 0.0), GridLanguage.en).costNote)
    }

    // The day boundary

    /**
     * After local midnight yesterday's figures are not today's: the widget
     * goes grey and says so until the app has read the new day.
     */
    @Test
    fun afterMidnightYesterdayIsNotShownAsToday() {
        val late = read(entry(), readAtMs = at(13, 23, 55))
        val moments = GridGlance.moments(late, nowMs = at(13, 23, 58), zone = zone, language = GridLanguage.sv)
        assertEquals(2, moments.size)
        assertEquals(GridGlance.State.TODAY, moments[0].state)
        assertEquals("1,8", moments[0].netText)
        assertEquals(at(14, 0), moments[1].atMs)
        assertEquals(GridGlance.State.NEW_DAY, moments[1].state)
        assertTrue(moments[1].isGrey)
        assertNull(moments[1].netText)
        assertNull(moments[1].costText)
        assertFalse(moments[1].hasChart)
        assertEquals("Dagens siffror har inte kommit än · öppna FTW", moments[1].emptyText)
        assertEquals("senast tis 23:55", moments[1].timeText)
        // The new day's axis, not yesterday's.
        assertEquals(at(14, 0), moments[1].dayStartMs)

        val en = GridGlance.moment(late, atMs = at(14, 0, 1), zone = zone, language = GridLanguage.en)
        assertEquals("Today's figures aren't here yet · open FTW", en.emptyText)
        assertEquals("last Tue 23:55", en.timeText)

        // Read after midnight, the new day's record is today's again.
        val fresh = entry().copy(day = "2026-10-14")
        val next = GridGlance.moment(read(fresh, readAtMs = at(14, 0, 10)), atMs = at(14, 0, 15), zone = zone, language = GridLanguage.sv)
        assertEquals(GridGlance.State.TODAY, next.state)
        assertEquals("kl 00:10", next.timeText)
    }

    @Test
    fun nothingLeftSendsTheReaderToTheApp() {
        val moments = GridGlance.moments(null, nowMs = at(13, 12), zone = zone, language = GridLanguage.sv)
        assertEquals(1, moments.size)
        assertEquals(GridGlance.State.NOTHING, moments[0].state)
        assertEquals("Öppna FTW för att se nätet i dag", moments[0].emptyText)
        assertNull(moments[0].timeText)
    }

    /**
     * The day the clocks go back has 25 hours; the axis still runs from
     * midnight to midnight, with noon at 12.
     */
    @Test
    fun theAxisRunsMidnightToMidnightOnTheHouseholdsClock() {
        val (startMs, endMs) = assertNotNull(GridTodayEntry.bounds(day = "2026-10-25", zone = zone))
        assertEquals(25 * 3_600_000.0, endMs - startMs)
        val ticks = GridGlance.xTicks(dayStartMs = startMs, dayEndMs = endMs, zone = zone)
        assertEquals(listOf("00", "06", "12", "18", "24"), ticks.map { it.label })
        assertEquals(at(25, 12), ticks[2].value)
        assertEquals(13 * 3_600_000.0, ticks[2].value - startMs)
        assertEquals(endMs, ticks[4].value)
        assertEquals("2026-10-25", GridTodayEntry.dayName(at(25, 23, 30), zone = zone))
        assertNull(GridTodayEntry.bounds(day = "yesterday", zone = zone))
    }

    /**
     * Android's own: a year java.time cannot hold reads as no day, never as
     * a year it wrapped into. Swift's calendar has no such year to wrap.
     */
    @Test
    fun aYearPastTheCalendarIsNoDay() {
        assertNull(GridTodayEntry.bounds(day = "4294969322-10-25", zone = zone))
        assertNull(GridTodayEntry.bounds(day = "9223372036854775807-01-01", zone = zone))
        assertNull(GridTodayEntry.bounds(day = "1000000000-01-01", zone = zone))
        assertNotNull(GridTodayEntry.bounds(day = "999999999-01-01", zone = zone))
    }

    // The chart

    /** Subpaths in a path: one per run of data. */
    private fun runs(p: ChartPath): Int = p.elements.count { it is ChartPath.Element.Move }

    /**
     * One signed line, as the app draws the grid's Today: each quarter's net
     * power, bought above zero and sold below, in slots of 30 minutes on the
     * medium widget and 60 on the small one. The hole from 10:00 breaks it,
     * and nothing is drawn after the read.
     */
    @Test
    fun theDayIsOneSignedLineThatBreaksAtAHole() {
        val m = moment(entry(), GridLanguage.sv)
        assertEquals(68, m.samples.size)
        assertEquals(400.0, m.samples[0].value)
        assertTrue(m.samples[40].value == null && m.samples[41].value == null)
        assertEquals(-3_000.0, m.samples[52].value)
        assertEquals(900.0, m.samples[60].value)
        assertTrue(m.hasChart)

        val medium = m.series(CGSize(300.0, 80.0))
        assertEquals(1_800_000.0, medium.grid.stepMs)
        assertEquals(48, medium.grid.count)
        assertEquals(2, runs(medium.line))
        assertEquals(listOf(20), medium.missing.map { it.first })
        // Buying above zero, selling below, on a scale with room for both.
        assertTrue(medium.domain.upper >= GridGlance.FLOOR_W)
        assertTrue(medium.domain.lower <= -3_000)
        assertTrue(medium.points[1]!!.y < YMap(medium.domain, 80.0).baseline)
        assertTrue(medium.points[26]!!.y > YMap(medium.domain, 80.0).baseline)
        // Nothing after 16:55: the slot from 17:00 on has not happened, and
        // it is not a hole.
        assertNull(medium.points[34])
        assertEquals(33, medium.lastData)
        assertFalse(medium.missing.any { it.contains(34) })

        val small = m.series(CGSize(130.0, 50.0))
        assertEquals(3_600_000.0, small.grid.stepMs)
        assertEquals(24, small.grid.count)
        assertEquals(listOf("00", "06", "12", "18", "24"), m.xTicks.map { it.label })
    }

    /**
     * A hole while selling breaks the line in two; neither run lands on zero
     * to close the gap.
     */
    @Test
    fun aHoleWhileSellingBreaksTheLine() {
        val base = entry()
        // The box lost the meter at 12:00 for half an hour.
        val e = base.copy(
            quarters = base.quarters.map {
                if (it.startMs >= at(13, 12) && it.startMs < at(13, 12, 30)) GridTodayEntry.Quarter(startMs = it.startMs, importW = null, exportW = null) else it
            },
        )
        val series = moment(e, GridLanguage.sv).series(CGSize(300.0, 80.0))
        assertEquals(3, runs(series.line))
        assertEquals(listOf(20, 24), series.missing.map { it.first })
        assertTrue(series.points[23]!!.y > YMap(series.domain, 80.0).baseline)
        assertTrue(series.points[25]!!.y > YMap(series.domain, 80.0).baseline)
    }

    /** A quarter that bought some and sold some is drawn as its net. */
    @Test
    fun aQuarterThatBoughtAndSoldIsItsNet() {
        val base = entry()
        val e = base.copy(quarters = base.quarters.toMutableList().also { it[10] = GridTodayEntry.Quarter(startMs = it[10].startMs, importW = 1_200.0, exportW = 300.0) })
        assertEquals(900.0, moment(e, GridLanguage.en).samples[10].value)
    }

    /** A day that only bought has nothing under zero: the scale ends there. */
    @Test
    fun aDayThatOnlyBoughtHasNoLowerSide() {
        val base = entry()
        val e = base.copy(quarters = base.quarters.map { GridTodayEntry.Quarter(startMs = it.startMs, importW = it.importW?.let { w -> maxOf(w, 2_300.0) }, exportW = it.exportW?.let { 0.0 }) })
        val series = moment(e, GridLanguage.en).series(CGSize(300.0, 80.0))
        assertEquals(0.0, series.domain.lower)
        assertTrue(series.domain.upper >= 2_300)
        // A quiet day keeps the floor, so its noise stays small.
        val quiet = base.copy(quarters = base.quarters.map { GridTodayEntry.Quarter(startMs = it.startMs, importW = it.importW?.let { 60.0 }, exportW = it.exportW?.let { 0.0 }) })
        assertEquals(GridGlance.FLOOR_W, moment(quiet, GridLanguage.en).series(CGSize(300.0, 80.0)).domain.upper)
    }

    // Quarters from history

    /**
     * Five-minute steps into quarter hours: a mean over what the box has, a
     * hole only where it has nothing, and nothing after the read.
     */
    @Test
    fun quartersAreMeansOfWhatTheBoxRecorded() {
        val start = at(13, 0)
        val five = 300_000.0
        fun step(i: Int, w: Double?): GridTodayEntry.Step = GridTodayEntry.Step(startMs = start + i * five, stepMs = five, watts = w)
        val steps = listOf(
            step(0, 400.0), step(1, 400.0), step(2, null),
            step(3, null), step(4, null), step(5, null),
            step(6, 600.0), step(7, -300.0), step(8, 0.0),
            step(9, -1_200.0), step(10, 5_000.0), step(11, 5_000.0),
        )
        // Read at 00:50: the fourth quarter is under way.
        val q = GridTodayEntry.quarters(steps, dayStartMs = start, untilMs = start + 10 * five)
        assertEquals(4, q.size)
        assertEquals(GridTodayEntry.Quarter(startMs = start, importW = 400.0, exportW = 0.0), q[0])
        assertEquals(GridTodayEntry.Quarter(startMs = start + QUARTER, importW = null, exportW = null), q[1])
        assertFalse(q[1].measured)
        assertEquals(GridTodayEntry.Quarter(startMs = start + 2 * QUARTER, importW = 200.0, exportW = 100.0), q[2])
        // Only the step that began before the read counts.
        assertEquals(GridTodayEntry.Quarter(startMs = start + 3 * QUARTER, importW = 0.0, exportW = 1_200.0), q[3])

        // An hourly step covers four quarters, and a step before midnight
        // none.
        val hourly = GridTodayEntry.quarters(
            listOf(GridTodayEntry.Step(start - 3_600_000, 3_600_000.0, 9_999.0), GridTodayEntry.Step(start, 3_600_000.0, 800.0)),
            dayStartMs = start, untilMs = start + 3_600_000,
        )
        assertEquals(4, hourly.size)
        assertTrue(hourly.all { it.importW == 800.0 })
        assertTrue(GridTodayEntry.quarters(steps, dayStartMs = start, untilMs = start).isEmpty())
    }

    // The record

    /**
     * The read-back half of the Swift test: a record comes back as the
     * cache, holes and the missing cost kept. Writing it to the App Group
     * files, its file name and the reader's newest home come with the
     * widgets (A9).
     */
    @Test
    fun theSnapshotComesBackAsItWasWrittenAndAsTheCache() {
        val e = entry(costMinor = null, coverage = 0.4)
        val back = CacheRead(CacheRecord(siteId = "home", carrier = CarrierKind.TUNNEL, srcState = SourceState.LAGGING, readAtMs = at(13, 16, 55), value = e), CacheOrigin.APP)
        assertEquals(e, back.value)
        // The hole and the missing cost survive the trip as holes.
        assertNull(back.value.quarters[40].importW)
        assertNull(back.value.costMinor)
        assertEquals(CarrierKind.TUNNEL, back.record.carrier)
        assertEquals(CarrierKind.CACHE, back.carrier)
        assertEquals(SourceState.LAGGING, back.srcState)
        assertEquals(at(13, 16, 55), back.record.readAtMs)
        assertEquals(GridTodayEntry.VERSION, back.record.version)
        assertEquals("grid-today", GridTodayEntry.NAME)
    }

    // Words and symbols

    /**
     * Every word has Swedish, in the iPhone's `sv.lproj/Grid.strings` read
     * in place, and the Kotlin table says the same.
     */
    @Test
    fun everyWordHasSwedish() {
        val sv = StringsTables.sv("Grid")
        for (word in GridWord.entries) {
            val swedish = assertNotNull(sv[word.raw], "no Swedish for \"${word.raw}\"")
            assertNotEquals(word.raw, swedish)
            assertEquals(word.raw.split("%@").size, swedish.split("%@").size, word.raw)
            assertEquals(swedish, GridLanguage.sv.text(word))
        }
        assertEquals("Nätet i dag", GridGlance.title(GridLanguage.sv))
        assertEquals("Grid today", GridGlance.title(GridLanguage.en))
    }
}
