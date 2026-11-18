package energy.ftw.shared

import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import kotlin.math.max

// Charge now outside the app: the Live Activity that reminds the owner that
// Charge now is on and has no time limit, and the Control that shows it and
// turns it on or off. Both say what the box confirmed and nothing more. The
// card names the state ("Charge now on since 14:02"), not power: a hold can
// be on while the car draws nothing, and a phone with its app asleep has no
// reading to show. Once the phone can no longer vouch for it, the card says
// when the box last confirmed it and stops counting.
//
// The pure part of ChargeNow.swift. Its surfaces come with A9 (Live Update
// and the quick settings tile on Android): the attributes, the state's
// JSON, and the Control's reading of the App Group's car record
// (`ChargeNowControlState.from`, which reads `CarEntry`).

/**
 * What the card holds, and how it moves on each answer from the box. Plain
 * values, so the app, its surfaces and a test all read the same rules.
 */
public object ChargeNowActivity {
    /**
     * The card's dynamic state: how far Charge now has come, and two times
     * on the phone's clock. While it is on, [startedAtMs] is when the box
     * confirmed it and [confirmedAtMs] when the phone last saw it still on;
     * before that, both are the last step of the command.
     */
    public data class State(
        val phase: Phase = Phase.ON,
        val startedAtMs: Double,
        val confirmedAtMs: Double,
        /**
         * When lane 0 first showed the car drawing power after this command,
         * on this phone's clock. Null until it has.
         */
        val measuredAtMs: Double? = null,
    ) {
        /** The command's steps, as the receipt in the app shows them. */
        public enum class Phase(public val raw: String) {
            /** The phone sent Charge now. */
            SENT("sent"),

            /** The box has it (`cmd.ack`). */
            RECEIVED("received"),

            /** The box confirmed it (`cmd.result`) or a read found it on. */
            ON("on"),
        }

        /**
         * After this the phone can no longer vouch for what it shows: that
         * Charge now is still on (the car may have been unplugged, or
         * another phone went back to the plan), or, for a command, that an
         * answer is still coming. Swift's `staleDate`.
         */
        public val staleAtMs: Double get() = confirmedAtMs + window

        public fun isStale(nowMs: Double): Boolean = nowMs >= confirmedAtMs + window

        private val window: Double get() = if (phase == Phase.ON) STALE_MS else ANSWER_MS

        /** The receipt log as far as this card knows it. A card that reads as on has been sent, accepted and confirmed. */
        public val receipt: ReceiptLog get() = ReceiptLog(sent = true, accepted = phase != Phase.SENT, measured = measuredAtMs != null, confirmed = phase == Phase.ON)
    }

    /**
     * How long one confirmation is shown as current on the card. The app
     * confirms it again on every read of the chargers, once a minute while
     * someone looks; until the box can push to the card (M7), nothing
     * confirms it while the app sleeps, so two minutes after the last read
     * it says when that was.
     */
    public const val STALE_MS: Double = 2 * 60_000.0

    /**
     * How long the Control trusts the car record the app left: Charge now
     * on or off as the box last confirmed it. A switch is a way in, not a
     * reading, so it stays useful for longer.
     */
    public const val VOUCH_MS: Double = 15 * 60_000.0

    /**
     * How long a command on its way is shown as on its way. The box has
     * 20 s to answer; past a minute nothing is coming.
     */
    public const val ANSWER_MS: Double = 60_000.0

    /** What happened to Charge now on one charger. */
    public sealed interface Event {
        /** This phone sent Charge now. */
        public data class Sent(val atMs: Double) : Event

        /** The box took it (`cmd.ack`). */
        public data class Received(val atMs: Double) : Event

        /**
         * The box confirmed Charge now: its `cmd.result`, or, when the
         * result never came, a read of the charger after this phone asked.
         */
        public data class Started(val atMs: Double) : Event

        /** Lane 0 shows the car drawing power. */
        public data class Measured(val atMs: Double) : Event

        /** The box refused it, or nothing confirmed it. */
        public data object Refused : Event

        /** The box confirmed Back to the plan or Pause. */
        public data object Stopped : Event

        /** A read of the charger. [holding] is whether Charge now is on. */
        public data class Seen(val holding: Boolean, val atMs: Double) : Event
    }

