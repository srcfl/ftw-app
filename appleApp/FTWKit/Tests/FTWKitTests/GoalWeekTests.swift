import Foundation
import Testing
@testable import FTWKit

/// A car's goals per weekday, as the Laddmål sheet edits them on a box that
/// lists `car.goals` (srcfl/ftw#2186): a goal per day or none, no day in
/// two, and one goal for next time alone kept beside the week: eight at
/// most.
@Suite struct GoalWeekTests {
    let weekdays = Car.Goal(targetPermille: 800, readyByMin: 420, days: 0b0011111, finishAtLimit: false)
    let weekend = Car.Goal(targetPermille: 600, readyByMin: 570, days: 0b1100000, finishAtLimit: false)
    let once = Car.Goal(targetPermille: 900, readyByMin: 360, days: 0, finishAtLimit: false)

    @Test func theListReadsAsDaysAndBack() {
        let week = GoalWeek([weekdays, weekend, once])
        #expect(week.days[0] == GoalWeek.Day(targetPermille: 800, readyByMin: 420))
        #expect(week.days[4] == week.days[0])
        #expect(week.days[6] == GoalWeek.Day(targetPermille: 600, readyByMin: 570))
        #expect(week.once == once)
        #expect(week.goals == [weekdays, weekend, once])
        // A box without the list: its one goal.
        let car = Car(id: "a", name: "A", goal: weekdays)
        #expect(GoalWeek(car: car).goals == [weekdays])
        #expect(GoalWeek([]).goals.isEmpty)
    }

