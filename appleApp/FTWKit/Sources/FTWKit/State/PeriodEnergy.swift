import Foundation
import FTWShared
import Observation

/// One day of the box's ledger, from `GET /api/energy/daily`, as the box
/// gave it. A flow the box missed for any part of the day comes as nil:
/// the box keeps such a day unknown rather than a smaller number.
public struct DayEnergy: Codable, Equatable, Sendable {
    /// "2026-11-21", on the household's clock.
    public var day: String
    public var importWh: Double?
    public var exportWh: Double?
    public var pvWh: Double?
    public var chargedWh: Double?
    public var dischargedWh: Double?
    public var loadWh: Double?
    /// The time the box recorded, and the day's time so far: all of it for
    /// a day that is over. Nil from a box that does not send them.
    public var coverageMs: Double?
    public var periodMs: Double?
    /// The box's word for the day: complete, estimated, incomplete or
    /// balance_mismatch.
    public var quality: String?

    public init(day: String, importWh: Double? = nil, exportWh: Double? = nil, pvWh: Double? = nil, chargedWh: Double? = nil,
                dischargedWh: Double? = nil, loadWh: Double? = nil, coverageMs: Double? = nil, periodMs: Double? = nil, quality: String? = nil) {
        self.day = day
        self.importWh = importWh
        self.exportWh = exportWh
        self.pvWh = pvWh
        self.chargedWh = chargedWh
        self.dischargedWh = dischargedWh
        self.loadWh = loadWh
        self.coverageMs = coverageMs
        self.periodMs = periodMs
        self.quality = quality
    }

    /// The box's days, as it named them. A row with no day is not one.
    public static func rows(_ wire: JSON?) -> [DayEnergy] {
        (wire?["days"]?.array ?? []).compactMap { row in
            guard let day = row["day"]?.string, Savings.dayParts(day) != nil else { return nil }
            func wh(_ key: String) -> Double? { row[key]?.number.map { max(0, $0) } }
            return DayEnergy(
                day: day, importWh: wh("import_wh"), exportWh: wh("export_wh"), pvWh: wh("pv_wh"),
                chargedWh: wh("bat_charged_wh"), dischargedWh: wh("bat_discharged_wh"), loadWh: wh("load_wh"),
                coverageMs: row["coverage_ms"]?.number, periodMs: row["period_ms"]?.number, quality: row["history_quality"]?.string
            )
        }
    }

    /// What one node did that day, into the site and out of it, in the
    /// words' order: made, used, charged and discharged, bought and sold.
    /// Nil when the box has no whole record of it. The car is not here: the
    /// box counts it in its energy ledger.
    public func flow(_ node: EnergyNode) -> (inWh: Double, outWh: Double)? {
        switch node {
        case .solar: return pvWh.map { ($0, 0) }
        case .home: return loadWh.map { ($0, 0) }
        case .battery: return chargedWh.flatMap { c in dischargedWh.map { (c, $0) } }
        case .grid: return importWh.flatMap { i in exportWh.map { (i, $0) } }
        case .car: return nil
        }
    }

    /// The box recorded less than 95 % of the day's time, or its readings
    /// did not add up.
    public var withGaps: Bool {
        if quality == "balance_mismatch" { return true }
        guard let c = coverageMs, let p = periodMs, p > 0 else { return false }
        return c < p * Savings.wholeCoverage
    }

    /// The box holds nothing at all for the day.
    public var empty: Bool {
        [importWh, exportWh, pvWh, chargedWh, dischargedWh, loadWh].allSatisfy { $0 == nil }
    }

    /// A month of the box's days as one: each flow the sum of the days
    /// that have it, unknown only when none has; the recorded time and the
    /// time so far summed, so a month the box recorded in part has gaps.
    public static func summed(_ name: String, _ days: [DayEnergy]) -> DayEnergy {
        func sum(_ key: KeyPath<DayEnergy, Double?>) -> Double? {
            let known = days.compactMap { $0[keyPath: key] }
            return known.isEmpty ? nil : known.reduce(0, +)
        }
        return DayEnergy(day: name, importWh: sum(\.importWh), exportWh: sum(\.exportWh), pvWh: sum(\.pvWh), chargedWh: sum(\.chargedWh),
                         dischargedWh: sum(\.dischargedWh), loadWh: sum(\.loadWh), coverageMs: sum(\.coverageMs), periodMs: sum(\.periodMs))
    }
}

