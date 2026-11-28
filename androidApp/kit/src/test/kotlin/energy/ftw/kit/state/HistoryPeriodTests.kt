package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.HistoryPeriod
import energy.ftw.kit.format.HistorySpan
import energy.ftw.kit.format.MonthKey
import energy.ftw.kit.format.MonthSteps
import energy.ftw.kit.format.Savings
import energy.ftw.kit.format.SavingsGlance
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.shared.Words.Language
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * History's Week and Month (HannesB, 21 Nov 2026): the days on the
 * household's clock, the box's daily rows as each node's figures, today
 * as so far, the month's steps, and the closed days kept and never asked
 * for again. The twin of HistoryPeriodTests.swift.
 */
class HistoryPeriodTests {
    /** The week the clocks went back: seven days ending today, and 25 October is 25 hours long. */
    @Test
    fun aWeekIsSevenLocalDaysAndTheDayTheClocksChangeKeepsItsLength() {
        val p = HistoryPeriod.week(at(2026, 10, 28), ZONE)
        assertEquals(listOf("2026-10-22", "2026-10-23", "2026-10-24", "2026-10-25", "2026-10-26", "2026-10-27", "2026-10-28"), p.days.map { it.key })
        assertEquals(listOf(24.0, 24.0, 24.0, 25.0, 24.0, 24.0, 24.0), p.days.map { it.lengthMs / 3_600_000 })
        assertEquals(at(2026, 10, 22, 0), p.days[0].startMs)
        assertEquals(at(2026, 10, 26, 0), p.days[4].startMs)
        assertTrue(p.days.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
        assertEquals(6, p.todayIndex)
        assertEquals(7, p.begun.size)
        assertTrue(p.isOpen)
    }

    /** A month is its calendar days, all of them; a month that is over has no today, and one still to come is no period. */
    @Test
    fun aMonthIsItsCalendarDays() {
        val march = assertNotNull(HistoryPeriod.month(MonthKey(2026, 3), at(2026, 4, 10), ZONE))
        assertEquals(31, march.days.size)
        assertEquals("2026-03-01", march.days.first().key)
        assertEquals("2026-03-31", march.days.last().key)
        assertEquals(23 * 3_600_000.0, march.days[28].lengthMs)
        assertNull(march.todayIndex)
        assertEquals(31, march.begun.size)
        assertFalse(march.isOpen)

        val november = assertNotNull(HistoryPeriod.month(MonthKey(2026, 11), at(2026, 11, 21, 9, 41), ZONE))
        assertEquals(30, november.days.size)
        assertEquals(20, november.todayIndex)
        assertEquals(21, november.begun.size)
        assertNull(HistoryPeriod.month(MonthKey(2026, 12), at(2026, 11, 21), ZONE))
    }

    @Test
    fun aMonthStepsAcrossTheYearAndNeverPastTheEnds() {
        assertEquals(MonthKey(2025, 12), MonthKey(2026, 1).adding(-1))
        assertEquals(MonthKey(2027, 1), MonthKey(2026, 12).adding(1))
        assertEquals(MonthKey(2024, 12), MonthKey(2026, 3).adding(-15))
        assertEquals(MonthKey(2026, 11), MonthKey.of("2026-11"))
        assertNull(MonthKey.of("2026-13"))
        assertEquals("2026-02", MonthKey(2026, 2).toString())

        val now = MonthKey(2026, 11)
        assertEquals(MonthSteps(back = true, forward = false), MonthSteps.of(now, current = now, earliest = null))
        assertEquals(MonthSteps(back = true, forward = true), MonthSteps.of(now.adding(-1), current = now, earliest = null))
        assertEquals(MonthSteps(back = false, forward = true), MonthSteps.of(now.adding(-3), current = now, earliest = now.adding(-3)))
    }

    @Test
    fun thePeriodSaysSoFarWhileItRuns() {
        val nov = at(2026, 11, 21, 9, 41)
        val week = HistoryPeriod.week(nov, ZONE)
        val month = assertNotNull(HistoryPeriod.month(MonthKey(2026, 11), nov, ZONE))
        val october = assertNotNull(HistoryPeriod.month(MonthKey(2026, 10), nov, ZONE))
        val older = assertNotNull(HistoryPeriod.month(MonthKey(2025, 10), nov, ZONE))
        AppWords.withLanguage(Language.EN) {
            assertEquals("15–21 NOV · SO FAR", week.title(nov, ZONE))
            assertEquals("NOVEMBER · SO FAR", month.title(nov, ZONE))
            assertEquals("OCTOBER", october.title(nov, ZONE))
            assertEquals("OCTOBER 2025", older.title(nov, ZONE))
            assertEquals(listOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "TODAY"), week.axis(ZONE).map { it.text })
            assertEquals(listOf("1", "8", "15", "22", "29"), month.axis(ZONE).map { it.text })
            assertEquals(listOf("Today", "Week", "Month"), HistorySpan.entries.map { it.label })
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("15–21 NOV · HITTILLS", week.title(nov, ZONE))
            assertEquals("OKTOBER", october.title(nov, ZONE))
            assertEquals(listOf("I dag", "Vecka", "Månad"), HistorySpan.entries.map { it.label })
        }
    }

