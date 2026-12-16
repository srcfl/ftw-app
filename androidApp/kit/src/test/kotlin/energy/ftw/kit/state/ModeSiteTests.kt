package energy.ftw.kit.state

import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.EVText.Outcome.Mark
import energy.ftw.kit.format.EVText.Outcome.Tone
import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.Session
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Contract.FID
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.protocol.ModeInfo
import energy.ftw.wire.protocol.Proto
import energy.ftw.wire.support.get
import energy.ftw.wire.support.string
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.io.path.createTempDirectory
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The demo box's modes, as `SimulatedBox.modes` lists them: field 1
 * indexes this list. `:demo` brings the box itself.
 */
internal val DEMO_MODES: List<ModeInfo> = listOf(
    ModeInfo("planner_passive_arbitrage", "Passive arbitrage", "Charge from the cheapest available source (PV when sunny, grid during cheap hours). Never exports from battery.", "primary"),
    ModeInfo("planner_arbitrage", "Active arbitrage", "Full price arbitrage — charge cheap, discharge into expensive hours (battery may export to grid).", "primary"),
    ModeInfo("idle", "Stop batteries", "Hold every battery at 0 W for as long as this mode is on.", "advanced"),
    ModeInfo("self_consumption", "Self (manual)", "Manual self-consumption — PI chases grid target, no plan.", "advanced"),
    ModeInfo("peak_shaving", "Peak", "Limit grid import to the configured peak limit.", "advanced"),
    ModeInfo("charge", "Charge", "Force full charge regardless of price.", "advanced"),
)

/** [DEMO_MODES] as a box lists them from before srcfl/ftw#802, which removed two. */
private val OLDER_MODES: List<ModeInfo> = DEMO_MODES + listOf(
    ModeInfo("planner_self", "Planner (self)", "Forecast-driven self-consumption.", "hidden"),
    ModeInfo("planner_cheap", "Planner (cheap)", "Grid-charges during cheap hours.", "hidden"),
)

/**
 * Hello with the box's modes, its caps and the owner's role, from a box on
 * the household's own zone, so the site offers it none.
 */
internal fun ScriptedBox.helloWithModes(
    uptimeMs: Long = 60_000,
    modes: List<ModeInfo> = DEMO_MODES,
    caps: List<String> = listOf(Contract.CAP_API_PASSTHROUGH, Contract.CAP_PLAN_DISPATCH),
) {
    say(
        "hello_ok",
        Cbor.map(
            "proto" to Cbor.int(Proto.MAX), "mode" to Cbor.Text("full"),
            "box" to Cbor.map("id" to Cbor.Text("box"), "build" to Cbor.Text("t"), "tz" to Cbor.Text("Europe/Stockholm")),
            "clock" to Cbor.map("source" to Cbor.Text("ntp"), "syncedAtMs" to Cbor.int(0), "uptimeMs" to Cbor.int(uptimeMs)),
            "caps" to Cbor.Array(caps.map { Cbor.Text(it) }), "role" to Cbor.Text(Contract.ROLE_OWNER),
            "modes" to Cbor.Array(
                modes.map { Cbor.map("key" to Cbor.Text(it.key), "label" to Cbor.Text(it.label), "tooltip" to Cbor.Text(it.tooltip), "tier" to Cbor.Text(it.tier)) },
            ),
            "subscribed" to Cbor.Bool(true),
        ),
    )
}

/** A snap with the mode the box runs, as an index into its modes, and the given watts. */
internal fun ScriptedBox.snapMode(
    uptimeMs: Long,
    mode: Int,
    watts: Map<Int, Int> = mapOf(FID.GRID_W to 500),
    sources: Map<String, String> = mapOf("p1meter" to "live"),
) {
    val fields = watts + (FID.MODE to mode)
    say(
        "snap",
        Cbor.map(
            "uptimeMs" to Cbor.int(uptimeMs), "controlRev" to Cbor.int(1),
            "dict" to Cbor.map(
                fields.keys.map {
                    it.toString() to Cbor.map(
                        "name" to Cbor.Text("f$it"), "unit" to Cbor.Text("W"),
                        "srcId" to if (it == FID.MODE) Cbor.Null else Cbor.Text("p1meter"),
                    )
                },
            ),
            "fields" to Cbor.map(fields.map { (k, v) -> k.toString() to Cbor.int(v) }),
            "sources" to Cbor.map(
                sources.map { (id, state) ->
                    id to Cbor.map(
                        "kind" to Cbor.Text("driver"), "name" to Cbor.Text(id), "lastOkMs" to Cbor.int(uptimeMs - 200),
                        "staleAfterMs" to Cbor.int(10_000), "state" to Cbor.Text(state),
                    )
                },
            ),
            "dispatchBlockedBy" to Cbor.Array(emptyList()),
        ),
    )
}

