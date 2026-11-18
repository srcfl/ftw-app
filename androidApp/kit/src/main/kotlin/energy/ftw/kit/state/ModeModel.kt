package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.EVText.Outcome.Mark
import energy.ftw.kit.format.EVText.Outcome.Tone
import energy.ftw.kit.protocol.CommandError
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.rounded
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.double
import energy.ftw.kit.support.string
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SessionPhase
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.ModeInfo
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import energy.ftw.wire.support.string as jsonString

/**
 * How the home is run, and changing it. The box reports its mode on lane 0
 * (field 1, an index into the catalogue it sent at hello), so the mode on
 * screen needs no request. The planning style and whether the battery may
 * sell are the household's planner preferences, read once with
 * `GET /api/planner/prefs`.
 *
 * A change is a command (`site.mode.set` or `planner.prefs.set`), followed
 * from tap to outcome. The screen shows the choice while it is on its way,
 * and what the box reports once it has answered: a refusal snaps back, and
 * a change the box never confirmed shows the box's mode with a warning,
 * because nothing here overrides what the box said.
 *
 * Confined to the models' thread. [scope] is the owner's, for the reads
 * [LiveAsk] makes and for each change, which runs to its end there.
 */
public class ModeModel(private val site: SiteModel, private val scope: CoroutineScope) {
    /**
     * The household's planning styles, as Core's web/plan-prefs.js names
     * them: how much margin the planner leaves against the forecast.
     */
    public data class Style(
        val key: String,
        val name: String,
        val k: Double,
        val help: String,
        /** The help in one line, under the style scale's thumb. */
        val brief: String,
    ) {
        public val id: String get() = key
    }

    /** The planner preferences as the box answered them. */
    public data class Prefs(
        val safetyK: Double,
        /** "allowed", "not_allowed" or "unknown". */
        val batteryExport: String,
        /** The planner mode the box maps these onto. */
        val mappedMode: String,
    ) {
        /** The JSON Swift's `Codable` writes. */
        internal val json: JsonElement
            get() = buildJsonObject {
                put("safetyK", safetyK)
                put("batteryExport", batteryExport)
                put("mappedMode", mappedMode)
            }

        internal companion object {
            /** As JSONDecoder reads it; throws [JsonShape] for anything it would refuse. */
            fun decode(e: JsonElement): Prefs {
                val m = e as? JsonObject ?: throw JsonShape("the prefs are not an object")
                return Prefs(m.double("safetyK"), m.string("batteryExport"), m.string("mappedMode"))
            }
        }
    }

    public sealed interface Ask {
        public data class Mode(val mode: String) : Ask

        public data class Style(val k: Double) : Ask

        public data class Export(val on: Boolean) : Ask
    }

    /** One change, followed: sent, received (`cmd.ack`), and what the box did. */
    public data class Change(
        val ask: Ask,
        /** Held until the session streams, so nothing is sent into a gap. */
        val waiting: Boolean = false,
        val acked: Boolean = false,
        val result: Result? = null,
        /**
         * The box's last report when the result came: an applied change
         * stands until the box reports again, so the screen does not flick
         * back to the old value in between.
         */
        internal val reportAtResult: Double? = null,
        /** When the box answered, by the phone clock. */
        val settledAtMs: Double? = null,
    ) {
        /** What the box did with the change. */
        public sealed interface Result {
            public data object Applied : Result

            /** Something else changed it first. */
            public data object Superseded : Result

            /** Taken, never confirmed. Not a failure and not a success. */
            public data object Unconfirmed : Result

            /** Refused, or never arrived. The reason is ready to show. */
            public data class Refused(val reason: String) : Result
        }

        public val settled: Boolean get() = result != null
    }

    public var change: Change? by mutableStateOf(null)
        private set

    /**
     * The planner preferences on screen: the box's answer, or what an
     * earlier launch kept until the box answers. The same again changes
     * nothing.
     */
    public var prefsStamp: Stamped<Prefs>? by mutableStateOf(site.kept?.prefs?.cached)
        private set

    public val prefs: Prefs? get() = prefsStamp?.value

    /**
     * When the prefs were last read, so an applied style or sale stands
     * until the box has been asked again.
     */
    private var prefsReadAtMs: Double? = null

