import Foundation
import FTWShared

/// The price view's three tabs (HannesB's design, Fredrik 5 Dec 2026):
/// today and tomorrow from the prices the phone holds, and the box's
/// stored prices further back.
public enum PriceTab: String, CaseIterable, Sendable {
    case today, tomorrow, history

    public var label: String {
        switch self {
        case .today: return NodeWords.text("Today")
        case .tomorrow: return NodeWords.text("Tomorrow")
        case .history: return HomeTab.history.title
        }
    }
}

/// How long a stretch of history shows: a day of quarters, seven days or
/// thirty of daily means, or twelve months of monthly means.
public enum PriceSpan: String, CaseIterable, Sendable {
    case day, week, month, year

    public var label: String {
        switch self {
        case .day: return NodeWords.text("Day")
        case .week: return NodeWords.text("Week")
        case .month: return NodeWords.text("Month")
        case .year: return NodeWords.text("Year")
        }
    }

    /// How many steps back the arrows go: a month of days, eight weeks, a
    /// year of thirty days, two years.
    public var maxBack: Int {
        switch self {
        case .day: return 30
        case .week: return 8
        case .month: return 12
        case .year: return 2
        }
    }

    /// What the box groups the rows by.
    public var per: String { self == .year ? Contract.pricePerMonth : Contract.pricePerDay }
}

/// One stretch of history and the equally long stretch before it, which
/// the rings hold it against. Every stretch ends before today, which has
/// its own tab: one step back is yesterday, the seven days to yesterday,
/// the thirty days to yesterday, or the twelve whole months before this
/// one. A year is calendar months, since the box sums by month.
public struct PricePeriod: Hashable, Sendable {
    public let span: PriceSpan
    public let back: Int
    public let fromMs: Double
    public let toMs: Double
    /// Where the stretch before it starts; it ends at `fromMs`.
    public let beforeFromMs: Double
    /// Each row's start in order, and the end of the last.
    public let edges: [Double]

    public var id: String { "\(span.rawValue) \(Int(fromMs))-\(Int(toMs))" }

    public static func make(_ span: PriceSpan, back: Int, nowMs: Double, calendar: Calendar) -> PricePeriod {
        let back = max(1, min(span.maxBack, back))
        let today = calendar.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        func ms(_ d: Date) -> Double { d.timeIntervalSince1970 * 1000 }
        func days(_ n: Int, from d: Date) -> Date { calendar.date(byAdding: .day, value: n, to: d) ?? d }
        func months(_ n: Int, from d: Date) -> Date { calendar.date(byAdding: .month, value: n, to: d) ?? d }
        switch span {
        case .day, .week, .month:
            let length = span == .day ? 1 : span == .week ? 7 : 30
            let end = days(-(back - 1) * length, from: today)
            let start = days(-length, from: end)
            let before = days(-length, from: start)
            return PricePeriod(span: span, back: back, fromMs: ms(start), toMs: ms(end), beforeFromMs: ms(before),
                               edges: (0...length).map { ms(days($0, from: start)) })
        case .year:
            let thisMonth = calendar.date(from: calendar.dateComponents([.year, .month], from: today)) ?? today
            let end = months(-(back - 1) * 12, from: thisMonth)
            let start = months(-12, from: end)
            let before = months(-12, from: start)
            return PricePeriod(span: span, back: back, fromMs: ms(start), toMs: ms(end), beforeFromMs: ms(before),
                               edges: (0...12).map { ms(months($0, from: start)) })
        }
    }

    /// The same span a step older or newer, inside its reach.
    public func stepped(_ by: Int, nowMs: Double, calendar: Calendar) -> PricePeriod {
        .make(span, back: back + by, nowMs: nowMs, calendar: calendar)
    }

    public var canStepBack: Bool { back < span.maxBack }
    public var canStepForward: Bool { back > 1 }

    /// "FRI 4 DEC", "27 NOV – 3 DEC", "DEC 2025 – NOV 2026".
    public func label(calendar: Calendar) -> String {
        let first = Date(timeIntervalSince1970: fromMs / 1000)
        let last = Date(timeIntervalSince1970: (toMs - 1) / 1000)
        switch span {
        case .day:
            return Self.dayName(first, calendar: calendar)
        case .week, .month:
            return Self.dayMonth(first, calendar: calendar) + " – " + Self.dayMonth(last, calendar: calendar)
        case .year:
            return Self.monthYear(first, calendar: calendar) + " – " + Self.monthYear(last, calendar: calendar)
        }
    }

    /// What the hero says over the stretch's mean: "Average for the week".
    public var averageWord: String {
        switch span {
        case .day: return NodeWords.text("Average for the day")
        case .week: return NodeWords.text("Average for the week")
        case .month: return NodeWords.text("Average for 30 days")
        case .year: return NodeWords.text("Average for the year")
        }
    }