/**
 * A [ScriptedBox] that also takes commands: each `cmd` is kept, and the
 * test, or [answer] as each comes, says what the box does with it.
 */
class CommandBox(val inner: ScriptedBox = ScriptedBox()) : Carrier by inner {
    class Cmd(val id: String, val op: String, val args: Cbor)

    val commands = mutableListOf<Cmd>()
    var answer: ((Cmd) -> Unit)? = null

    override fun send(frame: ByteArray): Boolean {
        if (!inner.status.isOpen) return false
        val f = runCatching { Frame.decode(frame) }.getOrNull() ?: return true
        if (f.envelope.t != "cmd") return inner.send(frame)
        val b = f.envelope.b ?: return true
        val cmd = Cmd(b["cmdId"]?.string ?: "", b["op"]?.string ?: "", b["args"] ?: Cbor.EMPTY_MAP)
        commands += cmd
        answer?.invoke(cmd)
        return true
    }

    fun ack(cmd: Cmd) = inner.say("cmd.ack", Cbor.map("cmdId" to Cbor.Text(cmd.id)))

    fun result(cmd: Cmd, state: String, error: String? = null) {
        val pairs = mutableListOf<Pair<String, Cbor>>("cmdId" to Cbor.Text(cmd.id), "state" to Cbor.Text(state))
        if (error != null) pairs += "error" to Cbor.map("code" to Cbor.Text(error), "args" to Cbor.EMPTY_MAP)
        inner.say("cmd.result", Cbor.map(pairs))
    }
}

/**
 * One home on a clock the test moves, with a box that streams its mode,
 * answers its planner preferences and its status, and takes commands as
 * the test says.
 */
internal class ModeHome(val test: TestScope, val files: SealedFiles? = null) {
    val scheduler = ManualScheduler(1_791_799_200_000.0)
    val site = SiteModel("s1", "t", "t", scheduler, test.backgroundScope, files)
    val box = CommandBox()
    val mode = ModeModel(site, test.backgroundScope)
    var uptime = 60_000L
    var modeIndex = 0
    var watts = mapOf(FID.GRID_W to 500)
    var sources = mapOf("p1meter" to "live")

    /** The box's planner preferences, as GET /api/planner/prefs answers them. */
    var safetyK = 0.3
    var batteryExport = "not_allowed"

    /** GET /api/status, as the box answers it; null answers 404. */
    var status: String? = null
    val asks = mutableListOf<String>()

    init {
        box.inner.api = { method, path, _ ->
            asks += "$method $path"
            when (path) {
                "/api/planner/prefs" -> 200 to """{"safety_k":$safetyK,"battery_export":"$batteryExport","mapped_mode":"${if (batteryExport == "allowed") "planner_arbitrage" else "planner_passive_arbitrage"}"}"""
                "/api/status" -> status?.let { 200 to it } ?: (404 to "{}")
                else -> 404 to "{}"
            }
        }
        site.start()
        site.connect(box)
    }

    /** The carrier opens, the box says hello and a first snap. */
    fun stream(modes: List<ModeInfo> = DEMO_MODES) {
        box.inner.open(scheduler.nowMs)
        box.inner.helloWithModes(uptimeMs = uptime, modes = modes)
        frame()
    }

    /** A new reading from the box, with what it holds now. */
    fun frame() {
        uptime += 1_000
        box.inner.snapMode(uptime, modeIndex, watts, sources)
        run(20.0)
    }

    /** The box acts on each command as the demo box does: it takes it at once and answers 0.9 s on. */
    fun applyAll() {
        box.answer = { cmd ->
            scheduler.after(50.0) { box.ack(cmd) }
            scheduler.after(900.0) {
                when (cmd.op) {
                    Contract.OP_SET_MODE -> {
                        val key = cmd.args["mode"]?.string
                        val i = DEMO_MODES.indexOfFirst { it.key == key }
                        if (i < 0) {
                            box.result(cmd, "rejected", "E_PRECONDITION")
                            return@after
                        }
                        modeIndex = i
                    }
                    Contract.OP_PLANNER_PREFS_SET -> {
                        cmd.args["safety_k"]?.let { safetyK = (it as? Cbor.Double)?.value ?: (it as? Cbor.Unsigned)?.value?.toDouble() ?: safetyK }
                        cmd.args["battery_export"]?.string?.let {
                            batteryExport = it
                            modeIndex = if (it == "allowed") 1 else 0
                        }
                    }
                }
                box.result(cmd, "applied")
            }
        }
    }

    /** Advance in small steps, letting coroutines run between them. */
    fun run(ms: Double, step: Double = 10.0) {
        var left = ms
        while (left > 0) {
            test.runCurrent()
            scheduler.advance(min(step, left))
            left -= step
        }
        test.runCurrent()
    }
}

