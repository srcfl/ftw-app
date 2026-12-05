import Foundation
import FTWShared

/// History's header: what the rows tell. A day is the day the tiles draw,
/// today first; a week is seven days on the household's clock, the last
/// seven first; a month is a calendar month, this one first (HannesB,
/// 21 Nov 2026; Fredrik chose these three first); a year is a calendar year
/// of months, this one first (Fredrik, 29 Nov 2026). Each steps back as a
/// calendar does (HannesB, 29 Nov 2026). `today` is the day's raw value,
/// kept so a phone's remembered choice still reads.
public enum HistorySpan: String, CaseIterable, Codable, Sendable {
    case today, week, month, year

    public var label: String {
        switch self {
        case .today: return NodeWords.text("Day")
        case .week: return NodeWords.text("Week")
        case .month: return NodeWords.text("Month")
        case .year: return NodeWords.text("Year")
        }
    }
}

/// A calendar month, "2026-11", as the box names it in `?month=`.
public struct MonthKey: Hashable, Comparable, Codable, Sendable, CustomStringConvertible {
    public let year: Int
    /// 1 to 12.
    public let month: Int

    public init(year: Int, month: Int) {
        let index = year * 12 + (month - 1)
        self.year = Int((Double(index) / 12).rounded(.down))
        self.month = index - self.year * 12 + 1
    }

    /// "2026-11"; nil for anything else.
    public init?(_ name: String) {
        let p = name.split(separator: "-")
        guard name.count == 7, p.count == 2, let y = Int(p[0]), let m = Int(p[1]), (1...12).contains(m) else { return nil }
        self.init(year: y, month: m)
    }

    public var description: String { String(format: "%04d-%02d", year, month) }

    /// The month `ms` falls in on `calendar`.
    public static func of(_ ms: Double, calendar: Calendar) -> MonthKey {
        let c = calendar.dateComponents([.year, .month], from: Date(timeIntervalSince1970: ms / 1000))
        return MonthKey(year: c.year ?? 1970, month: c.month ?? 1)
    }

    public func adding(_ months: Int) -> MonthKey { MonthKey(year: year, month: month + months) }

    /// Its first moment on `calendar`, in ms.
    public func startMs(calendar: Calendar) -> Double {
        (calendar.date(from: DateComponents(year: year, month: month, day: 1)).map { calendar.startOfDay(for: $0) }?.timeIntervalSince1970 ?? 0) * 1000
    }

    public static func < (a: MonthKey, b: MonthKey) -> Bool { (a.year, a.month) < (b.year, b.month) }

    /// "November", or "November 2025" in another year than `now`'s.
    public func title(now: MonthKey) -> String {
        let name = NodeWords.text(Self.names[month - 1])
        return year == now.year ? name : "\(name) \(year)"
    }

    static let names = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
}

/// One day on the household's clock: midnight to the next midnight, so 23
/// or 25 hours on the days the clocks change.
public struct PeriodDay: Hashable, Sendable {
    /// "2026-11-21", as the box names its days.
    public let key: String
    public let startMs: Double
    public let endMs: Double

    public init(key: String, startMs: Double, endMs: Double) {
        self.key = key
        self.startMs = startMs
        self.endMs = endMs
    }

    public var lengthMs: Double { endMs - startMs }
}

/// A week or a month of days, oldest first, on the household's clock, or
/// a year of months. The days after today in the current month are in it,
/// not begun, so a month always spans its whole width; so are the months
/// after this one in a year.
public struct HistoryPeriod: Hashable, Sendable {
    public enum Kind: Hashable, Sendable {
        case week
        case month(MonthKey)
        /// Its `days` are the twelve months, each named "2026-03".
        case year(Int)
    }

    public let kind: Kind
    public let days: [PeriodDay]
    /// Today's place among `days`, or nil for a month that is over. In a
    /// year, this month's place.
    public let todayIndex: Int?

    /// The days begun by now: up to today, or all of a month that is over.
    public var begun: ArraySlice<PeriodDay> { days.prefix(todayIndex.map { $0 + 1 } ?? days.count) }

    /// The period is still running: today is in it.
    public var isOpen: Bool { todayIndex != nil }

    /// A name that holds for as long as the period is the same days.
    public var id: String {
        switch kind {
        case .week: return "week \(days.last?.key ?? "")"
        case .month(let m): return "month \(m)"
        case .year(let y): return "year \(y)"
        }
    }

    /// A year's slots are months.
    public var isYear: Bool {
        if case .year = kind { return true }
        return false
    }

    /// The months of a year begun by now; a week's or a month's own.
    public var months: [MonthKey] {
        switch kind {
        case .year: return begun.compactMap { MonthKey($0.key) }
        case .month(let m): return [m]
        case .week: return Array(Set(days.compactMap { MonthKey(String($0.key.prefix(7))) })).sorted()
        }
    }