    /**
     * The box was asked for its planning style and gave none: a box that
     * has no styles, or one that did not answer.
     */
    public var prefsMissing: Boolean by mutableStateOf(false)
        private set

    /** Runs after the box applied a change, so the plan can be read again. */
    public var applied: (() -> Unit)? = null

    /** Runs as a change leaves for the box, before any answer. */
    public var willSend: (() -> Unit)? = null
    private var clearing: Cancellable? = null
    private var ask: LiveAsk? = null
    private var active = 0
    private var want = 0

    init {
        // Swift's closure holds the model weakly; here the site holds it
        // for as long as the site lives, which is as long as the model does.
        site.keep { it.copy(prefs = prefsStamp) }
    }

    public fun activate() {
        active += 1
        if (ask == null) {
            ask = LiveAsk(
                site,
                scope,
                ReadOrder.PREFS,
                ttlMs = PREFS_STAND_MS,
                want = {
                    if (active > 0 && site.hasPassthrough) "prefs $want" else null
                },
                ask = { loadPrefs() },
            )
        }
        ask?.evaluate()
    }

    public fun deactivate() {
        active = max(0, active - 1)
        ask?.evaluate()
    }

    internal suspend fun loadPrefs() {
        val wire: JsonElement?
        try {
            wire = site.callBox(ApiMethod.GET, "/api/planner/prefs")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (prefsStamp == null) prefsMissing = true
            throw e
        }
        prefsMissing = false
        val next = Stamped(prefs(wire), asOfMs = site.scheduler.nowMs, origin = StampOrigin.RELAY)
        Stamped.taking(next, over = prefsStamp)?.let { prefsStamp = it }
        prefsReadAtMs = site.scheduler.nowMs
    }

    // What the screen shows

    /**
     * Every mode the box offers, in its order. Hidden ones are valid over
     * the API but never choices.
     */
    public val modes: List<ModeInfo> get() = site.session.modes.filter { it.tier != "hidden" }

    /** The manual fallbacks: every mode the planner does not drive. */
    public val manualModes: List<ModeInfo> get() = modes.filter { !ModeWords.isPlan(it.key) }

    /** The mode the box reports, which is the only one that counts. */
    public val actual: String?
        get() {
            val i = site.session.fields[Contract.FID.MODE]?.toInt() ?: return null
            val modes = site.session.modes
            if (i < 0 || i >= modes.size) return null
            return modes[i].key
        }

    /** The choice while it is on its way, else what the box reports. */
    public val shown: String?
        get() {
            val change = change
            if (change != null && standing(change)) (change.ask as? Ask.Mode)?.let { return it.mode }
            return actual
        }

    public val shownStyle: Style?
        get() {
            val change = change
            if (change != null && standing(change)) (change.ask as? Ask.Style)?.let { return style(it.k) }
            return prefs?.let { style(it.safetyK) }
        }

    public val shownExport: Boolean?
        get() {
            val change = change
            if (change != null && standing(change)) (change.ask as? Ask.Export)?.let { return it.on }
            val e = prefs?.batteryExport ?: return null
            if (e == "unknown") return null
            return e == "allowed"
        }

    /**
     * A choice stands while it is on its way, and once applied until the
     * box reports again. Any other answer leaves what the box reports.
     */
    private fun standing(change: Change): Boolean = when (change.result) {
        null -> true
        Change.Result.Applied -> {
            if (change.ask is Ask.Mode) site.lastFrameAtMs == change.reportAtResult else prefsReadAtMs == change.reportAtResult
        }
        else -> false
    }

    /** The mode asked for while it is on its way, for the row that waits. */
    public val pending: String?
        get() {
            val change = change ?: return null
            if (change.result != null) return null
            return (change.ask as? Ask.Mode)?.mode
        }

