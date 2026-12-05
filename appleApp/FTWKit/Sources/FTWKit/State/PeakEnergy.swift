import Foundation
import FTWShared
import Observation

/// One calendar month of the box's peak hours, from
/// `GET /api/energy/peaks?month=`, as the box gave it: each day's highest
/// counted hour of grid import, and with a demand tariff the month's top
/// hours on different days and their mean, the basis the grid company
/// charges on. Which hours count is the box's rule, never the phone's.
public struct MonthPeaks: Codable, Equatable, Sendable {
    public struct Day: Codable, Equatable, Sendable {
        /// "2026-11-03".
        public var day: String
        /// The rule counts some hour of the day.
        public var counted: Bool
        /// The day's highest counted hour, in kW; nil while none is known.
        public var kw: Double?
        public var startMs: Double?
        public var endMs: Double?

        public init(day: String, counted: Bool = true, kw: Double? = nil, startMs: Double? = nil, endMs: Double? = nil) {
            self.day = day
            self.counted = counted
            self.kw = kw
            self.startMs = startMs
            self.endMs = endMs
        }
    }

    /// "2026-11".
    public var month: String
    /// "all", "weekday_06_20" or "all_night_weighted".
    public var hours: String
    public var nightWeight: Double?
    public var days: [Day]
    /// How many hours the tariff averages; nil without a tariff.
    public var topN: Int?
    public var top: [Day]
    public var basisKW: Double?
    /// The month is over and the box's answer for it never changes.
    public var complete: Bool
    /// The demand charge set on the box, in minor units per kW and month,
    /// without VAT (`tariff.price_per_kw`); nil or zero when none is set.
    public var pricePerKW: Double?
    /// The VAT the box adds to it (`tariff.vat_percent`).
    public var vatPercent: Double?

    public init(month: String, hours: String = "all", nightWeight: Double? = nil, days: [Day], topN: Int? = nil, top: [Day] = [], basisKW: Double? = nil, complete: Bool = false,
                pricePerKW: Double? = nil, vatPercent: Double? = nil) {
        self.month = month
        self.hours = hours
        self.nightWeight = nightWeight
        self.days = days
        self.topN = topN
        self.top = top
        self.basisKW = basisKW
        self.complete = complete
        self.pricePerKW = pricePerKW
        self.vatPercent = vatPercent
    }

    /// The demand charge per kW with VAT, in minor units; nil when the box
    /// sends no price.
    public var pricePerKWWithVAT: Double? {
        guard let p = pricePerKW, p > 0 else { return nil }
        return p * (1 + max(0, vatPercent ?? 0) / 100)
    }

    /// What the month's basis costs with VAT, in minor units, as Core
    /// counts it: the basis times the price per kW. Nil without a price.
    public var feeMinor: Double? {
        guard let basisKW, let price = pricePerKWWithVAT else { return nil }
        return basisKW * price
    }

    /// A demand tariff is set on the box.
    public var tariff: Bool { topN != nil }

    public func day(_ key: String) -> Day? { days.first { $0.day == key } }

    /// The month's highest known day.
    public var highest: Day? { days.filter { $0.kw != nil }.max { ($0.kw ?? 0) < ($1.kw ?? 0) } }

    /// The box's answer, or nil for one that names no month.
    public static func parse(_ wire: JSON?) -> MonthPeaks? {
        guard let w = wire, let month = w["month"]?.string, MonthKey(month) != nil else { return nil }
        func day(_ j: JSON) -> Day? {
            guard let d = j["day"]?.string, Savings.dayParts(d) != nil else { return nil }
            return Day(day: d, counted: j["counted"]?.bool ?? true, kw: j["peak_kw"]?.number.map { max(0, $0) },
                       startMs: j["start_ms"]?.number, endMs: j["end_ms"]?.number)
        }
        let topN = w["tariff"]?["top_n"]?.number.map { Int($0) }
        let tariff = topN == nil ? nil : w["tariff"]
        return MonthPeaks(
            month: month, hours: w["hours"]?.string ?? "all", nightWeight: w["night_weight"]?.number,
            days: (w["days"]?.array ?? []).compactMap(day), topN: topN,
            top: topN == nil ? [] : (w["top"]?.array ?? []).compactMap(day),
            basisKW: topN == nil ? nil : w["basis_kw"]?.number, complete: w["complete"]?.bool ?? false,
            pricePerKW: tariff?["price_per_kw"]?.number, vatPercent: tariff?["vat_percent"]?.number
        )
    }
}

