import Foundation
import FTWShared
import Observation

/// A day before today under History's Day (HannesB, 29 Nov 2026): the box's
/// tiles for it and what the car took, hour by hour. The box keeps five
/// minutes for thirty days and hours for two years, so a day older than four
/// weeks is drawn by the hour.
///
/// A day that is over never changes: one asked for once it closed is held
/// and never asked for again, and the last two weeks of days stay, so
/// stepping back and on asks nothing twice. They are kept on this phone as
/// the box's tiles (`pastdays-<site>`), so the next launch draws them at
/// once (Fredrik, 30 Nov 2026: History should never wait).
/// A node's own History view asks for its day here too, beside the tab's.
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
    /// What the last ask could not do, by the day it was for.
    public private(set) var failures: [String: String] = [:]

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private var ask: LiveAsk?
    @ObservationIgnored private var active = 0
    /// The day each node view shows, by viewer.
    @ObservationIgnored private var watched: [UUID: PeriodDay] = [:]
    /// Each day held closed as the box's tiles, for `pastdays-<site>`.
    @ObservationIgnored private var kept: [String: File.Day] = [:]

    struct File: Codable, Equatable {
        static let version = 1
        var version = File.version
        var days: [String: Day]

        struct Day: Codable, Equatable {
            var startMs: Double
            var endMs: Double
            var res: String
            var tiles: [TileFile.Tile]
            /// The car's hours as start, length and Wh; nil without a charger.
            var car: [[Double]]?
            var atMs: Double
        }
    }

    public init(site: SiteModel) {
        self.site = site
        if let file = site.keptFile(File.self, "pastdays"), file.version == File.version {
            for (key, d) in file.days {
                guard let res = Resolution(rawValue: d.res) else { continue }
                let frame = Self.frame(res: res, tiles: d.tiles.map(\.chunk), fromMs: d.startMs, toMs: d.endMs)
                let car = d.car?.compactMap { h in h.count == 3 ? CarEnergyModel.Hour(startMs: h[0], lenMs: h[1], wh: h[2]) : nil }
                held[key] = Day(frame: frame, car: car, atMs: d.atMs)
                kept[key] = d
            }
        }
        site.keepFile("pastdays") { [weak self] () -> File? in
            guard let self, !self.kept.isEmpty else { return nil }
            return File(days: self.kept)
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

    /// A node's own view shows `day`, a day before today; nil when it no
    /// longer looks.
    public func watch(_ day: PeriodDay?, as viewer: UUID) {
        guard watched[viewer] != day else { return }
        watched[viewer] = day
        ask?.evaluate()
    }

    /// The day shown, as held.
    public var shown: Day? { day.flatMap { held[$0.key] } }

    /// What happens now for the day shown, while it lacks something.
    public var problem: String? { day.flatMap { problem(on: $0) } }

    public func problem(on day: PeriodDay) -> String? { failures[day.key] }

    /// One node's samples for the day shown, with a hole where the box
    /// recorded nothing.
    public func samples(_ node: EnergyNode) -> [HistorySample] {
        day.map { samples(node, on: $0) } ?? []
    }

    public func samples(_ node: EnergyNode, on day: PeriodDay) -> [HistorySample] {
        guard let d = held[day.key] else { return [] }
        return HistoryModel.samples(d.frame, node: node, fromMs: day.startMs, untilMs: day.endMs)
    }

    /// The day's energy for one node; nil until the box has answered.
    public func energy(_ node: EnergyNode) -> EnergyToday? {
        day.flatMap { energy(node, on: $0) }
    }

    public func energy(_ node: EnergyNode, on day: PeriodDay) -> EnergyToday? {
        guard held[day.key] != nil else { return nil }
        let samples = samples(node, on: day)
        guard !samples.isEmpty else { return nil }
        return EnergyToday.sum(samples, fromMs: day.startMs)
    }

    /// What the car took that day, in Wh; nil until the box has answered.
    public func carWh() -> Double? {
        day.flatMap { carWh(on: $0) }
    }

    public func carWh(on day: PeriodDay) -> Double? {
        guard let hours = held[day.key]?.car else { return nil }
        return Self.wh(hours, in: day)
    }

    nonisolated static func wh(_ hours: [CarEnergyModel.Hour], in day: PeriodDay) -> Double {
        hours.reduce(0) { sum, h in
            let covered = max(0, min(h.startMs + h.lenMs, day.endMs) - max(h.startMs, day.startMs))
            return sum + h.wh * min(1, covered / max(1, h.lenMs))
        }
    }

    // MARK: Asking

    /// The days someone looks at: the tab's while it shows a day before
    /// today, and each node view's.
    private func looked() -> [PeriodDay] {
        var out = [PeriodDay]()
        if active > 0, let day { out.append(day) }
        for d in watched.values.sorted(by: { $0.key < $1.key }) where !out.contains(d) { out.append(d) }
        return out
    }

    /// The day is held as the box's last word on it, with the car if asked.
    private func settled(_ day: PeriodDay) -> Bool {
        guard let d = held[day.key] else { return false }
        return d.atMs >= day.endMs + PeriodEnergyModel.closeMarginMs && (!withCar || d.car != nil)
    }

    /// Each day and whether the car is asked for; while the box may still
    /// change a day, the quarter hour too.
    private func wanted() -> String? {
        guard site.documentVisible, site.heardFromBox else { return nil }
        let names = looked().compactMap { day -> String? in
            guard !settled(day) else { return nil }
            let closed = site.nowMs >= day.endMs + PeriodEnergyModel.closeMarginMs
            return "past day \(day.key)" + (closed ? "" : " \(Int(site.nowMs / 900_000))")
        }
        return names.isEmpty ? nil : names.joined(separator: " · ") + " \(withCar)"
    }

    func load() async throws {
        let days = looked().filter { !settled($0) }
        guard !days.isEmpty else { return }
        loading = true
        defer { loading = false }
        var first: Error?
        for day in days {
            do {
                try await load(day)
            } catch {
                first = first ?? error
            }
        }
        if let first { throw first }
    }

    private func load(_ day: PeriodDay) async throws {
        do {
            let (frame, res, chunks) = try await tiles(day)
            var car: [CarEnergyModel.Hour]?
            if withCar, site.hasPassthrough {
                let wire = try await site.callBox(.get, "/api/energy/history", query: [
                    "since": String(Int64(day.startMs)), "until": String(Int64(min(day.endMs, site.nowMs.rounded(.down)))), "bucket": "1h", "scope": "system",
                ])
                car = CarEnergyModel.hours(wire?["points"]?.array ?? [])
            }
            held[day.key] = Day(frame: frame, car: car, atMs: site.nowMs)
            if settled(day) {
                kept[day.key] = File.Day(startMs: day.startMs, endMs: day.endMs, res: res.rawValue, tiles: chunks.map(TileFile.Tile.init),
                                         car: car?.map { [$0.startMs, $0.lenMs, $0.wh] }, atMs: site.nowMs)
            }
            failures[day.key] = nil
            if held.count > Self.keptDays {
                let keep = Set(held.keys.sorted(by: >).prefix(Self.keptDays)).union(looked().map(\.key))
                held = held.filter { keep.contains($0.key) }
                kept = kept.filter { keep.contains($0.key) }
            }
        } catch {
            failures[day.key] = (error as? HelpfulError)?.help ?? HistoryModel.failure(error, hadSome: false)
            throw error
        }
    }

    /// The day's tiles, at five minutes while the box keeps them, else by
    /// the hour; laid on the store the box answered from.
    private func tiles(_ day: PeriodDay) async throws -> (HistoryGeometry.Frame, Resolution, [HistChunk]) {
        let res: Resolution = site.nowMs - day.startMs > Self.fiveMinuteReachMs ? .hour : .fiveMinutes
        let got = Gathered()
        let end = try await site.core.history(HistQuery(series: HistoryModel.series, res: res, fromMs: day.startMs, toMs: day.endMs, maxPoints: HistoryModel.maxPoints)) { chunk in
            got.tiles[chunk.tileId] = chunk
        }
        let chunks = got.tiles.values.sorted { $0.startMs < $1.startMs }
        return (Self.frame(res: end.resActual, tiles: chunks, fromMs: day.startMs, toMs: day.endMs), end.resActual, chunks)
    }

    /// A day's tiles laid on the store they came from.
    nonisolated static func frame(res: Resolution, tiles: [HistChunk], fromMs: Double, toMs: Double) -> HistoryGeometry.Frame {
        let plan = HistoryGeometry.plan(res, fromMs: fromMs, toMs: toMs, maxPoints: HistoryModel.maxPoints)
        let byId = Dictionary(tiles.map { ($0.tileId, $0) }, uniquingKeysWith: { $1 })
        return HistoryGeometry.clip(HistoryGeometry.assemble(plan, names: HistoryModel.series, tiles: byId), fromMs: fromMs, toMs: toMs)
    }

    /// The tiles of one answer, as they arrive.
    @MainActor
    private final class Gathered {
        var tiles: [String: HistChunk] = [:]
    }
}
