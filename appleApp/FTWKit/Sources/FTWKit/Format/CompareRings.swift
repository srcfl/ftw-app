import Foundation
import FTWShared

/// Three rings under a node's own view: what it did against the period
/// before (HannesB's design, Fredrik 5 Dec 2026). Today so far against
/// yesterday at the same time; a day, a week, a month or a year against the
/// one before, as far in. Each figure is the box's record, summed only over
/// time that is over and recorded in both: an hour or a day the box missed
/// on either side counts on neither. A ring shows only where the box
/// recorded the period before.
public struct CompareRing: Equatable, Sendable, Identifiable {
    /// "TOTAL", "TOP", "MEAN", or the battery's and the grid's two ways.
    public var name: String
    /// "12,4".
    public var value: String
    /// "kWh", "kW".
    public var unit: String
    /// This period over the one before: the ring's light runs to 1, and
    /// on past it in ink up to 2.
    public var share: Double
    /// "+12 %", "−8 %", "±0 %"; with nothing before, what came on top.
    public var change: String
    /// "was 11,1".
    public var before: String
    /// The way out: the battery discharging, the grid selling.
    public var out: Bool
    public var id: String { name }

    public init(name: String, value: String, unit: String, share: Double, change: String, before: String, out: Bool = false) {
        self.name = name
        self.value = value
        self.unit = unit
        self.share = share
        self.change = change
        self.before = before
        self.out = out
    }

    /// `now` against `before`, both in the unit's own size (kWh or kW).
    public static func make(_ name: String, _ now: Double, _ before: Double, unit: String, out: Bool = false) -> CompareRing {
        let figure = { (v: Double) in AppWords.decimal(abs(v) < 10 ? PowerFormat.fixed(abs(v), 1) : String(Int(abs(v).rounded()))) }
        let some = before > 0.05
        let share = some ? max(0, now / before) : (now > 0.05 ? 1 : 0)
        let change: String
        if some {
            let pct = ((now / before - 1) * 100).rounded()
            change = pct == 0 ? "±" + AppWords.percent(0) : (pct > 0 ? "+" : "−") + AppWords.percent(abs(pct))
        } else {
            change = abs(now - before) > 0.05 ? "+" + figure(now - before) + "\u{00A0}" + unit : "±0"
        }
        return CompareRing(name: name.uppercased(), value: figure(now), unit: unit, share: min(2, share), change: change,
                           before: NodeWords.format("was %@", figure(before)), out: out)
    }
}

public enum CompareRings {
    /// What a stretch of the box's means adds up to.
    struct Steps: Equatable {
        var inWh = 0.0
        var outWh = 0.0
        /// The highest mean either way, in watts.
        var topW = 0.0
        /// Recorded time, in hours.
        var hours = 0.0
        var any: Bool { hours > 0 }

        mutating func add(inWh: Double, outWh: Double, hours h: Double) {
            self.inWh += inWh
            self.outWh += outWh
            topW = max(topW, max(inWh, outWh) / h)
            hours += h
        }
    }

    /// A day's record by its place after midnight, in slots of `slotMs`:
    /// a slot counts only when the box recorded the whole of it. Also
    /// whether a step of it is still on its way.
    static func slots(_ samples: [HistorySample], fromMs: Double, untilMs: Double, slotMs: Double) -> (slots: [Int: Steps], fetching: Bool) {
        var slots = [Int: Steps]()
        var fetching = false
        for x in samples where x.startMs >= fromMs && x.startMs + x.stepMs <= untilMs {
            if x.fetching { fetching = true }
            guard let w = x.watts else { continue }
            let h = x.stepMs / 3_600_000
            slots[Int(((x.startMs - fromMs) / slotMs).rounded(.down)), default: Steps()]
                .add(inWh: max(0, w) * h, outWh: max(0, -w) * h, hours: h)
        }
        let whole = slotMs / 3_600_000 * 0.999
        return (slots.filter { $0.value.hours >= whole }, fetching)
    }

