package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.shared.charts.LiveSample
import java.time.ZoneId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The words around a node's live trace: the status line, the footer, the
 * line under the chart and the hero's second fact. The twin of
 * NodeLiveTests.swift.
 */
class NodeLiveTests {
    private val utc = ZoneId.of("UTC")

    /**
     * One status line per screen: the title's speaks for the home, and the
     * footer names the device and gives this node's age only when the title
     * does not already give one. A clock time, never a count of seconds.
     */
    @Test
    fun theFooterNamesTheDeviceAndGivesTheAgeOnlyWhenThisNodeAloneIsNotLive() {
        AppWords.withLanguage(Language.EN) {
            val live = NodeFreshness(CarrierKind.TUNNEL, SourceState.LIVE, 400.0, "sungrow")
            assertEquals("ENCRYPTED VIA FTW CLOUD · SUNGROW · READS EVERY 1 S", NodeLive.footer(EnergyNode.BATTERY, live, CarrierKind.TUNNEL, 1_000.0, titleSaysAge = false, nowMs = 50_000_000.0, zone = utc))
            assertEquals("ENCRYPTED VIA FTW CLOUD · CALCULATED · READS EVERY 1 S", NodeLive.footer(EnergyNode.HOME, live, CarrierKind.TUNNEL, 1_000.0, titleSaysAge = false, nowMs = 50_000_000.0, zone = utc))
            // 13:53:20 less five minutes, while the rest of the home is live.
            val old = NodeFreshness(CarrierKind.TUNNEL, SourceState.STALE, 300_000.0, "sungrow")
            val alone = NodeLive.footer(EnergyNode.BATTERY, old, CarrierKind.TUNNEL, 1_000.0, titleSaysAge = false, nowMs = 50_000_000.0, zone = utc)
            assertEquals("○ AS OF 13:48 · ENCRYPTED VIA FTW CLOUD · SUNGROW", alone)
            assertFalse(alone.contains(" s") || alone.contains("●"))
            // The whole home quiet: the title says so, the footer does not.
            assertEquals("SAVED ON THIS PHONE · SUNGROW", NodeLive.footer(EnergyNode.BATTERY, old, CarrierKind.CACHE, null, titleSaysAge = true, nowMs = 50_000_000.0, zone = utc))
            val never = NodeFreshness(CarrierKind.TUNNEL, SourceState.NEVER, null, null)
            assertEquals("○ NO READING YET · ENCRYPTED VIA FTW CLOUD", NodeLive.footer(EnergyNode.SOLAR, never, CarrierKind.TUNNEL, null, titleSaysAge = false, nowMs = 0.0, zone = utc))
        }
        AppWords.withLanguage(Language.SV) {
            val old = NodeFreshness(CarrierKind.TUNNEL, SourceState.STALE, 300_000.0, "sungrow")
            assertEquals("○ PER 13:48 · KRYPTERAT VIA FTW CLOUD · SUNGROW", NodeLive.footer(EnergyNode.BATTERY, old, CarrierKind.TUNNEL, 1_000.0, titleSaysAge = false, nowMs = 50_000_000.0, zone = utc))
        }
    }

    /** A switch between the box's session and FTW Cloud's copy changes the footer's first word and nothing else. */
    @Test
    fun aSwitchOfPathChangesOnlyTheFootersFirstWord() {
        val f = NodeFreshness(CarrierKind.TUNNEL, SourceState.LIVE, 400.0, "sungrow")
        fun footer(carrier: CarrierKind, periodMs: Double?) = NodeLive.footer(EnergyNode.BATTERY, f, carrier, periodMs, titleSaysAge = false, nowMs = 0.0, zone = utc)
        AppWords.withLanguage(Language.EN) {
            val box = footer(CarrierKind.TUNNEL, 1_000.0)
            val cloud = footer(CarrierKind.CLOUD, 1_000.0)
            assertEquals("ENCRYPTED VIA FTW CLOUD · SUNGROW · READS EVERY 1 S", box)
            assertEquals("VIA FTW CLOUD · SUNGROW · READS EVERY 1 S", cloud)
            assertEquals(cloud.split("·").drop(1), box.split("·").drop(1))
            assertEquals("ENCRYPTED VIA FTW CLOUD · SUNGROW · READS EVERY 5 S", footer(CarrierKind.TUNNEL, 5_200.0))
            assertEquals("SAVED ON THIS PHONE · SUNGROW", footer(CarrierKind.CACHE, 1_000.0))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("VIA FTW CLOUD · SUNGROW · LÄSER VAR 60 S", footer(CarrierKind.CLOUD, 60_000.0))
        }
    }

