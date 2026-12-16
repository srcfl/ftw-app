package energy.ftw.kit.state

import energy.ftw.demo.LoopbackCarrier
import energy.ftw.demo.SimulatedBox
import energy.ftw.demo.SimulatedHouse
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.format.MonthKey
import energy.ftw.kit.format.TimelineLabel
import energy.ftw.kit.format.EVText.Outcome.Mark
import energy.ftw.kit.format.EVText.Outcome.Tone
import energy.ftw.kit.carrier.Rig
import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.PlanSlot
import energy.ftw.kit.protocol.Session
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanSaving
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.ZoneClock
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Contract
import energy.ftw.kit.format.Loadpoint
import energy.ftw.wire.protocol.ModeInfo
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// From FTWKitTests/NodeTests.swift: the mode, the sources, the demo's
// balance and their words, and the demo rig the other files share. The
// ring buffer and history are in NodeHistoryTests.kt. Left out, each with
// what it needs: `NodeFreshnessTests` (in NodeFreshnessTests.kt),
// `HistoryGeometryTests` (:wire's), `ReadoutTests` (`Readouts.ahead`,
// which reads `PlanText.reason`) and `PlanShareTests` (the widgets' plan
// record, A9).

/**
 * The demo home in an [AppModel], on a clock the test moves: noon on a
 * Monday in October, in Stockholm. Each model's work runs in [test]'s
 * background scope; [run] lets it run between steps of the clock.
 */
class DemoRig(private val test: TestScope, nowMs: Double = CarTextTests.t) {
    val scheduler = ManualScheduler(nowMs)
    var box: SimulatedBox? = null
        private set
    val app: AppModel = AppModel(
        MemoryStore(), files = null, passkeys = null, scope = test.backgroundScope, scheduler = scheduler,
        build = "test", ua = "test", makeSocket = noSockets,
        demo = { s ->
            val box = SimulatedBox(s, SimulatedHouse(timeZone = CarTextTests.stockholm))
            box.resultDelayMs = 900.0
            this.box = box
            LoopbackCarrier(box, s)
        },
    )

    fun run(ms: Double, step: Double = 50.0) {
        var left = ms
        while (left > 0) {
            test.runCurrent()
            scheduler.advance(min(step, left))
            left -= step
        }
        test.runCurrent()
    }
}

/** Several devices behind one node. */
class SourcesTests {
    @Test
    fun twoInvertersAreTwoDevices() {
        val status = parseJson(
            """
            {"drivers": {
              "sungrow": {"status": "ok", "pv_w": -2400, "bat_w": -900, "bat_soc": 0.62},
              "fronius": {"status": "ok", "pv_w": -1500},
              "old": {"status": "offline", "pv_w": -10},
              "easee": {"status": "ok", "ev_w": 0}
            }}
            """.trimIndent(),
        )
        val devices = SourcesModel.devices(status)
        val solar = assertNotNull(devices[EnergyNode.SOLAR])
        assertEquals(listOf("fronius", "sungrow"), solar.map { it.name })
        assertEquals(listOf(1_500.0, 2_400.0), solar.map { it.watts })
        assertEquals(62.0, devices[EnergyNode.BATTERY]?.first()?.levelPct)
        assertEquals(-900.0, devices[EnergyNode.BATTERY]?.first()?.shownW)
        assertEquals(1, devices[EnergyNode.CAR]?.size)
    }

    @Test
    fun theSplitIsReadWhenAViewOpensAndNotOnATimer() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        rig.run(1_500.0)
        home.nodes.sources.activate(EnergyNode.SOLAR)
        rig.run(1_000.0)
        val split = assertNotNull(home.nodes.sources.split(EnergyNode.SOLAR))
        assertEquals(listOf("fronius", "sungrow"), split.map { it.name })
        // One battery is no split worth showing.
        assertNull(home.nodes.sources.split(EnergyNode.BATTERY))
        // A steady total asks nothing more, however long the view is open.
        val reads = box.receivedRequests.count { it == "GET /api/status" }
        assertEquals(1, reads)
        rig.run(30_000.0, step = 250.0)
        val later = box.receivedRequests.count { it == "GET /api/status" }
        assertTrue(later - reads <= 3, "the split was read ${later - reads} times in 30 s")
        home.nodes.sources.deactivate(EnergyNode.SOLAR)
    }

    @Test
    fun aViewOpenedBeforeTheStreamReadsOnceItFlows() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        // Opened at launch, as `-FTWNode solar` does: nothing streams yet.
        home.nodes.sources.activate(EnergyNode.SOLAR)
        assertNull(home.nodes.sources.readAtMs)
        rig.run(2_000.0)
        assertEquals(2, home.nodes.sources.split(EnergyNode.SOLAR)?.size)
    }
}

