package energy.ftw.shared.charts

import energy.ftw.shared.StringsTables
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.WatchTests
import energy.ftw.shared.Words
import energy.ftw.shared.Words.Language
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The plan dial as the phone, its widget and the watch draw it: the twelve
 * hours from now, a finger round the ring that winds the face on, the sun
 * from the box's forecast and the words a finger reads. The plan and prices
 * are `WatchTests`': from Wednesday 12:00 the battery discharges 17–19 and
 * stores 22:00–23:30, the car charges 01:00–04:45 toward 80 %, and power
 * costs 30 öre 02–04, 160 öre 17–21 and 70 öre otherwise. Ported from
 * FTWSharedTests/PlanDialTests.swift.
 *
 * The dial's tests in FTWSharedTests/WatchTests.swift, which read no watch
 * type, sit here too.
 *
 * Left out with the records' JSON (A9): `aRecordWithoutTheSunStillReads`.
 */
class PlanDialTests {
    private val watch = WatchTests()

    private fun at(day: Int, hour: Int, minute: Int = 0): Double = watch.at(day, hour, minute)

    private fun near(a: Double, b: Double): Boolean = abs(a - b) < 1e-9 || abs(abs(a - b) - 2 * PI) < 1e-9

    /** The twelve hours from now, or with [untilMs] the quarters on to it. */
    private fun dial(at: Double? = null, daylight: PlanEntry.Daylight? = null, untilMs: Double? = null): PlanDial {
        val plan = watch.plan().copy(daylight = daylight)
        return PlanDial(plan = plan, prices = watch.prices(), nowMs = at ?: this.at(14, 12, 7), untilMs = untilMs)
    }

    /** Where a finger at quarter [i]'s middle sits, [r] from the centre. */
    private fun finger(d: PlanDial, i: Int, r: Double = 120.0): Pair<Double, Double> {
        val a = d.angle(quarter = i)
        return r * sin(a) to -r * cos(a)
    }

    private fun PlanDial.index(p: Pair<Double, Double>, from: Int?): Int = index(x = p.first, y = p.second, previous = from)

    /**
     * Tomorrow's sun sits just behind the hand at night, and read as sun
     * that had just set (xorath, 6 Nov 2026). The rim names its day, between
     * two hours; today's sun needs no word.
     */
    @Test
    fun tomorrowsSunIsNamedOnTheRim() {
        val hours = listOf(14, 15).flatMap { d -> (7 until 17).map { h -> PlanEntry.Daylight.Step(fromMs = at(d, h), toMs = at(d, h + 1), w = 3_000.0) } }
        val day = PlanEntry.Daylight(
            covered = PlanEntry.Span(fromMs = at(14, 0), toMs = at(16, 0)),
            sun = listOf(PlanEntry.Span(fromMs = at(14, 7), toMs = at(14, 17)), PlanEntry.Span(fromMs = at(15, 7), toMs = at(15, 17))),
            power = hours,
        )
        // 23:20: the face ends at 11:15 tomorrow, so the run's middle is 09:07.
        val night = dial(at = at(14, 23, 20), daylight = day)
        assertTrue(near(assertNotNull(night.sunTomorrowAngle), night.angle(at(15, 9, 30))))
        // By day the sun on the face is today's.
        assertNull(dial(at = at(14, 12), daylight = day).sunTomorrowAngle)
        // Past midnight it is today's again.
        assertNull(dial(at = at(15, 1), daylight = day).sunTomorrowAngle)
        // A run at the very end of the turn: the word stays clear of the hand.
        val late = dial(at = at(14, 19, 30), daylight = day)
        assertTrue(near(assertNotNull(late.sunTomorrowAngle), late.angle(at(15, 6, 30))))
        // No forecast of the sun's power, no area and no word.
        val plain = PlanEntry.Daylight(covered = day.covered, sun = day.sun)
        assertNull(dial(at = at(14, 23, 20), daylight = plain).sunTomorrowAngle)
    }