/// History's peak row as values: the highest hour in words, a bar per day
/// (per month in a year) in kW, the basis as a line, and with a tariff the
/// words under it. Built once per change of answer, period or minute.
public struct PeakRow: Equatable, Sendable {
    public struct Bar: Equatable, Sendable {
        public enum Kind: Equatable, Sendable {
            /// A day that is over, as the box measured it.
            case measured
            /// One of the month's top hours: what the tariff charges on.
            case top
            /// Today, or this month in a year: not over.
            case soFar
            /// The tariff counts no hour of the day: a weekend under a
            /// weekday tariff.
            case notCounted
            /// The box has no hour of this day.
            case unrecorded
            /// Asked for and not here yet.
            case waiting
            /// Still to come.
            case ahead
        }

        public var kw: Double
        public var kind: Kind
    }

    /// The words under the bars when the box has a tariff.
    public struct Fee: Equatable, Sendable {
        /// "PEAK FEE · NOVEMBER SO FAR"
        public var head: String
        /// "7.6 kW", or "—" before an hour is known.
        public var value: String
        /// "mean of the 3 highest hours, on different days · weekdays 06–20"
        public var rule: String
        /// "8.1 KW · TUE 3 NOV 17–18"
        public var chips: [String]
        /// What would raise the basis, while the month runs.
        public var note: String?
        /// What the basis costs with VAT, in minor units, when the box
        /// sends a price; a year's, the sum of its months.
        public var feeMinor: Double? = nil
        /// The price per kW with VAT, in minor units, for one month's sum.
        public var perKWMinor: Double? = nil
        /// How many months a year's fee sums.
        public var months = 1

        /// "618 kr" and "7.6 kW × 81.25 kr/kW", or "Sum of 11 months";
        /// nil without a price.
        public func cost(currency: String) -> (cost: String, sum: String)? {
            guard let feeMinor else { return nil }
            let money = SavingsMoney(currency: currency)
            let cost = money.text(feeMinor)
            if months > 1 { return (cost, NodeWords.format("Sum of %@ months", String(months))) }
            guard let perKWMinor else { return (cost, value) }
            return (cost, value + " × " + money.text(perKWMinor) + "/kW")
        }
    }

    public var line: String
    /// The box said; false holds the row's shape before it does.
    public var known: Bool
    public var bars: [Bar]
    /// The bars' scale, 1 kW at least.
    public var topKW: Double
    /// The basis the bars stand against, when the box has a tariff.
    public var basisKW: Double?
    public var fee: Fee?
    /// A year's line is the mean of its months' bases, not one basis.
    public var basisIsMean = false
}

extension PeakRow {
    /// The bars in History's days' grammar, in watts: the top hours solid,
    /// with a tariff the other days fainter, today hatched, a day the box
    /// has no hour of a dotted baseline, a day the tariff does not count
    /// and a day to come empty.
    public var periodBars: [PeriodRow.Bar] {
        let tariff = basisKW != nil
        return bars.map { b in
            let kind: PeriodRow.Bar.Kind
            switch b.kind {
            case .top: kind = .measured
            case .measured: kind = tariff ? .gaps : .measured
            case .soFar: kind = .soFar
            case .notCounted, .ahead: kind = .ahead
            case .unrecorded: kind = .unrecorded
            case .waiting: kind = .waiting
            }
            return PeriodRow.Bar(inWh: b.kw * 1000, outWh: 0, kind: kind)
        }
    }
}