/** Changing the mode. */
class ModeTests {
    @Test
    fun sentReceivedThenWhatTheBoxDid() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            val box = assertNotNull(rig.box)
            val mode = home.nodes.mode
            mode.activate()
            rig.run(1_500.0)
            assertEquals("planner_passive_arbitrage", mode.actual)
            assertTrue(mode.canControl)
            assertEquals("Plan · Balanced", mode.label)
            val rev = box.house.planRev

            val change = task { mode.set("self_consumption") }
            rig.run(50.0)
            // At once: the choice, and "Sent". Nothing the box has not said.
            assertEquals("self_consumption", mode.shown)
            assertEquals("planner_passive_arbitrage", mode.actual)
            assertEquals(Mark.DONE, mode.outcome?.sent)
            assertEquals(Mark.ACTIVE, mode.outcome?.received)
            assertEquals("Sending Own use to your box…", mode.outcome?.text)
            rig.run(300.0)
            // The box's receipt, then its result.
            assertEquals(true, mode.change?.acked)
            assertEquals(Mark.DONE, mode.outcome?.received)
            assertEquals(Mark.ACTIVE, mode.outcome?.done)
            rig.run(1_000.0)
            change.value
            assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
            assertEquals(Mark.DONE, mode.outcome?.done)
            assertEquals(Tone.DONE, mode.outcome?.tone)
            assertEquals("Your box now runs Own use.", mode.outcome?.text)
            rig.run(1_500.0)
            assertEquals("self_consumption", mode.actual)
            assertTrue(box.house.planRev > rev)
            assertEquals(Contract.OP_SET_MODE, box.receivedCommands.last())
            // The receipt goes once the screen shows the effect.
            rig.run(ModeModel.DONE_SHOWN_MS)
            assertNull(mode.change)
            assertEquals("self_consumption", mode.shown)
        }
    }

    /**
     * A change of the person's own sets the new plan beside the one
     * before it, until the next plan; the stops of the style's scale sit
     * at even steps.
     */
    @Test
    fun aChangeShowsWhatThePlanMoved() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            val mode = home.nodes.mode
            val plan = home.nodes.plan
            mode.activate()
            plan.activate()
            rig.run(1_500.0)
            val before = assertNotNull(plan.plan)
            assertNull(plan.move)
            val change = task { mode.setStyle(ModeModel.styles[0]) }
            rig.run(2_000.0)
            change.value
            rig.run(8_000.0)
            val move = assertNotNull(plan.move)
            assertEquals(before, move.before)
            assertTrue(plan.plan?.rev != before.rev)
            // Asked again past the hold, the box's next plan is its own.
            rig.run(PlanModel.MOVE_HOLD_MS + 1_000)
            mode.deactivate()
            plan.follow()
            rig.run(1_000.0)
            assertTrue(plan.move == null || plan.move == move)
        }
        assertTrue(ModeModel.stop(0.0) == 0 && ModeModel.stop(1.0) == 4)
        assertTrue(ModeModel.stop(0.6) == 2 && ModeModel.stop(0.63) == 3)
        assertTrue(ModeModel.stop(-1.0) == 0 && ModeModel.stop(Double.NaN) == 2)
        assertTrue(ModeModel.fraction(2) == 0.5 && ModeModel.fraction(9) == 1.0)
    }

    @Test
    fun aRefusalSnapsBack() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val mode = assertNotNull(rig.app.home).nodes.mode
            rig.run(1_500.0)
            val change = task { mode.set("no_such_mode") }
            rig.run(2_000.0)
            change.value
            assertEquals(ModeModel.Change.Result.Refused("Something changed at home while this was sending. Try again."), mode.change?.result)
            assertEquals(Tone.FAILED, mode.outcome?.tone)
            assertEquals(Mark.FAILED, mode.outcome?.done)
            assertEquals("planner_passive_arbitrage", mode.shown)
        }
    }

    @Test
    fun takenButNeverConfirmedIsItsOwnAnswer() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val mode = assertNotNull(rig.app.home).nodes.mode
            val box = assertNotNull(rig.box)
            mode.activate()
            rig.run(1_500.0)
            box.neverConfirm = true
            val change = task { mode.set("idle") }
            rig.run(Session.CMD_CONFIRM_TIMEOUT_MS + 1_000, step = 250.0)
            change.value
            assertEquals(ModeModel.Change.Result.Unconfirmed, mode.change?.result)
            assertEquals(Mark.WAITING, mode.outcome?.done)
            assertEquals(Tone.WARNING, mode.outcome?.tone)
            // A frame with the box's own mode: that is what shows, with the
            // ask beside it, never the ask as the mode.
            rig.run(1_500.0)
            assertEquals("planner_passive_arbitrage", mode.actual)
            assertEquals("planner_passive_arbitrage", mode.shown)
            assertEquals("Plan · Balanced", mode.label)
            assertEquals("Asked for Stop batteries. Your box has not confirmed it.", mode.doubt)
        }
    }

    /**
     * Between the box's "applied" and its next frame the old mode is still
     * on lane 0. The choice stands until that frame, so nothing flicks back.
     */
    @Test
    fun anAppliedChoiceStandsUntilTheBoxReportsAgain() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val mode = assertNotNull(rig.app.home).nodes.mode
            rig.run(1_500.0)
            val change = task { mode.set("self_consumption") }
            val seen = mutableSetOf<String>()
            repeat(80) {
                rig.run(50.0)
                mode.shown?.let { seen += it }
            }
            change.value
            assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
            assertEquals("self_consumption", mode.shown)
            assertNull(mode.doubt)
            // Never back to the old mode on the way.
            assertEquals(setOf("self_consumption"), seen)
        }
    }

    /**
     * A tap while the session is not streaming waits for it, says so, and
     * sends once it is up: nothing goes into a gap.
     */
    @Test
    fun aTapWaitsForTheStream() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val mode = assertNotNull(rig.app.home).nodes.mode
            val box = assertNotNull(rig.box)
            assertFalse(mode.connected)
            val change = task { mode.set("self_consumption") }
            rig.run(0.0)
            assertEquals(true, mode.change?.waiting)
            assertEquals("Waiting for the connection…", mode.outcome?.text)
            assertFalse(Contract.OP_SET_MODE in box.receivedCommands)
            rig.run(3_000.0)
            change.value
            assertTrue(Contract.OP_SET_MODE in box.receivedCommands)
            assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
        }
    }

    @Test
    fun neverReachingTheBoxSaysSo() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val mode = assertNotNull(rig.app.home).nodes.mode
            val box = assertNotNull(rig.box)
            rig.run(1_500.0)
            box.mute = true
            val change = task { mode.set("charge") }
            rig.run(Session.CMD_ACK_TIMEOUT_MS + 500, step = 250.0)
            change.value
            assertEquals(ModeModel.Change.Result.Refused("That did not reach your box. Try again."), mode.change?.result)
            assertEquals(Mark.FAILED, mode.outcome?.received)
            assertEquals("planner_passive_arbitrage", mode.shown)
        }
    }

    @Test
    fun aPlanningStyleIsAPreference() = runTest {
        AppWords.withLanguage(Language.SV) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val mode = assertNotNull(rig.app.home).nodes.mode
            val box = assertNotNull(rig.box)
            mode.activate()
            rig.run(1_500.0)
            assertEquals(0.3, mode.prefs?.safetyK)
            assertEquals("Plan · Balanserad", mode.label)
            val careful = assertNotNull(ModeModel.styles.firstOrNull { it.key == "careful" })
            val change = task { mode.setStyle(careful) }
            rig.run(50.0)
            assertEquals(careful, mode.shownStyle)
            rig.run(2_500.0)
            change.value
            assertEquals(0.6, box.house.safetyK)
            assertEquals(Contract.OP_PLANNER_PREFS_SET, box.receivedCommands.last())
            assertEquals("Planeringsstilen är nu Försiktig.", mode.outcome?.text)
            assertEquals(0.6, mode.prefs?.safetyK)
            assertEquals("Plan · Försiktig", mode.label)

            val sell = task { mode.setExport(true) }
            rig.run(2_500.0)
            sell.value
            assertEquals("allowed", box.house.batteryExport)
            assertEquals("planner_arbitrage", mode.actual)
        }
    }
}