    /** The face opens on the twelve hours from now, its seam at now. */
    @Test
    fun theFaceIsTheNextTwelveHours() {
        val d = dial()
        assertTrue(near(d.seam, d.angle(at(14, 12))) && d.offset == 0 && d.window == 0 until 48)
        assertEquals("12:07", d.times[0])
        // The hand at now sits just past the seam, inside the first quarter.
        assertTrue(d.handAngle(selected = null) > d.seam)
        assertTrue(d.handAngle(selected = null) - d.seam < 2 * PI / 48)
    }

    /** A clock: 18 straight down, the real hours round the rim, none on top of the hand or the seam. */
    @Test
    fun theHoursSitWhereAClockHasThem() {
        val d = dial()
        assertTrue(near(d.angle(at(14, 18)), PI))
        assertTrue(near(d.angle(at(14, 15)), PI / 2))
        assertTrue(near(d.angle(at(14, 21)), 1.5 * PI))
        assertTrue(near(d.angle(at(15, 0)), 0.0))
        // From 12:07 the turn runs to midnight: 13 to 23, with 12 and 00 left
        // off at the hand and the seam.
        assertEquals(listOf("13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23"), d.hours.map { it.label })
        assertTrue(near(d.hours.first { it.label == "18" }.angle, PI))
        // At 20:07, 06 sits at the foot, the next morning's.
        assertTrue(dial(at = at(14, 20, 7)).hours.any { it.label == "06" && near(it.angle, PI) })
        // At 17:34, 18 is 26 minutes past the hand and stands at the foot;
        // 05 is half an hour before the seam. Neither sits on either.
        val evening = dial(at = at(14, 17, 34))
        assertTrue(evening.hours.first().label == "18" && evening.hours.last().label == "05")
        assertEquals(12, evening.hours.size)
    }

    /**
     * A finger that runs on past the twelve hours turns the face to the
     * next twelve, whole at once, and back across the seam.
     */
    @Test
    fun aFingerTurnsTheFaceOn() = Words.withLanguage(Language.EN) {
        val d = dial(at = at(14, 17, 34), untilMs = at(16, 0))
        assertTrue(d.quarters.size == 26 + 96 && d.maxOffset == 96)
        // On past the seam the finger reads the quarter after the last, and
        // the face is the twelve hours that hold it.
        val seam = finger(d, 0)
        assertEquals(48, d.index(seam, from = 47))
        assertTrue(d.offset(keeping = 47) == 0 && d.offset(keeping = 48) == 48 && d.offset(keeping = 95) == 48)
        val next = d.wound(48)
        assertTrue(next.window == 48 until 96 && near(next.seam, d.seam))
        // The same place on the ring is now a turn on: tomorrow's 05:45.
        val on = finger(next, 49)
        assertEquals(49, next.index(on, from = 48))
        assertTrue(next.time(49) == "05:45" && next.day(49) == "TOMORROW")
        // Its hours are tomorrow's, none on the seam.
        assertTrue(next.hours.first().label == "06" && next.hours.last().label == "17")
        // Back across the seam, the finger is on today's turn again.
        assertEquals(47, next.index(finger(next, 95), from = 48))
        // The last turn holds what the plan has of it.
        assertEquals(96 until 122, d.wound(96).window)
        // Never past the plan's last turn, nor before now.
        assertTrue(d.offset(keeping = 500) == 96 && d.wound(500).offset == 96)
        assertEquals(0, d.index(finger(d, 47), from = 0))
    }

    /**
     * A tick is as long as the battery's planned power, against the most it
     * moves in the turn; a quarter in which it waits has none.
     */
    @Test
    fun aTickIsTheBatterysPower() {
        val d = dial()
        assertEquals(3_000.0, d.fullW)
        assertEquals(1.0, d.reach(d.grid.index(atMs = at(14, 22))!!))
        assertTrue(abs(d.reach(d.grid.index(atMs = at(14, 18))!!)!! - 2.0 / 3) < 1e-9)
        assertNull(d.reach(d.grid.index(atMs = at(14, 13))!!))
        assertNull(PlanDial(plan = null, prices = watch.prices(), nowMs = at(14, 12)).reach(3))
    }