/// The peak view in words (Fredrik, 30 Nov 2026: the peak row opened the
/// grid): the period's highest hour, or with a tariff in a year the
/// highest month's basis, and under a finger each day's highest hour or
/// each month's basis, with its time.
public enum PeakGlance {
    public static func make(row: PeakRow, period: HistoryPeriod, nowMs: Double, calendar: Calendar, peaks: (MonthKey) -> MonthPeaks?) -> NodeHistoryGlance {
        let now = MonthKey.of(nowMs, calendar: calendar)
        let today = Savings.dayName(nowMs, calendar: calendar)
        var slots = [NodeHistoryGlance.Reading]()
        var tags = [String]()
        var best: (kw: Double, reading: NodeHistoryGlance.Reading)?
        for (i, slot) in period.days.enumerated() {
            let ahead = period.todayIndex.map { i > $0 } ?? false
            if period.isYear {
                let m = MonthKey(slot.key)
                tags.append((m?.title(now: now) ?? slot.key).uppercased())
                guard !ahead, let m, let p = peaks(m) else {
                    slots.append(none(ahead ? nil : NodeWords.text("Not read yet")))
                    continue
                }
                if p.tariff, let basis = p.basisKW {
                    let r = reading(basis, word: NodeWords.text("Basis"), other: nil)
                    slots.append(r)
                    if basis > (best?.kw ?? -1) { best = (basis, reading(basis, word: NodeWords.text("Highest basis"), other: m.title(now: now))) }
                } else if let h = p.highest, let kw = h.kw {
                    slots.append(reading(kw, word: NodeWords.text("Highest hour"), other: when(h, calendar: calendar)))
                    if kw > (best?.kw ?? -1) { best = (kw, reading(kw, word: NodeWords.text("Highest hour"), other: when(h, calendar: calendar))) }
                } else {
                    slots.append(none(NodeWords.text("Nothing recorded")))
                }
                continue
            }
            tags.append(SavingsGlance.dayText(slot.key, calendar: calendar).uppercased())
            guard !ahead, let m = MonthKey(String(slot.key.prefix(7))), let p = peaks(m), let d = p.day(slot.key) else {
                slots.append(none(ahead ? nil : NodeWords.text("Not read yet")))
                continue
            }
            guard d.counted else {
                slots.append(none(NodeWords.text(slot.key == today ? "Not counted today" : "Not counted that day")))
                continue
            }
            guard let kw = d.kw else {
                slots.append(none(NodeWords.text(slot.key == today ? "No whole hour yet" : "Nothing recorded")))
                continue
            }
            slots.append(reading(kw, word: NodeWords.text("Highest hour"), other: PeakRows.hours(d, calendar: calendar)))
            if kw > (best?.kw ?? -1) { best = (kw, reading(kw, word: NodeWords.text("Highest hour"), other: when(d, calendar: calendar))) }
        }
        let head: NodeHistoryGlance.Reading
        if !row.known {
            var r = reading(6.1, word: NodeWords.text("Highest hour"), other: nil)
            r.known = false
            head = r
        } else {
            head = best?.reading ?? none(NodeWords.text("Nothing recorded"))
        }
        return NodeHistoryGlance(reading: head, slots: slots, tags: tags, note: nil)
    }

    static func reading(_ kw: Double, word: String, other: String?) -> NodeHistoryGlance.Reading {
        let parts = NodeHistoryGlance.parts(PeakRows.kwText(kw))
        return NodeHistoryGlance.Reading(figure: parts.figure, unit: parts.unit, word: word, other: other, known: true)
    }

    static func none(_ saying: String?) -> NodeHistoryGlance.Reading {
        NodeHistoryGlance.Reading(figure: "—", unit: "kW", word: NodeWords.text("Highest hour"), other: saying, known: true)
    }

