import Foundation

// The plan as the box sends it: `plan.get` and its `plan`. Shapes from
// ftw-webapp docs/protocol.md and the box's go/protocol/messages.go. History
// is in FTWWire (`History.swift`).
//
// Every decoder ignores keys it does not know and defaults what an older box
// leaves out.

// MARK: - The plan

public struct PlanSlot: Equatable, Sendable, Identifiable, Codable {
    /// Wall clock: these are future times a person reads.
    public var startMs: Double
    public var durationMs: Double
    /// Signed watts at the battery, site convention: positive charges.
    public var batteryW: Double
    /// Expected import at the meter; negative means expected export.
    public var gridW: Double
    /// Import price in minor units per kWh, nil when unknown.
    public var priceMinor: Double?
    /// A stable code, never prose. The app owns every word.
    public var reason: String
    /// The battery's planned level at the end of the slot, in thousandths.
    /// Nil from a box that does not send it.
    public var socPermille: Double?
    public var id: Double { startMs }

    public init(startMs: Double, durationMs: Double, batteryW: Double, gridW: Double, priceMinor: Double?, reason: String, socPermille: Double? = nil) {
        self.startMs = startMs
        self.durationMs = durationMs
        self.batteryW = batteryW
        self.gridW = gridW
        self.priceMinor = priceMinor
        self.reason = reason
        self.socPermille = socPermille
    }

    public var endMs: Double { startMs + durationMs }
}

/// What the box means to do, slot by slot. Intent, not prophecy: the box
/// replans as the day turns out.
public struct Plan: Equatable, Sendable, Codable {
    public var rev: UInt64
    public var uptimeMs: Double
    public var slots: [PlanSlot]
    /// The planner could not run, or its plan is old, and the box fell back.
    /// "Nothing scheduled" and "we do not know what is scheduled" are
    /// different sentences.
    public var stale: Bool
    public var ceilingW: Double?
    /// Each charger's share of the plan. Nil from a box that sends none,
    /// which also pushes no plan when it replans.
    public var chargers: [PlanCharger]?
    /// Each heat zone's plan (srcfl/ftw#2184). Nil from a box without heat
    /// zones, or one from before it sent them.
    public var heat: [PlanHeat]?

    public init(rev: UInt64, uptimeMs: Double, slots: [PlanSlot], stale: Bool, ceilingW: Double?, chargers: [PlanCharger]? = nil, heat: [PlanHeat]? = nil) {
        self.rev = rev
        self.uptimeMs = uptimeMs
        self.slots = slots
        self.stale = stale
        self.ceilingW = ceilingW
        self.chargers = chargers
        self.heat = heat
    }

    package init(_ c: CBOR) {
        rev = UInt64(max(0, c["rev"]?.int64 ?? 0))
        uptimeMs = c["uptimeMs"]?.double ?? 0
        slots = (c["slots"]?.array ?? []).compactMap { s in
            guard let start = s["startMs"]?.double else { return nil }
            return PlanSlot(
                startMs: start,
                durationMs: s["durationMs"]?.double ?? 900_000,
                batteryW: s["batteryW"]?.double ?? 0,
                gridW: s["gridW"]?.double ?? 0,
                priceMinor: s["priceMinor"]?.double,
                reason: s["reason"]?.string ?? "idle",
                socPermille: s["socPermille"]?.double
            )
        }
        stale = c["stale"]?.bool ?? false
        ceilingW = c["ceilingW"]?.double
        chargers = c["chargers"]?.array?.compactMap { PlanCharger($0) }
        heat = c["heat"]?.array?.compactMap { PlanHeat($0) }
    }

    package var cbor: CBOR {
        var pairs: [(String, CBOR)] = [
            ("rev", .unsigned(rev)), ("uptimeMs", .ms(uptimeMs)),
            ("slots", .array(slots.map { s in
                var slot: [(String, CBOR)] = [
                    ("startMs", .ms(s.startMs)), ("durationMs", .ms(s.durationMs)),
                    ("batteryW", .ms(s.batteryW)), ("gridW", .ms(s.gridW)), ("reason", .text(s.reason)),
                ]
                slot.append(("priceMinor", s.priceMinor.map { .ms($0) } ?? .null))
                if let soc = s.socPermille { slot.append(("socPermille", .ms(soc))) }
                return .map(slot)
            })),
            ("stale", .bool(stale)),
        ]
        pairs.append(("ceilingW", ceilingW.map { .ms($0) } ?? .null))
        if let chargers { pairs.append(("chargers", .array(chargers.map(\.cbor)))) }
        if let heat { pairs.append(("heat", .array(heat.map(\.cbor)))) }
        return .map(pairs)
    }
}

