package energy.ftw.kit.state

import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.carrier.CarrierStatus
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.PlanCharger
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.ChargerCar
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Contract.FID
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * New on Android: the chargers' model and Now's two watches against
 * [ScriptedBox], until the simulated box brings the iPhone's CarFlowTests,
 * PlanPushTests and AppModelTests. These hold what those prove that a
 * scripted box can show: what the home file keeps and a cold start paints,
 * a pushed plan taken without a read, the receipt walked on its evidence,
 * the goal's body, folded level taps, and the watches' periods.
 */
class LoadpointsSiteTests {
    /**
     * The box's end of a command: each `cmd` is kept, received after
     * [ackAfterMs] and answered after [resultAfterMs] as [answer] says.
     * Everything else goes to the scripted box behind it.
     */
    private class CommandBox(val inner: ScriptedBox, val scheduler: ManualScheduler) : Carrier {
        class Command(val id: String, val op: String, val args: Cbor)

        override val kind: CarrierKind get() = inner.kind
        override val status: CarrierStatus get() = inner.status
        val commands = mutableListOf<Command>()
        var ackAfterMs = 300.0
        var resultAfterMs = 900.0

        /** How long the box takes over its HTTP API; 0 answers at once. */
        var apiDelayMs = 0.0

        /** The state the box answers with, and the value it read back. */
        var answer: (Command) -> Pair<String, Double?> = { "applied" to null }

        override fun send(frame: ByteArray): Boolean {
            val f = runCatching { Frame.decode(frame) }.getOrNull() ?: return inner.send(frame)
            if (f.envelope.t == "api.req" && apiDelayMs > 0 && status.isOpen) {
                scheduler.after(apiDelayMs) { inner.send(frame) }
                return true
            }
            val b = f.envelope.b
            if (f.envelope.t != "cmd" || b == null) return inner.send(frame)
            if (!status.isOpen) return false
            val cmd = Command(b["cmdId"]?.string ?: "", b["op"]?.string ?: "", b["args"] ?: Cbor.EMPTY_MAP)
            commands += cmd
            scheduler.after(ackAfterMs) { inner.say("cmd.ack", Cbor.map("cmdId" to Cbor.Text(cmd.id))) }
            scheduler.after(resultAfterMs) {
                val (state, observed) = answer(cmd)
                val body = mutableListOf<Pair<String, Cbor>>("cmdId" to Cbor.Text(cmd.id), "state" to Cbor.Text(state))
                if (observed != null) body += "observed" to Cbor.map("value" to Cbor.number(observed))
                inner.say("cmd.result", Cbor.map(body))
            }
            return true
        }

        override fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit) {
            inner.setHandlers(onFrame, onStatus)
        }

        override fun wake() {
            inner.wake()
        }

