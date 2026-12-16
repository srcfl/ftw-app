package energy.ftw.shared

import energy.ftw.shared.Words.Language
import energy.ftw.shared.charts.PlanDial
import energy.ftw.shared.charts.ZoneClock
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
 * The plan at a glance, on Now and in the plan widget, worked out from a
 * `PlanEntry` alone. Times are Stockholm's; 12 October 2026 is a Monday.
 * These read English: the tests run in the development language. Ported
 * from FTWSharedTests/PlanGlanceTests.swift.
 *
 * Left out, with the App Group files and the records' JSON (A9):
 * `theRecordRoundTripsThroughTheAppGroup`,
 * `aChargeWithoutItsDeadlineStillReads`, and the JSON half of
 * `theClockIsTheHouseholds`.
 */
class PlanGlanceTests {
    val zone: ZoneId = ZoneId.of("Europe/Stockholm")

    fun at(day: Int, hour: Int, minute: Int = 0): Double =
        ZonedDateTime.of(2026, 10, day, 0, 0, 0, 0, zone).plusHours(hour.toLong()).plusMinutes(minute.toLong()).toInstant().toEpochMilli().toDouble()

    /**
     * A Monday night: the battery discharges until 21:15, charges 22:00 to
     * 23:30, gives power again 06:00 to 08:00; the car charges 01:00 to
     * 04:45 toward 80 %; power is cheapest 02 to 04.
     */
    fun night(): PlanEntry {
        val start = at(12, 20)
        val battery = (0 until 64).map { i ->
            val t = start + i * QUARTER
            val w = when (i) {
                in 0 until 5 -> -1_800.0
                in 8 until 14 -> 3_000.0
                in 40 until 48 -> -1_500.0
                else -> 40.0
            }
            PlanEntry.Slot(startMs = t, durationMs = QUARTER, batteryW = w, reason = if (w > 0) "cheap_import" else if (w < -100) "expensive_import" else "idle")
        }
        val prices = (0 until 16).map { i ->
            val t = start + i * HOUR
            val h = ZoneClock.of(zone).zoned(t).hour
            val p = if (h == 2 || h == 3) 30.0 else if (h >= 6 && h < 9 || h < 21 && h >= 17) 160.0 else 70.0
            PriceSlot(startMs = t, durationMs = HOUR, spotMinor = p, totalMinor = p)
        }
        return PlanEntry(
            battery = battery,
            charges = listOf(PlanEntry.Charge(loadpointID = "garage", fromMs = at(13, 1), toMs = at(13, 4, 45), energyWh = 42_000.0, targetPct = 80.0)),
            prices = prices,
            currency = "SEK",
            boxStale = false,
        )
    }

    fun read(entry: PlanEntry, readAtMs: Double, srcState: SourceState = SourceState.LIVE): CacheRead<PlanEntry> =
        CacheRead(CacheRecord(siteId = "home", carrier = CarrierKind.RELAY, srcState = srcState, readAtMs = readAtMs, value = entry), CacheOrigin.APP)

    @Test
    fun runsOfTheBatteryTheCarAndTheCheapHours() {
        val events = PlanGlance.events(night(), fromMs = at(12, 20), toMs = at(13, 8))
        assertEquals(listOf(PlanGlance.Kind.DISCHARGE, PlanGlance.Kind.CHARGE, PlanGlance.Kind.CAR, PlanGlance.Kind.CHEAP, PlanGlance.Kind.DISCHARGE), events.map { it.kind })
        assertTrue(events[0].startMs == at(12, 20) && events[0].endMs == at(12, 21, 15))
        assertEquals(1_800.0, events[0].peakW)
        assertEquals("expensive_import", events[0].reason)
        assertTrue(events[1].startMs == at(12, 22) && events[1].endMs == at(12, 23, 30))
        assertEquals(80.0, events[2].targetPct)
        assertTrue(events[3].startMs == at(13, 2) && events[3].endMs == at(13, 4))
        // The battery resting under the idle line is no event.
        assertFalse(events.any { it.startMs == at(12, 21, 15) })
        // A run under way starts now; one that runs past the window keeps
        // the end the box planned.
        val later = PlanGlance.events(night(), fromMs = at(12, 22, 30), toMs = at(13, 7))
        assertTrue(later.first().kind == PlanGlance.Kind.CHARGE && later.first().startMs == at(12, 22, 30))
        assertTrue(later.last().kind == PlanGlance.Kind.DISCHARGE && later.last().endMs == at(13, 8))
    }

