import Foundation
import FTWShared

/// One device function in Core's answer to "Are we in control?", from
/// `control_feedback` in GET /api/status. Core owns every verdict: status,
/// severity, evidence and reason. Missing numbers stay nil, never zero.
public struct ControlRow: Equatable, Sendable, Identifiable {
    public struct Comparison: Equatable, Sendable {
        public var deviceChangeW: Double?
        public var gridChangeW: Double?
        public var otherChangeW: Double?
        public var unexplainedChangeW: Double?
        public var gridBeforeW: Double?
        public var gridAfterW: Double?
        public var samples: Double?
        public var windowS: Double?
        public var toleranceW: Double?
        public var maxSkewMs: Double?
        public var unmeasured: [String] = []
    }

    public var driver: String
    public var kind: String
    public var mode: String
    public var status: String
    public var reason: String
    public var severity: String
    public var evidence: String
    public var readingsFresh: Bool?
    public var requestedW: Double?
    public var sentW: Double?
    public var readbackW: Double?
    public var actualW: Double?
    public var batterySoc: Double?
    public var chargeResumeSoc: Double?
    public var requestedA: Double?
    public var offeredA: Double?
    public var deviceLimitA: Double?
    /// The current the charger signals to the car now.
    public var pilotA: Double?
    public var dynamicLimitA: Double?
    /// The current the charger lets the car take now, when its driver
    /// reports it below the order; `limitedBy` names the cause when the
    /// driver shows it, and `make` the charger.
    public var limitA: Double?
    public var limitedBy: String?
    public var make: String?
    /// The one phase a one-phase car charges on under a three-phase order,
    /// and the most it takes there.
    public var chargingPhase: String?
    public var chargingPhaseMaxW: Double?
    public var toleranceW: Double?
    public var deviceReason: String?
    public var commandAtMs: Double?
    public var observedAtMs: Double?
    public var confirmedAtMs: Double?
    public var siteConfirmation: String?
    public var siteEvidence: Comparison?
    /// Whether a battery does what the plan meant for this quarter; nil on
    /// a box that does not compare.
    public var onPlan: Bool?
    /// What holds a battery that gives less than ordered (srcfl/ftw#2068):
    /// the limit in watts, the room a grid limit leaves the battery, what
    /// kind of limit it is (`grid_import`, `grid_export`, `battery_current`,
    /// `battery_power`, `battery_reported`; `inverter_import` and
    /// `inverter_export` from srcfl/ftw#2070, where `limitW` is the grid
    /// headroom the inverter has left), whether the device reported it
    /// (`device`) or Core learned it (`learned`), how many times and since
    /// when Core has seen it, and the learned level it replaced. A current
    /// limit is in `limitA`.
    public var limitW: Double?
    public var limitRoomW: Double?
    public var limitKind: String?
    public var limitSource: String?
    public var limitSeen: Double?
    public var limitSinceMs: Double?
    public var limitEarlierW: Double?

    public var id: String { "\(driver):\(kind)" }

    public init(driver: String, kind: String, mode: String = "", status: String, reason: String, severity: String = "info", evidence: String = "") {
        self.driver = driver
        self.kind = kind
        self.mode = mode
        self.status = status
        self.reason = reason
        self.severity = severity
        self.evidence = evidence
    }

