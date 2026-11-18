package energy.ftw.shared.charts

import energy.ftw.shared.Clock
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PlanGlanceTests
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.Words
import energy.ftw.shared.Words.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Now's plan strip: the next twelve hours as 48 quarters, the sentence
 * under it and what a finger reads. The plan is `PlanGlanceTests.night()`:
 * from Monday 20:00 the battery discharges until 21:15, stores 22:00 to
 * 23:30 and gives power 06:00 to 08:00; the car charges 01:00 to 04:45
 * toward 80 %; power costs 30 öre 02–04, 160 öre 17–21 and 06–09, and
 * 70 öre otherwise. Stockholm's clock, English words. Ported from
 * FTWSharedTests/PlanStripTests.swift.
 */
class PlanStripTests {
    private val glance = PlanGlanceTests()
    private val zone get() = glance.zone

    private fun at(day: Int, hour: Int, minute: Int = 0): Double = glance.at(day, hour, minute)

    private fun strip(at: Double, hasCar: Boolean = true): PlanStrip {
        val entry = glance.night()
        return PlanStrip.build(entry, moment = PlanGlance.live(entry, nowMs = at, zone = zone), hasCar = hasCar)
    }

    private fun build(entry: PlanEntry, t: Double): PlanStrip = PlanStrip.build(entry, moment = PlanGlance.live(entry, nowMs = t, zone = zone), hasCar = true)

    private fun characters(s: String): Int = s.codePointCount(0, s.length)

    @Test
    fun fortyEightQuartersFromTheOneRunningNow() = Words.withLanguage(Language.EN) {
        val s = strip(at = at(12, 20, 5))
        assertEquals(48, s.grid.count)
        assertEquals(at(12, 20), s.grid.firstMs)
        assertEquals(at(13, 8), s.grid.toMs)
        assertEquals(at(12, 20, 5), s.nowMs)
        assertTrue(s.readouts.size == 48 && s.minor.size == 48 && s.battery.size == 48 && s.car.size == 48)
    }

    /**
     * Each lane draws one shape per stretch of equal quarters, so a run has
     * no seams; a quarter in which the battery waits ends a run.
     */
    @Test
    fun theLanesAreRunsOfEqualQuarters() = Words.withLanguage(Language.EN) {
        val s = strip(at = at(12, 20, 5))
        assertEquals(
            listOf(
                PlanStrip.Run(first = 0, count = 5, value = PlanStrip.Battery.GIVES),
                PlanStrip.Run(first = 8, count = 6, value = PlanStrip.Battery.STORES),
                PlanStrip.Run(first = 40, count = 8, value = PlanStrip.Battery.GIVES),
            ),
            s.batteryRuns,
        )
        // 01:00 is quarter 20, and the last quarter before 04:45 is 34.
        assertEquals(listOf(PlanStrip.Run(first = 20, count = 15, value = true)), s.carRuns)
        assertEquals(mapOf(34 to 80.0), s.goals)
        assertTrue(s.hasCar)
    }

    /**
     * A window on the way to the goal is a car run with no goal mark: the
     * mark sits once, where the last window ends.
     */
    @Test
    fun theGoalIsMarkedOnce() = Words.withLanguage(Language.EN) {
        val night = glance.night()
        val entry = night.copy(charges = listOf(PlanEntry.Charge(loadpointID = "garage", fromMs = at(12, 21), toMs = at(12, 21, 30), energyWh = 5_500.0, targetPct = 80.0)) + night.charges)
        val s = build(entry, at(12, 20, 5))
        assertEquals(listOf(PlanStrip.Run(first = 4, count = 2, value = true), PlanStrip.Run(first = 20, count = 15, value = true)), s.carRuns)
        assertEquals(mapOf(34 to 80.0), s.goals)
    }