    public sealed interface Action {
        public data class Start(val state: State) : Action

        public data class Update(val state: State) : Action

        public data object End : Action

        public data object None : Action
    }

    /**
     * The next step for one charger's card. This phone's own command starts
     * one, from the moment it is sent; a read that finds Charge now on
     * without this phone having asked does not know when it started, and
     * starts nothing. Each step shows only what has happened: sent,
     * received, then on once the box confirmed it.
     */
    public fun next(current: State?, event: Event): Action {
        val s = current
        if (s == null) {
            return when (event) {
                is Event.Sent -> Action.Start(State(phase = State.Phase.SENT, startedAtMs = event.atMs, confirmedAtMs = event.atMs))
                is Event.Started -> Action.Start(State(phase = State.Phase.ON, startedAtMs = event.atMs, confirmedAtMs = event.atMs))
                else -> Action.None
            }
        }
        return when (event) {
            // A second press while it is on changes nothing on the card.
            is Event.Sent -> if (s.phase == State.Phase.ON) Action.None else Action.Update(State(phase = State.Phase.SENT, startedAtMs = event.atMs, confirmedAtMs = event.atMs))
            is Event.Received ->
                if (s.phase == State.Phase.SENT) {
                    Action.Update(State(phase = State.Phase.RECEIVED, startedAtMs = s.startedAtMs, confirmedAtMs = event.atMs, measuredAtMs = s.measuredAtMs))
                } else {
                    Action.None
                }
            is Event.Started ->
                if (s.phase == State.Phase.ON) {
                    Action.Update(State(phase = State.Phase.ON, startedAtMs = s.startedAtMs, confirmedAtMs = max(s.confirmedAtMs, event.atMs), measuredAtMs = s.measuredAtMs))
                } else {
                    Action.Update(State(phase = State.Phase.ON, startedAtMs = event.atMs, confirmedAtMs = event.atMs, measuredAtMs = s.measuredAtMs))
                }
            // Lit once, from the first reading that shows it after the box
            // has the command: a car that was already drawing says nothing
            // about a command still on its way. A reading confirms nothing
            // about Charge now itself.
            is Event.Measured -> if (s.measuredAtMs != null || s.phase == State.Phase.SENT) Action.None else Action.Update(s.copy(measuredAtMs = event.atMs))
            // A refused second press leaves Charge now as it was.
            Event.Refused -> if (s.phase == State.Phase.ON) Action.None else Action.End
            Event.Stopped -> Action.End
            // While the command is on its way, its own answer decides.
            is Event.Seen ->
                when {
                    s.phase != State.Phase.ON -> Action.None
                    event.holding -> Action.Update(State(phase = State.Phase.ON, startedAtMs = s.startedAtMs, confirmedAtMs = max(s.confirmedAtMs, event.atMs), measuredAtMs = s.measuredAtMs))
                    else -> Action.End
                }
        }
    }

    // What it shows

    /**
     * The card at one moment. Current: the state the box confirmed and a
     * timer from its start. Stale: when the box last confirmed it, the
     * timer stopped there, and everything dimmed.
     */
    public data class Face(
        /** One line: what is happening now. */
        val headline: String,
        val subtitle: String,
        val timer: Timer,
        /** `SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED`, each lit on its evidence. */
        val receipt: ReceiptLog,
        val dimmed: Boolean,
    ) {
        /** Times are wall-clock milliseconds, where Swift keeps a `Date`. */
        public sealed interface Timer {
            /** The command is on its way: no time to count yet. */
            public data object Waiting : Timer

            /** Counts up from the start. */
            public data class Running(val fromMs: Double) : Timer

            /** Stopped at the last confirmation. */
            public data class Stopped(val fromMs: Double, val atMs: Double) : Timer
        }
    }

