package energy.ftw.kit.format

import energy.ftw.kit.rounded
import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.Words
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * One device function in Core's answer to "Are we in control?", from
 * `control_feedback` in GET /api/status. Core owns every verdict: status,
 * severity, evidence and reason. Missing numbers stay null, never zero.
 */
public data class ControlRow(
    val driver: String,
    val kind: String,
    val mode: String = "",
    val status: String,
    val reason: String,
    val severity: String = "info",
    val evidence: String = "",
    val readingsFresh: Boolean? = null,
    val requestedW: Double? = null,
    val sentW: Double? = null,
    val readbackW: Double? = null,
    val actualW: Double? = null,
    val batterySoc: Double? = null,
    val chargeResumeSoc: Double? = null,
    val requestedA: Double? = null,
    val offeredA: Double? = null,
    val deviceLimitA: Double? = null,
    /** The current the charger signals to the car now. */
    val pilotA: Double? = null,
    val dynamicLimitA: Double? = null,
    /**
     * The current the charger lets the car take now, when its driver
     * reports it below the order; [limitedBy] names the cause when the
     * driver shows it, and [make] the charger. On a battery at a learned
     * current limit, that limit.
     */
    val limitA: Double? = null,
    val limitedBy: String? = null,
    val make: String? = null,
    /**
     * A battery at a limit (`battery_limit`, `learned_limit`, srcfl/ftw#2068),
     * in watts the order's way. [limitKind] says what holds it
     * (`battery_reported`, `grid_import`, `grid_export`, `battery_current`,
     * `battery_power`) and [limitSource] who knows it (`device`, `learned`).
     * A learned limit also carries what a grid limit leaves for the
     * battery ([limitRoomW]), how often Core saw it since when, and the
     * limit it replaced.
     */
    val limitW: Double? = null,
    val limitRoomW: Double? = null,
    val limitKind: String? = null,
    val limitSource: String? = null,
    val limitSeen: Int? = null,
    val limitSinceMs: Double? = null,
    val limitEarlierW: Double? = null,
    /**
     * The one phase a one-phase car charges on under a three-phase order,
     * and the most it takes there.
     */
    val chargingPhase: String? = null,
    val chargingPhaseMaxW: Double? = null,
    val toleranceW: Double? = null,
    val deviceReason: String? = null,
    val commandAtMs: Double? = null,
    val observedAtMs: Double? = null,
    val confirmedAtMs: Double? = null,
    val siteConfirmation: String? = null,
    val siteEvidence: Comparison? = null,
    /**
     * Whether a battery does what the plan meant for this quarter; null on
     * a box that does not compare.
     */
    val onPlan: Boolean? = null,
) {
    public data class Comparison(
        val deviceChangeW: Double? = null,
        val gridChangeW: Double? = null,
        val otherChangeW: Double? = null,
        val unexplainedChangeW: Double? = null,
        val gridBeforeW: Double? = null,
        val gridAfterW: Double? = null,
        val samples: Double? = null,
        val windowS: Double? = null,
        val toleranceW: Double? = null,
        val maxSkewMs: Double? = null,
        val unmeasured: List<String> = emptyList(),
    )

    public val id: String get() = "$driver:$kind"

    public companion object {
        /**
         * A row as the box sent it; null for anything without a driver, a
         * status and a reason.
         */
        public fun from(j: JsonElement): ControlRow? {
            val driver = j["driver"]?.string ?: return null
            val status = j["status"]?.string ?: return null
            val reason = j["reason"]?.string ?: return null
            val e = j["site_evidence"]?.takeIf { it.obj != null }
            return ControlRow(
                driver = driver,
                kind = j["kind"]?.string ?: "device",
                mode = j["mode"]?.string ?: "",
                status = status,
                reason = reason,
                severity = j["severity"]?.string ?: "info",
                evidence = j["evidence"]?.string ?: "",
                readingsFresh = j["readings_fresh"]?.bool,
                requestedW = j["requested_w"]?.number,
                sentW = j["sent_w"]?.number,
                readbackW = j["readback_w"]?.number,
                actualW = j["actual_w"]?.number,
                batterySoc = j["battery_soc"]?.number,
                chargeResumeSoc = j["charge_resume_soc"]?.number,
                requestedA = j["requested_a"]?.number,
                offeredA = j["offered_a"]?.number,
                deviceLimitA = j["device_limit_a"]?.number,
                pilotA = j["pilot_a"]?.number,
                dynamicLimitA = j["dynamic_limit_a"]?.number,
                limitA = j["limit_a"]?.number,
                limitedBy = j["limited_by"]?.string?.takeIf { it.isNotEmpty() },
                limitW = j["limit_w"]?.number,
                limitRoomW = j["limit_room_w"]?.number,
                limitKind = j["limit_kind"]?.string?.takeIf { it.isNotEmpty() },
                limitSource = j["limit_source"]?.string?.takeIf { it.isNotEmpty() },
                limitSeen = j["limit_seen"]?.number?.takeIf { it >= 1 }?.let { Math.round(it).toInt() },
                limitSinceMs = j["limit_since_ms"]?.number?.takeIf { it > 0 },
                limitEarlierW = j["limit_earlier_w"]?.number,
                make = j["make"]?.string?.takeIf { it.isNotEmpty() },
                chargingPhase = j["charging_phase"]?.string?.takeIf { it.isNotEmpty() },
                chargingPhaseMaxW = j["charging_phase_max_w"]?.number,
                toleranceW = j["tolerance_w"]?.number,
                deviceReason = j["device_reason"]?.string?.takeIf { it.isNotEmpty() },
                commandAtMs = j["command_at_ms"]?.number?.takeIf { it > 0 },
                observedAtMs = j["observed_at_ms"]?.number?.takeIf { it > 0 },
                confirmedAtMs = j["confirmed_at_ms"]?.number?.takeIf { it > 0 },
                siteConfirmation = j["site_confirmation"]?.string,
                onPlan = j["on_plan"]?.bool,
                siteEvidence = e?.let {
                    Comparison(
                        deviceChangeW = it["device_change_w"]?.number, gridChangeW = it["grid_change_w"]?.number,
                        otherChangeW = it["other_change_w"]?.number, unexplainedChangeW = it["unexplained_change_w"]?.number,
                        gridBeforeW = it["grid_before_w"]?.number, gridAfterW = it["grid_after_w"]?.number,
                        samples = it["samples"]?.number, windowS = it["window_s"]?.number, toleranceW = it["tolerance_w"]?.number,
                        maxSkewMs = it["max_skew_ms"]?.number, unmeasured = it["unmeasured_flows"]?.array?.mapNotNull { f -> f.string } ?: emptyList(),
                    )
                },
            )
        }

        /** Every row in a status document. */
        public fun rows(status: JsonElement?): List<ControlRow> = status?.get("control_feedback")?.array?.mapNotNull { from(it) } ?: emptyList()
    }
}

/**
 * Core's control feedback in words: the box's web/control-feedback.js, so
 * the phone says what the box's own page says. This only picks words and
 * marks; it never decides a status of its own.
 */
public object ControlFeedback {
    public enum class Tone { OK, NEUTRAL, WARNING, ALARM, STALE }

    public data class Status(
        val title: String,
        val text: String,
        /** How Core knows, in one sentence; empty when there is none. */
        val proof: String,
        /** What the owner can do; empty when there is nothing. */
        val next: String,
        val tone: Tone,
    )

    public enum class StepState { DONE, WAIT, FAIL, NONE }

    public data class Step(val step: String, val value: String, val state: StepState) {
        val id: String get() = step
    }

    public data class Summary(val title: String, val tone: Tone)

    // Small words

