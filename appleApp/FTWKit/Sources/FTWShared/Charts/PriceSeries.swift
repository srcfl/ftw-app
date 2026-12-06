import Foundation

extension PriceChart {
    /// One point of a longer period: a day's mean in a week or a month, a
    /// month's in a year.
    public struct Point: Equatable, Sendable {
        /// Minor units per kWh; nil where the box has no prices for it.
        public var minor: Double?
        /// The box has prices for part of it only.
        public var partial: Bool
        /// "FRI 4 DEC", "NOV 2026": the day or month it is the mean of.
        public var name: String

        public init(minor: Double?, partial: Bool, name: String) {
            self.minor = minor
            self.partial = partial
            self.name = name
        }
    }

    /// A week, a month or a year of the box's price summary as one chart:
    /// a point per day or month on a uniform grid, standing on zero as
    /// every price does (Erik, 1 Nov 2026). A point the box holds part of
    /// is drawn fainter and says so under a finger; one it has nothing for
    /// is a gap, never a value. `meanMinor` is the whole period's mean, as
    /// the box weighs it; `caption` says what the curve shows.
    public static func series(_ points: [Point], meanMinor: Double?, ticks: [(Double, String)], caption: String, currency: String) -> PriceChart {
        let count = max(1, points.count)
        let grid = SlotGrid(firstMs: 0, stepMs: 1, count: count, fromMs: 0, toMs: Double(count))
        var minor = points.map(\.minor)
        if minor.isEmpty { minor = [nil] }
        let shown = minor.map { $0.map { PriceUnits.display($0, currency) } }
        let known = minor.compactMap { $0 }
        let lo = known.min() ?? 0, hi = known.max() ?? 0
        let third = (hi - lo) / 3
        let thirds: [Third?] = minor.map { v in
            guard let v else { return nil }
            guard hi > lo else { return .middle }
            return v < lo + third ? .cheap : v >= lo + 2 * third ? .dear : .middle
        }
        let scale = PriceScale(known, currency: currency)
        let drawn = PriceScale.drawn(known, currency: currency)
        let domain = YDomain(lower: drawn.lower, upper: drawn.upper)
        let perMinor = PriceUnits.unit(currency).scale
        let lines = drawn.ticks.map { Line(value: $0, label: scale.label($0 / perMinor)) }
        let unit = PriceUnits.unit(currency)
        func figure(_ m: Double) -> String { Words.decimal(PriceStrip.text(abs(m), currency)) }

        // Under a finger a point says it is a mean: "FRI 4 DEC · AVG".
        var figures: [String] = [], tags: [String] = [], doing: [String] = [], names: [String] = [], when: [String] = []
        var landmarks: Set<Int> = [0, count - 1]
        for i in 0..<count {
            let p = points.indices.contains(i) ? points[i] : Point(minor: nil, partial: false, name: "")
            names.append(p.name)
            when.append(p.name.isEmpty ? "" : p.name + " · " + averageWord)
            guard let m = p.minor else {
                figures.append("—")
                tags.append(p.name + "  —")
                doing.append(PriceWord.noPrices.text)
                continue
            }
            let f = figure(m)
            figures.append(f)
            tags.append(p.name + "  " + f + " " + unit.label)
            var parts: [String] = []
            if p.partial { parts.append(PriceWord.partly.text) }
            if m < 0 { parts.append(PriceWord.paid.text) }
            doing.append(parts.joined(separator: " · "))
        }
        if hi > lo {
            if let i = minor.firstIndex(where: { $0 == hi }) { landmarks.insert(i) }
            if let i = minor.firstIndex(where: { $0 == lo }) { landmarks.insert(i) }
        }
        var sums = [0.0], counts = [0]
        for m in minor {
            sums.append(sums[sums.count - 1] + (m ?? 0))
            counts.append(counts[counts.count - 1] + (m == nil ? 0 : 1))
        }
        return PriceChart(
            grid: grid,
            minor: minor,
            shown: shown,
            thirds: thirds,
            planned: Array(repeating: nil, count: count),
            high: nil,
            low: nil,
            domain: domain,
            lines: lines,
            midnights: [],
            meanShown: meanMinor.map { PriceUnits.display($0, currency) },
            meanText: meanMinor.map(figure) ?? "",
            cheapest: nil,
            cheapestText: caption,
            nowMs: -1,
            nowIndex: nil,
            pending: nil,
            pendingText: "",
            hours: ticks.map { Tick(ms: $0.0, label: $0.1) },
            unit: unit.perKwh,
            when: when,
            figure: figures,
            tag: tags,
            doing: doing,
            planLine: "",
            planParts: [],
            currency: currency,
            edges: names + [names.last ?? ""],
            sums: sums,
            counts: counts,
            landmarks: landmarks,
            partial: (0..<count).map { points.indices.contains($0) && points[$0].partial },
            pointNames: names
        )
    }
}
