package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ControlFeedback
import energy.ftw.kit.format.ControlRow
import energy.ftw.shared.Freshness
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import java.time.ZoneId

/**
 * The mono line under Now's title: whether what is on screen is now, and
 * who controls the home. `● LIVE · FTW IN CONTROL`, `○ AS OF 14:05 · FTW IN
 * CONTROL`, `● LIVE · ▲ PAUSED · METER STALE`, `● LIVE · ▲ BATTERY · NOT
 * FOLLOWING`.
 *
 * It never counts seconds. Live is a lit dot; anything else is a hollow
 * ring and the clock time of the oldest reading on screen, which holds
 * still. A mode change takes the second half of the line until the box has
 * answered, in the receipt log's words, then the line returns. Each part is
 * its own words, so a screen can keep the parts that stay and fade in only
 * the new one.
 */
public data class StatusLine(
    val dot: Dot,
    val parts: List<Part>,
    val opens: Opens,
) {
    /** The dot before the line. */
    public enum class Dot { LIT, HOLLOW }

    /** A part's colour meaning. */
    public enum class Tone { INK, LIVE, ALARM }

    /** One part of the line. */
    public data class Part(
        val text: String,
        val tone: Tone,
        /** What stands between this part and the one before it: a dot, or a space between the steps of a receipt. */
        val joiner: String = " · ",
        /** A part the line may leave out when the bar has no room: the hollow dot and the clock time still say it (NOT LIVE). */
        val spare: Boolean = false,
    )

    /** Where a tap on the line leads. */
    public enum class Opens {
        /** The control sheet: the box's own answer to "Are we in control?". */
        CONTROL,

        /** The box is out of reach: the same sheet, with what to do. */
        HELP,
    }

    /** The same line without its spare parts, for a bar too narrow for the whole line; null when it has none. */
    public val shorter: StatusLine?
        get() = if (parts.none { it.spare }) null else StatusLine(dot, parts.filter { !it.spare }, opens)

    /** The line as one string, for TalkBack and a test. */
    public val text: String
        get() = parts.mapIndexed { i, p -> (if (i == 0) "" else p.joiner) + p.text }.joinToString("") +
            if (opens == Opens.HELP) " ›" else ""

    // The facts it is made from

    /** How the readings reach this phone, as one word. */
    public sealed interface Reach {
        public data object Live : Reach

        /**
         * Connected, and what is on screen is not live: a quiet stream, a
         * device that stopped, or a cache the box has not replaced yet.
         */
        public data object Settled : Reach

        public data object Connecting : Reach

        /**
         * Connected, and the box has not read one of its devices yet: what
         * is on screen is nothing old, it is nothing at all.
         */
        public data object NoReading : Reach

        public data object CantReach : Reach

        /** The phone itself has no network. */
        public data object Offline : Reach

        /** The relay serves as many phones as it can for this home. */
        public data object Busy : Reach

        /** The box is starting, [pct] of the way when it says. */
        public data class Starting(val pct: Int?) : Reach

        public data object Ended : Reach

        public data object Demo : Reach

        /** The demo's simulated stream has gone quiet. */
        public data object DemoQuiet : Reach
    }

    /** Who runs the home, as the stream says it. */
    public sealed interface Control {
        public data object Ftw : Control

        /** A manual mode: FTW does not plan meanwhile. */
        public data object You : Control

        /** The box is set to measure only: nobody steers the equipment. */
        public data object Measuring : Control

        /** The box stopped dispatch because the site meter went quiet. */
        public data object Paused : Control

        /** Devices the box reads stopped reporting. */
        public data class Quiet(val count: Int) : Control

        /**
         * The box's own answer: devices that need a look, as Core's warnings
         * and alarms (a battery that does not do what FTW asked).
         */
        public data class Attention(val rows: List<ControlRow>) : Control

        /** Nothing known yet. */
        public data object Unknown : Control
    }

    /** How far the box has confirmed a mode change. */
    public enum class Receipt { WAITING, SENT, ACCEPTED, CONFIRMED, UNCONFIRMED, REFUSED }

    /** Everything the line says, as plain facts. */
    public data class Facts(
        val reach: Reach,
        val control: Control = Control.Unknown,
        val receipt: Receipt? = null,
        /** The oldest reading on screen, by the phone clock. Null while live or before anything was read. */
        val asOfMs: Double? = null,
        val zone: ZoneId = ZoneId.systemDefault(),
    )

    public companion object {
        /** How long an answer from the box holds the line before the line returns. */
        public const val RECEIPT_SHOWN_MS: Double = 4_000.0

        /** The line for [f]. */
        public fun make(f: Facts): StatusLine {
            val parts = mutableListOf<Part>()
            var dot = Dot.HOLLOW
            var opens = Opens.CONTROL
            val asOf = f.asOfMs?.let { ink(NodeWords.format("AS OF %@", AppWords.clock(it, f.zone))) }
            // An old reading's time alone reads as now when it is a minute
            // old: where the rest of the line does not say what is wrong, it
            // says NOT LIVE first.
            val alarmed = f.control is Control.Paused || f.control is Control.Quiet || f.control is Control.Attention
            val notLive = if (f.asOfMs == null || alarmed) null else Part(NodeWords.text("NOT LIVE"), Tone.INK, spare = true)
            // Whether the second half says who controls the home: only when
            // the first half is about the readings, not about reaching the box.
            var says = true
            when (val reach = f.reach) {
                Reach.Live -> {
                    dot = Dot.LIT
                    parts += ink(NodeWords.text("LIVE"))
                }
                Reach.Demo -> {
                    dot = Dot.LIT
                    parts += ink(NodeWords.text("DEMO"))
                }
                Reach.DemoQuiet -> {
                    parts += listOfNotNull(ink(NodeWords.text("DEMO")), notLive, asOf)
                    says = false
                }
                // Connected with nothing read yet is still connecting. With a
                // cache on screen, the cache is the news; the handshake is
                // normal and needs no word.
                Reach.Settled, Reach.Connecting -> {
                    if (asOf != null) {
                        parts += listOfNotNull(notLive, asOf)
                    } else {
                        parts += ink(NodeWords.text("CONNECTING…"))
                        says = false
                    }
                }
                Reach.NoReading -> {
                    parts += ink(NodeWords.text("NO READING YET"))
                    says = false
                }
                Reach.CantReach -> {
                    parts += listOfNotNull(asOf, ink(NodeWords.text("CAN'T REACH THE BOX")))
                    opens = Opens.HELP
                    says = false
                }
                Reach.Offline -> {
                    parts += listOfNotNull(asOf, ink(NodeWords.text("PHONE OFFLINE")))
                    says = false
                }
                Reach.Busy -> {
                    parts += listOfNotNull(asOf, ink(NodeWords.text("FTW BUSY")))
                    says = false
                }
                is Reach.Starting -> {
                    parts += ink(NodeWords.text("BOX STARTING"))
                    reach.pct?.let { parts += ink(AppWords.percent(it.toDouble())) }
                    says = false
                }
                Reach.Ended -> {
                    parts += ink(NodeWords.text("ACCESS ENDED"))
                    says = false
                }
            }
            val shown = f.receipt
            if (shown != null && f.reach != Reach.Ended) {
                parts += receipt(shown)
            } else if (alarmed && says) {
                // What is wrong outranks saying the home is simulated.
                parts += control(f.control)
            } else if (f.reach == Reach.Demo) {
                parts += ink(NodeWords.text("SIMULATED HOME"))
            } else if (says) {
                parts += control(f.control)
            }
            return StatusLine(dot, parts, opens)
        }

        internal fun control(c: Control): List<Part> = when (c) {
            Control.Ftw -> listOf(ink(NodeWords.text("FTW IN CONTROL")))
            Control.You -> listOf(ink(NodeWords.text("YOU'RE IN CONTROL")))
            Control.Measuring -> listOf(ink(NodeWords.text("FTW ONLY MEASURES")))
            Control.Paused -> listOf(alarm(NodeWords.text("▲ PAUSED")), alarm(NodeWords.text("METER STALE")))
            is Control.Quiet -> listOf(
                alarm(if (c.count == 1) NodeWords.text("▲ 1 DEVICE QUIET") else NodeWords.format("▲ %@ DEVICES QUIET", c.count.toString())),
            )
            is Control.Attention -> {
                // One device by its kind and the sheet's own title for it;
                // more by their count. The sheet says why.
                val row = c.rows.firstOrNull()
                when {
                    row == null -> emptyList()
                    c.rows.size != 1 -> listOf(alarm(NodeWords.format("▲ %@ DEVICES NEED A LOOK", c.rows.size.toString())))
                    else -> listOf(
                        alarm("▲ " + ControlFeedback.kind(row).uppercase()),
                        alarm(ControlFeedback.status(row).title.uppercase()),
                    )
                }
            }
            Control.Unknown -> emptyList()
        }

        /**
         * The receipt in the receipt log's own words, a part per step, so a
         * step that stays keeps its place: `SENT ▸`, then
         * `SENT ▸ ACCEPTED ▸`, then `SENT ▸ CONFIRMED`.
         */
        internal fun receipt(r: Receipt): List<Part> {
            val sent = ink(ReceiptLog.word(ReceiptLog.Slot.SENT) + " ▸")
            return when (r) {
                Receipt.WAITING -> listOf(ink(NodeWords.text("SENDING…")))
                Receipt.SENT -> listOf(sent)
                Receipt.ACCEPTED -> listOf(sent, Part(ReceiptLog.word(ReceiptLog.Slot.ACCEPTED) + " ▸", Tone.INK, joiner = " "))
                Receipt.CONFIRMED -> listOf(sent, Part(ReceiptLog.word(ReceiptLog.Slot.CONFIRMED), Tone.LIVE, joiner = " "))
                Receipt.UNCONFIRMED -> listOf(alarm(NodeWords.text("▲ NOT CONFIRMED")))
                Receipt.REFUSED -> listOf(alarm("▲ " + ReceiptLog.refusedWord))
            }
        }

        private fun ink(s: String): Part = Part(s, Tone.INK)

        private fun alarm(s: String): Part = Part(s, Tone.ALARM)

        /**
         * What the control sheet says to try while the line says it cannot
         * reach the box and the app has no sentence of its own for why.
         */
        public fun whatToTry(reach: Reach, help: String?): List<String> =
            if (reach != Reach.CantReach || help != null) {
                emptyList()
            } else {
                listOf(
                    NodeWords.text("Check that the box has power."),
                    NodeWords.text("Check the home's internet."),
                    NodeWords.text("The box may be updating. Try again in a few minutes."),
                )
            }

        /**
         * The facts for a home as the app has it now.
         *
         * [online]: the phone has a network at all. [noCarrier]: the app gave
         * up connecting and holds a sentence of help.
         */
        public fun facts(
            site: SiteModel,
            mode: ModeModel,
            check: ControlCheck? = null,
            demo: Boolean,
            online: Boolean,
            noCarrier: Boolean,
            receipt: Receipt?,
        ): Facts {
            val s = site.session
            val reach: Reach = if (demo) {
                // Lit while the simulated stream runs, hollow once it has gone quiet.
                val quiet = !site.isLive && site.srcState in setOf(SourceState.LAGGING, SourceState.STALE, SourceState.DOWN)
                if (s.phase == SessionPhase.STREAMING) (if (quiet) Reach.DemoQuiet else Reach.Demo) else Reach.Connecting
            } else if (s.phase == SessionPhase.TERMINATED) {
                Reach.Ended
            } else if (s.phase == SessionPhase.BOOTING) {
                Reach.Starting(s.boot?.pct)
            } else if (site.isLive) {
                Reach.Live
            } else {
                when (site.freshness(noCarrier).tone) {
                    Freshness.Tone.LIVE, Freshness.Tone.STALE -> if (NowFlow.nothingReadYet(site)) Reach.NoReading else Reach.Settled
                    Freshness.Tone.REACHING -> Reach.Connecting
                    Freshness.Tone.LOST -> if (online) Reach.CantReach else Reach.Offline
                    Freshness.Tone.BUSY -> Reach.Busy
                }
            }
            var asOf: Double? = null
            if (reach != Reach.Live && reach != Reach.Demo && s.fields.isNotEmpty()) {
                // The oldest reading on screen, which holds still while the
                // clock moves: a cache's age grows with the clock.
                val age = site.ageMs
                asOf = if (age != null && age.isFinite()) site.nowMs - age else site.readingAtMs ?: site.cachedAtMs
            }
            return Facts(reach, control(site, mode, check?.attention ?: emptyList(), check?.measuresOnly ?: false), receipt, asOf, site.householdZone)
        }

        /** Who controls the home, from the stream, the mode and the box's own answer. */
        internal fun control(site: SiteModel, mode: ModeModel, attention: List<ControlRow> = emptyList(), measuring: Boolean = false): Control {
            val s = site.session
            if (s.fields.isEmpty() && !site.heardFromBox) return Control.Unknown
            if (s.dispatchBlockedBy.isNotEmpty()) return Control.Paused
            val quiet = s.sources.values.count { it.state == SourceState.STALE || it.state == SourceState.DOWN }
            if (quiet > 0) return Control.Quiet(quiet)
            // What the stream cannot say: a device that does not do what it
            // was told, in any mode.
            if (attention.isNotEmpty()) return Control.Attention(attention)
            // Measuring only, the mode names what FTW would do, not what it does.
            if (measuring) return Control.Measuring
            val actual = mode.actual
            if (actual != null && !ModeWords.isPlan(actual)) return Control.You
            return Control.Ftw
        }

        /**
         * How far the box has confirmed the last mode change: while it is on
         * its way, and for a moment after the box answered. Null when there
         * is none or something else replaced it.
         */
        public fun receipt(mode: ModeModel, nowMs: Double): Receipt? {
            val change = mode.change ?: return null
            val at = change.settledAtMs
            if (at != null && nowMs - at >= RECEIPT_SHOWN_MS) return null
            return when (change.result) {
                null -> if (change.waiting) Receipt.WAITING else if (change.acked) Receipt.ACCEPTED else Receipt.SENT
                ModeModel.Change.Result.Applied -> Receipt.CONFIRMED
                ModeModel.Change.Result.Unconfirmed -> Receipt.UNCONFIRMED
                is ModeModel.Change.Result.Refused -> Receipt.REFUSED
                ModeModel.Change.Result.Superseded -> null
            }
        }
    }
}
