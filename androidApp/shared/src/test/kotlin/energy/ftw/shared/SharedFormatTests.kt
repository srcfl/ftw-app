package energy.ftw.shared

import energy.ftw.shared.Words.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The formatters a widget needs, pinned to the web app's own cases. Ported
 * from FTWSharedTests/SharedFormatTests.swift. These read English, as the
 * iPhone's tests run in the development language.
 */
class SharedFormatTests {
    @Test
    fun powerNeverShowsARawMinus() = Words.withLanguage(Language.EN) {
        for (w in listOf(-1_000_000.0, -4200.0, -60.0, 0.0, 60.0, 4200.0)) {
            assertFalse(PowerFormat.parts(w).text.startsWith("-"))
        }
        assertEquals(PowerFormat.Direction.INTO, PowerFormat.parts(4200.0).direction)
        assertEquals(PowerFormat.Direction.OUT, PowerFormat.parts(-4200.0).direction)
        assertEquals(PowerFormat.Direction.IDLE, PowerFormat.direction(PowerFormat.NOISE_W - 1))
        assertEquals(PowerFormat.Direction.OUT, PowerFormat.direction(-PowerFormat.NOISE_W))
        assertEquals("9.9", PowerFormat.parts(9900.0).text)
        assertEquals("11", PowerFormat.parts(11_400.0).text)
        assertEquals("5 kW", PowerFormat.scale(5000.0))
        assertEquals("1.5 kW", PowerFormat.scale(1500.0))
        assertEquals(PowerFormat.scale(5000.0), PowerFormat.scale(-5000.0))
        assertEquals("", PowerFormat.scale(Double.NaN))
        assertEquals("88", PowerFormat.soc(875.0))
        assertEquals("—", PowerFormat.soc(Double.NaN))
        assertEquals("just now", PowerFormat.age(0.0))
        assertEquals("30s ago", PowerFormat.age(30_000.0))
        assertEquals("1 min ago", PowerFormat.age(90_000.0))
        assertEquals("1 h ago", PowerFormat.age(3_600_000.0))
        assertEquals("unknown", PowerFormat.age(null))
    }

    @Test
    fun pricesInTheChartsUnit() = Words.withLanguage(Language.EN) {
        assertEquals("144.0", PriceUnits.text(144.0, "SEK"))
        assertEquals("cent/kWh", PriceUnits.unit("EUR").perKwh)
        assertEquals("4.00", PriceUnits.text(400.0, "CZK"))
        assertEquals("XYZ/kWh", PriceUnits.unit("XYZ").perKwh)
        val day = 1_750_000_000_000.0
        val slots = listOf(
            PriceSlot(startMs = day, durationMs = 3_600_000.0, spotMinor = 1.0, totalMinor = 1.0),
            PriceSlot(startMs = day + 7_200_000, durationMs = 3_600_000.0, spotMinor = 1.0, totalMinor = 1.0),
        )
        assertTrue(PriceUnits.hasHole(slots, fromMs = day))
        assertTrue(PriceUnits.hasHole(slots.takeLast(1), fromMs = day))
        assertFalse(PriceUnits.hasHole(slots.take(1), fromMs = day))
    }

    private fun band(
        carrier: CarrierKind,
        src: SourceState,
        age: Double?,
        phase: SessionPhase,
        transport: CarrierKind = CarrierKind.NONE,
        wait: Double = 0.0,
        boot: Int? = null,
        noCarrier: Boolean = false,
    ): Freshness.Band = Freshness.band(
        carrier = carrier,
        transport = transport,
        srcState = src,
        ageMs = age,
        phase = phase,
        waitMs = wait,
        bootPct = boot,
        noCarrier = noCarrier,
    )

