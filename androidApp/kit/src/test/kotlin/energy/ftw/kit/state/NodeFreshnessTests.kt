package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.protocol.SessionState
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.FieldDef
import energy.ftw.wire.protocol.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Freshness, per source. Ported from FTWKitTests/NodeTests.swift,
 * `NodeFreshnessTests`, over the session's [SessionState].
 */
class NodeFreshnessTests {
    private fun session(state: SourceState = SourceState.LIVE, srcId: String? = "inv", lastOkAgo: Double = 400.0): SessionState =
        SessionState(
            uptimeMs = 3_600_000.0,
            fields = mapOf(Contract.FID.PV_W to -2_000.0, Contract.FID.GRID_W to 300.0),
            dict = mapOf(
                Contract.FID.PV_W to FieldDef(name = "pv_w", unit = "W", srcId = srcId),
                Contract.FID.GRID_W to FieldDef(name = "grid_w", unit = "W", srcId = "meter"),
            ),
            sources = mapOf(
                "inv" to Source(kind = "inverter", name = "sungrow", lastOkMs = 3_600_000 - lastOkAgo, staleAfterMs = 10_000.0, state = state),
                "meter" to Source(kind = "meter", name = "sdm630", lastOkMs = 3_600_000.0 - 200, staleAfterMs = 10_000.0, state = SourceState.LIVE),
            ),
        )

    @Test
    fun liveIsTheCarrierAndTheSourceAtOnce() {
        val f = NodeFreshness.of(Contract.FID.PV_W, session(), CarrierKind.TUNNEL, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        assertTrue(f.live)
        assertEquals(SourceState.LIVE, f.srcState)
        assertEquals(400.0, f.ageMs)
        assertEquals("sungrow", f.sourceName)
        // The same reading over no carrier is not live, however healthy.
        val none = NodeFreshness.of(Contract.FID.PV_W, session(), CarrierKind.NONE, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        assertFalse(none.live)
        assertEquals(SourceState.LIVE, none.srcState)
    }

    @Test
    fun aQuietDeviceIsNotLiveWhileItsNeighbourIs() {
        val s = session(state = SourceState.STALE, lastOkAgo = 40_000.0)
        val pv = NodeFreshness.of(Contract.FID.PV_W, s, CarrierKind.TUNNEL, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        val grid = NodeFreshness.of(Contract.FID.GRID_W, s, CarrierKind.TUNNEL, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        assertFalse(pv.live)
        assertEquals(SourceState.STALE, pv.srcState)
        assertEquals(40_000.0, pv.ageMs)
        assertTrue(grid.live)
        val down = NodeFreshness.of(
            Contract.FID.PV_W, session(state = SourceState.DOWN), CarrierKind.TUNNEL, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE,
        )
        assertEquals(SourceState.DOWN, down.srcState)
    }

    @Test
    fun aQuietStreamLagsAndACacheIsStale() {
        val lagging = NodeFreshness.of(Contract.FID.PV_W, session(), CarrierKind.TUNNEL, streamQuietMs = 5_000.0, shelfMs = null, fallback = SourceState.LIVE)
        assertEquals(SourceState.LAGGING, lagging.srcState)
        assertFalse(lagging.live)
        assertEquals(5_400.0, lagging.ageMs)
        val cached = NodeFreshness.of(Contract.FID.PV_W, session(), CarrierKind.CACHE, streamQuietMs = 0.0, shelfMs = 60_000.0, fallback = SourceState.STALE)
        assertEquals(SourceState.STALE, cached.srcState)
        assertEquals(CarrierKind.CACHE, cached.carrier)
        assertEquals(60_400.0, cached.ageMs)
        assertFalse(cached.live)
    }

    @Test
    fun noFieldIsNeverAndNoSourceTakesTheHomes() {
        val never = NodeFreshness.of(Contract.FID.BATTERY_W, session(), CarrierKind.TUNNEL, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        assertEquals(SourceState.NEVER, never.srcState)
        assertFalse(never.live)
        // A field the box computes itself names no source.
        val computed = NodeFreshness.of(
            Contract.FID.PV_W, session(srcId = null), CarrierKind.TUNNEL, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LAGGING,
        )
        assertEquals(SourceState.LAGGING, computed.srcState)
    }

    /**
     * 0.3.0 said "Not live, just now" on every node read through FTW Cloud,
     * and Now's flow stood still: the rule knew only the retired relay.
     */
    @Test
    fun aLiveReadingThroughFTWCloudIsLive() {
        for (carrier in listOf(CarrierKind.TUNNEL, CarrierKind.WEBRTC, CarrierKind.CLOUD)) {
            assertTrue(NodeFreshness(carrier, SourceState.LIVE, 0.0, null).live, "$carrier")
            assertFalse(NodeFreshness(carrier, SourceState.STALE, 0.0, null).live, "$carrier")
        }
        for (carrier in listOf(CarrierKind.CACHE, CarrierKind.NONE)) {
            assertFalse(NodeFreshness(carrier, SourceState.LIVE, 0.0, null).live, "$carrier")
        }
    }

    @Test
    fun nowDrawsEachNodeWithItsOwnFreshness() {
        val s = session(state = SourceState.STALE, lastOkAgo = 40_000.0)
        val readings = AppWords.withLanguage(Language.EN) {
            NowFlow.readings(
                fields = s.fields,
                freshness = { NodeFreshness.of(it, s, CarrierKind.TUNNEL, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE) },
            )
        }
        val solar = readings.first { it.node == EnergyNode.SOLAR }
        val grid = readings.first { it.node == EnergyNode.GRID }
        assertFalse(solar.freshness.live)
        assertTrue(grid.freshness.live)
        // Solar shows what it makes, the grid what it buys; no minus sign.
        assertEquals(2_000.0, solar.watts)
        assertEquals("producing", solar.word)
        assertEquals("buying", grid.word)
        // No battery and no car field: no node rather than a dead one.
        assertFalse(readings.any { it.node == EnergyNode.BATTERY || it.node == EnergyNode.CAR })
    }
}
