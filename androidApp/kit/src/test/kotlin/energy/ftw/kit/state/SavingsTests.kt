package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Savings
import energy.ftw.kit.format.SavingsGlance
import energy.ftw.kit.identity.RepoFiles
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.shared.Words.Language
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
 * What the savings screen says, from the box's `GET /api/savings/daily`
 * rows and totals alone: the box's money, never the app's sums, never the
 * self-consumption baseline, a partial day as far as it got, and "partial"
 * when the box priced less than 95 % of the time. The twin of
 * SavingsTests.swift.
 */
class SavingsGlanceTests {
    private fun glance(period: Savings.Period, wire: JsonElement, origin: StampOrigin = StampOrigin.RELAY, asOfMs: Double = NOW): SavingsGlance =
        AppWords.withLanguage(Language.EN) {
            SavingsGlance.make(period, Stamped(Savings.answer(wire), asOfMs, origin), nowMs = NOW, currency = "SEK")
        }

    /**
     * A day's saving is said once the day is over: the Day view and the
     * History tab open on yesterday, and today has no bar, only words
     * (xorath and Fredrik, 10 Nov 2026).
     */
    @Test
    fun aDayIsSaidOnceItIsOver() {
        val rows = week.toMutableList()
        rows[6] = row("2026-10-15", saved = -912.0, actual = 2_105.0)
        rows[5] = row("2026-10-14", saved = 912.0, actual = 2_105.0)
        val g = glance(Savings.Period.DAY, wire(rows, totals = 6_912.0))
        assertEquals("9.12", g.reading.figure)
        assertEquals("kr", g.reading.unit)
        assertEquals("Saved yesterday", g.reading.word)
        assertNull(g.reading.kicker)
        assertEquals(listOf("Cost 21.05 kr · with no solar or battery 30.17 kr", "Bought for 26.25 kr, sold for 5.20 kr"), g.reading.lines)
        assertEquals("AS OF 14:32", g.footer)
        // Yesterday stands in full ink among the week; today has no bar.
        assertEquals(5, g.chart.focus)
        assertEquals(6, g.chart.today)
        assertEquals(7, g.chart.values.size)
        assertNull(g.chart.values[6])
        assertEquals("TODAY", g.chart.tags[6])
        assertEquals("—", g.chart.readings[6].figure)
        assertEquals("Today", g.chart.readings[6].word)
        assertEquals(listOf("Your box counts the day's saving once the day is over."), g.chart.readings[6].lines)
        assertEquals("Saved Sun 11 Oct", g.chart.readings[2].word)
        // A box with only today has nothing to say yet.
        val first = glance(Savings.Period.DAY, wire(listOf(row("2026-10-15", saved = 500.0)), totals = 500.0))
        assertEquals("—", first.reading.figure)
        assertEquals("Today", first.reading.word)
        assertNull(first.chart.focus)
    }

    /** A day that cost more than a home with no solar or battery says so in words, below zero, and never with a minus sign. */
    @Test
    fun aDayThatCostMoreSaysSoInWords() {
        val rows = week.toMutableList()
        rows[5] = row("2026-10-14", saved = -420.0, actual = 900.0)
        rows[4] = row("2026-10-13", saved = 300.0, actual = -150.0)
        val g = glance(Savings.Period.DAY, wire(rows, totals = 5_580.0))
        assertEquals("4.20", g.reading.figure)
        assertEquals("Cost more yesterday", g.reading.word)
        assertEquals("Cost 9.00 kr · with no solar or battery 4.80 kr", g.reading.lines.first())
        // Selling more than buying is earning, in words too.
        assertEquals("Earned 1.50 kr · with no solar or battery 1.50 kr", g.chart.readings[4].lines.first())
        assertEquals(-420.0, g.chart.values[5])
        assertEquals("5 kr", g.chart.bottom)
        val all = listOf(g.reading.figure, g.reading.word) + g.reading.lines + g.chart.tags + listOf(g.chart.top, g.chart.bottom ?: "")
        assertTrue(all.all { !it.contains("-") && !it.contains("−") })
        assertEquals(
            "cost 4.20 kr more yesterday",
            AppWords.withLanguage(Language.EN) { SavingsGlance.row(Stamped(Savings.answer(wire(rows, totals = 0.0)), NOW, StampOrigin.RELAY), nowMs = NOW, currency = "SEK") },
        )
    }