    /// The calendar week, Monday to Sunday, that holds today, or the one
    /// `back` weeks before it (HannesB's design, Fredrik 5 Dec 2026: "VECKA
    /// 48 · 23–29 NOV"). The days after today are in it, not begun, as a
    /// month's are.
    public static func week(nowMs: Double, back: Int = 0, calendar: Calendar) -> HistoryPeriod {
        week(containing: day(nowMs: nowMs, back: 7 * max(0, back), calendar: calendar), nowMs: nowMs, calendar: calendar)
    }

    /// The calendar week, Monday to Sunday, that holds `day`.
    public static func week(containing day: PeriodDay, nowMs: Double, calendar: Calendar) -> HistoryPeriod {
        let days = Self.days(from: monday(of: Date(timeIntervalSince1970: day.startMs / 1000), calendar: calendar), count: 7, calendar: calendar)
        let today = Savings.dayName(nowMs, calendar: calendar)
        return HistoryPeriod(kind: .week, days: days, todayIndex: days.firstIndex { $0.key == today })
    }

    /// The Monday on or before `date`, whatever day the locale starts its
    /// week on.
    static func monday(of date: Date, calendar: Calendar) -> Date {
        let start = calendar.startOfDay(for: date)
        let back = (calendar.component(.weekday, from: start) + 5) % 7
        return calendar.date(byAdding: .day, value: -back, to: start) ?? start
    }

    /// The week's number as the calendar on a Swedish wall has it, ISO
    /// 8601: week 1 holds the year's first Thursday.
    public var weekNumber: Int? {
        guard case .week = kind, let first = days.first else { return nil }
        var iso = Calendar(identifier: .iso8601)
        iso.timeZone = TimeZone(secondsFromGMT: 0) ?? .gmt
        // The day's name is the same in every zone.
        guard let parts = Savings.dayParts(first.key), let date = iso.date(from: parts) else { return nil }
        return iso.component(.weekOfYear, from: date)
    }

    /// The day the box names "2026-11-21", from its own midnight; nil for
    /// anything else.
    public static func day(named key: String, calendar: Calendar) -> PeriodDay? {
        guard let parts = Savings.dayParts(key), let date = calendar.date(from: parts) else { return nil }
        return days(from: date, count: 1, calendar: calendar).first
    }

    /// The day `back` days before today, from its own midnight.
    public static func day(nowMs: Double, back: Int, calendar: Calendar) -> PeriodDay {
        let today = calendar.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        let first = calendar.date(byAdding: .day, value: -max(0, back), to: today) ?? today
        return days(from: first, count: 1, calendar: calendar)[0]
    }

    /// Every day of `month`, or nil for a month that has not begun.
    public static func month(_ month: MonthKey, nowMs: Double, calendar: Calendar) -> HistoryPeriod? {
        guard month <= MonthKey.of(nowMs, calendar: calendar),
              let first = calendar.date(from: DateComponents(year: month.year, month: month.month, day: 1)),
              let count = calendar.range(of: .day, in: .month, for: first)?.count else { return nil }
        let days = Self.days(from: calendar.startOfDay(for: first), count: count, calendar: calendar)
        let today = Savings.dayName(nowMs, calendar: calendar)
        return HistoryPeriod(kind: .month(month), days: days, todayIndex: days.firstIndex { $0.key == today })
    }

    /// Every month of `year`, or nil for a year that has not begun.
    public static func year(_ year: Int, nowMs: Double, calendar: Calendar) -> HistoryPeriod? {
        let now = MonthKey.of(nowMs, calendar: calendar)
        guard year <= now.year else { return nil }
        let slots = (1...12).map { m -> PeriodDay in
            let key = MonthKey(year: year, month: m)
            return PeriodDay(key: key.description, startMs: key.startMs(calendar: calendar), endMs: key.adding(1).startMs(calendar: calendar))
        }
        return HistoryPeriod(kind: .year(year), days: slots, todayIndex: year == now.year ? now.month - 1 : nil)
    }

    /// `count` days from `first`, each from its own midnight: a calendar
    /// step, never 24 hours, so a day the clocks change keeps its length.
    static func days(from first: Date, count: Int, calendar: Calendar) -> [PeriodDay] {
        var out = [PeriodDay]()
        out.reserveCapacity(count)
        var start = calendar.startOfDay(for: first)
        for _ in 0..<count {
            let next = calendar.startOfDay(for: calendar.date(byAdding: .day, value: 1, to: start) ?? start.addingTimeInterval(86_400))
            let startMs = start.timeIntervalSince1970 * 1000
            out.append(PeriodDay(key: Savings.dayName(startMs, calendar: calendar), startMs: startMs, endMs: next.timeIntervalSince1970 * 1000))
            start = next
        }
        return out
    }