    /// "Tue 3 Nov · 17–18".
    static func when(_ d: MonthPeaks.Day, calendar: Calendar) -> String {
        SavingsGlance.dayText(d.day, calendar: calendar) + " · " + PeakRows.hours(d, calendar: calendar)
    }
}

public enum PeakRows {
    /// The row for `span`, or nil when the box serves no peaks. A day has
    /// no bars: its words and its month's fee say it. `day` names the day
    /// Day shows; nil is today.
    public static func make(span: HistorySpan, period: HistoryPeriod?, day: String? = nil, nowMs: Double, calendar: Calendar, peaks: (MonthKey) -> MonthPeaks?) -> PeakRow {
        let today = Savings.dayName(nowMs, calendar: calendar)
        let current = MonthKey.of(nowMs, calendar: calendar)
        guard let period, span != .today else {
            let shown = day ?? today
            let month = MonthKey(String(shown.prefix(7))) ?? current
            guard let p = peaks(month) else { return waiting() }
            let line: String
            if let d = p.day(shown), let kw = d.kw {
                line = NodeWords.format("Highest hour %@ · %@", kwText(kw), hours(d, calendar: calendar))
            } else if p.day(shown)?.counted == false {
                line = NodeWords.text(shown == today ? "Not counted today" : "Not counted that day")
            } else {
                line = NodeWords.text(shown == today ? "No whole hour yet" : "Nothing recorded")
            }
            return PeakRow(line: line, known: true, bars: [], topKW: 1, basisKW: nil, fee: fee(p, open: month == current, now: current, calendar: calendar))
        }
        if period.isYear { return year(period, now: current, calendar: calendar, peaks: peaks) }

        var bars = [PeakRow.Bar]()
        var best: MonthPeaks.Day?
        var waitingAny = false
        for (i, day) in period.days.enumerated() {
            if let t = period.todayIndex, i > t {
                bars.append(.init(kw: 0, kind: .ahead))
                continue
            }
            guard let m = MonthKey(String(day.key.prefix(7))), let p = peaks(m), let d = p.day(day.key) else {
                waitingAny = true
                bars.append(.init(kw: 0, kind: .waiting))
                continue
            }
            guard d.counted else {
                bars.append(.init(kw: 0, kind: .notCounted))
                continue
            }
            guard let kw = d.kw else {
                bars.append(.init(kw: 0, kind: day.key == today ? .soFar : .unrecorded))
                continue
            }
            if (best?.kw ?? -1) < kw { best = d }
            let isTop = p.tariff && p.top.contains { $0.day == d.day }
            bars.append(.init(kw: kw, kind: day.key == today ? .soFar : isTop ? .top : .measured))
        }
        // The fee of the month shown, or under Week of this month.
        let feeMonth: MonthKey
        if case .month(let m) = period.kind { feeMonth = m } else { feeMonth = current }
        let p = peaks(feeMonth)
        // A day still to read could hold the highest hour.
        guard !waitingAny else { return waiting(bars: bars) }
        let line: String
        if let best, let kw = best.kw {
            line = NodeWords.format("Highest %@ · %@", kwText(kw), SavingsGlance.dayText(best.day, calendar: calendar) + " " + hours(best, calendar: calendar))
        } else {
            line = NodeWords.text("Nothing recorded")
        }
        let basis = p?.basisKW
        let top = max(1, bars.map(\.kw).max() ?? 0, basis ?? 0)
        return PeakRow(line: line, known: true, bars: bars, topKW: top, basisKW: basis,
                       fee: p.flatMap { fee($0, open: feeMonth == current, now: current, calendar: calendar) })
    }