    @Test
    fun theBandMatchesTheWebAppsCases() = Words.withLanguage(Language.EN) {
        // A decision about the phone is not a connection fault.
        val ended = band(CarrierKind.NONE, SourceState.STALE, 7_200_000.0, SessionPhase.TERMINATED)
        assertEquals("Access ended", ended.message)
        // No carrier at all: no promise of a retry.
        val lost = band(CarrierKind.NONE, SourceState.STALE, 60_000.0, SessionPhase.FAILED, noCarrier = true)
        assertEquals("Can't reach your box", lost.message)
        assertEquals(Freshness.Tone.LOST, lost.tone)
        assertNull(lost.wait)
        // A carrier healing itself says so, with its elapsed time.
        val healing = band(CarrierKind.NONE, SourceState.STALE, 60_000.0, SessionPhase.FAILED, wait = 7_000.0)
        assertEquals("Reconnecting to your box", healing.message)
        assertEquals("7s", healing.wait)
        assertEquals("1 min ago", healing.age)
        // Live only for live readings.
        val quiet = band(CarrierKind.TUNNEL, SourceState.STALE, 5_000.0, SessionPhase.STREAMING)
        assertEquals("Encrypted via FTW Cloud · readings", quiet.message)
        assertEquals(Freshness.Tone.STALE, quiet.tone)
        assertFalse(quiet.message.lowercase().contains("live"))
        assertEquals("Live, encrypted via FTW Cloud", band(CarrierKind.TUNNEL, SourceState.LIVE, 0.0, SessionPhase.STREAMING).message)
        assertNull(band(CarrierKind.TUNNEL, SourceState.LIVE, 0.0, SessionPhase.STREAMING).age)
        // The home link keeps its own words.
        assertEquals("Live at home", band(CarrierKind.WEBRTC, SourceState.LIVE, 0.0, SessionPhase.STREAMING).message)
        assertEquals("Home link connected · readings", band(CarrierKind.WEBRTC, SourceState.STALE, 5_000.0, SessionPhase.STREAMING).message)
        // A starting box shows its own progress.
        val booting = band(CarrierKind.NONE, SourceState.STALE, 5_000.0, SessionPhase.BOOTING, transport = CarrierKind.TUNNEL, boot = 40)
        assertEquals("Your box is starting", booting.message)
        assertEquals("40%", booting.wait)
        // After a restart the box cannot place the reading: a dash, never a guess.
        assertEquals("—", band(CarrierKind.CACHE, SourceState.STALE, null, SessionPhase.HANDSHAKING, transport = CarrierKind.TUNNEL).age)
        assertEquals(
            "Securing link via FTW Cloud",
            band(CarrierKind.CACHE, SourceState.STALE, null, SessionPhase.HANDSHAKING, transport = CarrierKind.TUNNEL).message,
        )
    }

    /**
     * FTW Cloud turned this phone away because the home is full: busy, not
     * broken, and no countdown, since waiting longer does not help.
     */
    @Test
    fun aFullHomeIsBusy() = Words.withLanguage(Language.EN) {
        val busy = Freshness.band(
            carrier = CarrierKind.NONE, transport = CarrierKind.TUNNEL, srcState = SourceState.STALE, ageMs = 60_000.0,
            phase = SessionPhase.FAILED, waitMs = 9_000.0, bootPct = null, noCarrier = false, busy = true,
        )
        assertEquals(Freshness.Tone.BUSY, busy.tone)
        assertEquals("FTW is busy", busy.message)
        assertNull(busy.wait)
        assertEquals("1 min ago", busy.age)
        // Once a carrier streams again, busy no longer applies.
        val live = Freshness.band(
            carrier = CarrierKind.TUNNEL, transport = CarrierKind.TUNNEL, srcState = SourceState.LIVE, ageMs = 0.0,
            phase = SessionPhase.STREAMING, waitMs = 0.0, bootPct = null, noCarrier = false, busy = true,
        )
        assertEquals(Freshness.Tone.LIVE, live.tone)
    }

    @Test
    fun thePriceCardFindsTheCheapestTwoHoursAhead() = Words.withLanguage(Language.EN) {
        val hour = 3_600_000.0
        val day = 1_750_000_000_000.0
        val totals = listOf(100.0, 120.0, 40.0, 30.0, 35.0, 200.0, -5.0, 90.0)
        val slots = totals.mapIndexed { i, t -> PriceSlot(startMs = day + i * hour, durationMs = hour, spotMinor = t, totalMinor = t) }
        val prices = Prices("SE3", "SEK", slots, stale = false)
        val s = PriceStrip.summary(prices, nowMs = day + 1.5 * hour)
        assertEquals(120.0, s.current?.totalMinor)
        // The slot already over is not ahead.
        assertEquals(7, s.bars.size)
        assertEquals(true, s.bars.firstOrNull()?.current)
        assertEquals(PriceStrip.Tone.NEGATIVE, s.bars.firstOrNull { it.minor == -5.0 }?.tone)
        assertEquals(PriceStrip.Tone.DEAR, s.bars.firstOrNull { it.minor == 200.0 }?.tone)
        assertEquals(PriceStrip.Tone.CHEAP, s.bars.firstOrNull { it.minor == 30.0 }?.tone)
        // 30 then 35 beats 40 then 30: two whole hours in a row, the lowest mean.
        assertEquals(PriceStrip.Block(meanMinor = 32.5, startMs = day + 3 * hour, endMs = day + 5 * hour), s.cheapest)
        assertEquals("144", PriceStrip.text(144.4, "SEK"))
        assertEquals("14.4", PriceStrip.text(14.44, "SEK"))
        assertEquals("—", PriceStrip.text(null, "SEK"))
        // Now's figure: whole öre, and the decimals of a currency counted
        // in whole units.
        assertEquals("14", PriceStrip.whole(14.44, "SEK"))
        assertEquals("88", PriceStrip.whole(87.6, "SEK"))
        assertEquals("144", PriceStrip.whole(144.4, "EUR"))
        assertEquals("3.52", PriceStrip.whole(352.0, "CZK"))
        assertEquals("—", PriceStrip.whole(null, "SEK"))
    }
}