    @Test
    fun flatPricesHaveNoCheapestHours() {
        val flat = night().let { n -> n.copy(prices = n.prices.map { PriceSlot(startMs = it.startMs, durationMs = it.durationMs, spotMinor = 70.0, totalMinor = 70.0) }) }
        assertFalse(PlanGlance.events(flat, fromMs = at(12, 20), toMs = at(13, 8)).any { it.kind == PlanGlance.Kind.CHEAP })
    }

    @Test
    fun theNightInOneLine() = Words.withLanguage(Language.EN) {
        val now = PlanGlance.live(night(), nowMs = at(12, 20), zone = zone)
        assertEquals(PlanGlance.State.PLAN, now.state)
        // The car's charge and the battery's next move, in order, then the
        // cheap hours. "02–04" at 20:00 can only be tonight.
        assertEquals("now–21:15 battery discharges · 01:00–04:45 car charges to 80 % · cheapest 02–04", now.summary)
        assertEquals(PlanGlance.Kind.DISCHARGE, now.next?.kind)
        assertEquals("Now", now.nextWhen)
        assertEquals("Battery discharges", now.nextWhat)
        assertEquals("until 21:15", now.nextUntil)
        assertEquals("cheapest 02–04", now.cheapText)
        // Beside the next thing, what comes after it.
        assertEquals("01:00–04:45 car charges to 80 % · cheapest 02–04", now.laterText)
        assertNull(now.ageText)

        // Half a minute before it starts is now: a screen marks the minute.
        val almost = PlanGlance.live(night(), nowMs = at(12, 20) - 30_000, zone = zone)
        assertEquals("Now", almost.nextWhen)
        assertTrue(almost.summary.startsWith("now–21:15"))

        // Later, the next thing has not begun: its clock, not "now".
        val later = PlanGlance.live(night(), nowMs = at(12, 23, 45), zone = zone)
        assertEquals("01:00", later.nextWhen)
        assertEquals("Car charges to 80 %", later.nextWhat)
        assertTrue(later.summary.startsWith("01:00–04:45 car charges to 80 % · 06–08 battery discharges"))
    }

    @Test
    fun tomorrowIsNamedOnlyWhereTheClockWouldMislead() = Words.withLanguage(Language.EN) {
        // A charge from 21:00 tomorrow: seen at 14:00, "21–23" alone would
        // read as tonight; seen at 22:00, it can only be tomorrow's.
        val charge = PlanGlance.Event(kind = PlanGlance.Kind.CAR, startMs = at(13, 21), endMs = at(13, 23))
        val clock = Clock(zone)
        assertEquals("tomorrow 21–23", PlanGlance.range(charge, at(12, 14), clock, ongoingIsNow = true))
        assertEquals("21–23", PlanGlance.range(charge, at(12, 22), clock, ongoingIsNow = true))
        assertEquals("tomorrow 21:00", PlanGlance.ahead(at(13, 21), asEnd = false, from = at(12, 14), clock = clock))
    }

    /**
     * Two runs of the battery doing the same thing are said once, with both
     * times: Anders read "laddar batteriet ur" twice on 28 Oct 2026.
     */
    @Test
    fun twoRunsOfTheSameKindAreSaidOnce() = Words.withLanguage(Language.EN) {
        val start = at(12, 20)
        val battery = (0 until 8).map { i ->
            val w = if (i < 3 || i == 4 || i == 5) -480.0 else 0.0
            PlanEntry.Slot(startMs = start + i * QUARTER, durationMs = QUARTER, batteryW = w, reason = "expensive_import")
        }
        val entry = PlanEntry(battery = battery, charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false)
        val m = PlanGlance.live(entry, nowMs = start, zone = zone)
        assertEquals("now–20:45 and 21:00–21:30 battery discharges", m.summary)
        // Different moves keep a clause each.
        assertTrue(PlanGlance.live(night(), nowMs = at(12, 21, 30), zone = zone).summary.startsWith("22:00–23:30 battery charges · 01:00–04:45 car charges"))
    }

