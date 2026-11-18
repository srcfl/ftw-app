package energy.ftw.kit.format

import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Contract.FID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * FTWKitTests/FormatTests.swift's `FormatTests` suite: the sentences and
 * figures the web app's own tests pin, so both apps say the same thing
 * about the same house, from the car's words to the flow and the
 * explanations.
 */
class FormatTests {
    private fun lp(json: String): Loadpoint = Loadpoint.from(checkNotNull(parseJson(json)))

    @Test
    fun evSentencesSayOnlyWhatTheBoxSaid() {
        AppWords.withLanguage(Language.EN) {
            val unplugged = lp("""{"id":"a","plugged_in":false,"current_soc":0.5}""")
            assertEquals("Not plugged in", EVText.status(unplugged))
            assertNull(unplugged.socPct)

            val charging = lp("""{"id":"a","plugged_in":true,"current_power_w":7200,"current_soc":0.41,"delivered_wh_session":3040}""")
            assertEquals("Charging at 7.2 kW", EVText.status(charging))
            assertEquals(41.0, charging.socPct)
            assertEquals("3.0 kWh this session", EVText.session(charging))

            val paused = lp("""{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":0,"manual":{"state":"paused"}}""")
            assertTrue(EVText.isPaused(paused))
            assertEquals("Paused by you", EVText.status(paused))

            val stale = lp("""{"id":"a","plugged_in":true,"charger":{"known":true,"available":false}}""")
            assertEquals("Charger status is out of date.", EVText.status(stale))

            assertEquals("every day", EVText.days(0))
            assertEquals("weekdays", EVText.days(0b0011111))
            assertEquals("weekends", EVText.days(0b1100000))
            assertEquals("Mon, Wed", EVText.days(0b0000101))
        }
    }

    /**
     * After the box lost sight of the charger it keeps a zero hold nobody
     * chose. The phone once read that as Charge now already on, so the
     * button did nothing, while the web's worked (xorath, 6 Nov 2026).
     */
    @Test
    fun aHoldTheBoxCouldNotConfirmWaitsForAChoice() {
        AppWords.withLanguage(Language.EN) {
            val waiting = lp(
                """{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":0,"manual_restore_unconfirmed":true,"manual":{"state":"paused"}}""",
            )
            assertNull(EVText.holdChoice(waiting))
            assertFalse(EVText.isHolding(waiting))
            assertFalse(EVText.isPaused(waiting))
            for (choice in EVText.HoldChoice.entries) assertTrue(EVText.tapSends(choice, waiting))
            assertEquals("Charging waits for a choice. FTW could not confirm the charger.", EVText.status(waiting))
        }
    }

    @Test
    fun aTapOnTheChosenOneSendsOnlyForACarNotDrawing() {
        val plan = lp("""{"id":"a","plugged_in":true}""")
        assertEquals(EVText.HoldChoice.PLAN, EVText.holdChoice(plan))
        assertFalse(EVText.tapSends(EVText.HoldChoice.PLAN, plan))
        assertTrue(EVText.tapSends(EVText.HoldChoice.CHARGE_NOW, plan))
        assertTrue(EVText.tapSends(EVText.HoldChoice.PAUSE, plan))

        val idle = lp("""{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":11000,"current_power_w":0}""")
        assertEquals(EVText.HoldChoice.CHARGE_NOW, EVText.holdChoice(idle))
        assertTrue(EVText.tapSends(EVText.HoldChoice.CHARGE_NOW, idle))

        val drawing = lp("""{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":11000,"current_power_w":7200}""")
        assertFalse(EVText.tapSends(EVText.HoldChoice.CHARGE_NOW, drawing))
        assertTrue(EVText.tapSends(EVText.HoldChoice.PLAN, drawing))

        val paused = lp("""{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":0}""")
        assertEquals(EVText.HoldChoice.PAUSE, EVText.holdChoice(paused))
        assertFalse(EVText.tapSends(EVText.HoldChoice.PAUSE, paused))
    }

    /**
     * A level from the car is as old as the car's report. Any other level
     * is the box's account as of its answer.
     */
    @Test
    fun theCarsLevelCarriesWhenItWasRead() {
        val fromCar = lp("""{"id":"a","plugged_in":true,"current_soc":0.6,"soc_source":"vehicle","vehicle_soc_age_s":120}""")
        assertEquals(880_000.0, fromCar.socReadAtMs(answeredAtMs = 1_000_000.0))
        val assumed = lp("""{"id":"a","plugged_in":true,"current_soc":0.2,"soc_source":"assumed"}""")
        assertEquals(1_000_000.0, assumed.socReadAtMs(answeredAtMs = 1_000_000.0))
        val unplugged = lp("""{"id":"a","plugged_in":false,"current_soc":0.6}""")
        assertNull(unplugged.socReadAtMs(answeredAtMs = 1_000_000.0))
    }

    @Test
    fun chargeCurrentFallsBackLikeTheBoxPage() {
        val bare = lp("""{"id":"a","plugged_in":true}""")
        assertEquals(EVText.Current(minA = 6, maxA = 16, wattsPerAmp = 690.0, phases = 3), EVText.current(bare))
        val capped = lp("""{"id":"a","plugged_in":true,"max_charge_w":11000,"min_charge_w":4140}""")
        // 16 A is 11 040 W, above the charger's ceiling: the ceiling wins.
        assertEquals(11_000.0, EVText.watts(capped, amps = 16))
        assertEquals("16 A · 11.0 kW", EVText.readout(capped, amps = 16))
    }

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
