import Foundation

/// The car's clock on the Charging tab (HannesB's design, Fredrik, 5 Dec
/// 2026). Its time is the plan dial's: twelve hours a turn, the same scale,
/// figures, hand at now and "+12 H", and the same price ring (`time`, a
/// `PlanDial` built from the prices alone). On it the car's planned charge
/// is one band, a quarter at a time, stronger with more power; inside it
/// the car's level is a ring read as percent from twelve, with the goal
/// marked on it and the level the box expects at the plan's end dashed.
///
/// The plan comes from the charger's slots (srcfl/ftw#2185): a slot may be
/// several quarters long, and only slots with power come, so each quarter
/// takes what the slots put in it, by their own start and length. A box
/// older than the slots sends windows alone: each is then one slot at its
/// mean power, with no split between grid and own power and no level.
///
/// Worked out once per plan and minute, so a finger only reads a table.
public struct CarDial: Equatable, Sendable {
    /// Below this a quarter's planned power is no charge.
    public static let idleW: Double = 50
    /// A band at full strength stands for at least this much power.
    static let leastFullW: Double = 1_000

    /// One stretch of the car's plan, wall clock.
    public struct Slot: Equatable, Sendable {
        public var startMs: Double
        public var endMs: Double
        /// The planned mean power over the slot.
        public var w: Double
        /// The part of `w` the site buys; the rest is its own power. Nil
        /// when the box did not split it.
        public var gridW: Double?
        /// The car's level the box expects at the slot's end, in
        /// thousandths. Nil without its estimate.
        public var socPermille: Double?

        public init(startMs: Double, endMs: Double, w: Double, gridW: Double? = nil, socPermille: Double? = nil) {
            self.startMs = startMs
            self.endMs = endMs
            self.w = w
            self.gridW = gridW
            self.socPermille = socPermille
        }
    }

    /// A quarter of the face, as the plan fills it.
    public struct Quarter: Equatable, Sendable {
        /// The mean planned power over the part of the quarter still to
        /// come.
        public let w: Double
        /// Of that, what the site buys. Nil when the plan did not say.
        public let gridW: Double?
        /// The car's level the box expects at the quarter's end, in
        /// percent. Nil without its estimate.
        public let levelPct: Double?

        public var charges: Bool { w >= CarDial.idleW }
        /// The site's own power in the charge: sun, or a battery the owner
        /// lets cover the car. Nil when the plan did not split it.
        public var ownW: Double? { gridW.map { max(0, w - $0) } }
    }

    /// What the car does now, as the box last said: the middle's first line.
    public enum Now: Equatable, Sendable {
        case unplugged, paused, charging, waits
    }

    /// The clock's time and price ring, from the plan's prices alone.
    public let time: PlanDial
    /// Per quarter of `time`, from the quarter holding now.
    public let quarters: [Quarter]
    /// The power a band at full strength stands for: the most the plan
    /// puts in a quarter, and at least `leastFullW`.
    public let fullW: Double
    /// The plan came as windows alone.
    public let fromWindows: Bool
    /// The level the box expects when the plan's last slot ends, in
    /// percent. Nil without its estimate.
    public let endPct: Double?
    /// The quarter where the next charge starts, after now: nil when none
    /// does on the face.
    public let next: Int?

    public init(time: PlanDial, slots: [Slot], fromWindows: Bool = false, startPct: Double? = nil) {
        let slots = slots.filter { $0.endMs > $0.startMs && $0.w.isFinite }.sorted { $0.startMs < $1.startMs }
        let count = min(time.quarters.count, PlanDial.count)
        let estimate = !fromWindows && slots.contains { $0.socPermille != nil }
        // Charging past the box's last level (a plan the box trimmed, drawn
        // on from its windows) has no level: the line stops there.
        let lastLevelEnd = slots.last { $0.socPermille != nil }?.endMs ?? .infinity
        let unknownFrom = slots.first { $0.socPermille == nil && $0.startMs >= lastLevelEnd }?.startMs
        // The level at a moment: the slot it falls in rises from the level
        // the slot before left, else it holds what that slot left.
        func level(at ms: Double) -> Double? {
            guard estimate else { return nil }
            if let unknownFrom, ms > unknownFrom { return nil }
            var before = startPct
            for s in slots {
                let end = s.socPermille.map { $0 / 10 }
                if ms <= s.startMs { return before }
                if ms < s.endMs {
                    guard let end, let from = before else { return end ?? before }
                    return from + (end - from) * (ms - s.startMs) / (s.endMs - s.startMs)
                }
                before = end ?? before
            }
            return before
        }
        let quarters = (0..<count).map { i in
            let a = max(time.grid.startMs(i), time.nowMs), b = time.grid.endMs(i)
            var wh = 0.0, gridWh = 0.0, split = true
            for s in slots where s.startMs < b && s.endMs > a {
                let part = min(b, s.endMs) - max(a, s.startMs)
                wh += s.w * part
                if let g = s.gridW { gridWh += min(g, s.w) * part } else { split = false }
            }
            let span = max(1, b - a)
            let w = wh / span
            let charges = w >= Self.idleW
            return Quarter(w: w, gridW: split && charges && !fromWindows ? gridWh / span : nil, levelPct: level(at: b).map { min(100, max(0, $0)) })
        }
        self.quarters = quarters
        self.time = time
        self.fromWindows = fromWindows
        fullW = max(Self.leastFullW, quarters.map(\.w).max() ?? 0)
        endPct = estimate && unknownFrom == nil ? slots.last(where: { $0.socPermille != nil })?.socPermille.map { min(100, max(0, $0 / 10)) } : nil
        next = (1..<max(1, count)).first { quarters[$0].charges && !quarters[$0 - 1].charges }
    }

