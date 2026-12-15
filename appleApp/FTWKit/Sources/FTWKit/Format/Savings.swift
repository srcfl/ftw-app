import Foundation
import FTWShared

/// What the box says the home saved, from `GET /api/savings/daily`, as the
/// box gave it. A day is the box's row; a week or a month is the box's own
/// totals for that many days. The app adds no money up itself.
///
/// The comparison is the box's `baseline_cost_ore`: the same use bought
/// from the grid with no solar and no battery. The box also sends a
/// self-consumption baseline, and it is not read: that baseline drains the
/// battery and can read cheaper than what FTW did, so it would call a good
/// day a loss.
public enum Savings {
    /// The share of a span's time the box must have priced for its money to
    /// stand without "partial".
    public static let wholeCoverage = 0.95

    public enum Period: String, CaseIterable, Codable, Sendable {
        case day, week, month

        public var label: String {
            switch self {
            case .day: return AppWords.text("Day")
            case .week: return AppWords.text("Week")
            case .month: return AppWords.text("Month")
            }
        }
    }

    /// One day's row, or a span's totals, in the box's own figures.
    public struct Figures: Codable, Equatable, Sendable {
        /// "2026-10-15"; empty for a span's totals.
        public var day: String
        /// Whether the box had any price for it. Without one, no money is
        /// shown.
        public var priced: Bool
        public var savedMinor: Double
        /// The bill over the time the saving compares, the box's
        /// `compared_actual_cost_ore` (srcfl/ftw#2144). An older box sends
        /// only the whole bill.
        public var actualMinor: Double
        public var baselineMinor: Double
        /// What buying cost and what selling paid. The box gives these per
        /// day, not in its totals.
        public var boughtMinor: Double?
        public var soldMinor: Double?
        public var importWh: Double
        public var exportWh: Double
        /// The share of the time the box knew the home's use and had a
        /// price for, 0 to 1: the time the saving compares.
        public var pricedCoverage: Double
        /// Today's row while the day runs, on a box that forecasts it.
        public var forecast: Forecast? = nil
        /// The share of the time the box knew the home's use, 0 to 1. Nil
        /// from a box that does not say, which counts as the whole time.
        public var historyCoverage: Double? = nil

        public var partial: Bool { priced && pricedCoverage < Savings.wholeCoverage }

        /// Spans of the box's own figures as one: its money and energy
        /// summed, the share priced weighted by `weights` (their days).
        public static func summed(_ list: [Figures], weights: [Double]) -> Figures {
            func sum(_ key: KeyPath<Figures, Double>) -> Double { list.reduce(0) { $0 + $1[keyPath: key] } }
            func maybe(_ key: KeyPath<Figures, Double?>) -> Double? {
                list.allSatisfy { $0[keyPath: key] != nil } ? list.reduce(0) { $0 + ($1[keyPath: key] ?? 0) } : nil
            }
            let w = weights.reduce(0, +)
            let coverage = w > 0 ? zip(list, weights).reduce(0) { $0 + $1.0.pricedCoverage * $1.1 } / w : 0
            let known = list.allSatisfy { $0.historyCoverage == nil } || w <= 0
                ? nil : zip(list, weights).reduce(0) { $0 + ($1.0.historyCoverage ?? 1) * $1.1 } / w
            return Figures(day: "", priced: list.contains(where: \.priced), savedMinor: sum(\.savedMinor), actualMinor: sum(\.actualMinor),
                           baselineMinor: sum(\.baselineMinor), boughtMinor: maybe(\.boughtMinor), soldMinor: maybe(\.soldMinor),
                           importWh: sum(\.importWh), exportWh: sum(\.exportWh), pricedCoverage: coverage, historyCoverage: known)
        }
    }

    /// The box's forecast for today while it runs (srcfl/ftw#2135): the day
    /// so far and the plan from now to midnight, priced as the box prices a
    /// measured quarter. Absent, never zero, when the box cannot say.
    public struct Forecast: Codable, Equatable, Sendable {
        /// Where the day lands at midnight if the plan holds: the figure Day
        /// shows (Fredrik, 29 Nov 2026), as a finished day will read.
        public var closingMinor: Double
        /// The plan's part, from now to midnight.
        public var planMinor: Double
        /// The battery's energy at midnight against the midnight that began
        /// the day, and what it is worth at the day's mean import price.
        public var storedWh: Double
        public var storedMinor: Double

        public init(closingMinor: Double, planMinor: Double, storedWh: Double, storedMinor: Double) {
            self.closingMinor = closingMinor
            self.planMinor = planMinor
            self.storedWh = storedWh
            self.storedMinor = storedMinor
        }

        static func parse(_ row: JSON?) -> Forecast? {
            guard let row, row.object != nil,
                  let closing = row["closing_saved_ore"]?.number, closing.isFinite,
                  let plan = row["plan_saved_ore"]?.number, plan.isFinite else { return nil }
            func n(_ key: String) -> Double { row[key]?.number.flatMap { $0.isFinite ? $0 : nil } ?? 0 }
            return Forecast(closingMinor: closing, planMinor: plan, storedWh: n("stored_wh"), storedMinor: n("stored_ore"))
        }
    }

    /// One answer: the days oldest first, and the box's totals for them.
    public struct Answer: Codable, Equatable, Sendable {
        public var days: [Figures]
        public var totals: Figures?
        /// The box's zone, which names its days.
        public var tz: String?
        /// The calendar month asked for by name, as the box named it back.
        /// A box that cannot read a month names none.
        public var month: String?

        public init(days: [Figures], totals: Figures?, tz: String?, month: String? = nil) {
            self.days = days
            self.totals = totals
            self.tz = tz
            self.month = month
        }
    }

    /// The box's answer. A box with no price area answers no days at all.
    public static func answer(_ wire: JSON?) -> Answer {
        let days = (wire?["days"]?.array ?? []).compactMap { row -> Figures? in
            guard let day = row["day"]?.string, dayParts(day) != nil else { return nil }
            return figures(row, day: day, priced: row["resolution"]?.string != "no_prices")
        }
        .sorted { $0.day < $1.day }
        let totals = wire?["totals"].flatMap { $0.object == nil ? nil : figures($0, day: "", priced: days.contains(where: \.priced)) }
        return Answer(days: days, totals: days.isEmpty ? nil : totals, tz: wire?["tz"]?.string, month: wire?["month"]?.string)
    }

