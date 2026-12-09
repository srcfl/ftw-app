import Foundation
import FTWShared

/// The three cards under Now's flow, "Hemmet i korthet" (HannesB's design,
/// docs/04-hem.md): heat, the car and the night. Each is a label, a big
/// figure and a line, and says what the box gave it. What the box does not
/// send yet leaves a card out (heat) or shows a dash (the night), never an
/// invented figure. What each card needs from Core is written in
/// `docs/design-needs-from-core.md`.
public struct HomeGlance: Equatable, Sendable {
    public enum Tone: Equatable, Sendable {
        /// The line in ink3.
        case quiet
        /// A warning: the drawing's orange.
        case warn
    }

    public struct Card: Equatable, Sendable {
        public var label: String
        public var big: String
        public var line: String
        public var tone: Tone = .quiet
    }

    /// Nil while the box sends no room: the drawing shows heat only for a
    /// home that has rooms.
    public var heat: Card?
    public var car: Card
    public var night: Card
    /// What the night sheet shows; nil until Core sends the night.
    public var nightSummary: NightSummary?

    // MARK: The pass

    /// The plan's pass as a card, where a phone's Now has no room for the
    /// pass card (Fredrik, 8 Dec 2026: one screen, no scroll): its first
    /// figure, "BATTERY", "Charges", "until 05:00", or a car's window. With
    /// no pass, "PLAN" and the shortest form of what comes next. The card
    /// opens the plan, where the pass is whole.
    public static func pass(_ pass: PlanPass?, next: String) -> Card {
        guard let first = pass?.figures.first else {
            return Card(label: NodeWords.text("PLAN"), big: "–", line: next)
        }
        return Card(label: first.title, big: first.value, line: first.sub)
    }

    // MARK: The price

    /// The price now as a card, where a phone's Now has no room for the
    /// price card either, as for a home whose shape needs more height on an
    /// iPhone SE: "PRICE", "103 öre", and its quarter. A dash before the
    /// market priced it. The card opens the price, where the day is whole.
    public static func price(_ price: NowPrice, unit: String) -> Card {
        let label = NodeWords.text("PRICE")
        guard price.quarters.indices.contains(price.nowIndex) else { return Card(label: label, big: "–", line: "") }
        let quarter = price.quarters[price.nowIndex]
        guard price.nowMinor != nil, let value = quarter.price else { return Card(label: label, big: "–", line: quarter.range) }
        return Card(label: label, big: value + " " + unit, line: quarter.range)
    }

    // MARK: Car

    /// The car card as drawn: the goal and when it is due, or why it is not
    /// charging to it.
    /// - goalPct, depMin: the plan's goal and its ready time (minutes on the
    ///   household clock), nil with no goal.
    /// - dayWord: "idag" or the weekday the goal is due.
    /// - short: the goal is not reached by the ready time, with `reachPct`
    ///   what is (from Core; see the brief).
    /// - fromMin: when the plan's next charge window starts, on the
    ///   household clock: the line then reads "22:30 → 07:00".
    public static func car(goalPct: Double?, depMin: Int?, dayWord: String, plugged: Bool, paused: Bool,
                           short: Bool = false, reachPct: Double? = nil, fromMin: Int? = nil) -> Card {
        let has = goalPct != nil && depMin != nil
        var big = "–"
        var line = NodeWords.text("no goal")
        var tone = Tone.quiet
        if let goalPct, let depMin, has {
            big = "\(Int(goalPct.rounded())) %"
            line = fromMin.map { "\(clock($0)) → \(clock(depMin))" } ?? "\(clock(depMin)) \(dayWord)"
        }
        if !plugged && has {
            line = NodeWords.text("⚠ plug in"); tone = .warn
        } else if paused {
            line = NodeWords.text("paused"); tone = .warn
        } else if short, let goalPct, has {
            big = "\(Int((reachPct ?? goalPct).rounded())) %"
            line = NodeWords.format("⚠ goal %@", "\(Int(goalPct.rounded())) %"); tone = .warn
        }
        let label = !has ? NodeWords.text("CAR") : (short ? NodeWords.text("CAR · MAX") : NodeWords.text("CAR · GOAL"))
        return Card(label: label, big: big, line: line, tone: tone)
    }

    /// The minute of the day of `ms` on the household clock.
    public static func minute(of ms: Double, zone: TimeZone) -> Int {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let c = cal.dateComponents([.hour, .minute], from: Date(timeIntervalSince1970: ms / 1000))
        return (c.hour ?? 0) * 60 + (c.minute ?? 0)
    }

    /// "07:00".
    public static func clock(_ minute: Int) -> String {
        let m = ((minute % 1440) + 1440) % 1440
        return String(format: "%02d:%02d", m / 60, m % 60)
    }

