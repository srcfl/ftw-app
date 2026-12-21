package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.state.DeviceSetupModel.Phase
import energy.ftw.kit.state.PlanSetupModel.Fuse
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.ApiMethod
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A box with one battery, whose plan goes through [states] once it was asked to turn it on. */
private class PlanBox(
    var plan: String = OFF,
    private val states: MutableList<String?> = mutableListOf("working", null, "on"),
) : DeviceSetupBox {
    var sent: JsonElement? = null
    var refusal: Exception? = null
    var looks = """{"state":"done","site_meter":false,"devices":[]}"""

    override suspend fun call(method: ApiMethod, path: String, body: JsonElement?): JsonElement? = when {
        path == "/api/prices/zones" -> Json.parseToJsonElement(ZONES)
        path == "/api/discovery" -> Json.parseToJsonElement(looks)
        path == "/api/drivers/test" -> Json.parseToJsonElement("""{"ok":true}""")
        path == "/api/setup/plan" && method == ApiMethod.POST -> {
            refusal?.let { throw it }
            sent = body
            null
        }
        path == "/api/setup/plan" && sent != null -> {
            // Null: the box is restarting and does not answer.
            val state = (if (states.size > 1) states.removeAt(0) else states.first()) ?: throw BoxApiError("E_NO_ANSWER", "", null)
            Json.parseToJsonElement("""{"state":"$state"}""")
        }
        path == "/api/setup/plan" -> Json.parseToJsonElement(plan)
        else -> null
    }

    companion object {
        const val OFF = """{"state":"off","site_meter":true,"price_zone":"","fuse_a":0,"phases":3,
            "devices":[{"driver":"sungrow","name":"Sungrow SH","capacity_wh":0}]}"""
        const val ZONES = """{"zones":[{"code":"FI","country":"Finland","name":"Finland"},
            {"code":"NO1","country":"Norway","name":"Norway — Oslo"},
            {"code":"SE3","country":"Sweden","name":"Sweden — Stockholm"},
            {"code":"SE4","country":"Sweden","name":"Sweden — Malmö"}]}"""
    }
}

/** The twin of PlanSetupTests.swift. */
class PlanSetupTests {
    @Test
    fun threeAnswersTurnOnThePlan() = runTest {
        val box = PlanBox()
        val plan = PlanSetupModel(box, this, tick = {}, country = "Sweden")
        plan.load()
        assertTrue(plan.offered)
        assertEquals(listOf("SE3 · Stockholm", "SE4 · Malmö"), plan.homeAreas.map { it.label })
        AppWords.withLanguage(Language.EN) {
            assertEquals(listOf("Finland", "NO1 · Oslo", "Not in the list"), plan.otherAreas.map { it.label })
            assertEquals("20 A, 3 phases", Fuse(20, 3).label)
        }
        // Of several areas the owner chooses, and nothing is guessed.
        assertNull(plan.area)
        assertNull(plan.fuse)
        assertFalse(plan.ready)
        plan.area = plan.homeAreas.first()
        plan.fuse = Fuse(20, 3)
        assertFalse(plan.ready)
        plan.size("sungrow", "9,6")
        assertTrue(plan.ready)

        // The box restarts on the way and does not answer for a while.
        plan.turnOn()
        assertTrue(plan.isOn)
        assertNull(plan.message)
        assertEquals(
            Json.parseToJsonElement("""{"price_zone":"SE3","fuse_a":20,"phases":3,"batteries":{"sungrow":9600.0},"confirmed":true}"""),
            box.sent,
        )
    }

    @Test
    fun aBatterysSizeIsANumberAHomeCanHave() = runTest {
        val plan = PlanSetupModel(PlanBox(), this, tick = {}, country = "Finland")
        plan.load()
        // A country that is one area is chosen.
        assertEquals("FI", plan.area?.code)
        plan.fuse = Fuse(25, 3)
        for ((typed, good) in listOf("" to false, "0" to false, "9600" to false, "x" to false, "0.5" to true, " 10 " to true, "9.6" to true)) {
            plan.size("sungrow", typed)
            assertEquals(good, plan.ready, typed)
        }
    }

