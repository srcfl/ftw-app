import Foundation
import Testing
@testable import FTWShared

/// Now's price card (HannesB's design, Fredrik 5 Dec 2026): a day of
/// quarters on a scale from zero, the plan's colours from now on, the hours
/// every six with "24" at a midnight end, and what a finger reads. The plan
/// is `PlanGlanceTests.night()`: from Monday 20:00 the battery discharges
/// until 21:15, charges 22:00 to 23:30 and discharges 06:00 to 08:00; the
/// car charges 01:00 to 04:45. Power costs 30 öre 02–04, 160 öre 06–09 and
/// 17–21, and 70 öre otherwise, all Monday and Tuesday. Stockholm's clock,
/// English words.
@Suite struct NowPriceTests {
    let glance = PlanGlanceTests()
    var calendar: Calendar { glance.calendar }
    var clock: ZoneClock { ZoneClock.of(calendar.timeZone) }
    func at(_ day: Int, _ hour: Int, _ minute: Int = 0) -> Double { glance.at(day, hour, minute) }

    /// Monday and Tuesday, an hour a slot, until `until`.
    func prices(until: Double? = nil) -> [PriceSlot] {
        let start = at(12, 0), end = until ?? at(14, 0)
        return stride(from: start, to: end, by: 3_600_000).map { t in
            let h = calendar.component(.hour, from: Date(timeIntervalSince1970: t / 1000))
            let p: Double = h == 2 || h == 3 ? 30 : (h >= 6 && h < 9 || h < 21 && h >= 17 ? 160 : 70)
            return PriceSlot(startMs: t, durationMs: 3_600_000, spotMinor: p, totalMinor: p)
        }
    }

    func window(_ t: Double) -> [Double] {
        let w = NowPrice.window(nowMs: t, clock: clock)
        return [w.fromMs, w.toMs]
    }

    func card(at t: Double, prices: [PriceSlot]? = nil) -> NowPrice {
        let entry = glance.night()
        return NowPrice.build(entry, moment: PlanGlance.live(entry, nowMs: t, calendar: calendar), prices: prices ?? self.prices())
    }

    /// Midnight to midnight, as the drawing's code has it (`mk11`), today
    /// or tomorrow; always 96 quarters.
    @Test func theDayRunsMidnightToMidnight() {
        #expect(window(at(12, 8)) == [at(12, 0), at(13, 0)])
        #expect(window(at(12, 23, 59)) == [at(12, 0), at(13, 0)])
        let c = card(at: at(12, 20, 5))
        #expect(c.grid.count == 96 && c.minor.count == 96 && c.quarters.count == 96)
        #expect(c.grid.firstMs == at(12, 0))
        #expect(c.nowIndex == 80 && c.live)
        let w = NowPrice.window(nowMs: at(12, 20, 5), clock: clock, dayOffset: 1)
        #expect([w.fromMs, w.toMs] == [at(13, 0), at(14, 0)])
    }

    /// Tomorrow has no now: no price now, and the plan's marks all stand.
    @Test func tomorrowHasNoNow() {
        let entry = glance.night()
        let t = at(12, 20, 5)
        let c = NowPrice.build(entry, moment: PlanGlance.live(entry, nowMs: t, calendar: calendar), prices: prices(), dayOffset: 1)
        #expect(!c.live && c.nowMinor == nil && c.grid.firstMs == at(13, 0))
        #expect(c.battery[24] == .gives)
    }

    /// The staircase stands on zero under a round top, as every price in
    /// the app does: 160 öre is four fifths of a 200 öre top.
    @Test func thePriceStandsOnZero() {
        let c = card(at: at(12, 12, 21))
        #expect(c.scale.bottom == 0 && c.scale.top == 200 && c.scale.lines == [100, 200])
        #expect(c.nowMinor == 70)
        #expect(c.minor[8] == 30 && c.minor[24] == 160)
        #expect(c.thirds[8] == .cheap && c.thirds[24] == .dear)
    }