    static func figures(_ row: JSON, day: String, priced: Bool) -> Figures {
        func n(_ key: String) -> Double { row[key]?.number.flatMap { $0.isFinite ? $0 : nil } ?? 0 }
        func maybe(_ key: String) -> Double? { row[key]?.number.flatMap { $0.isFinite ? $0 : nil } }
        return Figures(
            day: day,
            priced: priced,
            savedMinor: n("saved_ore"),
            actualMinor: maybe("compared_actual_cost_ore") ?? n("actual_cost_ore"),
            baselineMinor: n("baseline_cost_ore"),
            boughtMinor: maybe("import_cost_ore"),
            soldMinor: maybe("export_revenue_ore"),
            importWh: max(0, n("import_wh")),
            exportWh: max(0, n("export_wh")),
            pricedCoverage: min(1, max(0, n("priced_coverage_pct"))),
            forecast: day.isEmpty ? nil : Forecast.parse(row["forecast"]),
            historyCoverage: maybe("history_coverage_pct").map { min(1, max(0, $0)) }
        )
    }

    /// "2026-10-15" as year, month and day.
    static func dayParts(_ day: String) -> DateComponents? {
        let p = day.split(separator: "-")
        guard day.count == 10, p.count == 3, let y = Int(p[0]), let m = Int(p[1]), let d = Int(p[2]), (1...12).contains(m), (1...31).contains(d) else { return nil }
        return DateComponents(year: y, month: m, day: d)
    }

    /// The day `ms` falls on, on `calendar`: "2026-10-15".
    public static func dayName(_ ms: Double, calendar: Calendar) -> String {
        let c = calendar.dateComponents([.year, .month, .day], from: Date(timeIntervalSince1970: ms / 1000))
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }

    /// How many days the month so far holds on `calendar`, today included.
    public static func monthDays(_ ms: Double, calendar: Calendar) -> Int {
        calendar.component(.day, from: Date(timeIntervalSince1970: ms / 1000))
    }
}

// MARK: - What the screen says

/// The savings screen as values: the hero, two reserved lines under the
/// chart, the bars and the footer, for one period. Built once per change
/// of answer, period or minute. Every figure is the box's.
public struct SavingsGlance: Equatable, Sendable {
    /// What the hero and the two lines say, for the period or for one day
    /// under a finger.
    public struct Reading: Equatable, Sendable {
        /// "18,40", or "—" when the box has no money to say.
        public var figure: String
        public var unit: String
        /// "Saved today so far", "Cost more 9–15 Oct"
        public var word: String
        /// "PARTIAL" when the box had prices for less than 95 % of the time.
        public var kicker: String?
        /// The figure is the box's money, not a dash.
        public var known: Bool
        /// Two lines at most.
        public var lines: [String]
        /// The span cost more than it would have with no solar or battery.
        public var lost = false
    }

    public var period: Savings.Period
    public var reading: Reading
    public var chart: SavingsChart
    /// "AS OF 14:32", mono.
    public var footer: String
    /// Nothing from the box yet: the shape of the screen, redacted.
    public var placeholder: Bool
    /// "+12 % VS WEEK 47", mono, under History's hero.
    public var compare: String? = nil

    /// The savings block's line under History, as HannesB drew it: "90 kr
    /// against no solar or battery". Under Day the words alone, since the
    /// day's figure is a forecast or the day before's; the box's own words
    /// while it has no figure.
    public var blockLine: String {
        if period == .day { return AppWords.text("Against no solar or battery") }
        guard reading.known else { return reading.lines.first ?? reading.word }
        return AppWords.format(reading.lost ? "%@ more than with no solar or battery" : "%@ against no solar or battery",
                               reading.figure + "\u{00A0}" + reading.unit)
    }

    /// The period from the answer that holds it: the day and the week from
    /// the last seven days, the month from the month so far.
    public static func make(period: Savings.Period, answer: Stamped<Savings.Answer>?, problem: String? = nil, nowMs: Double, currency: String) -> SavingsGlance {
        make(period: period, answer: answer, problem: problem, nowMs: nowMs, currency: currency, name: nil)
    }

    /// The same, with the span named as History's hero names it ("this
    /// week", "in November") in place of its dates.
    static func make(period: Savings.Period, answer: Stamped<Savings.Answer>?, problem: String?, nowMs: Double, currency: String, name: Phrase?) -> SavingsGlance {
        guard let answer else { return waiting(period, problem: problem, currency: currency) }
        let a = answer.value
        let zone = EVText.householdZone(boxTZ: a.tz)
        let calendar = EVText.calendar(zone)
        let money = SavingsMoney(currency: currency)
        let today = Savings.dayName(nowMs, calendar: calendar)
        let footer = Self.footer(answer, nowMs: nowMs, zone: zone)
        guard let last = a.days.last else {
            let reading = Reading(figure: "—", unit: money.unit, word: AppWords.text("Savings"), kicker: nil, known: false,
                                  lines: [AppWords.text("Your box counts savings once it knows your price area.")])
            return SavingsGlance(period: period, reading: reading, chart: .empty, footer: footer, placeholder: false)
        }
        // A day's saving is said once the day is over. Mid-day it is not
        // known: a battery charged in the morning for the evening reads as
        // a loss until the evening comes (xorath and Fredrik, 10 Nov 2026).
        let closed = a.days.lastIndex { $0.day != today }
        // Under today's forecast no finished day stands out.
        let forecasting = period == .day && a.days.last(where: { $0.day == today })?.forecast != nil
        let chart = SavingsChart.make(a.days, focus: period == .day && !forecasting ? closed : nil, today: today, calendar: calendar, money: money)
        let reading: Reading
        switch period {
        case .day:
            if let row = a.days.last(where: { $0.day == today }), let f = row.forecast {
                reading = Self.forecast(f, soFar: row, money: money)
            } else if let closed {
                let d = a.days[closed]
                reading = Self.reading(d, when: Self.when(day: d.day, today: today, calendar: calendar), money: money)
            } else {
                reading = Self.counting(money)
            }
        case .week, .month:
            let first = a.days.first?.day ?? last.day
            let span = name ?? (first == last.day ? Self.when(day: last.day, today: today, calendar: calendar) : Self.range(first, last.day, calendar: calendar))
            if let totals = a.totals {
                reading = Self.reading(totals, when: span, money: money)
            } else {
                let word = span.isToday ? AppWords.text("Saved today so far") : AppWords.format("Saved %@", span.text)
                reading = Reading(figure: "—", unit: money.unit, word: word, kicker: nil, known: false, lines: [])
            }
        }
        return SavingsGlance(period: period, reading: reading, chart: chart, footer: footer, placeholder: false)
    }

