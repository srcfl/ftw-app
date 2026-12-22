import Foundation
import Testing
@testable import FTWShared

/// Now's plan strip: the next twelve hours as 48 quarters, the sentence
/// under it and what a finger reads. The plan is `PlanGlanceTests.night()`:
/// from Monday 20:00 the battery discharges until 21:15, stores 22:00 to
/// 23:30 and gives power 06:00 to 08:00; the car charges 01:00 to 04:45
/// toward 80 %; power costs 30 öre 02–04, 160 öre 17–21 and 06–09, and
/// 70 öre otherwise. Stockholm's clock, English words.
@Suite struct PlanStripTests {
    let glance = PlanGlanceTests()
    var calendar: Calendar { glance.calendar }
    func at(_ day: Int, _ hour: Int, _ minute: Int = 0) -> Double { glance.at(day, hour, minute) }

    func strip(at t: Double, hasCar: Bool = true) -> PlanStrip {
        let entry = glance.night()
        return PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: t, calendar: calendar), hasCar: hasCar)
    }

    @Test func fortyEightQuartersFromTheOneRunningNow() {
        let s = strip(at: at(12, 20, 5))
        #expect(s.grid.count == 48)
        #expect(s.grid.firstMs == at(12, 20))
        #expect(s.grid.toMs == at(13, 8))
        #expect(s.nowMs == at(12, 20, 5))
        #expect(s.readouts.count == 48 && s.minor.count == 48 && s.battery.count == 48 && s.car.count == 48)
    }

    /// Each lane draws one shape per stretch of equal quarters, so a run
    /// has no seams; a quarter in which the battery waits ends a run.
    @Test func theLanesAreRunsOfEqualQuarters() {
        let s = strip(at: at(12, 20, 5))
        #expect(s.batteryRuns == [
            .init(first: 0, count: 5, value: .gives),
            .init(first: 8, count: 6, value: .stores),
            .init(first: 40, count: 8, value: .gives),
        ])
        // 01:00 is quarter 20, and the last quarter before 04:45 is 34.
        #expect(s.carRuns == [.init(first: 20, count: 15, value: true)])
        #expect(s.goals == [34: 80])
        #expect(s.hasCar)
    }

    /// A window on the way to the goal is a car run with no goal mark: the
    /// mark sits once, where the last window ends.
    @Test func theGoalIsMarkedOnce() {
        var entry = glance.night()
        entry.charges.insert(PlanEntry.Charge(loadpointID: "garage", fromMs: at(12, 21), toMs: at(12, 21, 30), energyWh: 5_500, targetPct: 80), at: 0)
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        #expect(s.carRuns == [.init(first: 4, count: 2, value: true), .init(first: 20, count: 15, value: true)])
        #expect(s.goals == [34: 80])
    }

    /// The price stands on zero under a round top, and equal prices are one
    /// bar: 160 öre reaches four fifths of a 200 öre top, so 30 öre is a
    /// fifth of 160, as it is, not the floor against the roof.
    @Test func thePriceStandsOnZeroInRuns() {
        let s = strip(at: at(12, 20, 5))
        #expect(s.priceRuns.map(\.value) == [160, 70, 30, 70, 160])
        #expect(s.priceRuns.map(\.count) == [4, 20, 8, 8, 8])
        #expect(s.scale.top == 200 && s.scale.bottom == 0 && s.scale.lines == [100, 200])
        #expect(s.scale.fraction(160) == 0.8 && s.scale.fraction(30) == 0.15)
        // The price now carries on as the dashed line.
        #expect(s.nowMinor == 160)
        // Ink by thirds of the window's range: 30 cheap, 70 cheap, 160 dear.
        #expect(s.thirds[0] == .dear && s.thirds[5] == .cheap && s.thirds[24] == .cheap)
        // A flat window is the middle third, not the cheap one.
        #expect(PlanStrip.third(70, lo: 70, hi: 70) == .middle)
    }

    /// Each battery run and car window is a pass a tap can choose, with the
    /// three figures under the strip: when, what it does to the level, and
    /// the price it meets.
    @Test func thePassesAndTheirFigures() {
        let s = strip(at: at(12, 20, 5))
        #expect(s.passes.map(\.kind) == [.gives, .stores, .car, .gives])
        let gives = s.passes[0]
        #expect(gives.first == 0 && gives.last == 4)
        #expect(gives.figures.map(\.title) == ["BATTERY", "LEVEL", "TOP PRICE"])
        #expect(gives.figures.map(\.value) == ["Discharges", "—", "160 öre"])
        // From now on: ten minutes of the first quarter and four more at
        // 1.8 kW.
        #expect(gives.figures.map(\.sub) == ["until 21:15", "2.1 kWh in all", "during the pass"])
        #expect(gives.figures[0].tint == .gives)
        // A pass not yet under way rests, and says when it starts
        // (HannesB, 8 Dec 2026).
        let stores = s.passes[1]
        #expect(stores.figures.map(\.value) == ["Rests", "—", "70 öre"])
        #expect(stores.figures.map(\.sub) == ["charges 22:00", "4.5 kWh in all", "from the grid"])
        #expect(stores.figures[0].tint == .stores)
        // 01:00–04:45: an hour at 70, two at 30 and three quarters at 70.
        let car = s.passes[2]
        #expect(car.figures.map(\.title) == ["CAR", "GOAL", "AVG PRICE"])
        #expect(car.figures[0].value == "Charges" && car.figures[0].sub == "01:00–04:45")
        #expect(car.figures[1].value == PlanGlance.percent(80))
        #expect(car.figures[2].value == "49 öre" && car.figures[2].sub == "42 kWh")
        #expect(car.spoken.hasPrefix("Car charges, 01:00 until 04:45"))
        #expect(PlanPass.opening(s.passes) == gives)
    }

    /// The level figure says where a run starts and where it ends. The
    /// plan holds no level for now, so a run under way starts from the
    /// battery's reading; a later run from the plan's level before it.
    @Test func theLevelRunsFromWhereTheBatteryIs() {
        var entry = glance.night()
        for i in entry.battery!.indices { entry.battery![i].levelPct = 60 - Double(i) }
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        let gives = s.passes[0], stores = s.passes[1]
        let end = try! #require(entry.battery!.last { $0.startMs < at(12, 21, 15) }?.levelPct)
        #expect(gives.figures[1].value == "→ " + PlanGlance.percent(end))
        #expect(gives.figures(levelNow: 58.4)[1].value == "58 → " + PlanGlance.percent(end))
        #expect(gives.figures(levelNow: nil) == gives.figures)
        // A run still to come keeps the plan's level before it.
        #expect(stores.figures[1].value.contains(" → "))
        #expect(stores.figures(levelNow: 12) == stores.figures)
    }

    /// The level bar under the dial: where a run takes the level, from the
    /// plan's level before it, or from the battery's reading for a run
    /// under way; nothing for a car.
    @Test func aPassKnowsTheLevelsItRunsBetween() throws {
        var entry = glance.night()
        for i in entry.battery!.indices { entry.battery![i].levelPct = 60 - Double(i) }
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        let gives = s.passes[0], stores = s.passes[1], car = s.passes[2]
        let end = try #require(entry.battery!.last { $0.startMs < at(12, 21, 15) }?.levelPct)
        #expect(gives.levels(levelNow: nil) == nil)
        let now = try #require(gives.levels(levelNow: 58.4))
        #expect(now.from == 58.4 && now.to == end)
        // 22:00–23:30: from the level of the quarter that ends at 22:00 to
        // the level at its last quarter's end, whatever the battery reads.
        let later = try #require(stores.levels(levelNow: 12))
        #expect(later.from == 53 && later.to == 47)
        #expect(car.levels(levelNow: 50) == nil)
    }

    /// The home sells what the battery gives beyond its own use, and no
    /// more than the battery gives: the sun covers the home first.
    @Test func theBatterySellsWhatLeavesTheHome() {
        func slot(_ battery: Double, _ grid: Double?) -> PlanEntry.Slot {
            PlanEntry.Slot(startMs: 0, durationMs: 900_000, batteryW: battery, reason: "test", gridW: grid)
        }
        #expect(slot(-5_000, -3_500).soldW == 3_500 && slot(-5_000, -3_500).sells)
        #expect(slot(-5_000, -6_000).soldW == 5_000)
        #expect(slot(-5_000, -1_000).soldW == 1_000 && !slot(-5_000, -1_000).sells)
        #expect(slot(-5_000, -2_500).sells)
        #expect(slot(-2_000, 300).soldW == 0)
        #expect(slot(-2_000, -60).soldW == 0)
        #expect(slot(3_000, -1_000).soldW == 0 && !slot(3_000, -1_000).sells)
        #expect(slot(-2_000, nil).soldW == 0)
    }

    /// A quarter in which most of what the battery gives leaves the home
    /// is a run of its own, and a finger reads it.
    @Test func aQuarterThatSellsIsARunOfItsOwn() {
        var entry = glance.night()
        for i in 0..<3 { entry.battery![i].gridW = -1_200 }
        entry.battery![3].gridW = -400
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        #expect(Array(s.batteryRuns.prefix(2)) == [
            .init(first: 0, count: 3, value: .sells),
            .init(first: 3, count: 2, value: .gives),
        ])
        #expect(s.readouts[0] == "20:00 · 160 öre · discharges and sells")
        #expect(s.readouts[3] == "20:45 · 160 öre · discharges")
        // One run of the battery, one pass.
        #expect(s.passes.first?.kind == .gives && s.passes.first?.first == 0 && s.passes.first?.last == 4)
    }

    /// The export is what leaves the home at the meter, from the sun as
    /// well as the battery, above the idle line.
    @Test func whatThePlanSellsIsItsExport() {
        var entry = glance.night()
        for i in entry.battery!.indices { entry.battery![i].gridW = nil }
        for i in 0..<3 { entry.battery![i].gridW = -1_200 }
        entry.battery![3].gridW = -PlanGlance.idleW / 2
        entry.battery![4].gridW = 900
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        #expect(s.exportW[0] == 1_200 && s.exportW[3] == nil && s.exportW[4] == nil && s.exportW[5] == nil)
        #expect(s.exportRuns == [.init(first: 0, count: 3, value: true)])
    }

    /// The stored lanes keep their fixed order; a phone that never chose
    /// shows the battery and the car, and a home without a car no car lane.
    @Test func theChosenLanesKeepTheirOrder() {
        #expect(PlanStrip.Lane.read(nil) == [.battery, .car])
        #expect(PlanStrip.Lane.read("") == [])
        #expect(PlanStrip.Lane.read("export,battery,unknown") == [.battery, .export])
        #expect(PlanStrip.Lane.write([.export, .battery]) == "battery,export")
        #expect(PlanStrip.Lane.shown([.battery, .car, .export], hasCar: false) == [.battery, .export])
    }

    /// A run that stores spare sun buys nothing, and says so.
    @Test func aRunOnSpareSunBuysNothing() {
        var entry = glance.night()
        for i in entry.battery!.indices where entry.battery![i].batteryW > 100 { entry.battery![i].reason = "solar_surplus" }
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        #expect(s.passes[1].figures[2].title == "SOURCE")
        #expect(s.passes[1].figures[2].value == "The sun" && s.passes[1].figures[2].sub == "nothing bought")
    }

    /// Under a finger the line and the header say the quarter's price in
    /// whole öre, the same figure in both places.
    @Test func aFingerReadsTheQuarterAndBumpsOnItsLandmarks() {
        let s = strip(at: at(12, 20, 5))
        #expect(s.readouts[0] == "20:00 · 160 öre · discharges")
        #expect(s.readouts[5] == "21:15 · 70 öre · waits")
        #expect(s.readouts[8] == "22:00 · 70 öre · charges")
        #expect(s.readouts[24] == "02:00 · 30 öre · waits · car charges")
        #expect(s.readouts[34] == "04:30 · 70 öre · waits · car at 80\u{00A0}%")
        #expect(s.quarters.count == 48)
        // The header over the strip says the same without the time and price.
        #expect(s.quarters[0] == .init(time: "20:00", price: "160", doing: "discharges"))
        #expect(s.quarters[24] == .init(time: "02:00", price: "30", doing: "waits · car charges"))
        for (q, line) in zip(s.quarters, s.readouts) {
            #expect(line.hasPrefix("\(q.time) · \(q.price ?? "") öre"))
        }
        // Now and both ends, the cheapest two hours' edges, the car's goal.
        #expect(s.landmarks == [0, 47, 24, 31, 34])
    }

    @Test func hoursEveryThreeOnTheWallClock() {
        let s = strip(at: at(12, 20, 5))
        #expect(s.hours.map(\.label) == ["21", "00", "03", "06"])
        #expect(s.hours.first?.ms == at(12, 21))
    }

    /// From the cache the header says when the box made the plan; an hour
    /// on it says the plan is old and every mark goes grey.
    @Test func theHeaderDatesAKeptPlanAndGreysAnOldOne() {
        let entry = glance.night()
        #expect(strip(at: at(12, 20, 5)).kicker == "NEXT 12 H")
        let kept = PlanStrip.build(entry, moment: PlanGlance.kept(entry, readAtMs: at(12, 20), nowMs: at(12, 20, 30), calendar: calendar), hasCar: true)
        #expect(kept.kicker == "PLANNED 20:00")
        #expect(!kept.grey)
        let old = PlanStrip.build(entry, moment: PlanGlance.kept(entry, readAtMs: at(12, 20), nowMs: at(12, 21, 30), calendar: calendar), hasCar: true)
        #expect(old.kicker == "OLD PLAN · 20:00")
        #expect(old.grey)
    }

    /// No plan yet: no lanes and no battery word under a finger, never
    /// "waits", which would be a claim about a plan nobody sent.
    @Test func noPlanDrawsNoLanes() {
        var entry = glance.night()
        entry.battery = nil
        entry.charges = []
        let s = PlanStrip.build(entry, moment: PlanGlance.waiting(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: false)
        #expect(s.batteryRuns.isEmpty && s.carRuns.isEmpty)
        #expect(!s.hasCar)
        #expect(s.readouts[0] == "20:00 · 160 öre")
        #expect(s.grey)
    }

    // MARK: The sentence under the strip

    /// The next thing and why, then the one after it and why: the price
    /// that drives it, or the car's goal.
    @Test func theSentenceSaysTheNextThingWhyAndWhatFollows() {
        func next(_ t: Double) -> String { PlanGlance.live(glance.night(), nowMs: t, calendar: calendar).nextText }
        // Under way: until when and why, then the next move and why.
        #expect(next(at(12, 20, 5)) == "Battery discharges until 21:15, when power costs up to 160 öre. Then charges 22:00 for 70.0 öre.")
        // To come: when it runs; the next subject is named.
        #expect(next(at(12, 21, 30)) == "Battery charges 22:00–23:30 for 70.0 öre. Then the car charges 01:00, to 80\u{00A0}%.")
        #expect(next(at(12, 23, 45)) == "Car charges 01:00–04:45, to 80\u{00A0}%. Then the battery discharges 06:00, when power costs up to 160 öre.")
        #expect(next(at(13, 2)) == "Car charges until 04:45, to 80\u{00A0}%. Then the battery discharges 06:00, when power costs up to 160 öre.")
        // The last thing in the plan stands alone.
        #expect(next(at(13, 7)) == "Battery discharges until 08:00, when power costs up to 160 öre.")
    }

    /// Too long for its two lines, the sentence drops its later clauses,
    /// one at a time, never ending in "…": the next thing alone, then
    /// without where it leaves the battery, then without its reason.
    @Test func theSentenceHasShorterFormsThatDropLaterClauses() {
        let entry = glance.night()
        let m = PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar)
        #expect(m.nextShorter == [
            "Battery discharges until 21:15, when power costs up to 160 öre.",
            "Battery discharges until 21:15.",
        ])
        // A level that is news is the second thing to go.
        let last = PlanGlance.live(withLevels(), nowMs: at(13, 6, 5), calendar: calendar)
        #expect(last.nextText == "Battery discharges until 08:00, when power costs up to 160 öre, and leaves 52\u{00A0}%.")
        #expect(last.nextShorter == [
            "Battery discharges until 08:00, when power costs up to 160 öre.",
            "Battery discharges until 08:00.",
        ])
        // Each form is shorter than the one before.
        for t in stride(from: at(12, 20), to: at(13, 8), by: 15 * 60_000) {
            let n = PlanGlance.live(entry, nowMs: t, calendar: calendar)
            let forms = [n.nextText] + n.nextShorter
            #expect(zip(forms, forms.dropFirst()).allSatisfy { $0.count > $1.count }, "\(forms)")
            #expect(forms.allSatisfy { !$0.hasSuffix("…") })
        }
        // A sentence about no plan has nothing to drop.
        #expect(PlanGlance.waiting(entry, nowMs: at(12, 20), calendar: calendar).nextShorter.isEmpty)
    }

    @Test func anOldPlanNeverSaysUntil() {
        let m = PlanGlance.kept(glance.night(), readAtMs: at(12, 18), nowMs: at(12, 20, 5), calendar: calendar)
        #expect(m.state == .old)
        #expect(m.nextText == "Battery discharges 20:05–21:15, when power costs up to 160 öre. Then charges 22:00 for 70.0 öre.")
    }

    /// Each reason says what drives the move; one with nothing to show
    /// leaves the clause bare.
    @Test func theReasonIsWhatDrivesTheMove() {
        let entry = glance.night()
        let clock = Clock(calendar: calendar)
        func said(_ kind: PlanGlance.Kind, _ reason: String, from: Double = at(12, 22), to: Double = at(12, 23)) -> String {
            let e = PlanGlance.Event(kind: kind, startMs: from, endMs: to, reason: reason)
            return PlanGlance.clause(e, entry: entry, from: at(12, 20), clock: clock, ongoingIsNow: true).plain
        }
        #expect(said(.charge, "solar_surplus") == "Battery charges 22:00–23:00 from spare sun.")
        #expect(said(.discharge, "export_paid") == "Battery discharges 22:00–23:00, as selling pays.")
        #expect(said(.discharge, "peak_shaving") == "Battery discharges 22:00–23:00 to hold the grid limit.")
        #expect(said(.charge, "cheap_import", from: at(13, 2), to: at(13, 4)) == "Battery charges 02:00–04:00 for 30.0 öre.")
        // No price under it: no reason with a number.
        #expect(said(.discharge, "expensive_import", from: at(14, 2), to: at(14, 3)) == "Battery discharges 02:00–03:00.")
        var paid = entry
        paid.prices = paid.prices.map { PriceSlot(startMs: $0.startMs, durationMs: $0.durationMs, spotMinor: -20, totalMinor: -5) }
        let e = PlanGlance.Event(kind: .charge, startMs: at(12, 22), endMs: at(12, 23), reason: "cheap_import")
        #expect(PlanGlance.clause(e, entry: paid, from: at(12, 20), clock: clock, ongoingIsNow: true).plain == "Battery charges 22:00–23:00, when you are paid to use power.")
    }

    /// Under the dial: the battery's next two moves and the car's charge, in
    /// order, each with its verb marked for its colour.
    @Test func theStoryUnderTheDial() {
        let m = PlanGlance.live(glance.night(), nowMs: at(12, 20, 5), calendar: calendar)
        #expect(m.story.map(\.kind) == [.discharge, .charge, .car])
        #expect(m.story.map(\.plain) == [
            "Battery discharges until 21:15, when power costs up to 160 öre.",
            "Battery charges 22:00–23:30 for 70.0 öre.",
            "Car charges 01:00–04:45, to 80\u{00A0}%.",
        ])
        #expect(m.story[0].parts == ["Battery ", "discharges", " until 21:15, when power costs up to 160 öre."])
        // Nothing to tell before the box has answered.
        #expect(PlanGlance.waiting(glance.night(), nowMs: at(12, 20), calendar: calendar).story.isEmpty)
    }

    @Test func theSentenceBeforeAndWithoutAPlan() {
        var entry = glance.night()
        #expect(PlanGlance.waiting(entry, nowMs: at(12, 20), calendar: calendar).nextText == "Reading the plan from your box…")
        entry.battery = []
        entry.charges = []
        #expect(PlanGlance.live(entry, nowMs: at(12, 20), calendar: calendar).nextText == "Nothing planned for 12 hours")
        entry.battery = nil
        #expect(PlanGlance.live(entry, nowMs: at(12, 20), calendar: calendar).nextText == "No plan from your box yet")
        entry.boxStale = true
        entry.battery = glance.night().battery
        #expect(PlanGlance.live(entry, nowMs: at(12, 20), calendar: calendar).nextText == "Your box couldn't plan ahead · it runs on safe defaults")
    }

    /// The box starts its plan the moment it makes it, so the first slot
    /// begins inside the quarter running now. That quarter still says what
    /// the battery does.
    @Test func theQuarterRunningNowReadsAPlanMadeInsideIt() {
        var entry = glance.night()
        let made = at(12, 20, 7)
        entry.battery = entry.battery.map { slots in
            [PlanEntry.Slot(startMs: made, durationMs: at(12, 20, 15) - made, batteryW: -1_800, reason: "expensive_import")] + slots.dropFirst()
        }
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 7), calendar: calendar), hasCar: true)
        #expect(s.battery[0] == .gives)
        #expect(s.readouts[0] == "20:00 · 160 öre · discharges")
        #expect(s.batteryRuns.first == .init(first: 0, count: 5, value: .gives))
    }

    // MARK: Where the plan leaves the battery

    /// `night()` with levels: 80 % falling to 62 % by 21:15, rising to 100 %
    /// by 23:30, waiting, then falling to 52 % by 08:00.
    func withLevels() -> PlanEntry {
        var entry = glance.night()
        var level = 80.0
        entry.battery = entry.battery?.map { s in
            var s = s
            level = s.batteryW > 100 ? min(100, level + 7) : (s.batteryW < -100 ? max(20, level - (s.startMs >= at(13, 6) ? 6 : 3.6)) : level)
            s.levelPct = level
            return s
        }
        return entry
    }

    @Test func aFingerReadsWhereTheBatteryIs() {
        let entry = withLevels()
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        #expect(s.readouts[0] == "20:00 · 160 öre · discharges · 76\u{00A0}%")
        #expect(s.readouts[13] == "23:15 · 70 öre · charges · 100\u{00A0}%")
    }

    /// Under the dial each battery move says where it leaves the battery;
    /// on Now only when that is the news: the lowest point ahead, or full.
    @Test func theLevelIsSaidWhereItMatters() {
        let entry = withLevels()
        let m = PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar)
        #expect(m.story.map(\.plain) == [
            "Battery discharges until 21:15, when power costs up to 160 öre, and leaves 62\u{00A0}%.",
            "Battery charges 22:00–23:30 for 70.0 öre, and reaches 100\u{00A0}%.",
            "Car charges 01:00–04:45, to 80\u{00A0}%.",
        ])
        // 62 % is not the lowest ahead (52 % by 08:00), so Now leaves it out.
        #expect(m.nextText == "Battery discharges until 21:15, when power costs up to 160 öre. Then charges 22:00 for 70.0 öre.")
        // Filling up is news.
        #expect(PlanGlance.live(entry, nowMs: at(12, 22, 5), calendar: calendar).nextText.hasPrefix("Battery charges until 23:30 for 70.0 öre, and reaches 100\u{00A0}%."))
        // So is the run that empties it to the lowest point ahead.
        #expect(PlanGlance.live(entry, nowMs: at(13, 6, 5), calendar: calendar).nextText == "Battery discharges until 08:00, when power costs up to 160 öre, and leaves 52\u{00A0}%.")
        // The lanes' ghost line: one point at each slot's end ahead.
        #expect(m.levels.first == PlanGlance.LevelPoint(ms: at(12, 20, 15), pct: 76.4))
        #expect(m.levels.count == 49)
        // A plan with no levels says nothing about them.
        #expect(PlanGlance.live(glance.night(), nowMs: at(12, 20, 5), calendar: calendar).levels.isEmpty)
    }

    /// A quarter the market has not priced is a stub, never a level.
    @Test func unpricedQuartersAreStubs() {
        var entry = glance.night()
        entry.prices = entry.prices.filter { $0.startMs < at(13, 4) }
        let s = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        // 04:00 is quarter 32; the window runs to 08:00.
        #expect(s.pending == [.init(first: 32, count: 16, value: true)])
        #expect(s.minor[31] != nil && s.minor[32] == nil)
        #expect(strip(at: at(12, 20, 5)).pending.isEmpty)
    }

    // MARK: What a new plan moved

    /// `night()` with the charging moved from 22:00 to 02:00.
    func movedCharge() -> PlanEntry {
        var entry = glance.night()
        entry.battery = entry.battery?.map { s in
            var s = s
            if s.startMs >= at(12, 22) && s.startMs < at(12, 23, 30) { s.batteryW = 40 }
            if s.startMs >= at(13, 2) && s.startMs < at(13, 3, 30) { s.batteryW = 3_000 }
            return s
        }
        return entry
    }

    @Test func aNewPlanSaysWhatItMoved() {
        let old = glance.night(), new = movedCharge()
        #expect(PlanGlance.moved(from: old, to: new, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: charges 02:00 instead of 22:00.")
        // Nothing a person would see moved: nothing to say.
        #expect(PlanGlance.moved(from: old, to: old, atMs: at(12, 20, 5), calendar: calendar) == nil)
        // A move that is new, or gone.
        var none = old
        none.charges = []
        #expect(PlanGlance.moved(from: none, to: old, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: car charges 01:00.")
        #expect(PlanGlance.moved(from: old, to: none, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: no longer car charges 01:00.")
    }

    /// At 20:05 the battery is discharging, so that run starts now in
    /// both plans. The morning's run is the one that moved, and the line
    /// says so (the demo at 08:00: a bolder style moved the evening's run
    /// from 16:15 to 16:00 and nothing said it).
    @Test func aLaterRunThatMovedIsSaidToo() {
        let old = glance.night()
        func discharging(_ from: Double, _ to: Double) -> PlanEntry {
            var entry = old
            entry.battery = entry.battery?.map { s in
                var s = s
                if s.startMs >= from && s.startMs < to { s.batteryW = -1_500 }
                return s
            }
            return entry
        }
        let earlier = discharging(at(13, 5, 30), at(13, 6))
        #expect(PlanGlance.moved(from: old, to: earlier, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: discharges 05:30 instead of 06:00.")
        #expect(PlanGlance.moved(from: earlier, to: old, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: discharges 06:00 instead of 05:30.")
        // A run added after the one under way is new; the one under way
        // and the morning's stayed.
        let added = discharging(at(13, 3), at(13, 3, 30))
        #expect(PlanGlance.moved(from: old, to: added, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: discharges 03:00.")
        #expect(PlanGlance.moved(from: added, to: old, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: no longer discharges 03:00.")
    }

    /// A run that starts as before and ends at another time moved too (the
    /// demo on 15 September at 14:00: a bolder style ran the evening's
    /// discharge to 21:30 instead of 21:00). An end past the twelve hours
    /// is not on screen, so it says nothing.
    @Test func aRunThatEndsAtAnotherTimeIsSaid() {
        func night(dischargingFrom from: Double, to: Double) -> PlanEntry {
            var entry = glance.night()
            entry.battery = entry.battery?.map { s in
                var s = s
                if s.startMs >= from && s.startMs < to { s.batteryW = -1_500 }
                return s
            }
            return entry
        }
        let old = glance.night()
        // The run under way, 20:00–21:15, now runs to 21:45.
        let longer = night(dischargingFrom: at(12, 21, 15), to: at(12, 21, 45))
        #expect(PlanGlance.moved(from: old, to: longer, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: discharges until 21:45 instead of 21:15.")
        #expect(PlanGlance.moved(from: longer, to: old, atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: discharges until 21:15 instead of 21:45.")
        // The morning's run ends 08:15 or 08:30, both after 08:05, where
        // the twelve hours from 20:05 end.
        let late = night(dischargingFrom: at(13, 8), to: at(13, 8, 15))
        let later = night(dischargingFrom: at(13, 8), to: at(13, 8, 30))
        #expect(PlanGlance.moved(from: late, to: later, atMs: at(12, 20, 5), calendar: calendar) == nil)
    }

    /// Two cars that start together and end apart are two runs, each held
    /// against its own: a plan that did not move says nothing (Codex on
    /// srcfl/ftw-app#184: both matched the first car, and the second read
    /// as ending an hour early).
    @Test func twoCarsThatStartTogetherKeepTheirOwnEnds() {
        func night(driveTo: Double) -> PlanEntry {
            var entry = glance.night()
            entry.charges = [
                PlanEntry.Charge(loadpointID: "garage", fromMs: at(13, 1), toMs: at(13, 3), energyWh: 22_000, targetPct: 80),
                PlanEntry.Charge(loadpointID: "drive", fromMs: at(13, 1), toMs: driveTo, energyWh: 33_000, targetPct: 80),
            ]
            return entry
        }
        let old = night(driveTo: at(13, 4))
        #expect(PlanGlance.moved(from: old, to: old, atMs: at(12, 20, 5), calendar: calendar) == nil)
        #expect(PlanGlance.moved(from: old, to: night(driveTo: at(13, 4, 30)), atMs: at(12, 20, 5), calendar: calendar) == "New plan 20:05: car charges until 04:30 instead of 04:00.")
    }

    /// Only the quarters a new plan changed cross-fade; a strip that moved
    /// on by a quarter is the clock, not a new plan.
    @Test func onlyTheMovedQuartersChange() {
        let a = PlanStrip.build(glance.night(), moment: PlanGlance.live(glance.night(), nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        let entry = movedCharge()
        let b = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 5), calendar: calendar), hasCar: true)
        #expect(b.moved(from: a) == Array(8..<14) + Array(24..<30))
        #expect(a.moved(from: a).isEmpty)
        let later = PlanStrip.build(entry, moment: PlanGlance.live(entry, nowMs: at(12, 20, 20), calendar: calendar), hasCar: true)
        #expect(later.moved(from: a).isEmpty)
    }
}