/** The demo's balance. */
class DemoBalanceTests {
    /**
     * Core sends the house without the car: grid = house + battery +
     * solar + car. The demo does the same on lane 0 and in /api/status, so
     * Now never counts a charging car twice.
     */
    @Test
    fun theHouseLeavesTheCarOut() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val box = assertNotNull(rig.box)
        val site = assertNotNull(rig.app.home).site
        box.house.plugIn()
        box.house.boostUntilMs = rig.scheduler.nowMs + 3_600_000
        rig.run(3_000.0)
        val f = site.session.fields
        val ev = assertNotNull(f[Contract.FID.EV_W])
        assertTrue(ev > 1_000)
        val grid = assertNotNull(f[Contract.FID.GRID_W])
        val house = assertNotNull(f[Contract.FID.LOAD_W])
        val battery = f[Contract.FID.BATTERY_W] ?: 0.0
        val solar = f[Contract.FID.PV_W] ?: 0.0
        assertTrue(abs(grid - (house + battery + solar + ev)) <= 1)
        assertEquals(box.house.baseLoadW, house)
        // The house node shows the house, not the house and the car.
        val readings = NowFlow.readings(f, freshness = { NodeFreshness(CarrierKind.RELAY, SourceState.LIVE, 0.0, null) }, hasCar = true)
        assertEquals(house, readings.firstOrNull { it.node == EnergyNode.HOME }?.watts)
        assertEquals(ev, readings.firstOrNull { it.node == EnergyNode.CAR }?.watts)
    }
}

