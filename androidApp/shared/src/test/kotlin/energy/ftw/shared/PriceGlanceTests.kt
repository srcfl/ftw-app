package energy.ftw.shared

import energy.ftw.shared.charts.PriceChart
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The price widgets' timeline, worked out from the cache alone. Times are
 * Stockholm's; 12 October 2026 is a Monday. These read English, as the
 * iPhone's tests run in the development language. Ported from
 * FTWSharedTests/PriceGlanceTests.swift; Swift's calendar is its zone.
 */
class PriceGlanceTests {
    private companion object {
        const val HOUR_MS: Double = 3_600_000.0
    }

    private val zone: ZoneId = ZoneId.of("Europe/Stockholm")

    /** Wall clock in Stockholm, as ms. */
    private fun at(day: Int, hour: Int, minute: Int = 0, month: Int = 10): Double =
        ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli().toDouble()

    /** Slots back to back from [fromMs], each [dtMs] long, priced by index. */
    private fun slots(fromMs: Double, count: Int, dtMs: Double = HOUR_MS, total: (Int) -> Double = { 50.0 }): List<PriceSlot> = (0 until count).map { i ->
        val t = total(i)
        PriceSlot(startMs = fromMs + i * dtMs, durationMs = dtMs, spotMinor = t, totalMinor = t)
    }

    private fun read(slots: List<PriceSlot>, readAtMs: Double, carrier: CarrierKind = CarrierKind.TUNNEL, srcState: SourceState = SourceState.LIVE): CacheRead<PriceEntry> {
        val prices = Prices("SE3", "SEK", slots, stale = false)
        val record = CacheRecord(siteId = "home", carrier = carrier, srcState = srcState, readAtMs = readAtMs, value = PriceEntry(fromMs = slots.firstOrNull()?.startMs ?: 0.0, prices = prices))
        return CacheRead(record, CacheOrigin.APP)
    }

    private fun en(block: () -> Unit) = Words.withLanguage(Words.Language.EN, block)

    // The plan's colours

    /**
     * A plan read at [readAtMs]: the battery charges 14–16, discharges
     * 17–19 and the home sells most of it 18–19; the car charges 22–23.
     */
    private fun plan(readAtMs: Double, srcState: SourceState = SourceState.LIVE): CacheRead<PlanEntry> {
        val quarter = HOUR_MS / 4
        val battery = (0 until 48).map { i ->
            val t = at(12, 13) + i * quarter
            val h = Instant.ofEpochMilli(t.toLong()).atZone(zone).hour
            val w = if (h == 14 || h == 15) 3_000.0 else if (h == 17 || h == 18) -2_000.0 else 0.0
            PlanEntry.Slot(startMs = t, durationMs = quarter, batteryW = w, reason = "idle", gridW = if (h == 18) -1_800.0 else 0.0)
        }
        val charge = PlanEntry.Charge(loadpointID = "garage", fromMs = at(12, 22), toMs = at(12, 23), energyWh = 10_000.0, targetPct = 80.0)
        val entry = PlanEntry(battery = battery, charges = listOf(charge), prices = emptyList(), currency = "SEK", boxStale = false)
        return CacheRead(CacheRecord(siteId = "home", carrier = CarrierKind.TUNNEL, srcState = srcState, readAtMs = readAtMs, value = entry), CacheOrigin.APP)
    }

