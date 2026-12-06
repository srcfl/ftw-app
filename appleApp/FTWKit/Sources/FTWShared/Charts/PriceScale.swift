import Foundation

/// A price axis that stands on zero, as elklocka.se draws one: every bar
/// starts at 0 and the top is a round figure just over the dearest price,
/// so 440 against 550 öre looks a fifth dearer, not five times. Erik read
/// the old strip, which put the window's cheapest at the floor, as "five
/// times dearer tonight" (1 Nov 2026). A price below zero hangs under the
/// zero line, on a round figure of its own.
///
/// Now's strip, the plan's price chart, the watch and the widgets all
/// scale their bars with this, so the same price always has the same
/// height on one screen.
public struct PriceScale: Equatable, Sendable {
    /// The round price the top of the plot stands for, in minor units.
    public let top: Double
    /// Zero, or a round price under it when the window holds one below zero.
    public let bottom: Double
    /// The prices the grid lines mark: half the top and the top.
    public let lines: [Double]
    public let currency: String

    /// The scale for `values`, in minor units per kWh. With nothing priced
    /// it still has a top, so a strip keeps its shape. The currency names
    /// the figures; the round top is the same in any unit a power of ten
    /// apart.
    public init(_ values: [Double], currency: String = "") {
        let finite = values.filter(\.isFinite)
        let unit = PriceUnits.unit(currency).scale
        // Round in the unit drawn (öre, cent, Kč), then back to minor.
        let hi = max(finite.max() ?? 0, 0) * unit
        let lo = min(finite.min() ?? 0, 0) * unit
        let top = Self.round(max(hi, unit)) / unit
        self.top = top
        bottom = lo < 0 ? -Self.round(-lo) / unit : 0
        lines = [top / 2, top]
        self.currency = currency
    }

    /// Three to five round prices from zero to the top, for a chart with
    /// room for a y axis: 25, 50, 75, 100 under a top of 100; 50, 100, 150
    /// under 150. Steps of 1, 2, 2.5 or 5 times a power of ten in the unit
    /// drawn, four when they can be (xorath, 11 Nov 2026: the price view
    /// had no axis to read a price off).
    public var ticks: [Double] {
        let unit = PriceUnits.unit(currency).scale
        let t = top * unit
        guard t > 0, t.isFinite else { return [] }
        let decade = pow(10, floor(log10(t)))
        var best: Double?
        for k in [-2.0, -1, 0] {
            for m in [1.0, 2, 2.5, 5] {
                let step = m * decade * pow(10, k)
                let n = t / step
                guard abs(n - n.rounded()) < 1e-6, (3...5).contains(Int(n.rounded())) else { continue }
                if let b = best, abs(t / b - 4) <= abs(n - 4) { continue }
                best = step
            }
        }
        let step = best ?? t / 2
        return stride(from: step, through: t * (1 + 1e-9), by: step).map { $0 / unit }
    }

    /// Where `minor` sits: 0 at the bottom, 1 at the top.
    public func fraction(_ minor: Double) -> Double {
        guard top > bottom else { return 0 }
        return min(1, max(0, (minor - bottom) / (top - bottom)))
    }

    /// Where zero sits: 0 unless a price falls below it.
    public var zero: Double { fraction(0) }

    /// The block-glyph step, 1 to 8 (▁ to █), from zero to the top. Zero
    /// and anything under it is the lowest step.
    public func step(_ minor: Double) -> Int {
        guard top > 0, minor.isFinite else { return 1 }
        return max(1, min(8, Int((max(0, minor) / top * 8 - 1e-9).rounded(.up))))
    }

    /// A grid line's label in the unit drawn, with no trailing zero:
    /// "300", "2,5".
    public func label(_ minor: Double) -> String {
        let shown = PriceUnits.display(minor, currency)
        let decimals = (0...2).first { abs(shown * pow(10, Double($0)) - (shown * pow(10, Double($0))).rounded()) < 1e-6 } ?? 2
        return Words.decimal(PowerFormat.fixed(shown, decimals))
    }

    /// The first of 1, 1.5, 2, 2.5, 3, 4, 5, 6 or 8 times a power of ten at
    /// or over `v`: 556 gives 600, 182 gives 200, 142 gives 150.
    static func round(_ v: Double) -> Double {
        guard v.isFinite, v > 0 else { return 1 }
        let decade = pow(10, floor(log10(v)))
        for m in [1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10] where m * decade >= v * (1 - 1e-9) {
            return m * decade
        }
        return 10 * decade
    }
}

extension PriceScale {
    /// The scale of the price view's charts as HannesB's drawing has it
    /// (5 Dec 2026), in the unit drawn: the foot 50 below the cheapest price
    /// (never under zero while no price is), the top the dearest plus
    /// 25 or 14 % of the span from the foot, whichever is more, and grid lines at the
    /// first of 10, 25, 50, 100, 200, 500, 1 000 or 2 000 that gives no more
    /// than four and a half of them. Now's strip, the lanes, the dial, the
    /// widgets and the watch keep `PriceScale`, which stands on zero.
    public static func drawn(_ known: [Double], currency: String) -> (lower: Double, upper: Double, ticks: [Double]) {
        let shown = known.map { PriceUnits.display($0, currency) }.filter(\.isFinite)
        guard let lo = shown.min(), let hi = shown.max() else {
            let zero = PriceScale([], currency: currency)
            return (PriceUnits.display(zero.bottom, currency), PriceUnits.display(zero.top, currency), zero.ticks.map { PriceUnits.display($0, currency) })
        }
        let bottom = lo >= 0 ? max(0, lo - 50) : lo - 50
        let top = hi + max(25, 0.14 * (hi - bottom))
        let step = [10.0, 25, 50, 100, 200, 500, 1_000, 2_000].first { (top - bottom) / $0 <= 4.5 } ?? 2_000
        var ticks = [Double]()
        var v = (bottom / step).rounded(.up) * step
        while v <= top + 1e-9 {
            ticks.append(v)
            v += step
        }
        return (bottom, top, ticks)
    }
}