    /// A day from its tiles against the day before, both cut at the same
    /// time after midnight: today at its last step that is over, a day
    /// that is over whole. Only the time the box recorded in both days
    /// counts, in the coarser of their two steps, so a hole in one day
    /// leaves the same hours out of the other. Nil when no such time is
    /// over yet, and while a step of either is on its way.
    public static func day(_ node: EnergyNode, now: [HistorySample], nowFromMs: Double, nowUntilMs: Double,
                           before: [HistorySample], beforeFromMs: Double) -> [CompareRing]? {
        let beforeUntilMs = beforeFromMs + (nowUntilMs - nowFromMs)
        let steps = now.filter { $0.startMs >= nowFromMs && $0.startMs < nowUntilMs }.map(\.stepMs)
            + before.filter { $0.startMs >= beforeFromMs && $0.startMs < beforeUntilMs }.map(\.stepMs)
        guard let slotMs = steps.max(), slotMs > 0 else { return nil }
        let x = slots(now, fromMs: nowFromMs, untilMs: nowUntilMs, slotMs: slotMs)
        let y = slots(before, fromMs: beforeFromMs, untilMs: beforeUntilMs, slotMs: slotMs)
        guard !x.fetching, !y.fetching else { return nil }
        var a = Steps(), b = Steps()
        for key in x.slots.keys where y.slots[key] != nil {
            let n = x.slots[key]!, p = y.slots[key]!
            a.add(inWh: n.inWh, outWh: n.outWh, hours: n.hours)
            b.add(inWh: p.inWh, outWh: p.outWh, hours: p.hours)
        }
        guard a.any, b.any else { return nil }
        if let ways = ways(node) {
            return [CompareRing.make(ways.in, a.inWh / 1000, b.inWh / 1000, unit: "kWh"),
                    CompareRing.make(ways.out, a.outWh / 1000, b.outWh / 1000, unit: "kWh", out: true),
                    CompareRing.make(NodeWords.text("Top"), a.topW / 1000, b.topW / 1000, unit: "kW")]
        }
        return [CompareRing.make(NodeWords.text("Total"), a.inWh / 1000, b.inWh / 1000, unit: "kWh"),
                CompareRing.make(NodeWords.text("Top"), a.topW / 1000, b.topW / 1000, unit: "kW"),
                CompareRing.make(NodeWords.text("Mean"), a.inWh / 1000 / a.hours, b.inWh / 1000 / b.hours, unit: "kW")]
    }

    /// The car's day from its energy ledger, which holds no power: its
    /// total alone.
    public static func car(nowWh: Double?, beforeWh: Double?) -> [CompareRing]? {
        guard let nowWh, let beforeWh else { return nil }
        return [CompareRing.make(NodeWords.text("Total"), nowWh / 1000, beforeWh / 1000, unit: "kWh")]
    }

    /// Today's car from the ledger's hours against yesterday's to the same
    /// hour: the hours that are over, the same number of them. Nil before
    /// an hour of today is over. The ledger names an hour the car drew in,
    /// so an hour it does not name is one the car drew nothing.
    public static func car(_ hours: [CarEnergyModel.Hour], fromMs: Double, nowMs: Double, beforeFromMs: Double) -> [CompareRing]? {
        let elapsed = ((nowMs - fromMs) / 3_600_000).rounded(.down) * 3_600_000
        guard elapsed > 0 else { return nil }
        func wh(_ from: Double) -> Double {
            hours.filter { $0.startMs >= from && $0.startMs + $0.lenMs <= from + elapsed }.reduce(0) { $0 + $1.wh }
        }
        return car(nowWh: wh(fromMs), beforeWh: wh(beforeFromMs))
    }