    // The box's rows

    /** Core's fields, a missing flow as null, and its coverage. */
    @Test
    fun theBoxsRowsAreReadAsItGaveThem() {
        val wire = buildJsonObject {
            put(
                "days",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put("day", "2026-11-20"); put("import_wh", 6_100); put("export_wh", 2_400); put("pv_wh", 11_800); put("bat_charged_wh", 4_200)
                            put("bat_discharged_wh", 3_900); put("load_wh", 15_500); put("coverage_ms", 86_400_000); put("period_ms", 86_400_000); put("history_quality", "complete")
                        },
                        buildJsonObject {
                            put("day", "2026-11-21"); put("import_wh", 900); put("export_wh", 0); put("pv_wh", JsonNull); put("bat_charged_wh", 0)
                            put("bat_discharged_wh", 1_100); put("load_wh", 2_000); put("coverage_ms", 20_000_000); put("period_ms", 34_860_000); put("history_quality", "incomplete")
                        },
                        buildJsonObject { put("day", "nonsense") },
                    ),
                ),
            )
            put("tz", "Europe/Stockholm")
        }
        val rows = DayEnergy.rows(wire)
        assertEquals(listOf("2026-11-20", "2026-11-21"), rows.map { it.day })
        val a = rows[0]
        val b = rows[1]
        assertEquals(NodeLive.Energy(11_800.0, 0.0), a.flow(EnergyNode.SOLAR))
        assertEquals(NodeLive.Energy(15_500.0, 0.0), a.flow(EnergyNode.HOME))
        assertEquals(NodeLive.Energy(4_200.0, 3_900.0), a.flow(EnergyNode.BATTERY))
        assertEquals(NodeLive.Energy(6_100.0, 2_400.0), a.flow(EnergyNode.GRID))
        assertNull(a.flow(EnergyNode.CAR))
        assertFalse(a.withGaps)
        assertNull(b.flow(EnergyNode.SOLAR))
        assertTrue(b.withGaps)
        assertFalse(b.empty)
        assertTrue(DayEnergy(day = "2026-11-01").empty)
        assertTrue(DayEnergy(day = "2026-11-01", loadWh = 1.0, quality = "balance_mismatch").withGaps)
        // A box from before coverage names no gaps.
        assertFalse(DayEnergy(day = "2026-11-01", loadWh = 1.0).withGaps)
    }

    /**
     * The row sums what the box recorded, today so far among it, says the
     * days it has no record of and the days with gaps, leaves the days still
     * to come empty, and holds its shape while a day is on its way.
     */
    @Test
    fun aRowSumsTheRecordedDaysAndSaysTheRest() {
        val nov = at(2026, 11, 21, 9, 41)
        val p = assertNotNull(HistoryPeriod.month(MonthKey(2026, 11), nov, ZONE))
        val days = HashMap<String, DayEnergy>()
        for (d in p.begun) {
            days[d.key] = DayEnergy(d.key, importWh = 5_000.0, exportWh = 1_000.0, pvWh = 2_000.0, chargedWh = 3_000.0, dischargedWh = 2_500.0, loadWh = 9_000.0, coverageMs = d.lengthMs, periodMs = d.lengthMs)
        }
        days["2026-11-03"] = days.getValue("2026-11-03").copy(pvWh = null)
        days["2026-11-04"] = days.getValue("2026-11-04").copy(coverageMs = 0.5 * 86_400_000)
        days["2026-11-21"] = days.getValue("2026-11-21").copy(pvWh = 400.0)
        AppWords.withLanguage(Language.EN) {
            val solar = PeriodRows.make(EnergyNode.SOLAR, p, energy = { days[it] }, car = { null }, problem = null)
            assertTrue(solar.known)
            // 19 whole days at 2 kWh and today's 0.4 kWh.
            assertEquals("Made 38 kWh", solar.line)
            assertEquals("1 day not recorded · 1 day with gaps", solar.note)
            assertEquals(30, solar.bars.size)
            assertEquals(PeriodRow.Bar.Kind.UNRECORDED, solar.bars[2].kind)
            assertEquals(PeriodRow.Bar.Kind.GAPS, solar.bars[3].kind)
            assertEquals(PeriodRow.Bar.Kind.SO_FAR, solar.bars[20].kind)
            assertEquals(400.0, solar.bars[20].inWh)
            assertTrue(solar.bars.drop(21).all { it.kind == PeriodRow.Bar.Kind.AHEAD })
            assertEquals(2_000.0, solar.topWh)

            val grid = PeriodRows.make(EnergyNode.GRID, p, energy = { days[it] }, car = { null }, problem = null)
            assertEquals("Bought 105 kWh · sold 21 kWh", grid.line)
            assertEquals("1 day with gaps", grid.note)

            // The car from its ledger, a day at a time.
            val car = PeriodRows.make(EnergyNode.CAR, p, energy = { days[it] }, car = { 11_000.0 }, problem = null)
            assertEquals("Charged 231 kWh", car.line)
            assertNull(car.note)

            // A day on its way: the row's shape, never a smaller sum.
            val short = HashMap(days).apply { remove("2026-11-21") }
            val waiting = PeriodRows.make(EnergyNode.HOME, p, energy = { short[it] }, car = { null }, problem = null)
            assertFalse(waiting.known)
            assertEquals(PeriodRow.Bar.Kind.WAITING, waiting.bars[20].kind)
            // With the box out of reach, what it gave stands, and the rest is said.
            val away = PeriodRows.make(EnergyNode.HOME, p, energy = { short[it] }, car = { null }, problem = "Away.")
            assertTrue(away.known)
            assertEquals("Used 180 kWh", away.line)
            assertEquals("1 day with gaps · 1 day still to read", away.note)
            // Nothing at all: what happens now.
            val none = PeriodRows.make(EnergyNode.HOME, p, energy = { null }, car = { null }, problem = "Away.")
            assertEquals("Away.", none.line)

            // A month the box holds nothing for.
            val empty = PeriodRows.make(EnergyNode.SOLAR, p, energy = { DayEnergy(day = it) }, car = { null }, problem = null)
            assertEquals("Nothing recorded", empty.line)
            assertNull(empty.note)
            // Nor did the car take nothing: the box recorded nothing.
            val emptyCar = PeriodRows.make(EnergyNode.CAR, p, energy = { DayEnergy(day = it) }, car = { 0.0 }, problem = null)
            assertEquals("Nothing recorded", emptyCar.line)
        }
        AppWords.withLanguage(Language.SV) {
            val solar = PeriodRows.make(EnergyNode.SOLAR, p, energy = { days[it] }, car = { null }, problem = null)
            assertEquals("Producerat 38 kWh", solar.line)
            assertEquals("1 dag saknas · 1 dag med luckor", solar.note)
            assertEquals("3 dagar", PeriodRows.days(3))
        }
    }

    /** The car's reads keep to whole local days: a run of 24-hour days is one read, the day the clocks change its own. */
    @Test
    fun theCarsDaysAreReadInRunsOfOneLength() {
        val p = HistoryPeriod.week(at(2026, 10, 28), ZONE)
        val runs = PeriodEnergyModel.runs(p.days)
        assertEquals(listOf("22,23,24", "25", "26,27,28"), runs.map { run -> run.joinToString(",") { it.key.takeLast(2) } })
        val points = listOf(
            buildJsonObject { put("flow", "vehicle_charge"); put("bucket_start_ms", p.days[3].startMs); put("energy_wh", 9_000); put("quality", "measured") },
            buildJsonObject { put("flow", "vehicle_charge"); put("bucket_start_ms", p.days[3].startMs + 3_600_000); put("energy_wh", 1_000); put("quality", "measured") },
            buildJsonObject { put("flow", "vehicle_charge"); put("bucket_start_ms", p.days[4].startMs); put("energy_wh", 5_000); put("quality", "invalid") },
            buildJsonObject { put("flow", "grid_import"); put("bucket_start_ms", p.days[4].startMs); put("energy_wh", 5_000); put("quality", "measured") },
        )
        assertEquals(mapOf("2026-10-25" to 10_000.0), PeriodEnergyModel.carDays(points, p.days))
    }

    @Test
    fun savingsFollowTheSpan() {
        val now = MonthKey(2026, 11)
        AppWords.withLanguage(Language.EN) {
            val past = SavingsGlance.history(HistorySpan.MONTH, month = now.adding(-1), current = now, week = null, monthSoFar = null, problem = null, nowMs = at(2026, 11, 21), currency = "SEK")
            assertEquals("—", past.reading.figure)
            assertEquals("Saved in October", past.reading.word)
            assertEquals("THE BOX COUNTS THIS MONTH ONLY", past.footer)
            assertFalse(past.placeholder)
            assertTrue(SavingsGlance.history(HistorySpan.WEEK, month = now, current = now, week = null, monthSoFar = null, problem = null, nowMs = 0.0, currency = "SEK").placeholder)
        }
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Stockholm")

        fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Double = ZonedDateTime.of(y, m, d, h, min, 0, 0, ZONE).toInstant().toEpochMilli().toDouble()
    }
}