    /**
     * The lanes show the whole plan the box sent (Anders, 28 Oct 2026: "no
     * way to see the plan further ahead"): to its last slot or car window,
     * at least Now's twelve hours, never past the end of tomorrow.
     */
    @Test
    fun theLanesReachTheWholePlan() = Words.withLanguage(Language.EN) {
        val n = night()
        // The night plan runs to 12:00; it charges 10:00–11:00 tomorrow.
        val long = n.copy(
            timeZone = "Europe/Stockholm",
            battery = n.battery!!.map { s ->
                if (s.startMs >= at(13, 10) && s.startMs < at(13, 11)) PlanEntry.Slot(startMs = s.startMs, durationMs = s.durationMs, batteryW = 2_000.0, reason = "solar_surplus") else s
            },
        )
        assertEquals(at(13, 12), PlanGlance.reach(long, fromMs = at(12, 20), zone = zone))
        val whole = PlanGlance.live(long, nowMs = at(12, 20), zone = zone, whole = true)
        val now = PlanGlance.live(long, nowMs = at(12, 20), zone = zone)
        assertTrue(whole.toMs == at(13, 12) && now.toMs == at(13, 8))
        assertTrue(whole.events.any { it.kind == PlanGlance.Kind.CHARGE && it.startMs == at(13, 10) })
        assertFalse(now.events.any { it.startMs == at(13, 10) })
        assertEquals(whole.levels.isEmpty(), now.levels.isEmpty())
        // A short plan keeps twelve hours; a long one stops at tomorrow's end.
        val short = PlanEntry(battery = night().battery!!.take(4), charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false)
        assertEquals(at(13, 8), PlanGlance.reach(short, fromMs = at(12, 20), zone = zone))
        val far = PlanEntry(
            battery = listOf(PlanEntry.Slot(startMs = at(12, 20), durationMs = 60 * HOUR, batteryW = 0.0, reason = "idle")),
            charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false,
        )
        assertEquals(at(14, 0), PlanGlance.reach(far, fromMs = at(12, 20), zone = zone))
        // The finger reads a quarter anywhere on the lanes, past one turn too.
        val dial = PlanDial(plan = long, prices = null, nowMs = at(12, 20), untilMs = at(14, 0))
        assertEquals(112, dial.quarters.size)
        assertNotNull(dial.grid.index(atMs = at(13, 22)))
        // From midnight on the finger's clock names the day.
        assertEquals("23:45", dial.`when`(15))
        assertTrue(dial.`when`(16) == "TOMORROW 00:00" && dial.time(16) == "00:00")
        assertEquals(PlanDial.COUNT, PlanDial(plan = long, prices = null, nowMs = at(12, 20), untilMs = at(12, 23)).quarters.size)
    }

    /**
     * A row's times name tomorrow where the clock would mislead, as the
     * line does, now that the lanes reach into tomorrow evening.
     */
    @Test
    fun aRowNamesTomorrowWhereTheClockWouldMislead() = Words.withLanguage(Language.EN) {
        val m = PlanGlance.live(night(), nowMs = at(12, 14), zone = zone)
        assertEquals("tomorrow 21:00–22:30", m.times(PlanGlance.Event(kind = PlanGlance.Kind.CAR, startMs = at(13, 21), endMs = at(13, 22, 30))))
        assertEquals("23:15–24:00", m.times(PlanGlance.Event(kind = PlanGlance.Kind.CHARGE, startMs = at(12, 23, 15), endMs = at(13, 0))))
        assertEquals("now–15:00", m.times(PlanGlance.Event(kind = PlanGlance.Kind.DISCHARGE, startMs = at(12, 13), endMs = at(12, 15))))
        // The same clock time tomorrow would read as now.
        val eight = PlanGlance.live(night(), nowMs = at(12, 20), zone = zone)
        val again = PlanGlance.Event(kind = PlanGlance.Kind.DISCHARGE, startMs = at(13, 20), endMs = at(13, 22))
        assertEquals("tomorrow 20:00–22:00", eight.times(again))
        assertEquals("tomorrow 20–22", PlanGlance.range(again, at(12, 20), Clock(zone), ongoingIsNow = true))
    }

    /** A box that has sent no plan is not said to have made one at any time, new or old. */
    @Test
    fun whereThereIsNoPlanNoTimeIsGiven() = Words.withLanguage(Language.EN) {
        val none = night().copy(battery = null, charges = emptyList())
        val moments = PlanGlance.moments(read(none, readAtMs = at(12, 20)), nowMs = at(12, 20, 5), zone = zone)
        assertTrue(moments.any { it.state == PlanGlance.State.OLD })
        for (m in moments) {
            assertNull(m.ageText)
            assertEquals("No plan from your box yet", m.summary)
        }
    }