    /// Today while it runs, as the box forecasts it: where the day lands at
    /// midnight if the plan holds, what the plan adds to the day so far,
    /// and the energy the battery carries over midnight, which the figure
    /// leaves out (Fredrik, 29 Nov 2026: the closing figure, the stored
    /// energy one tap away). One short line each, for the savings view's
    /// two; money lost says so in words, never with a minus sign.
    static func forecast(_ f: Savings.Forecast, soFar: Savings.Figures, money: SavingsMoney) -> Reading {
        func lost(_ m: Double) -> Bool { m < 0 && money.figure(m) != money.figure(0) }
        let netMinor = f.closingMinor + f.storedMinor
        let more = lost(netMinor)
        var lines = [AppWords.format(lost(f.planMinor) ? "The plan takes %@ by midnight" : "The plan adds %@ by midnight", money.text(abs(f.planMinor)))]
        if abs(f.storedWh) >= 100 {
            lines.append(AppWords.format(f.storedWh > 0 ? "Battery: %@ more at midnight, worth %@" : "Battery: %@ less at midnight, worth %@",
                                         AppWords.energy(abs(f.storedWh)), money.text(abs(f.storedMinor))))
        }
        return Reading(figure: money.figure(netMinor), unit: money.unit, word: AppWords.text(more ? "Cost more today, forecast" : "Saved today, forecast"),
                       kicker: nil, known: true, lines: lines, lost: more)
    }

    /// What the hero and the lines say for one row or one span's totals.
    static func reading(_ f: Savings.Figures, when: Phrase, money: SavingsMoney) -> Reading {
        guard f.priced else {
            let word = when.isToday ? AppWords.text("Saved today so far") : AppWords.format("Saved %@", when.text)
            return Reading(figure: "—", unit: money.unit, word: word, kicker: nil, known: false,
                           lines: [AppWords.text("The box had no prices then, so it counts no money.")])
        }
        let more = f.savedMinor < 0 && money.figure(f.savedMinor) != money.figure(0)
        let word: String
        switch (more, when.isToday) {
        case (false, true): word = AppWords.text("Saved today so far")
        case (true, true): word = AppWords.text("Cost more today so far")
        case (false, false): word = AppWords.format("Saved %@", when.text)
        case (true, false): word = AppWords.format("Cost more %@", when.text)
        }
        let cost = f.actualMinor < 0 && money.figure(f.actualMinor) != money.figure(0)
            ? AppWords.format("Earned %@", money.text(f.actualMinor))
            : AppWords.format("Cost %@", money.text(f.actualMinor))
        var lines = [cost + " · " + AppWords.format("with no solar or battery %@", money.text(f.baselineMinor))]
        if f.partial {
            lines.append(partialLine(f))
        } else if let bought = f.boughtMinor, let sold = f.soldMinor {
            lines.append(AppWords.format("Bought for %@, sold for %@", money.text(bought), money.text(sold)))
        } else {
            lines.append(AppWords.format("Bought %@, sold %@", AppWords.energy(f.importWh), AppWords.energy(f.exportWh)))
        }
        return Reading(figure: money.figure(f.savedMinor), unit: money.unit, word: word,
                       kicker: f.partial ? AppWords.text("PARTIAL") : nil, known: true, lines: lines, lost: more)
    }

    /// Why a partial span is partial (srcfl/ftw#2144): the box did not know
    /// the home's use (a device that reported no power, or no record), it
    /// had no prices, or both. About 1 % of a day goes unpriced where an
    /// interval straddles a price slot, so a price gap must reach 5 % to be
    /// named.
    static func partialLine(_ f: Savings.Figures) -> String {
        let known = f.historyCoverage ?? 1
        let home = known < Savings.wholeCoverage
        let prices = !home || known - f.pricedCoverage >= 1 - Savings.wholeCoverage
        if home && prices {
            return AppWords.format("Home use and prices known %@ of the time.", AppWords.percent(f.pricedCoverage * 100))
        }
        if home { return AppWords.format("The box knew home use for %@ of the time.", AppWords.percent(known * 100)) }
        return AppWords.format("The box had prices for %@ of the time.", AppWords.percent(f.pricedCoverage * 100))
    }

    /// A day or a span, in words for the hero.
    struct Phrase: Equatable {
        var text: String
        var isToday = false
    }

    /// "today so far" for today, "yesterday", else "Tue 14 Oct".
    static func when(day: String, today: String, calendar: Calendar) -> Phrase {
        if day == today { return Phrase(text: "", isToday: true) }
        if day == yesterday(today, calendar: calendar) { return Phrase(text: AppWords.text("yesterday")) }
        return Phrase(text: dayText(day, calendar: calendar))
    }

    /// "yesterday", "on Thursday" for the rest of the week before today,
    /// else "Tue 14 Oct": a day gone by as History's hero names it.
    static func recent(day: String, today: String, calendar: Calendar) -> Phrase {
        let w = when(day: day, today: today, calendar: calendar)
        guard !w.isToday, day != yesterday(today, calendar: calendar),
              let a = Savings.dayParts(day).flatMap({ calendar.date(from: $0) }),
              let b = Savings.dayParts(today).flatMap({ calendar.date(from: $0) }),
              let back = calendar.dateComponents([.day], from: a, to: b).day, back > 0, back < 7 else { return w }
        let names = ["on Monday", "on Tuesday", "on Wednesday", "on Thursday", "on Friday", "on Saturday", "on Sunday"]
        return Phrase(text: AppWords.text(names[(calendar.component(.weekday, from: a) + 5) % 7]))
    }