/// A value the box gave, and when, by the phone's clock. A day the box
/// answered for after it was over never changes again.
public struct Held<Value: Codable & Equatable & Sendable>: Codable, Equatable, Sendable {
    public var value: Value
    public var atMs: Double

    public init(_ value: Value, atMs: Double) {
        self.value = value
        self.atMs = atMs
    }

    /// Answered once `day` was over, and the box's last word on it: Core
    /// keeps a day open a few minutes past midnight for readings still on
    /// their way, so a quarter of an hour is the margin.
    public func closed(_ day: PeriodDay) -> Bool { atMs >= day.endMs + PeriodEnergyModel.closeMarginMs }
}

/// One node's row under Week, Month or Year: its energy over the period in
/// Today's words and order, and a bar per day, or per month in a year.
public struct PeriodRow: Equatable, Sendable {
    public struct Bar: Equatable, Sendable {
        public enum Kind: Equatable, Sendable {
            /// A day that is over, as the box recorded it.
            case measured
            /// A day that is over, that the box recorded only in part.
            case gaps
            /// Today: what the box has recorded so far, never a whole day.
            case soFar
            /// The box has no record of this node that day.
            case unrecorded
            /// Asked for and not here yet.
            case waiting
            /// A day of this month still to come.
            case ahead
        }

        public var inWh: Double
        public var outWh: Double
        public var kind: Kind

        public init(inWh: Double, outWh: Double, kind: Kind) {
            self.inWh = inWh
            self.outWh = outWh
            self.kind = kind
        }
    }

    public var node: EnergyNode
    public var line: String
    public var note: String?
    /// The box said; false holds the row's shape before it does.
    public var known: Bool
    public var bars: [Bar]
    /// The strip's scale: the most any day moved one way, 1 kWh at least,
    /// so a quiet week stays small.
    public var topWh: Double
}

