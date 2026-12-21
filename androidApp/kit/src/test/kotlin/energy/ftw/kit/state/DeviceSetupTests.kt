package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.state.DeviceSetupModel.Outcome
import energy.ftw.kit.state.DeviceSetupModel.Phase
import energy.ftw.kit.task
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A box that answers the device setup as a test says. */
class ScriptedSetupBox(looks: List<JsonElement>, tests: List<JsonElement> = emptyList()) : DeviceSetupBox {
    private val looks = looks.toMutableList()
    private val tests = tests.toMutableList()
    var startError: Exception? = null
    var catalog: JsonElement? = null

    /** The first starts that find no box yet. */
    var startFailures = 0

    /** The first asks for the catalog that find no box yet. */
    var catalogFailures = 0

    /** What the box reads now and has known. Null is a box that does not say. */
    var drivers: JsonElement? = null
    var devices: JsonElement? = null
    var addError: Exception? = null

    /** Android's own: when set, a try waits here, as a device takes its time to answer. */
    var testGate: CompletableDeferred<Unit>? = null
    private val calls = mutableListOf<Triple<ApiMethod, String, JsonElement?>>()

    val asked: List<String> get() = calls.map { "${it.first.raw} ${it.second}" }
    val adds: List<JsonElement> get() = calls.filter { it.second == "/api/devices/add" }.mapNotNull { it.third }

    override suspend fun call(method: ApiMethod, path: String, body: JsonElement?): JsonElement? {
        calls += Triple(method, path, body)
        return when {
            path == "/api/discovery" && method == ApiMethod.POST -> {
                startError?.let { throw it }
                if (startFailures > 0) {
                    startFailures -= 1
                    throw BoxApiError("E_NO_ANSWER", "", null)
                }
                obj("state" to JsonPrimitive("scanning"))
            }
            path == "/api/discovery" -> if (looks.size > 1) looks.removeAt(0) else looks.firstOrNull()
            path == "/api/drivers/test" -> {
                testGate?.await()
                if (tests.size > 1) tests.removeAt(0) else tests.firstOrNull()
            }
            path == "/api/devices/add" -> {
                addError?.let { throw it }
                obj("status" to JsonPrimitive("ok"))
            }
            path == "/api/drivers" -> drivers
            path == "/api/devices" -> devices
            path == "/api/drivers/catalog" -> {
                if (catalogFailures > 0) {
                    catalogFailures -= 1
                    throw BoxApiError("E_NO_ANSWER", "", null)
                }
                catalog
            }
            else -> null
        }
    }
}

private fun obj(vararg pairs: Pair<String, JsonElement>): JsonElement = JsonObject(linkedMapOf(*pairs))

/** The twin of DeviceSetupTests.swift. */
class DeviceSetupTests {
    private val scanning = obj("state" to JsonPrimitive("scanning"))

    private fun device(ip: String, name: String, reads: List<String>, configured: String? = null): JsonElement {
        val suggestion = mutableListOf(
            "name" to JsonPrimitive(name), "manufacturer" to JsonPrimitive("Maker"),
            "capabilities" to JsonArray(reads.map { JsonPrimitive(it) }),
            "driver" to obj("name" to JsonPrimitive(name.lowercase()), "lua" to JsonPrimitive("${name.lowercase()}.lua")),
        )
        if (configured != null) suggestion += "configured" to JsonPrimitive(configured)
        return obj("ip" to JsonPrimitive(ip), "port" to JsonPrimitive(502), "protocol" to JsonPrimitive("modbus"), "suggestion" to obj(*suggestion.toTypedArray()))
    }

    private val found = obj(
        "state" to JsonPrimitive("done"), "site_meter" to JsonPrimitive(false),
        "devices" to JsonArray(
            listOf(
                device("192.168.1.21", "Meter", reads = listOf("meter")),
                device("192.168.1.20", "Inverter", reads = listOf("meter", "pv", "battery")),
                device("192.168.1.22", "Old", reads = listOf("pv"), configured = "old"),
                obj("ip" to JsonPrimitive("192.168.1.30"), "port" to JsonPrimitive(502), "protocol" to JsonPrimitive("modbus")),
                obj("ip" to JsonPrimitive("192.168.1.40"), "port" to JsonPrimitive(80), "protocol" to JsonPrimitive("http")),
            ),
        ),
    )

