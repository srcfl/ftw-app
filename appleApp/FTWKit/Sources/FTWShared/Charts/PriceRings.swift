import Foundation

/// A period's price in three figures: the mean over the time it has prices,
/// and its lowest and highest single slot (HannesB's design, Fredrik
/// 5 Dec 2026). From the slots the phone holds, or from the rows of the
/// box's `price.summary`, in the price this phone chose to show.
public struct PriceStats: Equatable, Sendable {
    /// Minor units per kWh.
    public var meanMinor: Double
    public var minMinor: Double
    public var maxMinor: Double
    /// How much of the period the figures stand on.
    public var coveredMs: Double

    public init(meanMinor: Double, minMinor: Double, maxMinor: Double, coveredMs: Double) {
        self.meanMinor = meanMinor
        self.minMinor = minMinor
        self.maxMinor = maxMinor
        self.coveredMs = coveredMs
    }

    /// The slots that start inside the window, each weighed by its length,
    /// as the box weighs them: an hour counts four quarters. Nil with none.
    /// The slots carry the shown price in `totalMinor` (`PriceShown.apply`).
    public static func of(_ slots: [PriceSlot], fromMs: Double, toMs: Double) -> PriceStats? {
        var sum = 0.0, ms = 0.0
        var lo = Double.infinity, hi = -Double.infinity
        for s in slots where s.startMs >= fromMs && s.startMs < toMs && s.durationMs > 0 && s.totalMinor.isFinite {
            sum += s.totalMinor * s.durationMs
            ms += s.durationMs
            lo = min(lo, s.totalMinor)
            hi = max(hi, s.totalMinor)
        }
        guard ms > 0 else { return nil }
        return PriceStats(meanMinor: sum / ms, minMinor: lo, maxMinor: hi, coveredMs: ms)
    }

    /// The box's rows as one period: each mean weighed by the time it
    /// covers, the lowest of the lows and the highest of the highs. Rows
    /// with no prices add nothing. Nil when none has any.
    public static func of(_ rows: [PriceSummary.Row], shown: PriceShown, vatPermille: Int?) -> PriceStats? {
        var sum = 0.0, ms = 0.0
        var lo = Double.infinity, hi = -Double.infinity
        for row in rows {
            guard let s = shown.stats(row, vatPermille: vatPermille), row.coveredMs > 0 else { continue }
            sum += s.meanMinor * row.coveredMs
            ms += row.coveredMs
            lo = min(lo, s.minMinor)
            hi = max(hi, s.maxMinor)
        }
        guard ms > 0 else { return nil }
        return PriceStats(meanMinor: sum / ms, minMinor: lo, maxMinor: hi, coveredMs: ms)
    }
}

extension PriceShown {
    /// One row's figures in the price this phone shows, at the rate the
    /// box taxed at, as `minor` does for a slot. Nil for a row with no
    /// prices.
    public func stats(_ row: PriceSummary.Row, vatPermille: Int?) -> PriceSummary.Stats? {
        guard !row.isEmpty else { return nil }
        let rate = 1 + Double(vatPermille ?? 0) / 1000
        switch kind(vatPermille: vatPermille) {
        case .totalWithVAT: return row.total
        case .totalWithoutVAT: return row.total?.scaled(1 / rate)
        case .spotWithVAT: return row.spot?.scaled(rate)
        case .spotWithoutVAT: return row.spot
        }
    }
}

/// One ring under the price chart: this period's figure against the same
/// figure for an equally long period before it (HannesB's design, Fredrik
/// 5 Dec 2026). The ring fills as far as this is of that, so half the
/// price is half a ring; a dearer price fills the ring and lays what it is
/// over on top in the warm colour, up to a second whole turn. A period
/// before that was zero or below zero gives no share: the ring stays empty
/// and the change is told in money.
public struct PriceRing: Equatable, Sendable {
    public enum Kind: Equatable, Sendable {
        case mean, lowest, highest
    }

    public var kind: Kind
    /// Minor units per kWh, this period and the one before.
    public var value: Double
    public var before: Double?
    /// How much of the ring this period fills, 0 to 1.
    public var fill: Double
    /// How far past the whole ring a dearer period runs, 0 to 1.
    public var over: Double
    /// "AVG", "LOWEST", "HIGHEST"
    public var name: String
    /// "412", in whole units where the price is 100 or more.
    public var figure: String
    /// "−15 %", "+3 %", "±0 %", or "+12 öre" when the period before gives
    /// no share; empty without a period before.
    public var change: String
    /// "was 412"; empty without a period before.
    public var was: String

    public static func make(_ kind: Kind, value: Double, before: Double?, currency: String) -> PriceRing {
        let ok = before.map { $0 > 0 && value >= 0 } ?? false
        let share = ok ? value / (before ?? 1) : 0
        let unit = PriceUnits.unit(currency).label
        var change = ""
        if let before {
            if ok {
                let pct = Int(((share - 1) * 100).rounded())
                change = pct == 0 ? PriceWord.noChange.text : (pct > 0 ? "+" : "−") + "\(abs(pct)) %"
            } else {
                let delta = value - before
                change = (delta > 0 ? "+" : delta < 0 ? "−" : "±") + money(abs(delta), currency, signed: false) + " " + unit
            }
        }
        return PriceRing(
            kind: kind, value: value, before: before,
            fill: max(0, min(1, share)), over: max(0, min(1, share - 1)),
            name: Self.name(kind),
            figure: money(value, currency),
            change: change,
            was: before.map { PriceWord.was.format(money($0, currency)) } ?? ""
        )
    }

    /// "412", "51,9" or "−4,0": the chart's figure, with a true minus for
    /// a price below zero, as the grid's money has it.
    public static func money(_ minor: Double, _ currency: String, signed: Bool = true) -> String {
        let body = Words.decimal(PriceStrip.text(abs(minor), currency))
        return (signed && minor < 0 && body.contains(where: { $0 != "0" && $0.isNumber }) ? "−" : "") + body
    }

    public static func name(_ kind: Kind) -> String {
        switch kind {
        case .mean: return PriceWord.average.text
        case .lowest: return PriceWord.lowest.text
        case .highest: return PriceWord.highest.text
        }
    }

    /// The three rings for a period against the one before it. Nil
    /// without this period's prices.
    public static func three(_ now: PriceStats?, before: PriceStats?, currency: String) -> [PriceRing]? {
        guard let now else { return nil }
        return [
            make(.mean, value: now.meanMinor, before: before?.meanMinor, currency: currency),
            make(.lowest, value: now.minMinor, before: before?.minMinor, currency: currency),
            make(.highest, value: now.maxMinor, before: before?.maxMinor, currency: currency),
        ]
    }
}