class PeriodEnergyModelTests {
    private fun daily(w: ReturnRig): List<String> = w.box.receivedQueries.filter { it.startsWith("GET /api/energy/daily") }

    private fun carReads(w: ReturnRig): List<String> = w.box.receivedQueries.filter { it.startsWith("GET /api/energy/history") }

    /** The week asks for its seven days once, then for today alone, by the quarter hour, and never while nobody looks. */
    @Test
    fun theWeekAsksItsDaysOnceThenTodayAlone() = runTest {
        val w = ReturnRig(this)
        w.dial()
        w.run(3_000.0)
        val m = w.home.nodes.periods
        m.activate()
        w.run(2_000.0)
        // Today is the tiles': nothing asked.
        assertTrue(daily(w).isEmpty())

        m.span = HistorySpan.WEEK
        w.run(2_000.0)
        assertEquals(listOf("GET /api/energy/daily days=7"), daily(w))
        val p = assertNotNull(m.period(w.scheduler.nowMs))
        val row = AppWords.withLanguage(Language.EN) { m.row(EnergyNode.SOLAR, p, w.scheduler.nowMs) }
        assertTrue(row.known)
        val m6 = PeriodRow.Bar.Kind.MEASURED
        assertEquals(listOf(m6, m6, m6, m6, m6, m6, PeriodRow.Bar.Kind.SO_FAR), row.bars.map { it.kind })
        assertEquals(true, AppWords.withLanguage(Language.EN) { m.asOf(p, w.scheduler.nowMs) }?.startsWith("AS OF "))

        // Away and back within the quarter: nothing new.
        m.deactivate()
        w.run(60_000.0, step = 1_000.0)
        m.activate()
        w.run(2_000.0)
        assertEquals(1, daily(w).size)

        // Hours hidden ask nothing.
        m.deactivate()
        w.run(2 * 3_600_000.0, step = 10_000.0)
        assertEquals(1, daily(w).size)

        // Looking in a later quarter asks for today alone.
        m.activate()
        w.run(2_000.0)
        assertEquals(listOf("GET /api/energy/daily days=7", "GET /api/energy/daily days=1"), daily(w))
    }