    /// A year: each month's basis with a tariff, else its highest hour.
    static func year(_ period: HistoryPeriod, now: MonthKey, calendar: Calendar, peaks: (MonthKey) -> MonthPeaks?) -> PeakRow {
        var bars = [PeakRow.Bar]()
        var tariff = false
        var known = [(MonthKey, Double)]()
        // Each month's fee, while every month with a basis has a price.
        var feeMinor: Double? = 0
        var feeMonths = 0
        var best: MonthPeaks.Day?
        var waitingAny = false
        for (i, slot) in period.days.enumerated() {
            if let t = period.todayIndex, i > t {
                bars.append(.init(kw: 0, kind: .ahead))
                continue
            }
            guard let m = MonthKey(slot.key), let p = peaks(m) else {
                waitingAny = true
                bars.append(.init(kw: 0, kind: .waiting))
                continue
            }
            tariff = tariff || p.tariff
            let value = p.tariff ? p.basisKW : p.highest?.kw
            if let h = p.highest, (best?.kw ?? -1) < (h.kw ?? 0) { best = h }
            guard let value else {
                bars.append(.init(kw: 0, kind: .unrecorded))
                continue
            }
            known.append((m, value))
            if p.tariff, p.basisKW != nil {
                feeMinor = p.feeMinor.flatMap { f in feeMinor.map { $0 + f } }
                feeMonths += 1
            }
            // A month's basis is what the grid company charges on: full colour.
            bars.append(.init(kw: value, kind: i == period.todayIndex ? .soFar : p.tariff ? .top : .measured))
        }
        guard !waitingAny else { return waiting(bars: bars) }
        let line: String
        if tariff, let top = known.max(by: { $0.1 < $1.1 }) {
            line = NodeWords.format("Highest basis %@ · %@", kwText(top.1), top.0.title(now: now))
        } else if let best, let kw = best.kw {
            line = NodeWords.format("Highest %@ · %@", kwText(kw), SavingsGlance.dayText(best.day, calendar: calendar) + " " + hours(best, calendar: calendar))
        } else {
            line = NodeWords.text("Nothing recorded")
        }
        let mean = known.isEmpty ? nil : known.map(\.1).reduce(0, +) / Double(known.count)
        var fee: PeakRow.Fee?
        if tariff, let mean, case .year(let y) = period.kind {
            var chips = [String]()
            if let hi = known.max(by: { $0.1 < $1.1 }) { chips.append(NodeWords.format("HIGHEST %@ · %@", monthShort(hi.0), kwText(hi.1))) }
            if known.count > 1, let lo = known.min(by: { $0.1 < $1.1 }) { chips.append(NodeWords.format("LOWEST %@ · %@", monthShort(lo.0), kwText(lo.1))) }
            // This month so far, unless it is the highest or the lowest already.
            if y == now.year, let open = known.first(where: { $0.0 == now }), known.count > 2,
               open.1 != known.map(\.1).max(), open.1 != known.map(\.1).min() {
                chips.append(NodeWords.format("%@ SO FAR · %@", monthShort(open.0), kwText(open.1)))
            }
            fee = PeakRow.Fee(head: (NodeWords.text("PEAK FEE") + " · " + String(y)).uppercased(), value: kwText(mean),
                              rule: NodeWords.text("mean of the months' bases"), chips: chips.map { $0.uppercased() }, note: nil,
                              feeMinor: feeMonths > 0 ? feeMinor : nil, months: feeMonths)
        }
        let top = max(1, bars.map(\.kw).max() ?? 0)
        return PeakRow(line: line, known: true, bars: bars, topKW: top, basisKW: tariff ? mean : nil, fee: fee, basisIsMean: true)
    }