    /**
     * A change the box took and never confirmed, while what it reports
     * still differs: "Asked for Idle. Your box has not confirmed it."
     */
    public val doubt: String?
        get() {
            val change = change ?: return null
            if (change.result != Change.Result.Unconfirmed) return null
            val name = when (val ask = change.ask) {
                is Ask.Mode -> {
                    if (actual == ask.mode) return null
                    ModeWords.name(info(ask.mode))
                }
                is Ask.Style -> {
                    val style = style(ask.k)
                    if (shownStyle == style) return null
                    NodeWords.text(style.name)
                }
                is Ask.Export -> {
                    if (shownExport == ask.on) return null
                    NodeWords.text(if (ask.on) "selling to the grid" else "not selling to the grid")
                }
            }
            return NodeWords.format("Asked for %@. Your box has not confirmed it.", name)
        }

    /**
     * Whether a change can go now: commands travel only on a streaming
     * session.
     */
    public val connected: Boolean
        get() = site.session.phase == SessionPhase.STREAMING && site.carrier != CarrierKind.CACHE

    public fun info(key: String?): ModeInfo? = key?.let { k -> site.session.modes.firstOrNull { it.key == k } }

    /** The label on Plan's mode row: "Plan · Balanced", or a manual mode's name. */
    public val label: String?
        get() {
            val key = shown ?: return null
            val style = shownStyle
            if (ModeWords.isPlan(key) && style != null) {
                return "${NodeWords.text("Plan")} · ${NodeWords.text(style.name)}"
            }
            return ModeWords.name(info(key))
        }

    /**
     * Both must hold: the box offers dispatch, and this phone's grant
     * carries the scope the box checks. A control a viewer would be refused
     * is not drawn at all. From caps kept at an earlier launch this draws
     * the control in its place; [canControl] says whether it works yet.
     */
    public val mayControl: Boolean
        get() = Contract.CAP_PLAN_DISPATCH in site.session.caps && Contract.SCOPE_MODE_WRITE in site.session.scopes

    /**
     * A control works only once the box has spoken in this session: caps
     * kept from an earlier launch never send a command.
     */
    public val canControl: Boolean get() = site.heardFromBox && mayControl

    public val sending: Boolean get() = change?.let { !it.settled } ?: false

    // Changing it

    /** Run a mode. The tap shows at once; the box decides. */
    public suspend fun set(mode: String, cmdId: String? = null) {
        if (mode == shown) return
        send(Ask.Mode(mode), Contract.OP_SET_MODE, listOf("mode" to Cbor.Text(mode)), cmdId)
    }

    /** Back from a manual mode to the plan the household chose. */
    public suspend fun usePlan() {
        set(prefs?.mappedMode ?: planFallback)
    }

    public suspend fun setStyle(style: Style) {
        if (style == shownStyle) return
        send(Ask.Style(style.k), Contract.OP_PLANNER_PREFS_SET, listOf("safety_k" to Cbor.number(style.k)))
    }

    public suspend fun setExport(allowed: Boolean) {
        if (allowed == shownExport) return
        send(Ask.Export(allowed), Contract.OP_PLANNER_PREFS_SET, listOf("battery_export" to Cbor.Text(if (allowed) "allowed" else "not_allowed")))
    }

    /**
     * The change runs to its end in the owner's scope: on iPhone it waits
     * on continuations a cancel never reaches, so a sheet that closes
     * before the box answers still leaves the change settled, and the next
     * tap goes.
     */
    private suspend fun send(ask: Ask, op: String, args: List<Pair<String, Cbor>>, cmdId: String? = null): Unit = scope.runToEnd send@{
        if (sending) return@send
        clearing?.cancel()
        change = Change(ask)
        willSend?.invoke()
        if (!connected) {
            change = change?.copy(waiting = true)
            val up = stream(within = STREAM_WAIT_MS)
            if (change?.ask != ask) return@send
            change = change?.copy(waiting = false)
            if (!up) {
                change = change?.copy(result = Change.Result.Refused(NodeWords.text("Not connected to your box right now. Try again when the connection is back.")))
                return@send
            }
        }
        val result: Change.Result = try {
            val r = site.core.command(op, args, onAck = {
                if (change?.ask == ask) change = change?.copy(acked = true)
            }, cmdId = cmdId)
            val taken = when (r.state) {
                CmdResult.State.APPLIED -> Change.Result.Applied
                CmdResult.State.SUPERSEDED -> Change.Result.Superseded
                CmdResult.State.UNCONFIRMED -> Change.Result.Unconfirmed
                CmdResult.State.REJECTED, CmdResult.State.EXPIRED -> Change.Result.Refused(refusal(r))
            }
            change = change?.copy(acked = true)
            taken
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Change.Result.Refused(failure(e))
        }
        if (change?.ask != ask) return@send
        val report = if (ask is Ask.Mode) site.lastFrameAtMs else prefsReadAtMs
        change = change?.copy(reportAtResult = report, result = result, settledAtMs = site.scheduler.nowMs)
        // The prefs move the mode too, so both are read again, after any
        // answer the box gave: what it holds now is what shows.
        if (ask !is Ask.Mode) {
            want += 1
            this.ask?.evaluate()
        }
        if (result != Change.Result.Applied) return@send
        applied?.invoke()
        clearing = site.scheduler.after(DONE_SHOWN_MS) {
            if (change?.ask != ask || change?.result != Change.Result.Applied) return@after
            change = null
        }
    }

