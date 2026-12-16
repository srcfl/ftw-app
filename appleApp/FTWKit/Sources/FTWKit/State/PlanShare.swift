import Foundation
import FTWShared

extension PlanEntry {
    /// The plan as the app holds it right now: the box's battery plan, each
    /// car's charging windows with the level it charges toward and the
    /// deadline the box plans for, and the
    /// prices under them. Prices come from the price model, or else from the
    /// plan's own slots.
    /// `levels` stands in for a box that sends no level on its plan: the
    /// planner's own document's levels, by the slot they end.
    public static func live(plan: Plan?, points: [Loadpoint], windows: [String: [Loadpoint.Window]], prices: Prices?, timeZone: String? = nil, daylight: Daylight? = nil, levels: [(startMs: Double, endMs: Double, pct: Double)] = [], newHome: Bool = false) -> PlanEntry {
        func level(_ s: PlanSlot) -> Double? {
            if let pm = s.socPermille, pm.isFinite, pm >= 0, pm <= 1000 { return pm / 10 }
            let end = s.startMs + s.durationMs
            return levels.first { $0.startMs < end && end <= $0.endMs + 1 }?.pct
        }
        // A box that has never planned says its plan is stale and sends none.
        // In a home some hours old that is the first plan on its way, not a
        // fault; in an older one, and whenever there is a plan and it is too
        // old, it stays what the box says it is.
        let first = newHome && plan.map { $0.stale && $0.slots.isEmpty } ?? false
        let battery = first ? nil : plan.map { p in p.slots.map { Slot(startMs: $0.startMs, durationMs: $0.durationMs, batteryW: $0.batteryW, reason: $0.reason, levelPct: level($0), gridW: $0.gridW) } }
        var charges = [Charge]()
        for lp in points {
            for w in windows[lp.id] ?? lp.planWindows {
                charges.append(Charge(loadpointID: lp.id, fromMs: w.fromMs, toMs: w.toMs, energyWh: w.energyWh, targetPct: lp.targetSocPct ?? lp.schedule?.socPct, goalMs: lp.targetTimeMs))
            }
        }
        var slots = prices?.slots ?? []
        if slots.isEmpty, let plan {
            slots = plan.slots.compactMap { s in s.priceMinor.map { PriceSlot(startMs: s.startMs, durationMs: s.durationMs, spotMinor: $0, totalMinor: $0) } }
        }
        let heat = plan?.heat?.map { Heat(id: $0.id, write: $0.write, startMs: $0.startMs, slotMs: $0.slotMs, elecWh: $0.elecWh) }
        return PlanEntry(battery: battery, charges: charges, prices: slots, currency: prices?.currency ?? "SEK", boxStale: !first && plan?.stale ?? false, timeZone: timeZone, daylight: daylight, heat: heat)
    }

    /// Only what lies ahead, for the widget's record: from an hour back to a
    /// day ahead.
    func trimmed(nowMs: Double) -> PlanEntry {
        let from = nowMs - 3_600_000, to = nowMs + 24 * 3_600_000
        var e = self
        e.battery = battery?.filter { $0.startMs + $0.durationMs > from && $0.startMs < to }
        e.charges = charges.filter { $0.toMs > from && $0.fromMs < to }
        e.prices = prices.filter { $0.startMs + $0.durationMs > from && $0.startMs < to }
        return e
    }
}

/// Leaves the plan for the plan widget whenever it changes: a new plan from
/// the box, the same plan confirmed by a fresh `plan.get`, a car's windows
/// or goal, or the prices under them. A plan kept from an earlier launch is
/// never written back: the widget already holds it, dated.
///
/// The record carries when the box last sent its plan, not when the app
/// wrote the file, so the widget's age is the plan's age.
@MainActor
public final class PlanShare {
    private unowned let site: SiteModel
    private unowned let plan: PlanModel
    private unowned let loadpoints: LoadpointsModel
    private unowned let prices: PriceModel
    /// The plan the app left for its widgets at an earlier launch, for Now
    /// to open on when the sealed home file holds none.
    private let kept: CacheRead<PlanEntry>?
    private var token: Int?
    private var lastKey: String?
    private var lastSentAtMs: Double?

    public init(site: SiteModel, plan: PlanModel, loadpoints: LoadpointsModel, prices: PriceModel, cache: CacheReader? = nil) {
        self.site = site
        self.plan = plan
        self.loadpoints = loadpoints
        self.prices = prices
        kept = site.siteId.flatMap { cache?.read(PlanEntry.self, siteId: $0) }
        token = site.observe { [weak self] in self?.check() }
        plan.received = { [weak self] in self?.check() }
    }

    /// The plan as Now and the plan dial draw it, with the sun the box
    /// forecasts once the app has read the forecast.
    public var entry: PlanEntry {
        PlanEntry.live(plan: plan.plan, points: loadpoints.points, windows: loadpoints.windows, prices: prices.prices, timeZone: loadpoints.zone.identifier, daylight: daylight,
                       levels: plan.forecast.compactMap { f in f.levelPct.map { (f.startMs, f.startMs + f.durationMs, $0) } }, newHome: site.isNew)
    }