public enum PeriodRows {
    /// One node's row from the days held. Sums only what the box recorded,
    /// today so far included; days it has no record of are said, never
    /// counted as nothing.
    public static func make(_ node: EnergyNode, period: HistoryPeriod, energy: (String) -> DayEnergy?, car: (String) -> Double?, problem: String?) -> PeriodRow {
        var bars = [PeriodRow.Bar]()
        bars.reserveCapacity(period.days.count)
        var sumIn = 0.0, sumOut = 0.0, wholeIn = 0.0
        var measured = 0, unrecorded = 0, gaps = 0, waiting = 0, whole = 0
        for (i, day) in period.days.enumerated() {
            if let t = period.todayIndex, i > t {
                bars.append(.init(inWh: 0, outWh: 0, kind: .ahead))
                continue
            }
            let row = energy(day.key)
            let flow: (inWh: Double, outWh: Double)?
            let held: Bool
            if node == .car {
                // A day the box recorded nothing at all, the ledger's
                // silence is no zero for the car either.
                let wh = car(day.key)
                held = wh != nil
                flow = row?.empty == true ? nil : wh.map { ($0, 0) }
            } else {
                held = row != nil
                flow = row?.flow(node)
            }
            guard held else {
                waiting += 1
                bars.append(.init(inWh: 0, outWh: 0, kind: .waiting))
                continue
            }
            guard let flow else {
                unrecorded += 1
                bars.append(.init(inWh: 0, outWh: 0, kind: .unrecorded))
                continue
            }
            measured += 1
            sumIn += flow.inWh
            sumOut += flow.outWh
            // The car's ledger names no gaps of its own.
            let partial = node != .car && row?.withGaps == true
            if partial { gaps += 1 }
            let kind: PeriodRow.Bar.Kind = i == period.todayIndex ? .soFar : partial ? .gaps : .measured
            if kind == .measured { whole += 1; wholeIn += flow.inWh }
            bars.append(.init(inWh: flow.inWh, outWh: flow.outWh, kind: kind))
        }
        let top = max(1_000, bars.filter { [.measured, .gaps, .soFar].contains($0.kind) }.map { max($0.inWh, $0.outWh) }.max() ?? 0)

        // Nothing told yet: the shape, or what happens now.
        if waiting > 0, problem == nil || measured + unrecorded == 0 {
            if let problem { return PeriodRow(node: node, line: problem, note: nil, known: true, bars: bars, topWh: top) }
            return PeriodRow(node: node, line: DayWords.shape(node), note: nil, known: false, bars: bars, topWh: top)
        }
        if measured == 0 {
            return PeriodRow(node: node, line: NodeWords.text("Nothing recorded"), note: nil, known: true, bars: bars, topWh: top)
        }
        var line = node == .car ? DayWords.car(wh: sumIn) : DayWords.line(node, EnergyToday(inWh: sumIn, outWh: sumOut, missingMs: 0))
        // A week says the sun's and the home's mean per day, as drawn, over
        // the days that are over and whole: today and a day with gaps would
        // pull it down.
        if !period.isYear, period.days.count == 7, node == .solar || node == .home, whole > 0 {
            line = DayWords.withMean(line, perDayWh: wholeIn / Double(whole))
        }
        var notes = [String]()
        let count = period.isYear ? months : days
        if unrecorded > 0 { notes.append(NodeWords.format("%@ not recorded", count(unrecorded))) }
        if gaps > 0 { notes.append(NodeWords.format("%@ with gaps", count(gaps))) }
        if waiting > 0 { notes.append(NodeWords.format("%@ still to read", count(waiting))) }
        return PeriodRow(node: node, line: line, note: notes.isEmpty ? nil : notes.joined(separator: " · "), known: true, bars: bars, topWh: top)
    }

    /// "1 day", "3 days".
    static func days(_ n: Int) -> String {
        n == 1 ? NodeWords.text("1 day") : NodeWords.format("%@ days", String(n))
    }

    /// "1 month", "3 months".
    static func months(_ n: Int) -> String {
        n == 1 ? NodeWords.text("1 month") : NodeWords.format("%@ months", String(n))
    }
}

/// Week, Month and Year under History: the box's energy per day, from
/// `GET /api/energy/daily`, and the car's from its energy ledger. A year's
/// month is the sum of its days, each asked for by its month.
///
/// A day the box answered for once it was over never changes, so it is
/// kept in `periods-<site>` and never asked for again: a week asks for
/// today alone, a month that is over nothing at all. The open day is asked
/// for by the data's age, at most once a quarter hour while someone looks,
/// as the savings are. First frame from the file; no timer runs.
@Observable
@MainActor
public final class PeriodEnergyModel {
    /// How long past midnight the box may still change a day.
    nonisolated static let closeMarginMs: Double = 15 * 60_000
    /// How old History's figures may be before they say when they are
    /// from: a quarter hour, as often as History asks again.
    public nonisolated static let oldMs: Double = 15 * 60_000
    /// How far `?days=` reaches back, today included.
    nonisolated static let daysReach = 90
    /// Days the file keeps, newest first: a year and a month of stepping.
    nonisolated static let keptDays = 400
    /// The ledger's name for energy into a car.
    nonisolated static let carFlow = "vehicle_charge"

    /// What the header shows. Leaving a span goes back to its first: today,
    /// the last seven days, this month, this year.
    public var span: HistorySpan = .today {
        didSet {
            guard span != oldValue else { return }
            if span != .today { dayBack = 0 }
            if span != .week { weekBack = 0 }
            if span != .month { month = nil }
            if span != .year { year = nil }
            ask?.evaluate()
        }
    }