    @Test
    fun aFingerFindsTheQuarterUnderIt() {
        val d = dial()
        for (i in listOf(0, 1, 17, 24, 40, 47)) {
            val p = finger(d, i)
            assertEquals(i, d.index(p, from = null))
            assertEquals(i, d.index(p, from = maxOf(0, i - 1)))
        }
    }

    /**
     * With no more of the plan to wind into, the finger stops at the seam:
     * from the end it stays on the last quarter, from now on the first.
     */
    @Test
    fun theSeamStopsAFinger() {
        val d = dial()
        val start = finger(d, 0)
        val end = finger(d, 47)
        assertEquals(47, d.index(start, from = 47))
        assertEquals(47, d.index(start, from = 42))
        assertEquals(0, d.index(end, from = 0))
        assertEquals(0, d.index(end, from = 3))
        // Half a turn on is still an honest move.
        assertEquals(23, d.index(finger(d, 23), from = 1))
    }

    /**
     * The sky is the box's forecast inside the turn, never astronomy: at
     * noon the turn holds this afternoon's sun, at two in the night the
     * morning's.
     */
    @Test
    fun theSunComesFromTheForecast() {
        val day = PlanEntry.Daylight(
            covered = PlanEntry.Span(fromMs = at(14, 0), toMs = at(16, 0)),
            sun = listOf(PlanEntry.Span(fromMs = at(14, 7, 30), toMs = at(14, 17, 30)), PlanEntry.Span(fromMs = at(15, 7, 45), toMs = at(15, 17, 15))),
        )
        val d = dial(daylight = day)
        assertEquals(listOf(at(14, 12, 7)..at(14, 17, 30)), d.sun)
        // Round the turn from the seam: from now to sunset, 22 quarters on.
        val quarter = 2 * PI / 48
        assertEquals(1, d.sunAlong.size)
        assertTrue(abs(d.sunAlong[0].start - 7.0 / 15 * quarter) < 1e-9)
        assertTrue(abs(d.sunAlong[0].endInclusive - 22 * quarter) < 1e-9)
        // With the seam at 02:00: the morning's sun sits 23 quarters on and
        // runs to the end of the turn.
        val night = dial(at = at(15, 2, 7), daylight = day)
        assertEquals(1, night.sunAlong.size)
        assertTrue(abs(night.sunAlong[0].start - 23 * quarter) < 1e-9)
        assertTrue(abs(night.sunAlong[0].endInclusive - 2 * PI) < 1e-9)
        // At 18:07 the turn runs to 06:00 and holds no sun; wound on to
        // tomorrow 06:00, the face holds tomorrow's.
        assertTrue(dial(at = at(14, 18, 7), daylight = day).sunAlong.isEmpty())
        val morning = dial(at = at(14, 18, 7), daylight = day, untilMs = at(16, 0)).wound(48)
        assertEquals(1, morning.sunAlong.size)
        assertTrue(abs(morning.sunAlong[0].start - 7 * quarter) < 1e-9 && abs(morning.sunAlong[0].endInclusive - 45 * quarter) < 1e-9)
        // A sun that never sets fills the turn from now.
        val polar = PlanEntry.Daylight(covered = PlanEntry.Span(fromMs = at(14, 0), toMs = at(16, 0)), sun = listOf(PlanEntry.Span(fromMs = at(14, 0), toMs = at(16, 0))))
        val whole = dial(at = at(14, 18, 7), daylight = polar).sunAlong
        assertTrue(whole.size == 1 && abs(whole[0].start - 7.0 / 15 * quarter) < 1e-9 && abs(whole[0].endInclusive - 2 * PI) < 1e-9)
        // No forecast, no sky.
        assertTrue(dial().sun.isEmpty())
        // A forecast that has run out draws none either.
        val old = PlanEntry.Daylight(covered = PlanEntry.Span(fromMs = at(12, 0), toMs = at(13, 0)), sun = listOf(PlanEntry.Span(fromMs = at(12, 7), toMs = at(12, 17))))
        assertTrue(dial(daylight = old).sun.isEmpty())
    }

