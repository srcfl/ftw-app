import Foundation
import Testing
@testable import FTWKit
@testable import FTWDemo
import FTWShared

/// History's Day and Week step back as Month does, a fresh figure says no
/// time, and a row keeps one height (HannesB, 29 Nov 2026).
@Suite struct HistoryStepsTests {
    static var calendar: Calendar { HistoryPeriodTests.calendar }
    static func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12, _ min: Int = 0) -> Double { HistoryPeriodTests.at(y, m, d, h, min) }

    /// A day back is its own midnight to midnight; a week back is the seven
    /// days that end a week before, over, with no today in it.
    @Test func aDayAndAWeekStepBackByTheCalendar() {
        let now = Self.at(2026, 11, 29, 14, 20)
        #expect(HistoryPeriod.day(nowMs: now, back: 0, calendar: Self.calendar).key == "2026-11-29")
        let thursday = HistoryPeriod.day(nowMs: now, back: 3, calendar: Self.calendar)
        #expect(thursday.key == "2026-11-26")
        #expect(thursday.startMs == Self.at(2026, 11, 26, 0))
        #expect(thursday.endMs == Self.at(2026, 11, 27, 0))
        // 25 October has 25 hours: a day back keeps its length.
        #expect(HistoryPeriod.day(nowMs: Self.at(2026, 10, 27), back: 2, calendar: Self.calendar).lengthMs == 25 * 3_600_000)

        let this = HistoryPeriod.week(nowMs: now, calendar: Self.calendar)
        let before = HistoryPeriod.week(nowMs: now, back: 1, calendar: Self.calendar)
        #expect(this.days.map(\.key).first == "2026-11-23")
        #expect(before.days.map(\.key) == (16...22).map { String(format: "2026-11-%02d", $0) })
        #expect(before.todayIndex == nil)
        #expect(!before.isOpen)
        #expect(before.id != this.id)
        AppWords.$language.withValue(.en) {
            #expect(before.title(nowMs: now, calendar: Self.calendar) == "WEEK 47 · 16–22 NOV")
            #expect(before.axis(calendar: Self.calendar).map(\.text) == ["M", "T", "W", "T", "F", "S", "S"])
            #expect(PeriodEnergyModel.dayTitle(back: 0, nowMs: now, calendar: Self.calendar) == "TODAY · SUN 29 NOV")
            #expect(PeriodEnergyModel.dayTitle(back: 1, nowMs: now, calendar: Self.calendar) == "YESTERDAY · SAT 28 NOV")
            #expect(PeriodEnergyModel.dayTitle(back: 3, nowMs: now, calendar: Self.calendar) == "THU 26 NOV")
        }
        AppWords.$language.withValue(.sv) {
            #expect(PeriodEnergyModel.dayTitle(back: 0, nowMs: now, calendar: Self.calendar) == "I DAG · SÖN 29 NOV")
            #expect(PeriodEnergyModel.dayTitle(back: 3, nowMs: now, calendar: Self.calendar) == "TOR 26 NOV")
            #expect(HistorySpan.today.label == "Dag")
        }
    }

    /// Back while the day before is in a month the box serves and within
    /// its two years; on until today.
    @Test func aDayStepsNoFurtherThanTheBoxServes() {
        let now = Self.at(2026, 11, 3)
        let october = MonthKey(year: 2026, month: 10)
        #expect(MonthSteps.of(daysBack: 0, step: 1, nowMs: now, earliest: nil, calendar: Self.calendar) == MonthSteps(back: true, forward: false))
        #expect(MonthSteps.of(daysBack: 2, step: 1, nowMs: now, earliest: october, calendar: Self.calendar) == MonthSteps(back: true, forward: true))
        // 1 October is the box's first month: its first day steps no further.
        let first = 33
        #expect(HistoryPeriod.day(nowMs: now, back: first, calendar: Self.calendar).key == "2026-10-01")
        #expect(MonthSteps.of(daysBack: first, step: 1, nowMs: now, earliest: october, calendar: Self.calendar).back == false)
        // A week whose week before ends in September stays.
        #expect(MonthSteps.of(daysBack: 28, step: 7, nowMs: now, earliest: october, calendar: Self.calendar).back == false)
        #expect(MonthSteps.of(daysBack: MonthSteps.reachDays, step: 1, nowMs: now, earliest: nil, calendar: Self.calendar).back == false)
    }

    static func row(_ day: String, _ saved: Double) -> Savings.Figures {
        Savings.Figures(day: day, priced: true, savedMinor: saved, actualMinor: 0, baselineMinor: saved,
                        boughtMinor: nil, soldMinor: nil, importWh: 0, exportWh: 0, pricedCoverage: 1)
    }

    static func month(_ m: Int, _ days: ClosedRange<Int>, saved: (Int) -> Double, asOfMs: Double) -> Stamped<Savings.Answer> {
        let key = String(format: "2026-%02d", m)
        let rows = days.map { row(String(format: "%@-%02d", key, $0), saved($0)) }
        return Stamped(Savings.Answer(days: rows, totals: nil, tz: "Europe/Stockholm", month: key), asOfMs: asOfMs, origin: .relay)
    }

    /// A day before today says its own saving, from the month that holds
    /// it; a week before says its days summed, against the week before it.
    @Test func savingsTellADayAndAWeekBefore() {
        let now = Self.at(2026, 12, 2, 10)
        let months = [
            "2026-11": Self.month(11, 1...30, saved: { $0 >= 23 ? 1_120 : 1_000 }, asOfMs: Self.at(2026, 12, 1, 1)),
            "2026-12": Self.month(12, 1...2, saved: { _ in 900 }, asOfMs: now),
        ]
        let current = MonthKey(year: 2026, month: 12)
        AppWords.$language.withValue(.en) {
            let day = HistoryPeriod.day(nowMs: now, back: 5, calendar: Self.calendar)
            let d = SavingsGlance.history(.today, month: current, current: current, day: day, week: nil, monthSoFar: nil, months: months, problem: nil, nowMs: now, currency: "SEK")
            #expect(d.reading.figure == "11.20")
            #expect(d.reading.word == "Saved Fri 27 Nov")
            #expect(d.footer == " ")
            // A month not here yet holds the shape.
            let early = SavingsGlance.history(.today, month: current, current: current, day: HistoryPeriod.day(nowMs: now, back: 40, calendar: Self.calendar),
                                              week: nil, monthSoFar: nil, months: months, problem: nil, nowMs: now, currency: "SEK")
            #expect(early.placeholder)

            // 23–29 Nov against 16–22 Nov: 12 % more.
            let week = HistoryPeriod.week(nowMs: Self.at(2026, 11, 29), calendar: Self.calendar)
            let w = SavingsGlance.history(.week, month: current, current: current, pastWeek: week, week: nil, monthSoFar: nil, months: months, problem: nil, nowMs: now, currency: "SEK")
            #expect(w.reading.figure == "78.40")
            #expect(w.reading.word == "Saved 23–29 Nov")
            #expect(w.compare == "12\u{00A0}% MORE THAN WEEK 47")
            #expect(w.footer == " ")
        }
    }

    /// The hero says when its figure is from only once it is old, or kept
    /// on this phone; yesterday's, asked once the day was over, never.
    @Test func theHeroSaysWhenOnlyOnceOld() {
        let now = Self.at(2026, 11, 29, 14, 20)
        let current = MonthKey(year: 2026, month: 11)
        func week(asOf: Double, cached: Bool = false) -> Stamped<Savings.Answer> {
            let rows = (23...29).map { Self.row(String(format: "2026-11-%02d", $0), 1_000) }
            let a = Savings.Answer(days: rows, totals: Self.row("", 7_000), tz: "Europe/Stockholm")
            return Stamped(a, asOfMs: asOf, origin: cached ? .cache : .relay)
        }
        AppWords.$language.withValue(.en) {
            func glance(_ span: HistorySpan, _ w: Stamped<Savings.Answer>) -> SavingsGlance {
                SavingsGlance.history(span, month: current, current: current, week: w, monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            }
            #expect(glance(.week, week(asOf: now - 5 * 60_000)).footer == " ")
            #expect(glance(.week, week(asOf: now - 20 * 60_000)).footer == "AS OF 14:00")
            #expect(glance(.week, week(asOf: now - 60_000, cached: true)).footer.hasPrefix("SAVED ON THIS PHONE"))
            // Hannes's "AS OF 09:25" beside yesterday's saving at 14:20.
            #expect(glance(.today, week(asOf: Self.at(2026, 11, 29, 9, 25))).footer == " ")
            #expect(glance(.today, week(asOf: Self.at(2026, 11, 29, 0, 5))).footer == "AS OF 00:05")
        }
    }

    /// A day before today tells its highest hour, from its own month.
    @Test func aDayBeforeTellsItsHighestHour() {
        let november = PeakRowTests.november
        AppWords.$language.withValue(.en) {
            let row = PeakRows.make(span: .today, period: nil, day: "2026-11-16", nowMs: Self.at(2026, 12, 2), calendar: Self.calendar) { $0.description == "2026-11" ? november : nil }
            #expect(row.line == "Highest hour 7.2\u{00A0}kW · 17–18")
            #expect(row.fee?.head == "PEAK FEE · NOVEMBER")
            let sunday = PeakRows.make(span: .today, period: nil, day: "2026-11-15", nowMs: Self.at(2026, 12, 2), calendar: Self.calendar) { _ in november }
            #expect(sunday.line == "Not counted that day")
            let none = PeakRows.make(span: .today, period: nil, day: "2026-11-20", nowMs: Self.at(2026, 12, 2), calendar: Self.calendar) { _ in november }
            #expect(none.line == "Nothing recorded")
        }
    }
}