    /// The month's fee, with a tariff.
    static func fee(_ p: MonthPeaks, open: Bool, now: MonthKey, calendar: Calendar) -> PeakRow.Fee? {
        guard p.tariff, let n = p.topN, let m = MonthKey(p.month) else { return nil }
        let name = m.title(now: now)
        let head = NodeWords.text("PEAK FEE") + " · " + (open ? name + " " + NodeWords.text("so far") : name)
        var rule = NodeWords.format("mean of the %@ highest hours, on different days", String(n))
        switch p.hours {
        case "weekday_06_20": rule += " · " + NodeWords.text("weekdays 06–20")
        case "all_night_weighted": rule += " · " + NodeWords.format("nights count %@", AppWords.percent((p.nightWeight ?? 0) * 100))
        default: break
        }
        let chips = p.top.compactMap { d -> String? in
            guard let kw = d.kw else { return nil }
            return (kwText(kw) + " · " + SavingsGlance.dayText(d.day, calendar: calendar) + " " + hours(d, calendar: calendar)).uppercased()
        }
        // While the month runs, an hour over its lowest top hour raises it.
        var note: String?
        if open, !p.complete, p.top.count >= n, let floor = p.top.compactMap(\.kw).min() {
            note = NodeWords.format("An hour over %@ before the month ends raises the basis.", kwText(floor))
        }
        return PeakRow.Fee(head: head.uppercased(), value: p.basisKW.map(kwText) ?? "—", rule: rule, chips: chips, note: note,
                           feeMinor: p.feeMinor, perKWMinor: p.pricePerKWWithVAT)
    }

    /// The shape of the row before the box has said.
    static func waiting(bars: [PeakRow.Bar] = []) -> PeakRow {
        PeakRow(line: NodeWords.format("Highest hour %@ · %@", kwText(6.1), "17–18"), known: false, bars: bars, topKW: 1, basisKW: nil, fee: nil)
    }

    /// "Peak 6.8 kW · 17–18": the day's highest counted hour, beside the
    /// grid's figure on that day (Fredrik, 30 Nov 2026). Nil for a day the
    /// tariff does not count or the box has no hour of.
    public static func dayNote(_ d: MonthPeaks.Day, calendar: Calendar) -> String? {
        guard d.counted, let kw = d.kw, d.startMs != nil else { return nil }
        return NodeWords.format("Peak %@ · %@", kwText(kw), hours(d, calendar: calendar))
    }

    /// "7.6 kW", one decimal, as the tariff reads it.
    public static func kwText(_ kw: Double) -> String {
        AppWords.decimal(PowerFormat.fixed(kw, 1)) + "\u{00A0}kW"
    }

    /// "17–18": the clock hours the peak hour runs between.
    static func hours(_ d: MonthPeaks.Day, calendar: Calendar) -> String {
        guard let s = d.startMs, let e = d.endMs else { return "" }
        let h = { (ms: Double) in String(format: "%02d", calendar.component(.hour, from: Date(timeIntervalSince1970: ms / 1000))) }
        return h(s) + "–" + h(e)
    }

    static func monthShort(_ m: MonthKey) -> String {
        AppWords.text(AppWords.monthLabels[(m.month - 1) % 12])
    }
}

/// History's peak row: the box's peak hours by month, from
/// `GET /api/energy/peaks`. A month that is over never changes, so once the
/// box has called it complete it is kept in `peaks-<site>` and never asked
/// for again; the month that runs is asked for by the quarter hour while
/// someone looks. A box that answers 404 serves no peaks, and the row goes.
@Observable
@MainActor
public final class PeakModel {
    nonisolated static let keptMonths = 26

    public private(set) var months: [String: Held<MonthPeaks>] = [:]
    /// The box answered 404: it serves no peaks.
    public private(set) var unsupported = false

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private unowned let periods: PeriodEnergyModel
    @ObservationIgnored private var ask: LiveAsk?
    @ObservationIgnored private var active = 0
    /// What the peak view shows, by viewer, beside the tab's own period.
    @ObservationIgnored private var watched: [UUID: HistoryFocus] = [:]

    struct File: Codable, Equatable {
        static let version = 1
        var version = File.version
        var months: [String: Held<MonthPeaks>]
    }