    /** From the forecast's quarters: sun where it expects the panels to make at least 10 W, joined into runs. */
    @Test
    fun daylightFromTheForecast() {
        val slots = (0 until 96).map { i ->
            val t = at(14, 0) + i * WatchTests.QUARTER
            val h = i.toDouble() / 4
            PlanEntry.Daylight.Forecast(t, WatchTests.QUARTER, if (h >= 7.5 && h < 17) 1_500.0 else if (h == 7.25) 4.0 else 0.0)
        }
        val d = assertNotNull(PlanEntry.Daylight.of(slots))
        assertEquals(PlanEntry.Span(fromMs = at(14, 0), toMs = at(15, 0)), d.covered)
        assertEquals(listOf(PlanEntry.Span(fromMs = at(14, 7, 30), toMs = at(14, 17))), d.sun)
        // Its watts travel too, each step with sun, for the dial's area.
        assertTrue(d.power?.size == 38 && d.power.first() == PlanEntry.Daylight.Step(fromMs = at(14, 7, 30), toMs = at(14, 7, 45), w = 1_500.0))
        assertNull(PlanEntry.Daylight.of(emptyList()))
    }

    /**
     * The sun is an area as deep as the forecast's watts against the most it
     * expects, from now on: a bright noon full, a dull morning lower.
     */
    @Test
    fun theSunIsAnAreaOfTheForecastsWatts() {
        val steps = (0 until 96).mapNotNull { i ->
            val t = at(14, 0) + i * WatchTests.QUARTER
            val h = (i % 96).toDouble() / 4
            if (!(h >= 8 && h < 16)) null else PlanEntry.Daylight.Step(fromMs = t, toMs = t + WatchTests.QUARTER, w = if (h < 10) 1_000.0 else 4_000.0)
        }
        val day = PlanEntry.Daylight(covered = PlanEntry.Span(fromMs = at(14, 0), toMs = at(15, 0)), sun = listOf(PlanEntry.Span(fromMs = at(14, 8), toMs = at(14, 16))), power = steps)
        val morning = dial(at = at(14, 7, 10), daylight = day)
        assertEquals(4_000.0, morning.sunFullW)
        assertEquals(0.25, morning.sunReach(morning.grid.index(atMs = at(14, 9))!!))
        assertEquals(1.0, morning.sunReach(morning.grid.index(atMs = at(14, 11))!!))
        assertNull(morning.sunReach(morning.grid.index(atMs = at(14, 7, 30))!!))
        // At 12:07 the quarter running now reads the forecast for the part of
        // it to come.
        assertEquals(1.0, dial(at = at(14, 12, 7), daylight = day).sunReach(0))
        // A record kept before the watts travelled draws no area.
        assertTrue(dial(at = at(14, 12, 7), daylight = PlanEntry.Daylight(covered = day.covered, sun = day.sun)).quarters.all { it.sunW == null })
    }