    /** The car per day, from its ledger, in one bucket per day; again only for today once the rest are closed. */
    @Test
    fun theCarIsReadADayAtATime() = runTest {
        val w = ReturnRig(this)
        w.dial()
        w.run(3_000.0)
        val m = w.home.nodes.periods
        m.withCar = true
        m.span = HistorySpan.WEEK
        m.activate()
        w.run(3_000.0)
        val reads = carReads(w)
        assertEquals(1, reads.size)
        assertEquals(true, reads.first().contains("bucket=1440m"))
        val p = assertNotNull(m.period(w.scheduler.nowMs))
        assertTrue(p.begun.all { m.car[it.key] != null })
        // The demo car charges in the small hours.
        assertTrue(p.days.dropLast(1).any { (m.car[it.key]?.value ?: 0.0) > 0 })
        val row = AppWords.withLanguage(Language.EN) { m.row(EnergyNode.CAR, p, w.scheduler.nowMs) }
        assertTrue(row.known)
        assertTrue(row.line.startsWith("Charged "))

        m.deactivate()
        w.run(20 * 60_000.0, step = 10_000.0)
        m.activate()
        w.run(3_000.0)
        val today = p.days[6]
        assertEquals(true, carReads(w).last().contains("since=${today.startMs.toLong()}"))
    }

