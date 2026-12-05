import Foundation
import Testing
@testable import FTWKit
@testable import FTWDemo
import FTWShared

/// History's Week and Month (HannesB, 21 Nov 2026): the days on the
/// household's clock, the box's daily rows as each node's figures, today
/// as so far, the month's steps, and the closed days kept and never asked
/// for again.
@Suite struct HistoryPeriodTests {
    static let zone = TimeZone(identifier: "Europe/Stockholm")!
    static var calendar: Calendar { EVText.calendar(zone) }

    static func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12, _ min: Int = 0) -> Double {
        calendar.date(from: DateComponents(year: y, month: m, day: d, hour: h, minute: min))!.timeIntervalSince1970 * 1000
    }

    /// A week is a calendar week, Monday to Sunday (HannesB's design,
    /// Fredrik 5 Dec 2026), its days after today not begun. The week the
    /// clocks went back: 25 October is 25 hours long, so the next midnight
    /// is where the box puts it.
    @Test func aWeekIsSevenLocalDaysAndTheDayTheClocksChangeKeepsItsLength() {
        let wednesday = Self.at(2026, 10, 28)
        let this = HistoryPeriod.week(nowMs: wednesday, calendar: Self.calendar)
        #expect(this.days.map(\.key) == ["2026-10-26", "2026-10-27", "2026-10-28", "2026-10-29", "2026-10-30", "2026-10-31", "2026-11-01"])
        #expect(this.todayIndex == 2)
        #expect(this.begun.count == 3)
        #expect(this.isOpen)
        #expect(this.weekNumber == 44)
        let p = HistoryPeriod.week(nowMs: wednesday, back: 1, calendar: Self.calendar)
        #expect(p.days.map(\.key) == (19...25).map { String(format: "2026-10-%02d", $0) })
        #expect(p.days.map { $0.lengthMs / 3_600_000 } == [24, 24, 24, 24, 24, 24, 25])
        #expect(p.days[0].startMs == Self.at(2026, 10, 19, 0))
        #expect(p.days[6].endMs == Self.at(2026, 10, 26, 0))
        #expect(zip(p.days, p.days.dropFirst()).allSatisfy { $0.endMs == $1.startMs })
        #expect(p.todayIndex == nil)
        #expect(p.begun.count == 7)
        // A Sunday is its week's last day, whatever day the locale starts on.
        var us = Self.calendar
        us.firstWeekday = 1
        #expect(HistoryPeriod.week(nowMs: Self.at(2026, 10, 25), calendar: us).days.first?.key == "2026-10-19")
        // Week 1 holds the year's first Thursday: 29 Dec 2025 starts it.
        #expect(HistoryPeriod.week(nowMs: Self.at(2026, 1, 1), calendar: Self.calendar).weekNumber == 1)
        #expect(HistoryPeriod.week(nowMs: Self.at(2026, 1, 1), calendar: Self.calendar).days.first?.key == "2025-12-29")
    }

    /// A month is its calendar days, all of them; a month that is over has
    /// no today, and one still to come is no period.
    @Test func aMonthIsItsCalendarDays() throws {
        let march = try #require(HistoryPeriod.month(MonthKey(year: 2026, month: 3), nowMs: Self.at(2026, 4, 10), calendar: Self.calendar))
        #expect(march.days.count == 31)
        #expect(march.days.first?.key == "2026-03-01")
        #expect(march.days.last?.key == "2026-03-31")
        #expect(march.days[28].lengthMs == 23 * 3_600_000)
        #expect(march.todayIndex == nil)
        #expect(march.begun.count == 31)
        #expect(!march.isOpen)

        let november = try #require(HistoryPeriod.month(MonthKey(year: 2026, month: 11), nowMs: Self.at(2026, 11, 21, 9, 41), calendar: Self.calendar))
        #expect(november.days.count == 30)
        #expect(november.todayIndex == 20)
        #expect(november.begun.count == 21)
        #expect(HistoryPeriod.month(MonthKey(year: 2026, month: 12), nowMs: Self.at(2026, 11, 21), calendar: Self.calendar) == nil)
    }

    @Test func aMonthStepsAcrossTheYearAndNeverPastTheEnds() {
        #expect(MonthKey(year: 2026, month: 1).adding(-1) == MonthKey(year: 2025, month: 12))
        #expect(MonthKey(year: 2026, month: 12).adding(1) == MonthKey(year: 2027, month: 1))
        #expect(MonthKey(year: 2026, month: 3).adding(-15) == MonthKey(year: 2024, month: 12))
        #expect(MonthKey("2026-11") == MonthKey(year: 2026, month: 11))
        #expect(MonthKey("2026-13") == nil)
        #expect(MonthKey(year: 2026, month: 2).description == "2026-02")

        let now = MonthKey(year: 2026, month: 11)
        #expect(MonthSteps.of(now, current: now, earliest: nil) == MonthSteps(back: true, forward: false))
        #expect(MonthSteps.of(now.adding(-1), current: now, earliest: nil) == MonthSteps(back: true, forward: true))
        #expect(MonthSteps.of(now.adding(-3), current: now, earliest: now.adding(-3)) == MonthSteps(back: false, forward: true))
    }

    @Test func thePeriodNamesItself() throws {
        let nov = Self.at(2026, 11, 21, 9, 41)
        let week = HistoryPeriod.week(nowMs: nov, calendar: Self.calendar)
        let month = try #require(HistoryPeriod.month(MonthKey(year: 2026, month: 11), nowMs: nov, calendar: Self.calendar))
        let october = try #require(HistoryPeriod.month(MonthKey(year: 2026, month: 10), nowMs: nov, calendar: Self.calendar))
        let older = try #require(HistoryPeriod.month(MonthKey(year: 2025, month: 10), nowMs: nov, calendar: Self.calendar))
        AppWords.$language.withValue(.en) {
            #expect(week.title(nowMs: nov, calendar: Self.calendar) == "WEEK 47 · 16–22 NOV")
            #expect(month.title(nowMs: nov, calendar: Self.calendar) == "NOVEMBER 2026")
            #expect(october.title(nowMs: nov, calendar: Self.calendar) == "OCTOBER 2026")
            #expect(older.title(nowMs: nov, calendar: Self.calendar) == "OCTOBER 2025")
            #expect(week.axis(calendar: Self.calendar).map(\.text) == ["M", "T", "W", "T", "F", "S", "S"])
            #expect(month.axis(calendar: Self.calendar).map(\.text) == ["1", "8", "15", "22", "29"])
            #expect(HistorySpan.allCases.map(\.label) == ["Day", "Week", "Month", "Year"])
        }
        AppWords.$language.withValue(.sv) {
            #expect(week.title(nowMs: nov, calendar: Self.calendar) == "VECKA 47 · 16–22 NOV")
            #expect(october.title(nowMs: nov, calendar: Self.calendar) == "OKTOBER 2026")
            #expect(week.axis(calendar: Self.calendar).map(\.text) == ["M", "T", "O", "T", "F", "L", "S"])
            #expect(HistorySpan.allCases.map(\.label) == ["Dag", "Vecka", "Månad", "År"])
        }
    }

    // MARK: The box's rows

    /// Core's fields, a missing flow as null, and its coverage.
    @Test func theBoxsRowsAreReadAsItGaveThem() throws {
        let wire: JSON = ["days": [
            ["day": "2026-11-20", "import_wh": 6_100, "export_wh": 2_400, "pv_wh": 11_800, "bat_charged_wh": 4_200, "bat_discharged_wh": 3_900,
             "load_wh": 15_500, "coverage_ms": 86_400_000, "period_ms": 86_400_000, "history_quality": "complete"],
            ["day": "2026-11-21", "import_wh": 900, "export_wh": 0, "pv_wh": .null, "bat_charged_wh": 0, "bat_discharged_wh": 1_100,
             "load_wh": 2_000, "coverage_ms": 20_000_000, "period_ms": 34_860_000, "history_quality": "incomplete"],
            ["day": "nonsense"],
        ], "tz": "Europe/Stockholm"]
        let rows = DayEnergy.rows(wire)
        #expect(rows.map(\.day) == ["2026-11-20", "2026-11-21"])
        let a = rows[0], b = rows[1]
        #expect(a.flow(.solar)! == (11_800, 0))
        #expect(a.flow(.home)! == (15_500, 0))
        #expect(a.flow(.battery)! == (4_200, 3_900))
        #expect(a.flow(.grid)! == (6_100, 2_400))
        #expect(a.flow(.car) == nil)
        #expect(!a.withGaps)
        #expect(b.flow(.solar) == nil)
        #expect(b.withGaps)
        #expect(!b.empty)
        #expect(DayEnergy(day: "2026-11-01").empty)
        #expect(DayEnergy(day: "2026-11-01", loadWh: 1, quality: "balance_mismatch").withGaps)
        // A box from before coverage names no gaps.
        #expect(!DayEnergy(day: "2026-11-01", loadWh: 1).withGaps)
    }

    /// The row sums what the box recorded, today so far among it, says
    /// the days it has no record of and the days with gaps, leaves the days
    /// still to come empty, and holds its shape while a day is on its way.
    @Test func aRowSumsTheRecordedDaysAndSaysTheRest() throws {
        let nov = Self.at(2026, 11, 21, 9, 41)
        let p = try #require(HistoryPeriod.month(MonthKey(year: 2026, month: 11), nowMs: nov, calendar: Self.calendar))
        var days = [String: DayEnergy]()
        for d in p.begun { days[d.key] = DayEnergy(day: d.key, importWh: 5_000, exportWh: 1_000, pvWh: 2_000, chargedWh: 3_000, dischargedWh: 2_500, loadWh: 9_000, coverageMs: d.lengthMs, periodMs: d.lengthMs) }
        days["2026-11-03"]?.pvWh = nil
        days["2026-11-04"]?.coverageMs = 0.5 * 86_400_000
        days["2026-11-21"]?.pvWh = 400
        AppWords.$language.withValue(.en) {
            let solar = PeriodRows.make(.solar, period: p, energy: { days[$0] }, car: { _ in nil }, problem: nil)
            #expect(solar.known)
            // 19 whole days at 2 kWh and today's 0.4 kWh.
            #expect(solar.line == "Made 38\u{00A0}kWh")
            #expect(solar.note == "1 day not recorded · 1 day with gaps")
            #expect(solar.bars.count == 30)
            #expect(solar.bars[2].kind == .unrecorded)
            #expect(solar.bars[3].kind == .gaps)
            #expect(solar.bars[20].kind == .soFar)
            #expect(solar.bars[20].inWh == 400)
            #expect(solar.bars[21...].allSatisfy { $0.kind == .ahead })
            #expect(solar.topWh == 2_000)

            let grid = PeriodRows.make(.grid, period: p, energy: { days[$0] }, car: { _ in nil }, problem: nil)
            #expect(grid.line == "Bought 105\u{00A0}kWh · sold 21\u{00A0}kWh")
            #expect(grid.note == "1 day with gaps")

            // The car from its ledger, a day at a time.
            let car = PeriodRows.make(.car, period: p, energy: { days[$0] }, car: { _ in 11_000 }, problem: nil)
            #expect(car.line == "Charged 231\u{00A0}kWh")
            #expect(car.note == nil)

            // A day on its way: the row's shape, never a smaller sum.
            var short = days
            short["2026-11-21"] = nil
            let waiting = PeriodRows.make(.home, period: p, energy: { short[$0] }, car: { _ in nil }, problem: nil)
            #expect(!waiting.known)
            #expect(waiting.bars[20].kind == .waiting)
            // With the box out of reach, what it gave stands, and the rest is said.
            let away = PeriodRows.make(.home, period: p, energy: { short[$0] }, car: { _ in nil }, problem: "Away.")
            #expect(away.known)
            #expect(away.line == "Used 180\u{00A0}kWh")
            #expect(away.note == "1 day with gaps · 1 day still to read")
            // Nothing at all: what happens now.
            let none = PeriodRows.make(.home, period: p, energy: { _ in nil }, car: { _ in nil }, problem: "Away.")
            #expect(none.line == "Away.")

            // A month the box holds nothing for.
            let empty = PeriodRows.make(.solar, period: p, energy: { DayEnergy(day: $0) }, car: { _ in nil }, problem: nil)
            #expect(empty.line == "Nothing recorded")
            #expect(empty.note == nil)
            // Nor did the car take nothing: the box recorded nothing.
            let emptyCar = PeriodRows.make(.car, period: p, energy: { DayEnergy(day: $0) }, car: { _ in 0 }, problem: nil)
            #expect(emptyCar.line == "Nothing recorded")
        }
        AppWords.$language.withValue(.sv) {
            let solar = PeriodRows.make(.solar, period: p, energy: { days[$0] }, car: { _ in nil }, problem: nil)
            #expect(solar.line == "Producerat 38\u{00A0}kWh")
            #expect(solar.note == "1 dag saknas · 1 dag med luckor")
            #expect(PeriodRows.days(3) == "3 dagar")
        }
    }

    /// The car's reads keep to whole local days: a run of 24-hour days is
    /// one read, the day the clocks change its own.
    @Test func theCarsDaysAreReadInRunsOfOneLength() {
        let p = HistoryPeriod.week(nowMs: Self.at(2026, 10, 28), back: 1, calendar: Self.calendar)
        let runs = PeriodEnergyModel.runs(p.days)
        #expect(runs.map { $0.map { String($0.key.suffix(2)) }.joined(separator: ",") } == ["19,20,21,22,23,24", "25"])
        let points: [JSON] = [
            ["flow": "vehicle_charge", "bucket_start_ms": .number(p.days[6].startMs), "energy_wh": 9_000, "quality": "measured"],
            ["flow": "vehicle_charge", "bucket_start_ms": .number(p.days[6].startMs + 3_600_000), "energy_wh": 1_000, "quality": "measured"],
            ["flow": "vehicle_charge", "bucket_start_ms": .number(p.days[5].startMs), "energy_wh": 5_000, "quality": "invalid"],
            ["flow": "grid_import", "bucket_start_ms": .number(p.days[5].startMs), "energy_wh": 5_000, "quality": "measured"],
        ]
        #expect(PeriodEnergyModel.carDays(points, days: p.days) == ["2026-10-25": 10_000])
    }

    @Test func savingsFollowTheSpan() {
        let now = MonthKey(year: 2026, month: 11)
        AppWords.$language.withValue(.en) {
            // A box that cannot name a month sums savings up to today alone.
            let past = SavingsGlance.history(.month, month: now.adding(-1), current: now, week: nil, monthSoFar: nil, monthsUnread: true, problem: nil, nowMs: Self.at(2026, 11, 21), currency: "SEK")
            #expect(past.reading.figure == "—")
            #expect(past.reading.word == "Saved in October")
            #expect(past.footer == "THE BOX COUNTS THIS MONTH ONLY")
            #expect(!past.placeholder)
            #expect(SavingsGlance.history(.week, month: now, current: now, week: nil, monthSoFar: nil, problem: nil, nowMs: 0, currency: "SEK").placeholder)
        }
    }
}