    /** The receipt as the car view draws one: three marks and a sentence. */
    public val outcome: EVText.Outcome?
        get() {
            val change = change ?: return null
            return when (val result = change.result) {
                null -> if (change.waiting) {
                    EVText.Outcome(Mark.ACTIVE, Mark.WAITING, Mark.WAITING, NodeWords.text("Waiting for the connection…"), Tone.WORKING)
                } else {
                    EVText.Outcome(
                        sent = Mark.DONE,
                        received = if (change.acked) Mark.DONE else Mark.ACTIVE,
                        done = if (change.acked) Mark.ACTIVE else Mark.WAITING,
                        text = working(change),
                        tone = Tone.WORKING,
                    )
                }
                Change.Result.Applied -> EVText.Outcome(Mark.DONE, Mark.DONE, Mark.DONE, done(change.ask), Tone.DONE)
                Change.Result.Superseded -> EVText.Outcome(
                    Mark.DONE, Mark.DONE, Mark.FAILED,
                    NodeWords.text("Something else changed the mode first. Have a look and try again."), Tone.WARNING,
                )
                // The box shows what was asked after all.
                Change.Result.Unconfirmed -> if (doubt == null) {
                    EVText.Outcome(Mark.DONE, Mark.DONE, Mark.DONE, done(change.ask), Tone.DONE)
                } else {
                    EVText.Outcome(Mark.DONE, Mark.DONE, Mark.WAITING, NodeWords.text("Your box took it but has not confirmed it yet."), Tone.WARNING)
                }
                is Change.Result.Refused -> EVText.Outcome(
                    Mark.DONE, if (change.acked) Mark.DONE else Mark.FAILED, Mark.FAILED, result.reason, Tone.FAILED,
                )
            }
        }

    private fun working(change: Change): String {
        val ask = change.ask
        if (ask is Ask.Mode) {
            val name = ModeWords.name(info(ask.mode))
            return if (change.acked) NodeWords.format("Your box has it. Switching to %@…", name) else NodeWords.format("Sending %@ to your box…", name)
        }
        return if (change.acked) NodeWords.text("Your box has it. Planning again…") else NodeWords.text("Sending to your box…")
    }

    private fun done(ask: Ask): String = when (ask) {
        is Ask.Mode -> NodeWords.format("Your box now runs %@.", ModeWords.name(info(ask.mode)))
        is Ask.Style -> NodeWords.format("The planning style is now %@.", NodeWords.text(style(ask.k).name))
        is Ask.Export -> NodeWords.text(if (ask.on) "The battery may now sell when it pays." else "The battery no longer sells to the grid.")
    }

    /** True once the session streams, false if it has not within [within] ms. */
    private suspend fun stream(within: Double): Boolean {
        if (connected) return true
        val wait = ModeStreamWait()
        try {
            return suspendCancellableCoroutine { cont ->
                wait.continuation = cont
                wait.token = site.observe { if (connected) wait.settle(true) }
                wait.timer = site.scheduler.after(within) { wait.settle(false) }
            }
        } finally {
            wait.timer?.cancel()
            wait.token?.let { site.unobserve(it) }
        }
    }