    @Test
    fun aMeterThatDoesNotAnswerIsSaidAndCanBeTriedAgain() = runTest {
        val plan = PlanSetupModel(PlanBox(states = mutableListOf("working", "failed", "on")), this, tick = {}, country = "Finland")
        plan.load()
        plan.fuse = Fuse(25, 3)
        plan.size("sungrow", "10")
        plan.turnOn()
        assertFalse(plan.isOn)
        assertFalse(plan.turningOn)
        assertEquals(NodeWords.text("The box could not read your meter, so it only measures for now. Try again."), plan.message)
        plan.turnOn()
        assertTrue(plan.isOn)
        assertNull(plan.message)
    }

    /** An unlock the owner dismissed is no fault; the button asks again. */
    @Test
    fun aDismissedUnlockSaysNothing() = runTest {
        val box = PlanBox()
        box.refusal = BoxApiError("E_NEEDS_STEP_UP", "", null)
        val plan = PlanSetupModel(box, this, tick = {}, country = "Finland")
        plan.load()
        plan.fuse = Fuse(25, 3)
        plan.size("sungrow", "10")
        plan.turnOn()
        assertNull(plan.message)
        assertFalse(plan.turningOn)
        assertTrue(plan.ready)
    }

    @Test
    fun nothingToControlIsNothingToAsk() = runTest {
        for (answer in listOf(
            PlanBox.OFF.replace(Regex("\\[\\{.*\\}\\]"), "[]"),
            PlanBox.OFF.replace("\"site_meter\":true", "\"site_meter\":false"),
            PlanBox.OFF.replace("\"off\"", "\"on\""),
            "{}",
        )) {
            val plan = PlanSetupModel(PlanBox(plan = answer), this, tick = {}, country = "Sweden")
            plan.load()
            assertFalse(plan.offered, answer)
        }
    }

    /**
     * A box left measuring says why at the end of the setup, rather than
     * looking done (Viktor's box, 19 December 2026). A plan that is on, or
     * a box that cannot say, has nothing to explain.
     */
    @Test
    fun aBoxLeftMeasuringSaysWhy() = runTest {
        suspend fun why(answer: String): String? {
            val plan = PlanSetupModel(PlanBox(plan = answer), this, tick = {}, country = "Sweden")
            plan.load()
            return plan.onlyMeasures
        }
        assertEquals(NodeWords.text("FTW only measures for now: none of your devices measures the whole home at the grid. Choose the device that does on the box's page, and FTW can run the plan."), why(PlanBox.OFF.replace("\"site_meter\":true", "\"site_meter\":false")))
        assertEquals(NodeWords.text("FTW only measures for now: it found no battery it can control."), why(PlanBox.OFF.replace(Regex("\\[\\{.*\\}\\]"), "[]")))
        assertNull(why(PlanBox.OFF))
        assertNull(why(PlanBox.OFF.replace("\"off\"", "\"on\"")))
        assertNull(why("{}"))
    }

    /** What an earlier try saved is there again. */
    @Test
    fun theAnswersOfAnEarlierTryAreKept() = runTest {
        val saved = """{"state":"failed","site_meter":true,"price_zone":"SE4","fuse_a":16,"phases":1,
            "devices":[{"driver":"sungrow","name":"Sungrow SH","capacity_wh":9600}]}"""
        val plan = PlanSetupModel(PlanBox(plan = saved), this, tick = {}, country = "Sweden")
        plan.load()
        assertEquals("SE4", plan.area?.code)
        assertEquals(Fuse(16, 1), plan.fuse)
        assertEquals("9.6", plan.batteries.single().size)
        assertTrue(plan.ready)
    }

    /** The plan follows the last device, added or left out, and a look that found nothing new. */
    @Test
    fun thePlanIsAskedOnceTheDevicesAreDone() = runTest {
        val box = PlanBox()
        val device = """{"ip":"192.168.1.20","port":502,"protocol":"modbus","suggestion":{"name":"Inverter","capabilities":["meter","battery"],"driver":{"name":"i"}}}"""
        box.looks = """{"state":"done","site_meter":false,"devices":[$device]}"""
        for (end in listOf<suspend (DeviceSetupModel) -> Unit>({ it.add() }, { it.skip() })) {
            val setup = DeviceSetupModel(box, this, tick = {})
            setup.start()
            assertFalse(setup.plan.offered)
            end(setup)
            assertEquals(Phase.DONE, setup.phase)
            assertTrue(setup.plan.offered)
        }
        box.looks = """{"state":"done","site_meter":true,"devices":[]}"""
        val again = DeviceSetupModel(box, this, tick = {})
        again.start()
        assertEquals(Phase.DONE, again.phase)
        assertTrue(again.plan.offered)
    }
}