    /**
     * The widget's bars take the colour of what the plan does then, by
     * the price view's rule (Fredrik, 21 Nov 2026: the widgets and the
     * watch had missed it): each bar from now, and each hour of the
     * block strip. The slot now is in keeps its ink.
     */
    @Test
    fun theBarsTakeThePlansColours() {
        val m = PriceGlance.moment(read(slots(at(12, 0), 48), readAtMs = at(12, 13, 5)), plan = plan(readAtMs = at(12, 13)), atMs = at(12, 13, 30), zone = zone)
        fun kind(ms: Double): PriceChart.Planned? = m.curve.indexOfFirst { it.startMs == ms }.takeIf { it >= 0 }?.let { m.curvePlanned[it] }
        assertNotNull(m.plan)
        assertEquals(m.curve.size, m.curvePlanned.size)
        assertEquals(at(12, 13), m.curve.firstOrNull()?.startMs)
        assertNull(kind(at(12, 13)))
        assertEquals(PriceChart.Planned.STORES, kind(at(12, 14)))
        assertEquals(PriceChart.Planned.STORES, kind(at(12, 15)))
        assertNull(kind(at(12, 16)))
        assertEquals(PriceChart.Planned.GIVES, kind(at(12, 17)))
        assertEquals(PriceChart.Planned.SELLS, kind(at(12, 18)))
        assertEquals(PriceChart.Planned.CAR, kind(at(12, 22)))
        val s = PriceChart.Planned.STORES
        assertEquals(listOf(null, s, s, null, PriceChart.Planned.GIVES, PriceChart.Planned.SELLS, null, null, null, PriceChart.Planned.CAR, null, null), m.hours.map { it.planned })
    }

    /**
     * A plan an hour old keeps the bars in its colours, as the plan
     * widget keeps its own (Fredrik, 23 Nov 2026), so the timeline needs
     * no moment where it turns old. A plan the box could not make colours
     * nothing.
     */
    @Test
    fun anOldPlanKeepsTheBarsInItsColours() {
        val made = at(12, 13, 10)
        val prices = read(slots(at(12, 0), 48), readAtMs = at(12, 13, 5))
        val moments = PriceGlance.moments(prices, plan = plan(readAtMs = made), nowMs = at(12, 13, 30), zone = zone)
        assertEquals(true, moments.firstOrNull()?.curvePlanned?.contains(PriceChart.Planned.STORES))
        assertTrue(moments.none { it.atMs == made + PlanGlance.STALE_AFTER_MS })
        val later = PriceGlance.moment(prices, plan = plan(readAtMs = made), atMs = at(12, 15, 30), zone = zone)
        assertNotNull(later.plan)
        assertTrue(later.hours.any { it.planned == PriceChart.Planned.GIVES })
        val stale = PriceGlance.moment(prices, plan = plan(readAtMs = made, srcState = SourceState.STALE), atMs = at(12, 13, 30), zone = zone)
        assertNull(stale.plan)
        assertTrue(stale.curvePlanned.isEmpty())
        // Without a plan the widget draws as before.
        assertTrue(PriceGlance.moment(prices, atMs = at(12, 13, 30), zone = zone).hours.all { it.planned == null })
    }

    // The timeline

    @Test
    fun oneMomentNowAndOneAtEveryHourTheBoxPriced() = en {
        val fetched = at(12, 13, 5)
        val r = read(slots(at(12, 0), 48), readAtMs = fetched)
        val moments = PriceGlance.moments(r, nowMs = at(12, 13, 30), zone = zone)
        assertEquals(at(12, 13, 30), moments.firstOrNull()?.atMs)
        assertEquals(1 + 35, moments.size)
        val steps = moments.drop(1).zip(moments.drop(2)) { a, b -> b.atMs - a.atMs }
        assertTrue(steps.all { it == HOUR_MS })
        assertEquals(at(14, 0), moments.lastOrNull()?.atMs)
    }

    /**
     * Quarter-hour prices give a moment every quarter hour, and a box that
     * mixes resolutions is followed slot by slot.
     */
    @Test
    fun theTimelineFollowsTheResolutionTheBoxSent() = en {
        val quarter = HOUR_MS / 4
        val today = slots(at(12, 0), 24)
        val tomorrow = slots(at(13, 0), 96, dtMs = quarter)
        val moments = PriceGlance.moments(read(today + tomorrow, readAtMs = at(12, 13, 5)), nowMs = at(12, 22, 30), zone = zone)
        val times = moments.map { it.atMs }
        assertEquals(listOf(at(12, 22, 30), at(12, 23), at(13, 0)), times.take(3))
        assertTrue(times.contains(at(13, 0, 15)))
        val tail = times.drop(2).zip(times.drop(3)) { a, b -> b - a }
        assertTrue(tail.all { it == quarter })
        assertEquals(PriceGlance.State.Ended(lastMs = at(14, 0)), moments.lastOrNull()?.state)
    }

