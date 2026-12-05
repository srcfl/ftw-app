import Foundation

public struct PriceSlot: Equatable, Sendable, Identifiable, Codable {
    public var startMs: Double
    public var durationMs: Double
    /// Integer minor units per kWh. Money never crosses as a float.
    public var spotMinor: Double
    /// What the household pays, tariff and tax included, computed by the box.
    public var totalMinor: Double
    public var id: Double { startMs }

    public init(startMs: Double, durationMs: Double, spotMinor: Double, totalMinor: Double) {
        self.startMs = startMs
        self.durationMs = durationMs
        self.spotMinor = spotMinor
        self.totalMinor = totalMinor
    }
}

public struct Prices: Equatable, Sendable, Codable {
    public var zone: String
    public var currency: String
    public var slots: [PriceSlot]
    /// The answer does not cover the window asked for. Which of the three
    /// shapes it is has to be read off the slots.
    public var stale: Bool
    /// The VAT rate the box taxed `totalMinor` at, in permille: 250 is
    /// 25 %. Nil from a box that does not say, and in a record from before
    /// it was kept.
    public var vatPermille: Int?

    public init(zone: String, currency: String, slots: [PriceSlot], stale: Bool, vatPermille: Int? = nil) {
        self.zone = zone
        self.currency = currency
        self.slots = slots
        self.stale = stale
        self.vatPermille = vatPermille
    }
}

/// The box's stored prices as one row per day or per month, its answer to
/// `price.summary.get` (srcfl/ftw#2183). A row runs from local midnight to
/// local midnight in the box's own zone, so a day is 23, 24 or 25 hours.
/// Every row in the window is here, oldest first, with or without prices.
public struct PriceSummary: Equatable, Sendable, Codable {
    /// The mean and the single lowest and highest slot of one series over
    /// a row, in the minor units per kWh `price.get` uses.
    public struct Stats: Equatable, Sendable, Codable {
        /// Over the covered time: each slot counts by its length.
        public var meanMinor: Double
        public var minMinor: Double
        public var maxMinor: Double
        /// Where the lowest and the highest slot start. On a tie the
        /// earliest wins.
        public var minStartMs: Double
        public var maxStartMs: Double

        public init(meanMinor: Double, minMinor: Double, maxMinor: Double, minStartMs: Double, maxStartMs: Double) {
            self.meanMinor = meanMinor
            self.minMinor = minMinor
            self.maxMinor = maxMinor
            self.minStartMs = minStartMs
            self.maxStartMs = maxStartMs
        }

        /// Every price times `factor`: with VAT or without it.
        public func scaled(_ factor: Double) -> Stats {
            Stats(meanMinor: meanMinor * factor, minMinor: minMinor * factor, maxMinor: maxMinor * factor, minStartMs: minStartMs, maxStartMs: maxStartMs)
        }
    }

    public struct Row: Equatable, Sendable, Codable {
        public var startMs: Double
        public var endMs: Double
        /// How much of the row the box has prices for. Below the row's
        /// length it is partial; at 0 it has none and both series are nil.
        public var coveredMs: Double
        public var spot: Stats?
        public var total: Stats?

        public init(startMs: Double, endMs: Double, coveredMs: Double, spot: Stats?, total: Stats?) {
            self.startMs = startMs
            self.endMs = endMs
            self.coveredMs = coveredMs
            self.spot = spot
            self.total = total
        }

        public var spanMs: Double { endMs - startMs }
        /// Prices for part of the row only.
        public var isPartial: Bool { coveredMs > 0 && coveredMs < spanMs }
        public var isEmpty: Bool { coveredMs <= 0 || total == nil }
    }

    public var zone: String
    public var currency: String
    /// The zone the rows were cut in, as `hello_ok` names it.
    public var tz: String
    /// "day" or "month", from the registry's `price_summary_per`.
    public var per: String
    public var rows: [Row]

    public init(zone: String, currency: String, tz: String, per: String, rows: [Row]) {
        self.zone = zone
        self.currency = currency
        self.tz = tz
        self.per = per
        self.rows = rows
    }
}