    /**
     * The price stands on zero under a round top, and equal prices are one
     * bar: 160 öre reaches four fifths of a 200 öre top, so 30 öre is a
     * fifth of 160, as it is, not the floor against the roof.
     */
    @Test
    fun thePriceStandsOnZeroInRuns() = Words.withLanguage(Language.EN) {
        val s = strip(at = at(12, 20, 5))
        assertEquals(listOf(160.0, 70.0, 30.0, 70.0, 160.0), s.priceRuns.map { it.value })
        assertEquals(listOf(4, 20, 8, 8, 8), s.priceRuns.map { it.count })
        assertTrue(s.scale.top == 200.0 && s.scale.bottom == 0.0 && s.scale.lines == listOf(100.0, 200.0))
        assertTrue(s.scale.fraction(160.0) == 0.8 && s.scale.fraction(30.0) == 0.15)
        // The price now carries on as the dashed line.
        assertEquals(160.0, s.nowMinor)
        // Ink by thirds of the window's range: 30 cheap, 70 cheap, 160 dear.
        assertTrue(s.thirds[0] == PriceChart.Third.DEAR && s.thirds[5] == PriceChart.Third.CHEAP && s.thirds[24] == PriceChart.Third.CHEAP)
        // A flat window is the middle third, not the cheap one.
        assertEquals(PriceChart.Third.MIDDLE, PlanStrip.third(70.0, lo = 70.0, hi = 70.0))
    }

    /**
     * Each battery run and car window is a pass a tap can choose, with the
     * three figures under the strip: when, what it does to the level, and
     * the price it meets.
     */
    @Test
    fun thePassesAndTheirFigures() = Words.withLanguage(Language.EN) {
        val s = strip(at = at(12, 20, 5))
        assertEquals(listOf(PlanPass.Kind.GIVES, PlanPass.Kind.STORES, PlanPass.Kind.CAR, PlanPass.Kind.GIVES), s.passes.map { it.kind })
        val gives = s.passes[0]
        assertTrue(gives.first == 0 && gives.last == 4)
        assertEquals(listOf("BATTERY", "LEVEL", "TOP PRICE"), gives.figures.map { it.title })
        assertEquals(listOf("Discharges", "—", "160 öre"), gives.figures.map { it.value })
        // From now on: ten minutes of the first quarter and four more at
        // 1.8 kW.
        assertEquals(listOf("until 21:15", "2.1 kWh in all", "during the pass"), gives.figures.map { it.sub })
        assertEquals(PlanPass.Figure.Tint.GIVES, gives.figures[0].tint)
        val stores = s.passes[1]
        assertEquals(listOf("Charges", "—", "70 öre"), stores.figures.map { it.value })
        assertEquals(listOf("22:00–23:30", "4.5 kWh in all", "from the grid"), stores.figures.map { it.sub })
        assertEquals(PlanPass.Figure.Tint.STORES, stores.figures[0].tint)
        // 01:00–04:45: an hour at 70, two at 30 and three quarters at 70.
        val car = s.passes[2]
        assertEquals(listOf("CAR", "GOAL", "AVG PRICE"), car.figures.map { it.title })
        assertTrue(car.figures[0].value == "Charges" && car.figures[0].sub == "01:00–04:45")
        assertEquals(PlanGlance.percent(80.0), car.figures[1].value)
        assertTrue(car.figures[2].value == "49 öre" && car.figures[2].sub == "42 kWh")
        assertTrue(car.spoken.startsWith("Car charges, 01:00 until 04:45"))
        assertEquals(gives, PlanPass.opening(s.passes))
    }

    /**
     * The level figure says where a run starts and where it ends. The plan
     * holds no level for now, so a run under way starts from the battery's
     * reading; a later run from the plan's level before it.
     */
    @Test
    fun theLevelRunsFromWhereTheBatteryIs() = Words.withLanguage(Language.EN) {
        val night = glance.night()
        val entry = night.copy(battery = night.battery!!.mapIndexed { i, s -> s.copy(levelPct = 60.0 - i) })
        val s = build(entry, at(12, 20, 5))
        val gives = s.passes[0]
        val stores = s.passes[1]
        val end = assertNotNull(entry.battery!!.lastOrNull { it.startMs < at(12, 21, 15) }?.levelPct)
        assertEquals("→ " + PlanGlance.percent(end), gives.figures[1].value)
        assertEquals("58 → " + PlanGlance.percent(end), gives.figures(levelNow = 58.4)[1].value)
        assertEquals(gives.figures, gives.figures(levelNow = null))
        // A run still to come keeps the plan's level before it.
        assertTrue(stores.figures[1].value.contains(" → "))
        assertEquals(stores.figures, stores.figures(levelNow = 12.0))
    }