    /// Over the rows: "WEEK 48 · 23–29 NOV", "NOVEMBER 2026", "2026"
    /// (HannesB's design, Fredrik 5 Dec 2026). A period still running needs
    /// no "so far": today's bar is hatched and the days after it are empty.
    public func title(nowMs: Double, calendar: Calendar) -> String {
        switch kind {
        case .week:
            let range = SavingsGlance.range(days.first?.key ?? "", days.last?.key ?? "", calendar: calendar).text
            return (weekNumber.map { NodeWords.format("Week %@", String($0)) + " · " + range } ?? range).uppercased()
        case .month(let m):
            return (NodeWords.text(MonthKey.names[m.month - 1]) + " " + String(m.year)).uppercased()
        case .year(let y):
            return String(y)
        }
    }

    /// The labels under the strips, at their days: each weekday's letter
    /// for a week, the first of each week of a month, each month's letter
    /// for a year.
    public func axis(calendar: Calendar) -> [AxisLabel] {
        days.enumerated().compactMap { i, d in
            if case .year = kind {
                // A month's first letter, as a calendar's year page has it.
                return AxisLabel(index: i, text: String(AppWords.text(AppWords.monthLabels[i % 12]).prefix(1)).uppercased())
            }
            guard let parts = Savings.dayParts(d.key) else { return nil }
            switch kind {
            case .week:
                let weekday = calendar.component(.weekday, from: Date(timeIntervalSince1970: d.startMs / 1000))
                return AxisLabel(index: i, text: String(AppWords.text(EVText.dayLabels[(weekday + 5) % 7]).prefix(1)).uppercased())
            case .month:
                return ((parts.day ?? 1) - 1) % 7 == 0 ? AxisLabel(index: i, text: String(parts.day ?? 1)) : nil
            case .year:
                return nil
            }
        }
    }

    public struct AxisLabel: Equatable, Sendable {
        public let index: Int
        public let text: String
    }
}

/// What one node's own History view shows (Fredrik, 30 Nov 2026: from a
/// month or a year in History, a node opened on today, two days from the
/// past). A day, seven days, a month or a year, named by its own days
/// rather than by steps back from today, so a view keeps the same days
/// while the clock passes midnight.
public enum HistoryFocus: Hashable, Sendable {
    /// A day, by the box's name for it: "2026-11-21".
    case day(String)
    /// The calendar week that holds the day named; History names it by its
    /// Monday (`week(of:)`), so one week is one value.
    case week(String)
    case month(MonthKey)
    case year(Int)

    public var span: HistorySpan {
        switch self {
        case .day: return .today
        case .week: return .week
        case .month: return .month
        case .year: return .year
        }
    }

    /// The day a `.day` names; nil for the others.
    public func day(calendar: Calendar) -> PeriodDay? {
        guard case .day(let key) = self else { return nil }
        return HistoryPeriod.day(named: key, calendar: calendar)
    }

    /// The days a week, a month or a year holds; nil for a day, and for a
    /// month or a year that has not begun.
    public func period(nowMs: Double, calendar: Calendar) -> HistoryPeriod? {
        switch self {
        case .day: return nil
        case .week(let day):
            return HistoryPeriod.day(named: day, calendar: calendar).map { HistoryPeriod.week(containing: $0, nowMs: nowMs, calendar: calendar) }
        case .month(let m): return HistoryPeriod.month(m, nowMs: nowMs, calendar: calendar)
        case .year(let y): return HistoryPeriod.year(y, nowMs: nowMs, calendar: calendar)
        }
    }

    /// How many days before today a day, or the day a week is named by, is.
    func daysBack(nowMs: Double, calendar: Calendar) -> Int {
        let key: String
        switch self {
        case .day(let k), .week(let k): key = k
        case .month, .year: return 0
        }
        guard let day = HistoryPeriod.day(named: key, calendar: calendar) else { return 0 }
        let today = calendar.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        return max(0, calendar.dateComponents([.day], from: Date(timeIntervalSince1970: day.startMs / 1000), to: today).day ?? 0)
    }