    /** What the last launch kept says when it was true, and that it is the phone's copy; yesterday's answer says yesterday, never "today". */
    @Test
    fun aKeptAnswerIsDated() {
        val yesterday = NOW - 15 * 3_600_000
        val rows = (8..14).map { row("2026-10-%02d".format(it), saved = 1_100.0) }
        val g = glance(Savings.Period.DAY, wire(rows, totals = 7_700.0), origin = StampOrigin.CACHE, asOfMs = yesterday)
        assertEquals("SAVED ON THIS PHONE · AS OF WED 23:32", g.footer)
        assertEquals("Saved yesterday", g.reading.word)
        assertNull(g.chart.today)
        assertEquals(
            "11.00 kr yesterday",
            AppWords.withLanguage(Language.EN) { SavingsGlance.row(Stamped(Savings.answer(wire(rows, totals = 7_700.0)), yesterday, StampOrigin.CACHE), nowMs = NOW, currency = "SEK") },
        )
    }

    @Test
    fun aBoxWithNoPriceAreaSaysWhatItNeeds() {
        val g = glance(Savings.Period.WEEK, buildJsonObject { put("days", JsonArray(emptyList())); put("tz", "Europe/Stockholm"); put("value_scope", "site_total") })
        assertEquals("—", g.reading.figure)
        assertEquals(listOf("Your box counts savings once it knows your price area."), g.reading.lines)
        assertTrue(g.chart.isEmpty)
    }

    @Test
    fun beforeAnyAnswerTheShapeWaits() {
        val g = AppWords.withLanguage(Language.EN) { SavingsGlance.make(Savings.Period.WEEK, answer = null, nowMs = NOW, currency = "SEK") }
        assertTrue(g.placeholder)
        assertTrue(g.chart.isEmpty)
        val failed = AppWords.withLanguage(Language.EN) {
            SavingsGlance.make(Savings.Period.WEEK, answer = null, problem = "Your box didn't answer. Still trying.", nowMs = NOW, currency = "SEK")
        }
        assertFalse(failed.placeholder)
        assertEquals("—", failed.reading.figure)
        assertEquals(listOf("Your box didn't answer. Still trying."), failed.reading.lines)
    }

    @Test
    fun inSwedish() {
        val rows = week.toMutableList()
        rows[5] = row("2026-10-14", saved = 1_840.0, actual = 3_370.0, coverage = 0.8)
        val g = AppWords.withLanguage(Language.SV) {
            SavingsGlance.make(Savings.Period.DAY, Stamped(Savings.answer(wire(rows, totals = 7_840.0)), NOW, StampOrigin.RELAY), nowMs = NOW, currency = "SEK")
        }
        assertEquals("18,40", g.reading.figure)
        assertEquals("Sparat i går", g.reading.word)
        assertEquals("DELVIS", g.reading.kicker)
        assertEquals(listOf("Kostade 33,70 kr · utan sol och batteri 52,10 kr", "Boxen hade priser för 80 % av tiden."), g.reading.lines)
        assertEquals("PER 14:32", g.footer)
        assertEquals("FRE 9 OKT  10,00 KR", g.chart.tags[0])
        assertEquals(listOf("FRE", "LÖR", "SÖN", "MÅN", "TIS", "ONS", "I DAG"), g.chart.labels.map { it.text })
        val week = AppWords.withLanguage(Language.SV) {
            SavingsGlance.make(Savings.Period.WEEK, Stamped(Savings.answer(wire(rows, totals = 7_840.0)), NOW, StampOrigin.RELAY), nowMs = NOW, currency = "SEK")
        }
        assertEquals("Sparat 9–15 okt", week.reading.word)
        assertEquals(listOf("Dag", "Vecka", "Månad"), AppWords.withLanguage(Language.SV) { Savings.Period.entries.map { it.label } })
    }