    /// The day before `today`, by name.
    static func yesterday(_ today: String, calendar: Calendar) -> String? {
        guard let parts = Savings.dayParts(today), let date = calendar.date(from: parts),
              let before = calendar.date(byAdding: .day, value: -1, to: date) else { return nil }
        return Savings.dayName(before.timeIntervalSince1970 * 1000, calendar: calendar)
    }

    /// Today, before it is over: no figure and no verdict.
    static func counting(_ money: SavingsMoney) -> Reading {
        Reading(figure: "—", unit: money.unit, word: AppWords.text("Today"), kicker: nil, known: false,
                lines: [AppWords.text("Your box counts the day's saving once the day is over.")])
    }

    /// "Tue 14 Oct" / "tis 14 okt".
    static func dayText(_ day: String, calendar: Calendar) -> String {
        guard let parts = Savings.dayParts(day), let date = calendar.date(from: parts) else { return day }
        let weekday = EVText.dayLabels[(calendar.component(.weekday, from: date) + 5) % 7]
        return "\(AppWords.text(weekday)) \(parts.day ?? 1) \(AppWords.text(AppWords.monthLabels[(parts.month ?? 1) - 1]))"
    }

    /// "9–15 Oct", or "28 Sep–4 Oct" across a month's end.
    static func range(_ first: String, _ last: String, calendar: Calendar) -> Phrase {
        guard let a = Savings.dayParts(first), let b = Savings.dayParts(last) else { return Phrase(text: "\(first)–\(last)") }
        let month = { (p: DateComponents) in AppWords.text(AppWords.monthLabels[(p.month ?? 1) - 1]) }
        if a.month == b.month, a.year == b.year {
            return Phrase(text: "\(a.day ?? 1)–\(b.day ?? 1) \(month(b))")
        }
        return Phrase(text: "\(a.day ?? 1) \(month(a))–\(b.day ?? 1) \(month(b))")
    }

    /// "AS OF 14:32", or "SAVED ON THIS PHONE · AS OF TUE 23:10" from the
    /// cache. The day joins the clock when it is not today.
    static func footer(_ answer: Stamped<Savings.Answer>, nowMs: Double, zone: TimeZone) -> String {
        let calendar = EVText.calendar(zone)
        var clock = AppWords.clock(answer.asOfMs, zone: zone)
        if Savings.dayName(answer.asOfMs, calendar: calendar) != Savings.dayName(nowMs, calendar: calendar) {
            let date = Date(timeIntervalSince1970: answer.asOfMs / 1000)
            clock = AppWords.text(EVText.dayLabels[(calendar.component(.weekday, from: date) + 5) % 7]) + " " + clock
        }
        let asOf = NodeWords.format("AS OF %@", clock)
        return (answer.fromCache ? NodeWords.text("SAVED ON THIS PHONE") + " · " + asOf : asOf).uppercased()
    }

    /// The shape of the screen before the box has said anything: the hero
    /// and the lines redacted, the plot empty. Never a bar the box did not
    /// give. A failure says what happens now in their place.
    static func waiting(_ period: Savings.Period, problem: String?, currency: String) -> SavingsGlance {
        let money = SavingsMoney(currency: currency)
        if let problem {
            let reading = Reading(figure: "—", unit: money.unit, word: AppWords.text("Savings"), kicker: nil, known: false, lines: [problem])
            return SavingsGlance(period: period, reading: reading, chart: .empty, footer: " ", placeholder: false)
        }
        let reading = Reading(figure: money.figure(1_840), unit: money.unit, word: AppWords.format("Saved %@", AppWords.text("yesterday")), kicker: nil, known: false,
                              lines: [AppWords.text("Reading the savings from your box…")])
        return SavingsGlance(period: period, reading: reading, chart: .empty, footer: " ", placeholder: true)
    }

    /// History under Month for a month that is over: the box sums savings
    /// for the days up to today alone, and the app adds no money up, so the
    /// hero says what it shows and why there is no figure.
    public static func pastMonth(_ month: MonthKey, now: MonthKey, currency: String) -> SavingsGlance {
        let money = SavingsMoney(currency: currency)
        let reading = Reading(figure: "—", unit: money.unit, word: NodeWords.format("Saved in %@", month.title(now: now)), kicker: nil, known: false, lines: [])
        return SavingsGlance(period: .month, reading: reading, chart: .empty, footer: NodeWords.text("THE BOX COUNTS THIS MONTH ONLY"), placeholder: false)
    }