    /// Only the hours ahead take the plan's colours and the band's runs:
    /// the past is history, not plan.
    @Test func thePlanColoursOnlyWhatIsAhead() {
        let c = card(at: at(12, 20, 5))
        #expect(c.planned[0..<80].allSatisfy { $0 == nil })
        #expect(c.battery[0..<80].allSatisfy { $0 == nil })
        #expect(c.planned[80] == .gives)
        #expect(c.batteryRuns == [
            .init(first: 80, count: 5, value: .gives),
            .init(first: 88, count: 6, value: .stores),
        ])
        // The night's passes lie past this day's grid: 06:00 the next day
        // is quarter 120, the car's 01:00 quarter 100.
        #expect(c.passes.map(\.kind) == [.gives, .stores, .car, .gives])
        #expect(c.passes[2].first == 100 && c.passes[3].first == 120)
        #expect(c.pass(nil)?.kind == .gives)
        #expect(c.pass(c.passes[1].id) == c.passes[1])
        #expect(c.pass("gone")?.kind == .gives)
        #expect(c.kicker == nil && !c.grey)
    }

    /// A pass meets only the prices still to come: a run under way that
    /// began in a dear hour says the dearest price from now on.
    @Test func aPassUnderWayMeetsThePricesAhead() {
        let c = card(at: at(12, 20, 5))
        let gives = c.passes[0]
        #expect(gives.figures[2].value == "160 öre")
    }

    /// The hours every six, "24" where the day ends at midnight, and none
    /// past either end.
    @Test func theHoursEverySix() {
        #expect(card(at: at(12, 12, 21)).ticks.map(\.label) == ["00", "06", "12", "18", "24"])
        let evening = card(at: at(12, 20, 5))
        #expect(evening.ticks.map(\.label) == ["00", "06", "12", "18", "24"])
        #expect(evening.ticks.map(\.ms) == [at(12, 0), at(12, 6), at(12, 12), at(12, 18), at(13, 0)])
    }

    /// What a finger reads: the quarter's span and price, and what the plan
    /// does then with the battery's power, in the battery's word pair.
    @Test func whatAFingerReads() {
        let c = card(at: at(12, 20, 5))
        #expect(c.quarters[80].range == "20:00–20:15")
        #expect(c.quarters[80].price == "160")
        #expect(c.quarters[80].doing == "Discharges 1.8 kW")
        #expect(c.quarters[88].doing == "Charges 3.0 kW")
        #expect(c.quarters[10].doing == "")
        #expect(c.quarters[10].range == "02:30–02:45")
        #expect(c.quarters[10].price == "30")
        #expect(c.landmarks.isSuperset(of: [0, 95, 80]))
    }

    /// Quarters the market has not priced are pending, never a level; the
    /// past without a price is just empty.
    @Test func unpricedQuartersAhead() {
        let c = card(at: at(12, 20, 5), prices: prices(until: at(12, 22)))
        #expect(c.pending == [.init(first: 88, count: 8, value: true)])
        #expect(c.minor[88] == nil && c.minor[87] == 70)
        let early = card(at: at(12, 20, 5), prices: prices().filter { $0.startMs >= at(12, 10) })
        #expect(early.minor[0] == nil)
        #expect(early.pending.allSatisfy { $0.first >= early.nowIndex })
    }

    /// A new plan fades in where it moved the band or the steps' colour,
    /// and nowhere else.
    @Test func aNewPlanMovesOnlyItsQuarters() {
        let t = at(12, 20, 5)
        var moved = glance.night()
        moved.battery = moved.battery?.map { s in
            var s = s
            if s.startMs >= at(12, 22) && s.startMs < at(12, 23, 30) { s.batteryW = 40 }
            if s.startMs >= at(13, 2) && s.startMs < at(13, 3, 30) { s.batteryW = 3_000 }
            return s
        }
        let old = card(at: t)
        let new = NowPrice.build(moved, moment: PlanGlance.live(moved, nowMs: t, calendar: calendar), prices: prices())
        #expect(new.moved(from: old) == Array(88...93))
        #expect(old.moved(from: old).isEmpty)
        // Another day is not a move.
        #expect(card(at: at(13, 12)).moved(from: old).isEmpty)
    }

    /// A plan kept from an earlier launch says when the box made it.
    @Test func aKeptPlanSaysWhen() {
        let entry = glance.night()
        let read = glance.read(entry, readAtMs: at(12, 19, 40))
        let moment = PlanGlance.moment(read, atMs: at(12, 20, 5), calendar: calendar)
        let c = NowPrice.build(entry, moment: moment, prices: prices())
        if moment.readAtMs != nil, moment.state == .plan {
            #expect(c.kicker == "PLANNED 19:40")
        }
        #expect(NowPrice.build(nil, moment: moment, prices: prices()).passes.isEmpty)
    }
}