    /// A day set apart becomes its own goal; days alike join again, in the
    /// order of their first weekday, the once goal last.
    @Test func setAndClearKeepTheBoxsShape() {
        var week = GoalWeek([weekdays, weekend, once])
        week.set([2], readyByMin: 480, targetPermille: 700)
        #expect(week.goals == [
            Car.Goal(targetPermille: 800, readyByMin: 420, days: 0b0011011, finishAtLimit: false),
            Car.Goal(targetPermille: 700, readyByMin: 480, days: 0b0000100, finishAtLimit: false),
            weekend,
            once,
        ])
        week.set([2], readyByMin: 420, targetPermille: 800)
        week.clear(GoalWeek.weekend)
        #expect(week.goals == [weekdays, once])
        #expect(week.first(GoalWeek.weekend) == nil)
        #expect(week.first([4, 1]) == GoalWeek.Day(targetPermille: 800, readyByMin: 420))
        // "To the car's limit" stays with its day.
        var limit = GoalWeek([Car.Goal(targetPermille: 1000, readyByMin: 420, days: 1, finishAtLimit: true)])
        limit.set([0], readyByMin: 450, targetPermille: 1000)
        #expect(limit.goals == [Car.Goal(targetPermille: 1000, readyByMin: 450, days: 1, finishAtLimit: true)])
    }

    /// "Only next time" (Fredrik, 5 Dec 2026): a goal for the next
    /// departure alone, beside the week, which stays as it was.
    @Test func aGoalForNextTimeLeavesTheWeek() {
        var week = GoalWeek([weekdays, weekend])
        week.setOnce(readyByMin: 390, targetPermille: 950)
        #expect(week.goals == [weekdays, weekend, Car.Goal(targetPermille: 950, readyByMin: 390, days: 0, finishAtLimit: false)])
        // A second one replaces the first.
        week.setOnce(readyByMin: 360, targetPermille: 900)
        #expect(week.goals == [weekdays, weekend, once])
        week.once = nil
        #expect(week.goals == [weekdays, weekend])
        // "To the car's limit" stays with it.
        var limit = GoalWeek([Car.Goal(targetPermille: 1000, readyByMin: 360, days: 0, finishAtLimit: true)])
        limit.setOnce(readyByMin: 420, targetPermille: 1000)
        #expect(limit.once == Car.Goal(targetPermille: 1000, readyByMin: 420, days: 0, finishAtLimit: true))
    }

    /// The clock's drag sets the next departure alone, as a once goal at
    /// that departure's time. A once goal runs at the next time of day it
    /// names, so it can stand only for a departure within a day; past that
    /// the drag is off.
    @Test func theDragIsAOnceGoalForTheNextDepartureAlone() {
        let zone = CarTextTests.stockholm, t = CarTextTests.t
        // Monday noon: Tuesday 07:00 is the next weekday departure.
        let next = CarsModel.onceGoal(for: weekdays, permille: 900, nowMs: t, zone: zone)
        #expect(next == Car.Goal(targetPermille: 900, readyByMin: 420, days: 0, finishAtLimit: false))
        #expect(GoalWeek.nextMs(next!, nowMs: t, zone: zone) == GoalWeek.nextMs(weekdays, nowMs: t, zone: zone))
        // Saturday 09:30 is five days off: a once goal at 09:30 would run
        // on Tuesday.
        #expect(CarsModel.onceGoal(for: weekend, permille: 700, nowMs: t, zone: zone) == nil)
        // A once goal moves as itself.
        #expect(CarsModel.onceGoal(for: once, permille: 700, nowMs: t, zone: zone)?.targetPermille == 700)
    }

    @Test func whatTheBoxRefusesIsSaidFirst() {
        AppWords.$language.withValue(.en) {
            #expect(GoalWeek.fault([weekdays, weekend, once]) == nil)
            // Seven days of their own and a goal for next time: the most a car keeps.
            let week = (0..<7).map { Car.Goal(targetPermille: 800, readyByMin: 420 + $0, days: 1 << $0, finishAtLimit: false) }
            #expect(GoalWeek.fault(week + [once]) == nil)
            #expect(GoalWeek.fault(week + [once, once]) == "A car keeps at most eight goals.")
            #expect(GoalWeek.fault([weekdays, Car.Goal(targetPermille: 500, readyByMin: 0, days: 1, finishAtLimit: false)]) == "A day can have one goal.")
            #expect(GoalWeek.fault([once, once]) == "Only one goal can be for next time.")
            #expect(GoalWeek.fault([Car.Goal(targetPermille: 800, readyByMin: 1440, days: 1, finishAtLimit: false)]) == "Choose a valid ready time.")
            #expect(GoalWeek.fault([Car.Goal(targetPermille: 50, readyByMin: 0, days: 1, finishAtLimit: false)]) == "Choose a charge target from 10 to 100 %.")
            #expect(GoalWeek.fault([Car.Goal(targetPermille: 0, readyByMin: 0, days: 1, finishAtLimit: true)]) == nil)
        }
    }

    /// The op's own keys, the level as a fraction; a once goal has no days.
    @Test func theListGoesOnTheWireInTheOpsKeys() {
        let wire = GoalWeek.wire([weekdays, Car.Goal(targetPermille: 1000, readyByMin: 0, days: 0, finishAtLimit: true)])
        #expect(wire == .array([
            .map([("target", .number(0.8)), ("ready_by_min", .int(420)), ("days", .int(31))]),
            .map([("target", .number(1)), ("ready_by_min", .int(0)), ("finish_at_limit", .bool(true))]),
        ]))
    }

    @Test func theWordsOfTheSheet() {
        AppWords.$language.withValue(.en) {
            #expect(GoalWeek.range(GoalWeek.weekdays) == "MON–FRI")
            #expect(GoalWeek.range(GoalWeek.all) == "EVERY DAY")
            #expect(GoalWeek.range([2, 0]) == "MON, WED")
            #expect(GoalWeek.range([0, 1, 3, 4, 5]) == "MON, TUE, THU–SAT")
            #expect(GoalWeek.range([]) == "NO DAY CHOSEN")
            #expect(GoalWeek.line(weekdays) == "80\u{00A0}% by 07:00")
            #expect(GoalWeek.line(Car.Goal(targetPermille: 0, readyByMin: 420, days: 0, finishAtLimit: true)) == "The car's limit by 07:00")
            let zone = CarTextTests.stockholm, t = CarTextTests.t
            #expect(GoalWeek.day(t + 3_600_000, nowMs: t, zone: zone) == "today")
            #expect(GoalWeek.day(t + 20 * 3_600_000, nowMs: t, zone: zone) == "tomorrow Tuesday")
            #expect(GoalWeek.day(t + 2 * 86_400_000, nowMs: t, zone: zone) == "Wednesday")
            #expect(GoalWeek.day(t + 10 * 86_400_000, nowMs: t, zone: zone) == "22 Oct")
            // Monday noon: the weekday goal is next at 07:00 tomorrow.
            #expect(GoalWeek.nextMs(weekdays, nowMs: t, zone: zone) == t + 19 * 3_600_000)
            // The goal card names a goal for that departure alone.
            #expect(GoalWeek.departure(weekdays, ms: t + 19 * 3_600_000, nowMs: t, zone: zone) == "tomorrow Tuesday")
            #expect(GoalWeek.departure(once, ms: t + 18 * 3_600_000, nowMs: t, zone: zone) == "tomorrow Tuesday · only next time")
        }
        AppWords.$language.withValue(.sv) {
            #expect(GoalWeek.range(GoalWeek.weekdays) == "MÅN–FRE")
            #expect(GoalWeek.line(weekdays) == "80\u{00A0}% till 07:00")
            #expect(GoalWeek.day(CarTextTests.t + 20 * 3_600_000, nowMs: CarTextTests.t, zone: CarTextTests.stockholm) == "i morgon tisdag")
            #expect(GoalWeek.departure(once, ms: CarTextTests.t + 18 * 3_600_000, nowMs: CarTextTests.t, zone: CarTextTests.stockholm) == "i morgon tisdag · bara nästa gång")
        }
    }
}