    /// A box older than the slots: each window at its mean power.
    public static func slots(windows: [(fromMs: Double, toMs: Double, wh: Double?)]) -> [Slot] {
        windows.compactMap { w in
            guard w.toMs > w.fromMs, let wh = w.wh, wh > 0 else { return nil }
            return Slot(startMs: w.fromMs, endMs: w.toMs, w: wh / ((w.toMs - w.fromMs) / 3_600_000))
        }
    }

    /// The windows past the last slot, at their mean power: a box that
    /// trimmed a large plan cuts the far end of the slots before the
    /// windows (docs/protocol.md in srcfl/ftw).
    public static func tail(after slots: [Slot], windows: [(fromMs: Double, toMs: Double, wh: Double?)]) -> [Slot] {
        guard let end = slots.map(\.endMs).max() else { return [] }
        return Self.slots(windows: windows).compactMap { w in
            guard w.endMs > end else { return nil }
            return Slot(startMs: max(w.startMs, end), endMs: w.endMs, w: w.w)
        }
    }

    /// The car's charging on the face: stretches of quarters with power.
    public var runs: [PlanStrip.Run<Bool>] {
        time.runs { $0 < quarters.count && quarters[$0].charges ? true : nil }
    }

    /// How strong quarter `i` stands, as the battery's band does on the
    /// plan's clock: from four tenths to whole with the planned power
    /// against `fullW`, from three quarters on a light ground.
    public func strength(_ i: Int, light: Bool) -> Double {
        let least = light ? 0.75 : 0.4
        guard i < quarters.count, quarters[i].charges else { return least }
        return least + (1 - least) * min(1, quarters[i].w / fullW)
    }

    /// The quarter under a finger, on the one face: the car's clock does
    /// not turn on past its twelve hours.
    public func index(x: Double, y: Double) -> Int {
        min(time.index(x: x, y: y, from: nil), quarters.count - 1)
    }

    // MARK: The middle

    /// Over the figure, as HannesB drew it: the level now and where the
    /// plan takes it by the departure ("20 → 80 %") while a goal holds,
    /// else "BATTERY 20 %". "≈" marks a level FTW guessed; "BATTERY –"
    /// stands without one.
    public static func level(_ pct: Double?, guessed: Bool, endPct: Double? = nil) -> String {
        guard let pct else { return CarDialWord.battery.format("–") }
        let approx = guessed ? "≈\u{00A0}" : ""
        if let endPct {
            return approx + "\(Int(pct.rounded())) → " + PlanGlance.percent(endPct)
        }
        return CarDialWord.battery.format(approx + PlanGlance.percent(pct))
    }