    @Test
    fun eachMomentShowsTheSlotItFallsIn() = en {
        val r = read(slots(at(12, 0), 24) { 10.0 + it }, readAtMs = at(12, 6))
        for (m in PriceGlance.moments(r, nowMs = at(12, 9, 40), zone = zone)) {
            if (m.state != PriceGlance.State.Price) continue
            val hour = Instant.ofEpochMilli(m.atMs.toLong()).atZone(zone).hour
            assertEquals(10.0 + hour, m.current?.totalMinor)
            assertEquals(PriceStrip.text(10.0 + hour, "SEK"), m.priceText)
        }
    }

    // When the prices run out

    @Test
    fun theLastMomentSaysWhenThePricesRanOut() = en {
        val r = read(slots(at(12, 0), 18), readAtMs = at(12, 8))
        val last = assertNotNull(PriceGlance.moments(r, nowMs = at(12, 9), zone = zone).lastOrNull())
        assertEquals(at(12, 18), last.atMs)
        assertEquals(PriceGlance.State.Ended(lastMs = at(12, 18)), last.state)
        assertTrue(last.isEmpty)
        assertNull(last.priceText)
        assertNull(last.cheapestText)
        assertTrue(last.curve.isEmpty())
        assertEquals("No prices after 18:00 · open FTW", last.emptyText)
        assertEquals("No prices · open FTW", last.inlineText)
    }

    /**
     * Nothing after the end is priced: not the last hour stretched, not
     * yesterday's day started over.
     */
    @Test
    fun noMomentAfterTheEndShowsAPrice() = en {
        val r = read(slots(at(12, 0), 48), readAtMs = at(12, 13, 5))
        for (h in 0 until 72) {
            val m = PriceGlance.moment(r, atMs = at(14, 0) + h * HOUR_MS + 1, zone = zone)
            assertEquals(PriceGlance.State.Ended(lastMs = at(14, 0)), m.state)
            assertTrue(m.current == null && m.priceText == null && m.curve.isEmpty())
        }
    }

    /**
     * The proof case: fetched Monday just after the market published, and
     * not opened since. Thirty-six hours on, the widget is grey and says
     * which midnight the prices ended at.
     */
    @Test
    fun thirtySixHoursLaterTheWidgetIsGrey() = en {
        val fetched = at(12, 13, 5)
        val r = read(slots(at(12, 0), 48), readAtMs = fetched)
        val later = fetched + 36 * HOUR_MS
        val moments = PriceGlance.moments(r, nowMs = later, zone = zone)
        assertEquals(1, moments.size)
        val m = moments.first()
        assertEquals(PriceGlance.State.Ended(lastMs = at(14, 0)), m.state)
        assertEquals("No prices after Tue 24:00 · open FTW", m.emptyText)
        assertEquals("Fetched Mon 13:05", m.fetchedText)
        assertEquals(CarrierKind.CACHE, m.carrier)
    }

    /**
     * An end at midnight is 24:00 of the day it closes, also on the day the
     * clocks go back and the day has 25 hours.
     */
    @Test
    fun midnightReadsAsTheEndOfTheDayAcrossTheClockChange() = en {
        val day = at(25, 0)
        val next = at(26, 0)
        assertEquals(25 * HOUR_MS, next - day)
        val r = read(slots(day, 25), readAtMs = day)
        val last = assertNotNull(PriceGlance.moments(r, nowMs = at(25, 20), zone = zone).lastOrNull())
        assertEquals(next, last.atMs)
        assertEquals("No prices after Sun 24:00 · open FTW", last.emptyText)
        assertEquals("Cheapest now until 24", PriceGlance.moment(r, atMs = at(25, 22, 30), zone = zone).cheapestText)
    }