/// The car's clock on the Charging tab: what its middle says the car does
/// now, and what the charger says beyond it.
@Suite struct CarClockTests {
    func lp(_ json: String) throws -> Loadpoint { Loadpoint(try JSON(parsing: Array(json.utf8))) }

    @Test func theMiddleSaysWhatTheCarDoesNow() throws {
        #expect(LoadpointsModel.clockNow(nil, livePowerW: nil) == .unplugged)
        #expect(LoadpointsModel.clockNow(try lp(#"{"id":"a","plugged_in":false}"#), livePowerW: 7_000) == .unplugged)
        #expect(LoadpointsModel.clockNow(try lp(#"{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":0,"manual":{"state":"paused"}}"#), livePowerW: nil) == .paused)
        #expect(LoadpointsModel.clockNow(try lp(#"{"id":"a","plugged_in":true}"#), livePowerW: 7_400) == .charging)
        // The charger's figure alone, with no live reading, never says
        // charging.
        #expect(LoadpointsModel.clockNow(try lp(#"{"id":"a","plugged_in":true,"current_power_w":7400}"#), livePowerW: nil) == .waits)
        #expect(LoadpointsModel.clockNow(try lp(#"{"id":"a","plugged_in":true,"current_power_w":7400}"#), livePowerW: 30) == .waits)
    }

    /// Never fake live: the stream's EV field wins while it is live, at
    /// 0 W too, over a charger figure under a minute old; the charger's
    /// figure is live only while its read stands.
    @Test func theCarsPowerIsLiveOnlyFromALiveReading() throws {
        let seven = try lp(#"{"id":"a","plugged_in":true,"current_power_w":7000}"#)
        let a = LoadpointsModel.carPower(seven, chargers: 1, streamW: 0, streamLive: true, readLive: true)
        #expect(a.watts == 0 && a.live)
        #expect(LoadpointsModel.clockNow(seven, livePowerW: a.live ? a.watts : nil) == .waits)
        // The stream is quiet: the charger's figure, as live as its read.
        let b = LoadpointsModel.carPower(seven, chargers: 1, streamW: 0, streamLive: false, readLive: false)
        #expect(b.watts == 7_000 && !b.live)
        #expect(LoadpointsModel.clockNow(seven, livePowerW: b.live ? b.watts : nil) == .waits)
        let c = LoadpointsModel.carPower(seven, chargers: 1, streamW: nil, streamLive: false, readLive: true)
        #expect(c.watts == 7_000 && c.live)
        // Two chargers share the stream's field: each its own figure.
        let d = LoadpointsModel.carPower(seven, chargers: 2, streamW: 11_000, streamLive: true, readLive: false)
        #expect(d.watts == 7_000 && !d.live)
    }

    /// The clock already says plugged in, charging or waiting; the line
    /// under it speaks only when something is off.
    @Test func theChargerSpeaksOnlyWhenSomethingIsOff() throws {
        let unplugged = try lp(#"{"id":"a","plugged_in":false}"#)
        let charging = try lp(#"{"id":"a","plugged_in":true,"current_power_w":7400}"#)
        let waits = try lp(#"{"id":"a","plugged_in":true}"#)
        let declined = try lp(#"{"id":"a","plugged_in":true,"charging_declined":true}"#)
        let meter = try lp(#"{"id":"a","plugged_in":true,"commanded_known":true,"commanded_reason":"site_meter_stale"}"#)
        let fuse = try lp(#"{"id":"a","plugged_in":true,"commanded_known":true,"commanded_w":0,"commanded_reason":"fuse_limit"}"#)
        let unconfirmed = try lp(#"{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":0,"manual_restore_unconfirmed":true,"manual":{"state":"paused"}}"#)
        let hold = try lp(#"{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":11000,"current_power_w":11000,"manual":{"state":"charging"}}"#)
        AppWords.$language.withValue(.en) {
            #expect(EVText.statusNote(unplugged) == nil)
            #expect(EVText.statusNote(charging) == nil)
            #expect(EVText.statusNote(waits) == nil)
            #expect(EVText.statusNote(declined) == "The car stopped asking for power.")
            #expect(EVText.statusNote(meter) == "Paused for safety: the electricity meter is not reporting.")
            #expect(EVText.statusNote(fuse) == "Paused by the main fuse. It resumes on its own.")
            #expect(EVText.statusNote(unconfirmed) == "Charging waits for a choice. FTW could not confirm the charger.")
            #expect(EVText.statusNote(hold) != nil)
        }
    }
}
