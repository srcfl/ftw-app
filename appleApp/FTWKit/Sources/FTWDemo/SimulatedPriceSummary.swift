import Foundation
import FTWKit

/// The demo box's `price.summary.get`, as Core answers it from
/// srcfl/ftw#2183: one row per day or month on the household's clock, from
/// the same made-up quarters `price.get` serves, each figure rounded once.
/// The box keeps prices from the day it came in, `recordedDays` ago, and
/// one day lost six hours of them, so a row can be whole, partial or empty.
extension SimulatedBox {
    /// Days back from today that lost prices from 10:00 to 16:00: a fetch
    /// that failed.
    static let dayWithoutPrices = 9

    struct SummaryRefusal: Error {
        let code: String
        let args: [(String, CBOR)]
    }

    /// The answer's body, or the box's refusal. A window that needs more
    /// rows than the registry allows is refused before anything is read,
    /// as is an unknown `per` or a window that ends before it starts.
    func priceSummary(from: Double, to: Double, per: String) -> Result<CBOR, SummaryRefusal> {
        guard let maxRows = Contract.pricePerMaxRows[per] else {
            return .failure(SummaryRefusal(code: "E_UNKNOWN_OP", args: [("field", .text("per"))]))
        }
        guard to > from else {
            return .failure(SummaryRefusal(code: "E_UNKNOWN_OP", args: [("field", .text("toMs"))]))
        }
        guard let rows = summaryRows(from: from, to: to, per: per, most: maxRows) else {
            return .failure(SummaryRefusal(code: "E_RANGE_TOO_LARGE", args: [("per", .text(per)), ("maxRows", .int(maxRows))]))
        }
        return .success(.map([
            ("zone", .text("SE3")), ("currency", .text("SEK")), ("tz", .text(house.timeZone.identifier)),
            ("per", .text(per)), ("rows", .array(rows.map { summaryRow(start: $0.0, end: $0.1) })),
        ]))
    }

    /// The rows the window widens to, the first holding `from` and the last
    /// `to - 1`; nil when there are more than `most`.
    private func summaryRows(from: Double, to: Double, per: String, most: Int) -> [(Double, Double)]? {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = house.timeZone
        let unit: Calendar.Component = per == Contract.pricePerMonth ? .month : .day
        let first = Date(timeIntervalSince1970: from / 1000)
        var start = unit == .month
            ? cal.date(from: cal.dateComponents([.year, .month], from: first)) ?? first
            : cal.startOfDay(for: first)
        var rows = [(Double, Double)]()
        while start.timeIntervalSince1970 * 1000 < to {
            guard rows.count < most else { return nil }
            let next = cal.date(byAdding: unit, value: 1, to: start) ?? start.addingTimeInterval(86_400)
            rows.append((start.timeIntervalSince1970 * 1000, next.timeIntervalSince1970 * 1000))
            start = next
        }
        return rows
    }

    /// Whether the box holds the quarter that starts at `t`: from the day
    /// it came in, as far as the market has published, less the hours one
    /// fetch lost.
    func holdsPrice(at t: Double) -> Bool {
        let now = scheduler.nowMs
        let midnight = now - house.hourOfDay(now) * 3_600_000
        let published = midnight + (house.hourOfDay(now) >= publishHour ? 48 : 24) * 3_600_000
        let recordStart = midnight - Double(recordedDays) * 86_400_000
        guard t >= recordStart, t < published else { return false }
        let lostDay = midnight - Double(Self.dayWithoutPrices) * 86_400_000
        return !(t >= lostDay + 10 * 3_600_000 && t < lostDay + 16 * 3_600_000)
    }

    private func summaryRow(start: Double, end: Double) -> CBOR {
        let slotMs: Double = 900_000
        var covered = 0.0
        var spot = Fold(), total = Fold()
        var t = (start / slotMs).rounded(.up) * slotMs
        while t < end {
            if holdsPrice(at: t) {
                let price = house.priceAt(t)
                covered += slotMs
                total.add(price, at: t, ms: slotMs)
                spot.add((price * 0.6).rounded(), at: t, ms: slotMs)
            }
            t += slotMs
        }
        var row: [(String, CBOR)] = [("startMs", .int(Int(start))), ("endMs", .int(Int(end))), ("coveredMs", .int(Int(covered)))]
        if covered > 0 {
            row += [("spot", spot.cbor), ("total", total.cbor)]
        }
        return .map(row)
    }

    /// The time-weighted mean and the lowest and highest slot, the earliest
    /// on a tie.
    private struct Fold {
        var sum = 0.0, ms = 0.0
        var lo = Double.infinity, hi = -Double.infinity
        var loAt = 0.0, hiAt = 0.0

        mutating func add(_ v: Double, at t: Double, ms slot: Double) {
            sum += v * slot
            ms += slot
            if v < lo { lo = v; loAt = t }
            if v > hi { hi = v; hiAt = t }
        }

        var cbor: CBOR {
            .map([
                ("meanMinor", .int(Int((sum / ms).rounded()))), ("minMinor", .int(Int(lo))), ("maxMinor", .int(Int(hi))),
                ("minStartMs", .int(Int(loAt))), ("maxStartMs", .int(Int(hiAt))),
            ])
        }
    }
}