    /**
     * One failed fetch at midday leaves a hole. The widget says so for as
     * long as it lasts and picks the prices up again after it.
     */
    @Test
    fun aHoleIsSaidNotFilled() = en {
        val morning = slots(at(12, 0), 6)
        val afternoon = slots(at(12, 12), 12)
        val moments = PriceGlance.moments(read(morning + afternoon, readAtMs = at(12, 5)), nowMs = at(12, 5, 30), zone = zone)
        val gap = moments.firstOrNull { it.atMs == at(12, 6) }
        assertEquals(PriceGlance.State.Gap(nextMs = at(12, 12)), gap?.state)
        assertEquals("No price until 12:00 · open FTW", gap?.emptyText)
        assertNull(gap?.priceText)
        assertFalse(moments.any { it.atMs > at(12, 6) && it.atMs < at(12, 12) })
        assertEquals(PriceGlance.State.Price, moments.firstOrNull { it.atMs == at(12, 12) }?.state)
    }

    @Test
    fun beforeTheFirstPriceTheWidgetWaitsForIt() = en {
        val r = read(slots(at(12, 6), 18), readAtMs = at(12, 5))
        val m = PriceGlance.moment(r, atMs = at(12, 5), zone = zone)
        assertEquals(PriceGlance.State.Gap(nextMs = at(12, 6)), m.state)
        assertEquals("No price until 06:00 · open FTW", m.emptyText)
    }

    // Cheapest next

    /** A day that is dear until midnight and cheapest from 02 to 04. */
    private fun night(dtMs: Double = HOUR_MS, cheapFrom: Double, cheapTo: Double): List<PriceSlot> {
        val start = at(12, 0)
        val count = ((at(14, 0) - start) / dtMs).toInt()
        return slots(start, count, dtMs = dtMs) { i ->
            val t = start + i * dtMs
            if (t >= cheapFrom && t < cheapTo) 5.0 else 80.0 + (i % 7)
        }
    }

    @Test
    fun cheapestNextNamesTheTwoHoursAhead() = en {
        val r = read(night(cheapFrom = at(13, 2), cheapTo = at(13, 4)), readAtMs = at(12, 13, 5))
        val evening = PriceGlance.moment(r, atMs = at(12, 20), zone = zone)
        assertEquals(at(13, 2), evening.cheapest?.startMs)
        assertEquals("Cheapest 02–04", evening.cheapestText)
        // The inline line shares its width with the date: the start alone.
        assertEquals("${evening.priceText!!} öre · cheapest 02:00", evening.inlineText)
        // Inside the block it is now, and says until when.
        val inside = PriceGlance.moment(r, atMs = at(13, 2, 30), zone = zone)
        assertEquals("Cheapest now until 04", inside.cheapestText)
        assertEquals("cheapest now", inside.cheapestStartText)
    }

    @Test
    fun cheapestFollowsQuarterHours() = en {
        val quarter = HOUR_MS / 4
        val r = read(night(dtMs = quarter, cheapFrom = at(13, 2, 15), cheapTo = at(13, 4, 15)), readAtMs = at(12, 13, 5))
        assertEquals("Cheapest 02:15–04:15", PriceGlance.moment(r, atMs = at(12, 20), zone = zone).cheapestText)
    }

    /** At 14:00, "15–17" would read as this afternoon. Tomorrow's is named. */
    @Test
    fun tomorrowIsNamedOnlyWhenTheClockWouldMislead() = en {
        val r = read(night(cheapFrom = at(13, 15), cheapTo = at(13, 17)), readAtMs = at(12, 13, 5))
        assertEquals("Cheapest tomorrow 15–17", PriceGlance.moment(r, atMs = at(12, 14), zone = zone).cheapestText)
        assertEquals("cheapest tomorrow 15:00", PriceGlance.moment(r, atMs = at(12, 14), zone = zone).cheapestStartText)
        // The same block seen the next morning is today's.
        assertEquals("Cheapest 15–17", PriceGlance.moment(r, atMs = at(13, 9), zone = zone).cheapestText)
    }

    @Test
    fun noCheapestWhenLessThanTwoHoursArePriced() = en {
        val r = read(slots(at(12, 0), 24), readAtMs = at(12, 8))
        assertNull(PriceGlance.moment(r, atMs = at(12, 23, 30), zone = zone).cheapestText)
        assertEquals("Cheapest now until 24", PriceGlance.moment(r, atMs = at(12, 22, 30), zone = zone).cheapestText)
    }