    /**
     * "2.2 kW", "640 W", "0 W": the box's own rounding, in the language's
     * decimal.
     */
    public fun power(watts: Double?): String {
        if (watts == null || !watts.isFinite()) return ControlWords.text("unknown")
        val size = abs(watts)
        if (size < 1) return "0 W"
        // Halves round up, as the page's toFixed(1) does.
        return if (size >= 1000) {
            "${AppWords.decimal(String.format(Locale.ROOT, "%.1f", (size / 100).rounded() / 10))} kW"
        } else {
            "${size.rounded().toInt()} W"
        }
    }

    internal fun amps(a: Double?): String {
        if (a == null || !a.isFinite()) return ControlWords.text("the current")
        return "${a.rounded().toInt()} A"
    }

    internal fun percent(soc: Double?): String {
        if (soc == null || !soc.isFinite()) return ControlWords.text("its current level")
        return "${(soc * 100).rounded().toInt()} %"
    }

    internal fun clock(ms: Double?, zone: ZoneId): String? {
        if (ms == null || !(ms > 0)) return null
        return AppWords.clock(ms, zone)
    }

    /** The device as a noun with its article: "the battery", "batteriet". */
    internal fun noun(row: ControlRow): String = when (row.kind) {
        "battery" -> ControlWords.text("the battery")
        "ev", "v2x_charger" -> ControlWords.text("the charger")
        "pv" -> ControlWords.text("the solar inverter")
        else -> ControlWords.text("the device")
    }

    /** "the battery’s", "batteriets". */
    internal fun owner(row: ControlRow): String = when (row.kind) {
        "battery" -> ControlWords.text("the battery’s")
        "ev", "v2x_charger" -> ControlWords.text("the charger’s")
        "pv" -> ControlWords.text("the solar inverter’s")
        else -> ControlWords.text("the device’s")
    }

    /** What the device is in a list: "battery", "charger". */
    public fun kind(row: ControlRow): String = when (row.kind) {
        "battery" -> ControlWords.text("battery")
        "ev", "v2x_charger" -> ControlWords.text("charger")
        "pv" -> ControlWords.text("solar")
        else -> ControlWords.text("device")
    }

    internal fun capital(s: String): String = s.take(1).uppercase() + s.drop(1)

    /** Site convention: positive power is drawn into the site. */
    internal fun doing(row: ControlRow, watts: Double?): String = ControlWords.text(doingKey(row, watts))

    /** The English word, for choosing a sentence. */
    internal fun doingKey(row: ControlRow, watts: Double?): String {
        if (row.kind == "pv") return "producing"
        if (watts == null || !watts.isFinite() || abs(watts) < 100) return "idle"
        return if (watts > 0) "charging" else "discharging"
    }

    /** "2.2 kW discharge", "640 W solar", "idle". */
    public fun flow(row: ControlRow, watts: Double?): String {
        if (watts == null || !watts.isFinite()) return ControlWords.text("unknown")
        if (row.kind == "pv") return ControlWords.format("%@ solar", power(watts))
        if (abs(watts) < 100) return ControlWords.text(if (row.kind == "ev") "no charging" else "idle")
        return ControlWords.format(if (watts > 0) "%@ charge" else "%@ discharge", power(watts))
    }

    internal fun target(row: ControlRow): String {
        val sent = row.sentW
        if (sent == null || !sent.isFinite()) return ControlWords.text("the new target")
        return if (row.kind == "pv") ControlWords.format("a %@ cap", power(sent)) else flow(row, sent)
    }

    internal fun source(row: ControlRow): String {
        if (row.mode == "manual") return ControlWords.text("as you asked")
        if (row.mode == "solar") return ControlWords.text("from spare solar")
        // A battery's row says "as planned" only when Core says it is.
        if (row.kind == "battery") return ControlWords.text(if (row.onPlan == true) "as planned" else "as FTW asked")
        if (row.mode == "plan" || row.mode.startsWith("planner")) return ControlWords.text("as planned")
        return ControlWords.text("as FTW asked")
    }

    internal val statusTitles: Map<String, String> = mapOf(
        "following" to "Following FTW", "waiting" to "Waiting", "limited" to "Limited", "not_following" to "Not following",
        "no_contact" to "No contact", "not_controlled" to "Not controlled by FTW",
    )

    /**
     * A reason's title replaces the status word when the word alone says
     * too little.
     */
    internal val reasonTitles: Map<String, String> = mapOf(
        "waiting_response" to "Adjusting", "no_command" to "No command yet", "not_connected" to "No car connected",
        "no_plan_budget" to "Waiting for the plan", "pv_surplus_pause" to "Waiting for spare solar", "wake_kick" to "Starting the charger",
        "vehicle_complete" to "Car is full", "vehicle_limit_completion" to "Car reached its limit", "vehicle_not_requesting" to "Car not taking power",
        "vehicle_declined" to "Car stopped charging",
        "battery_full" to "Battery full", "battery_nearly_full" to "Battery nearly full", "battery_nearly_empty" to "Battery nearly empty",
        "battery_limit" to "Limited by the battery", "learned_limit" to "At its usual limit", "device_standby" to "On standby",
        "core_limit" to "Limited by FTW", "fuse_limit" to "Limited by the main fuse", "fuse_cooldown" to "Waiting after a site power limit",
        "import_limit" to "Limited by the hourly import limit",
        "charger_limit" to "Limited by FTW’s charger setting", "device_limit" to "Charger limit", "offered_current_lower" to "Charger offers less current",
        "load_balancer_limit" to "Limited by the charger’s load balancing", "charger_pilot_limit" to "Limited by the charger",
        "one_phase" to "Charging on one phase",
        "device_fault" to "Device fault", "telemetry_stale" to "No fresh readings", "readings_lost" to "Lost control",
        "command_failed" to "Commands failing", "command_unconfirmed" to "Command not confirmed", "default_failed" to "Cannot hand back control",
        "response_unknown" to "No power reading", "observe_only" to "Monitoring only", "disabled" to "Disabled", "device_control" to "Own control",
        "site_meter_stale" to "Paused for safety", "site_phase_currents_stale" to "Paused for safety",
    )

    // The answer