// MARK: The model

@MainActor
@Suite struct PeriodEnergyModelTests {
    func daily(_ w: ReturnRig) -> [String] {
        w.box.receivedQueries.filter { $0.hasPrefix("GET /api/energy/daily") }
    }

    func carReads(_ w: ReturnRig) -> [String] {
        w.box.receivedQueries.filter { $0.hasPrefix("GET /api/energy/history") }
    }

    /// The week asks for its seven days once, then for today alone, by the
    /// quarter hour, and never while nobody looks.
    @Test func theWeekAsksItsDaysOnceThenTodayAlone() async throws {
        // A Sunday: the calendar week is the last seven days.
        let w = ReturnRig(nowMs: CarTextTests.t + 6 * 86_400_000)
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.activate()
        await w.run(2_000)
        // Today is the tiles': nothing asked.
        #expect(daily(w).isEmpty)

        m.span = .week
        await w.run(2_000)
        #expect(daily(w) == ["GET /api/energy/daily days=7"])
        let p = try #require(m.period(nowMs: w.scheduler.nowMs))
        let row = AppWords.$language.withValue(.en) { m.row(.solar, period: p, nowMs: w.scheduler.nowMs) }
        #expect(row.known)
        #expect(row.bars.map(\.kind) == [.measured, .measured, .measured, .measured, .measured, .measured, .soFar])
        // Fresh figures say no time (HannesB and Fredrik, 29 Nov 2026).
        #expect(m.asOf(p, nowMs: w.scheduler.nowMs) == nil)

        // Away and back within the quarter: nothing new.
        m.deactivate()
        await w.run(60_000, step: 1_000)
        m.activate()
        await w.run(2_000)
        #expect(daily(w).count == 1)

        // Hours hidden ask nothing.
        m.deactivate()
        await w.run(2 * 3_600_000, step: 10_000)
        #expect(daily(w).count == 1)

        // Looking in a later quarter asks for today alone.
        m.activate()
        await w.run(2_000)
        #expect(daily(w) == ["GET /api/energy/daily days=7", "GET /api/energy/daily days=1"])
    }

