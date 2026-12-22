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
        val f = NodeFreshness.of(Contract.FID.PV_W, session(), CarrierKind.RELAY, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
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
        val pv = NodeFreshness.of(Contract.FID.PV_W, s, CarrierKind.RELAY, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        val grid = NodeFreshness.of(Contract.FID.GRID_W, s, CarrierKind.RELAY, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        assertFalse(pv.live)
        assertEquals(SourceState.STALE, pv.srcState)
        assertEquals(40_000.0, pv.ageMs)
        assertTrue(grid.live)
        val down = NodeFreshness.of(
            Contract.FID.PV_W, session(state = SourceState.DOWN), CarrierKind.RELAY, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE,
        )
        assertEquals(SourceState.DOWN, down.srcState)
    }

    @Test
    fun aQuietStreamLagsAndACacheIsStale() {
        val lagging = NodeFreshness.of(Contract.FID.PV_W, session(), CarrierKind.RELAY, streamQuietMs = 5_000.0, shelfMs = null, fallback = SourceState.LIVE)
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
        val never = NodeFreshness.of(Contract.FID.BATTERY_W, session(), CarrierKind.RELAY, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE)
        assertEquals(SourceState.NEVER, never.srcState)
        assertFalse(never.live)
        // A field the box computes itself names no source.
        val computed = NodeFreshness.of(
            Contract.FID.PV_W, session(srcId = null), CarrierKind.RELAY, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LAGGING,
        )
        assertEquals(SourceState.LAGGING, computed.srcState)
    }

    /**
     * 0.3.0 said "Not live, just now" on every node read through FTW Cloud,
     * and Now's flow stood still: the rule knew only the relay.
     */
    @Test
    fun aLiveReadingThroughFTWCloudIsLive() {
        for (carrier in listOf(CarrierKind.RELAY, CarrierKind.WEBRTC, CarrierKind.CLOUD)) {
            assertTrue(NodeFreshness(carrier, SourceState.LIVE, 0.0, null).live, "$carrier")
            assertFalse(NodeFreshness(carrier, SourceState.STALE, 0.0, null).live, "$carrier")
        }
        for (carrier in listOf(CarrierKind.CACHE, CarrierKind.NONE)) {
            assertFalse(NodeFreshness(carrier, SourceState.LIVE, 0.0, null).live, "$carrier")
        }
    }

    /**
     * The box sends 0 for a device it has not read once, as for the first
     * seconds after it was added: no reading, never 0 W.
     */
    @Test
    fun aDeviceNeverReadIsNoReadingAndNotZero() {
        fun at(state: SourceState) = NodeFreshness(CarrierKind.RELAY, state, null, null)
        fun drawn(fields: Map<Int, Double>, states: Map<Int, SourceState>) = AppWords.withLanguage(Language.EN) {
            NowFlow.readings(fields, { at(states[it] ?: SourceState.NEVER) }).associateBy { it.node }
        }
        val grid = Contract.FID.GRID_W
        val pv = Contract.FID.PV_W
        val battery = Contract.FID.BATTERY_W
        val zeros = mapOf(grid to 0.0, pv to 0.0, battery to 0.0, Contract.FID.BATTERY_SOC to 0.0)
        val new = drawn(zeros, emptyMap())
        for (node in listOf(EnergyNode.SOLAR, EnergyNode.BATTERY, EnergyNode.GRID)) {
            assertEquals(null, new[node]?.watts, "$node")
            assertEquals("no reading", new[node]?.word, "$node")
            assertEquals(null, new[node]?.levelPct, "$node")
        }
        assertTrue(NowFlow.nothingReadYet(zeros) { at(SourceState.NEVER) })
        // A 0 that was read is 0 W, also once its device has gone quiet.
        for (state in listOf(SourceState.LIVE, SourceState.LAGGING, SourceState.STALE, SourceState.DOWN)) {
            val read = drawn(zeros, mapOf(grid to state, pv to state, battery to state))
            assertEquals(0.0, read[EnergyNode.SOLAR]?.watts, "$state")
            assertEquals("resting", read[EnergyNode.BATTERY]?.word, "$state")
            assertEquals("balanced", read[EnergyNode.GRID]?.word, "$state")
            assertFalse(NowFlow.nothingReadYet(zeros) { at(state) }, "$state")
        }
        // One device read is a home with readings; the other says it has none.
        val one = drawn(zeros, mapOf(grid to SourceState.LIVE))
        assertEquals(0.0, one[EnergyNode.GRID]?.watts)
        assertEquals(null, one[EnergyNode.SOLAR]?.watts)
        assertFalse(NowFlow.nothingReadYet(zeros) { at(if (it == grid) SourceState.LIVE else SourceState.NEVER) })
        // A figure the box did send is shown, whatever it says of its source,
        // and the home's own use, which has no device.
        val figures = drawn(mapOf(grid to 700.0, Contract.FID.LOAD_W to 0.0), emptyMap())
        assertEquals(700.0, figures[EnergyNode.GRID]?.watts)
        assertEquals(0.0, figures[EnergyNode.HOME]?.watts)
        assertFalse(NowFlow.nothingReadYet(emptyMap()) { at(SourceState.NEVER) })
    }

    @Test
    fun nowDrawsEachNodeWithItsOwnFreshness() {
        val s = session(state = SourceState.STALE, lastOkAgo = 40_000.0)
        val readings = AppWords.withLanguage(Language.EN) {
            NowFlow.readings(
                fields = s.fields,
                freshness = { NodeFreshness.of(it, s, CarrierKind.RELAY, streamQuietMs = 0.0, shelfMs = null, fallback = SourceState.LIVE) },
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
