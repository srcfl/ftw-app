import Foundation
import FTWKit

/// The demo's day over the grid, from the same five-minute buckets its
/// history serves, so the grid widget's totals and its chart add up as they
/// do on a real box. Priced the way Core prices it: each quarter hour's
/// import at that quarter's price, less its export at the spot price.
extension SimulatedHouse {
    struct GridDay: Equatable {
        var importWh = 0.0
        var exportWh = 0.0
        var importCostOre = 0.0
        var exportRevenueOre = 0.0
        /// From local midnight to now.
        var expectedMs = 0.0
    }

    /// The spot price the demo pays for export: the share of the total
    /// price the plan's spot column carries (`mpcActions`).
    static let spotShare = 0.6

    /// Local midnight before `ms`, on the house's clock.
    func midnight(_ ms: Double) -> Double {
        ms - hourOfDay(ms) * 3_600_000
    }

    /// Today so far, bucket by bucket. A bucket still filling holds its
    /// energy so far, as the box's ledger does.
    func gridDay(nowMs: Double) -> GridDay {
        let from = midnight(nowMs)
        var day = GridDay(expectedMs: nowMs - from)
        var t = from
        while t < nowMs {
            if let b = bucket(t, nowMs: nowMs) {
                let kwh = b.grid * Self.bucketMs / 3_600_000 / 1000
                let quarter = (t / 900_000).rounded(.down) * 900_000
                let price = priceAt(quarter + 450_000)
                if kwh > 0 {
                    day.importWh += kwh * 1000
                    day.importCostOre += kwh * price
                } else {
                    day.exportWh -= kwh * 1000
                    day.exportRevenueOre -= kwh * price * Self.spotShare
                }
            }
            t += Self.bucketMs
        }
        return day
    }
}

extension SimulatedBox {
    /// One day of `GET /api/savings/daily`, in Core's fields. Today comes
    /// from the buckets; earlier days from the made-up ledger, priced at a
    /// flat day's average. The saving holds its share of the day so far,
    /// and the no-solar, no-battery cost is what was paid plus what was
    /// saved, as the box's own figures add up. The bill it compares covers
    /// only the time the box knew the home's use, as Core counts it since
    /// srcfl/ftw#2144, and the forecast comes only with 95 % of the day
    /// priced. The self-consumption baseline is there because a real box
    /// sends it; the app never reads it.
    func savingsRow(dayOffset: Int, nowMs: Double) -> JSON {
        let day = house.localDay(nowMs - Double(dayOffset) * 86_400_000)
        var g: SimulatedHouse.GridDay
        if dayOffset == 0 {
            g = house.gridDay(nowMs: nowMs)
        } else {
            let l = house.ledger(dayOffset: dayOffset, nowMs: nowMs)
            g = SimulatedHouse.GridDay(importWh: l.imp, exportWh: l.exp, importCostOre: l.imp / 1000 * 95, exportRevenueOre: l.exp / 1000 * 95 * SimulatedHouse.spotShare, expectedMs: 86_400_000)
        }
        let l = house.ledger(dayOffset: dayOffset, nowMs: nowMs)
        let expected = g.expectedMs.rounded()
        let actual = (g.importCostOre - g.exportRevenueOre).rounded()
        let known = min(1, max(0, homeKnownShare))
        let priced = min(pricedShare, known)
        let compared = (actual * known).rounded()
        let whole = 1_400 + 900 * house.wobble(Double(dayOffset) * 1e6, 5)
        let saved = (whole * min(1, g.expectedMs / 86_400_000)).rounded()
        // Today while it runs: the plan's part to midnight and the energy
        // the battery carries over it, at the demo's mean price.
        let forecast: JSON = dayOffset == 0 && forecastsToday && priced >= Savings.wholeCoverage ? {
            let plan = (whole - saved).rounded()
            let storedWh = 1_500.0, storedOre = (storedWh / 1_000 * 95).rounded()
            return [
                "saved_ore": .number(saved + plan + storedOre), "closing_saved_ore": .number(saved + plan), "plan_saved_ore": .number(plan),
                "stored_wh": .number(storedWh), "stored_ore": .number(storedOre), "stored_value_ore_kwh": 95,
                "generated_at_ms": .number(nowMs.rounded()), "basis": "plan_to_midnight",
            ]
        }() : .null
        return [
            "day": .string(day),
            "forecast": forecast,
            "import_wh": .number(g.importWh.rounded()),
            "export_wh": .number(g.exportWh.rounded()),
            "load_wh": .number(l.load.rounded()),
            "pv_wh": .number(l.pv.rounded()),
            "ev_wh": 0,
            "import_cost_ore": .number(g.importCostOre.rounded()),
            "export_revenue_ore": .number(g.exportRevenueOre.rounded()),
            "actual_cost_ore": .number(actual),
            "compared_actual_cost_ore": .number(compared),
            "baseline_cost_ore": .number(compared + saved),
            "saved_ore": .number(saved),
            "self_consumption_cost_ore": .number((compared + saved * 0.2).rounded()),
            "self_consumption_saved_ore": .number((saved * 0.2).rounded()),
            "expected_ms": .number(expected),
            "history_covered_ms": .number((expected * known).rounded()),
            "priced_covered_ms": .number((expected * priced).rounded()),
            "history_coverage_pct": .number(known),
            "priced_coverage_pct": .number(priced),
            "resolution": "slot",
        ]
    }