    /// How many days before today Day shows; 0 is today.
    public private(set) var dayBack = 0
    /// How many weeks before the last seven days Week shows; 0 is those.
    public private(set) var weekBack = 0
    /// The month Month shows; nil is this month.
    public private(set) var month: MonthKey?
    /// The year Year shows; nil is this year.
    public private(set) var year: Int?
    /// The box's days, by name, and when it gave each.
    public private(set) var energy: [String: Held<DayEnergy>] = [:]
    /// What the car took each day, in Wh, from the box's ledger.
    public private(set) var car: [String: Held<Double>] = [:]
    /// The newest month the box answered with nothing in it: there is
    /// nothing before it to step to. Kept in the file.
    public private(set) var emptyMonth: MonthKey?
    /// On a box that answered a month by name with other days, the oldest
    /// month `?days=` reaches. Each month's answer is judged on its own, so
    /// this holds only until a month comes back by name; never kept.
    public private(set) var reachFloor: MonthKey?
    /// The oldest month the box can serve, as far as its answers have said.
    public var earliest: MonthKey? { [emptyMonth, reachFloor].compactMap { $0 }.max() }
    /// The box answered since launch: what is shown is not only the file.
    public private(set) var answered = false

    /// The home has a charger, so the car's row is asked for.
    public var withCar = false {
        didSet { if withCar != oldValue { ask?.evaluate() } }
    }

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private var ask: LiveAsk?
    @ObservationIgnored private var active = 0
    /// What a node's own History view shows, by viewer, beside the tab's
    /// own period, so a look at a node never moves the tab.
    @ObservationIgnored private var watched: [UUID: HistoryFocus] = [:]
    /// What the last ask could not do, by the period it was for.
    private var failures: [String: String] = [:]

    struct File: Codable, Equatable {
        static let version = 1
        var version = File.version
        var energy: [String: Held<DayEnergy>]
        var car: [String: Held<Double>]
        /// `emptyMonth`.
        var earliest: String?
    }