    /// What its arrows may do, as History's header's: back no further than
    /// the box serves, on no further than today.
    public func steps(nowMs: Double, earliest: MonthKey?, calendar: Calendar) -> MonthSteps {
        let current = MonthKey.of(nowMs, calendar: calendar)
        switch self {
        case .day: return MonthSteps.of(daysBack: daysBack(nowMs: nowMs, calendar: calendar), step: 1, nowMs: nowMs, earliest: earliest, calendar: calendar)
        case .week:
            // On while the week does not hold today; back as a day's step.
            var steps = MonthSteps.of(daysBack: daysBack(nowMs: nowMs, calendar: calendar), step: 7, nowMs: nowMs, earliest: earliest, calendar: calendar)
            steps.forward = period(nowMs: nowMs, calendar: calendar).map { $0.todayIndex == nil && ($0.days.first?.startMs ?? 0) < nowMs } ?? false
            return steps
        case .month(let m): return MonthSteps.of(m, current: current, earliest: earliest)
        case .year(let y): return MonthSteps.of(year: y, current: current.year, earliest: earliest)
        }
    }

    /// A day, a week, a month or a year back (`by` below zero) or on, never
    /// past today.
    public func stepped(_ by: Int, nowMs: Double, calendar: Calendar) -> HistoryFocus {
        let current = MonthKey.of(nowMs, calendar: calendar)
        switch self {
        case .day, .week:
            let step = span == .week ? 7 : 1
            let back = max(0, daysBack(nowMs: nowMs, calendar: calendar) - by * step)
            let day = HistoryPeriod.day(nowMs: nowMs, back: back, calendar: calendar)
            return span == .week ? .week(of: day, nowMs: nowMs, calendar: calendar) : .day(day.key)
        case .month(let m): return .month(min(m.adding(by), current))
        case .year(let y): return .year(min(y + by, current.year))
        }
    }

    /// The newest of a span in a node's own History: yesterday, since
    /// today is the node's Today; this week, this month and this year.
    public static func newest(_ span: HistorySpan, nowMs: Double, calendar: Calendar) -> HistoryFocus {
        switch span {
        case .today: return .day(HistoryPeriod.day(nowMs: nowMs, back: 1, calendar: calendar).key)
        case .week: return .week(of: HistoryPeriod.day(nowMs: nowMs, back: 0, calendar: calendar), nowMs: nowMs, calendar: calendar)
        case .month: return .month(MonthKey.of(nowMs, calendar: calendar))
        case .year: return .year(MonthKey.of(nowMs, calendar: calendar).year)
        }
    }

    /// The calendar week that holds `day`, named by its Monday.
    public static func week(of day: PeriodDay, nowMs: Double, calendar: Calendar) -> HistoryFocus {
        .week(HistoryPeriod.week(containing: day, nowMs: nowMs, calendar: calendar).days.first?.key ?? day.key)
    }

    /// Over the view: "TODAY · SAT 5 DEC", "TUE 25 NOV", "WEEK 48 · 23–29
    /// NOV", "MARCH 2026".
    public func title(nowMs: Double, calendar: Calendar) -> String {
        if case .day = self {
            return PeriodEnergyModel.dayTitle(back: daysBack(nowMs: nowMs, calendar: calendar), nowMs: nowMs, calendar: calendar)
        }
        return period(nowMs: nowMs, calendar: calendar)?.title(nowMs: nowMs, calendar: calendar) ?? ""
    }

    /// One step in from slot `i`: a year's month, or a week's or a month's
    /// day. Nil for a day, and for a slot that has not begun.
    public func into(_ i: Int, nowMs: Double, calendar: Calendar) -> HistoryFocus? {
        guard let p = period(nowMs: nowMs, calendar: calendar), p.begun.indices.contains(i) else { return nil }
        let slot = p.begun[i]
        if p.isYear { return MonthKey(slot.key).map { .month($0) } }
        return .day(slot.key)
    }
}

/// How far the month can step: never past this month, and never before the
/// earliest month the box can serve.
public struct MonthSteps: Equatable, Sendable {
    public var back: Bool
    public var forward: Bool

    /// How far back a day or a week may step at most: the two years the
    /// box keeps its hourly record.
    public static let reachDays = 730

    /// The same for a day or a week `back` days before today: back while
    /// the day before it is in a month the box can serve and within its
    /// two years, on until today.
    public static func of(daysBack back: Int, step: Int, nowMs: Double, earliest: MonthKey?, calendar: Calendar) -> MonthSteps {
        let before = HistoryPeriod.day(nowMs: nowMs, back: back + step, calendar: calendar)
        let inReach = back + step <= reachDays
        let served = earliest.map { MonthKey.of(before.startMs, calendar: calendar) >= $0 } ?? true
        return MonthSteps(back: inReach && served, forward: back > 0)
    }

    public static func of(_ month: MonthKey, current: MonthKey, earliest: MonthKey?) -> MonthSteps {
        MonthSteps(back: earliest.map { month > $0 } ?? true, forward: month < current)
    }

    /// The same for a year: back while the box serves a month before it.
    public static func of(year: Int, current: Int, earliest: MonthKey?) -> MonthSteps {
        MonthSteps(back: earliest.map { year > $0.year } ?? true, forward: year < current)
    }
}