    /// A week, a month or a year from the daily ledger against the one
    /// before, as far in: only slots that are over count, the same number
    /// of them in both. A day or a month counts only when the box recorded
    /// it whole on both sides, so a day it missed, or one with gaps, leaves
    /// the same day out of the other. The ledger holds no power, so the
    /// third ring is the biggest day or month, in kWh. Nil when no such
    /// slot is over.
    public static func period(_ node: EnergyNode, now: [PeriodRow.Bar], before: [PeriodRow.Bar], byMonth: Bool) -> [CompareRing]? {
        // Slots that are over: up to today's, and as many of the period
        // before; a period that is over against the whole one before, as a
        // month of 31 days against one of 30.
        let open = now.firstIndex { $0.kind == .soFar || $0.kind == .ahead }
        let count = open ?? now.count
        let beforeCount = open.map { min($0, before.count) } ?? before.count
        guard count > 0, beforeCount > 0 else { return nil }
        let waiting = (now.prefix(count) + before.prefix(beforeCount)).contains { $0.kind == .waiting }
        guard !waiting else { return nil }
        // The same slot on both sides, each recorded whole; the days one
        // side has past the other's end, as a month's 31st, on their own.
        let paired = min(count, beforeCount)
        func whole(_ bars: [PeriodRow.Bar], _ i: Int) -> Bool { bars[i].kind == .measured }
        let both = (0..<paired).filter { whole(now, $0) && whole(before, $0) }
        let a = (both + (paired..<count).filter { whole(now, $0) }).map { now[$0] }
        let b = (both + (paired..<beforeCount).filter { whole(before, $0) }).map { before[$0] }
        guard !both.isEmpty, !a.isEmpty, !b.isEmpty else { return nil }
        func sum(_ x: [PeriodRow.Bar], _ key: KeyPath<PeriodRow.Bar, Double>) -> Double { x.reduce(0) { $0 + $1[keyPath: key] } / 1000 }
        func top(_ x: [PeriodRow.Bar]) -> Double { (x.map(\.inWh).max() ?? 0) / 1000 }
        let biggest = NodeWords.text(byMonth ? "Top month" : "Top day")
        if let ways = ways(node) {
            return [CompareRing.make(ways.in, sum(a, \.inWh), sum(b, \.inWh), unit: "kWh"),
                    CompareRing.make(ways.out, sum(a, \.outWh), sum(b, \.outWh), unit: "kWh", out: true),
                    CompareRing.make(biggest, top(a), top(b), unit: "kWh")]
        }
        return [CompareRing.make(NodeWords.text("Total"), sum(a, \.inWh), sum(b, \.inWh), unit: "kWh"),
                CompareRing.make(biggest, top(a), top(b), unit: "kWh"),
                CompareRing.make(NodeWords.text(byMonth ? "Per month" : "Per day"), sum(a, \.inWh) / Double(a.count), sum(b, \.inWh) / Double(b.count), unit: "kWh")]
    }

    /// The words under the rings.
    public static func note(_ span: HistorySpan?, open: Bool) -> String {
        switch span {
        case nil: return NodeWords.text("Today against yesterday at the same time")
        case .today?: return NodeWords.text("Against the day before")
        case .week?: return NodeWords.text(open ? "Against the week before, as far in" : "Against the week before")
        case .month?: return NodeWords.text(open ? "Against the month before, as far in" : "Against the month before")
        case .year?: return NodeWords.text(open ? "Against the year before, as far in" : "Against the year before")
        }
    }

    /// The battery's and the grid's two ways, in History's words.
    static func ways(_ node: EnergyNode) -> (in: String, out: String)? {
        switch node {
        case .battery: return (NodeWords.text("Charged"), NodeWords.text("Discharged"))
        case .grid: return (NodeWords.text("Bought"), NodeWords.text("Sold"))
        case .solar, .home, .car: return nil
        }
    }
}

extension SavingsGlance {
    /// History's savings block: a bar per day of a week or a month, a bar
    /// per month of a year, each the box's own saving for it, over the line
    /// what it saved and under it what it cost more. Days in the box's
    /// answers only; a day it did not price is a dotted baseline. Nil under
    /// Day, since the box counts a day's saving once the day is over.
    public static func bars(_ span: HistorySpan, period: HistoryPeriod?, week: Stamped<Savings.Answer>?, monthSoFar: Stamped<Savings.Answer>?,
                            months: [String: Stamped<Savings.Answer>], nowMs: Double, calendar: Calendar) -> [PeriodRow.Bar]? {
        guard span != .today, let period else { return nil }
        let today = Savings.dayName(nowMs, calendar: calendar)
        func bar(_ f: Savings.Figures?, slot: Int, waiting: Bool) -> PeriodRow.Bar {
            if let t = period.todayIndex, slot > t { return .init(inWh: 0, outWh: 0, kind: .ahead) }
            guard let f else { return .init(inWh: 0, outWh: 0, kind: waiting ? .waiting : .unrecorded) }
            guard f.priced else { return .init(inWh: 0, outWh: 0, kind: .unrecorded) }
            let kind: PeriodRow.Bar.Kind = slot == period.todayIndex ? .soFar : f.partial ? .gaps : .measured
            return .init(inWh: max(0, f.savedMinor), outWh: max(0, -f.savedMinor), kind: kind)
        }
        if period.isYear {
            return period.days.enumerated().map { i, slot in
                let a = months[slot.key]?.value
                return bar(a?.month == slot.key ? a?.totals : nil, slot: i, waiting: a == nil)
            }
        }
        // The days the box answered for: the last seven or the month so far
        // while the period runs, the months it named once it is over.
        var rows = [String: Savings.Figures]()
        var answered = false
        for a in [week, monthSoFar].compactMap({ $0?.value }) + months.values.map(\.value).filter({ $0.month != nil }) {
            for d in a.days where period.days.contains(where: { $0.key == d.day }) { rows[d.day] = d }
            answered = true
        }
        return period.days.enumerated().map { i, d in
            // The open day's saving is not known yet: hatched, as it runs.
            bar(rows[d.key], slot: i, waiting: !answered && d.key <= today)
        }
    }