    @Test
    fun theMiddleAndTheScrubLineAreMadeOnce() = Words.withLanguage(Language.EN) {
        val d = dial(at = at(14, 17, 7))
        val six = d.grid.index(atMs = at(14, 18))!!
        val ten = d.grid.index(atMs = at(14, 22))!!
        val goal = d.grid.index(atMs = at(15, 4, 30))!!
        assertTrue(d.times[0] == "17:07" && d.times[six] == "18:00")
        // Past midnight the day stands apart from the time, so neither is
        // cut to fit the middle.
        assertTrue(d.times[goal] == "04:30" && d.day(goal) == "TOMORROW")
        assertTrue(d.`when`(goal) == "TOMORROW 04:30" && d.`when`(six) == "18:00")
        assertTrue(d.day(six) == null && d.day(d.tomorrowFrom - 1) == null)
        assertEquals("00:00", d.times[d.tomorrowFrom])
        assertEquals("160 ÖRE/KWH", d.prices[six])
        assertEquals("DISCHARGES · 2.0 KW", d.doing[six])
        assertEquals("CHARGES · 3.0 KW", d.doing[ten])
        assertEquals("WAITS · CAR TO 80 %", d.doing[goal])
        assertEquals("WAITS · CAR", d.doing[d.grid.index(atMs = at(15, 2))!!])
        assertEquals("160", d.figure(six))
        assertEquals("CHEAPEST 02:00–04:00 · 30.0 ÖRE", d.cheapestText)
        // Without a plan, nothing is claimed about the battery.
        val bare = PlanDial(plan = null, prices = watch.prices(), nowMs = at(14, 12))
        assertEquals("NO PLAN", bare.doing[0])
        // Before the market prices a quarter, the middle says so.
        val short = PlanDial(plan = watch.plan(), prices = watch.prices(days = 1), nowMs = at(14, 17))
        assertEquals("NO PRICE YET", short.prices[short.grid.index(atMs = at(15, 3))!!])
        assertEquals("–", short.figure(short.grid.index(atMs = at(15, 3))!!))
    }

    /**
     * The box starts its plan the moment it makes it, so the first slot
     * begins inside the quarter running now. That quarter still has its
     * battery and its price.
     */
    @Test
    fun theQuarterRunningNowReadsAPlanMadeInsideIt() = Words.withLanguage(Language.EN) {
        val made = at(14, 17, 7)
        val base = watch.plan()
        val plan = base.copy(
            battery = listOf(PlanEntry.Slot(startMs = made, durationMs = at(14, 17, 15) - made, batteryW = -2_000.0, reason = "test")) +
                (base.battery ?: emptyList()).filter { it.startMs >= at(14, 17, 15) },
        )
        val d = PlanDial(plan = plan, prices = watch.prices(), nowMs = at(14, 17, 8))
        assertEquals(PlanDial.Battery.GIVES, d.quarters[0].battery)
        assertEquals("DISCHARGES · 2.0 KW", d.doing[0])
        assertEquals(160.0, d.quarters[0].minor)
    }

    /** The middle and the Crown say where the plan leaves the battery. */
    @Test
    fun theMiddleSaysWhereTheBatteryIs() = Words.withLanguage(Language.EN) {
        val base = watch.plan()
        val plan = base.copy(battery = base.battery?.mapIndexed { i, s -> s.copy(levelPct = 50.0 + i % 40) })
        val d = PlanDial(plan = plan, prices = watch.prices(), nowMs = at(14, 12, 7))
        val ten = d.grid.index(atMs = at(14, 22))!!
        assertEquals(50.0 + ten % 40, d.quarters[ten].levelPct)
        assertEquals("CHARGES · 3.0 KW · ${50 + ten % 40} %", d.doing[ten])
        assertEquals("Battery charges 3.0 kW · ${50 + ten % 40} %", d.what(ten))
    }

    /** Only the quarters a new plan changed cross-fade on the dial. */
    @Test
    fun onlyTheMovedTicksChange() {
        val base = watch.plan()
        val a = PlanDial(plan = base, prices = watch.prices(), nowMs = at(14, 12, 7))
        val plan = base.copy(battery = base.battery?.map { s -> if (s.startMs >= at(14, 22) && s.startMs < at(14, 23)) s.copy(batteryW = 40.0) else s })
        val b = PlanDial(plan = plan, prices = watch.prices(), nowMs = at(14, 12, 7))
        val ten = a.grid.index(atMs = at(14, 22))!!
        assertEquals((ten until ten + 4).toList(), b.moved(a))
        assertTrue(PlanDial(plan = plan, prices = watch.prices(), nowMs = at(14, 12, 20)).moved(a).isEmpty())
    }