    /// A row as the box sent it; nil for anything without a driver, a
    /// status and a reason.
    public init?(_ j: JSON) {
        guard let driver = j["driver"]?.string, let status = j["status"]?.string, let reason = j["reason"]?.string else { return nil }
        self.init(driver: driver, kind: j["kind"]?.string ?? "device", mode: j["mode"]?.string ?? "", status: status, reason: reason,
                  severity: j["severity"]?.string ?? "info", evidence: j["evidence"]?.string ?? "")
        readingsFresh = j["readings_fresh"]?.bool
        requestedW = j["requested_w"]?.number
        sentW = j["sent_w"]?.number
        readbackW = j["readback_w"]?.number
        actualW = j["actual_w"]?.number
        batterySoc = j["battery_soc"]?.number
        chargeResumeSoc = j["charge_resume_soc"]?.number
        requestedA = j["requested_a"]?.number
        offeredA = j["offered_a"]?.number
        deviceLimitA = j["device_limit_a"]?.number
        pilotA = j["pilot_a"]?.number
        dynamicLimitA = j["dynamic_limit_a"]?.number
        limitA = j["limit_a"]?.number
        limitedBy = j["limited_by"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        make = j["make"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        chargingPhase = j["charging_phase"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        chargingPhaseMaxW = j["charging_phase_max_w"]?.number
        toleranceW = j["tolerance_w"]?.number
        deviceReason = j["device_reason"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        commandAtMs = j["command_at_ms"]?.number.flatMap { $0 > 0 ? $0 : nil }
        observedAtMs = j["observed_at_ms"]?.number.flatMap { $0 > 0 ? $0 : nil }
        confirmedAtMs = j["confirmed_at_ms"]?.number.flatMap { $0 > 0 ? $0 : nil }
        siteConfirmation = j["site_confirmation"]?.string
        onPlan = j["on_plan"]?.bool
        limitW = j["limit_w"]?.number
        limitRoomW = j["limit_room_w"]?.number
        limitKind = j["limit_kind"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        limitSource = j["limit_source"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        limitSeen = j["limit_seen"]?.number
        limitSinceMs = j["limit_since_ms"]?.number.flatMap { $0 > 0 ? $0 : nil }
        limitEarlierW = j["limit_earlier_w"]?.number
        if let e = j["site_evidence"], e.object != nil {
            siteEvidence = Comparison(
                deviceChangeW: e["device_change_w"]?.number, gridChangeW: e["grid_change_w"]?.number,
                otherChangeW: e["other_change_w"]?.number, unexplainedChangeW: e["unexplained_change_w"]?.number,
                gridBeforeW: e["grid_before_w"]?.number, gridAfterW: e["grid_after_w"]?.number,
                samples: e["samples"]?.number, windowS: e["window_s"]?.number, toleranceW: e["tolerance_w"]?.number,
                maxSkewMs: e["max_skew_ms"]?.number, unmeasured: e["unmeasured_flows"]?.array?.compactMap(\.string) ?? []
            )
        }
    }

    /// Every row in a status document.
    public static func rows(_ status: JSON?) -> [ControlRow] {
        status?["control_feedback"]?.array?.compactMap(ControlRow.init) ?? []
    }
}

/// Core's control feedback in words: the box's web/control-feedback.js, so
/// the phone says what the box's own page says. This only picks words and
/// marks; it never decides a status of its own.
public enum ControlFeedback {
    public enum Tone: Equatable, Sendable { case ok, neutral, warning, alarm, stale }

    public struct Status: Equatable, Sendable {
        public let title: String
        public let text: String
        /// How Core knows, in one sentence; empty when there is none.
        public let proof: String
        /// What the owner can do; empty when there is nothing.
        public let next: String
        public let tone: Tone
    }

    public enum StepState: Equatable, Sendable { case done, wait, fail, none }

    public struct Step: Equatable, Sendable, Identifiable {
        public let step: String
        public let value: String
        public let state: StepState
        public var id: String { step }
    }

    public struct Summary: Equatable, Sendable {
        public let title: String
        public let tone: Tone
    }

    // MARK: Small words

    /// "2.2 kW", "640 W", "0 W": the box's own rounding, in the language's
    /// decimal.
    public static func power(_ watts: Double?) -> String {
        guard let watts, watts.isFinite else { return ControlWords.text("unknown") }
        let size = abs(watts)
        if size < 1 { return "0 W" }
        // Halves round up, as the page's toFixed(1) does.
        return size >= 1000 ? "\(AppWords.decimal(String(format: "%.1f", (size / 100).rounded() / 10))) kW" : "\(Int(size.rounded())) W"
    }

    static func amps(_ a: Double?) -> String {
        guard let a, a.isFinite else { return ControlWords.text("the current") }
        return "\(Int(a.rounded())) A"
    }

    static func percent(_ soc: Double?) -> String {
        guard let soc, soc.isFinite else { return ControlWords.text("its current level") }
        return "\(Int((soc * 100).rounded()))\u{00A0}%"
    }

    static func clock(_ ms: Double?, _ zone: TimeZone) -> String? {
        guard let ms, ms > 0 else { return nil }
        return AppWords.clock(ms, zone: zone)
    }

    /// The device as a noun with its article: "the battery", "batteriet".
    static func noun(_ row: ControlRow) -> String {
        switch row.kind {
        case "battery": return ControlWords.text("the battery")
        case "ev", "v2x_charger": return ControlWords.text("the charger")
        case "pv": return ControlWords.text("the solar inverter")
        default: return ControlWords.text("the device")
        }
    }

    /// "the battery’s", "batteriets".
    static func owner(_ row: ControlRow) -> String {
        switch row.kind {
        case "battery": return ControlWords.text("the battery’s")
        case "ev", "v2x_charger": return ControlWords.text("the charger’s")
        case "pv": return ControlWords.text("the solar inverter’s")
        default: return ControlWords.text("the device’s")
        }
    }

    /// What the device is in a list: "battery", "charger".
    public static func kind(_ row: ControlRow) -> String {
        switch row.kind {
        case "battery": return ControlWords.text("battery")
        case "ev", "v2x_charger": return ControlWords.text("charger")
        case "pv": return ControlWords.text("solar")
        default: return ControlWords.text("device")
        }
    }

    static func capital(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }

    /// Site convention: positive power is drawn into the site.
    static func doing(_ row: ControlRow, _ watts: Double?) -> String {
        ControlWords.text(doingKey(row, watts))
    }

    /// The English word, for choosing a sentence.
    static func doingKey(_ row: ControlRow, _ watts: Double?) -> String {
        if row.kind == "pv" { return "producing" }
        guard let watts, watts.isFinite, abs(watts) >= 100 else { return "idle" }
        return watts > 0 ? "charging" : "discharging"
    }

    /// "2.2 kW discharge", "640 W solar", "idle".
    public static func flow(_ row: ControlRow, _ watts: Double?) -> String {
        guard let watts, watts.isFinite else { return ControlWords.text("unknown") }
        if row.kind == "pv" { return ControlWords.format("%@ solar", power(watts)) }
        if abs(watts) < 100 { return ControlWords.text(row.kind == "ev" ? "no charging" : "idle") }
        return ControlWords.format(watts > 0 ? "%@ charge" : "%@ discharge", power(watts))
    }

    static func target(_ row: ControlRow) -> String {
        guard let sent = row.sentW, sent.isFinite else { return ControlWords.text("the new target") }
        return row.kind == "pv" ? ControlWords.format("a %@ cap", power(sent)) : flow(row, sent)
    }

    static func source(_ row: ControlRow) -> String {
        if row.mode == "manual" { return ControlWords.text("as you asked") }
        if row.mode == "solar" { return ControlWords.text("from spare solar") }
        // A battery's row says "as planned" only when Core says it is.
        if row.kind == "battery" { return ControlWords.text(row.onPlan == true ? "as planned" : "as FTW asked") }
        if row.mode == "plan" || row.mode.hasPrefix("planner") { return ControlWords.text("as planned") }
        return ControlWords.text("as FTW asked")
    }

    static let statusTitles: [String: String] = [
        "following": "Following FTW", "waiting": "Waiting", "limited": "Limited", "not_following": "Not following",
        "no_contact": "No contact", "not_controlled": "Not controlled by FTW",
    ]

    /// A reason's title replaces the status word when the word alone says
    /// too little.
    static let reasonTitles: [String: String] = [
        "waiting_response": "Adjusting", "no_command": "No command yet", "not_connected": "No car connected",
        "no_plan_budget": "Waiting for the plan", "pv_surplus_pause": "Waiting for spare solar", "wake_kick": "Starting the charger",
        "vehicle_complete": "Car is full", "vehicle_limit_completion": "Car reached its limit", "vehicle_not_requesting": "Car not taking power",
        "vehicle_declined": "Car stopped charging",
        "battery_full": "Battery full", "battery_nearly_full": "Battery nearly full", "battery_nearly_empty": "Battery nearly empty",
        "battery_limit": "Limited by the battery", "learned_limit": "At its usual limit", "device_standby": "On standby",
        "core_limit": "Limited by FTW", "fuse_limit": "Limited by the main fuse", "fuse_cooldown": "Waiting after a site power limit",
        "import_limit": "Limited by the hourly import limit",
        "charger_limit": "Limited by FTW’s charger setting", "device_limit": "Charger limit", "offered_current_lower": "Charger offers less current",
        "load_balancer_limit": "Limited by the charger’s load balancing", "charger_pilot_limit": "Limited by the charger",
        "one_phase": "Charging on one phase",
        "device_fault": "Device fault", "telemetry_stale": "No fresh readings", "readings_lost": "Lost control",
        "command_failed": "Commands failing", "command_unconfirmed": "Command not confirmed", "default_failed": "Cannot hand back control",
        "response_unknown": "No power reading", "observe_only": "Monitoring only", "disabled": "Disabled", "device_control": "Own control",
        "site_meter_stale": "Paused for safety", "site_phase_currents_stale": "Paused for safety",
    ]

    // MARK: The answer

    static func sentence(_ row: ControlRow, _ zone: TimeZone) -> String {
        let name = noun(row), actual = row.actualW
        let w = ControlWords.self
        switch row.reason {
        case "power_observed", "plan", "manual_hold", "pv_surplus", "idle":
            switch doingKey(row, actual) {
            case "idle": return w.format("Idle %@.", source(row))
            case "charging": return w.format("Charging %@ %@.", power(actual), source(row))
            case "discharging": return w.format("Discharging %@ %@.", power(actual), source(row))
            default: return w.format("Producing %@ %@.", power(actual), source(row))
            }
        case "solar_below_ceiling": return w.format("Producing %@, below %@.", power(actual), target(row))
        case "vehicle_complete": return w.text("Not charging: the car reports that it is full.")
        case "vehicle_limit_completion": return w.text("Not charging: the car reached its own charge limit.")
        case "vehicle_not_requesting": return w.text("The car is not asking for power right now.")
        case "vehicle_declined": return w.text("The charger reports that the car finished or paused charging. That does not confirm the car’s level or its charge limit.")
        case "waiting_response":
            return w.format("Moving to %@. %@ usually responds within %@.", target(row), capital(name), w.text(row.kind == "ev" ? "two minutes" : "15 seconds"))
        case "no_command": return w.text("FTW has not sent a command since it started.")
        case "not_connected": return w.text("Plug in a car to charge.")
        case "no_plan_budget": return w.text("The plan has no charging in this period.")
        case "pv_surplus_pause": return w.text("Charging starts when there is enough spare solar.")
        case "wake_kick": return w.text("FTW is waking the charger.")
        case "battery_full":
            return w.format("FTW paused charging at %@. Charging resumes at %@ or lower; discharging works as normal.", percent(row.batterySoc), percent(row.chargeResumeSoc))
        case "battery_nearly_full":
            return w.format("Taking %@ of %@ at %@. A battery charges slower when it is nearly full.", power(actual), power(row.sentW), percent(row.batterySoc))
        case "battery_nearly_empty":
            return w.format("Giving %@ of %@ at %@. A battery limits discharge when it is nearly empty.", power(actual), power(row.sentW), percent(row.batterySoc))
        case "battery_limit": return batteryLimit(row)
        case "learned_limit": return learnedLimit(row, zone)
        case "device_standby": return w.format("Asked for %@, but %@ reports that it is on standby or starting up.", target(row), name)
        case "core_limit": return w.format("FTW’s safety limits set the target to %@.", target(row))
        case "fuse_limit": return w.format("FTW lowered the rate to %@ to protect the main fuse.", target(row))
        case "import_limit": return w.format("FTW lowered the rate to %@ to keep this hour’s grid import within its limit.", target(row))
        case "fuse_cooldown": return w.text("FTW waits a moment after a site power limit before it raises the rate.")
        case "charger_limit": return w.text("The charger limit in FTW’s settings caps the rate.")
        case "device_limit": return w.format("The charger’s own limit is %@, below the %@ FTW asked for.", amps(row.deviceLimitA), amps(row.requestedA))
        case "offered_current_lower":
            // The driver's own limit explains the lower current, unless the
            // offer itself is already lower than the order.
            if row.limitA?.isFinite == true, !offerBelowOrder(row) {
                return w.format("The charger lets the car take %@, below the %@ FTW asked for.", amps(row.limitA), amps(row.requestedA))
            }
            return w.format("The charger offers %@, below the %@ FTW asked for.", amps(row.offeredA), amps(row.requestedA))
        case "charger_pilot_limit":
            return w.format("The charger signals %@ to the car, below the %@ FTW asked for, and the car takes %@. The charger does not say why.", amps(row.pilotA), amps(row.requestedA), power(actual))
        case "load_balancer_limit":
            if let make = row.make {
                return w.format("%@ limits the charger to %@ with its load balancing. FTW asked for %@; the car takes %@.", make, amps(row.limitA), amps(row.requestedA), power(actual))
            }
            return w.format("The charger’s load balancing limits it to %@. FTW asked for %@; the car takes %@.", amps(row.limitA), amps(row.requestedA), power(actual))
        case "one_phase":
            let phase = row.chargingPhase ?? w.text("one phase")
            if let most = row.chargingPhaseMaxW, most.isFinite {
                return w.format("The car charges on %@ only, at most %@. FTW plans with what it takes.", phase, power(most))
            }
            return w.format("The car charges on %@ only. FTW plans with what it takes.", phase)
        case "power_below_target", "power_above_target": return w.format("Asked for %@, delivering %@.", target(row), power(actual))
        case "power_wrong_direction": return w.format("Asked for %@, but it is %@ %@.", target(row), doing(row, actual), power(actual))
        case "no_power_response": return w.format("Asked for %@, but it delivers no power.", target(row))
        case "power_while_idle": return w.format("Asked to stay idle, but it is %@ %@.", doing(row, actual), power(actual))
        case "setpoint_changed": return w.format("%@ reports a target of %@, not the %@ FTW sent.", capital(name), flow(row, row.readbackW), target(row))
        case "device_fault":
            if let why = row.deviceReason { return w.format("%@ reports a fault: %@.", capital(name), why) }
            return w.format("%@ reports a fault that stops control.", capital(name))
        case "telemetry_stale": return w.format("FTW has no fresh readings from %@.", name)
        case "readings_lost":
            if let at = clock(row.observedAtMs, zone) {
                return w.format("No usable readings from %@ since %@. FTW cannot see what its commands do.", name, at)
            }
            return w.format("No usable readings from %@. FTW cannot see what its commands do.", name)
        case "command_failed": return w.format("The last command to %@ failed. FTW keeps trying.", name)
        case "command_unconfirmed": return w.format("The last command timed out. It may still have reached %@.", name)
        case "default_failed": return w.format("FTW could not return %@ to its own mode, so it sends no other commands until it can.", name)
        case "response_unknown": return w.format("FTW has no power reading from %@ to compare with its command.", name)
        case "observe_only": return w.format("FTW reads %@ but does not control it.", name)
        case "disabled": return w.text("This device is disabled in FTW’s settings.")
        case "device_control": return w.format("%@ runs its own mode. FTW is not sending commands.", capital(name))
        case "site_meter_stale": return w.text("FTW stopped control because the grid meter readings are out of date.")
        case "site_phase_currents_stale": return w.text("FTW stopped control because it lacks fresh phase currents for the main fuse check.")
        // Why the site may not dispatch, from the box's setup.
        case "setup_measurement_only": return w.text("FTW is set to measure only, so it sends no commands.")
        case "setup_restart_required": return w.text("The setup changed. FTW sends no commands until the box restarts.")
        case "setup_meter_identity_unconfirmed": return w.text("FTW sends no commands until the grid meter confirms it is the one chosen in setup.")
        case "setup_meter_identity_changed": return w.text("The grid meter is not the one chosen in setup, so FTW sends no commands.")
        default: return w.format("The box reports “%@”, which this version cannot describe.", row.reason)
        }
    }

    /// Whether FTW asked the battery to discharge: the way its limit holds.
    static func discharges(_ row: ControlRow) -> Bool {
        guard let sent = row.sentW, sent.isFinite else { return false }
        return sent < 0
    }

    /// "8 Nov", "8 nov": the household's day.
    static func day(_ ms: Double?, _ zone: TimeZone) -> String? {
        guard let ms, ms.isFinite, ms > 0 else { return nil }
        let c = ZoneClock.of(zone).calendar.dateComponents([.day, .month], from: Date(timeIntervalSince1970: ms / 1000))
        guard let d = c.day, let m = c.month, (1...12).contains(m) else { return nil }
        return "\(d) \(AppWords.text(AppWords.monthLabels[m - 1]))"
    }

    /// A limit the device reports now: the battery's own, or its inverter's
    /// grid headroom in the order's direction (srcfl/ftw#2070).
    static func inverterLimit(_ row: ControlRow) -> Bool {
        row.reason == "battery_limit" && (row.limitKind == "inverter_import" || row.limitKind == "inverter_export")
    }

    /// A limit the battery or its inverter reports now, which it delivers.
    static func batteryLimit(_ row: ControlRow) -> String {
        let w = ControlWords.self
        if inverterLimit(row) {
            // `limitW` is the headroom left; none reported is none left.
            let more = row.limitW.flatMap { $0.isFinite && $0 >= 1 ? power($0) : nil }
            switch (row.limitKind == "inverter_import", more) {
            case (true, let more?): return w.format("The inverter reports that it can take only %@ more from the grid now. FTW asked for %@.", more, target(row))
            case (true, nil): return w.format("The inverter reports that it can take no more from the grid now. FTW asked for %@.", target(row))
            case (false, let more?): return w.format("The inverter reports that it can send only %@ more to the grid now. FTW asked for %@.", more, target(row))
            case (false, nil): return w.format("The inverter reports that it can send no more to the grid now. FTW asked for %@.", target(row))
            }
        }
        guard let limit = row.limitW, limit.isFinite else {
            guard row.sentW?.isFinite == true else { return w.text("The battery reports a limit below what FTW asked for.") }
            return w.format("The battery reports a limit below the %@ FTW asked for.", target(row))
        }
        let out = discharges(row)
        if abs(limit) < 1 {
            if out { return w.format("The battery reports that it cannot discharge now. FTW asked for %@.", target(row)) }
            return w.format("The battery reports that it cannot charge now. FTW asked for %@.", target(row))
        }
        if out { return w.format("The battery reports that it can discharge at most %@ now. FTW asked for %@.", power(limit), target(row)) }
        return w.format("The battery reports that it can charge at most %@ now. FTW asked for %@.", power(limit), target(row))
    }

    /// A limit the battery has shown on more than one day, so its shortfall
    /// is what it does, not a fault. Core says what holds it; a number it
    /// left out stays out.
    static func learnedLimit(_ row: ControlRow, _ zone: TimeZone) -> String {
        let w = ControlWords.self
        var seen = ""
        if let n = row.limitSeen, n.isFinite, n > 0, let since = day(row.limitSinceMs, zone) {
            let count = String(Int(n.rounded()))
            seen = " " + (count == "1" ? w.format("FTW has seen this %@ time since %@.", count, since) : w.format("FTW has seen this %@ times since %@.", count, since))
        }
        let watts = row.limitW.flatMap { $0.isFinite ? $0 : nil }
        let amps = row.limitA.flatMap { $0.isFinite ? $0 : nil }
        guard row.limitKind == "battery_current" ? amps != nil : watts != nil else {
            return w.text("The battery is at a limit it has shown before.") + seen
        }
        let earlier = row.limitEarlierW.flatMap { $0.isFinite ? " " + w.format("Earlier it was %@.", power($0)) : nil } ?? ""
        let room = row.limitRoomW.flatMap { $0.isFinite ? power($0) : nil }
        let out = discharges(row)
        let held: String
        switch row.limitKind {
        case "grid_import":
            if let room { held = w.format("The inverter takes at most %@ from the grid, which leaves %@ for the battery.", power(watts), room) }
            else { held = w.format("The inverter takes at most %@ from the grid.", power(watts)) }
        case "grid_export":
            if let room { held = w.format("The inverter sends at most %@ to the grid, which leaves %@ for the battery.", power(watts), room) }
            else { held = w.format("The inverter sends at most %@ to the grid.", power(watts)) }
        case "battery_current":
            let most = Self.amps(amps)
            if let watts, out { held = w.format("The battery discharges at most %@ (%@ now).", most, power(watts)) }
            else if let watts { held = w.format("The battery charges at most %@ (%@ now).", most, power(watts)) }
            else if out { held = w.format("The battery discharges at most %@.", most) }
            else { held = w.format("The battery charges at most %@.", most) }
        default:
            if out { held = w.format("The battery discharges at most %@.", power(watts)) }
            else { held = w.format("The battery charges at most %@.", power(watts)) }
        }
        return held + seen + earlier
    }

    static func nextStep(_ row: ControlRow) -> String {
        let name = noun(row)
        let w = ControlWords.self
        switch row.reason {
        case "power_below_target", "power_above_target", "power_wrong_direction", "no_power_response", "power_while_idle":
            return w.format("%@ has not said why. Check its app or display.", capital(name))
        case "setpoint_changed": return w.text("Another app or controller may be changing it.")
        case "device_fault": return w.format("Check %@.", name)
        case "device_standby": return w.format("%@ usually starts again by itself. If it stays on standby, check its app or display.", capital(name))
        case "telemetry_stale", "readings_lost", "command_failed", "default_failed": return w.format("Check the connection to %@.", name)
        case "site_meter_stale", "site_phase_currents_stale": return w.text("Check the grid meter’s connection.")
        case "device_limit": return w.text("Raise the limit in the charger’s app if you want faster charging.")
        case "offered_current_lower": return w.text("Check the charger’s load balancing and limits.")
        case "charger_pilot_limit": return w.text("Look for an active limit in the charger’s app.")
        case "load_balancer_limit": return w.text("If it happens often, compare the charger’s load balancing with the main fuse set in FTW.")
        case "vehicle_declined": return w.text("Check the car’s charge limit and schedule.")
        case "observe_only": return w.text("Turn on control in the device settings if you want FTW to steer it.")
        default: return ""
        }
    }

    /// The charger offers less than FTW ordered, by more than rounding.
    static func offerBelowOrder(_ row: ControlRow) -> Bool {
        guard let offered = row.offeredA, offered.isFinite, let asked = row.requestedA, asked.isFinite else { return false }
        return offered + 0.5 < asked
    }

    static func proof(_ row: ControlRow, _ zone: TimeZone) -> String {
        if row.evidence == "confirmed", let at = clock(row.confirmedAtMs, zone) { return ControlWords.format("The grid meter confirmed this at %@.", at) }
        if row.evidence == "measured", row.status == "following" { return ControlWords.format("Based on %@ own readings.", owner(row)) }
        return ""
    }

    /// One answer per device function: a title, one sentence and, when the
    /// owner can act, the next step. The tone follows Core's severity.
    public static func status(_ row: ControlRow, live: Bool = true, zone: TimeZone = .current) -> Status {
        guard live else {
            return Status(title: ControlWords.text("Status not current"), text: ControlWords.text("FTW has not reported for a while."), proof: "", next: ControlWords.text("Waiting for a fresh report."), tone: .stale)
        }
        let title = inverterLimit(row) ? ControlWords.text("Limited by the inverter")
            : ControlWords.text(reasonTitles[row.reason] ?? statusTitles[row.status] ?? "Checking")
        let tone: Tone = row.severity == "alarm" ? .alarm : row.severity == "warning" ? .warning : row.status == "following" ? .ok : .neutral
        return Status(title: title, text: sentence(row, zone), proof: proof(row, zone), next: nextStep(row), tone: tone)
    }

    static let confirmation: [String: (String, StepState)] = [
        "no_site_meter": ("No grid meter to compare with", .none),
        "independent_source_unknown": ("The grid meter is not a separate sensor", .none),
        "not_controlling": ("Not needed while FTW does not control it", .none),
        "device_response_unconfirmed": ("Waits for the device’s measured response", .wait),
        "waiting_for_meter": ("Waiting for fresh grid meter readings", .wait),
        "no_baseline": ("Waiting for a clear change to compare", .wait),
        "readings_not_aligned": ("Waiting for readings close enough in time", .wait),
        "flows_changing": ("Other loads changed at the same time", .wait),
        "site_change_differs": ("The grid change did not match; another load may have changed", .wait),
        "no_clear_change": ("The change was too small to compare", .wait),
    ]

    static func modeName(_ mode: String) -> String {
        if mode == "manual" { return ControlWords.text("manual") }
        if mode == "solar" { return ControlWords.text("solar only") }
        if mode == "plan" || mode.hasPrefix("planner") { return ControlWords.text("plan") }
        return mode.isEmpty ? "FTW" : mode.replacingOccurrences(of: "_", with: " ")
    }

    /// How FTW knows: each step with its value and state.
    public static func receipt(_ row: ControlRow, live: Bool = true, zone: TimeZone = .current) -> [Step] {
        let w = ControlWords.self
        var steps = [Step]()
        let at = { (ms: Double?) in clock(ms, zone).map { " · \($0)" } ?? "" }
        let sent = row.sentW.flatMap { $0.isFinite ? $0 : nil }
        if let asked = row.requestedW, asked.isFinite, let sent, abs(asked - sent) > max(50, abs(sent) * 0.02) {
            steps.append(Step(step: w.text("Asked"), value: "\(flow(row, asked)) · \(modeName(row.mode))", state: .done))
        }
        steps.append(Step(step: w.text("Sent"), value: sent.map { "\(flow(row, $0))\(at(row.commandAtMs))" } ?? w.text("No command"), state: sent != nil ? .done : .none))
        let failed = ["command_failed", "command_unconfirmed", "default_failed"].contains(row.reason)
        let accepted = ["accepted", "measured", "confirmed"].contains(row.evidence)
        let acceptedValue: String
        if failed {
            acceptedValue = w.text(reasonTitles[row.reason] ?? "")
        } else if accepted {
            acceptedValue = live && row.readbackW?.isFinite == true ? w.format("%@ reports target %@", capital(noun(row)), flow(row, row.readbackW)) : w.text("The driver took the command")
        } else {
            acceptedValue = sent != nil ? w.text("Waiting for the driver") : "—"
        }
        steps.append(Step(step: w.text("Accepted"), value: acceptedValue, state: failed ? .fail : accepted ? .done : sent != nil ? .wait : .none))
        let measured = ["measured", "confirmed"].contains(row.evidence)
        let measuredValue: String
        let measuredState: StepState
        if !live {
            (measuredValue, measuredState) = (w.text("Not current"), .none)
        } else if measured {
            (measuredValue, measuredState) = ("\(flow(row, row.actualW))\(at(row.observedAtMs))", .done)
        } else if row.readingsFresh == false {
            (measuredValue, measuredState) = (w.text("No fresh readings"), sent != nil ? .fail : .none)
        } else {
            (measuredValue, measuredState) = sent != nil ? (w.text("Waiting for fresh readings"), .wait) : ("—", .none)
        }
        steps.append(Step(step: w.text("Measured"), value: measuredValue, state: measuredState))
        let (why, state) = confirmation[row.siteConfirmation ?? ""] ?? ("Waiting for a clear change to compare", .wait)
        let confirmedValue: String
        let confirmedState: StepState
        if !live {
            (confirmedValue, confirmedState) = (w.text("Not current"), .none)
        } else if row.evidence == "confirmed" {
            let change = row.siteEvidence?.deviceChangeW.flatMap { $0.isFinite ? w.format("a %@ change", power($0)) : nil } ?? w.text("the change")
            (confirmedValue, confirmedState) = ("\(w.format("The grid meter matched %@", change))\(at(row.confirmedAtMs))", .done)
        } else {
            (confirmedValue, confirmedState) = (w.text(why), state)
        }
        steps.append(Step(step: w.text("Confirmed"), value: confirmedValue, state: confirmedState))
        return steps
    }

    /// Numbers for experts and support, as label and value.
    public static func numbers(_ row: ControlRow, live: Bool = true) -> [(String, String)] {
        guard live else { return [] }
        let w = ControlWords.self
        var out = [(String, String)]()
        if row.batterySoc?.isFinite == true { out.append((w.text("Battery charge"), percent(row.batterySoc))) }
        if let t = row.toleranceW, t.isFinite { out.append((w.text("Response tolerance"), "±\(power(t))")) }
        if row.requestedA?.isFinite == true { out.append((w.text("Requested current"), amps(row.requestedA))) }
        if row.pilotA?.isFinite == true { out.append((w.text("Actual pilot current"), amps(row.pilotA))) }
        if row.dynamicLimitA?.isFinite == true {
            out.append((w.text("Dynamic current setting"), amps(row.dynamicLimitA)))
        } else if row.offeredA?.isFinite == true {
            out.append((w.text("Reported current setting"), amps(row.offeredA)))
        }
        if row.deviceLimitA?.isFinite == true { out.append((w.text("Charger limit"), amps(row.deviceLimitA))) }
        // A charger's limit, or a battery's learned current limit.
        if row.limitA?.isFinite == true {
            let label = row.kind == "battery" ? w.text("Battery current limit")
                : w.text(row.limitedBy == "load_balancer" ? "Load balancing allows" : "Charger lets the car take")
            out.append((label, amps(row.limitA)))
        }
        guard let e = row.siteEvidence else { return out }
        for (label, v) in [("Grid before", e.gridBeforeW), ("Grid after", e.gridAfterW)] {
            if let v, v.isFinite { out.append((w.text(label), w.format(v < 0 ? "%@ export" : "%@ import", power(v)))) }
        }
        if let v = e.deviceChangeW, v.isFinite {
            let words: String
            switch row.kind {
            case "pv": words = w.format(v < 0 ? "%@ more solar" : "%@ less solar", power(v))
            case "ev": words = w.format(v < 0 ? "%@ less charging" : "%@ more charging", power(v))
            default: words = w.format(v < 0 ? "%@ toward discharge" : "%@ toward charge", power(v))
            }
            out.append((w.text("Device change"), words))
        }
        if let v = e.gridChangeW, v.isFinite { out.append((w.text("Grid change"), w.format(v < 0 ? "%@ toward export" : "%@ toward import", power(v)))) }
        for (label, v) in [("Other measured change", e.otherChangeW), ("Unexplained change", e.unexplainedChangeW)] {
            if let v, v.isFinite { out.append((w.text(label), w.format(v < 0 ? "%@ less drawn" : "%@ more drawn", power(v)))) }
        }
        if let n = e.samples, n > 0 {
            out.append((w.text("Compared"), w.format("%@ readings over %@ s", String(Int(n)), String(Int((e.windowS ?? 0).rounded())))))
        }
        if let t = e.toleranceW, t > 0 { out.append((w.text("Match tolerance"), "±\(power(t))")) }
        if !e.unmeasured.isEmpty {
            let kinds = ["battery": "battery", "ev": "car charger", "v2x_charger": "car charger", "pv": "solar", "meter": "meter"]
            let names = e.unmeasured.map { flow -> String in
                let parts = flow.split(separator: ":", maxSplits: 1).map(String.init)
                guard parts.count == 2, let kind = kinds[parts[1]] else { return parts.first ?? flow }
                return "\(parts[0]) (\(w.text(kind)))"
            }
            out.append((w.text("Left in the background"), names.joined(separator: ", ")))
        }
        if let skew = e.maxSkewMs, skew.isFinite, (e.samples ?? 0) > 0 { out.append((w.text("Largest time gap"), "\(Int(skew.rounded())) ms")) }
        return out
    }

    /// The answer for the whole home, over every row.
    public static func summary(_ rows: [ControlRow], live: Bool = true) -> Summary {
        let w = ControlWords.self
        guard live else { return Summary(title: w.text("Status not current"), tone: .stale) }
        let alarms = rows.filter { $0.severity == "alarm" }.count
        let warnings = rows.filter { $0.severity == "warning" }.count
        if alarms > 0 { return Summary(title: w.format(alarms == 1 ? "%@ device needs attention now" : "%@ devices need attention now", String(alarms)), tone: .alarm) }
        if warnings > 0 { return Summary(title: w.format(warnings == 1 ? "%@ device needs a look" : "%@ devices need a look", String(warnings)), tone: .warning) }
        // A box that only measures controls nothing, whatever a device row
        // says of itself; nor does one held back by its setup.
        if measuresOnly(rows) { return Summary(title: w.text("FTW only measures"), tone: .neutral) }
        if rows.contains(where: { $0.reason.hasPrefix("setup_") }) { return Summary(title: w.text("FTW is not in control"), tone: .neutral) }
        if !rows.contains(where: { $0.status != "not_controlled" }) { return Summary(title: w.text("FTW controls no device right now"), tone: .neutral) }
        return Summary(title: AppWords.text("Yes, FTW is in control"), tone: .ok)
    }

    /// The box is set to measure only: Core's `setup_measurement_only`.
    public static func measuresOnly(_ rows: [ControlRow]) -> Bool {
        rows.contains { $0.reason == "setup_measurement_only" }
    }
}

/// The control sheet's words in the phone's language. Keyed by the box's
/// English, so a missing entry shows English rather than nothing; a test
/// fails on any word without Swedish.
public enum ControlWords {
    public static func text(_ en: String) -> String {
        AppWords.language == .sv ? (sv[en] ?? NodeWords.text(en)) : en
    }

    public static func format(_ en: String, _ args: String...) -> String {
        var out = text(en)
        for a in args {
            guard let r = out.range(of: "%@") else { break }
            out.replaceSubrange(r, with: a)
        }
        return out
    }

    static let sv: [String: String] = [
        // The sheet
        "Are we in control?": "Har vi kontroll?",
        "How FTW knows": "Så vet FTW",
        "Numbers": "Siffror",
        "Status not current": "Status inte aktuell",
        "FTW has not reported for a while.": "FTW har inte rapporterat på ett tag.",
        "Waiting for a fresh report.": "Väntar på en ny rapport.",
        "%@ device needs attention now": "%@ enhet behöver åtgärdas nu",
        "%@ devices need attention now": "%@ enheter behöver åtgärdas nu",
        "%@ device needs a look": "%@ enhet behöver ses över",
        "%@ devices need a look": "%@ enheter behöver ses över",
        "FTW controls no device right now": "FTW styr ingen enhet just nu",
        "FTW only measures": "FTW mäter bara",

        // Devices
        "battery": "batteri", "charger": "laddare", "solar": "sol", "device": "enhet",
        "the battery": "batteriet", "the charger": "laddaren", "the solar inverter": "solväxelriktaren", "the device": "enheten",
        "the battery’s": "batteriets", "the charger’s": "laddarens", "the solar inverter’s": "solväxelriktarens", "the device’s": "enhetens",
        "car charger": "billaddare", "meter": "mätare",

        // Small words
        "unknown": "okänt",
        "the current": "strömmen",
        "its current level": "nuvarande nivå",
        "producing": "producerar", "idle": "vilar", "charging": "laddar", "discharging": "laddar ur",
        "%@ solar": "%@ sol",
        "no charging": "ingen laddning",
        "%@ charge": "%@ laddning",
        "%@ discharge": "%@ urladdning",
        "the new target": "det nya målet",
        "a %@ cap": "ett tak på %@",
        "as you asked": "som du bad om",
        "from spare solar": "från solöverskott",
        "as planned": "enligt planen",
        "Plan and now": "Planen och nu",
        "The plan: %@": "Planen: %@",
        "charging %@": "laddar %@",
        "discharging %@": "laddar ur %@",
        "Now: %@": "Nu: %@",
        "The plan said: charge %@": "Planen sa: ladda %@",
        "The plan said: discharge %@": "Planen sa: ladda ur %@",
        "The plan said: rest": "Planen sa: vila",
        "%@, not as planned.": "%@, inte enligt planen.",
        "The sun gives %@; the forecast said %@.": "Solen ger %@, prognosen sa %@.",
        "The home uses %@; the forecast said %@.": "Huset drar %@, prognosen sa %@.",
        "The car takes %@; the plan said %@.": "Bilen tar %@, planen sa %@.",
        "You are holding the battery by hand.": "Du styr batteriet för hand.",
        "The battery cannot follow the plan right now.": "Batteriet kan inte följa planen just nu.",
        "FTW follows what the home and the sun do now, not the forecast.": "FTW följer det som händer nu, inte prognosen.",
        "The battery covers the home, so you buy less.": "Batteriet täcker huset, så du köper mindre.",
        "The battery gives only what the home needs.": "Batteriet ger bara det huset behöver.",
        "The battery charges with what is left over.": "Batteriet laddar med det som blir över.",
        "Nothing is left over to charge with.": "Inget blir över att ladda med.",
        "The battery rests.": "Batteriet vilar.",
        "as FTW asked": "som FTW bad om",
        "manual": "manuellt", "solar only": "bara sol", "plan": "plan",
        "two minutes": "två minuter", "15 seconds": "15 sekunder",

        // Status titles
        "Following FTW": "Följer FTW", "Waiting": "Väntar", "Limited": "Begränsad", "Not following": "Följer inte",
        "No contact": "Ingen kontakt", "Not controlled by FTW": "Styrs inte av FTW", "Checking": "Kontrollerar",
        "Adjusting": "Ställer om", "No command yet": "Inget kommando än", "No car connected": "Ingen bil ansluten",
        "Waiting for the plan": "Väntar på planen", "Waiting for spare solar": "Väntar på solöverskott", "Starting the charger": "Startar laddaren",
        "Car is full": "Bilen är full", "Car reached its limit": "Bilen nådde sin gräns", "Car not taking power": "Bilen tar inte emot ström",
        "Car stopped charging": "Bilen slutade ladda",
        "Battery full": "Batteriet är fullt", "Battery nearly full": "Batteriet nästan fullt", "Battery nearly empty": "Batteriet nästan tomt",
        "Limited by the battery": "Begränsad av batteriet", "Limited by the inverter": "Begränsad av växelriktaren", "At its usual limit": "Vid sin vanliga gräns", "On standby": "I viloläge",
        "Limited by FTW": "Begränsad av FTW", "Limited by the main fuse": "Begränsad av huvudsäkringen", "Waiting after a site power limit": "Väntar efter en effektgräns",
        "Limited by the hourly import limit": "Begränsad av timgränsen för import",
        "Limited by FTW’s charger setting": "Begränsad av FTW:s laddarinställning", "Charger limit": "Laddarens gräns", "Charger offers less current": "Laddaren erbjuder mindre ström",
        "Limited by the charger’s load balancing": "Begränsad av laddarens lastbalansering", "Limited by the charger": "Begränsad av laddaren",
        "Charging on one phase": "Laddar på en fas",
        "Device fault": "Fel i enheten", "No fresh readings": "Inga färska mätvärden", "Lost control": "Tappade kontrollen",
        "Commands failing": "Kommandon misslyckas", "Command not confirmed": "Kommandot ej bekräftat", "Cannot hand back control": "Kan inte lämna tillbaka styrningen",
        "No power reading": "Ingen effektmätning", "Monitoring only": "Bara övervakning", "Disabled": "Avstängd", "Own control": "Egen styrning",
        "Paused for safety": "Pausad för säkerheten",

        // Sentences
        "Idle %@.": "Vilar %@.",
        "Charging %@ %@.": "Laddar %@ %@.",
        "Discharging %@ %@.": "Laddar ur %@ %@.",
        "Producing %@ %@.": "Producerar %@ %@.",
        "Producing %@, below %@.": "Producerar %@, under %@.",
        "Not charging: the car reports that it is full.": "Laddar inte: bilen säger att den är full.",
        "Not charging: the car reached its own charge limit.": "Laddar inte: bilen har nått sin egen laddgräns.",
        "The car is not asking for power right now.": "Bilen ber inte om ström just nu.",
        "The charger reports that the car finished or paused charging. That does not confirm the car’s level or its charge limit.": "Laddaren rapporterar att bilen slutade eller pausade laddningen. Det bekräftar inte bilens nivå eller dess laddgräns.",
        "Moving to %@. %@ usually responds within %@.": "Går mot %@. %@ svarar oftast inom %@.",
        "FTW has not sent a command since it started.": "FTW har inte skickat något kommando sedan start.",
        "Plug in a car to charge.": "Anslut en bil för att ladda.",
        "The plan has no charging in this period.": "Planen har ingen laddning i den här perioden.",
        "Charging starts when there is enough spare solar.": "Laddningen startar när solöverskottet räcker.",
        "FTW is waking the charger.": "FTW väcker laddaren.",
        "FTW paused charging at %@. Charging resumes at %@ or lower; discharging works as normal.": "FTW pausade laddningen vid %@. Laddningen fortsätter vid %@ eller lägre; urladdning fungerar som vanligt.",
        "Taking %@ of %@ at %@. A battery charges slower when it is nearly full.": "Tar %@ av %@ vid %@. Ett batteri laddar långsammare när det är nästan fullt.",
        "Giving %@ of %@ at %@. A battery limits discharge when it is nearly empty.": "Ger %@ av %@ vid %@. Ett batteri begränsar urladdningen när det är nästan tomt.",
        "The battery reports a limit below the %@ FTW asked for.": "Batteriet rapporterar en gräns under det FTW bad om: %@.",
        "The battery reports a limit below what FTW asked for.": "Batteriet rapporterar en gräns under det FTW bad om.",
        "The inverter reports that it can take only %@ more from the grid now. FTW asked for %@.": "Växelriktaren rapporterar att den bara kan ta %@ mer från nätet nu. FTW bad om %@.",
        "The inverter reports that it can take no more from the grid now. FTW asked for %@.": "Växelriktaren rapporterar att den inte kan ta mer från nätet nu. FTW bad om %@.",
        "The inverter reports that it can send only %@ more to the grid now. FTW asked for %@.": "Växelriktaren rapporterar att den bara kan skicka %@ mer till nätet nu. FTW bad om %@.",
        "The inverter reports that it can send no more to the grid now. FTW asked for %@.": "Växelriktaren rapporterar att den inte kan skicka mer till nätet nu. FTW bad om %@.",
        "The battery reports that it cannot charge now. FTW asked for %@.": "Batteriet rapporterar att det inte kan ladda nu. FTW bad om %@.",
        "The battery reports that it cannot discharge now. FTW asked for %@.": "Batteriet rapporterar att det inte kan ladda ur nu. FTW bad om %@.",
        "The battery reports that it can charge at most %@ now. FTW asked for %@.": "Batteriet rapporterar att det kan ladda högst %@ nu. FTW bad om %@.",
        "The battery reports that it can discharge at most %@ now. FTW asked for %@.": "Batteriet rapporterar att det kan ladda ur högst %@ nu. FTW bad om %@.",
        "The battery is at a limit it has shown before.": "Batteriet är vid en gräns det har visat förut.",
        "The inverter takes at most %@ from the grid, which leaves %@ for the battery.": "Växelriktaren tar högst %@ från nätet, vilket lämnar %@ åt batteriet.",
        "The inverter takes at most %@ from the grid.": "Växelriktaren tar högst %@ från nätet.",
        "The inverter sends at most %@ to the grid, which leaves %@ for the battery.": "Växelriktaren skickar högst %@ till nätet, vilket lämnar %@ åt batteriet.",
        "The inverter sends at most %@ to the grid.": "Växelriktaren skickar högst %@ till nätet.",
        "The battery charges at most %@ (%@ now).": "Batteriet laddar högst %@ (%@ nu).",
        "The battery discharges at most %@ (%@ now).": "Batteriet laddar ur högst %@ (%@ nu).",
        "The battery charges at most %@.": "Batteriet laddar högst %@.",
        "The battery discharges at most %@.": "Batteriet laddar ur högst %@.",
        "FTW has seen this %@ time since %@.": "FTW har sett det här %@ gång sedan %@.",
        "FTW has seen this %@ times since %@.": "FTW har sett det här %@ gånger sedan %@.",
        "Earlier it was %@.": "Tidigare låg gränsen på %@.",
        "Asked for %@, but %@ reports that it is on standby or starting up.": "Bad om %@, men %@ rapporterar viloläge eller uppstart.",
        "FTW’s safety limits set the target to %@.": "FTW:s säkerhetsgränser satte målet till %@.",
        "FTW lowered the rate to %@ to protect the main fuse.": "FTW sänkte till %@ för att skydda huvudsäkringen.",
        "FTW lowered the rate to %@ to keep this hour’s grid import within its limit.": "FTW sänkte till %@ för att hålla timmens import från nätet inom gränsen.",
        "FTW waits a moment after a site power limit before it raises the rate.": "FTW väntar en stund efter en effektgräns innan det höjer igen.",
        "The charger limit in FTW’s settings caps the rate.": "Laddargränsen i FTW:s inställningar begränsar takten.",
        "The charger’s own limit is %@, below the %@ FTW asked for.": "Laddarens egen gräns är %@, under de %@ som FTW bad om.",
        "The charger offers %@, below the %@ FTW asked for.": "Laddaren erbjuder %@, under de %@ som FTW bad om.",
        "The charger lets the car take %@, below the %@ FTW asked for.": "Laddaren låter bilen ta %@, under de %@ som FTW bad om.",
        "The charger signals %@ to the car, below the %@ FTW asked for, and the car takes %@. The charger does not say why.": "Laddaren signalerar %@ till bilen, under de %@ som FTW bad om, och bilen tar %@. Laddaren säger inte varför.",
        "%@ limits the charger to %@ with its load balancing. FTW asked for %@; the car takes %@.": "%@ begränsar laddaren till %@ med sin lastbalansering. FTW bad om %@; bilen tar %@.",
        "The charger’s load balancing limits it to %@. FTW asked for %@; the car takes %@.": "Laddarens lastbalansering begränsar den till %@. FTW bad om %@; bilen tar %@.",
        "one phase": "en fas",
        "The car charges on %@ only, at most %@. FTW plans with what it takes.": "Bilen laddar bara på %@, som mest %@. FTW planerar med det den tar.",
        "The car charges on %@ only. FTW plans with what it takes.": "Bilen laddar bara på %@. FTW planerar med det den tar.",
        "Asked for %@, delivering %@.": "Bad om %@, levererar %@.",
        "Asked for %@, but it is %@ %@.": "Bad om %@, men den %@ %@.",
        "Asked for %@, but it delivers no power.": "Bad om %@, men den levererar ingen effekt.",
        "Asked to stay idle, but it is %@ %@.": "Ombedd att vila, men den %@ %@.",
        "%@ reports a target of %@, not the %@ FTW sent.": "%@ rapporterar målet %@, inte de %@ som FTW skickade.",
        "%@ reports a fault: %@.": "%@ rapporterar ett fel: %@.",
        "%@ reports a fault that stops control.": "%@ rapporterar ett fel som stoppar styrningen.",
        "FTW has no fresh readings from %@.": "FTW har inga färska mätvärden från %@.",
        "No usable readings from %@ since %@. FTW cannot see what its commands do.": "Inga användbara mätvärden från %@ sedan %@. FTW ser inte vad dess kommandon gör.",
        "No usable readings from %@. FTW cannot see what its commands do.": "Inga användbara mätvärden från %@. FTW ser inte vad dess kommandon gör.",
        "The last command to %@ failed. FTW keeps trying.": "Senaste kommandot till %@ misslyckades. FTW fortsätter försöka.",
        "The last command timed out. It may still have reached %@.": "Senaste kommandot tog för lång tid. Det kan ändå ha nått %@.",
        "FTW could not return %@ to its own mode, so it sends no other commands until it can.": "FTW kunde inte lämna tillbaka %@ till dess eget läge, så det skickar inga andra kommandon förrän det går.",
        "FTW has no power reading from %@ to compare with its command.": "FTW har ingen effektmätning från %@ att jämföra kommandot med.",
        "FTW reads %@ but does not control it.": "FTW läser av %@ men styr inte.",
        "This device is disabled in FTW’s settings.": "Enheten är avstängd i FTW:s inställningar.",
        "%@ runs its own mode. FTW is not sending commands.": "%@ kör sitt eget läge. FTW skickar inga kommandon.",
        "FTW stopped control because the grid meter readings are out of date.": "FTW stoppade styrningen eftersom elmätarens värden är för gamla.",
        "FTW stopped control because it lacks fresh phase currents for the main fuse check.": "FTW stoppade styrningen eftersom det saknar färska fasströmmar för säkringskontrollen.",
        "FTW is set to measure only, so it sends no commands.": "FTW är inställt på att bara mäta, så det skickar inga kommandon.",
        "The setup changed. FTW sends no commands until the box restarts.": "Inställningarna ändrades. FTW skickar inga kommandon förrän boxen startar om.",
        "FTW sends no commands until the grid meter confirms it is the one chosen in setup.": "FTW skickar inga kommandon förrän elmätaren bekräftar att den är den som valdes i inställningarna.",
        "The grid meter is not the one chosen in setup, so FTW sends no commands.": "Elmätaren är inte den som valdes i inställningarna, så FTW skickar inga kommandon.",
        "The box reports “%@”, which this version cannot describe.": "Boxen rapporterar ”%@”, som den här versionen inte kan beskriva.",

        // Next steps and proof
        "%@ has not said why. Check its app or display.": "%@ har inte sagt varför. Titta i dess app eller display.",
        "Another app or controller may be changing it.": "En annan app eller styrning kan ändra den.",
        "Check %@.": "Kontrollera %@.",
        "%@ usually starts again by itself. If it stays on standby, check its app or display.": "%@ brukar starta igen på egen hand. Om viloläget håller i sig, titta i dess app eller display.",
        "Check the connection to %@.": "Kontrollera anslutningen till %@.",
        "Check the grid meter’s connection.": "Kontrollera elmätarens anslutning.",
        "Raise the limit in the charger’s app if you want faster charging.": "Höj gränsen i laddarens app om du vill ladda snabbare.",
        "Check the charger’s load balancing and limits.": "Kontrollera laddarens lastbalansering och gränser.",
        "Look for an active limit in the charger’s app.": "Leta efter en aktiv gräns i laddarens app.",
        "If it happens often, compare the charger’s load balancing with the main fuse set in FTW.": "Händer det ofta, jämför laddarens lastbalansering med huvudsäkringen som är inställd i FTW.",
        "Check the car’s charge limit and schedule.": "Kontrollera bilens laddgräns och schema.",
        "Turn on control in the device settings if you want FTW to steer it.": "Slå på styrning i enhetens inställningar om du vill att FTW ska styra den.",
        "The grid meter confirmed this at %@.": "Elmätaren bekräftade det här kl. %@.",
        "Based on %@ own readings.": "Bygger på %@ egna mätvärden.",

        // How FTW knows
        "Asked": "Begärt", "Sent": "Skickat", "Accepted": "Mottaget", "Measured": "Mätt", "Confirmed": "Bekräftat",
        "No command": "Inget kommando",
        "%@ reports target %@": "%@ rapporterar målet %@",
        "The driver took the command": "Drivrutinen tog emot kommandot",
        "Waiting for the driver": "Väntar på drivrutinen",
        "Not current": "Inte aktuellt",
        "Waiting for fresh readings": "Väntar på färska mätvärden",
        "a %@ change": "en ändring på %@",
        "the change": "ändringen",
        "The grid meter matched %@": "Elmätaren stämde med %@",
        "No grid meter to compare with": "Ingen elmätare att jämföra med",
        "The grid meter is not a separate sensor": "Elmätaren är ingen separat givare",
        "Not needed while FTW does not control it": "Behövs inte när FTW inte styr den",
        "Waits for the device’s measured response": "Väntar på enhetens uppmätta svar",
        "Waiting for fresh grid meter readings": "Väntar på färska värden från elmätaren",
        "Waiting for a clear change to compare": "Väntar på en tydlig ändring att jämföra",
        "Waiting for readings close enough in time": "Väntar på mätvärden nära nog i tid",
        "Other loads changed at the same time": "Andra laster ändrades samtidigt",
        "The grid change did not match; another load may have changed": "Ändringen mot nätet stämde inte; en annan last kan ha ändrats",
        "The change was too small to compare": "Ändringen var för liten att jämföra",

        // Numbers
        "Battery charge": "Batteriets laddning",
        "Response tolerance": "Svarstolerans",
        "Requested current": "Begärd ström",
        "Actual pilot current": "Faktisk pilotström",
        "Dynamic current setting": "Dynamisk ströminställning",
        "Reported current setting": "Rapporterad ströminställning",
        "Load balancing allows": "Lastbalanseringen tillåter",
        "Battery current limit": "Batteriets strömgräns",
        "Charger lets the car take": "Laddaren låter bilen ta",
        "Grid before": "Nätet före",
        "Grid after": "Nätet efter",
        "%@ export": "%@ export",
        "%@ import": "%@ import",
        "Device change": "Enhetens ändring",
        "%@ more solar": "%@ mer sol",
        "%@ less solar": "%@ mindre sol",
        "%@ less charging": "%@ mindre laddning",
        "%@ more charging": "%@ mer laddning",
        "%@ toward discharge": "%@ mot urladdning",
        "%@ toward charge": "%@ mot laddning",
        "Grid change": "Nätets ändring",
        "%@ toward export": "%@ mot export",
        "%@ toward import": "%@ mot import",
        "Other measured change": "Annan uppmätt ändring",
        "Unexplained change": "Oförklarad ändring",
        "%@ less drawn": "%@ mindre uttag",
        "%@ more drawn": "%@ mer uttag",
        "Compared": "Jämfört",
        "%@ readings over %@ s": "%@ mätvärden under %@ s",
        "Match tolerance": "Matchningstolerans",
        "Left in the background": "Kvar i bakgrunden",
        "Largest time gap": "Största tidsglapp",

        // What happened: the box's journal
        "What happened": "Det här hände",
        "The last 24 hours.": "Det senaste dygnet.",
        "The last 24 hours, newest only.": "Det senaste dygnet, bara de nyaste.",
        "Nothing needed a look in the last 24 hours.": "Inget behövde ses över det senaste dygnet.",
        "Show %@ more": "Visa %@ till",
        "Your box didn’t answer. Open this again to ask.": "Boxen svarade inte. Öppna igen för att fråga.",
        "since %@": "sedan %@",
        "yesterday %@": "i går %@",
        "FTW is not in control": "FTW styr inte",
        "FTW was not in control": "FTW styrde inte",
        "the meter": "mätaren", "the inverter": "växelriktaren", "the car": "bilen",
        "inverter": "växelriktare", "car": "bil",
        "%@ is not reporting.": "%@ rapporterar inte.",
        "%@ was not reporting.": "%@ rapporterade inte.",
        "%@ reported a fault: %@.": "%@ rapporterade ett fel: %@.",
        "%@ reported a fault.": "%@ rapporterade ett fel.",
        "Battery behind the plan": "Batteriet efter planen",
        "Battery went the other way": "Batteriet gick åt andra hållet",
        "Planned %@, delivered %@.": "Planerat %@, levererat %@.",
        "The plan’s quarter delivered less than planned.": "Kvarten levererade mindre än planerat.",
        "Asked for %@, delivered %@ on average.": "Bad om %@, levererade i snitt %@.",
        "Asked to stay idle, delivered %@ on average.": "Ombedd att vila, levererade i snitt %@.",
        "Asked for %@, produced %@ on average.": "Bad om %@, producerade i snitt %@.",
        "Notice sent": "Notis skickad",
        "Notice not sent": "Notisen skickades inte",
        "Notice not sent: %@": "Notisen skickades inte: %@",
    ]
}