    /** Back a month at a time by name, each asked once; a month the box holds nothing for is as far back as the arrows go. */
    @Test
    fun monthsStepBackToWhereTheBoxBegan() = runTest {
        val w = ReturnRig(this)
        w.dial()
        w.run(3_000.0)
        val m = w.home.nodes.periods
        m.span = HistorySpan.MONTH
        m.activate()
        w.run(2_000.0)
        // October so far, by days, as every box serves.
        assertEquals(listOf("GET /api/energy/daily days=12"), daily(w))
        assertEquals(MonthSteps(back = true, forward = false), m.steps)

        m.step(-1)
        w.run(2_000.0)
        assertEquals("GET /api/energy/daily month=2026-09", daily(w).last())
        assertEquals(MonthKey(2026, 9), m.shownMonth)
        val september = assertNotNull(m.period(w.scheduler.nowMs))
        AppWords.withLanguage(Language.EN) {
            val solar = m.row(EnergyNode.SOLAR, september, w.scheduler.nowMs)
            assertEquals("1 day not recorded", solar.note)
            assertNull(m.asOf(september, w.scheduler.nowMs))
        }

        repeat(3) {
            m.step(-1)
            w.run(2_000.0)
        }
        assertEquals(listOf("GET /api/energy/daily month=2026-08", "GET /api/energy/daily month=2026-07", "GET /api/energy/daily month=2026-06"), daily(w).takeLast(3))
        assertEquals(MonthKey(2026, 6), m.earliest)
        assertFalse(m.steps.back)
        m.step(-1)
        assertEquals(MonthKey(2026, 6), m.shownMonth)

        // A month whose days are all held closed asks nothing.
        val asked = daily(w).size
        m.step(1)
        m.step(1)
        w.run(2_000.0)
        assertEquals(MonthKey(2026, 8), m.shownMonth)
        assertEquals(asked, daily(w).size)

        // Leaving Month comes back to this month.
        m.span = HistorySpan.WEEK
        m.span = HistorySpan.MONTH
        assertEquals(MonthKey(2026, 10), m.shownMonth)
    }