/** Words. */
class NodeWordsTests {
    /**
     * Every sentence the mode and Now hand to `NodeWords` or `AppWords` has
     * a Swedish entry. Read from the source, so a new sentence cannot slip
     * through. The iPhone reads its views and the plan's, history's and
     * pairing's models too; their Kotlin twins join this list when they are
     * ported, and so does `PlanText.reasons` (A6).
     */
    @Test
    fun everySentenceHasSwedish() {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        val files = listOf(
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/EnergyNode.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/NowFlow.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/ModeModel.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/StatusLine.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/PairModel.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/PairView.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/RootView.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/HistoryModel.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/NodeLive.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/ChartWords.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/HomeTab.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/PeriodEnergy.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/SavingsModel.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/format/TimelineLabel.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/format/HistoryPeriod.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/format/Savings.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/NodeView.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/NodeTimeline.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/NodeHistory.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/HistoryTab.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/SavingsView.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/PriceView.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/PlanModel.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/PlanShare.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/GridPhases.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/PlanView.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/PlanStrip.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/ModeSheet.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/StyleScale.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/ReceiptView.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/ControlSheet.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/GridPhasesRow.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/now/NowScreen.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/now/StatusLineView.kt",
        )
        val pattern = Regex("""(?:\bL|NodeWords\.(?:text|format)|AppWords\.(?:text|format))\("((?:[^"\\]|\\.)*)"""")
        val english = mutableSetOf<String>()
        for (file in files) {
            for (match in pattern.findAll(File(root, file).readText())) {
                english += match.groupValues[1].replace("\\\"", "\"")
            }
        }
        // The iPhone's thirty files give more than 100; these give what
        // their Swift twins give, and the pairing screen's own.
        assertTrue(english.size > 50, "${english.size} sentences")
        // Words handed over as values rather than written at the call.
        english += ModeWords.names.values
        english += ModeWords.helps.values
        english += ModeModel.styles.flatMap { listOf(it.name, it.help) }
        english += MonthKey.NAMES
        english += PlanText.reasons.values
        for (word in english.sorted()) {
            assertTrue(NodeWords.sv[word] != null || AppWords.sv[word] != null, "no Swedish for \"$word\"")
        }
        for ((en, sv) in NodeWords.sv) {
            assertTrue(sv.isNotEmpty())
            assertEquals(en.split("%@").size, sv.split("%@").size, en)
        }
    }

    /** The box's page is in English, so Swedish keeps its button names and sets them in ” ”. */
    @Test
    fun theBoxsButtonsAreQuotedInSwedish() {
        val buttons = listOf("Show pairing code", "Use a pairing code", "Open in FTW on this phone", "Update FTW", "Save and restart FTW", "Let the FTW app connect to this box")
        for (sv in NodeWords.sv.values + AppWords.sv.values) {
            for (button in buttons) {
                if (button in sv) assertTrue("\u201D$button\u201D" in sv, sv)
            }
        }
    }

    @Test
    fun timelineNamesTheReturnedHistoryResolution() {
        AppWords.withLanguage(Language.EN) {
            assertEquals("History: closed 5-minute means · live: source readings · dashed: forecast", NodeWords.timelineMaterial(sampleMs = 300_000.0, planned = false))
            assertEquals("History: closed 1-hour means · live: source readings · future bars: plan", NodeWords.timelineMaterial(sampleMs = 3_600_000.0, planned = true))
            assertEquals("History: closed 2-hour means · live: source readings · dashed: forecast", NodeWords.timelineMaterial(sampleMs = 7_200_000.0, planned = false))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Historik: avslutade 30-minutersmedel · live: källvärden · streckat: prognos", NodeWords.timelineMaterial(sampleMs = 1_800_000.0, planned = false))
        }
    }

    @Test
    fun aModeTheAppHasNotHeardOfKeepsTheBoxsLabel() {
        val unknown = ModeInfo(key = "planner_future", label = "Future plan", tooltip = "Something new.", tier = "primary")
        AppWords.withLanguage(Language.SV) {
            assertEquals("Future plan", ModeWords.name(unknown))
            assertEquals("Something new.", ModeWords.help(unknown))
            assertEquals("Plan", ModeWords.name(SimulatedBox.MODES[0]))
            assertEquals("Stoppa batterierna", ModeWords.name(SimulatedBox.MODES[2]))
        }
    }
}

/** Tabs and History's day. */
class HomeTabTests {
    /**
     * The tab bar reads Now, Plan, History, Settings. The last one holds
     * settings, and named Home it read as the start page (xorath, 11 Nov
     * 2026).
     */
    @Test
    fun theTabsInBothLanguages() {
        assertEquals(listOf(HomeTab.NOW, HomeTab.PLAN, HomeTab.HISTORY, HomeTab.HOME), HomeTab.entries)
        AppWords.withLanguage(Language.EN) {
            assertEquals(listOf("Home", "Plan", "History", "Settings"), HomeTab.entries.map { it.title })
            assertEquals("gearshape", HomeTab.HOME.symbol)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals(listOf("Hem", "Plan", "Historik", "Inställningar"), HomeTab.entries.map { it.title })
            assertTrue(EnergyNode.HOME.title != HomeTab.HOME.title)
        }
    }