    /**
     * The home sells what the battery gives beyond its own use, and no more
     * than the battery gives: the sun covers the home first.
     */
    @Test
    fun theBatterySellsWhatLeavesTheHome() {
        fun slot(battery: Double, grid: Double?): PlanEntry.Slot = PlanEntry.Slot(startMs = 0.0, durationMs = 900_000.0, batteryW = battery, reason = "test", gridW = grid)
        assertTrue(slot(-5_000.0, -3_500.0).soldW == 3_500.0 && slot(-5_000.0, -3_500.0).sells)
        assertEquals(5_000.0, slot(-5_000.0, -6_000.0).soldW)
        assertTrue(slot(-5_000.0, -1_000.0).soldW == 1_000.0 && !slot(-5_000.0, -1_000.0).sells)
        assertTrue(slot(-5_000.0, -2_500.0).sells)
        assertEquals(0.0, slot(-2_000.0, 300.0).soldW)
        assertEquals(0.0, slot(-2_000.0, -60.0).soldW)
        assertTrue(slot(3_000.0, -1_000.0).soldW == 0.0 && !slot(3_000.0, -1_000.0).sells)
        assertEquals(0.0, slot(-2_000.0, null).soldW)
    }

    /** A quarter in which most of what the battery gives leaves the home is a run of its own, and a finger reads it. */
    @Test
    fun aQuarterThatSellsIsARunOfItsOwn() = Words.withLanguage(Language.EN) {
        val night = glance.night()
        val entry = night.copy(battery = night.battery!!.mapIndexed { i, s -> if (i < 3) s.copy(gridW = -1_200.0) else if (i == 3) s.copy(gridW = -400.0) else s })
        val s = build(entry, at(12, 20, 5))
        assertEquals(
            listOf(PlanStrip.Run(first = 0, count = 3, value = PlanStrip.Battery.SELLS), PlanStrip.Run(first = 3, count = 2, value = PlanStrip.Battery.GIVES)),
            s.batteryRuns.take(2),
        )
        assertEquals("20:00 · 160 öre · discharges and sells", s.readouts[0])
        assertEquals("20:45 · 160 öre · discharges", s.readouts[3])
        // One run of the battery, one pass.
        assertTrue(s.passes.first().kind == PlanPass.Kind.GIVES && s.passes.first().first == 0 && s.passes.first().last == 4)
    }

    /** A run that stores spare sun buys nothing, and says so. */
    @Test
    fun aRunOnSpareSunBuysNothing() = Words.withLanguage(Language.EN) {
        val night = glance.night()
        val entry = night.copy(battery = night.battery!!.map { if (it.batteryW > 100) it.copy(reason = "solar_surplus") else it })
        val s = build(entry, at(12, 20, 5))
        assertEquals("SOURCE", s.passes[1].figures[2].title)
        assertTrue(s.passes[1].figures[2].value == "The sun" && s.passes[1].figures[2].sub == "nothing bought")
    }

    /**
     * Under a finger the line and the header say the quarter's price in
     * whole öre, the same figure in both places.
     */
    @Test
    fun aFingerReadsTheQuarterAndBumpsOnItsLandmarks() = Words.withLanguage(Language.EN) {
        val s = strip(at = at(12, 20, 5))
        assertEquals("20:00 · 160 öre · discharges", s.readouts[0])
        assertEquals("21:15 · 70 öre · waits", s.readouts[5])
        assertEquals("22:00 · 70 öre · charges", s.readouts[8])
        assertEquals("02:00 · 30 öre · waits · car charges", s.readouts[24])
        assertEquals("04:30 · 70 öre · waits · car at 80 %", s.readouts[34])
        assertEquals(48, s.quarters.size)
        // The header over the strip says the same without the time and price.
        assertEquals(PlanStrip.Quarter(time = "20:00", price = "160", doing = "discharges"), s.quarters[0])
        assertEquals(PlanStrip.Quarter(time = "02:00", price = "30", doing = "waits · car charges"), s.quarters[24])
        for ((q, line) in s.quarters.zip(s.readouts)) {
            assertTrue(line.startsWith("${q.time} · ${q.price ?: ""} öre"))
        }
        // Now and both ends, the cheapest two hours' edges, the car's goal.
        assertEquals(setOf(0, 47, 24, 31, 34), s.landmarks)
    }