    /** A box from before Core 0.164 reads no month by name: the app asks for the days since the month began, as far as `?days=` reaches. */
    @Test
    fun aBoxThatCannotNameAMonthServesTheLastNinetyDays() = runTest {
        val w = ReturnRig(this)
        w.box.readsMonths = false
        w.dial()
        w.run(3_000.0)
        val m = w.home.nodes.periods
        m.span = HistorySpan.MONTH
        m.activate()
        w.run(2_000.0)
        m.step(-1)
        w.run(2_000.0)
        assertEquals(listOf("GET /api/energy/daily month=2026-09", "GET /api/energy/daily days=42"), daily(w).takeLast(2))
        val september = assertNotNull(m.period(w.scheduler.nowMs))
        assertTrue(september.days.all { m.energy[it.key] != null })
        // 90 days back from 12 October is 15 July: August is the last whole month.
        assertEquals(MonthKey(2026, 8), m.earliest)
        m.step(-1)
        w.run(2_000.0)
        // Each month is asked by name again: one answer never settles what
        // the box can do.
        assertEquals(listOf("GET /api/energy/daily month=2026-08", "GET /api/energy/daily days=73"), daily(w).takeLast(2))
        assertFalse(m.steps.back)
    }

    /** Early in a month an old box's last seven days hold some of the month before. That is no month answer: the app asks by days instead. */
    @Test
    fun earlyInAMonthAnOldBoxsWeekIsNoMonth() = runTest {
        val w = ReturnRig(this, nowMs = NOVEMBER_2)
        w.box.readsMonths = false
        w.dial()
        w.run(3_000.0)
        val m = w.home.nodes.periods
        m.span = HistorySpan.MONTH
        m.activate()
        w.run(2_000.0)
        m.step(-1)
        w.run(2_000.0)
        assertEquals(listOf("GET /api/energy/daily days=2", "GET /api/energy/daily month=2026-10", "GET /api/energy/daily days=33"), daily(w))
        val october = assertNotNull(m.period(w.scheduler.nowMs))
        assertTrue(october.days.all { m.energy[it.key] != null })
        // 90 days back from 2 November is 5 August: September is the last whole month.
        assertEquals(MonthKey(2026, 9), m.earliest)
    }

    /** A box that names months answers October with October, and nothing more is asked. */
    @Test
    fun aBoxThatNamesMonthsIsTakenAtItsWord() = runTest {
        val w = ReturnRig(this, nowMs = NOVEMBER_2)
        w.dial()
        w.run(3_000.0)
        val m = w.home.nodes.periods
        m.span = HistorySpan.MONTH
        m.activate()
        w.run(2_000.0)
        m.step(-1)
        w.run(2_000.0)
        assertEquals(listOf("GET /api/energy/daily days=2", "GET /api/energy/daily month=2026-10"), daily(w))
        val october = assertNotNull(m.period(w.scheduler.nowMs))
        assertTrue(october.days.all { m.energy[it.key] != null })
        assertNull(m.reachFloor)
        assertFalse(PeriodEnergyModel.isMonth(listOf(DayEnergy(day = "2026-10-31"), DayEnergy(day = "2026-11-01")), MonthKey(2026, 10)))
        assertFalse(PeriodEnergyModel.isMonth(emptyList(), MonthKey(2026, 10)))
    }

    /**
     * Under Week, today's bar is Today's figure: Used is the house without
     * the car in both, as Core's tiles and daily ledger are, and every
     * node's bar sums the same five minutes the tiles carry.
     */
    @Test
    fun todaysBarUnderWeekSaysWhatTodaySays() = runTest {
        val w = ReturnRig(this)
        w.dial()
        w.run(3_000.0)
        w.home.nodes.history.activate()
        val m = w.home.nodes.periods
        m.withCar = true
        m.span = HistorySpan.WEEK
        m.activate()
        w.run(3_000.0)
        val p = assertNotNull(m.period(w.scheduler.nowMs))
        val today = p.days.last()
        for (node in listOf(EnergyNode.HOME, EnergyNode.SOLAR, EnergyNode.BATTERY, EnergyNode.GRID)) {
            val tiles = EnergyToday.sum(w.home.nodes.history.samples(node, fromMs = today.startMs), fromMs = today.startMs)
            val bar = m.row(node, p, w.scheduler.nowMs).bars.last()
            assertEquals(PeriodRow.Bar.Kind.SO_FAR, bar.kind)
            assertTrue(abs(bar.inWh - tiles.inWh) < 0.5, "$node: ${bar.inWh} against ${tiles.inWh}")
            assertTrue(abs(bar.outWh - tiles.outWh) < 0.5, "$node: ${bar.outWh} against ${tiles.outWh}")
            AppWords.withLanguage(Language.EN) {
                assertEquals(DayWords.line(node, EnergyToday(bar.inWh, bar.outWh, 0.0)), DayWords.line(node, tiles))
            }
        }
        // The car charged in the night, and Used holds none of it.
        val car = assertNotNull(m.car[today.key]?.value)
        val used = EnergyToday.sum(w.home.nodes.history.samples(EnergyNode.HOME, fromMs = today.startMs), fromMs = today.startMs).inWh
        assertTrue(car > 10_000)
        assertTrue(used < car)
    }

