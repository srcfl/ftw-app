package energy.ftw.kit.format

import energy.ftw.wire.protocol.Contract.FID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The flow test of FTWKitTests/FormatTests.swift's `FormatTests` suite.
 * Its other tests cover the explanation and the car's words, which come
 * with their own ports.
 */
class FormatTests {
    @Test
    fun flowUsesMagnitudesAndDirections() {
        val r = Flow.readings(fields = mapOf(FID.GRID_W to -1500.0, FID.PV_W to -4000.0, FID.BATTERY_W to 1200.0, FID.BATTERY_SOC to 612.0, FID.LOAD_W to 1300.0))
        val grid = r.nodes.first { it.role == Flow.Role.GRID }
        assertEquals(1.5, grid.kw)
        assertFalse(grid.toHub)
        assertEquals("exporting", grid.sub)
        val battery = r.nodes.first { it.role == Flow.Role.BATTERY }
        assertEquals("charging", battery.sub)
        assertEquals(61.0, battery.socPct)
        assertFalse(r.nodes.any { it.role == Flow.Role.EV })
        val overlaid = Flow.withLoadpointEV(mapOf(FID.LOAD_W to 9000.0, FID.EV_W to 0.0), evW = 7400.0)
        assertEquals(7400.0, overlaid[FID.EV_W])
        assertEquals(9000.0, overlaid[FID.LOAD_W])
    }
}