    @Test
    fun hoursEveryThreeOnTheWallClock() = Words.withLanguage(Language.EN) {
        val s = strip(at = at(12, 20, 5))
        assertEquals(listOf("21", "00", "03", "06"), s.hours.map { it.label })
        assertEquals(at(12, 21), s.hours.first().ms)
    }

    /**
     * From the cache the header says when the box made the plan; an hour on
     * it says the plan is old and every mark goes grey.
     */
    @Test
    fun theHeaderDatesAKeptPlanAndGreysAnOldOne() = Words.withLanguage(Language.EN) {
        val entry = glance.night()
        assertEquals("NEXT 12 H", strip(at = at(12, 20, 5)).kicker)
        val kept = PlanStrip.build(entry, moment = PlanGlance.kept(entry, readAtMs = at(12, 20), nowMs = at(12, 20, 30), zone = zone), hasCar = true)
        assertEquals("PLANNED 20:00", kept.kicker)
        assertFalse(kept.grey)
        val old = PlanStrip.build(entry, moment = PlanGlance.kept(entry, readAtMs = at(12, 20), nowMs = at(12, 21, 30), zone = zone), hasCar = true)
        assertEquals("OLD PLAN · 20:00", old.kicker)
        assertTrue(old.grey)
    }

    /**
     * No plan yet: no lanes and no battery word under a finger, never
     * "waits", which would be a claim about a plan nobody sent.
     */
    @Test
    fun noPlanDrawsNoLanes() = Words.withLanguage(Language.EN) {
        val entry = glance.night().copy(battery = null, charges = emptyList())
        val s = PlanStrip.build(entry, moment = PlanGlance.waiting(entry, nowMs = at(12, 20, 5), zone = zone), hasCar = false)
        assertTrue(s.batteryRuns.isEmpty() && s.carRuns.isEmpty())
        assertFalse(s.hasCar)
        assertEquals("20:00 · 160 öre", s.readouts[0])
        assertTrue(s.grey)
    }

    // The sentence under the strip

    /**
     * The next thing and why, then the one after it and why: the price that
     * drives it, or the car's goal.
     */
    @Test
    fun theSentenceSaysTheNextThingWhyAndWhatFollows() = Words.withLanguage(Language.EN) {
        fun next(t: Double): String = PlanGlance.live(glance.night(), nowMs = t, zone = zone).nextText
        // Under way: until when and why, then the next move and why.
        assertEquals("Battery discharges until 21:15, when power costs up to 160 öre. Then charges 22:00 for 70.0 öre.", next(at(12, 20, 5)))
        // To come: when it runs; the next subject is named.
        assertEquals("Battery charges 22:00–23:30 for 70.0 öre. Then the car charges 01:00, to 80 %.", next(at(12, 21, 30)))
        assertEquals("Car charges 01:00–04:45, to 80 %. Then the battery discharges 06:00, when power costs up to 160 öre.", next(at(12, 23, 45)))
        assertEquals("Car charges until 04:45, to 80 %. Then the battery discharges 06:00, when power costs up to 160 öre.", next(at(13, 2)))
        // The last thing in the plan stands alone.
        assertEquals("Battery discharges until 08:00, when power costs up to 160 öre.", next(at(13, 7)))
    }