    /// History's savings line for the span shown: under Day yesterday's
    /// while today runs, else the day's own; under Week the last seven days
    /// or the week shown; under Month the month so far or the month shown.
    /// A figure says when it is from only once it is old (`quiet`).
    public static func history(_ span: HistorySpan, month: MonthKey, current: MonthKey, year: Int? = nil, day: PeriodDay? = nil, pastWeek: HistoryPeriod? = nil, openWeek: HistoryPeriod? = nil,
                               week: Stamped<Savings.Answer>?, monthSoFar: Stamped<Savings.Answer>?,
                               months: [String: Stamped<Savings.Answer>] = [:], fortnight: Stamped<Savings.Answer>? = nil, monthsUnread: Bool = false,
                               problem: String?, nowMs: Double, currency: String) -> SavingsGlance {
        let money = SavingsMoney(currency: currency)
        switch span {
        case .today:
            if let day { return pastDay(day, months: months, monthsUnread: monthsUnread, problem: problem, nowMs: nowMs, currency: currency) }
            var g = make(period: .day, answer: week, problem: problem, nowMs: nowMs, currency: currency)
            guard let week else { return g }
            let calendar = EVText.calendar(EVText.householdZone(boxTZ: week.value.tz))
            let today = Savings.dayName(nowMs, calendar: calendar)
            // Today's forecast moves with the day: it says when it is from
            // once it is old, and yesterday stands under it.
            if week.value.days.last(where: { $0.day == today })?.forecast != nil {
                g.compare = yesterdayLine(week.value, today: today, calendar: calendar, money: money)
                return quiet(g, week, nowMs: nowMs)
            }
            // Yesterday's saving, once the box was asked after the day
            // closed, never changes again.
            let midnight = calendar.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000)).timeIntervalSince1970 * 1000
            return week.asOfMs >= midnight + PeriodEnergyModel.closeMarginMs ? silent(g) : quiet(g, week, nowMs: nowMs)
        case .week:
            if let pastWeek { return Self.pastWeek(pastWeek, months: months, monthsUnread: monthsUnread, problem: problem, nowMs: nowMs, currency: currency) }
            // The calendar week so far: its days among the last seven, held
            // against the same weekdays of the week before.
            if let openWeek, let week {
                var g = make(period: .week, answer: Self.days(week, in: openWeek), problem: problem, nowMs: nowMs, currency: currency,
                             name: Phrase(text: AppWords.text("this week")))
                g.compare = openWeekCompare(fortnight, week: openWeek, money: money)
                return quiet(g, week, nowMs: nowMs)
            }
            var g = make(period: .week, answer: week, problem: problem, nowMs: nowMs, currency: currency)
            g.compare = weekCompare(fortnight, money: money)
            return quiet(g, week, nowMs: nowMs)
        case .month:
            let before = months[month.adding(-1).description]?.value
            guard month == current else {
                guard let shown = months[month.description], shown.value.month == month.description else {
                    return monthsUnread ? pastMonth(month, now: current, currency: currency) : waiting(.month, problem: problem, currency: currency)
                }
                var g = make(period: .month, answer: shown, problem: problem, nowMs: nowMs, currency: currency,
                             name: Phrase(text: AppWords.format("in %@", month.title(now: current))))
                g.compare = compare(shown.value.totals, before.flatMap { $0.month == nil ? nil : $0.totals }, against: month.adding(-1).title(now: current), money: money)
                return silent(g)
            }
            var g = make(period: .month, answer: monthSoFar, problem: problem, nowMs: nowMs, currency: currency,
                         name: Phrase(text: AppWords.format("in %@", month.title(now: current))))
            g.compare = monthCompare(monthSoFar?.value, before: before, month: month, now: current, money: money)
            return quiet(g, monthSoFar, nowMs: nowMs)
        case .year:
            let shown = year ?? current.year
            let g = yearGlance(shown, current: current, months: months, monthsUnread: monthsUnread, problem: problem, nowMs: nowMs, currency: currency)
            return shown == current.year ? quiet(g, months[current.description], nowMs: nowMs) : silent(g)
        }
    }

    /// The box's answer cut to the days of `period` begun by now, its
    /// totals summed from them.
    static func days(_ answer: Stamped<Savings.Answer>, in period: HistoryPeriod) -> Stamped<Savings.Answer> {
        let keys = Set(period.begun.map(\.key))
        var cut = answer
        cut.value.days = answer.value.days.filter { keys.contains($0.day) }
        cut.value.totals = cut.value.days.isEmpty ? nil : Savings.Figures.summed(cut.value.days, weights: cut.value.days.map { _ in 1 })
        return cut
    }

    /// The calendar week so far against the same weekdays of the week
    /// before, from the last fourteen days: "+12 % VS WEEK 47".
    static func openWeekCompare(_ fortnight: Stamped<Savings.Answer>?, week: HistoryPeriod, money: SavingsMoney) -> String? {
        guard let fortnight, let start = week.days.first else { return nil }
        let calendar = EVText.calendar(EVText.householdZone(boxTZ: fortnight.value.tz))
        let monday = Date(timeIntervalSince1970: start.startMs / 1000)
        let prior = HistoryPeriod.days(from: calendar.date(byAdding: .day, value: -7, to: monday) ?? monday, count: 1, calendar: calendar)[0]
        guard let n = HistoryPeriod.week(containing: prior, nowMs: 0, calendar: calendar).weekNumber else { return nil }
        let now = week.begun.map(\.key)
        let before = week.begun.compactMap { d -> String? in
            calendar.date(byAdding: .day, value: -7, to: Date(timeIntervalSince1970: d.startMs / 1000)).map { Savings.dayName($0.timeIntervalSince1970 * 1000, calendar: calendar) }
        }
        let a = fortnight.value.days.filter { now.contains($0.day) }, b = fortnight.value.days.filter { before.contains($0.day) }
        guard a.count == now.count, b.count == before.count, !a.isEmpty else { return nil }
        return compare(Savings.Figures.summed(a, weights: a.map { _ in 1 }), Savings.Figures.summed(b, weights: b.map { _ in 1 }),
                       against: NodeWords.format("week %@", String(n)), money: money)
    }

    /// "YESTERDAY 8.34 KR" under today's forecast, or what it cost more,
    /// when the box priced yesterday.
    static func yesterdayLine(_ a: Savings.Answer, today: String, calendar: Calendar, money: SavingsMoney) -> String? {
        guard let name = yesterday(today, calendar: calendar), let d = a.days.last(where: { $0.day == name }), d.priced else { return nil }
        let lost = d.savedMinor < 0 && money.figure(d.savedMinor) != money.figure(0)
        return NodeWords.format(lost ? "Yesterday cost %@ more" : "Yesterday %@", money.text(abs(d.savedMinor))).uppercased()
    }

    /// The hero's time, only once the figure is old: kept on this phone, or
    /// a quarter hour or more since the box gave it. A fresh figure needs
    /// no time beside it (HannesB and Fredrik, 29 Nov 2026).
    static func quiet(_ g: SavingsGlance, _ answer: Stamped<Savings.Answer>?, nowMs: Double) -> SavingsGlance {
        guard let answer, !answer.fromCache, nowMs - answer.asOfMs < PeriodEnergyModel.oldMs else { return g }
        return silent(g)
    }

    /// No time: the figure is the box's last word on a period that is over.
    static func silent(_ g: SavingsGlance) -> SavingsGlance {
        guard !g.placeholder, g.footer.contains(where: { $0.isNumber }) else { return g }
        var q = g
        q.footer = " "
        return q
    }

    /// A day before today, from the month the box named that holds it.
    static func pastDay(_ day: PeriodDay, months: [String: Stamped<Savings.Answer>], monthsUnread: Bool, problem: String?, nowMs: Double, currency: String) -> SavingsGlance {
        let money = SavingsMoney(currency: currency)
        guard let held = Self.held([day.key], months: months) else {
            return monthsUnread ? unread(.day, NodeWords.text("Update FTW on your box to see this day."), currency: currency) : waiting(.day, problem: problem, currency: currency)
        }
        let calendar = EVText.calendar(EVText.householdZone(boxTZ: held.tz))
        let when = Self.recent(day: day.key, today: Savings.dayName(nowMs, calendar: calendar), calendar: calendar)
        guard let d = held.rows.first else {
            let reading = Reading(figure: "—", unit: money.unit, word: AppWords.format("Saved %@", when.text), kicker: nil, known: false, lines: [])
            return SavingsGlance(period: .day, reading: reading, chart: .empty, footer: " ", placeholder: false)
        }
        return SavingsGlance(period: .day, reading: reading(d, when: when, money: money), chart: .empty, footer: " ", placeholder: false)
    }

    /// A week that is over, as the sum of its days in the months the box
    /// named, held against the seven days before when those are held too.
    static func pastWeek(_ p: HistoryPeriod, months: [String: Stamped<Savings.Answer>], monthsUnread: Bool, problem: String?, nowMs: Double, currency: String) -> SavingsGlance {
        let money = SavingsMoney(currency: currency)
        guard let first = p.days.first, let last = p.days.last, let held = Self.held(p.days.map(\.key), months: months) else {
            return monthsUnread ? unread(.week, NodeWords.text("Update FTW on your box to see weeks this far back."), currency: currency) : waiting(.week, problem: problem, currency: currency)
        }
        let calendar = EVText.calendar(EVText.householdZone(boxTZ: held.tz))
        let span = p.weekNumber.map { Phrase(text: NodeWords.format("week %@", String($0))) } ?? range(first.key, last.key, calendar: calendar)
        guard !held.rows.isEmpty else {
            let reading = Reading(figure: "—", unit: money.unit, word: AppWords.format("Saved %@", span.text), kicker: nil, known: false, lines: [])
            return SavingsGlance(period: .week, reading: reading, chart: .empty, footer: " ", placeholder: false)
        }
        let total = Savings.Figures.summed(held.rows, weights: held.rows.map { _ in 1 })
        var g = SavingsGlance(period: .week, reading: reading(total, when: span, money: money), chart: .empty, footer: " ", placeholder: false)
        let start = Date(timeIntervalSince1970: first.startMs / 1000)
        let before = HistoryPeriod.days(from: calendar.date(byAdding: .day, value: -7, to: start) ?? start, count: 7, calendar: calendar)
        if held.rows.count == 7, let earlier = Self.held(before.map(\.key), months: months), earlier.rows.count == 7 {
            let name = HistoryPeriod.week(containing: before[0], nowMs: nowMs, calendar: calendar).weekNumber.map { NodeWords.format("week %@", String($0)) }
            g.compare = compare(total, Savings.Figures.summed(earlier.rows, weights: earlier.rows.map { _ in 1 }),
                                against: name ?? range(before[0].key, before[6].key, calendar: calendar).text, money: money)
        }
        return g
    }

    /// The box's rows for `days`, from the months it named that hold them,
    /// and its zone; nil until every such month is held.
    static func held(_ days: [String], months: [String: Stamped<Savings.Answer>]) -> (rows: [Savings.Figures], tz: String?)? {
        var rows = [Savings.Figures]()
        var tz: String?
        for m in Set(days.map { String($0.prefix(7)) }) {
            guard let a = months[m]?.value, a.month == m else { return nil }
            tz = tz ?? a.tz
            rows += a.days.filter { days.contains($0.day) }
        }
        return (rows.sorted { $0.day < $1.day }, tz)
    }

    /// A box that cannot name a month cannot tell a day or a week this far
    /// back.
    static func unread(_ period: Savings.Period, _ line: String, currency: String) -> SavingsGlance {
        let money = SavingsMoney(currency: currency)
        let reading = Reading(figure: "—", unit: money.unit, word: AppWords.text("Savings"), kicker: nil, known: false, lines: [line])
        return SavingsGlance(period: period, reading: reading, chart: .empty, footer: " ", placeholder: false)
    }

    /// A year as the sum of the box's months, each its own answer for the
    /// month by name. Until every month begun has come, its shape.
    static func yearGlance(_ year: Int, current: MonthKey, months: [String: Stamped<Savings.Answer>], monthsUnread: Bool, problem: String?, nowMs: Double, currency: String) -> SavingsGlance {
        let money = SavingsMoney(currency: currency)
        let last = year == current.year ? current.month : 12
        let keys = (1...max(1, last)).map { MonthKey(year: year, month: $0).description }
        let answers = keys.compactMap { months[$0] }.filter { $0.value.month != nil }
        guard answers.count == keys.count else {
            if monthsUnread {
                let reading = Reading(figure: "—", unit: money.unit, word: NodeWords.format("Saved in %@", String(year)), kicker: nil, known: false,
                                      lines: [NodeWords.text("Update FTW on your box to see the year.")])
                return SavingsGlance(period: .month, reading: reading, chart: .empty, footer: " ", placeholder: false)
            }
            return waiting(.month, problem: problem, currency: currency)
        }
        let withTotals = answers.compactMap { a in a.value.totals.map { ($0, Double(a.value.days.count)) } }
        let footer = answers.last.map { Self.footer($0, nowMs: nowMs, zone: EVText.householdZone(boxTZ: $0.value.tz)) } ?? " "
        guard !withTotals.isEmpty else {
            let reading = Reading(figure: "—", unit: money.unit, word: NodeWords.format("Saved in %@", String(year)), kicker: nil, known: false,
                                  lines: [AppWords.text("Your box counts savings once it knows your price area.")])
            return SavingsGlance(period: .month, reading: reading, chart: .empty, footer: footer, placeholder: false)
        }
        let total = Savings.Figures.summed(withTotals.map(\.0), weights: withTotals.map(\.1))
        let reading = Self.reading(total, when: Phrase(text: year == current.year ? AppWords.text("this year") : String(year)), money: money)
        let line = yearCompare(year, current: current, months: months, money: money)
            ?? yearMean(year, current: current, months: months, money: money)
        return SavingsGlance(period: .month, reading: reading, chart: .empty, footer: footer, placeholder: false, compare: line)
    }

    /// "JAN–NOV · MEAN 471 KR A MONTH": the mean of the year's months that
    /// are over and priced, as the drawing says a year with none before it.
    static func yearMean(_ year: Int, current: MonthKey, months: [String: Stamped<Savings.Answer>], money: SavingsMoney) -> String? {
        let last = year == current.year ? current.month - 1 : 12
        guard last >= 1 else { return nil }
        let whole = (1...last).compactMap { m -> (Int, Savings.Figures)? in
            let key = MonthKey(year: year, month: m).description
            guard let a = months[key]?.value, a.month == key, let t = a.totals, t.priced else { return nil }
            return (m, t)
        }
        guard let first = whole.first, let end = whole.last else { return nil }
        let mean = whole.reduce(0) { $0 + $1.1.savedMinor } / Double(whole.count)
        let name = { (m: Int) in AppWords.text(AppWords.monthLabels[m - 1]) }
        let span = first.0 == end.0 ? name(first.0) : name(first.0) + "–" + name(end.0)
        return NodeWords.format("%@ · mean %@ a month", span, money.text(mean)).uppercased()
    }

    /// The year so far against the same days of the year before; a year
    /// that is over against the whole year before. Every month on both
    /// sides is the box's answer for it by name, or there is nothing to
    /// say.
    static func yearCompare(_ year: Int, current: MonthKey, months: [String: Stamped<Savings.Answer>], money: SavingsMoney) -> String? {
        func answer(_ y: Int, _ m: Int) -> Savings.Answer? {
            let key = MonthKey(year: y, month: m).description
            guard let a = months[key]?.value, a.month == key else { return nil }
            return a
        }
        let open = year == current.year
        let last = open ? current.month : 12
        var now = [(Savings.Figures, Double)](), before = [(Savings.Figures, Double)]()
        for m in 1...max(1, last) {
            guard let a = answer(year, m), let totals = a.totals, let b = answer(year - 1, m) else { return nil }
            now.append((totals, Double(a.days.count)))
            if open, m == last {
                // This month so far against the same days of it a year ago.
                guard let day = a.days.last.flatMap({ Savings.dayParts($0.day)?.day }) else { return nil }
                let same = b.days.filter { (Savings.dayParts($0.day)?.day ?? 99) <= day }
                guard !same.isEmpty else { return nil }
                before.append((Savings.Figures.summed(same, weights: same.map { _ in 1 }), Double(same.count)))
            } else {
                guard let t = b.totals else { return nil }
                before.append((t, Double(b.days.count)))
            }
        }
        // Named by the year alone, as the drawing names the month before.
        let against = String(year - 1)
        return compare(Savings.Figures.summed(now.map(\.0), weights: now.map(\.1)),
                       Savings.Figures.summed(before.map(\.0), weights: before.map(\.1)), against: against, money: money)
    }

    /// The last seven days against the seven before them, from one answer
    /// for fourteen days: each half the box's own days.
    static func weekCompare(_ fortnight: Stamped<Savings.Answer>?, money: SavingsMoney) -> String? {
        guard let days = fortnight?.value.days, days.count == 14, let calendar = fortnight.map({ EVText.calendar(EVText.householdZone(boxTZ: $0.value.tz)) }) else { return nil }
        let before = Array(days.prefix(7)), now = Array(days.suffix(7))
        let a = Savings.Figures.summed(now, weights: now.map { _ in 1 }), b = Savings.Figures.summed(before, weights: before.map { _ in 1 })
        return compare(a, b, against: range(before[0].day, before[6].day, calendar: calendar).text, money: money)
    }

    /// The month so far against the same days of the month before.
    static func monthCompare(_ soFar: Savings.Answer?, before: Savings.Answer?, month: MonthKey, now: MonthKey, money: SavingsMoney) -> String? {
        guard let soFar, let totals = soFar.totals, let before, before.month != nil,
              let lastDay = soFar.days.last.flatMap({ Savings.dayParts($0.day)?.day }) else { return nil }
        let same = before.days.filter { (Savings.dayParts($0.day)?.day ?? 99) <= lastDay }
        guard !same.isEmpty else { return nil }
        // Its same days, named by the month as the drawing does.
        return compare(totals, Savings.Figures.summed(same, weights: same.map { _ in 1 }), against: month.adding(-1).title(now: now), money: money)
    }

    /// "+12 % VS WEEK 47": the saving against one before it, said
    /// only when both are priced in whole and the one before saved at
    /// least one unit.
    static func compare(_ now: Savings.Figures?, _ before: Savings.Figures?, against: String, money: SavingsMoney) -> String? {
        guard let now, let before, now.priced, before.priced, !now.partial, !before.partial, before.savedMinor >= 100 else { return nil }
        let change = (now.savedMinor - before.savedMinor) / before.savedMinor * 100
        let text: String
        if abs(change) < 0.5 {
            text = NodeWords.format("Same as %@", against)
        } else {
            text = NodeWords.format(change > 0 ? "+%@ vs %@" : "−%@ vs %@", AppWords.percent(abs(change)), against)
        }
        return text.uppercased()
    }

    /// The home node's row: "18,40 kr yesterday", or nil when the box has
    /// no priced row for yesterday. Today is said once it is over.
    public static func row(_ answer: Stamped<Savings.Answer>?, nowMs: Double, currency: String) -> String? {
        guard let a = answer?.value else { return nil }
        let calendar = EVText.calendar(EVText.householdZone(boxTZ: a.tz))
        let wanted = yesterday(Savings.dayName(nowMs, calendar: calendar), calendar: calendar)
        guard let day = a.days.last(where: { $0.day == wanted }), day.priced else { return nil }
        let money = SavingsMoney(currency: currency)
        let more = day.savedMinor < 0 && money.figure(day.savedMinor) != money.figure(0)
        return AppWords.format(more ? "cost %@ more yesterday" : "%@ yesterday", money.text(day.savedMinor))
    }
}