/**
 * New on Android: ModeModel against the real site model and a scripted box,
 * beside the iPhone's tests through the demo box (ModeTests in
 * NodeTests.kt, HomeCacheTests and SecondOpenTests). These pin the
 * model's own rules frame by frame.
 */
class ModeSiteTests {
    @Test
    fun aChangeIsSentReceivedThenWhatTheBoxDid() = runTest {
        AppWords.withLanguage(Language.EN) {
            val home = ModeHome(this)
            val mode = home.mode
            var applied = 0
            var sent = 0
            mode.applied = { applied += 1 }
            mode.willSend = { sent += 1 }
            mode.activate()
            home.stream()
            home.run(100.0)
            assertEquals("planner_passive_arbitrage", mode.actual)
            assertTrue(mode.canControl)
            assertEquals("Plan · Balanced", mode.label)

            val change = task { mode.set("self_consumption") }
            home.run(10.0)
            // At once: the choice, and "Sent". Nothing the box has not said.
            assertEquals(1, sent)
            assertEquals("self_consumption", mode.shown)
            assertEquals("self_consumption", mode.pending)
            assertEquals("planner_passive_arbitrage", mode.actual)
            assertEquals(Mark.DONE, mode.outcome?.sent)
            assertEquals(Mark.ACTIVE, mode.outcome?.received)
            assertEquals("Sending Own use to your box…", mode.outcome?.text)
            assertTrue(mode.sending)
            // The box's receipt, then its result.
            val cmd = home.box.commands.single()
            assertEquals(Contract.OP_SET_MODE, cmd.op)
            home.box.ack(cmd)
            assertEquals(true, mode.change?.acked)
            assertEquals(Mark.DONE, mode.outcome?.received)
            assertEquals(Mark.ACTIVE, mode.outcome?.done)
            assertEquals("Your box has it. Switching to Own use…", mode.outcome?.text)
            home.box.result(cmd, "applied")
            home.run(10.0)
            change.value
            assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
            assertEquals(Mark.DONE, mode.outcome?.done)
            assertEquals(Tone.DONE, mode.outcome?.tone)
            assertEquals("Your box now runs Own use.", mode.outcome?.text)
            assertEquals(1, applied)
            // Between the answer and the box's next frame, the choice stands.
            assertEquals("planner_passive_arbitrage", mode.actual)
            assertEquals("self_consumption", mode.shown)
            assertNull(mode.doubt)
            home.modeIndex = 3
            home.frame()
            assertEquals("self_consumption", mode.actual)
            assertEquals("Own use", mode.label)
            // The receipt goes once the screen shows the effect.
            home.run(ModeModel.DONE_SHOWN_MS, step = 500.0)
            assertNull(mode.change)
            assertEquals("self_consumption", mode.shown)
        }
    }

    /** An applied choice stands until the box reports again, and then what the box reports shows. */
    @Test
    fun anAppliedChoiceStandsUntilTheBoxReportsAgain() = runTest {
        val home = ModeHome(this)
        val mode = home.mode
        home.stream()
        home.applyAll()
        val change = task { mode.set("idle") }
        val seen = mutableSetOf<String>()
        repeat(40) {
            home.run(50.0)
            mode.shown?.let { seen += it }
        }
        change.value
        assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
        assertEquals(setOf("idle"), seen)
        // The box's next frame names what it runs; that shows, whatever was asked.
        home.modeIndex = 0
        home.frame()
        assertEquals("planner_passive_arbitrage", mode.shown)
    }

    @Test
    fun aRefusalSnapsBack() = runTest {
        AppWords.withLanguage(Language.EN) {
            val home = ModeHome(this)
            val mode = home.mode
            home.stream()
            home.applyAll()
            val change = task { mode.set("no_such_mode") }
            home.run(2_000.0)
            change.value
            assertEquals(ModeModel.Change.Result.Refused("Something changed at home while this was sending. Try again."), mode.change?.result)
            assertEquals(Tone.FAILED, mode.outcome?.tone)
            assertEquals(Mark.FAILED, mode.outcome?.done)
            assertEquals("planner_passive_arbitrage", mode.shown)
            assertFalse(mode.sending)
        }
    }

