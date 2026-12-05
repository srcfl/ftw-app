import Foundation
import FTWKit

extension SimulatedHouse {
    /// The demo home's heat zones in the plan, as a box with heat sends them
    /// (srcfl/ftw#2184): a heat pump the box writes, which it runs harder
    /// where power is cheap and eases where it is dear, and a hall radiator
    /// it only watches. Quarter hours from the one running now, over the
    /// plan's 24 hours, from the same prices the battery's plan reads.
    func heatPlan(nowMs: Double, hours: Double = 24) -> [PlanHeat] {
        let slotMs: Double = 900_000
        let start = (nowMs / slotMs).rounded(.down) * slotMs
        let count = Int(hours * 4)
        let prices = (0..<count).map { priceAt(start + Double($0) * slotMs + slotMs / 2) }
        let mean = prices.reduce(0, +) / Double(max(1, prices.count))
        // Watts per quarter: more ahead of the dear hours, less in them.
        let watts = prices.map { p -> Double in
            if p < mean * 0.85 { return 1_800 }
            if p > mean * 1.15 { return 300 }
            return 900
        }
        let offsets = watts.map { $0 >= 1_800 ? 2.0 : ($0 <= 300 ? -2.0 : 0) }
        return [
            PlanHeat(id: "heatpump", name: "Heat pump", write: true, strategy: "curve_offset", startMs: start, slotMs: slotMs,
                     values: offsets, elecWh: watts.map { $0 / 4 }),
            PlanHeat(id: "hall", name: "Hall", write: false, strategy: "setpoint", startMs: start, slotMs: slotMs,
                     values: Array(repeating: 21, count: count), elecWh: Array(repeating: 150, count: count)),
        ]
    }
}