    @Test
    fun thePlannedLine() = Words.withLanguage(Language.EN) {
        val zone = ZoneId.of(WatchTests.ZONE)
        assertEquals("PLANNED 16:51 · REPLANS EVERY 15 MIN", PlanDial.planned(atMs = at(14, 16, 51), old = false, zone = zone))
        assertEquals("PLAN FROM 14:05 · OLD", PlanDial.planned(atMs = at(14, 14, 5), old = true, zone = zone))
    }

    /**
     * A car that charges in two windows toward one goal has the goal once,
     * where its last window ends (Erik read "100 %" all round the ring on 31
     * Oct 2026). The window on the way is a car quarter, no more.
     */
    @Test
    fun theGoalIsOnTheDialOnce() = Words.withLanguage(Language.EN) {
        val base = watch.plan()
        val plan = base.copy(
            charges = listOf(PlanEntry.Charge(loadpointID = base.charges[0].loadpointID, fromMs = at(14, 17, 15), toMs = at(14, 17, 30), energyWh = 2_750.0, targetPct = 80.0)) + base.charges,
        )
        val d = PlanDial(plan = plan, prices = watch.prices(), nowMs = at(14, 17, 7))
        val step = d.grid.index(atMs = at(14, 17, 15))!!
        val goal = d.grid.index(atMs = at(15, 4, 30))!!
        assertEquals(listOf(goal), d.quarters.indices.filter { d.quarters[it].carGoalPct != null })
        assertTrue(d.quarters[step].car && d.doing[step].endsWith(" · CAR"))
        assertEquals("WAITS · CAR TO 80 %", d.doing[goal])
        assertTrue(goal in d.landmarks && step !in d.landmarks)
    }

    /**
     * What the battery gives that the home sells ends its tick in the grid's
     * colour, as far as it goes, and the middle says so (Anders, 4 Nov
     * 2026). From 17 the home sells 1.5 of the battery's 2 kW, from 18 half
     * a kilowatt.
     */
    @Test
    fun whatTheHomeSellsEndsTheTick() = Words.withLanguage(Language.EN) {
        val base = watch.plan()
        val plan = base.copy(
            battery = base.battery!!.map { s -> if (s.batteryW < 0) s.copy(gridW = if (s.startMs < at(14, 18)) -1_500.0 else -500.0) else s },
        )
        val d = PlanDial(plan = plan, prices = watch.prices(), nowMs = at(14, 12, 7))
        val five = d.grid.index(atMs = at(14, 17))!!
        val six = d.grid.index(atMs = at(14, 18))!!
        val ten = d.grid.index(atMs = at(14, 22))!!
        assertTrue(d.quarters[five].soldW == 1_500.0 && d.soldShare(five) == 0.75)
        assertEquals(0.25, d.soldShare(six))
        assertTrue(d.soldShare(ten) == 0.0 && d.soldShare(d.grid.index(atMs = at(14, 13))!!) == 0.0)
        // The tick keeps its length: the battery's whole power.
        assertTrue(abs(d.reach(five)!! - 2.0 / 3) < 1e-9)
        assertEquals("DISCHARGES · SELLS 1.5 KW", d.doing[five])
        assertEquals("DISCHARGES · SELLS 500 W", d.doing[six])
        assertTrue(d.what(five).startsWith("Battery discharges 2.0 kW, selling 1.5 kW"))
        // The plan without the meter's watts sells nothing.
        val bare = dial()
        assertTrue(bare.soldShare(five) == 0.0 && bare.doing[five] == "DISCHARGES · 2.0 KW")
    }

    // The dial, from the "The dial" part of FTWSharedTests/WatchTests.swift.

    @Test
    fun theFaceIsTheNextTwelveHoursInQuarters() {
        val t = at(14, 12, 7)
        val dial = PlanDial(plan = watch.plan(), prices = watch.prices(), nowMs = t)
        assertEquals(48, dial.quarters.size)
        assertEquals(at(14, 12), dial.quarters[0].startMs)
        assertEquals(at(14, 23, 45), dial.quarters[47].startMs)
        assertEquals("12:07", dial.time(0))
        assertEquals("13:00", dial.time(4))
        assertTrue(dial.hasPlan)
    }

