import Foundation
import FTWShared
import Observation

/// A day before today under History's Day (HannesB, 29 Nov 2026): the box's
/// tiles for it and what the car took, hour by hour. The box keeps five
/// minutes for thirty days and hours for two years, so a day older than four
/// weeks is drawn by the hour.
///
/// A day that is over never changes: one asked for once it closed is held
/// for the rest of the launch and never asked for again, and the last two
/// weeks of days stay, so stepping back and on asks nothing twice. Not kept
/// between launches: the 48 hours the node views draw are `HistoryModel`'s.
@Observable
@MainActor
public final class PastDayModel {
    /// One day as the box gave it, and when.
    public struct Day: Equatable, Sendable {
        public var frame: HistoryGeometry.Frame
        /// The car's hours; nil when the home has no charger.
        public var car: [CarEnergyModel.Hour]?
        public var atMs: Double
    }

    /// Days held, by name.
    nonisolated static let keptDays = 14
    /// The box keeps five minutes this long; older days are read by the hour.
    nonisolated static let fiveMinuteReachMs: Double = 28 * 86_400_000

    /// The day shown; nil while Day shows today.
    public var day: PeriodDay? {
        didSet { if day != oldValue { ask?.evaluate() } }
    }

    /// The home has a charger, so the car's hours are asked for.
    public var withCar = false {
        didSet { if withCar != oldValue { ask?.evaluate() } }
    }

    public private(set) var held: [String: Day] = [:]
    public private(set) var loading = false
    /// What the last ask could not do, for the day it was for.
    public private(set) var failure: (day: String, text: String)?

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private var ask: LiveAsk?
    @ObservationIgnored private var active = 0

    public init(site: SiteModel) {
        self.site = site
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

    /// The day shown, as held.
    public var shown: Day? { day.flatMap { held[$0.key] } }

    /// What happens now for the day shown, while it lacks something.
    public var problem: String? {
        guard let day, let f = failure, f.day == day.key else { return nil }
        return f.text
    }

    /// One node's samples for the day shown, with a hole where the box
    /// recorded nothing.
    public func samples(_ node: EnergyNode) -> [HistorySample] {
        guard let day, let d = held[day.key] else { return [] }
        return HistoryModel.samples(d.frame, node: node, fromMs: day.startMs, untilMs: day.endMs)
    }

    /// The day's energy for one node; nil until the box has answered.
    public func energy(_ node: EnergyNode) -> EnergyToday? {
        guard let day, held[day.key] != nil else { return nil }
        let samples = samples(node)
        guard !samples.isEmpty else { return nil }
        return EnergyToday.sum(samples, fromMs: day.startMs)
    }

    /// What the car took that day, in Wh; nil until the box has answered.
    public func carWh() -> Double? {
        guard let day, let hours = held[day.key]?.car else { return nil }
        return Self.wh(hours, in: day)
    }

    nonisolated static func wh(_ hours: [CarEnergyModel.Hour], in day: PeriodDay) -> Double {
        hours.reduce(0) { sum, h in
            let covered = max(0, min(h.startMs + h.lenMs, day.endMs) - max(h.startMs, day.startMs))
            return sum + h.wh * min(1, covered / max(1, h.lenMs))
        }
    }

    // MARK: Asking

    /// The day and whether the car is asked for; while the box may still
    /// change the day, the quarter hour too.
    private func wanted() -> String? {
        guard active > 0, site.documentVisible, site.heardFromBox, let day else { return nil }
        let closed = site.nowMs >= day.endMs + PeriodEnergyModel.closeMarginMs
        if let d = held[day.key], d.atMs >= day.endMs + PeriodEnergyModel.closeMarginMs, !withCar || d.car != nil { return nil }
        return "past day \(day.key) \(withCar)" + (closed ? "" : " \(Int(site.nowMs / 900_000))")
    }

    func load() async throws {
        guard let day else { return }
        loading = true
        defer { loading = false }
        do {
            let frame = try await tiles(day)
            var car: [CarEnergyModel.Hour]?
            if withCar, site.hasPassthrough {
                let wire = try await site.callBox(.get, "/api/energy/history", query: [
                    "since": String(Int64(day.startMs)), "until": String(Int64(min(day.endMs, site.nowMs.rounded(.down)))), "bucket": "1h", "scope": "system",
                ])
                car = CarEnergyModel.hours(wire?["points"]?.array ?? [])
            }
            held[day.key] = Day(frame: frame, car: car, atMs: site.nowMs)
            if failure?.day == day.key { failure = nil }
            if held.count > Self.keptDays {
                let keep = Set(held.keys.sorted(by: >).prefix(Self.keptDays)).union([day.key])
                held = held.filter { keep.contains($0.key) }
            }
        } catch {
            failure = (day.key, (error as? HelpfulError)?.help ?? HistoryModel.failure(error, hadSome: false))
            throw error
        }
    }

    /// The day's tiles, at five minutes while the box keeps them, else by
    /// the hour; laid on the store the box answered from.
    private func tiles(_ day: PeriodDay) async throws -> HistoryGeometry.Frame {
        let res: Resolution = site.nowMs - day.startMs > Self.fiveMinuteReachMs ? .hour : .fiveMinutes
        let got = Gathered()
        let end = try await site.core.history(HistQuery(series: HistoryModel.series, res: res, fromMs: day.startMs, toMs: day.endMs, maxPoints: HistoryModel.maxPoints)) { chunk in
            got.tiles[chunk.tileId] = chunk
        }
        let plan = HistoryGeometry.plan(end.resActual, fromMs: day.startMs, toMs: day.endMs, maxPoints: HistoryModel.maxPoints)
        return HistoryGeometry.clip(HistoryGeometry.assemble(plan, names: HistoryModel.series, tiles: got.tiles), fromMs: day.startMs, toMs: day.endMs)
    }

    /// The tiles of one answer, as they arrive.
    @MainActor
    private final class Gathered {
        var tiles: [String: HistChunk] = [:]
    }
}