@MainActor
@Suite struct HistoryStepsModelTests {
    func reads(_ w: ReturnRig, _ path: String) -> [String] {
        w.box.receivedQueries.filter { $0.hasPrefix("GET " + path) }
    }

    /// Day and Week step back and on; leaving a span goes back to its first.
    /// A week that is over is asked for by days while they reach it.
    @Test func dayAndWeekStepAndReset() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.activate()
        #expect(m.steps == MonthSteps(back: true, forward: false))
        m.step(-1)
        m.step(-1)
        #expect(m.dayBack == 2)
        #expect(m.steps.forward)
        m.step(1)
        #expect(m.dayBack == 1)
        m.span = .week
        #expect(m.dayBack == 0)
        m.step(-1)
        #expect(m.weekBack == 1)
        await w.run(3_000)
        let p = try #require(m.period(nowMs: w.scheduler.nowMs))
        #expect(!p.isOpen)
        // Monday 12 Oct: the week before began eight days ago.
        #expect(reads(w, "/api/energy/daily").last == "GET /api/energy/daily days=8")
        let home = AppWords.$language.withValue(.en) { m.row(.home, period: p, nowMs: w.scheduler.nowMs) }
        #expect(home.known)
        #expect(!home.bars.contains { $0.kind == .soFar })
        m.span = .month
        #expect(m.weekBack == 0)
    }

    /// A day before today comes from its own tiles, once: stepping away and
    /// back asks nothing again.
    @Test func aDayBeforeIsReadOnce() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let past = w.home.nodes.pastDay
        past.activate()
        let day = HistoryPeriod.day(nowMs: w.scheduler.nowMs, back: 3, calendar: w.home.nodes.periods.calendar)
        past.day = day
        await w.run(3_000)
        let asked = w.box.asks.filter { $0 == "hist.query" }.count
        #expect(asked >= 1)
        let solar = try #require(past.energy(.solar))
        #expect(solar.inWh > 0)
        #expect(past.samples(.home).count == 288)
        #expect(past.samples(.home).allSatisfy { $0.startMs >= day.startMs && $0.startMs < day.endMs })
        past.day = HistoryPeriod.day(nowMs: w.scheduler.nowMs, back: 4, calendar: w.home.nodes.periods.calendar)
        await w.run(3_000)
        past.day = day
        await w.run(20 * 60_000, step: 10_000)
        #expect(w.box.asks.filter { $0 == "hist.query" }.count == asked + 1)
        #expect(past.energy(.solar) == solar)
    }

    /// The week's figures say when they are from only once they are old.
    @Test func aPeriodSaysWhenOnlyOnceOld() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .week
        m.activate()
        await w.run(3_000)
        let p = try #require(m.period(nowMs: w.scheduler.nowMs))
        #expect(m.asOf(p, nowMs: w.scheduler.nowMs) == nil)
        m.deactivate()
        await w.run(16 * 60_000, step: 10_000)
        #expect(m.asOf(p, nowMs: w.scheduler.nowMs) != nil)
    }
}