    /// The car per day, from its ledger, in one bucket per day; again only
    /// for today once the rest are closed.
    @Test func theCarIsReadADayAtATime() async throws {
        let w = ReturnRig(nowMs: CarTextTests.t + 6 * 86_400_000)
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.withCar = true
        m.span = .week
        m.activate()
        await w.run(3_000)
        let reads = carReads(w)
        #expect(reads.count == 1)
        #expect(reads.first?.contains("bucket=1440m") == true)
        let p = try #require(m.period(nowMs: w.scheduler.nowMs))
        #expect(p.begun.allSatisfy { m.car[$0.key] != nil })
        // The demo car charges in the small hours.
        #expect(p.days.dropLast().contains { (m.car[$0.key]?.value ?? 0) > 0 })
        let row = AppWords.$language.withValue(.en) { m.row(.car, period: p, nowMs: w.scheduler.nowMs) }
        #expect(row.known)
        #expect(row.line.hasPrefix("Charged "))

        m.deactivate()
        await w.run(20 * 60_000, step: 10_000)
        m.activate()
        await w.run(3_000)
        let today = p.days[6]
        #expect(carReads(w).last?.contains("since=\(Int64(today.startMs))") == true)
    }

    /// Back a month at a time by name, each asked once; a month the box holds
    /// nothing for is as far back as the arrows go.
    @Test func monthsStepBackToWhereTheBoxBegan() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .month
        m.activate()
        await w.run(2_000)
        // October so far, by days, as every box serves.
        #expect(daily(w) == ["GET /api/energy/daily days=12"])
        #expect(m.steps == MonthSteps(back: true, forward: false))