    public init(site: SiteModel, periods: PeriodEnergyModel) {
        self.site = site
        self.periods = periods
        if let kept = site.keptFile(File.self, "peaks"), kept.version == File.version {
            months = kept.months
        }
        site.keepFile("peaks") { [weak self] () -> File? in
            guard let self, !self.months.isEmpty else { return nil }
            return File(months: self.months)
        }
        ask = LiveAsk(site: site, want: { [weak self] in self?.wanted() }, ask: { [weak self] in try await self?.load() })
    }

    public func activate() {
        active += 1
        ask?.evaluate()
    }

    public func deactivate() {
        active = max(0, active - 1)
        ask?.evaluate()
    }

    /// The row for what History shows; nil once the box has said it serves
    /// no peaks.
    public func row(nowMs: Double) -> PeakRow? {
        guard !unsupported else { return nil }
        let day = periods.span == .today && periods.dayBack > 0 ? periods.shownDay.key : nil
        return PeakRows.make(span: periods.span, period: periods.period(nowMs: nowMs), day: day, nowMs: nowMs, calendar: periods.calendar) { self.months[$0.description]?.value }
    }

    /// The peak view shows `focus`; nil when it no longer looks.
    public func watch(_ focus: HistoryFocus?, as viewer: UUID) {
        guard watched[viewer] != focus else { return }
        watched[viewer] = focus
        ask?.evaluate()
    }

    /// The row for a week, a month or a year the peak view shows; nil once
    /// the box has said it serves no peaks.
    public func row(for focus: HistoryFocus, nowMs: Double) -> PeakRow? {
        guard !unsupported else { return nil }
        let calendar = periods.calendar
        return PeakRows.make(span: focus.span, period: focus.period(nowMs: nowMs, calendar: calendar), day: focus.day(calendar: calendar)?.key,
                             nowMs: nowMs, calendar: calendar) { self.months[$0.description]?.value }
    }

    /// The months History shows while it is on screen (the day's under
    /// Day, else the period's), and the peak view's.
    private func needed() -> [MonthKey] {
        var out = [MonthKey]()
        if active > 0 {
            if let p = periods.period(nowMs: site.nowMs) {
                out += p.months
            } else {
                out.append(MonthKey.of(periods.shownDay.startMs, calendar: periods.calendar))
            }
        }
        for f in watched.values {
            if let p = f.period(nowMs: site.nowMs, calendar: periods.calendar) {
                out += p.months
            } else if let d = f.day(calendar: periods.calendar) {
                out.append(MonthKey.of(d.startMs, calendar: periods.calendar))
            }
        }
        return Array(Set(out)).sorted()
    }

    /// The months not kept complete, and while one runs the quarter hour.
    private func wanted() -> String? {
        guard active > 0 || !watched.isEmpty, !unsupported, site.documentVisible, site.hasPassthrough else { return nil }
        // Named by the months shown, not by those still open, so an answer
        // landing mid-read starts no second read.
        let need = needed()
        guard need.contains(where: { months[$0.description]?.value.complete != true }) else { return nil }
        return "peaks \(need.map(\.description).joined(separator: ",")) \(Int(site.nowMs / 900_000))"
    }

    func load() async throws {
        for m in needed() where months[m.description]?.value.complete != true {
            let wire: JSON?
            do {
                wire = try await site.callBox(.get, "/api/energy/peaks", query: ["month": m.description])
            } catch let e as BoxAPIError where e.status == 404 {
                unsupported = true
                return
            }
            guard let p = MonthPeaks.parse(wire), p.month == m.description else { continue }
            months[m.description] = Held(p, atMs: site.nowMs)
        }
        if months.count > Self.keptMonths {
            let keep = Set(months.keys.sorted(by: >).prefix(Self.keptMonths)).union(needed().map(\.description))
            months = months.filter { keep.contains($0.key) }
        }
    }
}