    /** A second launch opens on the days kept, before the box says anything, and then asks for today alone. */
    @Test
    fun aSecondLaunchOpensOnTheKeptDays() = runTest {
        val files = SealedFiles(createTempDirectory("ftw-periods-").toFile(), MemoryStore())
        val first = ReturnRig(this, files)
        first.dial()
        first.run(3_000.0)
        first.home.nodes.periods.span = HistorySpan.WEEK
        first.home.nodes.periods.activate()
        first.run(3_000.0)
        val said = first.home.nodes.periods.energy
        assertEquals(7, said.size)
        first.site.suspend()
        first.site.destroy()
        // The files the background wrote off this thread land first, as `KeptHome.drain`.
        files.writeLater("drain", ByteArray(0))?.get()

        val second = ReturnRig(this, files, nowMs = first.scheduler.nowMs + 20 * 60_000)
        val m = second.home.nodes.periods
        assertEquals(said, m.energy)
        m.span = HistorySpan.WEEK
        val p = assertNotNull(m.period(second.scheduler.nowMs))
        AppWords.withLanguage(Language.EN) {
            assertTrue(m.row(EnergyNode.HOME, p, second.scheduler.nowMs).known)
            assertEquals(true, m.asOf(p, second.scheduler.nowMs)?.startsWith("SAVED ON THIS PHONE · AS OF"))
        }
        m.activate()
        second.dial()
        second.run(3_000.0)
        assertEquals(listOf("GET /api/energy/daily days=1"), daily(second))
    }

    /** An older month just opened keeps its days, however many newer ones the file holds. */
    @Test
    fun theDaysOnScreenOutliveTheFilesLimit() {
        val held = HashMap<String, Held<Double>>()
        val first = HistoryPeriodTests.at(2025, 1, 1)
        for (i in 0 until 450) held[Savings.dayName(first + i * 86_400_000.0, HistoryPeriodTests.ZONE)] = Held(1.0, 0.0)
        val january = assertNotNull(HistoryPeriod.month(MonthKey(2025, 1), HistoryPeriodTests.at(2026, 4, 1), HistoryPeriodTests.ZONE))
        val shown = january.days.map { it.key }.toSet()
        val kept = PeriodEnergyModel.pruned(held, keeping = shown)
        assertTrue(january.days.all { kept[it.key] != null })
        assertEquals(PeriodEnergyModel.KEPT_DAYS + 31, kept.size)
        // Without it, January would go.
        assertNull(PeriodEnergyModel.pruned(held)["2025-01-15"])
    }

    @Test
    fun theFileKeepsTheNewestDays() {
        val held = HashMap<String, Held<Double>>()
        val first = HistoryPeriodTests.at(2025, 1, 1)
        for (i in 0 until 450) held[Savings.dayName(first + i * 86_400_000.0, HistoryPeriodTests.ZONE)] = Held(1.0, 0.0)
        val kept = PeriodEnergyModel.pruned(held)
        assertEquals(PeriodEnergyModel.KEPT_DAYS, kept.size)
        assertEquals(held.keys.sortedDescending()[PeriodEnergyModel.KEPT_DAYS - 1], kept.keys.minOrNull())
    }

    companion object {
        /** 2 November 2026, 12:00 in Stockholm. */
        const val NOVEMBER_2: Double = 1_793_617_200_000.0
    }
}