    public fun face(state: State, stale: Boolean, zone: ZoneId): Face {
        val receipt = state.receipt
        return when {
            state.phase == State.Phase.ON && !stale ->
                Face(headline = since(state, zone), subtitle = noTimeLimit, timer = Face.Timer.Running(state.startedAtMs), receipt = receipt, dimmed = false)
            state.phase == State.Phase.ON ->
                Face(
                    headline = confirmed(state, zone),
                    subtitle = ChargeNowWord.MAY_HAVE_CHANGED.text,
                    timer = Face.Timer.Stopped(state.startedAtMs, state.confirmedAtMs),
                    receipt = receipt,
                    dimmed = true,
                )
            state.phase == State.Phase.SENT && !stale ->
                Face(headline = ChargeNowWord.SENDING.text, subtitle = ChargeNowWord.WAITING_FOR_FTW.text, timer = Face.Timer.Waiting, receipt = receipt, dimmed = false)
            state.phase == State.Phase.RECEIVED && !stale ->
                Face(headline = ChargeNowWord.RECEIVED.text, subtitle = ChargeNowWord.WAITING_FOR_CHARGER.text, timer = Face.Timer.Waiting, receipt = receipt, dimmed = false)
            else ->
                Face(headline = ChargeNowWord.NO_ANSWER.text, subtitle = ChargeNowWord.MAY_NOT_HAVE_STARTED.text, timer = Face.Timer.Waiting, receipt = receipt, dimmed = true)
        }
    }

    // Words

    public val title: String get() = ChargeNowWord.CHARGE_NOW.text
    public val summary: String get() = ChargeNowWord.SUMMARY.text
    public val backToPlan: String get() = ChargeNowWord.BACK_TO_PLAN.text
    public val noTimeLimit: String get() = ChargeNowWord.NO_TIME_LIMIT.text

    /** For a command the app cannot run yet: not paired, or no home open. */
    public val openAndRetry: String get() = ChargeNowWord.OPEN_AND_RETRY.text

    /** "Charge now on since 14:02", on the household's clock. */
    public fun since(state: State, zone: ZoneId): String = ChargeNowWord.SINCE.format(clock(state.startedAtMs, zone))

    /** Once stale: when the box last confirmed it. */
    public fun confirmed(state: State, zone: ZoneId): String = ChargeNowWord.CONFIRMED.format(clock(state.confirmedAtMs, zone))

    internal fun clock(ms: Double, zone: ZoneId): String = ZoneClock.of(zone).label(ms)
}

/**
 * What the Charge now Control shows: on or off as the box last confirmed
 * it, and unknown once that is too old to vouch for. It never shows more
 * than the record says.
 */
public data class ChargeNowControlState(
    val known: Known,
    /** The charger the Control acts on, when the record names one. */
    val loadpointID: String? = null,
) {
    public enum class Known { ON, OFF, NO_CAR, UNKNOWN }

    public val isOn: Boolean get() = known == Known.ON

    /** The line under "Charge now". */
    public val label: String
        get() = when (known) {
            Known.ON -> ChargeNowWord.ON.text
            Known.OFF -> ChargeNowWord.OFF.text
            Known.NO_CAR -> ChargeNowWord.NO_CAR.text
            Known.UNKNOWN -> ChargeNowWord.UNKNOWN.text
        }

    public companion object {
        public const val KIND: String = "energy.ftw.charge-now"
    }
}

/**
 * Every sentence the Control and the card show. The English is the key,
 * and the Swedish is in [Words]' own table, as on iPhone.
 */
internal enum class ChargeNowWord(val raw: String) {
    CHARGE_NOW("Charge now"),
    SUMMARY("Starts charging the car at once, until you go back to the plan."),
    BACK_TO_PLAN("Back to the plan"),
    NO_TIME_LIMIT("No time limit"),
    SINCE("Charge now on since %@"),
    CONFIRMED("Last confirmed %@ · open FTW"),
    MAY_HAVE_CHANGED("It may have changed since."),
    SENDING("Sending Charge now…"),
    WAITING_FOR_FTW("Waiting for FTW"),
    RECEIVED("FTW received Charge now"),
    WAITING_FOR_CHARGER("Waiting for the charger"),
    NO_ANSWER("No answer from FTW · open FTW"),
    MAY_NOT_HAVE_STARTED("Charge now may not have started."),
    ON("On"),
    OFF("Off"),
    NO_CAR("No car plugged in"),
    UNKNOWN("Open FTW to check"),
    OPEN_TO_CHARGE("Open FTW to charge now."),
    OPEN_AND_RETRY("Open FTW, then try again."),
    ;

    public val text: String get() = Words.text(raw)

    fun format(arg: String): String = Words.fill(text, arrayOf(arg))
}