    public init(site: SiteModel) {
        self.site = site
        if let kept = site.keptFile(File.self, "periods"), kept.version == File.version {
            energy = kept.energy
            car = kept.car
            emptyMonth = kept.earliest.flatMap(MonthKey.init)
        }
        site.keepFile("periods") { [weak self] () -> File? in
            guard let self, !self.energy.isEmpty || !self.car.isEmpty else { return nil }
            return File(energy: self.energy, car: self.car, earliest: self.emptyMonth?.description)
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

    /// A node's own view shows `focus`, a week, a month or a year; nil
    /// when it no longer looks. A day is `PastDayModel`'s.
    public func watch(_ focus: HistoryFocus?, as viewer: UUID) {
        let next = focus.flatMap { $0.span == .today ? nil : $0 }
        guard watched[viewer] != next else { return }
        watched[viewer] = next
        ask?.evaluate()
    }

    /// What the tab shows now, as a node's view names it.
    public func focus(nowMs: Double) -> HistoryFocus {
        switch span {
        case .today: return .day(day(nowMs: nowMs).key)
        case .week: return .week(of: HistoryPeriod.day(nowMs: nowMs, back: 7 * weekBack, calendar: calendar), nowMs: nowMs, calendar: calendar)
        case .month: return .month(month ?? MonthKey.of(nowMs, calendar: calendar))
        case .year: return .year(year ?? MonthKey.of(nowMs, calendar: calendar).year)
        }
    }

    /// The household's clock: the box's zone once it has named one.
    public var calendar: Calendar { EVText.calendar(EVText.householdZone(boxTZ: site.standing.box?.tz)) }

    public var currentMonth: MonthKey { MonthKey.of(site.minuteMs, calendar: calendar) }
    public var shownMonth: MonthKey { month ?? currentMonth }

    public var shownYear: Int { year ?? currentMonth.year }

    /// The day Day shows.
    public var shownDay: PeriodDay { day(nowMs: site.minuteMs) }

    /// The day Day shows, by `nowMs`'s clock.
    public func day(nowMs: Double) -> PeriodDay { HistoryPeriod.day(nowMs: nowMs, back: dayBack, calendar: calendar) }

    /// Over Day's rows: "TODAY", "YESTERDAY" or "TUE 25 NOV".
    public nonisolated static func dayTitle(back: Int, nowMs: Double, calendar: Calendar) -> String {
        // Today and yesterday carry their date too (HannesB's design,
        // Fredrik 5 Dec 2026: "IDAG · LÖR 28 NOV").
        let date = SavingsGlance.dayText(HistoryPeriod.day(nowMs: nowMs, back: max(0, back), calendar: calendar).key, calendar: calendar)
        switch back {
        case ...0: return (NodeWords.text("Today") + " · " + date).uppercased()
        case 1: return (NodeWords.text("Yesterday") + " · " + date).uppercased()
        default: return date.uppercased()
        }
    }

    /// What the header's arrows may do for the day, the week, the month or
    /// the year shown.
    public var steps: MonthSteps {
        switch span {
        case .today: return MonthSteps.of(daysBack: dayBack, step: 1, nowMs: site.minuteMs, earliest: earliest, calendar: calendar)
        case .week: return MonthSteps.of(daysBack: 7 * weekBack, step: 7, nowMs: site.minuteMs, earliest: earliest, calendar: calendar)
        case .month: return MonthSteps.of(shownMonth, current: currentMonth, earliest: earliest)
        case .year: return MonthSteps.of(year: shownYear, current: currentMonth.year, earliest: earliest)
        }
    }

    /// One day, week, month or year back or on, within what the box can
    /// serve.
    public func step(_ by: Int) {
        guard by < 0 ? steps.back : steps.forward else { return }
        switch span {
        case .today:
            dayBack = max(0, dayBack - by)
        case .week:
            weekBack = max(0, weekBack - by)
        case .month:
            let next = shownMonth.adding(by)
            month = next == currentMonth ? nil : next
        case .year:
            let next = shownYear + by
            year = next == currentMonth.year ? nil : next
        }
        ask?.evaluate()
    }

    /// The days shown; nil under Day, which the tiles tell.
    public func period(nowMs: Double) -> HistoryPeriod? {
        switch span {
        case .today: return nil
        case .week: return .week(nowMs: nowMs, back: weekBack, calendar: calendar)
        case .month: return .month(month ?? MonthKey.of(nowMs, calendar: calendar), nowMs: nowMs, calendar: calendar)
        case .year: return .year(year ?? MonthKey.of(nowMs, calendar: calendar).year, nowMs: nowMs, calendar: calendar)
        }
    }

    /// The days `p` is made of that have begun: a year's are its months'.
    public func days(_ p: HistoryPeriod, nowMs: Double) -> [PeriodDay] {
        guard p.isYear else { return Array(p.begun) }
        return p.months.flatMap { HistoryPeriod.month($0, nowMs: nowMs, calendar: calendar)?.begun ?? [] }
    }

    /// The begun days of the month a year's slot names.
    private func monthDays(_ key: String, nowMs: Double) -> [PeriodDay] {
        MonthKey(key).flatMap { HistoryPeriod.month($0, nowMs: nowMs, calendar: calendar) }.map { Array($0.begun) } ?? []
    }

    /// What happens now, for the period shown, while it lacks something.
    public func problem(nowMs: Double) -> String? {
        period(nowMs: nowMs).flatMap { problem(for: $0) } ?? passthroughProblem
    }

    /// The same for any period a view shows.
    public func problem(for p: HistoryPeriod) -> String? {
        passthroughProblem ?? failures[p.id]
    }

    private var passthroughProblem: String? {
        site.heardFromBox && !site.hasPassthrough ? NodeWords.text("Update FTW on your box to see weeks and months.") : nil
    }

    /// One node's row for `period`.
    public func row(_ node: EnergyNode, period: HistoryPeriod, nowMs: Double) -> PeriodRow {
        let problem = problem(for: period)
        guard period.isYear else {
            return PeriodRows.make(node, period: period, energy: { self.energy[$0]?.value }, car: { self.car[$0]?.value }, problem: problem)
        }
        // A month is known once every day of it begun is.
        return PeriodRows.make(node, period: period, energy: { key in
            let held = self.monthDays(key, nowMs: nowMs).map { self.energy[$0.key]?.value }
            guard !held.isEmpty, !held.contains(where: { $0 == nil }) else { return nil }
            return DayEnergy.summed(key, held.compactMap { $0 })
        }, car: { key in
            let held = self.monthDays(key, nowMs: nowMs).map { self.car[$0.key]?.value }
            guard !held.isEmpty, !held.contains(where: { $0 == nil }) else { return nil }
            return held.compactMap { $0 }.reduce(0, +)
        }, problem: problem)
    }

    /// "AS OF 14:35" for the open day's figures once they are old: kept on
    /// this phone, or a quarter hour or more since the box gave them. A
    /// fresh figure needs no time beside it (HannesB and Fredrik, 29 Nov
    /// 2026), and a period that is over never changes.
    public func asOf(_ period: HistoryPeriod, nowMs: Double) -> String? {
        guard period.isOpen else { return nil }
        let today = Savings.dayName(nowMs, calendar: calendar)
        guard let at = energy[today]?.atMs, !answered || nowMs - at >= Self.oldMs else { return nil }
        let zone = calendar.timeZone
        let clock = Savings.dayName(at, calendar: calendar) == today ? AppWords.clock(at, zone: zone) : AppWords.day(at, nowMs: nowMs, zone: zone)
        let text = NodeWords.format("AS OF %@", clock)
        return (answered ? text : NodeWords.text("SAVED ON THIS PHONE") + " · " + text).uppercased()
    }

    // MARK: Asking

    /// The periods someone looks at: the tab's while it shows, and each
    /// node view's. The same period twice is one.
    private func looked(nowMs: Double) -> [HistoryPeriod] {
        var out = [HistoryPeriod]()
        if active > 0, let p = period(nowMs: nowMs) { out.append(p) }
        for f in watched.values.sorted(by: { "\($0)" < "\($1)" }) {
            guard let p = f.period(nowMs: nowMs, calendar: calendar), !out.contains(where: { $0.id == p.id }) else { continue }
            out.append(p)
        }
        return out
    }

    /// Each period looked at and, while it runs, the quarter hour: a new
    /// quarter makes today's figures old. A period whose days are all held
    /// closed asks nothing.
    private func wanted() -> String? {
        guard site.documentVisible, site.hasPassthrough else { return nil }
        let names = looked(nowMs: site.nowMs).compactMap { p -> String? in
            if p.isOpen { return "period \(p.id) \(Int(site.nowMs / 900_000))" }
            return needs(p, nowMs: site.nowMs) ? "period \(p.id)" : nil
        }
        return names.isEmpty ? nil : names.joined(separator: " · ") + " \(withCar)"
    }

    /// `p` has a day not held closed.
    private func needs(_ p: HistoryPeriod, nowMs: Double) -> Bool {
        let d = days(p, nowMs: nowMs)
        return unheld(d, energy) != nil || (withCar && unheld(d, car) != nil)
    }

    /// The first of `days` not held closed.
    private func unheld<V: Codable & Equatable & Sendable>(_ days: [PeriodDay], _ held: [String: Held<V>]) -> Int? {
        days.firstIndex { day in !(held[day.key]?.closed(day) ?? false) }
    }

    /// Every period looked at, in turn. One that fails says so for itself
    /// and the next is still asked; the first failure asks again later.
    func load() async throws {
        let now = site.nowMs
        let periods = looked(nowMs: now)
        let keep = Set(periods.flatMap { p in p.days.map(\.key) + (p.isYear ? days(p, nowMs: now).map(\.key) : []) })
        var first: Error?
        for p in periods where p.isOpen || needs(p, nowMs: now) {
            do {
                try await load(p, keeping: keep)
            } catch {
                first = first ?? error
            }
        }
        if let first { throw first }
    }

    private func load(_ p: HistoryPeriod, keeping keep: Set<String>) async throws {
        let d = days(p, nowMs: site.nowMs)
        do {
            if p.isYear {
                if unheld(d, energy) != nil { try await loadYear(p, keeping: keep) }
            } else if let from = unheld(d, energy) {
                try await loadEnergy(p, from: from, keeping: keep)
            }
            if withCar, let from = unheld(d, car) { try await loadCar(Array(d[from...]), keeping: keep) }
            answered = true
            failures[p.id] = nil
        } catch {
            if failures[p.id] == nil || !d.contains(where: { energy[$0.key] != nil }) {
                failures[p.id] = (error as? HelpfulError)?.help ?? HistoryModel.failure(error, hadSome: false)
            }
            throw error
        }
    }

    /// From the first day not held closed: the days since it for a period
    /// that runs, which every box serves, or the month by name.
    private func loadEnergy(_ p: HistoryPeriod, from: Int, keeping keep: Set<String>) async throws {
        let now = site.nowMs
        var rows: [DayEnergy]
        if p.isOpen {
            rows = try await daily(["days": String(p.begun.count - from)])
        } else if case .week = p.kind {
            rows = try await pastWeek(p, nowMs: now)
        } else {
            guard case .month(let m) = p.kind else { return }
            rows = try await daily(["month": m.description])
            if Self.isMonth(rows, m) {
                reachFloor = nil
            } else {
                // A box from before Core 0.164 reads no month and answers
                // its last seven days, which early in a month hold days of
                // the month before. Only an answer wholly inside the month
                // is the month; anything else asks by days, as far back as
                // they reach.
                let reach = reachable(nowMs: now)
                reachFloor = max(reachFloor ?? reach, reach)
                guard m >= reach else {
                    throw BoxAPIError(code: "E_MONTH", help: NodeWords.text("Update FTW on your box to see months this far back."), status: nil)
                }
                let today = calendar.startOfDay(for: Date(timeIntervalSince1970: now / 1000))
                let n = (calendar.dateComponents([.day], from: Date(timeIntervalSince1970: p.days[0].startMs / 1000), to: today).day ?? 0) + 1
                rows = try await daily(["days": String(n)])
            }
        }
        for r in rows { energy[r.day] = Held(r, atMs: now) }
        if !rows.isEmpty { answered = true }
        // A month the box holds nothing for: nothing before it to step to.
        if case .month(let m) = p.kind, p.begun.allSatisfy({ energy[$0.key]?.value.empty ?? false }) {
            emptyMonth = max(emptyMonth ?? m, m)
        }
        energy = Self.pruned(energy, keeping: keep.union(p.days.map(\.key)))
    }

    /// A year by its months: each month with a day not held closed, by
    /// name. A box that cannot name a month cannot tell a year.
    private func loadYear(_ p: HistoryPeriod, keeping kept: Set<String>) async throws {
        let now = site.nowMs
        var keep = kept
        for m in p.months {
            let monthDays = HistoryPeriod.month(m, nowMs: now, calendar: calendar).map { Array($0.begun) } ?? []
            keep.formUnion(monthDays.map(\.key))
            guard let from = unheld(monthDays, energy) else { continue }
            let rows: [DayEnergy]
            if m == MonthKey.of(now, calendar: calendar) {
                // The month under way from its first day not held closed,
                // as Month asks: by the quarter hour that is today alone.
                rows = try await daily(["days": String(monthDays.count - from)])
            } else {
                rows = try await daily(["month": m.description])
                guard Self.isMonth(rows, m) else {
                    throw BoxAPIError(code: "E_MONTH", help: NodeWords.text("Update FTW on your box to see the year."), status: nil)
                }
            }
            for r in rows { energy[r.day] = Held(r, atMs: now) }
            answered = true
        }
        energy = Self.pruned(energy, keeping: keep)
    }

    /// A week that is over: by days while `?days=` reaches its first day,
    /// else by the months it spans, which a box from Core 0.164 on names.
    private func pastWeek(_ p: HistoryPeriod, nowMs: Double) async throws -> [DayEnergy] {
        guard let first = p.days.first else { return [] }
        let today = calendar.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        let n = (calendar.dateComponents([.day], from: Date(timeIntervalSince1970: first.startMs / 1000), to: today).day ?? 0) + 1
        if n <= Self.daysReach { return try await daily(["days": String(n)]) }
        var rows = [DayEnergy]()
        for m in p.months {
            let answer = try await daily(["month": m.description])
            guard Self.isMonth(answer, m) else {
                throw BoxAPIError(code: "E_MONTH", help: NodeWords.text("Update FTW on your box to see weeks this far back."), status: nil)
            }
            rows += answer
        }
        return rows
    }

    private func daily(_ query: [String: String]) async throws -> [DayEnergy] {
        DayEnergy.rows(try await site.callBox(.get, "/api/energy/daily", query: query))
    }

    /// The oldest month whose first day `?days=` still reaches.
    func reachable(nowMs: Double) -> MonthKey {
        let today = calendar.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        let edge = calendar.date(byAdding: .day, value: -(Self.daysReach - 1), to: today) ?? today
        let m = MonthKey.of(edge.timeIntervalSince1970 * 1000, calendar: calendar)
        return calendar.component(.day, from: edge) == 1 ? m : m.adding(1)
    }

    /// The car per day from the box's ledger: one bucket per day, a read
    /// for each run of days of one length, so a day the clocks change keeps
    /// its own 23 or 25 hours.
    private func loadCar(_ asked: [PeriodDay], keeping shown: Set<String>) async throws {
        let now = site.nowMs.rounded(.down)
        var wh = [String: Double]()
        for run in Self.runs(asked) {
            guard let first = run.first, let last = run.last else { continue }
            let until = min(last.endMs, now)
            guard until > first.startMs else { continue }
            let wire = try await site.callBox(.get, "/api/energy/history", query: [
                "since": String(Int64(first.startMs)), "until": String(Int64(until)),
                "bucket": "\(Int((first.lengthMs / 60_000).rounded()))m", "scope": "system",
            ])
            wh.merge(Self.carDays(wire?["points"]?.array ?? [], days: run)) { $1 }
        }
        // A day the ledger has no row for, the car took nothing.
        for d in asked { car[d.key] = Held(wh[d.key] ?? 0, atMs: site.nowMs) }
        car = Self.pruned(car, keeping: shown.union(asked.map(\.key)))
    }

    /// Days in a row of the same length, in order.
    nonisolated static func runs(_ days: [PeriodDay]) -> [[PeriodDay]] {
        var out = [[PeriodDay]]()
        for d in days {
            if let last = out.last?.last, last.lengthMs == d.lengthMs, last.endMs == d.startMs {
                out[out.count - 1].append(d)
            } else {
                out.append([d])
            }
        }
        return out
    }

    /// The ledger's rows for the car, summed into the day each starts in.
    /// A row the box marks invalid is not the car's energy.
    nonisolated static func carDays(_ points: [JSON], days: [PeriodDay]) -> [String: Double] {
        var out = [String: Double]()
        for p in points where p["flow"]?.string == carFlow && p["quality"]?.string != "invalid" {
            guard let start = p["bucket_start_ms"]?.number, let wh = p["energy_wh"]?.number,
                  let day = days.first(where: { $0.startMs <= start && start < $0.endMs }) else { continue }
            out[day.key, default: 0] += max(0, wh)
        }
        return out
    }

    /// The newest days only, so the file stays small however far back the
    /// viewer steps, and the days on screen whatever their age: an older
    /// month just opened must not lose the days it was asked for.
    nonisolated static func pruned<V: Codable & Equatable & Sendable>(_ held: [String: Held<V>], keeping shown: Set<String> = []) -> [String: Held<V>] {
        guard held.count > keptDays else { return held }
        let keep = Set(held.keys.sorted(by: >).prefix(keptDays)).union(shown)
        return held.filter { keep.contains($0.key) }
    }

    /// An answer that is the month asked for: every day inside it.
    nonisolated static func isMonth(_ rows: [DayEnergy], _ month: MonthKey) -> Bool {
        let prefix = month.description + "-"
        return !rows.isEmpty && rows.allSatisfy { $0.day.hasPrefix(prefix) }
    }
}
