package energy.ftw.kit.format

import energy.ftw.wire.protocol.Contract.FID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The flow and explanation tests of FTWKitTests/FormatTests.swift's
 * `FormatTests` suite. Its other tests cover the car's words, which come
 * with their own port.
 */
class FormatTests {
    @Test
    fun explanationsMatchTheWebApp() {
        fun explain(f: Map<Int, Double>, blocked: List<String> = emptyList(), ceiling: Double? = null): Explanation.Result =
            Explanation.explain(fields = f, dispatchBlockedBy = blocked, ceilingW = ceiling)
        val shaving = explain(mapOf(FID.GRID_W to 11_000.0, FID.PV_W to 0.0, FID.BATTERY_W to -4200.0, FID.LOAD_W to 15_200.0), ceiling = 11_000.0)
        assertEquals(Explanation.Situation.BATTERY_SHAVING, shaving.situation)
        assertEquals("The battery is supplying 4.2 kW to keep grid import below 11 kW.", shaving.headline)
        val covering = explain(mapOf(FID.GRID_W to 0.0, FID.PV_W to 0.0, FID.BATTERY_W to -2100.0, FID.LOAD_W to 2100.0))
        assertEquals("The battery is covering the house, so nothing is coming from the grid.", covering.headline)
        val importing = explain(mapOf(FID.GRID_W to 2400.0, FID.PV_W to 0.0, FID.BATTERY_W to 0.0, FID.LOAD_W to 2400.0))
        assertEquals("The house is drawing 2.4 kW from the grid.", importing.headline)
        assertEquals(
            Explanation.Situation.EXPORTING_SURPLUS,
            explain(mapOf(FID.GRID_W to -3000.0, FID.PV_W to -5000.0, FID.BATTERY_W to 0.0, FID.LOAD_W to 2000.0)).situation,
        )
        assertEquals(
            Explanation.Situation.CHARGING_FROM_SURPLUS,
            explain(mapOf(FID.GRID_W to 0.0, FID.PV_W to -5000.0, FID.BATTERY_W to 3000.0, FID.LOAD_W to 2000.0)).situation,
        )
        assertEquals(
            Explanation.Situation.SOLAR_COVERING,
            explain(mapOf(FID.GRID_W to 10.0, FID.PV_W to -2000.0, FID.BATTERY_W to 0.0, FID.LOAD_W to 2000.0)).situation,
        )
        assertEquals(
            Explanation.Situation.SOLAR_PARTIAL,
            explain(mapOf(FID.GRID_W to 800.0, FID.PV_W to -1200.0, FID.BATTERY_W to 0.0, FID.LOAD_W to 2000.0)).situation,
        )
        assertEquals(Explanation.Situation.DISPATCH_BLOCKED, explain(mapOf(FID.GRID_W to 2400.0, FID.LOAD_W to 2400.0), blocked = listOf("meter")).situation)
        assertEquals(Explanation.Situation.NO_DATA, explain(emptyMap()).situation)
        assertFalse(explain(mapOf(FID.GRID_W to -3000.0, FID.PV_W to -5000.0, FID.BATTERY_W to -100.0, FID.LOAD_W to 2000.0)).headline.contains("-"))
    }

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