    internal fun sentence(row: ControlRow, zone: ZoneId): String {
        val name = noun(row)
        val actual = row.actualW
        val w = ControlWords
        return when (row.reason) {
            "power_observed", "plan", "manual_hold", "pv_surplus", "idle" -> when (doingKey(row, actual)) {
                "idle" -> w.format("Idle %@.", source(row))
                "charging" -> w.format("Charging %@ %@.", power(actual), source(row))
                "discharging" -> w.format("Discharging %@ %@.", power(actual), source(row))
                else -> w.format("Producing %@ %@.", power(actual), source(row))
            }
            "solar_below_ceiling" -> w.format("Producing %@, below %@.", power(actual), target(row))
            "vehicle_complete" -> w.text("Not charging: the car reports that it is full.")
            "vehicle_limit_completion" -> w.text("Not charging: the car reached its own charge limit.")
            "vehicle_not_requesting" -> w.text("The car is not asking for power right now.")
            "vehicle_declined" -> w.text("The charger reports that the car finished or paused charging. That does not confirm the car’s level or its charge limit.")
            "waiting_response" ->
                w.format("Moving to %@. %@ usually responds within %@.", target(row), capital(name), w.text(if (row.kind == "ev") "two minutes" else "15 seconds"))
            "no_command" -> w.text("FTW has not sent a command since it started.")
            "not_connected" -> w.text("Plug in a car to charge.")
            "no_plan_budget" -> w.text("The plan has no charging in this period.")
            "pv_surplus_pause" -> w.text("Charging starts when there is enough spare solar.")
            "wake_kick" -> w.text("FTW is waking the charger.")
            "battery_full" ->
                w.format("FTW paused charging at %@. Charging resumes at %@ or lower; discharging works as normal.", percent(row.batterySoc), percent(row.chargeResumeSoc))
            "battery_nearly_full" ->
                w.format("Taking %@ of %@ at %@. A battery charges slower when it is nearly full.", power(actual), power(row.sentW), percent(row.batterySoc))
            "battery_nearly_empty" ->
                w.format("Giving %@ of %@ at %@. A battery limits discharge when it is nearly empty.", power(actual), power(row.sentW), percent(row.batterySoc))
            "battery_limit" -> batteryLimit(row)
            "learned_limit" -> learnedLimit(row, zone)
            "device_standby" -> w.format("Asked for %@, but %@ reports that it is on standby or starting up.", target(row), name)
            "core_limit" -> w.format("FTW’s safety limits set the target to %@.", target(row))
            "fuse_limit" -> w.format("FTW lowered the rate to %@ to protect the main fuse.", target(row))
            "import_limit" -> w.format("FTW lowered the rate to %@ to keep this hour’s grid import within its limit.", target(row))
            "fuse_cooldown" -> w.text("FTW waits a moment after a site power limit before it raises the rate.")
            "charger_limit" -> w.text("The charger limit in FTW’s settings caps the rate.")
            "device_limit" -> w.format("The charger’s own limit is %@, below the %@ FTW asked for.", amps(row.deviceLimitA), amps(row.requestedA))
            "offered_current_lower" -> {
                // The driver's own limit explains the lower current, unless the
                // offer itself is already lower than the order.
                if (row.limitA?.isFinite() == true && !offerBelowOrder(row)) {
                    w.format("The charger lets the car take %@, below the %@ FTW asked for.", amps(row.limitA), amps(row.requestedA))
                } else {
                    w.format("The charger offers %@, below the %@ FTW asked for.", amps(row.offeredA), amps(row.requestedA))
                }
            }
            "charger_pilot_limit" ->
                w.format("The charger signals %@ to the car, below the %@ FTW asked for, and the car takes %@. The charger does not say why.",
                    amps(row.pilotA), amps(row.requestedA), power(actual))
            "load_balancer_limit" -> {
                val make = row.make
                if (make != null) {
                    w.format("%@ limits the charger to %@ with its load balancing. FTW asked for %@; the car takes %@.",
                        make, amps(row.limitA), amps(row.requestedA), power(actual))
                } else {
                    w.format("The charger’s load balancing limits it to %@. FTW asked for %@; the car takes %@.", amps(row.limitA), amps(row.requestedA), power(actual))
                }
            }
            "one_phase" -> {
                val phase = row.chargingPhase ?: w.text("one phase")
                val most = row.chargingPhaseMaxW
                if (most != null && most.isFinite()) {
                    w.format("The car charges on %@ only, at most %@. FTW plans with what it takes.", phase, power(most))
                } else {
                    w.format("The car charges on %@ only. FTW plans with what it takes.", phase)
                }
            }
            "power_below_target", "power_above_target" -> w.format("Asked for %@, delivering %@.", target(row), power(actual))
            "power_wrong_direction" -> w.format("Asked for %@, but it is %@ %@.", target(row), doing(row, actual), power(actual))
            "no_power_response" -> w.format("Asked for %@, but it delivers no power.", target(row))
            "power_while_idle" -> w.format("Asked to stay idle, but it is %@ %@.", doing(row, actual), power(actual))
            "setpoint_changed" -> w.format("%@ reports a target of %@, not the %@ FTW sent.", capital(name), flow(row, row.readbackW), target(row))
            "device_fault" -> {
                val why = row.deviceReason
                if (why != null) w.format("%@ reports a fault: %@.", capital(name), why) else w.format("%@ reports a fault that stops control.", capital(name))
            }
            "telemetry_stale" -> w.format("FTW has no fresh readings from %@.", name)
            "readings_lost" -> {
                val at = clock(row.observedAtMs, zone)
                if (at != null) {
                    w.format("No usable readings from %@ since %@. FTW cannot see what its commands do.", name, at)
                } else {
                    w.format("No usable readings from %@. FTW cannot see what its commands do.", name)
                }
            }
            "command_failed" -> w.format("The last command to %@ failed. FTW keeps trying.", name)
            "command_unconfirmed" -> w.format("The last command timed out. It may still have reached %@.", name)
            "default_failed" -> w.format("FTW could not return %@ to its own mode, so it sends no other commands until it can.", name)
            "response_unknown" -> w.format("FTW has no power reading from %@ to compare with its command.", name)
            "observe_only" -> w.format("FTW reads %@ but does not control it.", name)
            "disabled" -> w.text("This device is disabled in FTW’s settings.")
            "device_control" -> w.format("%@ runs its own mode. FTW is not sending commands.", capital(name))
            "site_meter_stale" -> w.text("FTW stopped control because the grid meter readings are out of date.")
            "site_phase_currents_stale" -> w.text("FTW stopped control because it lacks fresh phase currents for the main fuse check.")
            // Why the site may not dispatch, from the box's setup.
            "setup_measurement_only" -> w.text("FTW is set to measure only, so it sends no commands.")
            "setup_restart_required" -> w.text("The setup changed. FTW sends no commands until the box restarts.")
            "setup_meter_identity_unconfirmed" -> w.text("FTW sends no commands until the grid meter confirms it is the one chosen in setup.")
            "setup_meter_identity_changed" -> w.text("The grid meter is not the one chosen in setup, so FTW sends no commands.")
            else -> w.format("The box reports “%@”, which this version cannot describe.", row.reason)
        }
    }

    internal fun nextStep(row: ControlRow): String {
        val name = noun(row)
        val w = ControlWords
        return when (row.reason) {
            "power_below_target", "power_above_target", "power_wrong_direction", "no_power_response", "power_while_idle" ->
                w.format("%@ has not said why. Check its app or display.", capital(name))
            "setpoint_changed" -> w.text("Another app or controller may be changing it.")
            "device_fault" -> w.format("Check %@.", name)
            "device_standby" -> w.format("%@ usually starts again by itself. If it stays on standby, check its app or display.", capital(name))
            "telemetry_stale", "readings_lost", "command_failed", "default_failed" -> w.format("Check the connection to %@.", name)
            "site_meter_stale", "site_phase_currents_stale" -> w.text("Check the grid meter’s connection.")
            "device_limit" -> w.text("Raise the limit in the charger’s app if you want faster charging.")
            "offered_current_lower" -> w.text("Check the charger’s load balancing and limits.")
            "charger_pilot_limit" -> w.text("Look for an active limit in the charger’s app.")
            "load_balancer_limit" -> w.text("If it happens often, compare the charger’s load balancing with the main fuse set in FTW.")
            "vehicle_declined" -> w.text("Check the car’s charge limit and schedule.")
            "observe_only" -> w.text("Turn on control in the device settings if you want FTW to steer it.")
            else -> ""
        }
    }

    /** Whether FTW asked the battery to discharge: the way its limit holds. */
    internal fun discharges(row: ControlRow): Boolean = row.sentW?.let { it.isFinite() && it < 0 } == true

    /**
     * A limit the inverter reports now: its grid headroom in the order's
     * direction, with `limit_w` the headroom it has left (srcfl/ftw#2070).
     */
    internal fun inverterLimit(row: ControlRow): Boolean =
        row.reason == "battery_limit" && (row.limitKind == "inverter_import" || row.limitKind == "inverter_export")