    @Test
    fun takenButNeverConfirmedIsItsOwnAnswer() = runTest {
        AppWords.withLanguage(Language.EN) {
            val home = ModeHome(this)
            val mode = home.mode
            mode.activate()
            home.stream()
            home.box.answer = { cmd -> home.box.ack(cmd) }
            val change = task { mode.set("idle") }
            home.run(Session.CMD_CONFIRM_TIMEOUT_MS + 1_000, step = 250.0)
            change.value
            assertEquals(ModeModel.Change.Result.Unconfirmed, mode.change?.result)
            assertEquals(Mark.WAITING, mode.outcome?.done)
            assertEquals(Tone.WARNING, mode.outcome?.tone)
            // What the box reports shows, with the ask beside it, never the ask as the mode.
            home.frame()
            assertEquals("planner_passive_arbitrage", mode.actual)
            assertEquals("planner_passive_arbitrage", mode.shown)
            assertEquals("Plan · Balanced", mode.label)
            assertEquals("Asked for Stop batteries. Your box has not confirmed it.", mode.doubt)
            // The box shows what was asked after all: no doubt, and the receipt says done.
            home.modeIndex = 2
            home.frame()
            assertNull(mode.doubt)
            assertEquals(Tone.DONE, mode.outcome?.tone)
            assertEquals("Your box now runs Stop batteries.", mode.outcome?.text)
        }
    }

    /** A tap while the session is not streaming waits for it, says so, and sends once it is up. */
    @Test
    fun aTapWaitsForTheStream() = runTest {
        AppWords.withLanguage(Language.EN) {
            val home = ModeHome(this)
            val mode = home.mode
            assertFalse(mode.connected)
            home.applyAll()
            val change = task { mode.set("self_consumption") }
            home.run(0.0)
            assertEquals(true, mode.change?.waiting)
            assertEquals("Waiting for the connection…", mode.outcome?.text)
            assertTrue(home.box.commands.isEmpty())
            home.run(1_000.0)
            home.stream()
            home.run(2_000.0)
            change.value
            assertEquals(listOf(Contract.OP_SET_MODE), home.box.commands.map { it.op })
            assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
        }
    }

    @Test
    fun aTapThatNeverSeesTheStreamSaysSo() = runTest {
        AppWords.withLanguage(Language.EN) {
            val home = ModeHome(this)
            val mode = home.mode
            val change = task { mode.set("self_consumption") }
            home.run(ModeModel.STREAM_WAIT_MS + 100, step = 100.0)
            change.value
            assertEquals(
                ModeModel.Change.Result.Refused("Not connected to your box right now. Try again when the connection is back."),
                mode.change?.result,
            )
            assertFalse(mode.change?.waiting ?: true)
            assertTrue(home.box.commands.isEmpty())
        }
    }

    /**
     * New on Android: a change outlives its caller. On iPhone the send
     * waits on continuations a cancel never reaches, so a sheet whose scope
     * closes before the box answers still leaves the change settled with
     * the box's answer, and the next tap goes.
     */
    @Test
    fun aChangeSettlesWhenItsCallerGoesAway() = runTest {
        val home = ModeHome(this)
        val mode = home.mode
        home.stream()
        val caller = launch { mode.set("idle") }
        home.run(10.0)
        assertTrue(mode.sending)
        val cmd = home.box.commands.single()
        caller.cancel()
        home.run(10.0)
        home.box.ack(cmd)
        home.box.result(cmd, "applied")
        home.run(10.0)
        assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
        assertFalse(mode.sending)
        home.applyAll()
        val again = task { mode.set("charge") }
        home.run(2_000.0)
        again.value
        assertEquals(listOf("idle", "charge"), home.box.commands.map { it.args["mode"]?.string })
        assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
    }

    /** New on Android: the same while the change waits for the stream. */
    @Test
    fun aChangeWaitingForTheStreamOutlivesItsCaller() = runTest {
        val home = ModeHome(this)
        val mode = home.mode
        home.applyAll()
        val caller = launch { mode.set("self_consumption") }
        home.run(0.0)
        assertEquals(true, mode.change?.waiting)
        caller.cancel()
        home.run(1_000.0)
        home.stream()
        home.run(2_000.0)
        assertEquals(listOf(Contract.OP_SET_MODE), home.box.commands.map { it.op })
        assertEquals(false, mode.change?.waiting)
        assertEquals(ModeModel.Change.Result.Applied, mode.change?.result)
        assertFalse(mode.sending)
    }

    @Test
    fun neverReachingTheBoxSaysSo() = runTest {
        AppWords.withLanguage(Language.EN) {
            val home = ModeHome(this)
            val mode = home.mode
            home.stream()
            val change = task { mode.set("charge") }
            home.run(Session.CMD_ACK_TIMEOUT_MS + 500, step = 250.0)
            change.value
            assertEquals(ModeModel.Change.Result.Refused("That did not reach your box. Try again."), mode.change?.result)
            assertEquals(Mark.FAILED, mode.outcome?.received)
            assertEquals("planner_passive_arbitrage", mode.shown)
        }
    }

