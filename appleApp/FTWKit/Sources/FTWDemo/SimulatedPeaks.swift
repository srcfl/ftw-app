import Foundation
import FTWKit

/// The demo box's peak hours, as Core's `GET /api/energy/peaks` gives them:
/// a demand tariff on weekday hours 06–20, the three highest days of the
/// month and their mean. Each recorded weekday peaks between 17 and 18,
/// as a home cooking while the car charges does. Before the demo home's FTW
/// came in, a day counts and has no hour.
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
            // The day's peak hour, once it is over: 17–18, or today the
            // last whole hour in the tariff's window.
            let hour = offset == 0 ? min(18, cal.component(.hour, from: now)) - 1 : 17
            if counted, offset <= Self.recordedDays, hour >= 6,
               let start = cal.date(bySettingHour: hour, minute: 0, second: 0, of: day) {
                let startMs = start.timeIntervalSince1970 * 1000
                let kw = ((5.2 + 1.6 * house.wobble(startMs, 11)) * 10).rounded() / 10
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
}
