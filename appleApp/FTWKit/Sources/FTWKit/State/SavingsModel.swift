import Foundation
import FTWShared
import Observation

/// What the home saved, from `GET /api/savings/daily`: the last seven days,
/// for the day and the week, and the month so far. Each is the box's answer
/// as it gave it, with its totals.
///
/// Opens on what the last launch kept, dated. Asks only while someone
/// looks, and only when the quarter hour has moved on since the last
/// answer: today's figures grow with the box's ledger, and a quarter is as
/// fresh as a glance needs. No timer runs.
@Observable
@MainActor
public final class SavingsModel: Activatable {
    /// The last seven days, today last.
    public private(set) var week: Stamped<Savings.Answer>?
    /// The month so far, today last.
    public private(set) var month: Stamped<Savings.Answer>?
    /// Why nothing has come, while nothing has.
    public private(set) var problem: String?
    /// Calendar months asked for by name, for History's months and years
    /// and what each is held against.
    public private(set) var months: [String: Stamped<Savings.Answer>] = [:]
    /// The last fourteen days, for the week against the week before.
    public private(set) var fortnight: Stamped<Savings.Answer>?
    /// The box answered a month by name with no month: it cannot read one.
    public private(set) var monthsUnread = false

    /// What History shows that needs more than the week and the month so
    /// far; nil when it needs nothing more.
    public var history: HistoryNeed? {
        didSet { if history != oldValue { historyAsk?.evaluate() } }
    }

    public enum HistoryNeed: Equatable, Sendable {
        case week
        case month(MonthKey)
        case year(Int)
        /// The months that hold a day or a week before today, and the
        /// week before it, first to last.
        case months(MonthKey, MonthKey)
    }

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private var weekAsk: LiveAsk?
    @ObservationIgnored private var monthAsk: LiveAsk?
    @ObservationIgnored private var historyAsk: LiveAsk?
    @ObservationIgnored private var looking = 0
    @ObservationIgnored private var lookingAtMonth = 0

    /// What this model keeps between launches, beside the home file.
    struct File: Codable, Equatable {
        static let version = 1
        var version = File.version
        var week: Stamped<Savings.Answer>?
        var month: Stamped<Savings.Answer>?
        var months: [String: Stamped<Savings.Answer>]?
    }

    public init(site: SiteModel) {
        self.site = site
        if let kept = site.keptFile(File.self, "savings"), kept.version == File.version {
            week = kept.week?.cached
            month = kept.month?.cached
            months = (kept.months ?? [:]).mapValues(\.cached)
        }
        // Written as a later launch reads it, so reading it back changes
        // nothing.
        site.keepFile("savings") { [weak self] () -> File? in
            guard let self, self.week != nil || self.month != nil else { return nil }
            return File(week: self.week?.cached, month: self.month?.cached, months: self.months.isEmpty ? nil : self.months.mapValues(\.cached))
        }
        historyAsk = LiveAsk(site: site, want: { [weak self] in self?.historyName() }, ask: { [weak self] in try await self?.loadHistory() })
    }

    /// The home node's row reads the week. The savings screen reads the
    /// month too, so its picker never waits.
    public func activate() { activate(month: false) }
    public func deactivate() { deactivate(month: false) }

    public func activate(month: Bool) {
        looking += 1
        if month { lookingAtMonth += 1 }
        if weekAsk == nil {
            weekAsk = LiveAsk(site: site, want: { [weak self] in
                guard let self, self.looking > 0 else { return nil }
                return self.name(days: 7)
            }, ask: { [weak self] in try await self?.load(days: 7, into: \.week) })
        }
        if monthAsk == nil {
            monthAsk = LiveAsk(site: site, want: { [weak self] in
                guard let self, self.lookingAtMonth > 0 else { return nil }
                return self.name(days: self.monthDays)
            }, ask: { [weak self] in
                guard let self else { return }
                try await self.load(days: self.monthDays, into: \.month)
            })
        }
        weekAsk?.evaluate()
        monthAsk?.evaluate()
        historyAsk?.evaluate()
    }

    public func deactivate(month: Bool) {
        looking = max(0, looking - 1)
        if month { lookingAtMonth = max(0, lookingAtMonth - 1) }
        weekAsk?.evaluate()
        monthAsk?.evaluate()
        historyAsk?.evaluate()
    }

