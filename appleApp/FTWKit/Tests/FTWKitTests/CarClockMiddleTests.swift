import Foundation
import Testing
@testable import FTWKit

struct CarClockMiddleTests {
    let zone = TimeZone(identifier: "Europe/Stockholm")!
    /// 07:00 on 15 Jan 2026 in Stockholm.
    let seven = 1_768_456_800_000.0

    /// "MAX 42 % 07:00" only when the box says the plan falls short.
    @Test func shortComesFromTheBoxsShortfall() {
        let s = CarClockMiddle.short(.short(reachPct: 42, targetPct: 60, byMs: seven), zone: zone)
        #expect(s?.reachPct == 42)
        #expect(s?.at == "07:00")
        #expect(CarClockMiddle.short(.onTrack(targetPct: 80, byMs: seven), zone: zone) == nil)
        #expect(CarClockMiddle.short(nil, zone: zone) == nil)
    }

    /// "20 → 80 %": the reach when short, the plan's end at most the goal,
    /// else the goal the box says the plan makes; nothing otherwise.
    @Test func theArrowEndsWhereThePlanDoes() {
        let short = (reachPct: 42.0, at: "07:00")
        #expect(CarClockMiddle.end(plugged: true, paused: false, goalPct: 60, short: short, planEnd: 55, readiness: nil) == 42)
        #expect(CarClockMiddle.end(plugged: true, paused: false, goalPct: 80, short: nil, planEnd: 85, readiness: nil) == 80)
        #expect(CarClockMiddle.end(plugged: true, paused: false, goalPct: 80, short: nil, planEnd: 70, readiness: nil) == 70)
        #expect(CarClockMiddle.end(plugged: true, paused: false, goalPct: 80, short: nil, planEnd: nil, readiness: .onTrack(targetPct: 80, byMs: seven)) == 80)
        #expect(CarClockMiddle.end(plugged: true, paused: false, goalPct: 80, short: nil, planEnd: nil, readiness: nil) == nil)
        #expect(CarClockMiddle.end(plugged: false, paused: false, goalPct: 80, short: nil, planEnd: 80, readiness: nil) == nil)
        #expect(CarClockMiddle.end(plugged: true, paused: true, goalPct: 80, short: nil, planEnd: 80, readiness: nil) == nil)
        #expect(CarClockMiddle.end(plugged: true, paused: false, goalPct: nil, short: nil, planEnd: 80, readiness: nil) == nil)
    }
}