    /// What the rings hold this stretch against.
    public var compareWord: String {
        switch span {
        case .day: return NodeWords.text("The rings show the price against the day before")
        case .week: return NodeWords.text("The rings show the price against the week before")
        case .month: return NodeWords.text("The rings show the price against the 30 days before")
        case .year: return NodeWords.text("The rings show the price against the year before")
        }
    }

    /// The box's rows for this stretch, and for the stretch before.
    public func split(_ summary: PriceSummary) -> (now: [PriceSummary.Row], before: [PriceSummary.Row]) {
        let rows = summary.rows.filter { $0.startMs < toMs && $0.endMs > beforeFromMs }
        return (rows.filter { $0.startMs >= fromMs }, rows.filter { $0.startMs < fromMs })
    }

    /// A point per row of the stretch, in the price this phone shows,
    /// named as a finger reads it. A row the box has no answer for is a
    /// gap.
    public func points(_ summary: PriceSummary, shown: PriceShown, vatPermille: Int?, calendar: Calendar) -> [PriceChart.Point] {
        let rows = split(summary).now
        return edges.dropLast().map { start in
            let row = rows.first { abs($0.startMs - start) < 3_600_000 * 2 }
            let date = Date(timeIntervalSince1970: start / 1000)
            let name = span == .year ? Self.monthYear(date, calendar: calendar) : Self.dayName(date, calendar: calendar)
            guard let row, let s = shown.stats(row, vatPermille: vatPermille) else {
                return PriceChart.Point(minor: nil, partial: false, name: name)
            }
            return PriceChart.Point(minor: s.meanMinor, partial: row.isPartial, name: name)
        }
    }

    /// The axis under a longer stretch: each weekday of a week, every
    /// seventh day of thirty, each month's first letter.
    public func ticks(calendar: Calendar) -> [(Double, String)] {
        let starts = edges.dropLast().map { Date(timeIntervalSince1970: $0 / 1000) }
        return starts.enumerated().compactMap { i, d in
            switch span {
            case .day:
                return nil
            case .week:
                return (Double(i) + 0.5, Self.weekday(d, calendar: calendar))
            case .month:
                return [0, 7, 14, 21, 29].contains(i) ? (Double(i) + 0.5, String(calendar.component(.day, from: d))) : nil
            case .year:
                return (Double(i) + 0.5, String(Self.month(d, calendar: calendar).prefix(1)))
            }
        }
    }

    /// Under the curve, what a point is.
    public var caption: String {
        span == .day ? "" : PriceChart.curveWord(months: span == .year)
    }

    // MARK: Names

    static func weekday(_ d: Date, calendar: Calendar) -> String {
        let weekday = calendar.component(.weekday, from: d)
        return AppWords.text(EVText.dayLabels[(weekday + 5) % 7]).uppercased()
    }

    static func month(_ d: Date, calendar: Calendar) -> String {
        AppWords.text(AppWords.monthLabels[calendar.component(.month, from: d) - 1]).uppercased()
    }

    /// "4 DEC"
    static func dayMonth(_ d: Date, calendar: Calendar) -> String {
        "\(calendar.component(.day, from: d)) " + month(d, calendar: calendar)
    }

    /// "FRI 4 DEC"
    static func dayName(_ d: Date, calendar: Calendar) -> String {
        weekday(d, calendar: calendar) + " " + dayMonth(d, calendar: calendar)
    }

    /// "DEC 2025"
    static func monthYear(_ d: Date, calendar: Calendar) -> String {
        month(d, calendar: calendar) + " " + String(calendar.component(.year, from: d))
    }
}

/// A day of quarters in the price view: today, tomorrow or a day of
/// history, midnight to midnight, with both midnights on the axis.
public enum PriceDay {
    public static func chart(_ slots: [PriceSlot], fromMs: Double, toMs: Double, nowMs: Double, plan: PlanEntry?, currency: String, clock: ZoneClock) -> PriceChart {
        let holdsNow = nowMs >= fromMs && nowMs < toMs
        var chart = PriceChart.build(slots, currency: currency, nowMs: nowMs, fromMs: fromMs, spanMs: toMs - fromMs,
                                     everyHours: holdsNow ? 3 : 6, plan: plan, clock: clock)
        chart.hours = [PriceChart.Tick(ms: fromMs, label: String(clock.label(fromMs).prefix(2)))] + chart.hours
            + [PriceChart.Tick(ms: toMs, label: String(clock.label(toMs).prefix(2)))]
        return chart
    }

    /// The local midnight `days` after the one `ms` is in.
    public static func midnight(_ ms: Double, days: Int = 0, calendar: Calendar) -> Double {
        let d = calendar.startOfDay(for: Date(timeIntervalSince1970: ms / 1000))
        return (calendar.date(byAdding: .day, value: days, to: d) ?? d).timeIntervalSince1970 * 1000
    }
}