    /** A limit the battery or its inverter reports now, which it delivers. */
    internal fun batteryLimit(row: ControlRow): String {
        val w = ControlWords
        val limit = row.limitW?.takeIf { it.isFinite() }
        if (inverterLimit(row)) {
            val room = limit?.takeIf { it >= 1 }
            val import = row.limitKind == "inverter_import"
            return when {
                import && room != null ->
                    w.format("The inverter reports that it can take only %@ more from the grid now. FTW asked for %@.", power(room), target(row))
                import -> w.format("The inverter reports that it can take no more from the grid now. FTW asked for %@.", target(row))
                room != null -> w.format("The inverter reports that it can send only %@ more to the grid now. FTW asked for %@.", power(room), target(row))
                else -> w.format("The inverter reports that it can send no more to the grid now. FTW asked for %@.", target(row))
            }
        }
        if (limit == null) {
            // Without a target, "the the new target" (srcfl/ftw-webapp#144).
            if (row.sentW?.isFinite() != true) return w.text("The battery reports a limit below what FTW asked for.")
            return w.format("The battery reports a limit below the %@ FTW asked for.", target(row))
        }
        val out = discharges(row)
        // 0 W: the battery allows nothing now, as when charging below 0 °C.
        if (abs(limit) < 1) {
            return if (out) {
                w.format("The battery reports that it cannot discharge now. FTW asked for %@.", target(row))
            } else {
                w.format("The battery reports that it cannot charge now. FTW asked for %@.", target(row))
            }
        }
        return if (out) {
            w.format("The battery reports that it can discharge at most %@ now. FTW asked for %@.", power(limit), target(row))
        } else {
            w.format("The battery reports that it can charge at most %@ now. FTW asked for %@.", power(limit), target(row))
        }
    }

    /** "8 Nov", "8 nov": the day in [zone]; null without a time. */
    internal fun date(ms: Double?, zone: ZoneId): String? {
        if (ms == null || !ms.isFinite() || ms <= 0) return null
        val at = Instant.ofEpochMilli(floor(ms).toLong()).atZone(zone)
        return "${at.dayOfMonth} ${AppWords.text(AppWords.monthLabels[at.monthValue - 1])}"
    }

    /**
     * A limit the battery has shown on more than one day, so its shortfall
     * is what it does, not a fault. Core says what holds it; a number it
     * did not send is left out, never guessed.
     */
    internal fun learnedLimit(row: ControlRow, zone: ZoneId): String {
        val w = ControlWords
        val out = discharges(row)
        val limit = row.limitW?.takeIf { it.isFinite() }
        val current = row.limitA?.takeIf { it.isFinite() }
        val room = row.limitRoomW?.takeIf { it.isFinite() }
        val seen = row.limitSeen
        val since = date(row.limitSinceMs, zone)
        val seenLine = when {
            seen == null || since == null -> null
            seen == 1 -> w.format("FTW has seen this %@ time since %@.", seen.toString(), since)
            else -> w.format("FTW has seen this %@ times since %@.", seen.toString(), since)
        }
        val earlier = row.limitEarlierW?.takeIf { it.isFinite() }?.let { w.format("Earlier it was %@.", power(it)) }
        val first = when (row.limitKind) {
            "battery_current" -> when {
                current == null -> null
                limit != null && out -> w.format("The battery discharges at most %@ (%@ now).", amps(current), power(limit))
                limit != null -> w.format("The battery charges at most %@ (%@ now).", amps(current), power(limit))
                out -> w.format("The battery discharges at most %@.", amps(current))
                else -> w.format("The battery charges at most %@.", amps(current))
            }
            "grid_import" -> when {
                limit == null -> null
                room != null -> w.format("The inverter takes at most %@ from the grid, which leaves %@ for the battery.", power(limit), power(room))
                else -> w.format("The inverter takes at most %@ from the grid.", power(limit))
            }
            "grid_export" -> when {
                limit == null -> null
                room != null -> w.format("The inverter sends at most %@ to the grid, which leaves %@ for the battery.", power(limit), power(room))
                else -> w.format("The inverter sends at most %@ to the grid.", power(limit))
            }
            else -> when {
                limit == null -> null
                out -> w.format("The battery discharges at most %@.", power(limit))
                else -> w.format("The battery charges at most %@.", power(limit))
            }
        }
        if (first == null) return listOfNotNull(w.text("The battery is at a limit it has shown before."), seenLine).joinToString(" ")
        return listOfNotNull(first, seenLine, earlier).joinToString(" ")
    }

    /** The charger offers less than FTW ordered, by more than rounding. */
    internal fun offerBelowOrder(row: ControlRow): Boolean {
        val offered = row.offeredA
        val asked = row.requestedA
        if (offered == null || !offered.isFinite() || asked == null || !asked.isFinite()) return false
        return offered + 0.5 < asked
    }

    internal fun proof(row: ControlRow, zone: ZoneId): String {
        val at = clock(row.confirmedAtMs, zone)
        if (row.evidence == "confirmed" && at != null) return ControlWords.format("The grid meter confirmed this at %@.", at)
        if (row.evidence == "measured" && row.status == "following") return ControlWords.format("Based on %@ own readings.", owner(row))
        return ""
    }

    /**
     * One answer per device function: a title, one sentence and, when the
     * owner can act, the next step. The tone follows Core's severity.
     */
    public fun status(row: ControlRow, live: Boolean = true, zone: ZoneId = ZoneId.systemDefault()): Status {
        if (!live) {
            return Status(
                title = ControlWords.text("Status not current"),
                text = ControlWords.text("FTW has not reported for a while."),
                proof = "",
                next = ControlWords.text("Waiting for a fresh report."),
                tone = Tone.STALE,
            )
        }
        val title = if (inverterLimit(row)) {
            ControlWords.text("Limited by the inverter")
        } else {
            ControlWords.text(reasonTitles[row.reason] ?: statusTitles[row.status] ?: "Checking")
        }
        val tone = when {
            row.severity == "alarm" -> Tone.ALARM
            row.severity == "warning" -> Tone.WARNING
            row.status == "following" -> Tone.OK
            else -> Tone.NEUTRAL
        }
        return Status(title = title, text = sentence(row, zone), proof = proof(row, zone), next = nextStep(row), tone = tone)
    }

    internal val confirmation: Map<String, Pair<String, StepState>> = mapOf(
        "no_site_meter" to ("No grid meter to compare with" to StepState.NONE),
        "independent_source_unknown" to ("The grid meter is not a separate sensor" to StepState.NONE),
        "not_controlling" to ("Not needed while FTW does not control it" to StepState.NONE),
        "device_response_unconfirmed" to ("Waits for the device’s measured response" to StepState.WAIT),
        "waiting_for_meter" to ("Waiting for fresh grid meter readings" to StepState.WAIT),
        "no_baseline" to ("Waiting for a clear change to compare" to StepState.WAIT),
        "readings_not_aligned" to ("Waiting for readings close enough in time" to StepState.WAIT),
        "flows_changing" to ("Other loads changed at the same time" to StepState.WAIT),
        "site_change_differs" to ("The grid change did not match; another load may have changed" to StepState.WAIT),
        "no_clear_change" to ("The change was too small to compare" to StepState.WAIT),
    )

    internal fun modeName(mode: String): String {
        if (mode == "manual") return ControlWords.text("manual")
        if (mode == "solar") return ControlWords.text("solar only")
        if (mode == "plan" || mode.startsWith("planner")) return ControlWords.text("plan")
        return if (mode.isEmpty()) "FTW" else mode.replace("_", " ")
    }