        m.step(-1)
        await w.run(2_000)
        #expect(daily(w).last == "GET /api/energy/daily month=2026-09")
        #expect(m.shownMonth == MonthKey(year: 2026, month: 9))
        let september = try #require(m.period(nowMs: w.scheduler.nowMs))
        AppWords.$language.withValue(.en) {
            let solar = m.row(.solar, period: september, nowMs: w.scheduler.nowMs)
            #expect(solar.note == "1 day not recorded")
            #expect(m.asOf(september, nowMs: w.scheduler.nowMs) == nil)
        }

        for _ in 0..<3 {
            m.step(-1)
            await w.run(2_000)
        }
        #expect(daily(w).suffix(3) == ["GET /api/energy/daily month=2026-08", "GET /api/energy/daily month=2026-07", "GET /api/energy/daily month=2026-06"])
        #expect(m.earliest == MonthKey(year: 2026, month: 6))
        #expect(m.steps.back == false)
        m.step(-1)
        #expect(m.shownMonth == MonthKey(year: 2026, month: 6))

        // A month whose days are all held closed asks nothing.
        let asked = daily(w).count
        m.step(1)
        m.step(1)
        await w.run(2_000)
        #expect(m.shownMonth == MonthKey(year: 2026, month: 8))
        #expect(daily(w).count == asked)