    /**
     * Since srcfl/ftw#2144 the box compares only time with known home use,
     * so a day can be partial with every price in place. The home box,
     * 25 Nov 2026: the charger reported no power for a third of the day.
     */
    @Test
    fun aDayWithTheHomesUseUnknownSaysSoAndShowsTheComparedBill() {
        val rows = week.toMutableList()
        rows[5] = row("2026-10-14", saved = -456.0, actual = 21_206.0, coverage = 0.615)
            .setting("compared_actual_cost_ore" to 14_768.0, "baseline_cost_ore" to 14_312.0, "history_coverage_pct" to 0.621)
        val g = glance(Savings.Period.DAY, wire(rows, totals = 5_544.0))
        assertEquals("PARTIAL", g.reading.kicker)
        assertEquals(listOf("Cost 148\u00A0kr · with no solar or battery 143\u00A0kr", "The box knew home use for 62\u00A0% of the time."), g.reading.lines)
        val day = Savings.answer(wire(rows, totals = 5_544.0)).days[5]
        assertEquals("Boxen kände till förbrukningen 62\u00A0% av tiden.", AppWords.withLanguage(Language.SV) { SavingsGlance.partialLine(day) })
    }

    /** About 1 % of a day goes unpriced where an interval straddles a price slot, so missing prices are named only from 5 % of the time. */
    @Test
    fun missingPricesAreNamedFromFivePercent() {
        val rows = week.toMutableList()
        rows[5] = row("2026-10-14", saved = 1_000.0, coverage = 0.594).setting("history_coverage_pct" to 0.607)
        assertEquals("The box knew home use for 61\u00A0% of the time.", glance(Savings.Period.DAY, wire(rows, totals = 7_000.0)).reading.lines.last())
        rows[5] = row("2026-10-14", saved = 1_000.0, coverage = 0.6).setting("history_coverage_pct" to 0.9)
        assertEquals("Home use and prices known 60\u00A0% of the time.", glance(Savings.Period.DAY, wire(rows, totals = 7_000.0)).reading.lines.last())
        rows[5] = row("2026-10-14", saved = 1_000.0, coverage = 0.99)
        assertNull(glance(Savings.Period.DAY, wire(rows, totals = 7_000.0)).reading.kicker)
    }

    /**
     * A box before srcfl/ftw#2144 sends neither field, and what this phone
     * kept before the update has no share of the home's use: both read as
     * missing prices, as before.
     */
    @Test
    fun anOlderBoxAndAKeptAnswerReadAsBefore() {
        val rows = week.toMutableList()
        rows[5] = JsonObject(row("2026-10-14", saved = 1_840.0, coverage = 0.8) - "history_coverage_pct")
        val g = glance(Savings.Period.DAY, wire(rows, totals = 7_840.0))
        assertEquals(listOf("Cost 33.70\u00A0kr · with no solar or battery 52.10\u00A0kr", "The box had prices for 80\u00A0% of the time."), g.reading.lines)
        val kept = Savings.Figures.decode(
            Json.parseToJsonElement(
                """{"day":"2026-10-14","priced":true,"savedMinor":1840,"actualMinor":3370,"baselineMinor":5210,"importWh":9400,"exportWh":3100,"pricedCoverage":0.8}""",
            ),
        )
        assertNull(kept.historyCoverage)
        assertEquals("The box had prices for 80\u00A0% of the time.", AppWords.withLanguage(Language.EN) { SavingsGlance.partialLine(kept) })
    }

    @Test
    fun aWeekAcrossTwoMonthsNamesBoth() {
        val rows = listOf("2026-09-28", "2026-09-29", "2026-09-30", "2026-10-01", "2026-10-02", "2026-10-03", "2026-10-04").map { row(it, saved = 800.0) }
        val g = glance(Savings.Period.WEEK, wire(rows, totals = 5_600.0))
        assertEquals("Saved 28 Sep–4 Oct", g.reading.word)
    }