        override fun close(reason: String) {
            inner.close(reason)
        }
    }

    /** A home that streams from a scripted box with one charger, [charger] as `/api/loadpoints` serves it. */
    private class Home(test: TestScope, files: SealedFiles? = null, nowMs: Double = CarTextTests.t) {
        val scheduler = ManualScheduler(nowMs)
        val site = SiteModel("s1", "t", "t", scheduler, test.backgroundScope, files)
        val box = ScriptedBox()
        val wire = CommandBox(box, scheduler)
        var charger = CHARGER
        private var uptime = 60_000L

        val reads: Int get() = box.calls.count { it.method == "GET" && it.path == "/api/loadpoints" }

        init {
            box.api = { method, path, _ ->
                when {
                    method == "GET" && path == "/api/loadpoints" -> 200 to """{"loadpoints":[$charger]}"""
                    method == "GET" && path == "/api/status" -> 200 to """{"load_w":1600}"""
                    method == "PUT" || method == "DELETE" -> 200 to "{}"
                    else -> 404 to "{}"
                }
            }
            site.start()
            site.connect(wire)
            box.open(scheduler.nowMs)
            box.helloOk(uptimeMs = uptime, cloud = null)
            snap(evW = null)
            scheduler.advance(20.0)
        }

        /** A reading from the box: the grid, and the car's power when [evW] is given. */
        fun snap(evW: Int?) {
            uptime += 1_000
            val fields = buildList {
                add(FID.GRID_W to 500)
                if (evW != null) add(FID.EV_W to evW)
            }
            box.say(
                "snap",
                Cbor.map(
                    "uptimeMs" to Cbor.int(uptime), "controlRev" to Cbor.int(1),
                    "dict" to Cbor.map(fields.map { (fid, _) -> fid.toString() to Cbor.map("name" to Cbor.Text("f$fid"), "unit" to Cbor.Text("W"), "srcId" to Cbor.Text("p1meter")) }),
                    "fields" to Cbor.map(fields.map { (fid, v) -> fid.toString() to Cbor.int(v) }),
                    "sources" to Cbor.map(
                        "p1meter" to Cbor.map(
                            "kind" to Cbor.Text("meter"), "name" to Cbor.Text("P1 meter"), "lastOkMs" to Cbor.int(uptime - 200),
                            "staleAfterMs" to Cbor.int(10_000), "state" to Cbor.Text("live"),
                        ),
                    ),
                    "dispatchBlockedBy" to Cbor.Array(emptyList()),
                ),
            )
        }

        /** The box pushes [plan], as it does when it replans. */
        fun push(plan: Plan) {
            box.say("plan", plan.wire)
        }
    }

    /** Let the models' work run while the clock moves [ms] in small steps. */
    private fun TestScope.settle(home: Home, ms: Double = 100.0, step: Double = 20.0) {
        var left = ms
        while (left > 0) {
            runCurrent()
            home.scheduler.advance(min(step, left))
            left -= step
        }
        runCurrent()
    }

    // The home file

    @Test
    fun aChargerReadsBackFromItsStoredFormAsItWasWritten() {
        val lp = Loadpoint(
            id = "garage", pluggedIn = true, powerW = 7_400.5, socPct = 55.0, socSource = "vehicle", vehicleSocAgeS = 120.0, vehicleSocPct = 54.0,
            vehicleDriver = "vag", vehicleStale = true, vehicleCapacityWh = 64_000.0, capacitySource = "car", socRetention = "kept",
            chargingDeclined = true, targetSocPct = 80.0, targetTimeMs = 1_791_838_800_000.0, goalComplete = true, sessionWh = 3_200.0,
            minChargeW = 4_140.0, maxChargeW = 11_000.0, phases = 3.0, voltageV = 230.0, manualSaveError = true, manualRestoreUnconfirmed = true,
            manualActive = true,
            manual = Loadpoint.Manual("drawing", 16.0, 11_000.0, 16.0, "ok", "fuse", 1_791_799_100_000.0),
            charger = Loadpoint.Charger(known = true, available = false, updatedAtMs = 1_791_799_100_000.0, reason = "offline"),
            commandedW = 11_000.0, commandedReason = "manual", commandedKnown = true, updatedAtMs = 1_791_799_150_000.0, gridDeferred = true,
            planStartMs = 1_791_838_800_000.0, planEndMs = 1_791_846_000_000.0, planTotalWh = 7_400.0, planPending = true, planOutdated = true,
            inlinePlan = true, planWindows = listOf(Loadpoint.Window(1_791_838_800_000.0, 1_791_846_000_000.0, 7_400.0, null)),
            manualChargeW = 11_000.0, surplusOnly = true, boostActive = true, boostExpiresAtMs = 1_791_800_000_000.0, boostReservePct = 30.0,
            boostStopReason = "expired",
            schedule = Loadpoint.Schedule(80.0, 300, 420, 20.0, true, 0b0011111, true),
            driverName = "easee",
            chargerCar = ChargerCar("s-1", "c1", "asking", corrected = true, correctedFrom = "c2", choose = listOf("c1", "c2")),
        )
        assertEquals(lp, Loadpoint.decode(checkNotNull(parseJson(lp.json.toString()))))
        // A charger with every optional left out reads back too.
        val bare = Loadpoint(id = "x")
        assertEquals(bare, Loadpoint.decode(checkNotNull(parseJson(bare.json.toString()))))

        val home = HomeCache(
            "s1",
            chargers = Stamped(LoadpointsModel.Chargers(listOf(lp, bare), mapOf("garage" to lp.planWindows, "x" to emptyList())), 7.0, StampOrigin.RELAY),
        )
        val json = checkNotNull(parseJson(home.json.toString()))
        assertEquals(home, HomeCache.decode(json))
        // The names Swift's Codable writes.
        assertEquals("relay", json["chargers"]?.get("origin")?.string)
        assertEquals(7.0, json["chargers"]?.get("asOfMs")?.number)
        assertEquals("c1", json["chargers"]?.get("value")?.get("points")?.get(0)?.get("chargerCar")?.get("carID")?.string)
        assertEquals(300.0, json["chargers"]?.get("value")?.get("points")?.get(0)?.get("schedule")?.get("timeOfDayMinUTC")?.number)
        assertEquals(StampOrigin.CACHE, home.asRead.chargers?.origin)
        // A charger missing a stored property is a file JSONDecoder refuses.
        assertNull(HomeCache.decode(checkNotNull(parseJson(home.json.toString().replace("\"socSource\"", "\"sourceOfSoc\"")))))
    }

    @Test
    fun theNextLaunchPaintsTheChargersTheHomeFileKept() = runTest {
        val files = SealedFiles(createTempDirectory("ftw-chargers-").toFile(), MemoryStore())
        val home = Home(this, files)
        val live = LoadpointsModel(home.site, backgroundScope, charging = null)
        live.activate()
        settle(home)
        val car = assertNotNull(live.points.firstOrNull())
        assertFalse(live.fromCache)
        assertFalse(live.stale)
        assertEquals(StampOrigin.RELAY, live.stamp?.origin)
        assertEquals(listOf(Loadpoint.Window(CarTextTests.t + 3_600_000, CarTextTests.t + 7_200_000, null, 7_400.0)), live.windows["garage"])
        // Writes queued earlier land first, so none can follow this one
        // with an older home: a waited write does not wait for them.
        files.writeLater("drain", ByteArray(0))?.get()
        home.site.persistNow(wait = true)

        // Ten minutes later the app opens again, and nothing has connected.
        home.scheduler.advance(10 * 60_000.0)
        val cold = SiteModel("s1", "t", "t", home.scheduler, backgroundScope, files)
        cold.start()
        val kept = LoadpointsModel(cold, backgroundScope, charging = null)
        assertEquals(listOf(car), kept.points)
        assertEquals(live.windows, kept.windows)
        assertTrue(kept.fromCache)
        assertTrue(kept.stale)
        assertEquals(live.readAtMs, kept.readAtMs)
        assertEquals(CarrierKind.CACHE, kept.freshness.carrier)
        assertEquals(SourceState.STALE, kept.freshness.srcState)
        assertEquals(cold.nowMs - checkNotNull(live.readAtMs), kept.freshness.ageMs)
        assertTrue(checkNotNull(kept.freshness.ageMs) >= 10 * 60_000)
        assertEquals(EVText.Level.Origin.ASSUMED, kept.carLevel?.origin)
    }

    // The plan the box pushes

    @Test
    fun aPushedPlanMovesTheWindowsWithoutARead() = runTest {
        val home = Home(this)
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        assertEquals(1, home.reads)

        val window = Loadpoint.Window(CarTextTests.t + 2 * 3_600_000, CarTextTests.t + 4 * 3_600_000, null, 9_000.0)
        fun plan(rev: Int, pluggedIn: Boolean = true, goalRev: UInt = 1u) = Plan(
            rev = rev.toULong(), uptimeMs = 61_000.0, slots = emptyList(), stale = false, ceilingW = null,
            chargers = listOf(PlanCharger("garage", pluggedIn = pluggedIn, goalRev = goalRev, windows = listOf(window), totalWh = 9_000.0, shortfallWh = 1_200.0)),
        )
        home.push(plan(1))
        settle(home)
        assertEquals(listOf(window), model.windows["garage"])
        assertEquals(1_200.0, model.shortfallWh["garage"])
        assertEquals(window.fromMs, model.points.first().planStartMs)
        assertEquals(9_000.0, model.points.first().planTotalWh)
        assertEquals(1, home.reads)

        // The same plan again changes nothing; a cable that moved is read once.
        home.push(plan(1))
        settle(home)
        assertEquals(1, home.reads)
        home.push(plan(2, pluggedIn = false))
        settle(home)
        assertEquals(2, home.reads)

        // A goal changed elsewhere is read once too.
        home.push(plan(3, goalRev = 2u))
        settle(home)
        assertEquals(3, home.reads)
        settle(home, ms = 5 * 60_000.0, step = 1_000.0)
        assertEquals(3, home.reads)
    }

    /**
     * New on Android: a box that lists two chargers with one id gives the
     * first one's windows, as the level kept across a read takes the
     * first. Swift traps on it (`Dictionary(uniqueKeysWithValues:)` in
     * readChargers), a fault reported for the iPhone app.
     */
    @Test
    fun twoChargersWithOneIdTakeTheFirst() = runTest {
        val home = Home(this)
        val first = Loadpoint.Window(CarTextTests.t + 3_600_000, CarTextTests.t + 7_200_000, null, 7_400.0)
        val later = CHARGER.replace("\"wh\":7400", "\"wh\":1000")
        home.charger = "$CHARGER,$later"
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        assertEquals(2, model.points.size)
        assertEquals(listOf(first), model.windows["garage"])
    }

    // Charge now

    /**
     * SENT at the tap, ACCEPTED on the box's ack, CONFIRMED on its result,
     * MEASURED only once lane 0 shows the car drawing, and gone 20 s after
     * the last slot lit.
     */
    @Test
    fun chargeNowWalksTheReceiptOnItsEvidence() = runTest {
        AppWords.withLanguage(Language.EN) {
            val home = Home(this)
            val model = LoadpointsModel(home.site, backgroundScope, charging = null)
            model.activate()
            settle(home)
            val car = assertNotNull(model.points.firstOrNull())
            fun marks() = model.holdReceipt(car)?.marks?.map { it.state }

            val charge = task { model.chargeNow(car) }
            runCurrent()
            assertEquals(List(4) { if (it == 0) ReceiptLog.Mark.State.LIT else ReceiptLog.Mark.State.WAITING }, marks())
            assertTrue(model.holdSending(car))
            settle(home, ms = 400.0)
            assertEquals(listOf(ReceiptLog.Mark.State.LIT, ReceiptLog.Mark.State.LIT, ReceiptLog.Mark.State.WAITING, ReceiptLog.Mark.State.WAITING), marks())
            home.charger = CHARGER.replace("\"manual_active\":false", "\"manual_active\":true")
            settle(home, ms = 1_000.0)
            assertTrue(charge.isDone)
            assertEquals(EVText.Step.Result.Applied(null), model.holdStep["garage"]?.result)
            assertEquals(listOf(ReceiptLog.Mark.State.LIT, ReceiptLog.Mark.State.LIT, ReceiptLog.Mark.State.WAITING, ReceiptLog.Mark.State.LIT), marks())
            assertTrue(model.points.first().manualActive)

            // The command the box got: the charger's full current, no time limit.
            val cmd = home.wire.commands.single()
            assertEquals(Contract.OP_LOADPOINT_HOLD, cmd.op)
            assertEquals("garage", cmd.args["id"]?.string)
            assertEquals(11_000.0, cmd.args["power_w"]?.double)
            assertEquals(0.0, cmd.args["hold_s"]?.double)
            assertEquals("3p", cmd.args["phase_mode"]?.string)

            // The car draws: lane 0 says so while live.
            home.snap(evW = 11_000)
            settle(home)
            assertEquals(List(4) { ReceiptLog.Mark.State.LIT }, marks())
            assertEquals("SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED", model.holdReceipt(car)?.line)
            settle(home, ms = LoadpointsModel.DONE_SHOWN_MS + 1_000, step = 500.0)
            assertNull(model.holdStep["garage"])
        }
    }

    // The goal and the level

    /**
     * A save sends the household clock and today's UTC minute as whole
     * numbers, as Core's integer fields take them, under the charger's id
     * as one path segment.
     */
    @Test
    fun aGoalGoesAsWholeNumbersOnBothClocks() = runTest {
        val home = Home(this, nowMs = CarTextTests.noon(24).toEpochMilli().toDouble())
        home.charger = CHARGER.replace("\"id\":\"garage\"", "\"id\":\"garage one\"")
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        val car = assertNotNull(model.points.firstOrNull())
        assertEquals(CarTextTests.stockholm, model.zone)

        model.saveGoal(car, socPct = 80.0, clock = 1_440, recurring = true, days = 0b0011111, zone = model.zone)
        assertEquals(LoadpointsModel.GoalSave.Failed("Choose a valid ready time."), model.goalSave["garage one"])
        assertTrue(home.box.calls.none { it.method == "PUT" })

        val save = task { model.saveGoal(car, socPct = 80.0, clock = 7 * 60, recurring = true, days = 0b0011111, zone = model.zone) }
        settle(home, ms = 500.0)
        assertTrue(save.isDone)
        assertEquals(LoadpointsModel.GoalSave.Saved, model.goalSave["garage one"])
        val put = home.box.calls.single { it.method == "PUT" }
        assertEquals("/api/loadpoints/garage%20one/schedule", put.path)
        assertTrue("\"time_of_day_min\":420," in put.body, put.body)
        assertTrue("\"time_of_day_min_utc\":300," in put.body, put.body)
        assertTrue("\"days\":31," in put.body, put.body)
        val body = checkNotNull(parseJson(put.body))
        assertEquals(0.8, body["soc"]?.number)
        assertEquals(0.0, body["surplus_unlock_bat_soc"]?.number)
        assertEquals(2, home.reads)
    }

    /**
     * New on Android: a charger's id as one path segment keeps what
     * Foundation's `urlPathAllowed` without `/` keeps, `;` among it. Each
     * expected string is what Swift's `addingPercentEncoding` gives.
     */
    @Test
    fun aChargerIdKeepsWhatSwiftsPathSetKeeps() {
        assertEquals("a;b", LoadpointsModel.escape("a;b"))
        assertEquals("garage%20one", LoadpointsModel.escape("garage one"))
        assertEquals("a%2Fb", LoadpointsModel.escape("a/b"))
        assertEquals("%C3%A5", LoadpointsModel.escape("å"))
        assertEquals("a%3Fb%23c%25d", LoadpointsModel.escape("a?b#c%d"))
        assertEquals("%F0%9F%98%80", LoadpointsModel.escape("\uD83D\uDE00"))
        assertEquals("!$&'()*+,-.:;=@_~", LoadpointsModel.escape("!$&'()*+,-.:;=@_~"))
    }

    /** Three quick taps send the first and the last, not three. */
    @Test
    fun quickLevelTapsFoldIntoTheNextSend() = runTest {
        val home = Home(this)
        home.wire.answer = { cmd -> "applied" to cmd.args["soc"]?.double }
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        val car = assertNotNull(model.points.firstOrNull())

        val a = task { model.setLevel(car, 45.0) }
        val b = task { model.setLevel(car, 50.0) }
        val c = task { model.setLevel(car, 55.0) }
        runCurrent()
        // The tap shows as the chosen chip, never as the level.
        assertEquals(55.0, model.chosenLevel(car))
        assertEquals(EVText.Level.Origin.ASSUMED, model.level(car)?.origin)
        settle(home, ms = 5_000.0)
        assertTrue(a.isDone && b.isDone && c.isDone)
        assertEquals(listOf(0.45, 0.55), home.wire.commands.map { it.args["soc"]?.double })
        assertTrue(home.wire.commands.all { it.op == Contract.OP_LOADPOINT_SOC_SET })
        assertEquals(EVText.Step.Result.Applied(0.55), model.levelStep["garage"]?.result)
        assertEquals(EVText.LevelSet(55.0, model.levelSet.getValue("garage").atMs), model.levelSet["garage"])
        assertTrue(model.levelWanted.isEmpty())
    }

    // A caller that goes away

    /**
     * New on Android: on iPhone a command's wait never hears a cancel, so
     * a tap whose caller goes away still settles with the box's answer,
     * the chargers are read after it, and the next tap goes. In Kotlin the
     * cancel used to leave the step sent, and `hold` refused every later
     * Charge now, Pause and Back to the plan.
     */
    @Test
    fun aCancelledTapStillSettlesAndTheNextGoes() = runTest {
        val home = Home(this)
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        val car = assertNotNull(model.points.firstOrNull())
        assertEquals(1, home.reads)

        val caller = launch { model.chargeNow(car) }
        runCurrent()
        assertTrue(model.holdSending(car))
        caller.cancel()
        settle(home, ms = 1_000.0)
        assertEquals(EVText.Step.Result.Applied(null), model.holdStep["garage"]?.result)
        assertFalse(model.holdSending(car))
        assertEquals(2, home.reads)

        val pause = task { model.pause(car) }
        settle(home, ms = 1_000.0)
        assertTrue(pause.isDone)
        assertEquals(listOf(11_000.0, 0.0), home.wire.commands.map { it.args["power_w"]?.double })
        assertEquals(EVText.Step.Ask.Pause, model.holdStep["garage"]?.ask)
        assertEquals(EVText.Step.Result.Applied(null), model.holdStep["garage"]?.result)
    }

    /**
     * New on Android: a level that is not a number asks for 0, as Swift's
     * `min(100, max(0, pct.rounded()))` gives, never NaN.
     */
    @Test
    fun aLevelThatIsNotANumberAsksForNothing() = runTest {
        val home = Home(this)
        home.wire.answer = { cmd -> "applied" to cmd.args["soc"]?.double }
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        val car = assertNotNull(model.points.firstOrNull())

        val tap = task { model.setLevel(car, Double.NaN) }
        runCurrent()
        assertEquals(0.0, model.chosenLevel(car))
        settle(home, ms = 2_000.0)
        assertTrue(tap.isDone)
        assertEquals(listOf(0.0), home.wire.commands.map { it.args["soc"]?.double })
        assertEquals(EVText.Step.Ask.Level(0.0), model.levelStep["garage"]?.ask)
    }

    /** New on Android: the same for the level, whose wanted chip goes once the box answers. */
    @Test
    fun aCancelledLevelTapStillSettles() = runTest {
        val home = Home(this)
        home.wire.answer = { cmd -> "applied" to cmd.args["soc"]?.double }
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        val car = assertNotNull(model.points.firstOrNull())

        val caller = launch { model.setLevel(car, 60.0) }
        runCurrent()
        caller.cancel()
        settle(home, ms = 2_000.0)
        assertEquals(EVText.Step.Result.Applied(0.6), model.levelStep["garage"]?.result)
        assertTrue(model.levelWanted.isEmpty())
        assertEquals(60.0, model.levelSet["garage"]?.pct)
    }

    /**
     * New on Android: the chargers' read runs in the owner's scope, as the
     * iPhone starts its own task for it, so a first reader that is
     * cancelled leaves it to land for the second, which gets the answer.
     */
    @Test
    fun aCancelledFirstReaderLeavesTheReadToTheNext() = runTest {
        val home = Home(this)
        home.wire.apiDelayMs = 500.0
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)

        val first = launch { model.loadChargers() }
        runCurrent()
        assertTrue(model.loading)
        val second = task { model.loadChargers() }
        runCurrent()
        first.cancel()
        settle(home, ms = 1_000.0)
        assertTrue(second.isDone)
        second.value
        assertTrue(model.loaded)
        assertFalse(model.loading)
        assertEquals(listOf("garage"), model.points.map { it.id })
        assertEquals(1, home.reads)
    }

    /** New on Android: a goal whose caller goes away is saved all the same, never left saving. */
    @Test
    fun aGoalSaveOutlivesItsCaller() = runTest {
        val home = Home(this)
        val model = LoadpointsModel(home.site, backgroundScope, charging = null)
        model.activate()
        settle(home)
        val car = assertNotNull(model.points.firstOrNull())
        home.wire.apiDelayMs = 500.0

        val caller = launch { model.saveGoal(car, socPct = 80.0, clock = 7 * 60, recurring = true, days = 0b0011111, zone = model.zone) }
        runCurrent()
        assertEquals(LoadpointsModel.GoalSave.Saving, model.goalSave["garage"])
        caller.cancel()
        settle(home, ms = 2_000.0)
        assertEquals(LoadpointsModel.GoalSave.Saved, model.goalSave["garage"])
        assertEquals(1, home.box.calls.count { it.method == "PUT" })
        assertEquals(2, home.reads)
    }

    // Now's watches

    /**
     * The status every two seconds and the chargers every five, while on
     * screen; nothing once hidden. A charger out of touch keeps its cable.
     */
    @Test
    fun theWatchesReadOnTheirPeriodsWhileOnScreen() = runTest {
        val home = Home(this)
        home.charger = CHARGER.replace("\"current_power_w\":0", "\"current_power_w\":7400")
        fun calls(path: String) = home.box.calls.count { it.path == path }
        val status = StatusWatch(home.site, backgroundScope)
        val charging = ChargingWatch(home.site, backgroundScope)
        assertEquals(0.0, charging.chargeW)
        status.activate()
        charging.activate()
        settle(home)
        assertEquals(1, calls("/api/status"))
        assertEquals(1, calls("/api/loadpoints"))
        assertTrue(status.fresh)
        assertEquals(1_600.0, status.status?.get("load_w")?.number)
        assertTrue(charging.fresh)
        assertEquals(7_400.0, charging.chargeW)

        settle(home, ms = 2_000.0)
        assertEquals(2, calls("/api/status"))
        assertEquals(1, calls("/api/loadpoints"))
        home.charger = CHARGER.replace("\"plugged_in\":true", "\"plugged_in\":false,\"charger\":{\"known\":true,\"available\":false}")
        settle(home, ms = 3_000.0)
        assertEquals(2, calls("/api/loadpoints"))
        assertTrue(charging.points.first().pluggedIn)

        assertEquals(3, calls("/api/status"))

        // A second screen is no second poller.
        status.activate()
        settle(home, ms = 1_000.0)
        assertEquals(4, calls("/api/status"))

        status.deactivate()
        status.deactivate()
        charging.deactivate()
        assertFalse(status.fresh)
        assertFalse(charging.fresh)
        assertEquals(0.0, charging.chargeW)
        val before = home.box.calls.size
        settle(home, ms = 20_000.0, step = 500.0)
        assertEquals(before, home.box.calls.size)
    }

    private companion object {
        /** One charger with a car plugged in, a goal and an inline plan, at 10:00 UTC on 12 Oct 2026. */
        val CHARGER =
            """{"id":"garage","driver_name":"easee","plugged_in":true,"current_power_w":0,"soc_source":"assumed","current_soc":0.2,""" +
                """"max_charge_w":11000,"phases":3,"voltage_v":230,"manual_active":false,"session":"s-1","car_id":"","car_identified_by":"asking",""" +
                """"choose":["c1","c2"],"schedule":{"soc":0.8,"time_of_day_min_utc":300,"time_of_day_min":420,"recurring":true,"days":31},""" +
                """"plan_pending":false,"plan_outdated":false,"plan_windows":[{"start_ms":${(CarTextTests.t + 3_600_000).toLong()},""" +
                """"end_ms":${(CarTextTests.t + 7_200_000).toLong()},"wh":7400}]}"""
    }
}
