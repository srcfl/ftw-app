import Foundation
import Testing
@testable import FTWKit

/// The heat zones in the plan (srcfl/ftw#2184), from the box's own bytes.
@Suite struct PlanHeatTests {
    struct Vector: Decodable {
        let planHex: String
        let rev: UInt64
        let uptimeMs: Double
        let heat: [PlanHeat]
    }

    static func vector() throws -> Vector {
        let url = try #require(Bundle.module.url(forResource: "plan-heat-vectors", withExtension: "json", subdirectory: "Resources"))
        return try JSONDecoder().decode(Vector.self, from: Data(contentsOf: url))
    }

    @Test func thePlanWithHeatDecodesFromTheBoxsBytes() throws {
        let v = try Self.vector()
        let plan = Plan(try decodeCBOR(Bytes(hex: v.planHex)))
        #expect(plan.rev == v.rev)
        #expect(plan.uptimeMs == v.uptimeMs)
        #expect(plan.slots.count == 1)
        #expect(plan.heat == v.heat)
        #expect(Plan(plan.wire) == plan)
    }

    @Test func aZoneWithoutSlotsWasNotPlanned() throws {
        let heat = try #require(Plan(try decodeCBOR(Bytes(hex: Self.vector().planHex))).heat)
        #expect(heat.map(\.planned) == [true, false])
        #expect(heat.map(\.write) == [true, false])
    }

    @Test func aPlanFromABoxWithoutHeatSaysSoWithNil() {
        #expect(Plan(Plan(rev: 1, uptimeMs: 0, slots: [], stale: false, ceilingW: nil).wire).heat == nil)
    }
}