    /// When a goal due at `depMin` is next due, from `nowMs` on the household
    /// clock: "idag" or the weekday, skipping days the mask leaves out.
    /// `days` is the box's mask, bit 0 Monday, zero for every day.
    public static func dayWord(depMin: Int, days: Int, nowMs: Double, zone: TimeZone) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let now = Date(timeIntervalSince1970: nowMs / 1000)
        let c = cal.dateComponents([.hour, .minute], from: now)
        let nowMin = (c.hour ?? 0) * 60 + (c.minute ?? 0)
        let names = AppWords.language == .sv
            ? ["sön", "mån", "tis", "ons", "tor", "fre", "lör"]
            : ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"]
        for k in 0..<8 {
            if k == 0 && depMin <= nowMin { continue }
            guard let day = cal.date(byAdding: .day, value: k, to: now) else { continue }
            let weekday = cal.component(.weekday, from: day)
            let bit = (weekday + 5) % 7
            if days == 0 || days & (1 << bit) != 0 {
                return k == 0 ? NodeWords.text("today") : names[weekday - 1]
            }
        }
        return NodeWords.text("today")
    }

    /// The cards from what the app already holds: the first charger with a
    /// goal, its plan's next window and whether the plan reaches the goal
    /// (`readiness`, from the box's shortfall). Heat and the night come from
    /// Core when it sends them.
    public static func make(loadpoints: [Loadpoint], nowMs: Double, zone: TimeZone,
                            readiness: (Loadpoint) -> EVText.Readiness? = { _ in nil },
                            heat: Card? = nil, night: NightSummary? = nil) -> HomeGlance {
        let lp = loadpoints.first { $0.pluggedIn && $0.schedule != nil } ?? loadpoints.first
        let schedule = lp?.schedule
        let dep = schedule.map { EVText.goalClock($0, at: Date(timeIntervalSince1970: nowMs / 1000), zone: zone) }
        let window = lp.flatMap { $0.planWindows.filter { $0.toMs > nowMs }.min { $0.fromMs < $1.fromMs } }
        var reach: Double?
        if let lp, case .short(let r, _, _)? = readiness(lp) { reach = r }
        let car = Self.car(
            goalPct: schedule?.socPct, depMin: dep,
            dayWord: dep.map { dayWord(depMin: $0, days: schedule?.days ?? 0, nowMs: nowMs, zone: zone) } ?? "",
            plugged: lp?.pluggedIn ?? false, paused: lp.map(EVText.isPaused) ?? false,
            short: reach != nil, reachPct: reach,
            fromMin: window.map { minute(of: $0.fromMs, zone: zone) })
        let nightCard = night.map {
            Card(label: NodeWords.text($0.settled ? "NIGHT" : "NIGHT · SO FAR"), big: $0.big, line: $0.sub)
        } ?? Card(label: NodeWords.text("NIGHT"), big: "–", line: NodeWords.text("not told yet"))
        return HomeGlance(heat: heat, car: car, night: nightCard, nightSummary: night)
    }
}

/// What happened between 22:00 and 07:00, for the card and the sheet it
/// opens (docs/04-hem.md; the drawing's `nightOf` in `app/ux.js`). All of it
/// is Core's to send; the app only draws it.
public struct NightSummary: Equatable, Sendable {
    public enum Kind: String, Equatable, Sendable { case car, battery, gives, heat, solar }

    /// A stretch of the night in minutes after 22:00 (0 to 540).
    public struct Run: Equatable, Sendable {
        public var from: Int
        public var to: Int
        public var kind: Kind
        /// 1 for full strength; heat runs at 0.7.
        public var strength: Double = 1
    }

    public struct Lane: Equatable, Sendable {
        /// "BIL", "BATTERI", "VÄRME", "SOL": the box's words in the app's
        /// language.
        public var name: String
        public var runs: [Run]
    }

    public struct Tile: Equatable, Sendable { public var value: String; public var label: String }
    public struct Event: Equatable, Sendable { public var time: String; public var text: String }

    /// The card: "14 kr" and "sparat 26 kr".
    public var big: String
    public var sub: String
    /// The sheet: "Köpte billig el", the sentence under it, the lanes, three
    /// tiles and the night's events in order.
    public var title: String
    public var lead: String
    public var lanes: [Lane]
    public var tiles: [Tile]
    public var events: [Event]
    public var settled: Bool = true
    public var batteryChargeWh: Double = 0
    public var avgImportOreKwh: Double = 0
    public var savedOre: Double = 0
    public var currency: String = "SEK"
    public var windowEndMs: Double = 0
    public var kind: String = "koper"
}