    /**
     * Too long for its two lines, the sentence drops its later clauses, one
     * at a time, never ending in "…": the next thing alone, then without
     * where it leaves the battery, then without its reason.
     */
    @Test
    fun theSentenceHasShorterFormsThatDropLaterClauses() = Words.withLanguage(Language.EN) {
        val entry = glance.night()
        val m = PlanGlance.live(entry, nowMs = at(12, 20, 5), zone = zone)
        assertEquals(listOf("Battery discharges until 21:15, when power costs up to 160 öre.", "Battery discharges until 21:15."), m.nextShorter)
        // A level that is news is the second thing to go.
        val last = PlanGlance.live(withLevels(), nowMs = at(13, 6, 5), zone = zone)
        assertEquals("Battery discharges until 08:00, when power costs up to 160 öre, and leaves 52 %.", last.nextText)
        assertEquals(listOf("Battery discharges until 08:00, when power costs up to 160 öre.", "Battery discharges until 08:00."), last.nextShorter)
        // Each form is shorter than the one before.
        var t = at(12, 20)
        while (t < at(13, 8)) {
            val n = PlanGlance.live(entry, nowMs = t, zone = zone)
            val forms = listOf(n.nextText) + n.nextShorter
            assertTrue(forms.zip(forms.drop(1)).all { (a, b) -> characters(a) > characters(b) }, "$forms")
            assertTrue(forms.all { !it.endsWith("…") })
            t += 15 * 60_000
        }
        // A sentence about no plan has nothing to drop.
        assertTrue(PlanGlance.waiting(entry, nowMs = at(12, 20), zone = zone).nextShorter.isEmpty())
    }

    @Test
    fun anOldPlanNeverSaysUntil() = Words.withLanguage(Language.EN) {
        val m = PlanGlance.kept(glance.night(), readAtMs = at(12, 18), nowMs = at(12, 20, 5), zone = zone)
        assertEquals(PlanGlance.State.OLD, m.state)
        assertEquals("Battery discharges 20:05–21:15, when power costs up to 160 öre. Then charges 22:00 for 70.0 öre.", m.nextText)
    }

    /** Each reason says what drives the move; one with nothing to show leaves the clause bare. */
    @Test
    fun theReasonIsWhatDrivesTheMove() = Words.withLanguage(Language.EN) {
        val entry = glance.night()
        val clock = Clock(zone)
        fun said(kind: PlanGlance.Kind, reason: String, from: Double = at(12, 22), to: Double = at(12, 23)): String {
            val e = PlanGlance.Event(kind = kind, startMs = from, endMs = to, reason = reason)
            return PlanGlance.clause(e, entry, at(12, 20), clock, ongoingIsNow = true).plain
        }
        assertEquals("Battery charges 22:00–23:00 from spare sun.", said(PlanGlance.Kind.CHARGE, "solar_surplus"))
        assertEquals("Battery discharges 22:00–23:00, as selling pays.", said(PlanGlance.Kind.DISCHARGE, "export_paid"))
        assertEquals("Battery discharges 22:00–23:00 to hold the grid limit.", said(PlanGlance.Kind.DISCHARGE, "peak_shaving"))
        assertEquals("Battery charges 02:00–04:00 for 30.0 öre.", said(PlanGlance.Kind.CHARGE, "cheap_import", from = at(13, 2), to = at(13, 4)))
        // No price under it: no reason with a number.
        assertEquals("Battery discharges 02:00–03:00.", said(PlanGlance.Kind.DISCHARGE, "expensive_import", from = at(14, 2), to = at(14, 3)))
        val paid = entry.copy(prices = entry.prices.map { PriceSlot(startMs = it.startMs, durationMs = it.durationMs, spotMinor = -20.0, totalMinor = -5.0) })
        val e = PlanGlance.Event(kind = PlanGlance.Kind.CHARGE, startMs = at(12, 22), endMs = at(12, 23), reason = "cheap_import")
        assertEquals("Battery charges 22:00–23:00, when you are paid to use power.", PlanGlance.clause(e, paid, at(12, 20), clock, ongoingIsNow = true).plain)
    }