/// Minor units as the hero and the lines write them: two decimals under a
/// hundred, none from there, in the language's way, and never a sign. The
/// words say which side of zero.
struct SavingsMoney: Equatable {
    let unit: String

    init(currency: String) {
        unit = GridGlance.currencyUnit(currency)
    }

    /// "18,40", "126", "5 184": thousands apart, as the drawing writes a
    /// year's saving.
    func figure(_ minor: Double) -> String {
        let a = abs(minor) / 100
        // 999.6 rounds to a thousand, so it is grouped as one.
        guard a.rounded() >= 1_000 else { return AppWords.decimal(PowerFormat.fixed(a, a >= 100 ? 0 : 2)) }
        var digits = Array(String(Int(a.rounded())))
        var i = digits.count - 3
        while i > 0 {
            digits.insert("\u{202F}", at: i)
            i -= 3
        }
        return String(digits)
    }

    /// "18,40 kr"
    func text(_ minor: Double) -> String { figure(minor) + "\u{00A0}" + unit }

    /// The axis: "20 kr", "0,50 kr".
    func axis(_ minor: Double) -> String {
        let a = abs(minor) / 100
        let digits = a >= 1 || a == 0 ? 0 : 2
        return AppWords.decimal(PowerFormat.fixed(a, digits)) + " " + unit
    }
}