    /**
     * The widget never shows an old plan as if it held now: an hour after
     * the box made it, the moment goes grey, says how old it is, and stops
     * naming what happens "now".
     */
    @Test
    fun anOldPlanGoesGreyAndSaysSo() = Words.withLanguage(Language.EN) {
        val made = at(12, 20)
        val moments = PlanGlance.moments(read(night(), readAtMs = made), nowMs = at(12, 20, 5), zone = zone)
        assertEquals(PlanGlance.State.PLAN, moments.first().state)
        assertEquals("Planned 20:00", moments.first().ageText)
        assertEquals("Now", moments.first().nextWhen)
        // One moment falls exactly where the plan turns old.
        val turn = moments.firstOrNull { it.atMs == made + PlanGlance.STALE_AFTER_MS }
        assertEquals(PlanGlance.State.OLD, turn?.state)
        assertEquals(true, turn?.isGrey)
        assertEquals("Plan from 20:00 · open FTW", turn?.ageText)
        assertNull(turn?.next)
        assertNull(turn?.nextWhen)
        assertEquals(false, turn?.summary?.contains("now"))
        // Everything after that is old too.
        assertTrue(moments.filter { it.atMs >= made + PlanGlance.STALE_AFTER_MS }.all { it.state == PlanGlance.State.OLD })
        // Every edge ahead has its moment, in order, within the horizon.
        assertEquals(moments.map { it.atMs }.sorted(), moments.map { it.atMs })
        assertTrue(moments.any { it.atMs == at(13, 1) })
        assertTrue(moments.all { it.atMs <= at(12, 20, 5) + PlanGlance.HORIZON_MS })
    }

    /**
     * The widgets and the watch keep a kept plan's colours once it is
     * old, dated; only a box that could not plan is drawn in ink (Fredrik,
     * 23 Nov 2026: Hannes's widgets lost their colour an hour after he
     * closed the app). Other glances colour by it on the same terms.
     */
    @Test
    fun anOldPlanKeepsItsColours() = Words.withLanguage(Language.EN) {
        val made = at(12, 20)
        val recent = PlanGlance.moment(read(night(), readAtMs = made), atMs = made + 60_000, zone = zone)
        val old = PlanGlance.moment(read(night(), readAtMs = made), atMs = made + PlanGlance.STALE_AFTER_MS, zone = zone)
        assertFalse(recent.drawsInk)
        assertEquals(PlanGlance.State.OLD, old.state)
        assertFalse(old.drawsInk)
        assertEquals("Plan from 20:00 · open FTW", old.ageText)
        val stale = night().copy(boxStale = true)
        assertTrue(PlanGlance.moment(read(stale, readAtMs = made, srcState = SourceState.STALE), atMs = made, zone = zone).drawsInk)
        assertTrue(PlanGlance.moment(null, atMs = made, zone = zone).drawsInk)

        assertEquals(night(), PlanGlance.inColour(read(night(), readAtMs = made), atMs = made + PlanGlance.STALE_AFTER_MS - 60_000))
        assertEquals(night(), PlanGlance.inColour(read(night(), readAtMs = made), atMs = made + PlanGlance.STALE_AFTER_MS))
        assertEquals(night(), PlanGlance.inColour(read(night(), readAtMs = made), atMs = made + 20 * 3_600_000))
        assertNull(PlanGlance.inColour(read(night(), readAtMs = made, srcState = SourceState.STALE), atMs = made))
        assertNull(PlanGlance.inColour(null, atMs = made))
    }

    /**
     * Where most of what the battery gives leaves the home, the lanes
     * draw it in the grid's colour, as Now's strip does: touching
     * quarters are one stretch, and a quarter whose power covers the
     * home keeps its gold.
     */
    @Test
    fun theLanesKnowWhereTheBatterySells() {
        // 20:00–20:30 the home sells most of what the battery gives,
        // 20:30–20:45 a little, 20:45–21:15 most again.
        val grid = listOf(-2_000.0, -1_800.0, -300.0, -1_000.0, -1_700.0)
        val entry = night().let { n -> n.copy(battery = n.battery?.mapIndexed { i, s -> if (i < grid.size) s.copy(gridW = grid[i]) else s }) }
        val m = PlanGlance.moment(read(entry, readAtMs = at(12, 20)), atMs = at(12, 20), zone = zone)
        assertEquals(listOf(PlanEntry.Span(at(12, 20), at(12, 20, 30)), PlanEntry.Span(at(12, 20, 45), at(12, 21, 15))), m.sold)
        // From 20:10 on, the first stretch starts at now.
        val later = PlanGlance.moment(read(entry, readAtMs = at(12, 20)), atMs = at(12, 20, 10), zone = zone)
        assertEquals(PlanEntry.Span(at(12, 20, 10), at(12, 20, 30)), later.sold.firstOrNull())
        // A plan that sells nothing has no stretch.
        assertTrue(PlanGlance.moment(read(night(), readAtMs = at(12, 20)), atMs = at(12, 20), zone = zone).sold.isEmpty())
        // The lane cuts the run where selling starts and stops.
        val run = m.events.first { it.kind == PlanGlance.Kind.DISCHARGE }
        assertEquals(
            listOf(PlanEntry.Span(at(12, 20), at(12, 20, 30)), PlanEntry.Span(at(12, 20, 30), at(12, 20, 45)), PlanEntry.Span(at(12, 20, 45), at(12, 21, 15))),
            m.parts(run).map { it.span },
        )
        assertEquals(listOf(true, false, true), m.parts(run).map { it.sells })
        val charge = m.events.first { it.kind == PlanGlance.Kind.CHARGE }
        assertEquals(listOf(false), m.parts(charge).map { it.sells })
    }