    /** Under the dial: the battery's next two moves and the car's charge, in order, each with its verb marked for its colour. */
    @Test
    fun theStoryUnderTheDial() = Words.withLanguage(Language.EN) {
        val m = PlanGlance.live(glance.night(), nowMs = at(12, 20, 5), zone = zone)
        assertEquals(listOf(PlanGlance.Kind.DISCHARGE, PlanGlance.Kind.CHARGE, PlanGlance.Kind.CAR), m.story.map { it.kind })
        assertEquals(
            listOf(
                "Battery discharges until 21:15, when power costs up to 160 öre.",
                "Battery charges 22:00–23:30 for 70.0 öre.",
                "Car charges 01:00–04:45, to 80 %.",
            ),
            m.story.map { it.plain },
        )
        assertEquals(listOf("Battery ", "discharges", " until 21:15, when power costs up to 160 öre."), m.story[0].parts)
        // Nothing to tell before the box has answered.
        assertTrue(PlanGlance.waiting(glance.night(), nowMs = at(12, 20), zone = zone).story.isEmpty())
    }

    @Test
    fun theSentenceBeforeAndWithoutAPlan() = Words.withLanguage(Language.EN) {
        var entry = glance.night()
        assertEquals("Reading the plan from your box…", PlanGlance.waiting(entry, nowMs = at(12, 20), zone = zone).nextText)
        entry = entry.copy(battery = emptyList(), charges = emptyList())
        assertEquals("Nothing planned for 12 hours", PlanGlance.live(entry, nowMs = at(12, 20), zone = zone).nextText)
        entry = entry.copy(battery = null)
        assertEquals("No plan from your box yet", PlanGlance.live(entry, nowMs = at(12, 20), zone = zone).nextText)
        entry = entry.copy(boxStale = true, battery = glance.night().battery)
        assertEquals("Your box couldn't plan ahead · it runs on safe defaults", PlanGlance.live(entry, nowMs = at(12, 20), zone = zone).nextText)
    }

    /**
     * The box starts its plan the moment it makes it, so the first slot
     * begins inside the quarter running now. That quarter still says what
     * the battery does.
     */
    @Test
    fun theQuarterRunningNowReadsAPlanMadeInsideIt() = Words.withLanguage(Language.EN) {
        val night = glance.night()
        val made = at(12, 20, 7)
        val entry = night.copy(
            battery = night.battery?.let { slots ->
                listOf(PlanEntry.Slot(startMs = made, durationMs = at(12, 20, 15) - made, batteryW = -1_800.0, reason = "expensive_import")) + slots.drop(1)
            },
        )
        val s = build(entry, at(12, 20, 7))
        assertEquals(PlanStrip.Battery.GIVES, s.battery[0])
        assertEquals("20:00 · 160 öre · discharges", s.readouts[0])
        assertEquals(PlanStrip.Run(first = 0, count = 5, value = PlanStrip.Battery.GIVES), s.batteryRuns.first())
    }

    // Where the plan leaves the battery

    /**
     * `night()` with levels: 80 % falling to 62 % by 21:15, rising to 100 %
     * by 23:30, waiting, then falling to 52 % by 08:00.
     */
    private fun withLevels(): PlanEntry {
        val night = glance.night()
        var level = 80.0
        return night.copy(
            battery = night.battery?.map { s ->
                level = if (s.batteryW > 100) minOf(100.0, level + 7) else if (s.batteryW < -100) maxOf(20.0, level - (if (s.startMs >= at(13, 6)) 6.0 else 3.6)) else level
                s.copy(levelPct = level)
            },
        )
    }

    @Test
    fun aFingerReadsWhereTheBatteryIs() = Words.withLanguage(Language.EN) {
        val s = build(withLevels(), at(12, 20, 5))
        assertEquals("20:00 · 160 öre · discharges · 76 %", s.readouts[0])
        assertEquals("23:15 · 70 öre · charges · 100 %", s.readouts[13])
    }