    /** The box's name for the device, in caps, never with its id's marks. */
    @Test
    fun theDeviceReadsAsAName() {
        assertEquals("SUNGROW", NodeLive.deviceName("sungrow"))
        assertEquals("SUNGROW SH10 RT", NodeLive.deviceName("sungrow_sh10-rt"))
        assertNull(NodeLive.deviceName(""))
        assertNull(NodeLive.deviceName(null))
    }

    @Test
    fun theRangeLineCountsEnergyAcrossJoinedSpansAndNotAcrossABreak() {
        // 1 kW for 6 minutes as two runs with a 2-minute break: 4 minutes count.
        val runs = listOf(
            listOf(LiveSample(0.0, 1_000.0), LiveSample(120_000.0, 1_000.0)),
            listOf(LiveSample(240_000.0, 1_000.0), LiveSample(360_000.0, 1_000.0)),
        )
        val e = NodeLive.energy(runs)
        assertTrue(abs(e.inWh - 1_000.0 * 4 / 60) < 1e-9 && e.outWh == 0.0)
        val half = NodeLive.energy(runs, untilMs = 60_000.0)
        assertTrue(abs(half.inWh - 1_000.0 / 60) < 1e-9)
        // Out of the site counts as out.
        val out = NodeLive.energy(listOf(listOf(LiveSample(0.0, -2_000.0), LiveSample(60_000.0, -2_000.0))))
        assertTrue(out.inWh == 0.0 && abs(out.outWh - 2_000.0 / 60) < 1e-9)
        AppWords.withLanguage(Language.EN) {
            assertEquals("5 min: charged 120 Wh · discharged 50 Wh", NodeLive.range(EnergyNode.BATTERY, NodeLive.Energy(120.0, 50.0)))
            assertFalse(NodeLive.range(EnergyNode.GRID, NodeLive.Energy(0.0, 50.0)).contains("-"))
        }
    }

    @Test
    fun theHerosSecondFact() {
        AppWords.withLanguage(Language.EN) {
            // 1.5 kW at 196 öre/kWh: 2.94 kr an hour.
            assertEquals("≈ 2.94 kr/h", NodeLive.gridCost(watts = 1_500.0, priceMinor = 196.0, currency = "SEK"))
            assertEquals("earns ≈ 0.80 kr/h", NodeLive.gridCost(watts = -1_000.0, priceMinor = 80.0, currency = "SEK"))
            assertNull(NodeLive.gridCost(watts = 10.0, priceMinor = 80.0, currency = "SEK"))
            val share = NodeLive.solarShare(madeW = 2_460.0, forecastW = 3_000.0)
            assertTrue(share == "82 % of forecast" || share == "82 % of forecast", share)
            assertNull(NodeLive.solarShare(madeW = 50.0, forecastW = 60.0))
        }
        val shares = assertNotNull(NodeLive.homeShares(pvW = -2_000.0, batteryW = -1_000.0, gridW = 1_000.0))
        assertTrue(shares.sun == 0.5 && shares.battery == 0.25 && shares.grid == 0.25)
        // Charging the battery and selling take nothing from the home's share.
        val sunOnly = NodeLive.homeShares(pvW = -4_000.0, batteryW = 1_000.0, gridW = -2_000.0)
        assertEquals(1.0, sunOnly?.sun)
    }

