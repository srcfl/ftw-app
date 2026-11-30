import Foundation
import FTWKit

/// The demo box's peak hours, as Core's `GET /api/energy/peaks` gives them:
/// a demand tariff on weekday hours 06–20, the three highest days of the
/// month and their mean. Over the demo's own record each day's peak is its
/// highest hour of grid import in that window, so the grid's day shows it
/// (Fredrik, 30 Nov 2026); before that record the daily ledger's weekdays
/// peak between 17 and 18, as a home cooking while the car charges does.
/// Before the demo home's FTW came in, a day counts and has no hour.
extension SimulatedBox {
    func peaksAnswer(query: [String: String], nowMs: Double) -> (Int, JSON) {
        guard readsMonths else { return (404, [:]) }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = house.timeZone
        let now = Date(timeIntervalSince1970: nowMs / 1000)
        let today = cal.startOfDay(for: now)
        let month = query["month"].flatMap(MonthKey.init) ?? MonthKey.of(nowMs, calendar: cal)
        guard let first = cal.date(from: DateComponents(year: month.year, month: month.month, day: 1)), first <= today else {
            return (400, ["error": "month cannot be in the future"])
        }
        let next = cal.date(byAdding: .month, value: 1, to: first) ?? first
        var days = [JSON]()
        var known = [(kw: Double, row: JSON)]()
        var day = first
        while day < next, day <= today {
            let key = house.localDay(day.timeIntervalSince1970 * 1000)
            let weekday = cal.component(.weekday, from: day)
            let counted = weekday != 1 && weekday != 7
            let offset = cal.dateComponents([.day], from: day, to: today).day ?? 0
            var row: JSON = ["day": .string(key), "counted": .bool(counted)]
            // The day's peak hour, once it is over: from the record where
            // it reaches, else 17–18, or today the last whole hour in the
            // tariff's window.
            let hour = offset == 0 ? min(18, cal.component(.hour, from: now)) - 1 : 17
            let recorded = recordedPeak(day, nowMs: nowMs, calendar: cal)
            if counted, offset <= recordedDays, hour >= 6,
               let start = recorded.map({ Date(timeIntervalSince1970: $0.startMs / 1000) }) ?? cal.date(bySettingHour: hour, minute: 0, second: 0, of: day) {
                let startMs = start.timeIntervalSince1970 * 1000
                let kw = recorded?.kw ?? ((5.2 + 1.6 * house.wobble(startMs, 11)) * 10).rounded() / 10
                row = ["day": .string(key), "counted": true, "peak_kw": .number(kw), "start_ms": .number(startMs),
                       "end_ms": .number(startMs + 3_600_000), "weight": 1]
                known.append((kw, row))
            }
            days.append(row)
            day = cal.date(byAdding: .day, value: 1, to: day) ?? next
        }
        let top = known.sorted { $0.kw > $1.kw }.prefix(3)
        var out: JSON = [
            "month": .string(month.description), "tz": .string(house.timeZone.identifier), "hours": "weekday_06_20",
            "days": .array(days), "tariff": ["top_n": 3, "price_per_kw": 4_400, "vat_percent": 25],
            "top": .array(top.map(\.row)), "complete": .bool(now >= next.addingTimeInterval(900)),
        ]
        if !top.isEmpty {
            out = out.setting("basis_kw", .number(((top.map(\.kw).reduce(0, +) / Double(top.count)) * 1000).rounded() / 1000))
        }
        return (200, out)
    }

    /// The day's highest hour of grid import over the demo's own record,
    /// among the tariff's hours 06–20 that are over: each hour the mean of
    /// its five-minute buckets, counted once half of it is recorded, as
    /// Core counts it. Nil for a day the record does not reach.
    func recordedPeak(_ day: Date, nowMs: Double, calendar cal: Calendar) -> (startMs: Double, kw: Double)? {
        guard nowMs - day.timeIntervalSince1970 * 1000 <= SimulatedHouse.pastMs else { return nil }
        var best: (startMs: Double, kw: Double)?
        for hour in 6..<20 {
            guard let start = cal.date(bySettingHour: hour, minute: 0, second: 0, of: day) else { continue }
            let s = start.timeIntervalSince1970 * 1000
            guard s + 3_600_000 <= nowMs else { break }
            let buckets = (0..<12).compactMap { house.bucket(s + Double($0) * SimulatedHouse.bucketMs, nowMs: nowMs) }
            guard buckets.count >= 6 else { continue }
            let kw = (buckets.map { max(0, $0.grid) }.reduce(0, +) / Double(buckets.count) / 1000 * 10).rounded() / 10
            if kw > (best?.kw ?? -1) { best = (s, kw) }
        }
        return best
    }
}