    /// A calendar month by name, as Core answers `?month=`: its days up to
    /// today, the box's totals, and the month named back. Before the demo
    /// home's FTW came in, the box had no prices to count with.
    func savingsMonth(_ raw: String, nowMs: Double) -> (Int, JSON) {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = house.timeZone
        let today = cal.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        guard let m = MonthKey(raw), let first = cal.date(from: DateComponents(year: m.year, month: m.month, day: 1)) else {
            return (400, ["error": "month must be YYYY-MM"])
        }
        guard first <= today else { return (400, ["error": "month cannot be in the future"]) }
        let next = cal.date(byAdding: .month, value: 1, to: first) ?? first
        let last = min(today, cal.date(byAdding: .day, value: -1, to: next) ?? today)
        let newest = cal.dateComponents([.day], from: last, to: today).day ?? 0
        let oldest = cal.dateComponents([.day], from: first, to: today).day ?? 0
        let answer = savingsAnswer(offsets: Array((newest...oldest).reversed()), nowMs: nowMs)
        return (200, answer.setting("month", .string(m.description)))
    }

    /// A day before the demo home's FTW came in: nothing recorded, no
    /// prices to count with.
    func unpricedRow(dayOffset: Int, nowMs: Double) -> JSON {
        [
            "day": .string(house.localDay(nowMs - Double(dayOffset) * 86_400_000)),
            "import_wh": 0, "export_wh": 0, "load_wh": 0, "pv_wh": 0, "ev_wh": 0,
            "import_cost_ore": 0, "export_revenue_ore": 0, "actual_cost_ore": 0, "baseline_cost_ore": 0, "saved_ore": 0,
            "expected_ms": 86_400_000, "history_covered_ms": 0, "priced_covered_ms": 0,
            "history_coverage_pct": 0, "priced_coverage_pct": 0, "resolution": "no_prices",
        ]
    }

    /// The whole answer for `days` days, today last, with the box's totals.
    func savingsAnswer(days: Int, nowMs: Double) -> JSON {
        savingsAnswer(offsets: Array((0..<days).reversed()), nowMs: nowMs)
    }

    /// The days `offsets` back from today, oldest first, with the totals.
    func savingsAnswer(offsets: [Int], nowMs: Double) -> JSON {
        let rows: [JSON] = offsets.map { $0 > recordedDays ? unpricedRow(dayOffset: $0, nowMs: nowMs) : savingsRow(dayOffset: $0, nowMs: nowMs) }
        func sum(_ key: String) -> JSON { .number(rows.reduce(0) { $0 + ($1[key]?.number ?? 0) }) }
        let expected = rows.reduce(0) { $0 + ($1["expected_ms"]?.number ?? 0) }
        let priced = rows.reduce(0) { $0 + ($1["priced_covered_ms"]?.number ?? 0) }
        let known = rows.reduce(0) { $0 + ($1["history_covered_ms"]?.number ?? 0) }
        let totals: JSON = [
            "import_wh": sum("import_wh"), "export_wh": sum("export_wh"), "load_wh": sum("load_wh"),
            "actual_cost_ore": sum("actual_cost_ore"), "compared_actual_cost_ore": sum("compared_actual_cost_ore"),
            "baseline_cost_ore": sum("baseline_cost_ore"), "saved_ore": sum("saved_ore"),
            "self_consumption_cost_ore": sum("self_consumption_cost_ore"), "self_consumption_saved_ore": sum("self_consumption_saved_ore"),
            "expected_ms": .number(expected), "history_covered_ms": .number(known), "priced_covered_ms": .number(priced),
            "history_coverage_pct": .number(expected > 0 ? known / expected : 0), "priced_coverage_pct": .number(expected > 0 ? priced / expected : 0),
        ]
        return [
            "days": .array(rows), "totals": totals,
            "tz": .string(house.timeZone.identifier), "value_scope": "site_total",
            "baseline": "no_pv_no_battery_vehicle_energy_at_daily_average",
            "baselines": ["no_pv_no_battery", "self_consumption"],
        ]
    }

    /// Last night's summary (22:00–07:00) for Hem's "Inatt" card in demo mode.
    func nightAnswer() -> JSON {
        [
            "available": true,
            "tz": .string(house.timeZone.identifier),
            "currency": "SEK",
            "kind": "koper",
            "import_wh": 28_400,
            "export_wh": 0,
            "load_wh": 28_400,
            "ev_wh": 24_000,
            "pv_wh": 0,
            "battery_charge_wh": 3_200,
            "battery_discharge_wh": 0,
            "actual_cost_ore": 1_400,
            "saved_ore": 2_600,
            "avg_import_ore_kwh": 38,
            "avg_export_ore_kwh": 0,
            "history_covered_ms": 32_400_000, // nine hours
            "lanes": [
                ["kind": "car", "runs": [["from": 30, "to": 225, "kind": "car", "strength": 1]]],
                ["kind": "battery", "runs": [["from": 240, "to": 360, "kind": "battery", "strength": 1]]],
            ],
            "events": [
                ["minute": 30, "kind": "car", "action": "start", "power_w": 7_400],
                ["minute": 225, "kind": "car", "action": "stop", "energy_wh": 24_000],
                ["minute": 240, "kind": "battery", "action": "start", "power_w": 2_200],
                ["minute": 360, "kind": "battery", "action": "stop", "energy_wh": 3_200],
            ],
        ]
    }
}