    @Test
    fun aPlanningStyleIsAPreference() = runTest {
        AppWords.withLanguage(Language.SV) {
            val home = ModeHome(this)
            val mode = home.mode
            mode.activate()
            home.stream()
            home.applyAll()
            home.run(100.0)
            assertEquals(0.3, mode.prefs?.safetyK)
            assertEquals("Plan · Balanserad", mode.label)
            assertEquals(false, mode.shownExport)
            val careful = ModeModel.styles.first { it.key == "careful" }
            val change = task { mode.setStyle(careful) }
            home.run(50.0)
            assertEquals(careful, mode.shownStyle)
            home.run(2_500.0)
            change.value
            assertEquals(0.6, home.safetyK)
            assertEquals(Contract.OP_PLANNER_PREFS_SET, home.box.commands.last().op)
            assertEquals("Planeringsstilen är nu Försiktig.", mode.outcome?.text)
            // Asked again after the answer: what the box holds is what shows.
            assertEquals(0.6, mode.prefs?.safetyK)
            assertEquals("Plan · Försiktig", mode.label)
            assertEquals(2, home.asks.count { it == "GET /api/planner/prefs" })

            val sell = task { mode.setExport(true) }
            home.run(2_500.0)
            sell.value
            assertEquals("allowed", home.batteryExport)
            home.frame()
            assertEquals("planner_arbitrage", mode.actual)
            assertEquals(true, mode.shownExport)
            assertEquals("Batteriet får nu sälja när det lönar sig.", mode.outcome?.text)
        }
    }

    /** The same style again sends nothing; nor does the mode on screen. */
    @Test
    fun theSameChoiceAgainSendsNothing() = runTest {
        val home = ModeHome(this)
        val mode = home.mode
        mode.activate()
        home.stream()
        home.run(100.0)
        val same = task {
            mode.set("planner_passive_arbitrage")
            mode.setStyle(ModeModel.style(0.3))
            mode.setExport(false)
        }
        home.run(100.0)
        same.value
        assertTrue(home.box.commands.isEmpty())
        assertNull(mode.change)
    }

    /** Asked when someone looks, and again only once the answer is a quarter of an hour old. */
    @Test
    fun prefsAreAskedByTheirAge() = runTest {
        val home = ModeHome(this)
        val mode = home.mode
        home.stream()
        fun prefs() = home.asks.count { it == "GET /api/planner/prefs" }
        mode.activate()
        home.run(1_000.0)
        assertEquals(1, prefs())
        mode.deactivate()
        home.run(5 * 60_000.0, step = 1_000.0)
        mode.activate()
        home.run(1_000.0)
        assertEquals(1, prefs())
        mode.deactivate()
        home.run(ModeModel.PREFS_STAND_MS, step = 5_000.0)
        mode.activate()
        home.run(1_000.0)
        assertEquals(2, prefs())
        home.run(ModeModel.PREFS_STAND_MS * 2, step = 5_000.0)
        assertEquals(2, prefs())
    }

    /**
     * The style is kept with the home: the next launch opens on it, dated,
     * before the box has spoken, and nothing kept unlocks a control. The
     * file holds it as Swift's Codable writes a stamp.
     */
    @Test
    fun theNextLaunchOpensOnTheKeptStyle() = runTest {
        AppWords.withLanguage(Language.EN) {
            val files = SealedFiles(createTempDirectory("ftw-mode-").toFile(), MemoryStore())
            val fresh = ModeHome(this, files)
            assertNull(fresh.mode.label)
            fresh.safetyK = 0.6
            fresh.mode.activate()
            fresh.stream()
            fresh.run(100.0)
            assertEquals(StampOrigin.RELAY, fresh.mode.prefsStamp?.origin)
            assertEquals("Plan · Careful", fresh.mode.label)
            fresh.site.persistNow(wait = true)
            fresh.site.destroy()

            val kept = assertNotNull(files.readJson("home-s1")?.get("prefs") as? JsonObject)
            assertEquals(setOf("value", "asOfMs", "origin"), kept.keys)
            assertEquals("relay", kept["origin"]?.string)
            assertEquals(setOf("safetyK", "batteryExport", "mappedMode"), (kept["value"] as JsonObject).keys)

            val cold = ModeHome(this, files)
            assertEquals(SessionPhase.IDLE, cold.site.session.phase)
            assertEquals(StampOrigin.CACHE, cold.mode.prefsStamp?.origin)
            assertEquals(0.6, cold.mode.prefs?.safetyK)
            assertEquals("Plan · Careful", cold.mode.label)
            assertTrue(cold.mode.mayControl)
            assertFalse(cold.mode.canControl)
            // The box saying the same again only confirms it.
            cold.safetyK = 0.6
            cold.mode.activate()
            cold.stream()
            cold.run(100.0)
            assertTrue(cold.mode.canControl)
            assertEquals(StampOrigin.RELAY, cold.mode.prefsStamp?.origin)
            assertEquals("Plan · Careful", cold.mode.label)
        }
    }