    /**
     * Under the dial each battery move says where it leaves the battery; on
     * Now only when that is the news: the lowest point ahead, or full.
     */
    @Test
    fun theLevelIsSaidWhereItMatters() = Words.withLanguage(Language.EN) {
        val entry = withLevels()
        val m = PlanGlance.live(entry, nowMs = at(12, 20, 5), zone = zone)
        assertEquals(
            listOf(
                "Battery discharges until 21:15, when power costs up to 160 öre, and leaves 62 %.",
                "Battery charges 22:00–23:30 for 70.0 öre, and reaches 100 %.",
                "Car charges 01:00–04:45, to 80 %.",
            ),
            m.story.map { it.plain },
        )
        // 62 % is not the lowest ahead (52 % by 08:00), so Now leaves it out.
        assertEquals("Battery discharges until 21:15, when power costs up to 160 öre. Then charges 22:00 for 70.0 öre.", m.nextText)
        // Filling up is news.
        assertTrue(PlanGlance.live(entry, nowMs = at(12, 22, 5), zone = zone).nextText.startsWith("Battery charges until 23:30 for 70.0 öre, and reaches 100 %."))
        // So is the run that empties it to the lowest point ahead.
        assertEquals("Battery discharges until 08:00, when power costs up to 160 öre, and leaves 52 %.", PlanGlance.live(entry, nowMs = at(13, 6, 5), zone = zone).nextText)
        // The lanes' ghost line: one point at each slot's end ahead.
        assertEquals(PlanGlance.LevelPoint(ms = at(12, 20, 15), pct = 76.4), m.levels.first())
        assertEquals(49, m.levels.size)
        // A plan with no levels says nothing about them.
        assertTrue(PlanGlance.live(glance.night(), nowMs = at(12, 20, 5), zone = zone).levels.isEmpty())
    }

    /** A quarter the market has not priced is a stub, never a level. */
    @Test
    fun unpricedQuartersAreStubs() = Words.withLanguage(Language.EN) {
        val night = glance.night()
        val entry = night.copy(prices = night.prices.filter { it.startMs < at(13, 4) })
        val s = build(entry, at(12, 20, 5))
        // 04:00 is quarter 32; the window runs to 08:00.
        assertEquals(listOf(PlanStrip.Run(first = 32, count = 16, value = true)), s.pending)
        assertTrue(s.minor[31] != null && s.minor[32] == null)
        assertTrue(strip(at = at(12, 20, 5)).pending.isEmpty())
    }

    // What a new plan moved

    /** `night()` with the charging moved from 22:00 to 02:00. */
    private fun movedCharge(): PlanEntry {
        val night = glance.night()
        return night.copy(
            battery = night.battery?.map { s ->
                when {
                    s.startMs >= at(12, 22) && s.startMs < at(12, 23, 30) -> s.copy(batteryW = 40.0)
                    s.startMs >= at(13, 2) && s.startMs < at(13, 3, 30) -> s.copy(batteryW = 3_000.0)
                    else -> s
                }
            },
        )
    }

    @Test
    fun aNewPlanSaysWhatItMoved() = Words.withLanguage(Language.EN) {
        val old = glance.night()
        val new = movedCharge()
        assertEquals("New plan 20:05: charges 02:00 instead of 22:00.", PlanGlance.moved(old, new, atMs = at(12, 20, 5), zone = zone))
        // Nothing a person would see moved: nothing to say.
        assertNull(PlanGlance.moved(old, old, atMs = at(12, 20, 5), zone = zone))
        // A move that is new, or gone.
        val none = old.copy(charges = emptyList())
        assertEquals("New plan 20:05: car charges 01:00.", PlanGlance.moved(none, old, atMs = at(12, 20, 5), zone = zone))
        assertEquals("New plan 20:05: no longer car charges 01:00.", PlanGlance.moved(old, none, atMs = at(12, 20, 5), zone = zone))
    }