    /** The goal the car's ring marks: its level, none when the goal is the car's own limit, and words for the mark beside the origin. */
    @Test
    fun theCarsGoalOnItsRing() {
        var s = Loadpoint.Schedule(socPct = 80.0, timeOfDayMinUTC = 300, clockMin = 420, surplusUnlockPct = 0.0, recurring = true, days = 0, finishAtVehicleLimit = false)
        assertEquals(80.0, CarText.goalPct(s))
        s = s.copy(socPct = 140.0)
        assertEquals(100.0, CarText.goalPct(s))
        s = s.copy(finishAtVehicleLimit = true)
        assertNull(CarText.goalPct(s))
        AppWords.withLanguage(Language.EN) {
            assertEquals("assumed at plug-in · goal 80\u00A0%", CarText.originAndGoal("assumed at plug-in", goalPct = 80.0))
            assertEquals("from the car", CarText.originAndGoal("from the car", goalPct = null))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("antaget vid inkoppling · mål 80\u00A0%", CarText.originAndGoal("antaget vid inkoppling", goalPct = 80.0))
        }
    }

    /** A timeline names what it shows as a person says it. */
    @Test
    fun aTimelineNamesItsWindow() {
        val zone = ZoneId.of("Europe/Stockholm")
        val clock = ZoneClock.of(zone)
        fun local(day: Int, hour: Int, minute: Int = 0): Double = ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli().toDouble()
        val now = local(24, 15, 13)
        val today = TimelineWindow.today(now, clock)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Today", TimelineLabel.window(today, now, clock))
            val yesterday = today.transformed(anchor = 0.0, destination = 1.0, magnification = 1.0, nowMs = now)
            assertEquals("Yesterday", TimelineLabel.window(yesterday, now, clock))
            val hour = TimelineWindow.around(local(24, 15, 0), spanMs = 3_600_000.0).transformed(anchor = 0.0, destination = 0.0, magnification = 1.0, nowMs = now)
            assertEquals("Today 14:09–15:09", TimelineLabel.window(hour, now, clock))
            val evening = today.transformed(anchor = 0.75, destination = 0.0, magnification = 4.0, nowMs = now)
            assertEquals("Today 18:00–24:00", TimelineLabel.window(evening, now, clock))
            val across = today.transformed(anchor = 0.0, destination = 0.5, magnification = 2.0, nowMs = now)
            assertEquals("Yesterday 18:00 – Today 06:00", TimelineLabel.window(across, now, clock))
            val older = TimelineWindow.around(local(22, 12), spanMs = 3_600_000.0)
            // Another day in the language's own short form, "Thu, Oct 22".
            val named = TimelineLabel.window(older, now, clock)
            assertTrue(named.contains("Thu") && named.contains("Oct") && named.contains("22") && named.contains("11:09–12:09"), named)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Idag", TimelineLabel.window(today, now, clock))
            assertEquals("I går", TimelineLabel.window(today.transformed(anchor = 0.0, destination = 1.0, magnification = 1.0, nowMs = now), now, clock))
        }
        assertTrue(DayWords.line(EnergyNode.BATTERY, inWh = 1_900.0, outWh = 300.0).startsWith("Charged") || AppWords.language == Language.SV)
    }

