import Foundation
import FTWShared

/// A car's goals as the Laddmål sheet edits them (HannesB's design, Fredrik,
/// 5 Dec 2026), on a box that lists `car.goals` (srcfl/ftw#2186): each
/// weekday has its own ready time and level, or none. No weekday is in two
/// goals, and one goal for the next time alone (`days` 0) may stay beside
/// the week, as the box keeps it: eight goals at most.
public struct GoalWeek: Equatable, Sendable {
    /// One weekday's goal.
    public struct Day: Equatable, Sendable {
        public var targetPermille: Int
        /// Minutes after midnight in the box's time zone.
        public var readyByMin: Int
        public var finishAtLimit: Bool

        public init(targetPermille: Int, readyByMin: Int, finishAtLimit: Bool = false) {
            self.targetPermille = targetPermille
            self.readyByMin = readyByMin
            self.finishAtLimit = finishAtLimit
        }

        init(_ g: Car.Goal) {
            self.init(targetPermille: g.targetPermille, readyByMin: g.readyByMin, finishAtLimit: g.finishAtLimit)
        }
    }

    /// Monday first, as the box counts its days.
    public var days: [Day?]
    /// A goal for the next departure alone, kept as it was.
    public var once: Car.Goal?

    /// The car's list, or its one goal from a box that sends no list.
    public init(_ goals: [Car.Goal]) {
        var days = [Day?](repeating: nil, count: 7)
        var once: Car.Goal?
        for g in goals {
            let mask = g.days & 0x7F
            guard mask != 0 else {
                once = once ?? g
                continue
            }
            for d in 0..<7 where mask & (1 << d) != 0 && days[d] == nil { days[d] = Day(g) }
        }
        self.days = days
        self.once = once
    }

    public init(car: Car) {
        self.init(car.goals.isEmpty ? car.goal.map { [$0] } ?? [] : car.goals)
    }

    /// The list as the box keeps it: days alike become one goal, in the
    /// order of each goal's first weekday, and the once goal last.
    public var goals: [Car.Goal] {
        var out = [Car.Goal]()
        for d in 0..<7 {
            guard let day = days[d] else { continue }
            if let i = out.firstIndex(where: { $0.targetPermille == day.targetPermille && $0.readyByMin == day.readyByMin && $0.finishAtLimit == day.finishAtLimit }) {
                out[i].days |= 1 << d
            } else {
                out.append(Car.Goal(targetPermille: day.targetPermille, readyByMin: day.readyByMin, days: 1 << d, finishAtLimit: day.finishAtLimit))
            }
        }
        if let once { out.append(once) }
        return out
    }

    /// Sets the days chosen to one ready time and level. A day that had a
    /// goal keeps its "to the car's own limit".
    public mutating func set(_ chosen: [Int], readyByMin: Int, targetPermille: Int) {
        for d in chosen where (0..<7).contains(d) {
            days[d] = Day(targetPermille: targetPermille, readyByMin: readyByMin, finishAtLimit: days[d]?.finishAtLimit ?? false)
        }
    }

    /// The days chosen lose their goal.
    public mutating func clear(_ chosen: [Int]) {
        for d in chosen where (0..<7).contains(d) { days[d] = nil }
    }

    /// Sets the goal for the next departure alone (Fredrik, 5 Dec 2026):
    /// the weekdays stay. A goal that ran to the car's own limit keeps that.
    public mutating func setOnce(readyByMin: Int, targetPermille: Int) {
        once = Car.Goal(targetPermille: targetPermille, readyByMin: readyByMin, days: 0, finishAtLimit: once?.finishAtLimit ?? false)
    }

    /// The goal a selection shows: its first day's, or nil when that day
    /// has none.
    public func first(_ chosen: [Int]) -> Day? {
        chosen.sorted().first.flatMap { days[$0] }
    }

    /// The selection the sheet opens on: weekdays, or the weekend when the
    /// next departure is on it.
    public static let weekdays = [0, 1, 2, 3, 4]
    public static let weekend = [5, 6]
    public static let all = Array(0..<7)

    // MARK: What the box takes