    private var calendar: Calendar { .household(site.standing.box?.tz) }

    /// The months `history` needs: a month shown and the one before it, or
    /// every month of a year begun.
    private func neededMonths() -> [MonthKey] {
        let current = MonthKey.of(site.nowMs, calendar: calendar)
        switch history {
        case .none, .week: return []
        case .month(let m): return m == current ? [m.adding(-1)] : [m, m.adding(-1)]
        case .year(let y): return (1...(y == current.year ? current.month : 12)).map { MonthKey(year: y, month: $0) }
        case .months(let first, let last): return stride(from: 0, through: max(0, (last.year - first.year) * 12 + last.month - first.month), by: 1).map { first.adding($0) }
        }
    }

    /// The year before the year shown, for the year against it: asked only
    /// once the shown year's January is the box's whole and priced month,
    /// since a box that began later has no year before to hold it against.
    private func monthsBefore() -> [MonthKey] {
        guard case .year(let y) = history else { return [] }
        let january = MonthKey(year: y, month: 1)
        guard let a = months[january.description]?.value, a.month == january.description,
              let t = a.totals, t.priced, !t.partial else { return [] }
        let current = MonthKey.of(site.nowMs, calendar: calendar)
        return (1...(y == current.year ? current.month : 12)).map { MonthKey(year: y - 1, month: $0) }
    }

    /// A month the box answered once it was over is its last word on it.
    private func closed(_ m: MonthKey) -> Bool {
        guard let a = months[m.description], a.value.month == m.description else { return false }
        return a.asOfMs >= m.adding(1).startMs(calendar: calendar) + PeriodEnergyModel.closeMarginMs
    }

    private func historyName() -> String? {
        guard looking > 0, site.hasPassthrough, let history else { return nil }
        let quarter = Int(site.nowMs / 900_000)
        if history == .week { return "savings 14 \(quarter)" }
        guard !monthsUnread else { return nil }
        // Named by what History shows, not by the months still open, so an
        // answer landing mid-read starts no second read.
        let months = neededMonths()
        guard (months + monthsBefore()).contains(where: { !closed($0) }) else { return nil }
        return "savings months \(months.first?.description ?? "") \(months.count) \(quarter)"
    }

    func loadHistory() async throws {
        if history == .week {
            try await load(days: 14, into: \.fortnight)
            return
        }
        // The shown months first; the year before only once they say it
        // can be held against them.
        for m in neededMonths() where !closed(m) {
            guard try await loadMonth(m) else { return }
        }
        for m in monthsBefore() where !closed(m) {
            guard try await loadMonth(m) else { return }
        }
        if months.count > 26 {
            let keep = Set(months.keys.sorted(by: >).prefix(26)).union((neededMonths() + monthsBefore()).map(\.description))
            months = months.filter { keep.contains($0.key) }
        }
    }

    /// One month by name; false when the box cannot name a month.
    private func loadMonth(_ m: MonthKey) async throws -> Bool {
        let wire = try await site.callBox(.get, "/api/savings/daily", query: ["month": m.description])
        let answer = Savings.answer(wire)
        // An older box reads no month and answers its last seven days: not
        // the month.
        guard answer.month == m.description else {
            monthsUnread = true
            return false
        }
        months[m.description] = Stamped(answer, asOfMs: site.nowMs, origin: .relay)
        return true
    }
    private var monthDays: Int { Savings.monthDays(site.nowMs, calendar: calendar) }

    /// The span and the quarter hour on the phone's clock: a new quarter,
    /// or a new day, makes the last answer old.
    private func name(days: Int) -> String? {
        guard site.hasPassthrough else { return nil }
        return "savings \(days) \(Int(site.nowMs / 900_000))"
    }

    func load(days: Int, into slot: ReferenceWritableKeyPath<SavingsModel, Stamped<Savings.Answer>?>) async throws {
        do {
            let wire = try await site.callBox(.get, "/api/savings/daily", query: ["days": String(days)])
            let next = Stamped(Savings.answer(wire), asOfMs: site.nowMs, origin: .relay)
            if let shown = Stamped.taking(next, over: self[keyPath: slot]) { self[keyPath: slot] = shown }
            if problem != nil { problem = nil }
        } catch {
            // What is on screen stays, dated; the ask heals.
            if week == nil, month == nil { problem = (error as? HelpfulError)?.help }
            throw error
        }
    }
}