    /**
     * A day the phone has not been told is not zero: nothing since
     * midnight and the answer on its way, or never asked, gives nothing;
     * once the box has answered, its holes are what it recorded.
     */
    @Test
    fun aDayNotToldIsNotZero() {
        val step = 300_000.0
        fun day(watts: Double?, fetching: Boolean): List<HistorySample> = (0 until 12).map { HistorySample(it * step, step, watts, fetching) }
        assertNull(HistoryModel.told(day(null, fetching = true), fromMs = 0.0, answered = false))
        assertNull(HistoryModel.told(day(null, fetching = false), fromMs = 0.0, answered = false))
        assertNull(HistoryModel.told(day(null, fetching = true), fromMs = 0.0, answered = true))
        assertNull(HistoryModel.told(emptyList(), fromMs = 0.0, answered = true))
        val empty = HistoryModel.told(day(null, fetching = false), fromMs = 0.0, answered = true)
        assertEquals(0.0, empty?.inWh)
        assertEquals(12 * step, empty?.missingMs)
        // Something told: its sum, and a tile on its way is not missing.
        val some = day(null, fetching = true).toMutableList()
        some[0] = HistorySample(0.0, step, 1_200.0)
        val partial = HistoryModel.told(some, fromMs = 0.0, answered = false)
        assertEquals(100.0, partial?.inWh)
        assertEquals(0.0, partial?.missingMs)
    }