    /** Every word the screen hands to AppWords has Swedish. Read from the source, so a new sentence without Swedish fails here. */
    @Test
    fun everyWordHasSwedish() {
        val source = RepoFiles.read("androidApp/kit/src/main/kotlin/energy/ftw/kit/format/Savings.kt") +
            RepoFiles.read("androidApp/app/src/main/kotlin/energy/ftw/app/SavingsView.kt")
        val call = Regex("""(?:AppWords\.(?:text|format)|\bL)\("((?:[^"\\]|\\.)*)"""")
        val english = call.findAll(source).map { it.groupValues[1] }.toMutableSet()
        // Picked by a ternary inside a call: the call sees only the first.
        english += listOf("%@ yesterday", "cost %@ more yesterday")
        assertTrue(english.size > 20, "${english.size}")
        for (en in english.sorted()) {
            assertTrue(AppWords.sv[en] != null || NodeWords.sv[en] != null, "no Swedish for \"$en\"")
        }
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Stockholm")

        /** 15 October 2026, 14:32 in Stockholm. */
        val NOW: Double = ZonedDateTime.of(2026, 10, 15, 14, 32, 0, 0, ZONE).toInstant().toEpochMilli().toDouble()

        /** One row as Core's ledger path writes it, self-consumption included. */
        fun row(day: String, saved: Double, actual: Double = 3_370.0, coverage: Double = 1.0, resolution: String = "slot", selfSaved: Double = -900.0): JsonObject =
            buildJsonObject {
                put("day", day)
                put("import_wh", 9_400); put("export_wh", 3_100); put("load_wh", 14_000); put("pv_wh", 8_200); put("ev_wh", 0)
                put("import_cost_ore", actual + 520); put("export_revenue_ore", 520)
                put("actual_cost_ore", actual); put("baseline_cost_ore", actual + saved); put("flat_cost_ore", actual + saved)
                put("baseline_house_ore", actual + saved); put("baseline_ev_ore", 0)
                put("saved_ore", saved)
                put("self_consumption_cost_ore", actual + selfSaved); put("self_consumption_saved_ore", selfSaved)
                put("self_consumption_import_wh", 7_000); put("self_consumption_export_wh", 900)
                put("expected_ms", 86_400_000); put("history_covered_ms", 86_400_000)
                put("priced_covered_ms", 86_400_000 * coverage)
                put("history_coverage_pct", 1); put("priced_coverage_pct", coverage)
                put("resolution", resolution)
            }

        fun wire(rows: List<JsonObject>, totals: Double, actual: Double = 20_000.0, coverage: Double = 1.0): JsonObject = buildJsonObject {
            put("days", JsonArray(rows))
            put(
                "totals",
                buildJsonObject {
                    put("import_wh", 60_000); put("export_wh", 20_000); put("load_wh", 90_000)
                    put("actual_cost_ore", actual); put("baseline_cost_ore", actual + totals); put("flat_cost_ore", actual + totals)
                    put("saved_ore", totals)
                    put("self_consumption_cost_ore", actual - 500); put("self_consumption_saved_ore", -500)
                    put("expected_ms", 600_000_000); put("history_covered_ms", 600_000_000); put("priced_covered_ms", 600_000_000 * coverage)
                    put("history_coverage_pct", 1); put("priced_coverage_pct", coverage)
                },
            )
            put("tz", "Europe/Stockholm"); put("value_scope", "site_total")
            put("baseline", "no_pv_no_battery_vehicle_energy_at_daily_average")
            put("baselines", JsonArray(listOf(JsonPrimitive("no_pv_no_battery"), JsonPrimitive("self_consumption"))))
        }

        val week: List<JsonObject> get() = (9..15).map { row("2026-10-%02d".format(it), saved = 1_000.0) }

        /** A copy of a row with [fields] set, as Swift's `JSON.setting`. */
        fun JsonObject.setting(vararg fields: Pair<String, Double>): JsonObject = JsonObject(this + fields.map { (k, v) -> k to JsonPrimitive(v) })
    }
}

class SavingsModelTests {
    private fun sealed(): SealedFiles = SealedFiles(createTempDirectory("ftw-savings-").toFile(), MemoryStore())

    private fun savingsAsks(w: ReturnRig, since: Int = 0): Int = w.asks(since).count { it == "GET /api/savings/daily" }