    /**
     * The sun's second fact is never empty while the box has a forecast:
     * what the rest of today should bring while it shines, and when it
     * comes back while it is down.
     */
    @Test
    fun theSunSaysWhatTheRestOfTodayBringsOrWhenItRises() {
        // Quarters from 00:00 UTC on 2 January 2026: dark until 07:45, then
        // 2 kW until 15:00, dark again, and up at 07:45 the next day.
        val day0 = 1_767_312_000_000.0
        val q = 900_000.0
        val slots = (0 until 4 * 36).map { i ->
            val hour = (i % 96) / 4.0
            PlanModel.Forecast(startMs = day0 + i * q, durationMs = q, pvW = if (hour >= 7.75 && hour < 15) 2_000.0 else 0.0, loadW = 500.0, priceMinor = null)
        }
        AppWords.withLanguage(Language.EN) {
            assertEquals("sun from about 07:45", NodeLive.solarOutlook(slots, nowMs = day0 + 5 * 3_600_000, zone = utc))
            // At noon, 2 kW for three more hours.
            assertEquals("6.0\u00A0kWh expected", NodeLive.solarOutlook(slots, nowMs = day0 + 12 * 3_600_000, zone = utc))
            // In the evening the next rise is tomorrow's.
            assertEquals("sun from about 07:45", NodeLive.solarOutlook(slots, nowMs = day0 + 20 * 3_600_000, zone = utc))
            // Nearly gone: the last quarter's 25 Wh is not worth a line.
            assertEquals("sun from about 07:45", NodeLive.solarOutlook(slots, nowMs = day0 + 14.99 * 3_600_000, zone = utc))
            assertNull(NodeLive.solarOutlook(emptyList(), nowMs = day0, zone = utc))
            // A plan made this minute starts a few seconds after the minute.
            val late = slots.map { PlanModel.Forecast(it.startMs + 20_000, it.durationMs, it.pvW, it.loadW, null) }
            assertEquals(true, NodeLive.solarOutlook(late, nowMs = day0 + 12 * 3_600_000, zone = utc)?.endsWith("kWh expected"))
            // One that starts hours from now says nothing of the sun now.
            assertNull(NodeLive.solarOutlook(slots.drop(60), nowMs = day0 + 5 * 3_600_000, zone = utc))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("sol från cirka 07:45", NodeLive.solarOutlook(slots, nowMs = day0 + 5 * 3_600_000, zone = utc))
            assertEquals("6,0\u00A0kWh väntas", NodeLive.solarOutlook(slots, nowMs = day0 + 12 * 3_600_000, zone = utc))
        }
    }

    /** Two fingers on the live trace: the hero shortens its words, never its type. */
    @Test
    fun aSpanOnTheTraceSaysItsMinutesAndMeanInShortWords() {
        val t = 1_767_312_000_000.0 + (5 * 3_600 + 44 * 60 + 16) * 1_000
        AppWords.withLanguage(Language.EN) {
            assertEquals("05:44–05:47 · avg 437 W", NodeLive.spanWords(fromMs = t, toMs = t + 3 * 60_000, meanW = -437.0, zone = utc))
            assertEquals("05:44 · avg 437 W", NodeLive.spanWords(fromMs = t, toMs = t + 20_000, meanW = 437.0, zone = utc))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("05:44–05:47 · snitt 437 W", NodeLive.spanWords(fromMs = t, toMs = t + 3 * 60_000, meanW = 437.0, zone = utc))
        }
    }

    @Test
    fun aChipAddsOrTakesAwayASeriesAndTheLastOneStays() {
        var series = SeriesPick.read(null, own = EnergyNode.BATTERY)
        assertEquals(listOf(EnergyNode.BATTERY), series)
        series = SeriesPick.toggled(series, EnergyNode.GRID, own = EnergyNode.BATTERY)
        series = SeriesPick.toggled(series, EnergyNode.SOLAR, own = EnergyNode.BATTERY)
        // The node's own series first, the rest in Now's order.
        assertEquals(listOf(EnergyNode.BATTERY, EnergyNode.SOLAR, EnergyNode.GRID), series)
        series = SeriesPick.toggled(series, EnergyNode.BATTERY, own = EnergyNode.BATTERY)
        assertEquals(listOf(EnergyNode.SOLAR, EnergyNode.GRID), series)
        series = SeriesPick.toggled(series, EnergyNode.SOLAR, own = EnergyNode.BATTERY)
        assertEquals(listOf(EnergyNode.GRID), SeriesPick.toggled(series, EnergyNode.GRID, own = EnergyNode.BATTERY))
        assertEquals(listOf(EnergyNode.HOME, EnergyNode.GRID), SeriesPick.read("grid,bogus,home", own = EnergyNode.BATTERY))
        assertEquals(listOf(EnergyNode.SOLAR), SeriesPick.read("", own = EnergyNode.SOLAR))
    }

    @Test
    fun everyNewWordHasSwedish() {
        for (key in listOf("LIVE", "CALCULATED", "NO READING YET", "AS OF %@", "ENCRYPTED VIA FTW CLOUD", "VIA FTW CLOUD", "READS EVERY %@ S", "LIVE · LAST 5 MIN", "5 min: made %@", "earns ≈ %@", "%@ of forecast")) {
            assertTrue(NodeWords.sv[key] != null, key)
        }
    }
}