        // Leaving Month comes back to this month.
        m.span = .week
        m.span = .month
        #expect(m.shownMonth == MonthKey(year: 2026, month: 10))
    }

    /// A box from before Core 0.164 reads no month by name: the app asks
    /// for the days since the month began, as far as `?days=` reaches.
    @Test func aBoxThatCannotNameAMonthServesTheLastNinetyDays() async throws {
        let w = ReturnRig()
        w.box.readsMonths = false
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .month
        m.activate()
        await w.run(2_000)
        m.step(-1)
        await w.run(2_000)
        #expect(daily(w).suffix(2) == ["GET /api/energy/daily month=2026-09", "GET /api/energy/daily days=42"])
        let september = try #require(m.period(nowMs: w.scheduler.nowMs))
        #expect(september.days.allSatisfy { m.energy[$0.key] != nil })
        // 90 days back from 12 October is 15 July: August is the last whole month.
        #expect(m.earliest == MonthKey(year: 2026, month: 8))
        m.step(-1)
        await w.run(2_000)
        // Each month is asked by name again: one answer never settles what
        // the box can do.
        #expect(daily(w).suffix(2) == ["GET /api/energy/daily month=2026-08", "GET /api/energy/daily days=73"])
        #expect(m.steps.back == false)
    }

    /// 2 November 2026, 12:00 in Stockholm.
    static let november2: Double = 1_793_617_200_000

    /// Early in a month an old box's last seven days hold some of the month
    /// before. That is no month answer: the app asks by days instead.
    @Test func earlyInAMonthAnOldBoxsWeekIsNoMonth() async throws {
        let w = ReturnRig(nowMs: Self.november2)
        w.box.readsMonths = false
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .month
        m.activate()
        await w.run(2_000)
        m.step(-1)
        await w.run(2_000)
        #expect(daily(w) == ["GET /api/energy/daily days=2", "GET /api/energy/daily month=2026-10", "GET /api/energy/daily days=33"])
        let october = try #require(m.period(nowMs: w.scheduler.nowMs))
        #expect(october.days.allSatisfy { m.energy[$0.key] != nil })
        // 90 days back from 2 November is 5 August: September is the last whole month.
        #expect(m.earliest == MonthKey(year: 2026, month: 9))
    }

    /// A box that names months answers October with October, and nothing
    /// more is asked.
    @Test func aBoxThatNamesMonthsIsTakenAtItsWord() async throws {
        let w = ReturnRig(nowMs: Self.november2)
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .month
        m.activate()
        await w.run(2_000)
        m.step(-1)
        await w.run(2_000)
        #expect(daily(w) == ["GET /api/energy/daily days=2", "GET /api/energy/daily month=2026-10"])
        let october = try #require(m.period(nowMs: w.scheduler.nowMs))
        #expect(october.days.allSatisfy { m.energy[$0.key] != nil })
        #expect(m.reachFloor == nil)
        #expect(PeriodEnergyModel.isMonth([DayEnergy(day: "2026-10-31"), DayEnergy(day: "2026-11-01")], MonthKey(year: 2026, month: 10)) == false)
        #expect(PeriodEnergyModel.isMonth([], MonthKey(year: 2026, month: 10)) == false)
    }

    /// Under Week, today's bar is Today's figure: Used is the house without
    /// the car in both, as Core's tiles and daily ledger are, and every
    /// node's bar sums the same five minutes the tiles carry.
    @Test func todaysBarUnderWeekSaysWhatTodaySays() async throws {
        let w = ReturnRig(nowMs: CarTextTests.t + 6 * 86_400_000)
        w.dial()
        await w.run(3_000)
        w.home.nodes.history.activate()
        let m = w.home.nodes.periods
        m.withCar = true
        m.span = .week
        m.activate()
        await w.run(3_000)
        let p = try #require(m.period(nowMs: w.scheduler.nowMs))
        let today = try #require(p.days.last)
        for node in [EnergyNode.home, .solar, .battery, .grid] {
            let tiles = EnergyToday.sum(w.home.nodes.history.samples(node, fromMs: today.startMs), fromMs: today.startMs)
            let bar = try #require(m.row(node, period: p, nowMs: w.scheduler.nowMs).bars.last)
            #expect(bar.kind == .soFar)
            #expect(abs(bar.inWh - tiles.inWh) < 0.5, "\(node): \(bar.inWh) against \(tiles.inWh)")
            #expect(abs(bar.outWh - tiles.outWh) < 0.5, "\(node): \(bar.outWh) against \(tiles.outWh)")
            AppWords.$language.withValue(.en) {
                #expect(DayWords.line(node, tiles) == DayWords.line(node, EnergyToday(inWh: bar.inWh, outWh: bar.outWh, missingMs: 0)))
            }
        }
        // The car charged in the night, and Used holds none of it.
        let car = try #require(m.car[today.key]?.value)
        let used = EnergyToday.sum(w.home.nodes.history.samples(.home, fromMs: today.startMs), fromMs: today.startMs).inWh
        #expect(car > 10_000)
        #expect(used < car)
    }

    /// A second launch opens on the days kept, before the box says anything,
    /// and then asks for today alone.
    @Test func aSecondLaunchOpensOnTheKeptDays() async throws {
        let files = SealedFiles(directory: URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("ftw-periods-\(UUID().uuidString)"), store: MemoryStore())
        let first = ReturnRig(files: files, nowMs: CarTextTests.t + 6 * 86_400_000)
        first.dial()
        await first.run(3_000)
        first.home.nodes.periods.span = .week
        first.home.nodes.periods.activate()
        await first.run(3_000)
        let said = first.home.nodes.periods.energy
        #expect(said.count == 7)
        first.site.suspend()
        first.site.destroy()

        let second = ReturnRig(files: files, nowMs: first.scheduler.nowMs + 20 * 60_000)
        let m = second.home.nodes.periods
        #expect(m.energy == said)
        m.span = .week
        let p = try #require(m.period(nowMs: second.scheduler.nowMs))
        AppWords.$language.withValue(.en) {
            #expect(m.row(.home, period: p, nowMs: second.scheduler.nowMs).known)
            #expect(m.asOf(p, nowMs: second.scheduler.nowMs)?.hasPrefix("SAVED ON THIS PHONE · AS OF") == true)
        }
        m.activate()
        second.dial()
        await second.run(3_000)
        #expect(daily(second) == ["GET /api/energy/daily days=1"])
    }

    /// An older month just opened keeps its days, however many newer ones
    /// the file holds.
    @Test func theDaysOnScreenOutliveTheFilesLimit() {
        var held = [String: Held<Double>]()
        var c = HistoryPeriodTests.calendar
        c.timeZone = HistoryPeriodTests.zone
        let first = HistoryPeriodTests.at(2025, 1, 1)
        for i in 0..<450 { held[Savings.dayName(first + Double(i) * 86_400_000, calendar: c)] = Held(1, atMs: 0) }
        let january = HistoryPeriod.month(MonthKey(year: 2025, month: 1), nowMs: HistoryPeriodTests.at(2026, 4, 1), calendar: c)!
        let shown = Set(january.days.map(\.key))
        let kept = PeriodEnergyModel.pruned(held, keeping: shown)
        #expect(january.days.allSatisfy { kept[$0.key] != nil })
        #expect(kept.count == PeriodEnergyModel.keptDays + 31)
        // Without it, January would go.
        #expect(PeriodEnergyModel.pruned(held)["2025-01-15"] == nil)
    }

    @Test func theFileKeepsTheNewestDays() {
        var held = [String: Held<Double>]()
        var c = HistoryPeriodTests.calendar
        c.timeZone = HistoryPeriodTests.zone
        let first = HistoryPeriodTests.at(2025, 1, 1)
        for i in 0..<450 { held[Savings.dayName(first + Double(i) * 86_400_000, calendar: c)] = Held(1, atMs: 0) }
        let kept = PeriodEnergyModel.pruned(held)
        #expect(kept.count == PeriodEnergyModel.keptDays)
        #expect(kept.keys.min() == held.keys.sorted(by: >)[PeriodEnergyModel.keptDays - 1])
    }
}