    /**
     * A plan from a box this phone cannot reach is old at once, however
     * fresh: the box may have planned again since. Grey, dated, no "now".
     */
    @Test
    fun aPlanFromABoxOutOfReachIsOldAtOnce() = Words.withLanguage(Language.EN) {
        val made = at(12, 20)
        val reached = PlanGlance.kept(night(), readAtMs = made, nowMs = at(12, 20, 5), zone = zone)
        assertEquals(PlanGlance.State.PLAN, reached.state)
        val away = PlanGlance.kept(night(), readAtMs = made, nowMs = at(12, 20, 5), unreachable = true, zone = zone)
        assertEquals(PlanGlance.State.OLD, away.state)
        assertTrue(away.isGrey)
        assertNull(away.nextWhen)
        assertFalse(away.summary.contains("now"))
    }

    @Test
    fun aPlanTheBoxCouldNotMakeIsSaidAsSuch() = Words.withLanguage(Language.EN) {
        val entry = night().copy(boxStale = true)
        val m = PlanGlance.moment(read(entry, readAtMs = at(12, 20), srcState = SourceState.STALE), atMs = at(12, 20, 1), zone = zone)
        assertEquals(PlanGlance.State.BOX_STALE, m.state)
        assertTrue(m.isGrey)
        assertNull(m.next)
        assertEquals("Your box couldn't plan ahead · it runs on safe defaults", m.summary)
    }

    @Test
    fun noRecordSendsTheReaderToTheApp() = Words.withLanguage(Language.EN) {
        val m = PlanGlance.moments(null, nowMs = at(12, 20), zone = zone)
        assertEquals(1, m.size)
        assertEquals(PlanGlance.State.NOTHING, m[0].state)
        assertEquals("Open FTW to see the plan", m[0].summary)
        // No plan yet is not "nothing planned".
        val empty = PlanEntry(battery = null, charges = emptyList(), prices = night().prices, currency = "SEK", boxStale = false)
        assertEquals("No plan from your box yet", PlanGlance.live(empty, nowMs = at(12, 20), zone = zone).summary)
        val resting = PlanEntry(battery = emptyList(), charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false)
        assertEquals("Nothing planned for 12 hours", PlanGlance.live(resting, nowMs = at(12, 20), zone = zone).summary)
    }

    /**
     * A widget reads the clock the way the home does: the zone the box
     * names travels in the record, whatever zone the phone is in.
     */
    @Test
    fun theClockIsTheHouseholds() = Words.withLanguage(Language.EN) {
        val entry = night().copy(timeZone = "Europe/Helsinki")
        val m = PlanGlance.live(entry, nowMs = at(12, 20))
        assertEquals("Europe/Helsinki", m.timeZone.id)
        // 21:15 in Stockholm is 22:15 in Helsinki.
        assertTrue(m.summary.startsWith("now–22:15 battery discharges"))
        assertEquals("until 22:15", m.nextUntil)
        // A record from before the zone was kept reads as the phone's.
        assertEquals(ZoneId.systemDefault(), householdZone(null))
        assertEquals(ZoneId.systemDefault(), householdZone("Nowhere/Bogus"))
        assertEquals("Asia/Tokyo", householdZone("Asia/Tokyo").id)
    }