    /** A home file with no style: none until the box is asked, and the box's answer that it gave none. */
    @Test
    fun aBoxWithNoStyleSaysSo() = runTest {
        val home = ModeHome(this)
        home.box.inner.api = { _, _, _ -> 404 to "{}" }
        home.stream()
        assertNull(home.mode.shownStyle)
        val load = task { home.mode.loadPrefs() }
        home.run(100.0)
        assertTrue(runCatching { load.value }.isFailure)
        assertTrue(home.mode.prefsMissing)
    }

    @Test
    fun theModesTheBoxOffers() = runTest {
        val home = ModeHome(this)
        home.stream()
        val mode = home.mode
        assertEquals(DEMO_MODES, mode.modes)
        assertEquals(listOf("idle", "self_consumption", "peak_shaving", "charge"), mode.manualModes.map { it.key })
        assertEquals("planner_passive_arbitrage", ModeModel.planFallback)
        assertEquals(DEMO_MODES[2], mode.info("idle"))
        assertNull(mode.info(null))
    }

    /** An older box may run a mode Core has since removed: the app uses the box's own words for it and never offers it. */
    @Test
    fun anOlderBoxMayRunAModeThisAppDoesNotKnow() = runTest {
        val home = ModeHome(this)
        home.modeIndex = OLDER_MODES.indexOfFirst { it.key == "planner_self" }
        home.stream(OLDER_MODES)
        assertEquals("planner_self", home.mode.actual)
        assertEquals("Planner (self)", ModeWords.name(home.mode.info(home.mode.actual)))
        assertTrue(ModeWords.isPlan(home.mode.actual))
        assertEquals(DEMO_MODES, home.mode.modes)
    }

    @Test
    fun theBoxsAnswersInWords() {
        AppWords.withLanguage(Language.EN) {
            fun refused(state: String, code: String?) = ModeModel.refusal(
                energy.ftw.wire.protocol.CmdResult("c", energy.ftw.wire.protocol.CmdResult.State.of(state)!!, errorCode = code),
            )
            assertEquals("That took too long to reach your box. Try again.", refused("expired", null))
            assertEquals("Only the home's owner can change how it runs.", refused("rejected", "E_SCOPE_DENIED"))
            assertEquals("Your box is starting. Give it a minute.", refused("rejected", "E_BOOTING"))
            assertEquals("Your box did not change the mode. Nothing else changed.", refused("rejected", "E_ODD"))
        }
        AppWords.withLanguage(Language.SV) {
            // The mode's own words, not the app's: they differ for this one.
            assertEquals(
                "Boxen kan inte det här än. Den kan behöva en uppdatering.",
                ModeModel.refusal(energy.ftw.wire.protocol.CmdResult("c", energy.ftw.wire.protocol.CmdResult.State.REJECTED, errorCode = "E_UNKNOWN_OP")),
            )
        }
    }

    @Test
    fun prefsReadAsTheBoxSendsThem() {
        val wire = energy.ftw.shared.parseJson("""{"mapped_k":5,"battery_export":"maybe","mapped_mode":"idle"}""".encodeToByteArray())
        assertEquals(ModeModel.Prefs(2.0, "unknown", ModeModel.planFallback), ModeModel.prefs(wire))
        assertEquals(ModeModel.Prefs(0.3, "unknown", ModeModel.planFallback), ModeModel.prefs(null))
    }
}

/**
 * New on Android: ControlCheck against the real site model and a scripted
 * box, beside the iPhone's `aBatteryThatDoesNotFollowIsAskedForAndShown`
 * and `theDemoBoxAnswersWithControlRows`, which run the demo box.
 */
class ControlCheckSiteTests {
    private val following =
        """{"driver":"bat","kind":"battery","mode":"planner_arbitrage","status":"following","reason":"power_observed","severity":"info"}"""
    private val wrong =
        """{"driver":"bat","kind":"battery","mode":"planner_arbitrage","status":"not_following","reason":"power_wrong_direction","severity":"warning"}"""
    private val waiting =
        """{"driver":"bat","kind":"battery","mode":"planner_arbitrage","status":"waiting","reason":"waiting_response","severity":"info"}"""

    private fun status(vararg rows: String) = """{"control_feedback":[${rows.joinToString(",")}]}"""