    private fun tried(ok: Boolean, type: String = "meter", watts: Double = -600.0): JsonElement =
        obj("ok" to JsonPrimitive(ok), "readings" to JsonArray(listOf(obj("type" to JsonPrimitive(type), "raw_w" to JsonPrimitive(watts)))))

    @Test
    fun theBoxLooksAndEachDeviceIsAddedOrLeftOut() = runTest {
        val box = ScriptedSetupBox(looks = listOf(scanning, scanning, found), tests = listOf(tried(true)))
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertEquals(Phase.OFFERING, setup.phase)
        assertEquals(listOf("Meter", "Inverter"), setup.offers.map { it.name })
        assertEquals(listOf<String?>("old"), setup.alreadySetUp.map { it.configured })
        assertEquals(1, setup.unrecognised)
        // The first meter measures the whole home, until one does.
        assertEquals("Meter", setup.current?.name)
        assertTrue(setup.measuresHome)

        setup.add()
        assertEquals(listOf("POST /api/drivers/test", "POST /api/devices/add"), box.asked.takeLast(2))
        assertEquals(true, box.adds.firstOrNull()?.get("site_meter")?.bool)
        assertEquals("meter.lua", box.adds.firstOrNull()?.get("driver")?.get("lua")?.string)
        assertEquals(Outcome.Added(reading = "Grid 0.6 kW"), setup.outcomes["192.168.1.21:502"])
        assertEquals("Inverter", setup.current?.name)
        assertFalse(setup.measuresHome)

        setup.skip()
        assertEquals(Phase.DONE, setup.phase)
        assertEquals(listOf("Meter"), setup.added.map { it.name })
        assertEquals(Outcome.Skipped, setup.outcomes["192.168.1.20:502"])
    }

    @Test
    fun aTypeCodeIsNotAModelName() {
        assertEquals("SH10RT", DeviceSetupModel.modelName("SH10RT"))
        assertNull(DeviceSetupModel.modelName("0x0E0E"))
        assertNull(DeviceSetupModel.modelName("0X1f"))
        assertNull(DeviceSetupModel.modelName(""))
        assertNull(DeviceSetupModel.modelName(null))
        assertEquals("0x", DeviceSetupModel.modelName("0x"))
    }