// MARK: - The bars

/// A bar per day, as values: the box's saving per day in minor units, the
/// day still filling, the days the box priced only in part, the tag and
/// the hero's reading under a finger, and the labels under the plot.
public struct SavingsChart: Equatable, Sendable {
    public struct Label: Equatable, Sendable {
        public var index: Int
        public var text: String
        /// Placed first, before the rest that have room.
        public var first: Bool
    }

    /// Saved per day, minor units; nil when the box had no price that day.
    public var values: [Double?]
    /// Today, still counting: no bar until the day is over.
    public var today: Int?
    public var partial: Set<Int>
    /// The Day view's day, in full ink among the week.
    public var focus: Int?
    public var domain: YDomain
    /// "TUE 14 OCT  18,40 KR"
    public var tags: [String]
    public var labels: [Label]
    public var landmarks: Set<Int>
    /// The top of the scale, "20 kr", and the bottom when a day cost more.
    public var top: String
    public var bottom: String?
    /// The hero and the lines for each day under a finger.
    public var readings: [SavingsGlance.Reading]

    public var count: Int { values.count }
    public var isEmpty: Bool { values.isEmpty }

    /// One slot per day, as wide as the plot over the count.
    public var grid: SlotGrid {
        SlotGrid(firstMs: 0, stepMs: 1, count: values.count, fromMs: 0, toMs: Double(max(values.count, 1)))
    }

