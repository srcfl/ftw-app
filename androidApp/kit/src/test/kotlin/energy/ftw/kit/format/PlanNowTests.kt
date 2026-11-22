package energy.ftw.kit.format

import energy.ftw.kit.state.ControlCheck
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** FTWKitTests/PlanNowTests.swift, whole. */
class PlanNowTests {
    private val morning = PlanNow(
        status = "off_plan", why = "less_solar", batteryW = -1231.0, plannedBatteryW = 2595.0,
        pvW = -1392.0, plannedPVW = -3814.0, loadW = 1230.0, plannedLoadW = 1219.0, evW = 0.0, plannedEVW = 0.0,
    )

    @Test
    fun saysWhatHappensBesideThePlan() {
        AppWords.withLanguage(Language.EN) {
            val w = assertNotNull(morning.words)
            assertEquals("Discharging 1.2 kW", w.now)
            assertEquals("Now: discharging 1.2 kW", w.nowLine)
            assertEquals("The plan said: charge 2.6 kW", w.plan)
            assertEquals("The sun gives 1.4 kW; the forecast said 3.8 kW.", w.why)
            assertEquals("The battery covers the home, so you buy less.", w.then)
            assertEquals("Discharging 1.2 kW. The plan said: charge 2.6 kW. The sun gives 1.4 kW; the forecast said 3.8 kW.", w.sentence)
            assertEquals("Discharging 1.2 kW, not as planned.", w.shorter.last())
        }
    }

    @Test
    fun saysItInSwedish() {
        AppWords.withLanguage(Language.SV) {
            val w = assertNotNull(morning.words)
            assertEquals("Nu: laddar ur 1,2 kW", w.nowLine)
            assertEquals("Planen sa: ladda 2,6 kW", w.plan)
            assertEquals("Solen ger 1,4 kW, prognosen sa 3,8 kW.", w.why)
            assertEquals("Batteriet täcker huset, så du köper mindre.", w.then)
        }
    }

    @Test
    fun staysQuietOnPlan() {
        val p = morning.copy(status = "as_planned")
        assertNull(p.words)
    }

    @Test
    fun readsTheBoxAndAnOldBox() {
        val doc = parseJson(
            """{"plan_now": {"status": "off_plan", "why": "more_home", "battery_w": 500, "planned_battery_w": 2000,
               "load_w": 2500, "planned_load_w": 1000, "settles_at_ms": 5000}}""",
        )
        val p = PlanNow.from(doc)
        assertTrue(p?.why == "more_home" && p.settlesAtMs == 5000.0)
        assertNull(PlanNow.from(parseJson("""{"plan_now": null}""")))
        assertNull(PlanNow.from(parseJson("""{"grid_w": 1}""")))
    }

    @Test
    fun wordsEveryCause() {
        AppWords.withLanguage(Language.EN) {
            var p = morning.copy(batteryW = 800.0)
            assertEquals("The battery charges with what is left over.", p.words?.then)
            p = p.copy(batteryW = 20.0)
            assertEquals("Idle", p.words?.now)
            assertEquals("Nothing is left over to charge with.", p.words?.then)
            p = morning.copy(plannedBatteryW = 0.0)
            assertEquals("The plan said: rest", p.words?.plan)
            p = morning.copy(why = "manual")
            assertEquals("You are holding the battery by hand.", p.words?.why)
            assertEquals("", p.words?.then)
            p = p.copy(why = "device", deviceReason = "fuse_limit")
            assertEquals("Limited by the main fuse.", p.words?.why)
            // A battery at what it can do now (srcfl/ftw#2068).
            assertEquals("At its usual limit.", p.copy(deviceReason = "learned_limit").words?.why)
            assertEquals("On standby.", p.copy(deviceReason = "device_standby").words?.why)
            p = p.copy(why = "other")
            assertEquals("FTW follows what the home and the sun do now, not the forecast.", p.words?.why)
            p = morning.copy(why = "less_home", plannedBatteryW = -3000.0, batteryW = -1000.0)
            assertEquals("The battery gives only what the home needs.", p.words?.then)
            p = morning.copy(pvW = null)
            assertEquals("FTW follows what the home and the sun do now, not the forecast.", p.words?.why)
        }
    }

    @Test
    fun aBatteryIsAsPlannedOnlyWhenTheBoxSaysSo() {
        AppWords.withLanguage(Language.EN) {
            var row = ControlRow(driver = "bat", kind = "battery", mode = "planner_arbitrage", status = "following", reason = "power_observed")
            row = row.copy(actualW = -2200.0)
            val zone = ZoneId.of("UTC")
            assertEquals("Discharging 2.2 kW as FTW asked.", ControlFeedback.sentence(row, zone))
            row = row.copy(onPlan = true)
            assertEquals("Discharging 2.2 kW as planned.", ControlFeedback.sentence(row, zone))
            row = row.copy(onPlan = false)
            assertEquals("Discharging 2.2 kW as FTW asked.", ControlFeedback.sentence(row, zone))
        }
    }

    @Test
    fun asksAgainWhenItSettlesAndWhileOffPlan() {
        var p = morning
        assertEquals(ControlCheck.PLAN_REREAD_MS, ControlCheck.planFollowUpMs(p, nowMs = 0.0))
        p = p.copy(settlesAtMs = 20_000.0)
        assertEquals(21_000.0, ControlCheck.planFollowUpMs(p, nowMs = 0.0))
        p = p.copy(settlesAtMs = -60_000.0) // already past by this phone's clock
        assertEquals(5_000.0, ControlCheck.planFollowUpMs(p, nowMs = 0.0))
        p = p.copy(settlesAtMs = 9_000_000.0)
        assertEquals(ControlCheck.PLAN_REREAD_MS + 5_000, ControlCheck.planFollowUpMs(p, nowMs = 0.0))
        p = p.copy(status = "as_planned", settlesAtMs = null)
        assertNull(ControlCheck.planFollowUpMs(p, nowMs = 0.0))
        assertNull(ControlCheck.planFollowUpMs(null, nowMs = 0.0))
    }
}