    /**
     * Nothing is asked while nobody looks. The screen asks once for the
     * week and once for the month, and again only when the quarter hour
     * has moved on. Hours hidden ask nothing.
     */
    @Test
    fun itAsksByTheDataAgeAndNeverOnATimer() = runTest {
        val w = ReturnRig(this)
        w.dial()
        w.run(3_000.0)
        assertEquals(0, savingsAsks(w))

        w.home.savings.activate(month = true)
        w.run(2_000.0)
        assertEquals(2, savingsAsks(w))
        val week = assertNotNull(w.home.savings.week)
        assertEquals(StampOrigin.RELAY, week.origin)
        assertEquals(7, week.value.days.size)
        assertEquals(Savings.monthDays(w.scheduler.nowMs, EVText.householdZone(boxTZ = "Europe/Stockholm")), w.home.savings.month?.value?.days?.size)

        // Leaving and coming back in the same quarter asks nothing.
        w.home.savings.deactivate(month = true)
        w.run(60_000.0, step = 1_000.0)
        w.home.savings.activate(month = true)
        w.run(2_000.0)
        assertEquals(2, savingsAsks(w))

        // Two hours hidden: no timer asked.
        w.home.savings.deactivate(month = true)
        w.run(2 * 3_600_000.0, step = 10_000.0)
        assertEquals(2, savingsAsks(w))

        // Looking again in a later quarter asks again.
        val before = w.box.asks.size
        w.home.savings.activate()
        w.run(2_000.0)
        assertEquals(1, savingsAsks(w, since = before))
    }

    /** A second launch opens on the last answer, dated and marked as the phone's copy, before it has asked the box anything. */
    @Test
    fun itOpensOnTheLastAnswer() = runTest {
        val files = sealed()
        val first = ReturnRig(this, files)
        first.dial()
        first.home.savings.activate(month = true)
        first.run(3_000.0)
        val said = assertNotNull(first.home.savings.week)
        first.site.suspend()
        first.site.destroy()
        // The files the background wrote off this thread land first, as `KeptHome.drain`.
        files.writeLater("drain", ByteArray(0))?.get()

        val second = ReturnRig(this, files, nowMs = first.scheduler.nowMs + 5 * 60_000)
        val kept = assertNotNull(second.home.savings.week)
        assertEquals(StampOrigin.CACHE, kept.origin)
        assertEquals(said.value, kept.value)
        assertEquals(said.asOfMs, kept.asOfMs)
        assertNotNull(second.home.savings.month)
        assertTrue(second.box.asks.isEmpty())
        val g = AppWords.withLanguage(Language.EN) { SavingsGlance.make(Savings.Period.DAY, kept, nowMs = second.scheduler.nowMs, currency = "SEK") }
        assertFalse(g.placeholder)
        assertTrue(g.footer.startsWith("SAVED ON THIS PHONE · AS OF"))

        // The box's answer replaces it in place.
        second.dial()
        second.home.savings.activate()
        second.run(3_000.0)
        assertEquals(StampOrigin.RELAY, second.home.savings.week?.origin)
    }

    /** The demo box's figures add up the way Core's do, so the demo shows what a real box would. */
    @Test
    fun theDemoBoxAnswersInCoresShape() = runTest {
        val w = ReturnRig(this)
        w.dial()
        w.home.savings.activate(month = true)
        w.run(3_000.0)
        val a = assertNotNull(w.home.savings.week?.value)
        val t = assertNotNull(a.totals)
        assertTrue(t.priced)
        assertTrue(abs(t.savedMinor - (t.baselineMinor - t.actualMinor)) < 1)
        for (d in a.days) {
            assertTrue(abs(d.savedMinor - (d.baselineMinor - d.actualMinor)) < 1)
            assertTrue(d.boughtMinor != null && d.soldMinor != null)
        }
        assertEquals("Europe/Stockholm", a.tz)
    }

    /**
     * `demoHomeUnknown 0.62`: the demo counts as Core does since
     * srcfl/ftw#2144. It compares only the time it knew the home's use and
     * keeps the whole bill beside it.
     */
    @Test
    fun theDemoBoxComparesOnlyTheTimeItKnewTheHomesUse() = runTest {
        val w = ReturnRig(this)
        w.box.homeKnownShare = 0.62
        w.dial()
        w.home.savings.activate(month = false)
        w.run(3_000.0)
        val stamped = assertNotNull(w.home.savings.week)
        val t = assertNotNull(stamped.value.totals)
        assertTrue(abs((t.historyCoverage ?: 1.0) - 0.62) < 0.001)
        assertTrue(t.partial)
        for (d in stamped.value.days) assertTrue(abs(d.savedMinor - (d.baselineMinor - d.actualMinor)) < 1)
        val g = AppWords.withLanguage(Language.EN) { SavingsGlance.make(Savings.Period.WEEK, stamped, nowMs = w.scheduler.nowMs, currency = "SEK") }
        assertEquals("The box knew home use for 62\u00A0% of the time.", g.reading.lines.last())
    }
}
