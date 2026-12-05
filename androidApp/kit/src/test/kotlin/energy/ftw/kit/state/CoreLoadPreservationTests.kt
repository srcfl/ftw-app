package energy.ftw.kit.state

import energy.ftw.kit.format.Flow
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SourceState
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Contract.FID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Core owns the house load: Now never invents or adjusts it. Ported from
 * FTWKitTests/CoreLoadPreservationTests.swift. The watch's half of the
 * last two tests (`WatchShare`) comes with the watch port.
 */
class CoreLoadPreservationTests {
    @Test
    fun chargerDisplayKeepsTheCoreLoadUnchangedOrAbsent() {
        for (load in listOf(null, 0.0, 25.75, 9_000.0, -20.0)) {
            for (wireEV in listOf(null, 0.0, 7_400.0)) {
                val original = buildMap {
                    put(FID.GRID_W, 3_700.0)
                    put(FID.PV_W, -1_200.0)
                    load?.let { put(FID.LOAD_W, it) }
                    wireEV?.let { put(FID.EV_W, it) }
                }
                val shown = Flow.withLoadpointEV(original, evW = 7_400.0)
                assertEquals(load, shown[FID.LOAD_W])
                assertEquals(7_400.0, shown[FID.EV_W])
                assertEquals(original[FID.GRID_W], shown[FID.GRID_W])
                assertEquals(original[FID.PV_W], shown[FID.PV_W])
            }
        }
    }

    @Test
    fun bothInputFormatsKeepUnknownDistinctFromARecordedZero() {
        val missingStream: Double? = Flow.readings(fields = emptyMap()).loadKw
        val missingStatus: Double? = Flow.readings(status = assertNotNull(parseJson("{}"))).loadKw
        assertNull(missingStream)
        assertNull(missingStatus)
        val nullStatus: Double? = Flow.readings(status = assertNotNull(parseJson("""{"load_w":null}"""))).loadKw
        assertNull(nullStatus)
        assertEquals(0.0, Flow.readings(fields = mapOf(FID.LOAD_W to 0.0)).loadKw)
        assertEquals(0.0, Flow.readings(status = assertNotNull(parseJson("""{"load_w":0}"""))).loadKw)
        assertEquals(1.25, Flow.readings(fields = mapOf(FID.LOAD_W to 1_250.0)).loadKw)
    }

    @Test
    fun aHomeWithNoCoreLoadStillHasAnUnknownReading() {
        val readings = NowFlow.readings(
            fields = mapOf(FID.GRID_W to 3_700.0),
            freshness = { NodeFreshness(CarrierKind.TUNNEL, SourceState.NEVER, null, null) },
        )
        val home = readings.first { it.node == EnergyNode.HOME }
        assertNull(home.watts)
        assertFalse(home.flowing)
    }

    @Test
    fun nowAndWatchKeepCoreZeroAndNeverSubtractTheCharger() {
        for (load in listOf(null, 0.0, 1_600.0)) {
            var fields = buildMap {
                put(FID.GRID_W, 9_000.0)
                load?.let { put(FID.LOAD_W, it) }
            }
            fields = Flow.withLoadpointEV(fields, evW = 7_400.0)
            val current = fields
            val readings = NowFlow.readings(
                fields = current,
                freshness = { fid -> NodeFreshness(CarrierKind.TUNNEL, if (current[fid] == null) SourceState.NEVER else SourceState.LIVE, 0.0, null) },
                hasCar = true,
            )
            val home = readings.first { it.node == EnergyNode.HOME }
            assertEquals(load, home.watts)
        }
    }
}