    /**
     * At 20:05 the battery is discharging, so that run starts now in both
     * plans. The morning's run is the one that moved, and the line says so
     * (the demo at 08:00: a bolder style moved the evening's run from 16:15
     * to 16:00 and nothing said it).
     */
    @Test
    fun aLaterRunThatMovedIsSaidToo() = Words.withLanguage(Language.EN) {
        val old = glance.night()
        fun discharging(from: Double, to: Double): PlanEntry =
            old.copy(battery = old.battery?.map { s -> if (s.startMs >= from && s.startMs < to) s.copy(batteryW = -1_500.0) else s })
        val earlier = discharging(at(13, 5, 30), at(13, 6))
        assertEquals("New plan 20:05: discharges 05:30 instead of 06:00.", PlanGlance.moved(old, earlier, atMs = at(12, 20, 5), zone = zone))
        assertEquals("New plan 20:05: discharges 06:00 instead of 05:30.", PlanGlance.moved(earlier, old, atMs = at(12, 20, 5), zone = zone))
        // A run added after the one under way is new; the one under way and
        // the morning's stayed.
        val added = discharging(at(13, 3), at(13, 3, 30))
        assertEquals("New plan 20:05: discharges 03:00.", PlanGlance.moved(old, added, atMs = at(12, 20, 5), zone = zone))
        assertEquals("New plan 20:05: no longer discharges 03:00.", PlanGlance.moved(added, old, atMs = at(12, 20, 5), zone = zone))
    }

    /**
     * A run that starts as before and ends at another time moved too (the
     * demo on 15 September at 14:00: a bolder style ran the evening's
     * discharge to 21:30 instead of 21:00). An end past the twelve hours is
     * not on screen, so it says nothing.
     */
    @Test
    fun aRunThatEndsAtAnotherTimeIsSaid() = Words.withLanguage(Language.EN) {
        fun night(from: Double, to: Double): PlanEntry {
            val n = glance.night()
            return n.copy(battery = n.battery?.map { s -> if (s.startMs >= from && s.startMs < to) s.copy(batteryW = -1_500.0) else s })
        }
        val old = glance.night()
        // The run under way, 20:00–21:15, now runs to 21:45.
        val longer = night(at(12, 21, 15), at(12, 21, 45))
        assertEquals("New plan 20:05: discharges until 21:45 instead of 21:15.", PlanGlance.moved(old, longer, atMs = at(12, 20, 5), zone = zone))
        assertEquals("New plan 20:05: discharges until 21:15 instead of 21:45.", PlanGlance.moved(longer, old, atMs = at(12, 20, 5), zone = zone))
        // The morning's run ends 08:15 or 08:30, both after 08:05, where the
        // twelve hours from 20:05 end.
        val late = night(at(13, 8), at(13, 8, 15))
        val later = night(at(13, 8), at(13, 8, 30))
        assertNull(PlanGlance.moved(late, later, atMs = at(12, 20, 5), zone = zone))
    }

    /**
     * Two cars that start together and end apart are two runs, each held
     * against its own: a plan that did not move says nothing (Codex on
     * srcfl/ftw-app#184: both matched the first car, and the second read as
     * ending an hour early).
     */
    @Test
    fun twoCarsThatStartTogetherKeepTheirOwnEnds() = Words.withLanguage(Language.EN) {
        fun night(driveTo: Double): PlanEntry = glance.night().copy(
            charges = listOf(
                PlanEntry.Charge(loadpointID = "garage", fromMs = at(13, 1), toMs = at(13, 3), energyWh = 22_000.0, targetPct = 80.0),
                PlanEntry.Charge(loadpointID = "drive", fromMs = at(13, 1), toMs = driveTo, energyWh = 33_000.0, targetPct = 80.0),
            ),
        )
        val old = night(driveTo = at(13, 4))
        assertNull(PlanGlance.moved(old, old, atMs = at(12, 20, 5), zone = zone))
        assertEquals("New plan 20:05: car charges until 04:30 instead of 04:00.", PlanGlance.moved(old, night(driveTo = at(13, 4, 30)), atMs = at(12, 20, 5), zone = zone))
    }

    /** Only the quarters a new plan changed cross-fade; a strip that moved on by a quarter is the clock, not a new plan. */
    @Test
    fun onlyTheMovedQuartersChange() = Words.withLanguage(Language.EN) {
        val a = build(glance.night(), at(12, 20, 5))
        val entry = movedCharge()
        val b = build(entry, at(12, 20, 5))
        assertEquals((8 until 14).toList() + (24 until 30).toList(), b.moved(a))
        assertTrue(a.moved(a).isEmpty())
        val later = build(entry, at(12, 20, 20))
        assertTrue(later.moved(a).isEmpty())
    }
}