    /** As on a clock: 12 and 00 at the top, 15 on the right, 18 at the bottom, 21 on the left. */
    @Test
    fun eighteenSitsStraightDown() {
        val dial = PlanDial(plan = null, prices = watch.prices(), nowMs = at(14, 12))
        assertTrue(near(dial.angle(at(14, 0)), 0.0))
        assertTrue(near(dial.angle(at(14, 12)), 0.0))
        assertTrue(near(dial.angle(at(14, 15)), 0.5 * PI))
        assertTrue(near(dial.angle(at(14, 18)), PI))
        assertTrue(near(dial.angle(at(14, 21)), 1.5 * PI))
        assertTrue(near(dial.handAngle(selected = null), dial.angle(at(14, 12))))
        assertTrue(near(dial.handAngle(selected = 8), dial.angle(at(14, 14))))
    }

    @Test
    fun eachTickHoldsItsPriceLevelAndWhatTheBatteryDoes() = Words.withLanguage(Language.EN) {
        val dial = PlanDial(plan = watch.plan(), prices = watch.prices(), nowMs = at(14, 17))
        fun q(day: Int, h: Int, m: Int = 0): PlanDial.Quarter = dial.quarters[dial.grid.index(atMs = at(day, h, m))!!]
        // On a 200 öre top: 160 öre is the seventh step, 30 the second.
        assertEquals(6, q(14, 18).level)
        assertEquals(1, q(15, 2).level)
        assertEquals(2, q(14, 23, 30).level)
        assertEquals(PlanDial.Battery.STORES, q(14, 22).battery)
        assertEquals(PlanDial.Battery.GIVES, q(14, 17).battery)
        assertEquals(PlanDial.Battery.WAITS, q(14, 23, 30).battery)
        assertTrue(q(15, 2).car && !q(14, 20).car)
        assertEquals(80.0, q(15, 4, 30).carGoalPct)
        assertEquals("Battery charges 3.0 kW", dial.what(dial.grid.index(atMs = at(14, 22))!!))
        assertEquals("160 öre", dial.price(dial.grid.index(atMs = at(14, 18))!!))
    }

    /** A tick never shows without a price: before tomorrow's prices come, those quarters have no level. */
    @Test
    fun unpricedQuartersHaveNoLevel() = Words.withLanguage(Language.EN) {
        val dial = PlanDial(plan = watch.plan(), prices = watch.prices(days = 1), nowMs = at(14, 17))
        val tomorrow = dial.grid.index(atMs = at(15, 3))!!
        assertTrue(dial.quarters[tomorrow].minor == null && dial.quarters[tomorrow].level == null)
        assertEquals("—", dial.price(tomorrow))
        assertTrue(dial.what(tomorrow).contains("no price yet"), dial.what(tomorrow))
    }

    @Test
    fun theCrownTapsAtNowTheCheapestEdgesAndTheCarsGoal() {
        val dial = PlanDial(plan = watch.plan(), prices = watch.prices(), nowMs = at(14, 17))
        val cheap = assertNotNull(dial.cheapest)
        assertEquals(at(15, 2), dial.grid.startMs(cheap.first))
        assertEquals(at(15, 3, 45), dial.grid.startMs(cheap.last))
        assertEquals(setOf(0, cheap.first, cheap.last, dial.grid.index(atMs = at(15, 4, 30))!!), dial.landmarks)
    }

    /** Every word has Swedish, with as many blanks as the English. */
    @Test
    fun everyWordHasSwedish() {
        val sv = StringsTables.sv("Dial")
        for (word in DialWord.entries) {
            val swedish = assertNotNull(sv[word.raw], "no Swedish for \"${word.raw}\"")
            assertTrue(swedish.isNotEmpty())
            assertEquals(word.raw.split("%@").size, swedish.split("%@").size, word.raw)
        }
        // The table the app speaks is the file.
        assertEquals(sv, DialWord.sv)
    }
}