    /** How FTW knows: each step with its value and state. */
    public fun receipt(row: ControlRow, live: Boolean = true, zone: ZoneId = ZoneId.systemDefault()): List<Step> {
        val w = ControlWords
        val steps = mutableListOf<Step>()
        val at = { ms: Double? -> clock(ms, zone)?.let { " · $it" } ?: "" }
        val sent = row.sentW?.takeIf { it.isFinite() }
        val asked = row.requestedW
        if (asked != null && asked.isFinite() && sent != null && abs(asked - sent) > max(50.0, abs(sent) * 0.02)) {
            steps += Step(step = w.text("Asked"), value = "${flow(row, asked)} · ${modeName(row.mode)}", state = StepState.DONE)
        }
        steps += Step(
            step = w.text("Sent"),
            value = sent?.let { "${flow(row, it)}${at(row.commandAtMs)}" } ?: w.text("No command"),
            state = if (sent != null) StepState.DONE else StepState.NONE,
        )
        val failed = row.reason in listOf("command_failed", "command_unconfirmed", "default_failed")
        val accepted = row.evidence in listOf("accepted", "measured", "confirmed")
        val acceptedValue = when {
            failed -> w.text(reasonTitles[row.reason] ?: "")
            accepted ->
                if (live && row.readbackW?.isFinite() == true) {
                    w.format("%@ reports target %@", capital(noun(row)), flow(row, row.readbackW))
                } else {
                    w.text("The driver took the command")
                }
            else -> if (sent != null) w.text("Waiting for the driver") else "—"
        }
        val acceptedState = when {
            failed -> StepState.FAIL
            accepted -> StepState.DONE
            sent != null -> StepState.WAIT
            else -> StepState.NONE
        }
        steps += Step(step = w.text("Accepted"), value = acceptedValue, state = acceptedState)
        val measured = row.evidence in listOf("measured", "confirmed")
        val (measuredValue, measuredState) = when {
            !live -> w.text("Not current") to StepState.NONE
            measured -> "${flow(row, row.actualW)}${at(row.observedAtMs)}" to StepState.DONE
            row.readingsFresh == false -> w.text("No fresh readings") to (if (sent != null) StepState.FAIL else StepState.NONE)
            else -> if (sent != null) w.text("Waiting for fresh readings") to StepState.WAIT else "—" to StepState.NONE
        }
        steps += Step(step = w.text("Measured"), value = measuredValue, state = measuredState)
        val (why, state) = confirmation[row.siteConfirmation ?: ""] ?: ("Waiting for a clear change to compare" to StepState.WAIT)
        val (confirmedValue, confirmedState) = when {
            !live -> w.text("Not current") to StepState.NONE
            row.evidence == "confirmed" -> {
                val change = row.siteEvidence?.deviceChangeW?.let { if (it.isFinite()) w.format("a %@ change", power(it)) else null } ?: w.text("the change")
                "${w.format("The grid meter matched %@", change)}${at(row.confirmedAtMs)}" to StepState.DONE
            }
            else -> w.text(why) to state
        }
        steps += Step(step = w.text("Confirmed"), value = confirmedValue, state = confirmedState)
        return steps
    }

    /** Numbers for experts and support, as label and value. */
    public fun numbers(row: ControlRow, live: Boolean = true): List<Pair<String, String>> {
        if (!live) return emptyList()
        val w = ControlWords
        val out = mutableListOf<Pair<String, String>>()
        if (row.batterySoc?.isFinite() == true) out += w.text("Battery charge") to percent(row.batterySoc)
        row.toleranceW?.takeIf { it.isFinite() }?.let { out += w.text("Response tolerance") to "±${power(it)}" }
        if (row.requestedA?.isFinite() == true) out += w.text("Requested current") to amps(row.requestedA)
        if (row.pilotA?.isFinite() == true) out += w.text("Actual pilot current") to amps(row.pilotA)
        if (row.dynamicLimitA?.isFinite() == true) {
            out += w.text("Dynamic current setting") to amps(row.dynamicLimitA)
        } else if (row.offeredA?.isFinite() == true) {
            out += w.text("Reported current setting") to amps(row.offeredA)
        }
        if (row.deviceLimitA?.isFinite() == true) out += w.text("Charger limit") to amps(row.deviceLimitA)
        // A charger's limit, or a battery's learned current limit.
        if (row.limitA?.isFinite() == true) {
            out += when {
                row.kind == "battery" -> w.text("Battery current limit")
                row.limitedBy == "load_balancer" -> w.text("Load balancing allows")
                else -> w.text("Charger lets the car take")
            } to amps(row.limitA)
        }
        val e = row.siteEvidence ?: return out
        for ((label, v) in listOf("Grid before" to e.gridBeforeW, "Grid after" to e.gridAfterW)) {
            if (v != null && v.isFinite()) out += w.text(label) to w.format(if (v < 0) "%@ export" else "%@ import", power(v))
        }
        e.deviceChangeW?.takeIf { it.isFinite() }?.let { v ->
            val words = when (row.kind) {
                "pv" -> w.format(if (v < 0) "%@ more solar" else "%@ less solar", power(v))
                "ev" -> w.format(if (v < 0) "%@ less charging" else "%@ more charging", power(v))
                else -> w.format(if (v < 0) "%@ toward discharge" else "%@ toward charge", power(v))
            }
            out += w.text("Device change") to words
        }
        e.gridChangeW?.takeIf { it.isFinite() }?.let { v ->
            out += w.text("Grid change") to w.format(if (v < 0) "%@ toward export" else "%@ toward import", power(v))
        }
        for ((label, v) in listOf("Other measured change" to e.otherChangeW, "Unexplained change" to e.unexplainedChangeW)) {
            if (v != null && v.isFinite()) out += w.text(label) to w.format(if (v < 0) "%@ less drawn" else "%@ more drawn", power(v))
        }
        val n = e.samples
        if (n != null && n > 0) {
            out += w.text("Compared") to w.format("%@ readings over %@ s", n.toLong().toString(), (e.windowS ?: 0.0).rounded().toLong().toString())
        }
        e.toleranceW?.takeIf { it > 0 }?.let { out += w.text("Match tolerance") to "±${power(it)}" }
        if (e.unmeasured.isNotEmpty()) {
            val kinds = mapOf("battery" to "battery", "ev" to "car charger", "v2x_charger" to "car charger", "pv" to "solar", "meter" to "meter")
            val names = e.unmeasured.map { flow ->
                val parts = splitOnce(flow, ':')
                val kind = if (parts.size == 2) kinds[parts[1]] else null
                if (kind == null) parts.firstOrNull() ?: flow else "${parts[0]} (${w.text(kind)})"
            }
            out += w.text("Left in the background") to names.joinToString(", ")
        }
        val skew = e.maxSkewMs
        if (skew != null && skew.isFinite() && (e.samples ?: 0.0) > 0) out += w.text("Largest time gap") to "${skew.rounded().toLong()} ms"
        return out
    }

    /**
     * Swift's `split(separator:maxSplits: 1)`: at the first separator, with
     * empty pieces left out, which then do not count as a split.
     */
    private fun splitOnce(s: String, separator: Char): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < s.length) {
            if (s[i] == separator) {
                val appended = i > start
                if (appended) out += s.substring(start, i)
                start = i + 1
                if (appended && out.size == 1) break
            }
            i++
        }
        if (start < s.length) out += s.substring(start)
        return out
    }

    /** The answer for the whole home, over every row. */
    public fun summary(rows: List<ControlRow>, live: Boolean = true): Summary {
        val w = ControlWords
        if (!live) return Summary(title = w.text("Status not current"), tone = Tone.STALE)
        val alarms = rows.count { it.severity == "alarm" }
        val warnings = rows.count { it.severity == "warning" }
        if (alarms > 0) {
            return Summary(title = w.format(if (alarms == 1) "%@ device needs attention now" else "%@ devices need attention now", alarms.toString()), tone = Tone.ALARM)
        }
        if (warnings > 0) {
            return Summary(title = w.format(if (warnings == 1) "%@ device needs a look" else "%@ devices need a look", warnings.toString()), tone = Tone.WARNING)
        }
        // A box that only measures controls nothing, whatever a device row
        // says of itself; nor does one held back by its setup.
        if (measuresOnly(rows)) return Summary(title = w.text("FTW only measures"), tone = Tone.NEUTRAL)
        if (rows.any { it.reason.startsWith("setup_") }) return Summary(title = w.text("FTW is not in control"), tone = Tone.NEUTRAL)
        if (!rows.any { it.status != "not_controlled" }) return Summary(title = w.text("FTW controls no device right now"), tone = Tone.NEUTRAL)
        return Summary(title = AppWords.text("Yes, FTW is in control"), tone = Tone.OK)
    }

    /** The box is set to measure only: Core's `setup_measurement_only`. */
    public fun measuresOnly(rows: List<ControlRow>): Boolean = rows.any { it.reason == "setup_measurement_only" }
}