/// One charger's share of the plan, as `GET /api/loadpoints` gives it, so
/// a plan the box pushes redraws the charger without a read. Keyed by the
/// charger: a car visits chargers.
public struct PlanCharger: Equatable, Sendable, Codable {
    /// The charger's loadpoint id.
    public var id: String
    /// The session's car, nil while the box does not know which, and from
    /// a box that keeps no cars.
    public var carId: String?
    public var pluggedIn: Bool
    /// A newer plan is being made: the windows are the plan the box goes on
    /// acting on until the new one lands. Outdated comes with it, and alone
    /// when the plan is not one the box acts on; then there are no windows.
    public var pending: Bool
    public var outdated: Bool
    /// Grid-funded charging waits for prices that reach the deadline.
    public var gridDeferred: Bool
    /// Moves when the charger's goal, ready time, schedule or solar-only
    /// choice changes, wherever that was done. Nil from a box without it.
    public var goalRev: UInt32?
    public var windows: [Loadpoint.Window]
    public var totalWh: Double
    /// How far short of the goal the plan leaves the car, in battery
    /// watt-hours. Nil when the plan has no goal for it.
    public var shortfallWh: Double?
    /// The windows slot by slot (srcfl/ftw#2185): what the plan charges in
    /// each, the running slot first. A slot may span several quarters, and
    /// only slots with power come. Empty from a box older than them, and
    /// when the plan charges nothing: then the windows are all there is.
    public var slots: [Slot]
    /// What the plan expects the charge in `totalWh` to cost, in the minor
    /// units of the plan's prices: grid at the import price, the site's own
    /// power at the export price it gives up, spill free. May be below
    /// zero. Nil when a price is unknown, and from an older box.
    public var costMinor: Double?
    /// The slots carry the car's level, as the box's estimate. False for a
    /// level the box assumed, a visitor's car or an unknown capacity: then
    /// no slot has a level.
    public var socEstimate: Bool

    /// One slot of the car's plan. Wall clock.
    public struct Slot: Equatable, Sendable, Codable {
        public var startMs: Double
        public var durationMs: Double
        /// The planned power, the slot's average: the plan may run the car
        /// at full power for part of it and leave it off for the rest.
        public var w: Double
        /// The part of `w` the site buys. The rest is the site's own power:
        /// sun, or a battery the owner lets cover the car.
        public var gridW: Double
        /// The car's expected level at the slot's end, in thousandths. Nil
        /// while the box does not know the level or the capacity.
        public var socPermille: Double?

        public init(startMs: Double, durationMs: Double, w: Double, gridW: Double, socPermille: Double? = nil) {
            self.startMs = startMs
            self.durationMs = durationMs
            self.w = w
            self.gridW = gridW
            self.socPermille = socPermille
        }

        public var endMs: Double { startMs + durationMs }
    }

    public init(id: String, carId: String? = nil, pluggedIn: Bool, pending: Bool = false, outdated: Bool = false, gridDeferred: Bool = false, goalRev: UInt32? = nil, windows: [Loadpoint.Window], totalWh: Double, shortfallWh: Double? = nil,
                slots: [Slot] = [], costMinor: Double? = nil, socEstimate: Bool = false) {
        self.id = id
        self.carId = carId
        self.pluggedIn = pluggedIn
        self.pending = pending
        self.outdated = outdated
        self.gridDeferred = gridDeferred
        self.goalRev = goalRev
        self.windows = windows
        self.totalWh = totalWh
        self.shortfallWh = shortfallWh
        self.slots = slots
        self.costMinor = costMinor
        self.socEstimate = socEstimate
    }