    @Test
    fun aBatteryThatDoesNotFollowIsAskedForAndShown() = runTest {
        val home = ModeHome(this)
        val check = ControlCheck(home.site, backgroundScope)
        home.status = status(wrong)
        home.stream()
        check.activate()
        home.run(1_500.0)
        assertEquals(listOf("power_wrong_direction"), check.attention.map { it.reason })
        val control = StatusLine.control(home.site, home.mode, check.attention)
        assertTrue(control is StatusLine.Control.Attention && control.rows.size == 1)
        fun reads() = home.asks.count { it == "GET /api/status" }
        assertEquals(1, reads())
        // A steady home asks nothing more, however long the bar is on screen.
        home.run(30_000.0, step = 250.0)
        assertEquals(1, reads())
        check.deactivate()
        // Nobody looks: the answer no longer speaks for now.
        assertTrue(check.attention.isEmpty())
        home.status = status(following)
        home.run(61_000.0, step = 500.0)
        check.activate()
        home.run(1_500.0)
        assertEquals(2, reads())
        assertTrue(check.attention.isEmpty())
        assertEquals(StatusLine.Control.Ftw, StatusLine.control(home.site, home.mode, check.attention))
        check.deactivate()
    }

    @Test
    fun theStreamsFactsAndMovedPowerAskAgain() = runTest {
        val home = ModeHome(this)
        val check = ControlCheck(home.site, backgroundScope)
        home.status = status(following)
        home.watts = mapOf(FID.GRID_W to 500, FID.BATTERY_W to 2_000)
        home.stream()
        check.activate()
        home.run(1_000.0)
        fun reads() = home.asks.count { it == "GET /api/status" }
        assertEquals(1, reads())
        // A small move, or a large one inside 15 s, asks nothing.
        home.watts = mapOf(FID.GRID_W to 500, FID.BATTERY_W to 2_300)
        home.frame()
        home.watts = mapOf(FID.GRID_W to 500, FID.BATTERY_W to -800)
        home.frame()
        assertEquals(1, reads())
        home.run(15_000.0, step = 500.0)
        home.frame()
        assertEquals(2, reads())
        // A device going quiet is a new fact.
        val key = check.key
        home.sources = mapOf("p1meter" to "live", "inv" to "down")
        home.frame()
        assertTrue(check.key != key)
        assertEquals(3, reads())
        check.deactivate()
    }

    @Test
    fun aDeviceStillWaitingIsAskedOnceMore() = runTest {
        val home = ModeHome(this)
        val check = ControlCheck(home.site, backgroundScope)
        home.status = status(waiting)
        home.stream()
        check.activate()
        home.run(1_000.0)
        fun reads() = home.asks.count { it == "GET /api/status" }
        assertEquals(1, reads())
        home.status = status(following)
        home.run(ControlCheck.RESPONDS_MS + 1_000, step = 500.0)
        assertEquals(2, reads())
        home.run(30_000.0, step = 500.0)
        assertEquals(2, reads())
        check.deactivate()
    }

    /**
     * New on Android: the answer is named by the quarter and the plan's
     * revision too. A new quarter asks again on the site's minute tick, a
     * new plan asks again, and the same plan again asks nothing.
     */
    @Test
    fun aNewQuarterOrANewPlanAsksAgain() = runTest {
        val home = ModeHome(this)
        val check = ControlCheck(home.site, backgroundScope)
        home.status = status(following)
        home.stream()
        check.activate()
        home.run(1_000.0)
        fun reads() = home.asks.count { it == "GET /api/status" }
        assertEquals(1, reads())
        // A steady box up to a second before 10:15: the same quarter.
        val quarter = 1_791_799_200_000.0 + 900_000
        while (home.scheduler.nowMs < quarter - 11_000) {
            home.frame()
            home.run(10_000.0, step = 1_000.0)
        }
        home.run(quarter - 1_000 - home.scheduler.nowMs, step = 500.0)
        assertEquals(1, reads())
        home.run(2_000.0, step = 500.0)
        assertEquals(2, reads())

        fun plan(rev: Int) = Plan(rev = rev.toULong(), uptimeMs = home.uptime.toDouble(), slots = emptyList(), stale = false, ceilingW = null)
        home.box.inner.say("plan", plan(1).wire)
        home.run(100.0)
        assertEquals(3, reads())
        home.box.inner.say("plan", plan(1).wire)
        home.run(100.0)
        assertEquals(3, reads())
        home.box.inner.say("plan", plan(2).wire)
        home.run(100.0)
        assertEquals(4, reads())
        check.deactivate()
    }