/**
 * The control sheet's words in the phone's language. Keyed by the box's
 * English, so a missing entry shows English rather than nothing; a test
 * fails on any word without Swedish.
 */
public object ControlWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: NodeWords.text(en) else en

    /** `%@` in order, replaced with ready text. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        // The sheet
        "Are we in control?" to "Har vi kontroll?",
        "How FTW knows" to "Så vet FTW",
        "Numbers" to "Siffror",
        "Status not current" to "Status inte aktuell",
        "FTW has not reported for a while." to "FTW har inte rapporterat på ett tag.",
        "Waiting for a fresh report." to "Väntar på en ny rapport.",
        "%@ device needs attention now" to "%@ enhet behöver åtgärdas nu",
        "%@ devices need attention now" to "%@ enheter behöver åtgärdas nu",
        "%@ device needs a look" to "%@ enhet behöver ses över",
        "%@ devices need a look" to "%@ enheter behöver ses över",
        "FTW controls no device right now" to "FTW styr ingen enhet just nu",
        "FTW only measures" to "FTW mäter bara",

        // Devices
        "battery" to "batteri", "charger" to "laddare", "solar" to "sol", "device" to "enhet",
        "the battery" to "batteriet", "the charger" to "laddaren", "the solar inverter" to "solväxelriktaren", "the device" to "enheten",
        "the battery’s" to "batteriets", "the charger’s" to "laddarens", "the solar inverter’s" to "solväxelriktarens", "the device’s" to "enhetens",
        "car charger" to "billaddare", "meter" to "mätare",

        // Small words
        "unknown" to "okänt",
        "the current" to "strömmen",
        "its current level" to "nuvarande nivå",
        "producing" to "producerar", "idle" to "vilar", "charging" to "laddar", "discharging" to "laddar ur",
        "%@ solar" to "%@ sol",
        "no charging" to "ingen laddning",
        "%@ charge" to "%@ laddning",
        "%@ discharge" to "%@ urladdning",
        "the new target" to "det nya målet",
        "a %@ cap" to "ett tak på %@",
        "as you asked" to "som du bad om",
        "from spare solar" to "från solöverskott",
        "as planned" to "enligt planen",
        "Plan and now" to "Planen och nu",
        "The plan: %@" to "Planen: %@",
        "charging %@" to "laddar %@",
        "discharging %@" to "laddar ur %@",
        "Now: %@" to "Nu: %@",
        "The plan said: charge %@" to "Planen sa: ladda %@",
        "The plan said: discharge %@" to "Planen sa: ladda ur %@",
        "The plan said: rest" to "Planen sa: vila",
        "%@, not as planned." to "%@, inte enligt planen.",
        "The sun gives %@; the forecast said %@." to "Solen ger %@, prognosen sa %@.",
        "The home uses %@; the forecast said %@." to "Huset drar %@, prognosen sa %@.",
        "The car takes %@; the plan said %@." to "Bilen tar %@, planen sa %@.",
        "You are holding the battery by hand." to "Du styr batteriet för hand.",
        "The battery cannot follow the plan right now." to "Batteriet kan inte följa planen just nu.",
        "FTW follows what the home and the sun do now, not the forecast." to "FTW följer det som händer nu, inte prognosen.",
        "The battery covers the home, so you buy less." to "Batteriet täcker huset, så du köper mindre.",
        "The battery gives only what the home needs." to "Batteriet ger bara det huset behöver.",
        "The battery charges with what is left over." to "Batteriet laddar med det som blir över.",
        "Nothing is left over to charge with." to "Inget blir över att ladda med.",
        "The battery rests." to "Batteriet vilar.",
        "as FTW asked" to "som FTW bad om",
        "manual" to "manuellt", "solar only" to "bara sol", "plan" to "plan",
        "two minutes" to "två minuter", "15 seconds" to "15 sekunder",

        // Status titles
        "Following FTW" to "Följer FTW", "Waiting" to "Väntar", "Limited" to "Begränsad", "Not following" to "Följer inte",
        "No contact" to "Ingen kontakt", "Not controlled by FTW" to "Styrs inte av FTW", "Checking" to "Kontrollerar",
        "Adjusting" to "Ställer om", "No command yet" to "Inget kommando än", "No car connected" to "Ingen bil ansluten",
        "Waiting for the plan" to "Väntar på planen", "Waiting for spare solar" to "Väntar på solöverskott", "Starting the charger" to "Startar laddaren",
        "Car is full" to "Bilen är full", "Car reached its limit" to "Bilen nådde sin gräns", "Car not taking power" to "Bilen tar inte emot ström",
        "Car stopped charging" to "Bilen slutade ladda",
        "Battery full" to "Batteriet är fullt", "Battery nearly full" to "Batteriet nästan fullt", "Battery nearly empty" to "Batteriet nästan tomt",
        "Limited by the battery" to "Begränsad av batteriet", "At its usual limit" to "Vid sin vanliga gräns", "On standby" to "I viloläge",
        "Limited by the inverter" to "Begränsad av växelriktaren",
        "Limited by FTW" to "Begränsad av FTW", "Limited by the main fuse" to "Begränsad av huvudsäkringen", "Waiting after a site power limit" to "Väntar efter en effektgräns",
        "Limited by the hourly import limit" to "Begränsad av timgränsen för import",
        "Limited by FTW’s charger setting" to "Begränsad av FTW:s laddarinställning", "Charger limit" to "Laddarens gräns", "Charger offers less current" to "Laddaren erbjuder mindre ström",
        "Limited by the charger’s load balancing" to "Begränsad av laddarens lastbalansering", "Limited by the charger" to "Begränsad av laddaren",
        "Charging on one phase" to "Laddar på en fas",
        "Device fault" to "Fel i enheten", "No fresh readings" to "Inga färska mätvärden", "Lost control" to "Tappade kontrollen",
        "Commands failing" to "Kommandon misslyckas", "Command not confirmed" to "Kommandot ej bekräftat", "Cannot hand back control" to "Kan inte lämna tillbaka styrningen",
        "No power reading" to "Ingen effektmätning", "Monitoring only" to "Bara övervakning", "Disabled" to "Avstängd", "Own control" to "Egen styrning",
        "Paused for safety" to "Pausad för säkerheten",

        // Sentences
        "Idle %@." to "Vilar %@.",
        "Charging %@ %@." to "Laddar %@ %@.",
        "Discharging %@ %@." to "Laddar ur %@ %@.",
        "Producing %@ %@." to "Producerar %@ %@.",
        "Producing %@, below %@." to "Producerar %@, under %@.",
        "Not charging: the car reports that it is full." to "Laddar inte: bilen säger att den är full.",
        "Not charging: the car reached its own charge limit." to "Laddar inte: bilen har nått sin egen laddgräns.",
        "The car is not asking for power right now." to "Bilen ber inte om ström just nu.",
        "The charger reports that the car finished or paused charging. That does not confirm the car’s level or its charge limit." to "Laddaren rapporterar att bilen slutade eller pausade laddningen. Det bekräftar inte bilens nivå eller dess laddgräns.",
        "Moving to %@. %@ usually responds within %@." to "Går mot %@. %@ svarar oftast inom %@.",
        "FTW has not sent a command since it started." to "FTW har inte skickat något kommando sedan start.",
        "Plug in a car to charge." to "Anslut en bil för att ladda.",
        "The plan has no charging in this period." to "Planen har ingen laddning i den här perioden.",
        "Charging starts when there is enough spare solar." to "Laddningen startar när solöverskottet räcker.",
        "FTW is waking the charger." to "FTW väcker laddaren.",
        "FTW paused charging at %@. Charging resumes at %@ or lower; discharging works as normal." to "FTW pausade laddningen vid %@. Laddningen fortsätter vid %@ eller lägre; urladdning fungerar som vanligt.",
        "Taking %@ of %@ at %@. A battery charges slower when it is nearly full." to "Tar %@ av %@ vid %@. Ett batteri laddar långsammare när det är nästan fullt.",
        "Giving %@ of %@ at %@. A battery limits discharge when it is nearly empty." to "Ger %@ av %@ vid %@. Ett batteri begränsar urladdningen när det är nästan tomt.",
        "The battery reports a limit below the %@ FTW asked for." to "Batteriet rapporterar en gräns under det FTW bad om: %@.",
        "The battery reports a limit below what FTW asked for." to "Batteriet rapporterar en gräns under det FTW bad om.",
        "The inverter reports that it can take only %@ more from the grid now. FTW asked for %@." to "Växelriktaren rapporterar att den bara kan ta %@ mer från nätet nu. FTW bad om %@.",
        "The inverter reports that it can take no more from the grid now. FTW asked for %@." to "Växelriktaren rapporterar att den inte kan ta mer från nätet nu. FTW bad om %@.",
        "The inverter reports that it can send only %@ more to the grid now. FTW asked for %@." to "Växelriktaren rapporterar att den bara kan skicka %@ mer till nätet nu. FTW bad om %@.",
        "The inverter reports that it can send no more to the grid now. FTW asked for %@." to "Växelriktaren rapporterar att den inte kan skicka mer till nätet nu. FTW bad om %@.",
        "The battery reports that it cannot charge now. FTW asked for %@." to "Batteriet rapporterar att det inte kan ladda nu. FTW bad om %@.",
        "The battery reports that it cannot discharge now. FTW asked for %@." to "Batteriet rapporterar att det inte kan ladda ur nu. FTW bad om %@.",
        "The battery reports that it can charge at most %@ now. FTW asked for %@." to "Batteriet rapporterar att det kan ladda högst %@ nu. FTW bad om %@.",
        "The battery reports that it can discharge at most %@ now. FTW asked for %@." to "Batteriet rapporterar att det kan ladda ur högst %@ nu. FTW bad om %@.",
        "The battery is at a limit it has shown before." to "Batteriet är vid en gräns det har visat förut.",
        "The inverter takes at most %@ from the grid, which leaves %@ for the battery." to "Växelriktaren tar högst %@ från nätet, vilket lämnar %@ åt batteriet.",
        "The inverter takes at most %@ from the grid." to "Växelriktaren tar högst %@ från nätet.",
        "The inverter sends at most %@ to the grid, which leaves %@ for the battery." to "Växelriktaren skickar högst %@ till nätet, vilket lämnar %@ åt batteriet.",
        "The inverter sends at most %@ to the grid." to "Växelriktaren skickar högst %@ till nätet.",
        "The battery charges at most %@ (%@ now)." to "Batteriet laddar högst %@ (%@ nu).",
        "The battery discharges at most %@ (%@ now)." to "Batteriet laddar ur högst %@ (%@ nu).",
        "The battery charges at most %@." to "Batteriet laddar högst %@.",
        "The battery discharges at most %@." to "Batteriet laddar ur högst %@.",
        "FTW has seen this %@ time since %@." to "FTW har sett det här %@ gång sedan %@.",
        "FTW has seen this %@ times since %@." to "FTW har sett det här %@ gånger sedan %@.",
        "Earlier it was %@." to "Tidigare låg gränsen på %@.",
        "Asked for %@, but %@ reports that it is on standby or starting up." to "Bad om %@, men %@ rapporterar viloläge eller uppstart.",
        "FTW’s safety limits set the target to %@." to "FTW:s säkerhetsgränser satte målet till %@.",
        "FTW lowered the rate to %@ to protect the main fuse." to "FTW sänkte till %@ för att skydda huvudsäkringen.",
        "FTW lowered the rate to %@ to keep this hour’s grid import within its limit." to "FTW sänkte till %@ för att hålla timmens import från nätet inom gränsen.",
        "FTW waits a moment after a site power limit before it raises the rate." to "FTW väntar en stund efter en effektgräns innan det höjer igen.",
        "The charger limit in FTW’s settings caps the rate." to "Laddargränsen i FTW:s inställningar begränsar takten.",
        "The charger’s own limit is %@, below the %@ FTW asked for." to "Laddarens egen gräns är %@, under de %@ som FTW bad om.",
        "The charger offers %@, below the %@ FTW asked for." to "Laddaren erbjuder %@, under de %@ som FTW bad om.",
        "The charger lets the car take %@, below the %@ FTW asked for." to "Laddaren låter bilen ta %@, under de %@ som FTW bad om.",
        "The charger signals %@ to the car, below the %@ FTW asked for, and the car takes %@. The charger does not say why." to "Laddaren signalerar %@ till bilen, under de %@ som FTW bad om, och bilen tar %@. Laddaren säger inte varför.",
        "%@ limits the charger to %@ with its load balancing. FTW asked for %@; the car takes %@." to "%@ begränsar laddaren till %@ med sin lastbalansering. FTW bad om %@; bilen tar %@.",
        "The charger’s load balancing limits it to %@. FTW asked for %@; the car takes %@." to "Laddarens lastbalansering begränsar den till %@. FTW bad om %@; bilen tar %@.",
        "one phase" to "en fas",
        "The car charges on %@ only, at most %@. FTW plans with what it takes." to "Bilen laddar bara på %@, som mest %@. FTW planerar med det den tar.",
        "The car charges on %@ only. FTW plans with what it takes." to "Bilen laddar bara på %@. FTW planerar med det den tar.",
        "Asked for %@, delivering %@." to "Bad om %@, levererar %@.",
        "Asked for %@, but it is %@ %@." to "Bad om %@, men den %@ %@.",
        "Asked for %@, but it delivers no power." to "Bad om %@, men den levererar ingen effekt.",
        "Asked to stay idle, but it is %@ %@." to "Ombedd att vila, men den %@ %@.",
        "%@ reports a target of %@, not the %@ FTW sent." to "%@ rapporterar målet %@, inte de %@ som FTW skickade.",
        "%@ reports a fault: %@." to "%@ rapporterar ett fel: %@.",
        "%@ reports a fault that stops control." to "%@ rapporterar ett fel som stoppar styrningen.",
        "FTW has no fresh readings from %@." to "FTW har inga färska mätvärden från %@.",
        "No usable readings from %@ since %@. FTW cannot see what its commands do." to "Inga användbara mätvärden från %@ sedan %@. FTW ser inte vad dess kommandon gör.",
        "No usable readings from %@. FTW cannot see what its commands do." to "Inga användbara mätvärden från %@. FTW ser inte vad dess kommandon gör.",
        "The last command to %@ failed. FTW keeps trying." to "Senaste kommandot till %@ misslyckades. FTW fortsätter försöka.",
        "The last command timed out. It may still have reached %@." to "Senaste kommandot tog för lång tid. Det kan ändå ha nått %@.",
        "FTW could not return %@ to its own mode, so it sends no other commands until it can." to "FTW kunde inte lämna tillbaka %@ till dess eget läge, så det skickar inga andra kommandon förrän det går.",
        "FTW has no power reading from %@ to compare with its command." to "FTW har ingen effektmätning från %@ att jämföra kommandot med.",
        "FTW reads %@ but does not control it." to "FTW läser av %@ men styr inte.",
        "This device is disabled in FTW’s settings." to "Enheten är avstängd i FTW:s inställningar.",
        "%@ runs its own mode. FTW is not sending commands." to "%@ kör sitt eget läge. FTW skickar inga kommandon.",
        "FTW stopped control because the grid meter readings are out of date." to "FTW stoppade styrningen eftersom elmätarens värden är för gamla.",
        "FTW stopped control because it lacks fresh phase currents for the main fuse check." to "FTW stoppade styrningen eftersom det saknar färska fasströmmar för säkringskontrollen.",
        "FTW is set to measure only, so it sends no commands." to "FTW är inställt på att bara mäta, så det skickar inga kommandon.",
        "The setup changed. FTW sends no commands until the box restarts." to "Inställningarna ändrades. FTW skickar inga kommandon förrän boxen startar om.",
        "FTW sends no commands until the grid meter confirms it is the one chosen in setup." to "FTW skickar inga kommandon förrän elmätaren bekräftar att den är den som valdes i inställningarna.",
        "The grid meter is not the one chosen in setup, so FTW sends no commands." to "Elmätaren är inte den som valdes i inställningarna, så FTW skickar inga kommandon.",
        "The box reports “%@”, which this version cannot describe." to "Boxen rapporterar ”%@”, som den här versionen inte kan beskriva.",

        // Next steps and proof
        "%@ has not said why. Check its app or display." to "%@ har inte sagt varför. Titta i dess app eller display.",
        "Another app or controller may be changing it." to "En annan app eller styrning kan ändra den.",
        "Check %@." to "Kontrollera %@.",
        "%@ usually starts again by itself. If it stays on standby, check its app or display." to "%@ brukar starta igen på egen hand. Om viloläget håller i sig, titta i dess app eller display.",
        "Check the connection to %@." to "Kontrollera anslutningen till %@.",
        "Check the grid meter’s connection." to "Kontrollera elmätarens anslutning.",
        "Raise the limit in the charger’s app if you want faster charging." to "Höj gränsen i laddarens app om du vill ladda snabbare.",
        "Check the charger’s load balancing and limits." to "Kontrollera laddarens lastbalansering och gränser.",
        "Look for an active limit in the charger’s app." to "Leta efter en aktiv gräns i laddarens app.",
        "If it happens often, compare the charger’s load balancing with the main fuse set in FTW." to "Händer det ofta, jämför laddarens lastbalansering med huvudsäkringen som är inställd i FTW.",
        "Check the car’s charge limit and schedule." to "Kontrollera bilens laddgräns och schema.",
        "Turn on control in the device settings if you want FTW to steer it." to "Slå på styrning i enhetens inställningar om du vill att FTW ska styra den.",
        "The grid meter confirmed this at %@." to "Elmätaren bekräftade det här kl. %@.",
        "Based on %@ own readings." to "Bygger på %@ egna mätvärden.",

        // How FTW knows
        "Asked" to "Begärt", "Sent" to "Skickat", "Accepted" to "Mottaget", "Measured" to "Mätt", "Confirmed" to "Bekräftat",
        "No command" to "Inget kommando",
        "%@ reports target %@" to "%@ rapporterar målet %@",
        "The driver took the command" to "Drivrutinen tog emot kommandot",
        "Waiting for the driver" to "Väntar på drivrutinen",
        "Not current" to "Inte aktuellt",
        "Waiting for fresh readings" to "Väntar på färska mätvärden",
        "a %@ change" to "en ändring på %@",
        "the change" to "ändringen",
        "The grid meter matched %@" to "Elmätaren stämde med %@",
        "No grid meter to compare with" to "Ingen elmätare att jämföra med",
        "The grid meter is not a separate sensor" to "Elmätaren är ingen separat givare",
        "Not needed while FTW does not control it" to "Behövs inte när FTW inte styr den",
        "Waits for the device’s measured response" to "Väntar på enhetens uppmätta svar",
        "Waiting for fresh grid meter readings" to "Väntar på färska värden från elmätaren",
        "Waiting for a clear change to compare" to "Väntar på en tydlig ändring att jämföra",
        "Waiting for readings close enough in time" to "Väntar på mätvärden nära nog i tid",
        "Other loads changed at the same time" to "Andra laster ändrades samtidigt",
        "The grid change did not match; another load may have changed" to "Ändringen mot nätet stämde inte; en annan last kan ha ändrats",
        "The change was too small to compare" to "Ändringen var för liten att jämföra",

        // Numbers
        "Battery charge" to "Batteriets laddning",
        "Response tolerance" to "Svarstolerans",
        "Requested current" to "Begärd ström",
        "Actual pilot current" to "Faktisk pilotström",
        "Dynamic current setting" to "Dynamisk ströminställning",
        "Reported current setting" to "Rapporterad ströminställning",
        "Load balancing allows" to "Lastbalanseringen tillåter",
        "Charger lets the car take" to "Laddaren låter bilen ta",
        "Battery current limit" to "Batteriets strömgräns",
        "Grid before" to "Nätet före",
        "Grid after" to "Nätet efter",
        "%@ export" to "%@ export",
        "%@ import" to "%@ import",
        "Device change" to "Enhetens ändring",
        "%@ more solar" to "%@ mer sol",
        "%@ less solar" to "%@ mindre sol",
        "%@ less charging" to "%@ mindre laddning",
        "%@ more charging" to "%@ mer laddning",
        "%@ toward discharge" to "%@ mot urladdning",
        "%@ toward charge" to "%@ mot laddning",
        "Grid change" to "Nätets ändring",
        "%@ toward export" to "%@ mot export",
        "%@ toward import" to "%@ mot import",
        "Other measured change" to "Annan uppmätt ändring",
        "Unexplained change" to "Oförklarad ändring",
        "%@ less drawn" to "%@ mindre uttag",
        "%@ more drawn" to "%@ mer uttag",
        "Compared" to "Jämfört",
        "%@ readings over %@ s" to "%@ mätvärden under %@ s",
        "Match tolerance" to "Matchningstolerans",
        "Left in the background" to "Kvar i bakgrunden",
        "Largest time gap" to "Största tidsglapp",

        // What happened: the box's journal
        "What happened" to "Det här hände",
        "The last 24 hours." to "Det senaste dygnet.",
        "The last 24 hours, newest only." to "Det senaste dygnet, bara de nyaste.",
        "Nothing needed a look in the last 24 hours." to "Inget behövde ses över det senaste dygnet.",
        "Show %@ more" to "Visa %@ till",
        "Your box didn’t answer. Open this again to ask." to "Boxen svarade inte. Öppna igen för att fråga.",
        "since %@" to "sedan %@",
        "yesterday %@" to "i går %@",
        "FTW is not in control" to "FTW styr inte",
        "FTW was not in control" to "FTW styrde inte",
        "the meter" to "mätaren", "the inverter" to "växelriktaren", "the car" to "bilen",
        "inverter" to "växelriktare", "car" to "bil",
        "%@ is not reporting." to "%@ rapporterar inte.",
        "%@ was not reporting." to "%@ rapporterade inte.",
        "%@ reported a fault: %@." to "%@ rapporterade ett fel: %@.",
        "%@ reported a fault." to "%@ rapporterade ett fel.",
        "Battery behind the plan" to "Batteriet efter planen",
        "Battery went the other way" to "Batteriet gick åt andra hållet",
        "Planned %@, delivered %@." to "Planerat %@, levererat %@.",
        "The plan’s quarter delivered less than planned." to "Kvarten levererade mindre än planerat.",
        "Asked for %@, delivered %@ on average." to "Bad om %@, levererade i snitt %@.",
        "Asked to stay idle, delivered %@ on average." to "Ombedd att vila, levererade i snitt %@.",
        "Asked for %@, produced %@ on average." to "Bad om %@, producerade i snitt %@.",
        "Notice sent" to "Notis skickad",
        "Notice not sent" to "Notisen skickades inte",
        "Notice not sent: %@" to "Notisen skickades inte: %@",
    )
}