    package init?(_ c: CBOR) {
        guard let id = c["id"]?.string else { return nil }
        self.id = id
        carId = c["carId"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        pluggedIn = c["pluggedIn"]?.bool ?? false
        pending = c["pending"]?.bool ?? false
        outdated = c["outdated"]?.bool ?? false
        gridDeferred = c["gridDeferred"]?.bool ?? false
        goalRev = c["goalRev"]?.int64.flatMap { UInt32(exactly: $0) }
        windows = (c["windows"]?.array ?? []).compactMap { w in
            guard let s = w["startMs"]?.double, let e = w["endMs"]?.double, e > s, let wh = w["wh"]?.double, wh >= 0 else { return nil }
            return Loadpoint.Window(fromMs: s, toMs: e, peakW: nil, energyWh: wh)
        }
        totalWh = c["totalWh"]?.double ?? 0
        shortfallWh = c["shortfallWh"]?.double.map { max(0, $0) }
        let estimate = c["socEstimate"]?.bool ?? false
        socEstimate = estimate
        slots = (c["slots"]?.array ?? []).compactMap { s in
            guard let start = s["startMs"]?.double, let length = s["durationMs"]?.double, length > 0, let w = s["w"]?.double else { return nil }
            // A level only beside the flag, and only a level a car can have.
            let soc = estimate ? s["socPermille"]?.double.flatMap { (0...1000).contains($0) ? $0 : nil } : nil
            return Slot(startMs: start, durationMs: length, w: max(0, w), gridW: min(max(0, s["gridW"]?.double ?? w), max(0, w)), socPermille: soc)
        }
        .sorted { $0.startMs < $1.startMs }
        costMinor = c["costMinor"]?.double
    }

    package var cbor: CBOR {
        var pairs: [(String, CBOR)] = [
            ("id", .text(id)), ("pluggedIn", .bool(pluggedIn)), ("pending", .bool(pending)), ("outdated", .bool(outdated)), ("gridDeferred", .bool(gridDeferred)),
            ("windows", .array(windows.map { .map([("startMs", .ms($0.fromMs)), ("endMs", .ms($0.toMs)), ("wh", .ms($0.energyWh ?? 0))]) })),
            ("totalWh", .ms(totalWh)),
        ]
        if let carId { pairs.append(("carId", .text(carId))) }
        if let goalRev { pairs.append(("goalRev", .unsigned(UInt64(goalRev)))) }
        if let shortfallWh { pairs.append(("shortfallWh", .ms(shortfallWh))) }
        if !slots.isEmpty {
            pairs.append(("slots", .array(slots.map { s in
                var slot: [(String, CBOR)] = [("startMs", .ms(s.startMs)), ("durationMs", .ms(s.durationMs)), ("w", .ms(s.w)), ("gridW", .ms(s.gridW))]
                if let soc = s.socPermille { slot.append(("socPermille", .ms(soc))) }
                return .map(slot)
            })))
        }
        if let costMinor { pairs.append(("costMinor", .ms(costMinor))) }
        if socEstimate { pairs.append(("socEstimate", .bool(true))) }
        return .map(pairs)
    }
}

/// One heat zone's share of the plan (srcfl/ftw#2184): the value the box
/// holds on the zone's control each slot, and the electricity it expects
/// the zone to draw. The plan sets no power; a slot's mean power is its
/// energy over its length.
public struct PlanHeat: Equatable, Sendable, Codable {
    /// Keys the zone; the owner's name for it on a phone.
    public var id: String
    public var name: String?
    /// The box holds the zone's control and writes the plan. False is
    /// shadow: the box sends nothing and the device runs itself, so no
    /// client draws it as something FTW does.
    public var write: Bool
    /// "setpoint" (°C) or "curve_offset" (steps on the device's own curve).
    public var strategy: String?
    /// Wall clock, the first slot.
    public var startMs: Double
    public var slotMs: Double
    /// The value held on the control, per slot.
    public var values: [Double]
    /// The electricity the plan expects the zone to draw, per slot, in Wh.
    public var elecWh: [Double]

    public init(id: String, name: String? = nil, write: Bool, strategy: String? = nil, startMs: Double, slotMs: Double, values: [Double], elecWh: [Double]) {
        self.id = id
        self.name = name
        self.write = write
        self.strategy = strategy
        self.startMs = startMs
        self.slotMs = slotMs
        self.values = values
        self.elecWh = elecWh
    }

    /// Empty slots mean the box could not plan the zone this time: not a
    /// plan to do nothing.
    public var planned: Bool { !elecWh.isEmpty && slotMs > 0 }

    package init?(_ c: CBOR) {
        guard let id = c["id"]?.string else { return nil }
        self.id = id
        name = c["name"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        write = c["write"]?.bool ?? false
        strategy = c["strategy"]?.string.flatMap { $0.isEmpty ? nil : $0 }
        startMs = c["startMs"]?.double ?? 0
        slotMs = max(0, c["slotMs"]?.double ?? 0)
        values = (c["values"]?.array ?? []).compactMap(\.double)
        elecWh = (c["elecWh"]?.array ?? []).compactMap { $0.double.map { max(0, $0) } }
    }

    package var cbor: CBOR {
        var pairs: [(String, CBOR)] = [
            ("id", .text(id)), ("write", .bool(write)), ("startMs", .ms(startMs)), ("slotMs", .ms(slotMs)),
            ("values", .array(values.map { .double($0) })), ("elecWh", .array(elecWh.map { .ms($0) })),
        ]
        if let name { pairs.append(("name", .text(name))) }
        if let strategy { pairs.append(("strategy", .text(strategy))) }
        return .map(pairs)
    }
}

extension PlanCharger {
    /// From this phone's cache. A cache written before the slots has none,
    /// and still opens.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        try self.init(id: c.decode(String.self, forKey: .id), carId: c.decodeIfPresent(String.self, forKey: .carId), pluggedIn: c.decode(Bool.self, forKey: .pluggedIn),
                      pending: c.decode(Bool.self, forKey: .pending), outdated: c.decode(Bool.self, forKey: .outdated), gridDeferred: c.decode(Bool.self, forKey: .gridDeferred),
                      goalRev: c.decodeIfPresent(UInt32.self, forKey: .goalRev), windows: c.decode([Loadpoint.Window].self, forKey: .windows),
                      totalWh: c.decode(Double.self, forKey: .totalWh), shortfallWh: c.decodeIfPresent(Double.self, forKey: .shortfallWh),
                      slots: c.decodeIfPresent([Slot].self, forKey: .slots) ?? [], costMinor: c.decodeIfPresent(Double.self, forKey: .costMinor),
                      socEstimate: c.decodeIfPresent(Bool.self, forKey: .socEstimate) ?? false)
    }
}

extension Plan {
    /// The plan as it goes on the wire, for the simulated box.
    public var wire: CBOR { cbor }
}