    /**
     * A car that charges in several windows toward one goal (Erik, 31 Oct
     * 2026): a quarter now and the night later, toward 100 % by Tuesday
     * 17:00. Seen on Monday at 13:30.
     */
    fun steps(goalMs: Double?): PlanEntry = PlanEntry(
        battery = emptyList(),
        charges = listOf(
            PlanEntry.Charge(loadpointID = "garage", fromMs = at(12, 14), toMs = at(12, 14, 15), energyWh = 2_750.0, targetPct = 100.0, goalMs = goalMs),
            PlanEntry.Charge(loadpointID = "garage", fromMs = at(13, 1), toMs = at(13, 5), energyWh = 44_000.0, targetPct = 100.0, goalMs = goalMs),
        ),
        prices = emptyList(), currency = "SEK", boxStale = false,
    )

    /**
     * A window with more after it does not say "to 100 %": the car is not
     * there when it ends. It says the goal is still ahead, and when.
     */
    @Test
    fun aWindowOnTheWaySaysTheGoalIsAhead() = Words.withLanguage(Language.EN) {
        val entry = steps(goalMs = at(13, 17))
        val events = PlanGlance.events(entry, fromMs = at(12, 13, 30), toMs = at(13, 8)).filter { it.kind == PlanGlance.Kind.CAR }
        assertEquals(listOf(true, false), events.map { it.chargesAgain })
        val m = PlanGlance.live(entry, nowMs = at(12, 13, 30), zone = zone)
        assertEquals("Car charges 14:00–14:15 and later, toward 100 % by Tue 17:00. Then the car charges 01:00, to 100 %.", m.nextText)
        assertEquals(listOf("Car charges 14:00–14:15 and later, toward 100 % by Tue 17:00."), m.story.map { it.plain })
        assertEquals("14:00–14:15 car charges toward 100 %", m.summary)
        assertEquals("Car charges toward 100 %", m.nextWhat)
        // Under way, it says until when.
        val under = PlanGlance.live(entry, nowMs = at(12, 14, 5), zone = zone)
        assertTrue(under.nextText.startsWith("Car charges until 14:15 and later, toward 100 % by Tue 17:00."))
        // Once the last window is all that is left, it goes to the goal.
        val last = PlanGlance.live(entry, nowMs = at(12, 20), zone = zone)
        assertEquals("Car charges 01:00–05:00, to 100 %.", last.nextText)
        assertEquals("Car charges to 100 %", last.nextWhat)
    }

    /**
     * A goal later today has its clock alone; a box that sent no deadline
     * still says the goal is ahead.
     */
    @Test
    fun theGoalsTimeIsSaidAsTheClockReadsIt() = Words.withLanguage(Language.EN) {
        val today = PlanGlance.live(steps(goalMs = at(12, 23)), nowMs = at(12, 13, 30), zone = zone)
        assertTrue(today.nextText.startsWith("Car charges 14:00–14:15 and later, toward 100 % by 23:00."))
        val none = PlanGlance.live(steps(goalMs = null), nowMs = at(12, 13, 30), zone = zone)
        assertTrue(none.nextText.startsWith("Car charges 14:00–14:15 and later, toward 100 %."))
        // A deadline already behind the window is not repeated as one ahead.
        val gone = PlanGlance.live(steps(goalMs = at(12, 13)), nowMs = at(12, 13, 30), zone = zone)
        assertTrue(gone.nextText.startsWith("Car charges 14:00–14:15 and later, toward 100 %."))
    }

    /** Another charger's windows are not this car's: each car's last window is its own. */
    @Test
    fun eachCarHasItsOwnLastWindow() {
        val base = steps(goalMs = at(13, 17))
        val charges = base.charges.toMutableList()
        charges.add(1, PlanEntry.Charge(loadpointID = "drive", fromMs = at(12, 22), toMs = at(12, 23), energyWh = 11_000.0, targetPct = 80.0))
        val entry = base.copy(charges = charges)
        assertEquals(listOf(true, false, false), entry.charges.map { entry.chargesAgain(it) })
    }

    /** Every sentence has Swedish, with as many blanks as the English. */
    @Test
    fun everyWordHasSwedish() {
        val sv = StringsTables.sv("Plan")
        for (word in PlanWord.entries) {
            val swedish = assertNotNull(sv[word.raw], "no Swedish for \"${word.raw}\"")
            assertTrue(swedish.isNotEmpty())
            assertEquals(word.raw.split("%@").size, swedish.split("%@").size, word.raw)
        }
        // The table the app speaks is the file.
        assertEquals(sv, PlanWord.sv)
        assertNotEquals(0, sv.size)
    }

    companion object {
        const val QUARTER: Double = 900_000.0
        const val HOUR: Double = 3_600_000.0
    }
}

