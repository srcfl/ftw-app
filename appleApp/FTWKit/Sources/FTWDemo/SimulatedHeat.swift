import Foundation
import FTWKit

extension SimulatedHouse {
    /// The demo home's heat zones in the plan, as a box with heat sends them
    /// (srcfl/ftw#2184): a heat pump the box writes, and a hall radiator it
    /// only watches. The box runs the heat pump in windows, an hour in the
    /// evening and through the cheap night, harder where power is cheapest,
    /// and lets it coast in between. Quarter hours from the one running now, over the plan's
    /// 24 hours, from the same prices the battery's plan reads.
    func heatPlan(nowMs: Double, hours: Double = 24) -> [PlanHeat] {
        let slotMs: Double = 900_000
        let start = (nowMs / slotMs).rounded(.down) * slotMs
        let count = Int(hours * 4)
        let mids = (0..<count).map { start + Double($0) * slotMs + slotMs / 2 }
        let prices = mids.map(priceAt)
        let mean = prices.reduce(0, +) / Double(max(1, prices.count))
        let watts = zip(mids, prices).map { mid, p -> Double in
            let h = hourOfDay(mid)
            let runs = (h >= 18.5 && h < 19.5) || h >= 22.75 || h < 2.25
            guard runs else { return 0 }
            return p < mean * 0.85 ? 1_800 : 1_200
        }
        let offsets = watts.map { $0 > 0 ? 2.0 : -1.0 }
        return [
            PlanHeat(id: "heatpump", name: "Heat pump", write: true, strategy: "curve_offset", startMs: start, slotMs: slotMs,
                     values: offsets, elecWh: watts.map { $0 / 4 }),
            PlanHeat(id: "hall", name: "Hall", write: false, strategy: "setpoint", startMs: start, slotMs: slotMs,
                     values: Array(repeating: 21, count: count), elecWh: Array(repeating: 150, count: count)),
        ]
    }
}