    /**
     * New on Android: the answer stands a minute for someone who looks
     * again (LiveAsk's time to live). Back from a drop 59 s after the
     * answer, nothing is asked; back at 60 s, it is asked again.
     */
    @Test
    fun anAnswerStandsAMinuteAndNoLonger() = runTest {
        val home = ModeHome(this)
        val check = ControlCheck(home.site, backgroundScope)
        home.status = status(following)
        home.stream()
        check.activate()
        home.run(100.0)
        fun reads() = home.asks.count { it == "GET /api/status" }
        assertEquals(1, reads())
        val answeredAt = assertNotNull(check.readAtMs)

        home.box.inner.drop()
        home.run(answeredAt + 59_000 - home.scheduler.nowMs, step = 500.0)
        home.stream()
        home.run(100.0)
        assertTrue(home.site.session.phase == SessionPhase.STREAMING)
        assertEquals(1, reads())

        home.box.inner.drop()
        home.run(answeredAt + 60_000 - home.scheduler.nowMs, step = 100.0)
        home.stream()
        home.run(100.0)
        assertEquals(2, reads())
        check.deactivate()
    }

    @Test
    fun theSheetsReadSaysWhatWentWrong() = runTest {
        val home = ModeHome(this)
        val check = ControlCheck(home.site, backgroundScope)
        home.status = null
        home.stream()
        assertTrue(check.canRead)
        val read = task { check.read() }
        home.run(100.0)
        read.value
        assertEquals(SiteModel.statusHelp(404, null), check.problem)
        assertFalse(check.live)
        home.status = """{"control_feedback":[$following],"plan_now":{"status":"off_plan","why":"manual","battery_w":-1500,"planned_battery_w":2000}}"""
        val again = task { check.read() }
        home.run(100.0)
        again.value
        assertNull(check.problem)
        assertTrue(check.live)
        assertEquals(1, check.rows.size)
        assertEquals(true, check.planNow?.isOffPlan)
        assertNotNull(check.planWords)
    }
}

/**
 * New on Android: SourcesModel against the real site model and a scripted
 * box, as NodeTests.swift's SourcesTests run it against the demo box.
 */
class SourcesSiteTests {
    private val twoInverters = """{"drivers":{
      "sungrow":{"status":"ok","pv_w":-2400,"bat_w":-900,"bat_soc":0.62},
      "fronius":{"status":"ok","pv_w":-1500}}}"""

    @Test
    fun theSplitIsReadWhenAViewOpensAndNotOnATimer() = runTest {
        val home = ModeHome(this)
        val sources = SourcesModel(home.site, backgroundScope)
        home.status = twoInverters
        home.watts = mapOf(FID.GRID_W to 500, FID.PV_W to -3_900)
        home.stream()
        sources.activate(EnergyNode.SOLAR)
        home.run(1_000.0)
        assertEquals(listOf("fronius", "sungrow"), sources.split(EnergyNode.SOLAR)?.map { it.name })
        // One battery is no split worth showing.
        assertNull(sources.split(EnergyNode.BATTERY))
        fun reads() = home.asks.count { it == "GET /api/status" }
        assertEquals(1, reads())
        // A steady total asks nothing more, however long the view is open.
        repeat(30) { home.frame() }
        home.run(30_000.0, step = 250.0)
        assertEquals(1, reads())
        // A total that moved enough asks again.
        home.watts = mapOf(FID.GRID_W to 500, FID.PV_W to -2_000)
        home.frame()
        assertEquals(2, reads())
        sources.deactivate(EnergyNode.SOLAR)
        home.watts = mapOf(FID.GRID_W to 500, FID.PV_W to -4_000)
        home.run(31_000.0, step = 500.0)
        home.frame()
        assertEquals(2, reads())
    }

    @Test
    fun aViewOpenedBeforeTheStreamReadsOnceItFlows() = runTest {
        val home = ModeHome(this)
        val sources = SourcesModel(home.site, backgroundScope)
        home.status = twoInverters
        sources.activate(EnergyNode.SOLAR)
        assertNull(sources.readAtMs)
        home.stream()
        home.run(2_000.0)
        assertEquals(2, sources.split(EnergyNode.SOLAR)?.size)
    }

    @Test
    fun aDevicesFreshnessComesFromTheStream() = runTest {
        val home = ModeHome(this)
        home.sources = mapOf("p1meter" to "live", "inv" to "down")
        home.stream()
        val meter = home.site.deviceFreshness("p1meter")
        assertEquals(SourceState.LIVE, meter.srcState)
        assertEquals(CarrierKind.RELAY, meter.carrier)
        assertEquals(200.0, meter.ageMs)
        assertEquals(SourceState.DOWN, home.site.deviceFreshness("inv").srcState)
        val unknown = home.site.deviceFreshness("gone")
        assertEquals(SourceState.NEVER, unknown.srcState)
        assertNull(unknown.ageMs)
        assertEquals("gone", unknown.sourceName)
        // A quiet stream is not live however healthy the device looked.
        home.run(4_000.0, step = 500.0)
        assertEquals(SourceState.LAGGING, home.site.deviceFreshness("p1meter").srcState)
    }
}
