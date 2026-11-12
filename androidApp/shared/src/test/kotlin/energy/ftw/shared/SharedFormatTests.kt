package energy.ftw.shared

import energy.ftw.shared.Words.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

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
        val quiet = band(CarrierKind.RELAY, SourceState.STALE, 5_000.0, SessionPhase.STREAMING)
        assertEquals("Encrypted relay connected · readings", quiet.message)
        assertEquals(Freshness.Tone.STALE, quiet.tone)
        assertFalse(quiet.message.lowercase().contains("live"))
        assertEquals("Live via encrypted relay", band(CarrierKind.RELAY, SourceState.LIVE, 0.0, SessionPhase.STREAMING).message)
        assertNull(band(CarrierKind.RELAY, SourceState.LIVE, 0.0, SessionPhase.STREAMING).age)
        // A starting box shows its own progress.
        val booting = band(CarrierKind.NONE, SourceState.STALE, 5_000.0, SessionPhase.BOOTING, transport = CarrierKind.RELAY, boot = 40)
        assertEquals("Your box is starting", booting.message)
        assertEquals("40%", booting.wait)
        // After a restart the box cannot place the reading: a dash, never a guess.
        assertEquals("—", band(CarrierKind.CACHE, SourceState.STALE, null, SessionPhase.HANDSHAKING, transport = CarrierKind.RELAY).age)
        assertEquals(
            "Securing encrypted relay",
            band(CarrierKind.CACHE, SourceState.STALE, null, SessionPhase.HANDSHAKING, transport = CarrierKind.RELAY).message,
        )
    }

    /**
     * A relay that turned this phone away is busy, not broken, and has no
     * countdown: waiting longer does not help.
     */
    @Test
    fun aFullRelayIsBusy() = Words.withLanguage(Language.EN) {
        val busy = Freshness.band(
            carrier = CarrierKind.NONE, transport = CarrierKind.RELAY, srcState = SourceState.STALE, ageMs = 60_000.0,
            phase = SessionPhase.FAILED, waitMs = 9_000.0, bootPct = null, noCarrier = false, busy = true,
        )
        assertEquals(Freshness.Tone.BUSY, busy.tone)
        assertEquals("FTW is busy", busy.message)
        assertNull(busy.wait)
        assertEquals("1 min ago", busy.age)
        // Once a carrier streams again, busy no longer applies.
        val live = Freshness.band(
            carrier = CarrierKind.RELAY, transport = CarrierKind.RELAY, srcState = SourceState.LIVE, ageMs = 0.0,
            phase = SessionPhase.STREAMING, waitMs = 0.0, bootPct = null, noCarrier = false, busy = true,
        )
        assertEquals(Freshness.Tone.LIVE, live.tone)
    }
}