    /**
     * A Face ID the owner dismissed is no fault: the device stays on offer
     * with nothing said, and Add asks again. Any other refusal has words.
     */
    @Test
    fun aDismissedFaceIDSaysNothingAndTheDeviceStaysOnOffer() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(true), tried(true)))
        box.addError = BoxApiError("E_NEEDS_STEP_UP", "", null)
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        setup.add()
        assertEquals(Phase.OFFERING, setup.phase)
        assertNull(setup.message)
        assertTrue(setup.added.isEmpty())
        box.addError = BoxApiError("E_NO_ANSWER", "", null)
        setup.add()
        assertEquals(NodeWords.text("That didn't work. Try again."), setup.message)
        box.addError = null
        setup.add()
        assertEquals(1, setup.added.size)
        assertNull(setup.message)
    }

    /** Devices found and every one left out is not "no devices found". */
    @Test
    fun devicesAllLeftOutAreNotNoneFound() = runTest {
        val fresh = obj(
            "state" to JsonPrimitive("done"), "site_meter" to JsonPrimitive(false),
            "devices" to JsonArray(
                listOf(
                    device("192.168.1.21", "Meter", reads = listOf("meter")),
                    device("192.168.1.20", "Inverter", reads = listOf("pv")),
                ),
            ),
        )
        val box = ScriptedSetupBox(looks = listOf(fresh))
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertFalse(setup.leftAllOut)
        while (setup.phase == Phase.OFFERING) setup.skip()
        assertEquals(Phase.DONE, setup.phase)
        assertTrue(setup.leftAllOut)
        assertFalse(setup.offers.isEmpty())

        val none = DeviceSetupModel(
            ScriptedSetupBox(looks = listOf(obj("state" to JsonPrimitive("done"), "devices" to JsonArray(emptyList())))), this, tick = {},
        )
        none.start()
        assertEquals(Phase.DONE, none.phase)
        assertFalse(none.leftAllOut)
    }

    @Test
    fun aDeviceThatDoesNotAnswerIsNotAdded() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(false), tried(true, type = "pv", watts = 2400.0)))
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        setup.add()
        assertEquals(Phase.OFFERING, setup.phase)
        assertEquals("Meter", setup.current?.name)
        assertEquals(true, setup.message?.contains("192.168.1.21"))
        assertTrue(box.adds.isEmpty())
        // Tried again, it answers.
        setup.add()
        assertEquals(Outcome.Added(reading = "Solar 2.4 kW"), setup.outcomes["192.168.1.21:502"])
        assertNull(setup.message)
    }

    @Test
    fun aDeviceSetUpMeanwhileCountsAsAdded() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(true)))
        box.addError = BoxApiError("HTTP_409", "", 409)
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        setup.add()
        assertEquals("Inverter", setup.current?.name)
        assertEquals(listOf("Meter"), setup.added.map { it.name })
    }

    @Test
    fun anAddTheBoxRefusesStaysOnOffer() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(true)))
        box.addError = BoxApiError("HTTP_400", "Your box couldn't do that.", 400)
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        setup.add()
        assertEquals(Phase.OFFERING, setup.phase)
        assertEquals("Meter", setup.current?.name)
        assertEquals("Your box couldn't do that.", setup.message)
        assertTrue(setup.outcomes.isEmpty())
    }

    @Test
    fun aBoxThatDoesNotAnswerYetIsAskedAgain() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(true)))
        box.startFailures = 3
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertEquals(Phase.OFFERING, setup.phase)
        assertEquals(listOf("POST /api/discovery", "POST /api/discovery", "POST /api/discovery", "POST /api/discovery"), box.asked.take(4))
    }

    @Test
    fun aBoxTooOldToLookSaysWhereElse() = runTest {
        val box = ScriptedSetupBox(looks = emptyList())
        box.startError = BoxApiError("HTTP_404", "That's no longer on your box.", 404)
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertEquals(Phase.FAILED, setup.phase)
        assertEquals("Your box can't look for devices yet.", setup.message)
        assertEquals("http://ftw.local:8080", setup.page)
    }

    @Test
    fun aLookThatFailsOrNeverEndsSaysSo() = runTest {
        val failed = ScriptedSetupBox(looks = listOf(scanning, obj("state" to JsonPrimitive("failed"))))
        val setup = DeviceSetupModel(failed, this, tick = {})
        setup.start()
        assertEquals(Phase.FAILED, setup.phase)
        assertEquals("Your box could not look at the network. Try again.", setup.message)

        val endless = ScriptedSetupBox(looks = listOf(scanning))
        val waiting = DeviceSetupModel(endless, this, tick = {})
        waiting.start()
        assertEquals(Phase.FAILED, waiting.phase)
        assertEquals("Your box took too long to look. Try again.", waiting.message)
        assertEquals(1 + DeviceSetupModel.LOOK_TICKS, endless.asked.size)
    }

    @Test
    fun nothingFoundIsDoneAtOnce() = runTest {
        val box = ScriptedSetupBox(looks = listOf(obj("state" to JsonPrimitive("done"), "devices" to JsonArray(emptyList()))))
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertEquals(Phase.DONE, setup.phase)
        assertTrue(setup.offers.isEmpty())
        assertTrue(setup.nothingKnown)
    }

    /** The scan saw a device it does not know. The owner picks the Huawei dongle and the port it actually uses. */
    @Test
    fun aDeviceTheScanDoesNotKnowCanBeAddedByHand() = runTest {
        val seen = obj(
            "state" to JsonPrimitive("done"),
            "devices" to JsonArray(listOf(obj("ip" to JsonPrimitive("192.168.1.50"), "port" to JsonPrimitive(502), "protocol" to JsonPrimitive("modbus")))),
        )
        val box = ScriptedSetupBox(looks = listOf(seen), tests = listOf(tried(false), tried(true, type = "battery", watts = -800.0)))
        box.catalog = catalog()
        val setup = DeviceSetupModel(box, this, tick = {}, pageHint = "10.0.0.2:8080")
        setup.start()
        assertTrue(setup.nothingKnown)
        assertEquals(1, setup.unrecognised)
        assertEquals("http://10.0.0.2:8080", setup.page)
        setup.beginManual()
        assertEquals(Phase.CHOOSING, setup.phase)
        assertEquals(listOf("huawei", "solis", "goodwe", "meter"), setup.matching("").map { it.catalogID })
        assertEquals(listOf("huawei"), setup.matching("Huawei").map { it.catalogID })
        assertEquals("192.168.1.50", setup.address)
        val huawei = setup.catalog.first { it.catalogID == "huawei" }
        setup.pick(huawei)
        assertEquals("502", setup.portText)
        assertEquals("1", setup.unitText)
        assertEquals(6607, setup.note(huawei).otherPort)
        assertTrue(setup.note(huawei).lines.any { "FusionSolar" in it })
        setup.editAddress("8.8.8.8")
        assertFalse(setup.confirmManual())
        assertEquals("Enter an address on the home network, such as 192.168.1.50.", setup.message)
        setup.editAddress("192.168.1.50")
        setup.usePort(6607)
        assertTrue(setup.confirmManual())
        setup.add()
        assertTrue(setup.message!!.contains("FusionSolar"))
        assertTrue(setup.message!!.contains("6607"))
        setup.add()
        assertEquals(listOf("Huawei SUN2000 Hybrid Inverter"), setup.added.map { it.name })
        // Added, it is known: nothing is left that FTW does not know, and
        // the next device's form starts empty.
        assertEquals(0, setup.unrecognised)
        assertEquals("", setup.address)
        val driver = box.adds.first()["driver"]
        assertEquals("huawei", driver?.get("name")?.string)
        assertEquals("drivers/huawei.lua", driver?.get("lua")?.string)
        assertEquals("192.168.1.50", driver?.get("capabilities")?.get("modbus")?.get("host")?.string)
        assertEquals(6607.0, driver?.get("capabilities")?.get("modbus")?.get("port")?.number)
        assertEquals(1.0, driver?.get("capabilities")?.get("modbus")?.get("unit_id")?.number)
        assertEquals(true, driver?.get("battery_telemetry_only")?.bool)
        assertEquals(null, driver?.get("config"))
    }

    @Test
    fun theBoxPageIsAHomeAddressWithItsPort() {
        assertEquals("http://ftw.local:8080", DeviceSetupModel.pageOf(null))
        assertEquals("http://ftw.local:8080", DeviceSetupModel.pageOf(""))
        assertEquals("http://ftw.local:8080", DeviceSetupModel.pageOf("ftw.local"))
        assertEquals("http://ftw.local:8080", DeviceSetupModel.pageOf("http://FTW.Local:8080/"))
        assertEquals("http://10.0.0.2:8080", DeviceSetupModel.pageOf("10.0.0.2:8080"))
        assertEquals("http://10.1.2.3:8080", DeviceSetupModel.pageOf("10.1.2.3"))
        assertEquals("http://ftw.local:8080", DeviceSetupModel.pageOf("8.8.8.8"))
        assertEquals("http://ftw.local:8080", DeviceSetupModel.pageOf("https://example.com"))
        assertEquals("http://ftw.local:8080", DeviceSetupModel.pageOf("evil.com:8080"))
        assertEquals("192.168.1.50", DeviceSetupModel.homeAddress("192.168.1.50")?.host)
        assertEquals(6607, DeviceSetupModel.homeAddress("192.168.1.50:6607")?.port)
        assertEquals("10.0.0.2", DeviceSetupModel.homeAddress("10.0.0.2")?.host)
        assertEquals("172.16.0.1", DeviceSetupModel.homeAddress("172.16.0.1")?.host)
        assertEquals("169.254.1.1", DeviceSetupModel.homeAddress("169.254.1.1")?.host)
        assertEquals(null, DeviceSetupModel.homeAddress("8.8.8.8"))
        assertEquals(null, DeviceSetupModel.homeAddress("ftw.local"))
        assertEquals(null, DeviceSetupModel.homeAddress("10.00.0.1"))
    }

    private fun catalog(): JsonElement {
        fun entry(id: String, name: String, protocols: List<String>, reads: List<String>, readOnly: Boolean = false, version: String = "1.0.0") = obj(
            "id" to JsonPrimitive(id),
            "name" to JsonPrimitive(name),
            "manufacturer" to JsonPrimitive(name),
            "path" to JsonPrimitive("drivers/$id.lua"),
            "filename" to JsonPrimitive("$id.lua"),
            "protocols" to JsonArray(protocols.map { JsonPrimitive(it) }),
            "capabilities" to JsonArray(reads.map { JsonPrimitive(it) }),
            "read_only" to JsonPrimitive(readOnly),
            "version" to JsonPrimitive(version),
            "connection_defaults" to obj("port" to JsonPrimitive(502), "unit_id" to JsonPrimitive(1)),
            "setup_hint" to JsonPrimitive("Ask your installer."),
        )
        return obj(
            "entries" to JsonArray(
                listOf(
                    entry("solis", "Solis hybrid inverter", listOf("modbus"), listOf("meter", "pv", "battery")),
                    entry("huawei", "Huawei SUN2000 Hybrid Inverter", listOf("modbus"), listOf("meter", "pv", "battery"), readOnly = true, version = "2.2.2"),
                    entry("goodwe", "GoodWe hybrid", listOf("modbus"), listOf("pv", "battery"), version = "1.0.2"),
                    entry("cloud", "Cloud", listOf("http"), listOf("pv")),
                    entry("meter", "Grid meter", listOf("modbus"), listOf("meter")),
                ),
            ),
        )
    }

    // Android's own, for what the port had to do in its own way.

    /**
     * The figure a tried device read is rounded and grouped as the
     * iPhone's number format writes it (`.number.precision(.fractionLength)`
     * in en_GB and sv_SE): these are its answers.
     */
    /**
     * By hand is there at once: an owner who knows the device does not wait
     * for the look. The look is left, the box gives its list, and Back from
     * the list looks again, to the look's own end.
     */
    @Test
    fun byHandIsThereWhileTheBoxLooks() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(true)))
        box.catalog = catalog()
        // The owner taps it at the look's first tick.
        var tap: (suspend () -> Unit)? = null
        val setup = DeviceSetupModel(box, this, tick = { tap?.also { tap = null }?.invoke() })
        tap = { setup.beginManual() }
        setup.start()
        assertEquals(Phase.CHOOSING, setup.phase)
        assertTrue(setup.catalog.isNotEmpty())
        assertTrue(setup.backLooksAgain)
        // The look was left: the box was never asked what it had found.
        assertEquals(listOf("POST /api/discovery", "GET /api/drivers/catalog", "GET /api/drivers"), box.asked)

        setup.start()
        assertEquals(Phase.OFFERING, setup.phase)
        assertTrue(setup.lookEnded)
        assertFalse(setup.backLooksAgain)
    }

    /**
     * A device FTW reads already is not tried again when it is named by
     * hand: many take one caller at a time, and the try would hang on the
     * one FTW holds. It is said to be there. One whose driver no longer
     * runs, and another port at the same address, are tried as any other.
     */
    @Test
    fun aDeviceTheBoxAlreadyReadsIsNotTriedAgain() = runTest {
        val nothing = obj("state" to JsonPrimitive("done"), "site_meter" to JsonPrimitive(true), "devices" to JsonArray(emptyList()))
        val box = ScriptedSetupBox(looks = listOf(nothing), tests = listOf(tried(true, type = "battery", watts = -800.0)))
        box.catalog = catalog()
        box.drivers = obj("solis" to obj())
        box.devices = obj(
            "devices" to JsonArray(
                listOf(
                    obj("driver_name" to JsonPrimitive("solis"), "endpoint" to JsonPrimitive("modbus://192.168.1.65:502")),
                    obj("driver_name" to JsonPrimitive("gone"), "endpoint" to JsonPrimitive("modbus://192.168.1.70:502")),
                ),
            ),
        )
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        setup.beginManual()
        val huawei = setup.catalog.first { it.catalogID == "huawei" }
        setup.pick(huawei)
        setup.editAddress("192.168.1.65")
        setup.usePort(502)
        assertFalse(setup.confirmManual())
        assertEquals("FTW already reads a device at this address.", setup.message)
        assertEquals(Phase.CHOOSING, setup.phase)
        assertFalse("POST /api/drivers/test" in box.asked)

        // The device whose driver is gone is no longer read: it is tried.
        setup.editAddress("192.168.1.70")
        assertTrue(setup.confirmManual())
        setup.back()
        // Another port at the first address is another device.
        setup.pick(huawei)
        setup.editAddress("192.168.1.65")
        setup.usePort(6607)
        assertTrue(setup.confirmManual())
        assertNull(setup.message)
        assertEquals("fe80::1:502", DeviceSetupModel.place("modbus://[FE80::1]:502"))
        assertNull(DeviceSetupModel.place("192.168.1.65"))
    }

    /** A look that failed still has the list by hand, and Back from it tries the look again. */
    @Test
    fun aLookThatFailedStillHasTheListByHand() = runTest {
        val box = ScriptedSetupBox(looks = listOf(obj("state" to JsonPrimitive("failed"))))
        box.catalog = catalog()
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertEquals(Phase.FAILED, setup.phase)
        setup.beginManual()
        assertEquals(Phase.CHOOSING, setup.phase)
        assertNull(setup.message)
        assertTrue(setup.catalog.isNotEmpty())
        assertTrue(setup.backLooksAgain)
    }

    /**
     * A new box restarts once right after it is paired. An owner whose
     * look found nothing and who then opens the list waits for it, and
     * gets it: the box is asked again until it answers. One that stays
     * away is said so.
     */
    @Test
    fun aBoxOnItsWayBackIsAskedAgainForItsList() = runTest {
        val nothing = obj("state" to JsonPrimitive("done"), "site_meter" to JsonPrimitive(false), "devices" to JsonArray(emptyList()))
        val box = ScriptedSetupBox(looks = listOf(nothing))
        box.catalog = catalog()
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertEquals(Phase.DONE, setup.phase)
        assertTrue(setup.nothingKnown)
        box.catalogFailures = 3
        setup.beginManual()
        assertEquals(Phase.CHOOSING, setup.phase)
        assertEquals(4, box.asked.count { it == "GET /api/drivers/catalog" })
        assertTrue(setup.catalog.isNotEmpty())
        assertNull(setup.message)
        assertFalse(setup.catalogLoading)

        val away = ScriptedSetupBox(looks = listOf(nothing))
        away.catalog = catalog()
        val waiting = DeviceSetupModel(away, this, tick = {})
        waiting.start()
        away.catalogFailures = DeviceSetupModel.START_TRIES + 1
        waiting.beginManual()
        assertTrue(waiting.catalog.isEmpty())
        assertEquals("That didn't work. Try again.", waiting.message)
        // Asked again, it is there.
        waiting.beginManual()
        assertTrue(waiting.catalog.isNotEmpty())
    }

    @Test
    fun aReadingIsWrittenAsTheIPhoneWritesIt() {
        fun read(type: String, watts: Double) = DeviceSetupModel.reading(tried(true, type = type, watts = watts))
        AppWords.withLanguage(Language.EN) {
            assertEquals("Grid 0.6 kW", read("meter", -600.0))
            // A tie goes to the even digit.
            assertEquals("Solar 0.2 kW", read("pv", 250.0))
            assertEquals("Solar 0.4 kW", read("pv", 350.0))
            assertEquals("Battery 10.0 kW", read("battery", -9_950.0))
            assertEquals("Charger 10 kW", read("ev", 10_500.0))
            assertEquals("Charger 12 kW", read("ev", 11_500.0))
            assertEquals("Power 1,235 kW", read("heat", 1_234_567.0))
            assertNull(DeviceSetupModel.reading(obj("ok" to JsonPrimitive(true))))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Elnät 0,6 kW", read("meter", -600.0))
            assertEquals("Laddare 1 235 kW", read("ev", 1_234_567.0))
        }
    }

    /**
     * A screen that closes while a device is tried ends only its own wait:
     * the add runs to its end in the owner's scope, as the iPhone's `Task`
     * does, and leaves nothing waiting.
     */
    @Test
    fun anAddRunsToItsEndWhenItsScreenCloses() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(true)))
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        val gate = CompletableDeferred<Unit>()
        box.testGate = gate
        val screen = task { setup.add() }
        runCurrent()
        assertEquals(Phase.TRYING, setup.phase)
        screen.cancel()
        runCurrent()
        assertEquals(Phase.TRYING, setup.phase)
        gate.complete(Unit)
        runCurrent()
        assertEquals(Outcome.Added(reading = "Grid 0.6 kW"), setup.outcomes["192.168.1.21:502"])
        assertEquals("Inverter", setup.current?.name)
        assertEquals(1, box.adds.size)
    }

    /**
     * A look ends with the screen that started it, as the iPhone's ends
     * with its `.task`: nothing more is asked of the box. A rotation ends a
     * screen too, so the next screen finds a look to start, not one that
     * nobody runs.
     */
    @Test
    fun aLookEndsWithItsScreenAndTheNextScreenStartsOver() = runTest {
        val box = ScriptedSetupBox(looks = listOf(scanning, found))
        val between = mutableListOf<CompletableDeferred<Unit>>()
        val setup = DeviceSetupModel(box, this, tick = { CompletableDeferred<Unit>().also { between += it }.await() })
        val screen = task { setup.start() }
        runCurrent()
        assertEquals(Phase.LOOKING, setup.phase)
        between.last().complete(Unit)
        runCurrent()
        assertEquals(listOf("POST /api/discovery", "GET /api/discovery"), box.asked)
        screen.cancel()
        runCurrent()
        assertTrue(screen.isDone)
        assertEquals(2, box.asked.size)
        assertEquals(Phase.STARTING, setup.phase)

        val next = task { setup.start() }
        runCurrent()
        assertEquals(Phase.LOOKING, setup.phase)
        between.last().complete(Unit)
        runCurrent()
        next.value
        assertEquals(Phase.OFFERING, setup.phase)
        assertEquals(listOf("POST /api/discovery", "GET /api/discovery", "POST /api/discovery", "GET /api/discovery"), box.asked)
    }

    /**
     * A call cancelled from elsewhere is an error like any other, as
     * Swift's `catch` takes them all: it gets a sentence and leaves no
     * phase waiting.
     */
    @Test
    fun aCancelFromElsewhereIsAnErrorLikeAnyOther() = runTest {
        val box = ScriptedSetupBox(looks = listOf(found), tests = listOf(tried(true)))
        box.startError = CancellationException("elsewhere")
        val setup = DeviceSetupModel(box, this, tick = {})
        setup.start()
        assertEquals(Phase.FAILED, setup.phase)
        assertEquals("That didn't work. Try again.", setup.message)

        box.startError = null
        box.addError = CancellationException("elsewhere")
        setup.start()
        setup.add()
        assertEquals(Phase.OFFERING, setup.phase)
        assertEquals("Meter", setup.current?.name)
        assertEquals("That didn't work. Try again.", setup.message)
        assertTrue(setup.outcomes.isEmpty())
    }

    /** Every sentence the device setup hands to `NodeWords` has a Swedish entry, read from the two sources. */
    @Test
    fun everyDeviceSetupSentenceHasSwedish() {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        val files = listOf(
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/DeviceSetupModel.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/DeviceSetupView.kt",
        )
        val pattern = Regex("""(?:\bL|NodeWords\.(?:text|format))\("((?:[^"\\]|\\.)*)"""")
        val english = mutableSetOf<String>()
        for (file in files) {
            for (match in pattern.findAll(File(root, file).readText())) {
                english += match.groupValues[1].replace("\\\"", "\"")
            }
        }
        assertTrue(english.size > 25, "${english.size} sentences")
        for (word in english.sorted()) {
            assertTrue(NodeWords.sv[word] != null, "no Swedish for \"$word\"")
        }
    }
}