    @Test
    fun theCurveReachesTwelveHoursAhead() = en {
        val r = read(slots(at(12, 0), 48), readAtMs = at(12, 13, 5))
        val m = PriceGlance.moment(r, atMs = at(12, 13, 30), zone = zone)
        assertEquals(at(12, 13), m.curve.firstOrNull()?.startMs)
        assertEquals(true, m.curve.firstOrNull()?.current)
        assertEquals(13, m.curve.size)
        assertTrue(assertNotNull(m.curve.lastOrNull()).startMs < at(12, 13, 30) + PriceGlance.CURVE_MS)
    }

    // What the total includes

    /** Core's formula, rounded once on the wire as Core rounds it. */
    private fun core(spots: List<Double>, fee: Double, vat: Double): List<PriceSlot> = spots.mapIndexed { i, spot ->
        PriceSlot(startMs = i * HOUR_MS, durationMs = HOUR_MS, spotMinor = spot.rounded(), totalMinor = ((spot + fee) * (1 + vat / 100)).rounded())
    }

    @Test
    fun theTotalSaysWhatItIncludes() = en {
        val day = (0 until 24).map { 30 + 70 * sin(it / 4.0) + it * 0.37 }
        assertEquals(PriceGlance.Included.GRID_FEE_AND_VAT, PriceGlance.included(core(day, fee = 45.0, vat = 25.0)))
        assertEquals(PriceGlance.Included.VAT, PriceGlance.included(core(day, fee = 0.0, vat = 25.0)))
        assertEquals(PriceGlance.Included.GRID_FEE, PriceGlance.included(core(day, fee = 45.0, vat = 0.0)))
        assertEquals(PriceGlance.Included.SPOT_ONLY, PriceGlance.included(core(day, fee = 0.0, vat = 0.0)))
        // Cents move little over a day; the line still holds.
        val cents = (0 until 96).map { 6 + 4 * sin(it / 12.0) }
        assertEquals(PriceGlance.Included.GRID_FEE_AND_VAT, PriceGlance.included(core(cents, fee = 3.0, vat = 24.0)))
        assertEquals(PriceGlance.Included.VAT, PriceGlance.included(core(cents, fee = 0.0, vat = 24.0)))
        // A flat market cannot tell a fee from a percentage.
        assertEquals(PriceGlance.Included.SURCHARGES, PriceGlance.included(core(List(24) { 50.0 }, fee = 45.0, vat = 25.0)))
        assertEquals("incl. grid fee and VAT", PriceGlance.text(PriceGlance.Included.GRID_FEE_AND_VAT))
        assertEquals("spot price only", PriceGlance.text(PriceGlance.Included.SPOT_ONLY))
    }

    // Freshness

    /**
     * A record read back is the cache, whatever carried it and however
     * healthy the box was then. No moment claims live.
     */
    @Test
    fun aCachedPriceNeverLooksLive() = en {
        val r = read(slots(at(12, 0), 48), readAtMs = at(12, 13, 5), carrier = CarrierKind.TUNNEL, srcState = SourceState.LIVE)
        val moments = PriceGlance.moments(r, nowMs = at(12, 13, 30), zone = zone)
        for (m in moments) {
            assertEquals(CarrierKind.CACHE, m.carrier)
            assertEquals(SourceState.LIVE, m.srcState)
            assertEquals(at(12, 13, 5), m.readAtMs)
            val words = listOfNotNull(m.priceText, m.cheapestText, m.emptyText, m.fetchedText, m.includedText, m.inlineText)
            assertFalse(words.any { it.lowercase().contains("live") })
        }
        assertEquals("Fetched 13:05", moments.firstOrNull()?.fetchedText)
        // An answer the box itself called short is kept as such.
        val short = read(slots(at(12, 0), 24), readAtMs = at(12, 8), srcState = SourceState.STALE)
        assertEquals(SourceState.STALE, PriceGlance.moment(short, atMs = at(12, 9), zone = zone).srcState)
    }

    @Test
    fun withNothingCachedTheWidgetAsksForTheApp() = en {
        val moments = PriceGlance.moments(null, nowMs = at(12, 9), zone = zone)
        assertEquals(1, moments.size)
        assertEquals(PriceGlance.State.Nothing, moments[0].state)
        assertEquals(CarrierKind.NONE, moments[0].carrier)
        assertEquals(SourceState.NEVER, moments[0].srcState)
        assertEquals("Open FTW to see prices", moments[0].emptyText)
    }