    /** Each row says what its node did, in both directions where power runs both ways, and a gap only once it is ten minutes. */
    @Test
    fun aDayInEachNodesWords() {
        val e = EnergyToday(inWh = 5_000.0, outWh = 4_200.0, missingMs = 0.0)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Made 5.0\u00A0kWh", DayWords.line(EnergyNode.SOLAR, e))
            assertEquals("Charged 5.0\u00A0kWh · discharged 4.2\u00A0kWh", DayWords.line(EnergyNode.BATTERY, e))
            assertEquals("Bought 5.0\u00A0kWh · sold 4.2\u00A0kWh", DayWords.line(EnergyNode.GRID, e))
            assertEquals("Used 5.0\u00A0kWh", DayWords.line(EnergyNode.HOME, e))
            assertEquals("Charged 33\u00A0kWh", DayWords.car(wh = 33_000.0))
            assertNull(DayWords.missing(e))
            assertNull(DayWords.missing(EnergyToday(0.0, 0.0, 540_000.0)))
            assertEquals("40 min not recorded", DayWords.missing(EnergyToday(0.0, 0.0, 2_400_000.0)))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Laddat 5,0\u00A0kWh · laddat ur 4,2\u00A0kWh", DayWords.line(EnergyNode.BATTERY, e))
            assertEquals("Producerat 0,0\u00A0kWh", DayWords.shape(EnergyNode.SOLAR))
        }
    }
}

/** The plan: what it saves, how it arrives, its level and its sentences. */
class PlanTests {
    /**
     * What the plan saves comes from the planner's own document: its cost,
     * the no-battery baseline, and the levels at either end.
     */
    @Test
    fun theSavingComesFromThePlannersDocument() {
        val plan = parseJson("""{"total_cost_ore": 4350, "initial_soc": 1, "baselines": {"no_battery_ore": 7168},
            "actions": [{"slot_start_ms": 1000, "slot_len_min": 15, "soc": 0.98}]}""")
        assertEquals(PlanSaving(costMinor = 4350.0, noBatteryMinor = 7168.0, startLevel = 1.0, endLevel = 0.98, endMs = 901_000.0), PlanModel.saving(plan))
        // A plan without a baseline says nothing.
        assertNull(PlanModel.saving(parseJson("""{"total_cost_ore": 4350, "initial_soc": 1}""")))
    }

    @Test
    fun thePlanArrivesAndLandsOnTheSession() = runTest {
        val rig = Rig(this)
        rig.run(500.0)
        val task = task { rig.session.plan() }
        rig.run(500.0)
        val plan = task.value
        assertFalse(plan.stale)
        assertTrue(plan.slots.size > 40)
        assertTrue((plan.slots.firstOrNull()?.startMs ?: Double.POSITIVE_INFINITY) <= rig.scheduler.nowMs)
        assertTrue(plan.slots.all { it.priceMinor != null && PlanText.reasons[it.reason] != null })
        // The box says where each slot leaves the battery, in thousandths.
        assertTrue(plan.slots.all { (it.socPermille ?: -1.0) >= 0 && (it.socPermille ?: 2_000.0) <= 1_000 })
        assertEquals(plan, rig.session.state.plan)
    }

    /**
     * The level travels on the wire when the box sends it, and stays null
     * from a box that does not.
     */
    @Test
    fun theLevelRoundTripsOnTheWire() {
        val slot = PlanSlot(startMs = 1_000.0, durationMs = 900_000.0, batteryW = -1_200.0, gridW = 0.0, priceMinor = 160.0, reason = "expensive_import", socPermille = 624.0)
        val plan = Plan(
            rev = 3uL, uptimeMs = 0.0,
            slots = listOf(slot, PlanSlot(startMs = 901_000.0, durationMs = 900_000.0, batteryW = 0.0, gridW = 300.0, priceMinor = 90.0, reason = "idle")),
            stale = false, ceilingW = null,
        )
        val back = Plan.from(plan.wire)
        assertEquals(624.0, back.slots[0].socPermille)
        assertNull(back.slots[1].socPermille)
    }