    /// The middle with no finger down: what the car does now, then the
    /// next charge, when it is ready, or, when the plan falls short, the
    /// most it reaches by then ("MAX 42 % 07:00").
    public func rest(_ now: Now, goalAt: String?, short: (reachPct: Double, at: String)? = nil) -> [PlanDial.Row] {
        let first: PlanDial.Row
        switch now {
        case .unplugged: first = PlanDial.Row(label: CarDialWord.now.text, text: CarDialWord.unplugged.text, tint: .faint)
        case .paused: first = PlanDial.Row(label: CarDialWord.now.text, text: CarDialWord.paused.text, tint: .ink)
        case .charging: first = PlanDial.Row(label: CarDialWord.now.text, text: CarDialWord.charges.text, tint: .car)
        case .waits: first = PlanDial.Row(label: CarDialWord.now.text, text: CarDialWord.waits.text, tint: .faint)
        }
        if now != .unplugged, now != .paused, let short {
            return [first, PlanDial.Row(label: CarDialWord.max.text, text: PlanGlance.percent(short.reachPct) + " " + short.at, tint: .warn)]
        }
        if now == .waits, let j = next {
            return [first, PlanDial.Row(label: CarDialWord.next.text, text: CarDialWord.chargesAt.format(time.time(j)), tint: .car)]
        }
        if now != .unplugged, now != .paused, let goalAt {
            return [first, PlanDial.Row(label: CarDialWord.ready.text, text: goalAt, tint: .ink)]
        }
        return [first]
    }

    /// The middle under a finger on quarter `i`: what the plan does then,
    /// and the site's own power in it, or the level the box expects.
    public func under(_ i: Int) -> [PlanDial.Row] {
        guard i < quarters.count else { return [] }
        let q = quarters[i]
        let kw = { (w: Double) in Words.decimal(PowerFormat.text(w)).uppercased() }
        let plan = q.charges
            ? PlanDial.Row(label: CarDialWord.plan.text, text: CarDialWord.chargesKW.format(kw(q.w)), tint: .car)
            : PlanDial.Row(label: CarDialWord.plan.text, text: CarDialWord.waits.text, tint: .faint)
        if let own = q.ownW, own >= Self.idleW {
            return [plan, PlanDial.Row(label: CarDialWord.own.text, text: kw(own), tint: .car)]
        }
        if let level = q.levelPct {
            return [plan, PlanDial.Row(label: CarDialWord.level.text, text: "≈\u{00A0}" + PlanGlance.percent(level), tint: .ink)]
        }
        return [plan]
    }

    /// "22:15, 98 öre, charges 11 kW", for VoiceOver.
    public func spoken(_ i: Int) -> String {
        ([time.when(i), time.price(i)] + under(i).map { "\($0.label) \($0.text)".lowercased(with: Words.locale) }).joined(separator: ", ")
    }

    /// "Charging clock", for VoiceOver.
    public static var title: String { CarDialWord.title.text }

    // MARK: What the charge costs

    /// What the plan expects the charge to cost, as the card under the
    /// clock says it: "≈ 128 kr" over "50 kWh · 255 öre/kWh". Nil without
    /// the box's figure or with no energy planned. The box counts grid at
    /// the import price, own power at the export price it gives up and
    /// spill as free, so the total may be below zero. A figure no charge
    /// could cost, a billion or more, is none.
    public static func cost(minor: Double?, wh: Double, currency: String) -> (total: String, detail: String)? {
        guard let minor, minor.isFinite, wh >= 100 else { return nil }
        let kwh = wh / 1000
        let major = (minor / 100).rounded()
        guard abs(major) < 1_000_000_000 else { return nil }
        let unit = PriceUnits.unit(currency)
        let sign = major < 0 ? "−" : ""
        let total = "≈\u{00A0}\(sign)\(Int(abs(major)))\u{00A0}\(PlanSaving.major(currency).lowercased(with: Words.locale))"
        let per = Words.decimal(PriceStrip.text(minor / kwh, currency))
        let energy = Words.decimal(PowerFormat.fixed(kwh, kwh < 10 ? 1 : 0))
        return (total, "\(energy)\u{00A0}kWh · \(per)\u{00A0}\(unit.perKwh)")
    }
}

/// The car clock's mono words. The English is the key; the Swedish lives in
/// `Resources/sv.lproj/CarDial.strings`, and a test checks each one has it.
enum CarDialWord: String, CaseIterable {
    case battery = "BATTERY %@"
    case now = "NOW"
    case next = "NEXT"
    case ready = "READY"
    case max = "MAX"
    case plan = "PLAN"
    case own = "OWN POWER"
    case level = "LEVEL"
    case charges = "CHARGING"
    case chargesAt = "CHARGES %@"
    case chargesKW = "CHARGES · %@"
    case waits = "WAITS"
    case paused = "PAUSED"
    case unplugged = "NOT PLUGGED IN"
    case title = "Charging clock"

    var text: String { Words.bundle.localizedString(forKey: rawValue, value: rawValue, table: "CarDial") }

    func format(_ args: String...) -> String {
        var out = text
        for a in args {
            guard let r = out.range(of: "%@") else { break }
            out.replaceSubrange(r, with: a)
        }
        return out
    }
}