    /// Comparison rings for PeakHistoryView: highest hour, average day peak,
    /// and demand fee when a tariff is set.
    public static func peak(now: PeakRow?, before: PeakRow?, currency: String) -> [CompareRing]? {
        guard let now, let before, now.known, before.known else { return nil }
        func stats(_ r: PeakRow) -> (top: Double, mean: Double)? {
            let vals = r.bars.filter { $0.kind == .measured || $0.kind == .top || $0.kind == .soFar }.map(\.kw)
            guard !vals.isEmpty else { return nil }
            let top = vals.max() ?? 0
            let mean = vals.reduce(0, +) / Double(vals.count)
            return (top, mean)
        }
        guard let a = stats(now), let b = stats(before) else { return nil }
        var out = [
            CompareRing.make(NodeWords.text("Top"), a.top, b.top, unit: "kW"),
            CompareRing.make(NodeWords.text("Mean"), a.mean, b.mean, unit: "kW"),
        ]
        if let f1 = now.fee?.feeMinor, let f0 = before.fee?.feeMinor {
            out.append(CompareRing.make(AppWords.language == .sv ? "Avgift" : "Fee", f1 / 100, f0 / 100, unit: SavingsMoney(currency: currency).unit))
        }
        return out
    }

    /// Comparison rings for SavingsView: saved, actual cost, and no-solar/no-battery baseline.
    public static func savings(period: Savings.Period, answer: Savings.Answer?, fortnight: Savings.Answer?, currency: String) -> [CompareRing]? {
        let unit = SavingsMoney(currency: currency).unit
        let sv = AppWords.language == .sv
        func rings(now: (saved: Double, actual: Double, base: Double), before: (saved: Double, actual: Double, base: Double)) -> [CompareRing] {
            [
                CompareRing.make(sv ? "Sparat" : "Saved", now.saved / 100, before.saved / 100, unit: unit),
                CompareRing.make(sv ? "Kostnad" : "Cost", now.actual / 100, before.actual / 100, unit: unit),
                CompareRing.make(sv ? "Utan" : "Baseline", now.base / 100, before.base / 100, unit: unit),
            ]
        }
        func sum(_ days: ArraySlice<Savings.Figures>) -> (saved: Double, actual: Double, base: Double)? {
            let priced = days.filter(\.priced)
            guard !priced.isEmpty else { return nil }
            return (priced.reduce(0) { $0 + $1.savedMinor }, priced.reduce(0) { $0 + $1.actualMinor }, priced.reduce(0) { $0 + $1.baselineMinor })
        }
        switch period {
        case .day:
            let priced = (answer?.days ?? []).filter(\.priced)
            guard priced.count >= 2 else { return nil }
            let a = priced[priced.count - 1], b = priced[priced.count - 2]
            return rings(now: (a.savedMinor, a.actualMinor, a.baselineMinor), before: (b.savedMinor, b.actualMinor, b.baselineMinor))
        case .week:
            let days = (fortnight?.days ?? answer?.days ?? []).filter(\.priced)
            guard days.count >= 14 else { return nil }
            let aSlice = days.suffix(7)
            let bSlice = days.dropLast(7).suffix(7)
            guard let a = sum(aSlice), let b = sum(bSlice) else { return nil }
            return rings(now: a, before: b)
        case .month:
            let days = (answer?.days ?? []).filter(\.priced)
            guard days.count >= 2 else { return nil }
            let half = days.count / 2
            guard let a = sum(days.suffix(half)), let b = sum(days.prefix(half)) else { return nil }
            return rings(now: a, before: b)
        }
    }
}
