import Foundation
import FTWKit

/// The demo box's days, as Core's `GET /api/energy/daily` gives them:
/// `?days=N` ending today, or `?month=YYYY-MM` for a calendar month, each
/// day from its own midnight on the household's clock. The demo home's FTW
/// came in `recordedDays` ago: before that the box holds nothing. One day
/// has gaps and one lacks the sun, so History has both to say.
extension SimulatedBox {
    static let recordedDays = 75
    /// Days back from today with something to say.
    static let dayWithGaps = 9
    static let dayWithoutSun = 23

    func dailyEnergy(query: [String: String], nowMs: Double) -> (Int, JSON) {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = house.timeZone
        let today = cal.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        var first: Date
        var count: Int
        if readsMonths, let raw = query["month"] {
            guard let m = MonthKey(raw), let start = cal.date(from: DateComponents(year: m.year, month: m.month, day: 1)) else {
                return (400, ["error": "month must be YYYY-MM"])
            }
            guard start <= today else { return (400, ["error": "month cannot be in the future"]) }
            first = start
            count = m == MonthKey.of(nowMs, calendar: cal) ? cal.component(.day, from: today) : cal.range(of: .day, in: .month, for: start)?.count ?? 30
        } else {
            count = max(1, min(90, Int(query["days"] ?? "7") ?? 7))
            first = cal.date(byAdding: .day, value: -(count - 1), to: today) ?? today
        }
        var rows = [JSON]()
        var start = first
        for _ in 0..<count {
            let next = cal.startOfDay(for: cal.date(byAdding: .day, value: 1, to: start) ?? start)
            let startMs = start.timeIntervalSince1970 * 1000
            let period = min(nowMs, next.timeIntervalSince1970 * 1000) - startMs
            let offset = cal.dateComponents([.day], from: start, to: today).day ?? 0
            rows.append(dayRow(day: house.localDay(startMs), offset: offset, periodMs: period, nowMs: nowMs))
            start = next
        }
        return (200, ["days": .array(rows), "tz": .string(house.timeZone.identifier)])
    }

    private func dayRow(day: String, offset: Int, periodMs: Double, nowMs: Double) -> JSON {
        guard offset <= Self.recordedDays else {
            return [
                "day": .string(day), "coverage_ms": 0, "period_ms": .number(periodMs), "history_quality": "incomplete",
                "load_wh": .null, "pv_wh": .null, "import_wh": .null, "export_wh": .null, "bat_charged_wh": .null, "bat_discharged_wh": .null,
            ]
        }
        let l = house.ledger(dayOffset: offset, nowMs: nowMs)
        let sunless = offset == Self.dayWithoutSun
        return [
            "day": .string(day),
            "coverage_ms": .number(offset == Self.dayWithGaps ? (periodMs * 0.7).rounded() : periodMs),
            "period_ms": .number(periodMs),
            "history_quality": .string(sunless ? "incomplete" : "complete"),
            "load_wh": .number(l.load), "pv_wh": sunless ? .null : .number(l.pv), "import_wh": .number(l.imp),
            "export_wh": .number(l.exp), "bat_charged_wh": .number(l.charged), "bat_discharged_wh": .number(l.discharged),
        ]
    }

    /// Core's bucket: "1h", "24h", "1440m".
    static func bucketMs(_ raw: String?) -> Double {
        guard let raw, let n = Double(raw.dropLast()), n > 0 else { return 3_600_000 }
        switch raw.last {
        case "m": return n * 60_000
        case "h": return n * 3_600_000
        case "d": return n * 86_400_000
        default: return 3_600_000
        }
    }
}