    static let empty = SavingsChart(values: [], today: nil, partial: [], focus: nil, domain: YDomain(lower: 0, upper: 100), tags: [], labels: [],
                                    landmarks: [], top: "", bottom: nil, readings: [])

    static func make(_ days: [Savings.Figures], focus: Int?, today: String, calendar: Calendar, money: SavingsMoney) -> SavingsChart {
        let values: [Double?] = days.map { $0.priced && $0.day != today ? $0.savedMinor : nil }
        let known = values.compactMap { $0 }
        let domain = YDomain.stable(low: known.min() ?? 0, high: known.max() ?? 0, floor: 100)
        let todayIndex = days.lastIndex { $0.day == today }
        var landmarks = Set<Int>()
        if let todayIndex { landmarks.insert(todayIndex) }
        if let hi = known.max(), hi > 0, let i = values.firstIndex(where: { $0 == hi }) { landmarks.insert(i) }
        if let lo = known.min(), lo < 0, let i = values.firstIndex(where: { $0 == lo }) { landmarks.insert(i) }

        let tags = days.map { d -> String in
            let name = d.day == today ? AppWords.text("TODAY") : SavingsGlance.dayText(d.day, calendar: calendar)
            if d.day == today { return name.uppercased() }
            guard d.priced else { return (name + "  " + AppWords.text("NO PRICES")).uppercased() }
            return (name + "  " + money.text(d.savedMinor) + (d.partial ? " · " + AppWords.text("PARTIAL") : "")).uppercased()
        }
        let readings = days.map { d in
            d.day == today ? SavingsGlance.counting(money)
                : SavingsGlance.reading(d, when: SavingsGlance.when(day: d.day, today: today, calendar: calendar), money: money)
        }

        // A week names each day; a month names the first of each week.
        var labels: [Label] = []
        for (i, d) in days.enumerated() {
            guard let parts = Savings.dayParts(d.day), let date = calendar.date(from: parts) else { continue }
            if d.day == today {
                labels.append(Label(index: i, text: AppWords.text("TODAY"), first: true))
            } else if days.count <= 7 {
                labels.append(Label(index: i, text: AppWords.text(EVText.dayLabels[(calendar.component(.weekday, from: date) + 5) % 7]).uppercased(), first: false))
            } else if ((parts.day ?? 1) - 1) % 7 == 0 {
                labels.append(Label(index: i, text: String(parts.day ?? 1), first: false))
            }
        }
        return SavingsChart(
            values: values,
            today: todayIndex,
            partial: Set(days.indices.filter { days[$0].partial }),
            focus: focus,
            domain: domain,
            tags: tags,
            labels: labels,
            landmarks: landmarks,
            top: money.axis(domain.upper),
            bottom: domain.lower < 0 ? money.axis(domain.lower) : nil,
            readings: readings
        )
    }
}