    /**
     * The plan's entry takes the level from the wire, and from the
     * planner's own document for a box that sends none on its plan.
     */
    @Test
    fun theEntryTakesTheLevelFromTheWireOrThePlanner() {
        val a = PlanSlot(startMs = 0.0, durationMs = 900_000.0, batteryW = -1_200.0, gridW = 0.0, priceMinor = 160.0, reason = "expensive_import", socPermille = 624.0)
        val b = PlanSlot(startMs = 900_000.0, durationMs = 900_000.0, batteryW = -1_200.0, gridW = 0.0, priceMinor = 160.0, reason = "expensive_import")
        val plan = Plan(rev = 1uL, uptimeMs = 0.0, slots = listOf(a, b), stale = false, ceilingW = null)
        val entry = PlanEntry.live(plan = plan, points = emptyList(), windows = emptyMap(), prices = null, levels = listOf(PlanLevel(startMs = 900_000.0, endMs = 1_800_000.0, pct = 58.0)))
        assertEquals(listOf(62.4, 58.0), entry.battery?.map { it.levelPct })
        assertEquals(listOf(62.4, null), PlanEntry.live(plan = plan, points = emptyList(), windows = emptyMap(), prices = null).battery?.map { it.levelPct })
    }

    /**
     * A box that has never planned says stale and sends no plan. In a new
     * home that is a plan on its way; everywhere else the box's word that
     * it could not plan stands, word for word.
     */
    @Test
    fun onlyANewHomeWithNoPlanIsSpokenOfAsWaitingForOne() {
        val none = Plan(rev = 1uL, uptimeMs = 0.0, slots = emptyList(), stale = true, ceilingW = null)
        val slot = PlanSlot(startMs = 0.0, durationMs = 900_000.0, batteryW = 0.0, gridW = 0.0, priceMinor = 160.0, reason = "idle")
        val old = Plan(rev = 1uL, uptimeMs = 0.0, slots = listOf(slot), stale = true, ceilingW = null)
        fun entry(plan: Plan, new: Boolean) = PlanEntry.live(plan = plan, points = emptyList(), windows = emptyMap(), prices = null, newHome = new)
        assertFalse(entry(none, true).boxStale)
        assertTrue(entry(none, true).isUnplanned)
        assertFalse(entry(none, false).isUnplanned)
        for (e in listOf(entry(none, false), entry(old, true), entry(old, false))) assertTrue(e.boxStale)
    }

    /** A home is new for some hours from when this phone added it. */
    @Test
    fun aHomeIsNewForSomeHours() = kotlinx.coroutines.test.runTest {
        val clock = energy.ftw.kit.support.ManualScheduler()
        fun site(addedHoursAgo: Double?) = SiteModel(
            "home", "test", "test", clock, backgroundScope, files = null,
            addedAtMs = addedHoursAgo?.let { (clock.nowMs - it * 3_600_000).toLong() },
        )
        assertTrue(site(0.0).isNew)
        assertTrue(site(2.9).isNew)
        assertFalse(site(3.1).isNew)
        assertFalse(site(null).isNew, "the demo is never new")
    }

    @Test
    fun theBatteryInOneSentence() {
        val h = 3_600_000.0
        val t = 1_791_799_200_000.0
        val slots = listOf(
            PlanSlot(startMs = t, durationMs = h, batteryW = 2_500.0, gridW = 3_000.0, priceMinor = 30.0, reason = "cheap_import"),
            PlanSlot(startMs = t + h, durationMs = h, batteryW = 2_000.0, gridW = 2_400.0, priceMinor = 32.0, reason = "cheap_import"),
            PlanSlot(startMs = t + 2 * h, durationMs = h, batteryW = -1_800.0, gridW = 0.0, priceMinor = 160.0, reason = "expensive_import"),
        )
        AppWords.withLanguage(Language.EN) {
            assertEquals("Charges at up to 2.5\u00A0kW until 12:00, power costs less. Then discharges, power costs more.", PlanText.battery(slots, stale = false, nowMs = t, zone = CarTextTests.utc))
            assertTrue(PlanText.battery(slots, stale = true, nowMs = t, zone = CarTextTests.utc).startsWith("Your box couldn't plan ahead"))
            assertEquals("Expects to buy 5.4\u00A0kWh over the next 12 hours.", PlanText.grid(slots, stale = false))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Laddar med upp till 2,5\u00A0kW till 12:00, elen kostar mindre. Sedan laddar batteriet ur, elen kostar mer.", PlanText.battery(slots, stale = false, nowMs = t, zone = CarTextTests.utc))
        }
    }
}