    /// The box's solar forecast as the dial's sky, from the box's latest
    /// word or the one this phone kept. A forecast that has run out leaves
    /// no sun inside the turn, so an old one draws no sky rather than a
    /// false one.
    var daylight: PlanEntry.Daylight? {
        guard plan.forecastStamp != nil else { return nil }
        return PlanEntry.Daylight(plan.forecast.map { ($0.startMs, $0.durationMs, $0.pvW) })
    }

    /// The plan at `nowMs` as Now and the plan view show it: the box's own
    /// once it has answered; else the plan kept from an earlier launch,
    /// dated; else the card's shape until the box answers. "No plan" is
    /// said only after the box has answered without one. `whole` looks over
    /// the whole plan, for the plan view's lanes, rather than Now's hours.
    public func moment(nowMs: Double, whole: Bool = false) -> PlanGlance.Moment {
        shown(nowMs: nowMs, whole: whole).moment
    }

    /// The moment, and the plan it was read from, for a drawing that needs
    /// every quarter and not only the events.
    public func shown(nowMs: Double, whole: Bool = false) -> (entry: PlanEntry, moment: PlanGlance.Moment) {
        let entry = self.entry
        // A box this phone cannot reach may have planned again since: what
        // is on screen is the last plan known, dated and grey.
        let away = site.tone == .lost
        if let s = plan.stamped {
            // Dated by when the plan came, as Plan, the widget and the watch
            // date it: a plan sent again keeps its first stamp.
            let came = s.fromCache ? s.asOfMs : (plan.receivedAtMs ?? s.asOfMs)
            return (entry, s.fromCache || away ? PlanGlance.kept(entry, readAtMs: came, nowMs: nowMs, unreachable: away, whole: whole) : PlanGlance.live(entry, nowMs: nowMs, whole: whole))
        }
        if let kept { return (kept.value, PlanGlance.kept(kept.value, readAtMs: kept.record.readAtMs, nowMs: nowMs, unreachable: away, whole: whole)) }
        return (entry, PlanGlance.waiting(entry, nowMs: nowMs, note: plan.problem, whole: whole))
    }

    /// The plan as it stood before the person's own change, drawn as the
    /// plan is, and when the change's plan came. `fresh` while that was
    /// moments ago, so a view drawing it now draws its arrival. Nil once
    /// the box replans of its own accord.
    public var before: (entry: PlanEntry, atMs: Double, fresh: Bool)? {
        guard let move = plan.move else { return nil }
        let entry = PlanEntry.live(plan: move.before, points: loadpoints.points, windows: loadpoints.windows, prices: prices.prices, timeZone: loadpoints.zone.identifier, daylight: daylight)
        return (entry, move.atMs, site.scheduler.nowMs - move.atMs < Self.arrivalMs)
    }

    /// How long a new plan counts as arriving.
    nonisolated static let arrivalMs: Double = 1_500

    /// "New plan 16:53: stores 22:45 instead of 03:45.", after a change of
    /// the person's own, until the next plan.
    public var moved: String? {
        guard let before else { return nil }
        return PlanGlance.moved(from: before.entry, to: entry, atMs: before.atMs)
    }

    /// What would make the record different. Cheap enough for every tick.
    var key: String {
        let w = loadpoints.points.map { lp in "\(lp.id):\((loadpoints.windows[lp.id] ?? lp.planWindows).map { "\($0.fromMs)-\($0.toMs)" }.joined(separator: ",")):\(lp.targetSocPct ?? lp.schedule?.socPct ?? -1)@\(lp.targetTimeMs ?? -1)" }
        let p = prices.prices.map { "\($0.slots.count)@\($0.slots.first?.startMs ?? 0)" } ?? "-"
        let plan = self.plan.plan
        let sun = self.plan.forecast.first.map { "\(self.plan.forecast.count)@\($0.startMs)" } ?? "-"
        return "\(plan?.rev ?? 0)|\(plan?.slots.first?.startMs ?? 0)|\(plan?.slots.count ?? 0)|\(plan?.stale ?? false)|\(w.joined(separator: ";"))|\(p)|\(sun)|\(site.isNew)"
    }

    func check() {
        // A pushed plan moves the battery and each car's windows in one go,
        // so the record never holds one without the other.
        plan.sync()
        loadpoints.takePlan()
        // Nothing to say until the box has sent a plan in this session.
        guard let s = plan.stamped, !s.fromCache, let sent = plan.receivedAtMs else { return }
        let key = self.key
        guard key != lastKey || sent != lastSentAtMs else { return }
        lastKey = key
        lastSentAtMs = sent
        site.sharePlan(entry.trimmed(nowMs: site.nowMs), sentAtMs: sent)
    }
}