    public companion object {
        public val styles: List<Style> = listOf(
            Style(
                "very_careful", "Very careful", 1.0,
                "Plans for a poor day: much less sun and more use than forecast. Keeps the most in the battery.", "Plans for a poor day.",
            ),
            Style("careful", "Careful", 0.6, "Plans for less sun and more use than forecast.", "Plans for less sun."),
            Style(
                "balanced", "Balanced", 0.3,
                "Plans for a little less sun and a little more use than forecast. A good start for most homes.", "Plans with a little margin.",
            ),
            Style("bold", "Bold", 0.15, "Plans close to the forecast.", "Plans close to the forecast."),
            Style(
                "very_bold", "Very bold", 0.0,
                "Plans on the forecast as it is. Earns the most when it is right and costs more when it is wrong.", "Plans on the forecast as it is.",
            ),
        )

        /**
         * The stop nearest a place along the scale, 0 at very careful and 1
         * at very bold.
         */
        public fun stop(fraction: Double): Int {
            if (!fraction.isFinite()) return 2
            return min(styles.size - 1, max(0, (fraction * (styles.size - 1)).rounded().toInt()))
        }

        /** Where a stop sits along the scale, 0 to 1. */
        public fun fraction(stop: Int): Double = min(styles.size - 1, max(0, stop)).toDouble() / (styles.size - 1)

        /** The style nearest a margin, the way the box page picks one. */
        public fun style(k: Double): Style = styles.minByOrNull { abs(it.k - k) } ?: styles[2]

        /**
         * What "Use the plan" asks for when the box has not said: the
         * registry's first primary planner mode, never a name written here.
         */
        public val planFallback: String =
            Contract.MODES.firstOrNull { it.tier == "primary" && it.key.startsWith("planner_") }?.key ?: Contract.MODES[0].key

        /** How long a confirmed change keeps its receipt on screen. */
        internal const val DONE_SHOWN_MS: Double = 8_000.0

        /**
         * How long the box's preferences stand when someone starts looking
         * again. They change on the box's page or another phone, never often.
         */
        internal const val PREFS_STAND_MS: Double = 15 * 60_000.0

        /** How long a tap waits for the stream before it gives up. */
        internal const val STREAM_WAIT_MS: Double = 3_000.0

        internal fun prefs(wire: JsonElement?): Prefs {
            val k = wire?.get("safety_k")?.number ?: wire?.get("mapped_k")?.number ?: styles[2].k
            val export = wire?.get("battery_export")?.jsonString?.takeIf { it in listOf("allowed", "not_allowed", "unknown") } ?: "unknown"
            val mapped = wire?.get("mapped_mode")?.jsonString?.takeIf { it.startsWith("planner_") } ?: planFallback
            return Prefs(safetyK = min(2.0, max(0.0, if (k.isFinite()) k else 0.3)), batteryExport = export, mappedMode = mapped)
        }

        internal fun refusal(r: CmdResult): String {
            if (r.state == CmdResult.State.EXPIRED) return NodeWords.text("That took too long to reach your box. Try again.")
            return when (r.errorCode) {
                "E_PRECONDITION", "E_CONFLICT" -> NodeWords.text("Something changed at home while this was sending. Try again.")
                "E_SCOPE_DENIED", "E_GRANT_REVOKED" -> NodeWords.text("Only the home's owner can change how it runs.")
                "E_CMD_EXPIRED" -> NodeWords.text("That took too long to reach your box. Try again.")
                "E_BOOTING" -> NodeWords.text("Your box is starting. Give it a minute.")
                "E_UNKNOWN_OP" -> NodeWords.text("Your box cannot do this yet. It may need an update.")
                else -> NodeWords.text("Your box did not change the mode. Nothing else changed.")
            }
        }

        internal fun failure(error: Throwable): String {
            if (error is CommandError && error.code == "E_NO_ACK") return NodeWords.text("That did not reach your box. Try again.")
            if (error is SessionError) return NodeWords.text("Not connected to your box right now. Try again when the connection is back.")
            return NodeWords.text("That did not go through. Try again.")
        }
    }
}

/** One wait for the stream, settled once. */
private class ModeStreamWait {
    var continuation: CancellableContinuation<Boolean>? = null
    var token: Int? = null
    var timer: Cancellable? = null

    fun settle(up: Boolean) {
        val cont = continuation ?: return
        continuation = null
        timer?.cancel()
        cont.resume(up)
    }
}