    /// What the box would refuse in the list, in words; nil when it takes
    /// it.
    public static func fault(_ goals: [Car.Goal]) -> String? {
        if goals.count > 8 { return CarWords.text("A car keeps at most eight goals.") }
        var seen = 0
        for g in goals where g.days & 0x7F != 0 {
            if seen & g.days != 0 { return CarWords.text("A day can have one goal.") }
            seen |= g.days & 0x7F
        }
        if goals.filter({ $0.days & 0x7F == 0 }).count > 1 { return CarWords.text("Only one goal can be for next time.") }
        for g in goals {
            guard (0..<1440).contains(g.readyByMin) else { return AppWords.text("Choose a valid ready time.") }
            guard g.finishAtLimit || (100...1000).contains(g.targetPermille) else { return AppWords.text("Choose a charge target from 10 to 100 %.") }
        }
        return nil
    }

    /// The list as `car.goal.set` takes it: each goal in the op's own keys,
    /// the level as a fraction.
    public static func wire(_ goals: [Car.Goal]) -> CBOR {
        .array(goals.map { g in
            var pairs: [(String, CBOR)] = [("target", .number(Double(g.targetPermille) / 1000)), ("ready_by_min", .int(g.readyByMin))]
            if g.days & 0x7F != 0 { pairs.append(("days", .int(g.days & 0x7F))) }
            if g.finishAtLimit { pairs.append(("finish_at_limit", .bool(true))) }
            return .map(pairs)
        })
    }

    // MARK: Words

    /// "MON–FRI", "EVERY DAY", "MON, WED", "NO DAY CHOSEN": the days a
    /// selection holds, in the sheet's mono line.
    public static func range(_ chosen: [Int]) -> String {
        let s = Array(Set(chosen.filter { (0..<7).contains($0) })).sorted()
        guard !s.isEmpty else { return CarWords.text("No day chosen").uppercased(with: locale) }
        if s == all { return AppWords.text("every day").uppercased(with: locale) }
        var parts = [String]()
        var a = s[0], b = s[0]
        for d in s.dropFirst() + [99] {
            if d == b + 1 {
                b = d
                continue
            }
            let la = AppWords.text(EVText.dayLabels[a]), lb = AppWords.text(EVText.dayLabels[b])
            parts.append(a == b ? la : b == a + 1 ? "\(la), \(lb)" : "\(la)–\(lb)")
            a = d
            b = d
        }
        return parts.joined(separator: ", ").uppercased(with: locale)
    }

    /// "80 % by 07:00", or "The car's limit by 07:00".
    public static func line(_ g: Car.Goal) -> String {
        let time = AppWords.clock(minute: g.readyByMin)
        if g.finishAtLimit { return CarWords.format("The car's limit by %@", time) }
        return CarWords.format("%1$@ by %2$@", AppWords.percent(Double(g.targetPermille) / 10), time)
    }

    /// "today", "tomorrow Tuesday", "Wednesday", else "12 Dec": the day of
    /// the next departure, on the household clock.
    public static func day(_ ms: Double, nowMs: Double, zone: TimeZone) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let at = Date(timeIntervalSince1970: ms / 1000)
        let now = Date(timeIntervalSince1970: nowMs / 1000)
        let days = cal.dateComponents([.day], from: cal.startOfDay(for: now), to: cal.startOfDay(for: at)).day ?? 0
        let name = CarWords.text(weekdays7[(cal.component(.weekday, from: at) + 5) % 7])
        switch days {
        case 0: return CarWords.text("today")
        case 1: return CarWords.format("tomorrow %@", name)
        case 2..<7: return name
        default:
            let c = cal.dateComponents([.day, .month], from: at)
            return "\(c.day ?? 1) \(AppWords.text(AppWords.monthLabels[((c.month ?? 1) + 11) % 12]))"
        }
    }

    /// The day of a goal's next departure, and "only next time" when the
    /// goal is for that departure alone.
    public static func departure(_ g: Car.Goal, ms: Double, nowMs: Double, zone: TimeZone) -> String {
        let when = day(ms, nowMs: nowMs, zone: zone)
        return g.days & 0x7F == 0 ? CarWords.format("%@ · only next time", when) : when
    }

    /// The next departure of a goal, on the household clock: Core's
    /// `NextDeadlineUTC`.
    public static func nextMs(_ g: Car.Goal, nowMs: Double, zone: TimeZone) -> Double {
        EVText.nextDeadlineMs(CarsModel.schedule(g, nowMs: nowMs, zone: zone), nowMs: nowMs, zone: zone)
    }

    /// "Monday", for VoiceOver on a day of the sheet; Monday is 0.
    public static func weekdayName(_ d: Int) -> String {
        CarWords.text(weekdays7[min(6, max(0, d))])
    }

    public static var locale: Locale { Locale(identifier: AppWords.language == .sv ? "sv_SE" : "en_GB") }

    static let weekdays7 = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
}