    // The block strip

    /**
     * Twelve hours from the one that holds now, each the mean of its slots,
     * as one of eight steps from zero and a third of the range: the small
     * widget's bars and the lock screen's glyphs.
     */
    @Test
    fun theStripIsTwelveHoursOfBlocks() = en {
        val quarter = HOUR_MS / 4
        // Quarters: hour h costs 10 × h, so the strip climbs from 60 öre to
        // 170 under a 200 öre top.
        val r = read(slots(at(12, 0), 96, dtMs = quarter) { i -> 10.0 * (i / 4) }, readAtMs = at(12, 13, 5))
        val m = PriceGlance.moment(r, atMs = at(12, 6, 40), zone = zone)
        assertEquals(12, m.hours.size)
        assertEquals(at(12, 6), m.hours.firstOrNull()?.startMs)
        assertEquals(true, m.hours.firstOrNull()?.current)
        assertTrue(m.hours.drop(1).all { !it.current })
        assertEquals((6 until 18).map { 10.0 * it }, m.hours.map { it.minor })
        assertTrue(m.hours.first().level == 3 && m.hours.last().level == 7)
        assertTrue(m.hours.first().third == PriceChart.Third.CHEAP && m.hours.last().third == PriceChart.Third.DEAR)
        assertEquals(12, m.glyphs.length)
        assertTrue(m.glyphs.first() == '▃' && m.glyphs.last() == '▇')
        // Where the market has not priced, the strip ends.
        val late = PriceGlance.moment(r, atMs = at(12, 17), zone = zone)
        assertEquals(7, late.hours.size)
        assertEquals(7, late.glyphs.length)
    }

    /**
     * The glyphs stand on zero, so their heights keep the prices'
     * proportions: 438 and 556 öre are two steps apart, not the floor and
     * the roof. A flat day stands at its price under a round top.
     */
    @Test
    fun theBlocksStandOnZero() {
        assertEquals(listOf(6, 8), PriceBlocks.levels(listOf(438.0, 556.0)))
        assertEquals(listOf(8, 8, 8), PriceBlocks.levels(listOf(50.0, 50.0, 50.0)))
        assertEquals(listOf(8, 8), PriceBlocks.levels(listOf(47.0, 47.0)))
        assertEquals(listOf(PriceChart.Third.MIDDLE, PriceChart.Third.MIDDLE), PriceBlocks.thirds(listOf(50.0, 50.0)))
        assertEquals(listOf(1, 8), PriceBlocks.levels(listOf(0.0, 100.0)))
        assertEquals(listOf(1, 1, 8), PriceBlocks.levels(listOf(-10.0, 0.0, 10.0)))
    }

    /** Every widget says when the app fetched what it shows. */
    @Test
    fun everyMomentSaysAsOf() = en {
        val r = read(slots(at(12, 0), 48), readAtMs = at(12, 13, 5))
        assertEquals("AS OF 13:05", PriceGlance.moment(r, atMs = at(12, 14), zone = zone).asOfText)
        assertEquals("AS OF MON 13:05", PriceGlance.moment(r, atMs = at(13, 9), zone = zone).asOfText)
        assertNull(PriceGlance.moment(null, atMs = at(12, 14), zone = zone).asOfText)
    }

    /**
     * Every sentence a widget shows has a Swedish line with the same
     * placeholders, in the iPhone's `sv.lproj/Localizable.strings` read in
     * place, and the Kotlin table says the same.
     */
    @Test
    fun everyWidgetWordHasSwedish() {
        val table = StringsTables.sv("Localizable")
        for (word in GlanceWord.entries) {
            val sv = assertNotNull(table[word.raw], "no Swedish for \"${word.raw}\"")
            assertEquals(word.raw.split("%@").size, sv.split("%@").size)
            assertNotEquals(word.raw, sv)
            assertEquals(sv, Words.withLanguage(Words.Language.SV) { word.text })
        }
    }
}
