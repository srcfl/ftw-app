import Foundation
import Testing
@testable import FTWShared

/// The car's clock on the Charging tab (HannesB's design, Fredrik, 5 Dec
/// 2026): the plan dial's twelve hours and price ring, with the car's
/// planned charge a quarter at a time from the charger's slots
/// (srcfl/ftw#2185), its level as the box expects it, and the words of the
/// middle. Prices are `WatchTests`'; now is Wednesday 21:07.
@Suite struct CarDialTests {
    let watch = WatchTests()
    func at(_ day: Int, _ hour: Int, _ minute: Int = 0) -> Double { watch.at(day, hour, minute) }

    /// The clock's time and price ring, from the prices alone.
    func time(at t: Double? = nil) -> PlanDial {
        let prices = PlanEntry(battery: nil, charges: [], prices: [], currency: "SEK", boxStale: false, timeZone: WatchTests.zone)
        return PlanDial(plan: prices, prices: watch.prices(), nowMs: t ?? at(14, 21, 7))
    }

    func q(_ d: CarDial, _ ms: Double) throws -> Int { try #require(d.time.grid.index(atMs: ms)) }

    /// 01:00–02:30 at 11 kW all bought, one slot six quarters long; then a
    /// quarter at 5.5 kW of which 2 kW bought. The level runs from 20 % to
    /// 50 % and then 52 %.
    var night: [CarDial.Slot] {
        [
            .init(startMs: at(15, 1), endMs: at(15, 2, 30), w: 11_000, gridW: 11_000, socPermille: 500),
            .init(startMs: at(15, 2, 30), endMs: at(15, 2, 45), w: 5_500, gridW: 2_000, socPermille: 520),
        ]
    }

    /// A slot may run several quarters: each quarter takes what the slot
    /// puts in it, by the slot's own start and length.
    @Test func aRunOfQuartersFillsEachQuarter() throws {
        let d = CarDial(time: time(), slots: night, startPct: 20)
        let first = try q(d, at(15, 1)), last = try q(d, at(15, 2, 15)), own = try q(d, at(15, 2, 30))
        for i in first...last {
            #expect(d.quarters[i].w == 11_000)
            #expect(d.quarters[i].gridW == 11_000)
            #expect(d.quarters[i].ownW == 0)
        }
        #expect(d.quarters[own].w == 5_500)
        #expect(d.quarters[own].ownW == 3_500)
        #expect(!d.quarters[first - 1].charges && !d.quarters[own + 1].charges)
        #expect(d.runs.count == 1)
        // The next charge starts at 01:00; the band is whole at the most
        // power and stronger with more.
        #expect(d.next == first)
        #expect(d.fullW == 11_000)
        #expect(d.strength(first, light: false) == 1)
        #expect(abs(d.strength(own, light: false) - 0.7) < 1e-9)
        #expect(d.strength(0, light: false) == 0.4 && d.strength(0, light: true) == 0.75)
    }

    /// The level rises through a slot from what the one before left, and
    /// holds between slots; the end of the plan is dashed to its last
    /// estimate.
    @Test func theLevelIsTheBoxsEstimate() throws {
        let d = CarDial(time: time(), slots: night, startPct: 20)
        #expect(d.quarters[0].levelPct == 20)
        #expect(d.quarters[try q(d, at(15, 1))].levelPct == 25)
        #expect(d.quarters[try q(d, at(15, 2, 15))].levelPct == 50)
        #expect(d.quarters[try q(d, at(15, 2, 30))].levelPct == 52)
        #expect(d.quarters[try q(d, at(15, 5))].levelPct == 52)
        #expect(d.endPct == 52)
        // Without the box's estimate there is no level line.
        let plain = night.map { CarDial.Slot(startMs: $0.startMs, endMs: $0.endMs, w: $0.w, gridW: $0.gridW) }
        let bare = CarDial(time: time(), slots: plain, startPct: 20)
        #expect(bare.quarters.allSatisfy { $0.levelPct == nil })
        #expect(bare.endPct == nil)
    }

    /// The quarter holding now counts only the part still to come.
    @Test func theQuarterAtNowCountsWhatIsLeft() {
        let slots = [CarDial.Slot(startMs: at(14, 21, 10), endMs: at(14, 22), w: 4_000)]
        let d = CarDial(time: time(), slots: slots)
        // 21:07 to 21:15: five minutes of eight at 4 kW.
        #expect(abs(d.quarters[0].w - 2_500) < 1e-6)
        // A slot the box did not split says nothing of own power.
        #expect(d.quarters[0].gridW == nil && d.quarters[1].ownW == nil)
        #expect(d.next == nil)
    }

    /// A box before the slots sends windows: each at its mean power, with
    /// no split and no level.
    @Test func windowsAloneStillDrawTheCharge() throws {
        let slots = CarDial.slots(windows: [(fromMs: at(15, 1), toMs: at(15, 3), wh: 14_000), (fromMs: at(15, 4), toMs: at(15, 4), wh: 100), (fromMs: at(15, 5), toMs: at(15, 6), wh: nil)])
        #expect(slots == [CarDial.Slot(startMs: at(15, 1), endMs: at(15, 3), w: 7_000)])
        let withSoc = slots.map { CarDial.Slot(startMs: $0.startMs, endMs: $0.endMs, w: $0.w, gridW: $0.w, socPermille: 800) }
        let d = CarDial(time: time(), slots: withSoc, fromWindows: true, startPct: 20)
        let i = try q(d, at(15, 2))
        #expect(d.quarters[i].w == 7_000)
        #expect(d.quarters[i].gridW == nil && d.quarters[i].levelPct == nil)
        #expect(d.endPct == nil)
    }

    /// A box that trimmed a large plan cut the far end of the slots: the
    /// windows go on past them at their mean power, and the level line
    /// stops where the box's levels stop.
    @Test func windowsCarryOnPastTrimmedSlots() throws {
        let windows: [(fromMs: Double, toMs: Double, wh: Double?)] = [(fromMs: at(15, 1), toMs: at(15, 5), wh: 22_000)]
        let tail = CarDial.tail(after: night, windows: windows)
        #expect(tail == [CarDial.Slot(startMs: at(15, 2, 45), endMs: at(15, 5), w: 5_500)])
        #expect(CarDial.tail(after: [], windows: windows).isEmpty)
        #expect(CarDial.tail(after: night, windows: [(fromMs: at(15, 1), toMs: at(15, 2), wh: 11_000)]).isEmpty)
        let d = CarDial(time: time(), slots: night + tail, startPct: 20)
        #expect(d.quarters[try q(d, at(15, 2, 30))].levelPct == 52)
        #expect(d.quarters[try q(d, at(15, 3))].levelPct == nil)
        #expect(d.quarters[try q(d, at(15, 3))].w == 5_500)
        #expect(d.endPct == nil)
    }

    /// The middle with no finger down, and under one.
    @Test func theMiddleSaysWhatTheCarDoes() throws {
        let d = CarDial(time: time(), slots: night, startPct: 20)
        #expect(CarDial.level(20, guessed: false) == "BATTERY 20\u{00A0}%")
        #expect(CarDial.level(20, guessed: true) == "BATTERY ≈\u{00A0}20\u{00A0}%")
        #expect(CarDial.level(nil, guessed: false) == "BATTERY –")
        #expect(CarDial.level(20, guessed: false, endPct: 80) == "20 → 80\u{00A0}%")
        #expect(CarDial.level(20, guessed: true, endPct: 42) == "≈\u{00A0}20 → 42\u{00A0}%")
        #expect(d.rest(.waits, goalAt: "07:00") == [
            .init(label: "NOW", text: "WAITS", tint: .faint),
            .init(label: "NEXT", text: "CHARGES 01:00", tint: .car),
        ])
        #expect(d.rest(.charging, goalAt: "07:00") == [
            .init(label: "NOW", text: "CHARGING", tint: .car),
            .init(label: "READY", text: "07:00", tint: .ink),
        ])
        #expect(d.rest(.waits, goalAt: "07:00", short: (42, "07:00")) == [
            .init(label: "NOW", text: "WAITS", tint: .faint),
            .init(label: "MAX", text: "42\u{00A0}% 07:00", tint: .warn),
        ])
        #expect(d.rest(.unplugged, goalAt: "07:00") == [.init(label: "NOW", text: "NOT PLUGGED IN", tint: .faint)])
        #expect(d.rest(.paused, goalAt: nil) == [.init(label: "NOW", text: "PAUSED", tint: .ink)])

        #expect(d.under(try q(d, at(15, 1))) == [
            .init(label: "PLAN", text: "CHARGES · 11 KW", tint: .car),
            .init(label: "LEVEL", text: "≈\u{00A0}25\u{00A0}%", tint: .ink),
        ])
        #expect(d.under(try q(d, at(15, 2, 30))) == [
            .init(label: "PLAN", text: "CHARGES · 5.5 KW", tint: .car),
            .init(label: "OWN POWER", text: "3.5 KW", tint: .car),
        ])
        #expect(d.under(0).first == .init(label: "PLAN", text: "WAITS", tint: .faint))
        #expect(d.under(999).isEmpty)
        let spoken = d.spoken(try q(d, at(15, 1)))
        #expect(spoken.contains("01:00") && spoken.contains("charges · 11 kw"))
    }

    /// A finger reads the quarter under it on the one face: the car's
    /// clock does not wind on.
    @Test func aFingerStaysOnTheOneFace() {
        let d = CarDial(time: time(), slots: night)
        let a = d.time.angle(quarter: 47)
        #expect(d.index(x: 120 * sin(a), y: -120 * cos(a)) == 47)
        #expect(d.index(x: 0, y: -120) < d.quarters.count)
    }

    /// What the charge costs, as the box counts it.
    @Test func theTotalIsTheBoxsEstimate() throws {
        let c = try #require(CarDial.cost(minor: 12_800, wh: 50_000, currency: "SEK"))
        #expect(c.total == "≈\u{00A0}128\u{00A0}kr")
        #expect(c.detail == "50\u{00A0}kWh · 256\u{00A0}öre/kWh")
        // Own power given up at export and spill for free: it can be below
        // zero.
        #expect(CarDial.cost(minor: -500, wh: 5_000, currency: "SEK")?.total == "≈\u{00A0}−5\u{00A0}kr")
        #expect(CarDial.cost(minor: nil, wh: 50_000, currency: "SEK") == nil)
        #expect(CarDial.cost(minor: 100, wh: 0, currency: "SEK") == nil)
        // A figure past any charge says nothing, and never traps.
        #expect(CarDial.cost(minor: 1e300, wh: 50_000, currency: "SEK") == nil)
        #expect(CarDial.cost(minor: -1e20, wh: 50_000, currency: "SEK") == nil)
    }

    /// Every word has Swedish, with as many blanks as the English.
    @Test func everyWordHasSwedish() throws {
        let url = try #require(Words.bundle.url(forResource: "CarDial", withExtension: "strings", subdirectory: nil, localization: "sv"))
        let sv = try #require(NSDictionary(contentsOf: url) as? [String: String])
        for word in CarDialWord.allCases {
            let swedish = try #require(sv[word.rawValue], "no Swedish for \"\(word.rawValue)\"")
            #expect(!swedish.isEmpty)
            #expect(word.rawValue.components(separatedBy: "%@").count == swedish.components(separatedBy: "%@").count, "\(word.rawValue)")
        }
    }
}
