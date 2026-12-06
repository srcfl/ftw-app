import Foundation
import Testing
@testable import FTWKit
@testable import FTWDemo
import FTWShared

/// History's Year, its peak row and the savings held against the period
/// before (a community design, Fredrik, 29 Nov 2026).
@Suite struct HistoryYearTests {
    static var calendar: Calendar { HistoryPeriodTests.calendar }
    static func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12, _ min: Int = 0) -> Double { HistoryPeriodTests.at(y, m, d, h, min) }

    /// A year is its twelve months; this one runs, with the months after
    /// this one in it not begun, and one still to come is no period.
    @Test func aYearIsItsTwelveMonths() throws {
        let now = Self.at(2026, 11, 21)
        let y = try #require(HistoryPeriod.year(2026, nowMs: now, calendar: Self.calendar))
        #expect(y.days.map(\.key) == (1...12).map { String(format: "2026-%02d", $0) })
        #expect(y.days[0].startMs == Self.at(2026, 1, 1, 0))
        #expect(y.days[10].endMs == Self.at(2026, 12, 1, 0))
        #expect(zip(y.days, y.days.dropFirst()).allSatisfy { $0.endMs == $1.startMs })
        #expect(y.todayIndex == 10)
        #expect(y.begun.count == 11)
        #expect(y.isYear)
        #expect(y.months.count == 11)
        AppWords.$language.withValue(.en) {
            #expect(y.title(nowMs: now, calendar: Self.calendar) == "2026")
            #expect(y.axis(calendar: Self.calendar).map(\.text).joined() == "JFMAMJJASOND")
        }
        let last = try #require(HistoryPeriod.year(2025, nowMs: now, calendar: Self.calendar))
        #expect(last.todayIndex == nil)
        #expect(last.months.count == 12)
        #expect(AppWords.$language.withValue(.en) { last.title(nowMs: now, calendar: Self.calendar) } == "2025")
        #expect(HistoryPeriod.year(2027, nowMs: now, calendar: Self.calendar) == nil)
        #expect(MonthSteps.of(year: 2026, current: 2026, earliest: MonthKey(year: 2025, month: 6)) == MonthSteps(back: true, forward: false))
        #expect(MonthSteps.of(year: 2025, current: 2026, earliest: MonthKey(year: 2025, month: 6)) == MonthSteps(back: false, forward: true))
    }

    /// A month of days is one: each flow the sum of the days that have it,
    /// the recorded time summed, so a month recorded in part has gaps.
    @Test func aMonthIsTheSumOfItsDays() {
        let days = [
            DayEnergy(day: "2026-03-01", importWh: 10_000, exportWh: 0, pvWh: nil, loadWh: 9_000, coverageMs: 86_400_000, periodMs: 86_400_000),
            DayEnergy(day: "2026-03-02", importWh: 8_000, exportWh: 500, pvWh: 1_200, loadWh: 9_500, coverageMs: 0, periodMs: 86_400_000),
        ]
        let m = DayEnergy.summed("2026-03", days)
        #expect(m.day == "2026-03")
        #expect(m.importWh == 18_000)
        #expect(m.exportWh == 500)
        #expect(m.pvWh == 1_200)
        #expect(m.loadWh == 18_500)
        #expect(m.chargedWh == nil)
        #expect(m.withGaps)
    }

    @Test func savingsHoldTheWeekAgainstTheWeekBefore() {
        func row(_ day: Int, _ saved: Double) -> Savings.Figures {
            Savings.Figures(day: String(format: "2026-11-%02d", day), priced: true, savedMinor: saved, actualMinor: 0, baselineMinor: saved,
                            boughtMinor: nil, soldMinor: nil, importWh: 0, exportWh: 0, pricedCoverage: 1)
        }
        let days = (8...14).map { row($0, 1_000) } + (15...21).map { row($0, 1_120) }
        let fortnight = Stamped(Savings.Answer(days: days, totals: nil, tz: "Europe/Stockholm"), asOfMs: 0, origin: .relay)
        AppWords.$language.withValue(.en) {
            #expect(SavingsGlance.weekCompare(fortnight, money: SavingsMoney(currency: "SEK")) == "+12\u{00A0}% VS 8–14 NOV")
        }
        AppWords.$language.withValue(.sv) {
            #expect(SavingsGlance.weekCompare(fortnight, money: SavingsMoney(currency: "SEK")) == "+12\u{00A0}% MOT 8–14 NOV")
        }
        // Too few days, or a week before that saved under a unit, says nothing.
        #expect(SavingsGlance.weekCompare(Stamped(Savings.Answer(days: Array(days.suffix(7)), totals: nil, tz: nil), asOfMs: 0, origin: .relay), money: SavingsMoney(currency: "SEK")) == nil)
        let poor = (8...14).map { row($0, 10) } + (15...21).map { row($0, 1_120) }
        #expect(SavingsGlance.weekCompare(Stamped(Savings.Answer(days: poor, totals: nil, tz: nil), asOfMs: 0, origin: .relay), money: SavingsMoney(currency: "SEK")) == nil)
    }

    /// The month so far against the same days of the month before; a
    /// month that is over against the whole month before.
    @Test func savingsHoldTheMonthAgainstTheMonthBefore() {
        func row(_ m: Int, _ day: Int, _ saved: Double) -> Savings.Figures {
            Savings.Figures(day: String(format: "2026-%02d-%02d", m, day), priced: true, savedMinor: saved, actualMinor: 0, baselineMinor: saved,
                            boughtMinor: nil, soldMinor: nil, importWh: 0, exportWh: 0, pricedCoverage: 1)
        }
        let octDays = (1...31).map { row(10, $0, 1_000) }
        let october = Savings.Answer(days: octDays, totals: Savings.Figures.summed(octDays, weights: octDays.map { _ in 1 }), tz: "Europe/Stockholm", month: "2026-10")
        let novDays = (1...21).map { row(11, $0, 900) }
        let soFar = Savings.Answer(days: novDays, totals: Savings.Figures.summed(novDays, weights: novDays.map { _ in 1 }), tz: "Europe/Stockholm")
        let now = MonthKey(year: 2026, month: 11)
        AppWords.$language.withValue(.en) {
            #expect(SavingsGlance.monthCompare(soFar, before: october, month: now, now: now, money: SavingsMoney(currency: "SEK")) == "−10\u{00A0}% VS OCTOBER")
            let g = SavingsGlance.history(.month, month: now, current: now, week: nil, monthSoFar: Stamped(soFar, asOfMs: Self.at(2026, 11, 21), origin: .relay),
                                          months: ["2026-10": Stamped(october, asOfMs: Self.at(2026, 11, 21), origin: .relay)], problem: nil, nowMs: Self.at(2026, 11, 21), currency: "SEK")
            #expect(g.compare == "−10\u{00A0}% VS OCTOBER")
            // October, over, shows the box's own month, against September.
            let sepDays = (1...30).map { row(9, $0, 1_000) }
            let september = Savings.Answer(days: sepDays, totals: Savings.Figures.summed(sepDays, weights: sepDays.map { _ in 1 }), tz: "Europe/Stockholm", month: "2026-09")
            let past = SavingsGlance.history(.month, month: now.adding(-1), current: now, week: nil, monthSoFar: nil,
                                             months: ["2026-10": Stamped(october, asOfMs: 0, origin: .relay), "2026-09": Stamped(september, asOfMs: 0, origin: .relay)],
                                             problem: nil, nowMs: Self.at(2026, 11, 21), currency: "SEK")
            #expect(past.reading.known)
            #expect(past.reading.figure == "310")
            #expect(past.compare == "+3\u{00A0}% VS SEPTEMBER")
            #expect(past.reading.word == "Saved in October")
            #expect(g.reading.word == "Saved in November")
            // Before the month has come, its shape; on a box that cannot name
            // a month, the month says why there is no figure.
            #expect(SavingsGlance.history(.month, month: now.adding(-1), current: now, week: nil, monthSoFar: nil, problem: nil, nowMs: 0, currency: "SEK").placeholder)
            #expect(SavingsGlance.history(.month, month: now.adding(-1), current: now, week: nil, monthSoFar: nil, monthsUnread: true, problem: nil, nowMs: 0, currency: "SEK").footer == "THE BOX COUNTS THIS MONTH ONLY")
        }
    }

    /// A year is the sum of the box's months, each by name; until every
    /// month begun has come, its shape.
    @Test func aYearsSavingIsTheSumOfItsMonths() {
        func month(_ m: Int, _ saved: Double, priced: Bool = true) -> Stamped<Savings.Answer> {
            let days = (1...28).map {
                Savings.Figures(day: String(format: "2026-%02d-%02d", m, $0), priced: priced, savedMinor: saved / 28, actualMinor: 0, baselineMinor: saved / 28,
                                boughtMinor: nil, soldMinor: nil, importWh: 0, exportWh: 0, pricedCoverage: priced ? 1 : 0)
            }
            return Stamped(Savings.Answer(days: days, totals: Savings.Figures.summed(days, weights: days.map { _ in 1 }), tz: "Europe/Stockholm", month: String(format: "2026-%02d", m)), asOfMs: 0, origin: .relay)
        }
        let now = MonthKey(year: 2026, month: 3)
        var months = ["2026-01": month(1, 0, priced: false), "2026-02": month(2, 40_000)]
        AppWords.$language.withValue(.en) {
            #expect(SavingsGlance.history(.year, month: now, current: now, year: 2026, week: nil, monthSoFar: nil, months: months, problem: nil, nowMs: 0, currency: "SEK").placeholder)
            months["2026-03"] = month(3, 20_000)
            let g = SavingsGlance.history(.year, month: now, current: now, year: 2026, week: nil, monthSoFar: nil, months: months, problem: nil, nowMs: 0, currency: "SEK")
            #expect(g.reading.figure == "600")
            #expect(g.reading.word == "Saved this year")
            // The mean counts the months that are over and priced.
            #expect(g.compare == "FEB · MEAN 400\u{00A0}KR A MONTH")
            let old = SavingsGlance.history(.year, month: now, current: now, year: 2026, week: nil, monthSoFar: nil, months: [:], monthsUnread: true, problem: nil, nowMs: 0, currency: "SEK")
            #expect(old.reading.lines == ["Update FTW on your box to see the year."])
        }
    }
}

extension HistoryYearTests {
    /// A month of the box's own days, each saving `perDay`, whole or
    /// priced over `coverage` of its time.
    static func savedMonth(_ y: Int, _ m: Int, days: Int, perDay: Double, coverage: Double = 1) -> Stamped<Savings.Answer> {
        let rows = (1...days).map {
            Savings.Figures(day: String(format: "%04d-%02d-%02d", y, m, $0), priced: true, savedMinor: perDay, actualMinor: 0, baselineMinor: perDay,
                            boughtMinor: nil, soldMinor: nil, importWh: 0, exportWh: 0, pricedCoverage: coverage)
        }
        let answer = Savings.Answer(days: rows, totals: Savings.Figures.summed(rows, weights: rows.map { _ in 1 }), tz: "Europe/Stockholm", month: String(format: "%04d-%02d", y, m))
        return Stamped(answer, asOfMs: 0, origin: .relay)
    }

    /// The year so far against the same days of the year before; a year
    /// that is over against the whole year before; without the year before
    /// whole, the mean a month.
    @Test func aYearHoldsTheSameDaysOfTheYearBefore() {
        let now = MonthKey(year: 2026, month: 3)
        var months = [
            "2026-01": Self.savedMonth(2026, 1, days: 31, perDay: 1_000), "2026-02": Self.savedMonth(2026, 2, days: 28, perDay: 1_000),
            "2026-03": Self.savedMonth(2026, 3, days: 10, perDay: 1_000),
            "2025-01": Self.savedMonth(2025, 1, days: 31, perDay: 800), "2025-02": Self.savedMonth(2025, 2, days: 28, perDay: 800),
            "2025-03": Self.savedMonth(2025, 3, days: 31, perDay: 800),
        ]
        func glance(_ year: Int) -> SavingsGlance {
            SavingsGlance.history(.year, month: now, current: now, year: year, week: nil, monthSoFar: nil, months: months, problem: nil, nowMs: 0, currency: "SEK")
        }
        AppWords.$language.withValue(.en) {
            // 690 kr against 1 January to 10 March 2025: 69 days at 8 kr,
            // named by the year as the drawing names the month before.
            #expect(glance(2026).reading.figure == "690")
            #expect(glance(2026).compare == "+25\u{00A0}% VS 2025")
        }
        AppWords.$language.withValue(.sv) {
            #expect(glance(2026).compare == "+25\u{00A0}% MOT 2025")
            #expect(glance(2026).reading.word == "Sparat i år")
        }
        // A year that is over against the whole year before.
        for m in 1...12 {
            months[String(format: "2025-%02d", m)] = Self.savedMonth(2025, m, days: 28, perDay: 1_000)
            months[String(format: "2024-%02d", m)] = Self.savedMonth(2024, m, days: 28, perDay: 1_250)
        }
        AppWords.$language.withValue(.en) {
            #expect(glance(2025).compare == "−20\u{00A0}% VS 2024")
            #expect(glance(2025).reading.word == "Saved 2025")
            // A month of the year before missing, or the year priced under 95 %
            // of its time: the mean.
            months["2024-05"] = Self.savedMonth(2024, 5, days: 28, perDay: 1_250, coverage: 0)
            #expect(glance(2025).compare == "JAN–DEC · MEAN 280\u{00A0}KR A MONTH")
            months["2024-05"] = nil
            #expect(glance(2025).compare == "JAN–DEC · MEAN 280\u{00A0}KR A MONTH")
        }
    }
}

@Suite struct PeakRowTests {
    static var calendar: Calendar { HistoryPeriodTests.calendar }
    static func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12) -> Double { HistoryPeriodTests.at(y, m, d, h) }

    static func day(_ d: Int, _ kw: Double?, hour: Int = 17, counted: Bool = true, month: Int = 11) -> MonthPeaks.Day {
        let start = at(2026, month, d, hour)
        return MonthPeaks.Day(day: String(format: "2026-%02d-%02d", month, d), counted: counted, kw: kw, startMs: kw == nil ? nil : start, endMs: kw == nil ? nil : start + 3_600_000)
    }

    /// November 2026 to Friday the 20th, weekday 06–20: weekends not
    /// counted, three top days, their mean the basis, no hour yet today.
    static var november: MonthPeaks {
        let days = (1...20).map { d -> MonthPeaks.Day in
            let weekday = calendar.component(.weekday, from: Date(timeIntervalSince1970: at(2026, 11, d) / 1000))
            if weekday == 1 || weekday == 7 { return day(d, nil, counted: false) }
            return day(d, [3: 8.1, 11: 7.5, 16: 7.2][d] ?? (d == 20 ? nil : 5.0))
        }
        return MonthPeaks(month: "2026-11", hours: "weekday_06_20", days: days, topN: 3, top: [day(3, 8.1), day(11, 7.5), day(16, 7.2)], basisKW: 7.6, complete: false)
    }

    @Test func theBoxsAnswerIsReadAsItGaveIt() throws {
        let wire = try JSON(parsing: Array("""
        {"month":"2026-11","hours":"weekday_06_20","days":[{"day":"2026-11-01","counted":false},{"day":"2026-11-03","counted":true,"peak_kw":8.1,"start_ms":1,"end_ms":2,"weight":1}],
         "tariff":{"top_n":3,"price_per_kw":4400,"vat_percent":25},"top":[{"day":"2026-11-03","counted":true,"peak_kw":8.1,"start_ms":1,"end_ms":2}],"basis_kw":8.1,"complete":false}
        """.utf8))
        let p = try #require(MonthPeaks.parse(wire))
        #expect(p.tariff)
        #expect(p.topN == 3)
        #expect(p.days.count == 2)
        #expect(p.day("2026-11-01")?.counted == false)
        #expect(p.day("2026-11-03")?.kw == 8.1)
        #expect(p.basisKW == 8.1)
        let plain = try #require(MonthPeaks.parse(try JSON(parsing: Array(#"{"month":"2026-11","hours":"all","days":[],"complete":true}"#.utf8))))
        #expect(!plain.tariff)
        #expect(plain.basisKW == nil)
        #expect(plain.complete)
        #expect(MonthPeaks.parse(try JSON(parsing: Array(#"{"days":[]}"#.utf8))) == nil)
    }

    /// Under Month the top days stand out, a weekend the tariff does not
    /// count is empty, today is so far, and the days to come are ahead.
    /// The fee says the basis, its rule, its hours and what would raise it.
    @Test func aMonthWithATariffMarksTheTopHours() throws {
        let now = Self.at(2026, 11, 20, 9)
        let period = try #require(HistoryPeriod.month(MonthKey(year: 2026, month: 11), nowMs: now, calendar: Self.calendar))
        let november = Self.november
        let row = AppWords.$language.withValue(.en) {
            PeakRows.make(span: .month, period: period, nowMs: now, calendar: Self.calendar) { $0.description == "2026-11" ? november : nil }
        }
        #expect(row.known)
        #expect(row.bars.count == 30)
        #expect(row.bars[2].kind == .top)
        #expect(row.bars[0].kind == .notCounted)
        #expect(row.bars[1].kind == .measured)
        #expect(row.bars[19].kind == .soFar)
        #expect(row.bars[20].kind == .ahead)
        #expect(row.basisKW == 7.6)
        #expect(row.line == "Highest 8.1\u{00A0}kW · Tue 3 Nov 17–18")
        let fee = try #require(row.fee)
        #expect(fee.head == "PEAK FEE · NOVEMBER SO FAR")
        #expect(fee.value == "7.6\u{00A0}kW")
        #expect(fee.rule == "mean of the 3 highest hours, on different days · weekdays 06–20")
        #expect(fee.chips == ["8.1\u{00A0}KW · TUE 3 NOV 17–18", "7.5\u{00A0}KW · WED 11 NOV 17–18", "7.2\u{00A0}KW · MON 16 NOV 17–18"])
        #expect(fee.note == "An hour over 7.2\u{00A0}kW before the month ends raises the basis.")
        AppWords.$language.withValue(.sv) {
            let sv = PeakRows.make(span: .month, period: period, nowMs: now, calendar: Self.calendar) { $0.description == "2026-11" ? november : nil }
            #expect(sv.fee?.head == "EFFEKTAVGIFT · NOVEMBER HITTILLS")
            #expect(sv.fee?.note == "En timme över 7,2\u{00A0}kW före månadsskiftet höjer underlaget.")
        }
    }

    /// Without a tariff each day's highest hour is a plain fact: no basis,
    /// no fee, every day the same.
    @Test func withoutATariffEachDayIsAFact() throws {
        let now = Self.at(2026, 11, 21, 9)
        let period = HistoryPeriod.week(nowMs: now, calendar: Self.calendar)
        let plain = MonthPeaks(month: "2026-11", days: (1...21).map { Self.day($0, $0 == 21 ? nil : Double($0) / 4) })
        let row = AppWords.$language.withValue(.en) {
            PeakRows.make(span: .week, period: period, nowMs: now, calendar: Self.calendar) { $0.description == "2026-11" ? plain : nil }
        }
        #expect(row.fee == nil)
        #expect(row.basisKW == nil)
        // Saturday 21 Nov: Sunday has not begun.
        #expect(row.bars.map(\.kind) == [.measured, .measured, .measured, .measured, .measured, .soFar, .ahead])
        #expect(row.line == "Highest 5.0\u{00A0}kW · Fri 20 Nov 17–18")
    }

    /// A week across two months reads each day from its own month, and
    /// waits for a month not here yet.
    @Test func aWeekAcrossTwoMonthsReadsBoth() {
        // Sunday 1 Nov closes the week that began on 26 Oct.
        let now = Self.at(2026, 11, 1, 9)
        let period = HistoryPeriod.week(nowMs: now, calendar: Self.calendar)
        #expect(period.months == [MonthKey(year: 2026, month: 10), MonthKey(year: 2026, month: 11)])
        let nov = MonthPeaks(month: "2026-11", days: [Self.day(1, 4)])
        let waiting = PeakRows.make(span: .week, period: period, nowMs: now, calendar: Self.calendar) { $0.description == "2026-11" ? nov : nil }
        #expect(!waiting.known)
        let oct = MonthPeaks(month: "2026-10", days: (26...31).map { Self.day($0, 6, month: 10) })
        let both = PeakRows.make(span: .week, period: period, nowMs: now, calendar: Self.calendar) { ["2026-11": nov, "2026-10": oct][$0.description] }
        #expect(both.known)
        #expect(both.bars.prefix(6).allSatisfy { $0.kw == 6 })
    }

    /// Today has no bars: the day's highest hour in words, and the month's fee.
    @Test func todayTellsItsHighestHour() {
        let november = Self.november
        AppWords.$language.withValue(.en) {
            let monday = PeakRows.make(span: .today, period: nil, nowMs: Self.at(2026, 11, 16, 21), calendar: Self.calendar) { _ in november }
            #expect(monday.line == "Highest hour 7.2\u{00A0}kW · 17–18")
            #expect(monday.bars.isEmpty)
            #expect(monday.fee?.value == "7.6\u{00A0}kW")
            let sunday = PeakRows.make(span: .today, period: nil, nowMs: Self.at(2026, 11, 15, 21), calendar: Self.calendar) { _ in november }
            #expect(sunday.line == "Not counted today")
            let early = PeakRows.make(span: .today, period: nil, nowMs: Self.at(2026, 11, 20, 6), calendar: Self.calendar) { _ in november }
            #expect(early.line == "No whole hour yet")
            #expect(!PeakRows.make(span: .today, period: nil, nowMs: 0, calendar: Self.calendar) { _ in nil }.known)
        }
    }

    /// A year draws each month's basis with a tariff, its highest hour
    /// without one; the fee names the highest, the lowest and this month.
    @Test func aYearDrawsEachMonthsBasis() throws {
        let now = Self.at(2026, 3, 10)
        let period = try #require(HistoryPeriod.year(2026, nowMs: now, calendar: Self.calendar))
        func month(_ m: Int, _ basis: Double) -> MonthPeaks {
            MonthPeaks(month: String(format: "2026-%02d", m), hours: "all_night_weighted", nightWeight: 0.5,
                       days: [Self.day(2, basis + 1, month: m)], topN: 3, top: [Self.day(2, basis + 1, month: m)], basisKW: basis, complete: m < 3)
        }
        let months = ["2026-01": month(1, 9.8), "2026-02": month(2, 8.6), "2026-03": month(3, 7.1)]
        let row = AppWords.$language.withValue(.en) {
            PeakRows.make(span: .year, period: period, nowMs: now, calendar: Self.calendar) { months[$0.description] }
        }
        #expect(row.bars.map(\.kw).prefix(3) == [9.8, 8.6, 7.1])
        #expect(row.bars.map(\.kind).prefix(4) == [.top, .top, .soFar, .ahead])
        #expect(row.line == "Highest basis 9.8\u{00A0}kW · January")
        let fee = try #require(row.fee)
        #expect(fee.head == "PEAK FEE · 2026")
        #expect(fee.value == "8.5\u{00A0}kW")
        // March so far is the lowest already: no third chip for it.
        #expect(fee.chips == ["HIGHEST JAN · 9.8\u{00A0}KW", "LOWEST MAR · 7.1\u{00A0}KW"])
        #expect(abs((row.basisKW ?? 0) - 8.5) < 0.001)
        #expect(AppWords.$language.withValue(.en) { PeakRows.fee(months["2026-03"]!, open: true, now: MonthKey(year: 2026, month: 3), calendar: Self.calendar)?.rule }
            == "mean of the 3 highest hours, on different days · nights count 50\u{00A0}%")
    }
}

// MARK: The models

@MainActor
@Suite struct YearAndPeakModelTests {
    func reads(_ w: ReturnRig, _ path: String) -> [String] {
        w.box.receivedQueries.filter { $0.hasPrefix("GET " + path) }
    }

    /// Year asks each month that is over by name, once, and the month under
    /// way by its days; the months then sum their days. A box that cannot
    /// name a month says to update.
    @Test func aYearAsksItsMonthsByName() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .year
        m.activate()
        await w.run(5_000)
        #expect(reads(w, "/api/energy/daily") == (1...9).map { String(format: "GET /api/energy/daily month=2026-%02d", $0) } + ["GET /api/energy/daily days=12"])
        let p = try #require(m.period(nowMs: w.scheduler.nowMs))
        let solar = AppWords.$language.withValue(.en) { m.row(.home, period: p, nowMs: w.scheduler.nowMs) }
        #expect(solar.known)
        // The demo home's FTW came in 75 days before 12 October, on 29 July.
        #expect(solar.bars.map(\.kind) == [.unrecorded, .unrecorded, .unrecorded, .unrecorded, .unrecorded, .unrecorded, .gaps, .measured, .measured, .soFar, .ahead, .ahead])
        #expect(m.steps == MonthSteps(back: true, forward: false))

        // Away and back in the same quarter asks nothing; a later quarter
        // asks today alone, not the whole month (Fredrik, 30 Nov 2026: a
        // month took the box 1.4 s).
        m.deactivate()
        await w.run(20 * 60_000, step: 10_000)
        m.activate()
        await w.run(2_000)
        #expect(reads(w, "/api/energy/daily").last == "GET /api/energy/daily days=1")
        #expect(reads(w, "/api/energy/daily").count == 11)
    }

    @Test func anOldBoxCannotTellAYear() async throws {
        let w = ReturnRig()
        w.box.readsMonths = false
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .year
        m.activate()
        await w.run(3_000)
        #expect(AppWords.$language.withValue(.en) { m.problem(nowMs: w.scheduler.nowMs) } == "Update FTW on your box to see the year.")
    }

    /// The peaks of the month shown, by name; a month the box calls
    /// complete is never asked for again, and a box that answers 404 loses
    /// the row.
    @Test func peaksAreAskedByMonthAndKeptOnceComplete() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let peaks = w.home.nodes.peaks
        let m = w.home.nodes.periods
        peaks.activate()
        await w.run(2_000)
        #expect(reads(w, "/api/energy/peaks") == ["GET /api/energy/peaks month=2026-10"])
        #expect(peaks.row(nowMs: w.scheduler.nowMs)?.known == true)
        m.span = .month
        m.step(-1)
        await w.run(2_000)
        #expect(reads(w, "/api/energy/peaks").last == "GET /api/energy/peaks month=2026-09")
        #expect(peaks.months["2026-09"]?.value.complete == true)
        let row = try #require(peaks.row(nowMs: w.scheduler.nowMs))
        #expect(row.fee != nil)
        #expect(row.basisKW != nil)
        // September again: complete, so nothing new.
        let asked = reads(w, "/api/energy/peaks").count
        m.step(1)
        m.step(-1)
        await w.run(20 * 60_000, step: 10_000)
        #expect(reads(w, "/api/energy/peaks").count == asked)

        let old = ReturnRig()
        old.box.readsMonths = false
        old.dial()
        await old.run(3_000)
        old.home.nodes.peaks.activate()
        await old.run(2_000)
        #expect(old.home.nodes.peaks.unsupported)
        #expect(old.home.nodes.peaks.row(nowMs: old.scheduler.nowMs) == nil)
    }

    /// History's need asks for the fortnight under Week and the months by
    /// name under Month and Year.
    @Test func savingsAskWhatHistoryHoldsAgainst() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let s = w.home.savings
        s.activate()
        s.history = .week
        await w.run(2_000)
        #expect(reads(w, "/api/savings/daily").contains("GET /api/savings/daily days=14"))
        #expect(s.fortnight?.value.days.count == 14)
        s.history = .month(MonthKey(year: 2026, month: 9))
        await w.run(3_000)
        #expect(reads(w, "/api/savings/daily").suffix(2) == ["GET /api/savings/daily month=2026-09", "GET /api/savings/daily month=2026-08"])
        #expect(s.months["2026-09"]?.value.month == "2026-09")
        s.history = .year(2026)
        await w.run(10_000)
        // The demo home's FTW came in on 29 July: no year before to ask for.
        #expect(s.months.keys.sorted() == (1...10).map { String(format: "2026-%02d", $0) })
    }

    /// A box whose record holds this year's January whole is asked for the
    /// year before too, after the year shown, each month once.
    @Test func aYearAsksForTheYearBeforeOnceItsJanuaryIsWhole() async throws {
        let w = ReturnRig()
        w.box.recordedDays = 800
        w.dial()
        await w.run(3_000)
        let s = w.home.savings
        s.activate()
        s.history = .year(2026)
        await w.run(30_000)
        let shown = (1...10).map { String(format: "GET /api/savings/daily month=2026-%02d", $0) }
        let before = (1...10).map { String(format: "GET /api/savings/daily month=2025-%02d", $0) }
        #expect(reads(w, "/api/savings/daily").filter { $0.contains("month=") } == shown + before)
        let g = AppWords.$language.withValue(.en) {
            SavingsGlance.history(.year, month: MonthKey(year: 2026, month: 10), current: MonthKey(year: 2026, month: 10), year: 2026, week: nil, monthSoFar: nil,
                                  months: s.months, problem: nil, nowMs: w.scheduler.nowMs, currency: "SEK")
        }
        #expect(g.compare?.contains("VS 2025") == true)
    }
}

/// The peak view (Fredrik, 30 Nov 2026: the peak row opened the grid): its
/// own months beside the tab's, and the words per bar.
@MainActor
@Suite struct PeakViewTests {
    static var calendar: Calendar { HistoryPeriodTests.calendar }

    /// The month's highest hour heads the view; each day says its own
    /// hour, a weekend the tariff skips says so, and the days to come say
    /// nothing.
    @Test func theGlanceNamesEachDaysHighestHour() throws {
        let now = PeakRowTests.at(2026, 11, 20, 9)
        let period = try #require(HistoryPeriod.month(MonthKey(year: 2026, month: 11), nowMs: now, calendar: Self.calendar))
        let november = PeakRowTests.november
        let peaks: (MonthKey) -> MonthPeaks? = { $0.description == "2026-11" ? november : nil }
        AppWords.$language.withValue(.sv) {
            let row = PeakRows.make(span: .month, period: period, nowMs: now, calendar: Self.calendar, peaks: peaks)
            let g = PeakGlance.make(row: row, period: period, nowMs: now, calendar: Self.calendar, peaks: peaks)
            #expect(g.reading.figure == "8,1")
            #expect(g.reading.unit == "kW")
            #expect(g.reading.word == "Högsta timme")
            #expect(g.reading.other == "tis 3 nov · 17–18")
            #expect(g.slots.count == 30)
            #expect(g.slots[2].figure == "8,1")
            #expect(g.slots[2].other == "17–18")
            #expect(g.slots[0].other == "Räknades inte den dagen")
            #expect(g.slots[19].other == "Ingen hel timme än")
            #expect(g.slots[25].other == nil)
            #expect(g.tags[2] == "TIS 3 NOV")
            // The bars in the days' grammar: the top hours solid, the
            // other days fainter with a tariff.
            #expect(row.periodBars[2].kind == .measured)
            #expect(row.periodBars[1].kind == .gaps)
            #expect(row.periodBars[0].kind == .ahead)
            #expect(row.periodBars[2].inWh == 8_100)
        }
    }

    /// A year with a tariff heads with its highest month's basis.
    @Test func aYearHeadsWithItsHighestBasis() throws {
        let now = PeakRowTests.at(2026, 11, 20, 9)
        let period = try #require(HistoryPeriod.year(2026, nowMs: now, calendar: Self.calendar))
        // The box answers every month; before October it held no hours.
        var months: [String: MonthPeaks] = [
            "2026-10": MonthPeaks(month: "2026-10", days: [], topN: 3, top: [], basisKW: 6.2, complete: true),
            "2026-11": PeakRowTests.november,
        ]
        for m in 1...9 { months[String(format: "2026-%02d", m)] = MonthPeaks(month: String(format: "2026-%02d", m), days: [], complete: true) }
        let peaks: (MonthKey) -> MonthPeaks? = { months[$0.description] }
        AppWords.$language.withValue(.sv) {
            let row = PeakRows.make(span: .year, period: period, nowMs: now, calendar: Self.calendar, peaks: peaks)
            let g = PeakGlance.make(row: row, period: period, nowMs: now, calendar: Self.calendar, peaks: peaks)
            #expect(g.reading.figure == "7,6")
            #expect(g.reading.word == "Högsta underlag")
            #expect(g.reading.other == "november")
            #expect(g.slots[9].word == "Underlag")
            #expect(g.slots[9].figure == "6,2")
            #expect(g.slots[0].other == "Inget registrerat")
            #expect(g.tags[9] == "OKTOBER")
        }
        // A month of a year opens its peak hours.
        #expect(HistoryFocus.year(2026).into(9, nowMs: now, calendar: Self.calendar) == .month(MonthKey(year: 2026, month: 10)))
    }

    /// The view asks for its own month beside the tab's, and once it goes
    /// nothing more is asked for it.
    @Test func theViewAsksForItsOwnMonth() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let peaks = w.home.nodes.peaks
        let reads = { w.box.receivedQueries.filter { $0.hasPrefix("GET /api/energy/peaks") } }
        let viewer = UUID()
        let last = MonthKey.of(w.scheduler.nowMs, calendar: w.home.nodes.periods.calendar).adding(-1)
        peaks.watch(.month(last), as: viewer)
        await w.run(2_000)
        #expect(reads() == ["GET /api/energy/peaks month=\(last)"])
        let row = try #require(peaks.row(for: .month(last), nowMs: w.scheduler.nowMs))
        #expect(row.known)
        #expect(!row.bars.isEmpty)
        peaks.watch(nil, as: viewer)
        await w.run(3_600_000, step: 10_000)
        #expect(reads().count == 1)
    }

    /// The grid's day names its peak hour; a day the tariff skips, or with
    /// no hour, names none.
    @Test func theGridsDayNamesItsPeak() {
        let c = Self.calendar
        AppWords.$language.withValue(.sv) {
            #expect(PeakRows.dayNote(PeakRowTests.day(3, 8.1), calendar: c) == "Topp 8,1\u{00A0}kW · 17–18")
            #expect(PeakRowTests.day(3, 8.1).startMs != nil)
        }
        #expect(PeakRows.dayNote(PeakRowTests.day(1, nil, counted: false), calendar: c) == nil)
        #expect(PeakRows.dayNote(PeakRowTests.day(20, nil), calendar: c) == nil)
    }

    /// Over its own record the demo's peak is the day's highest hour of
    /// grid import 06–20, so the grid's day shows it; before the record a
    /// weekday peaks at 17–18 as before.
    @Test func theDemosPeaksComeFromItsRecord() throws {
        let w = ReturnRig()
        let now = w.scheduler.nowMs
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = w.box.house.timeZone
        let month = MonthKey.of(now, calendar: cal)
        let (status, wire) = w.box.peaksAnswer(query: ["month": month.description], nowMs: now)
        #expect(status == 200)
        let p = try #require(MonthPeaks.parse(wire))
        let today = cal.startOfDay(for: Date(timeIntervalSince1970: now / 1000))
        // A weekday in the last week, over.
        let day = try #require((1...7).lazy.compactMap { cal.date(byAdding: .day, value: -$0, to: today) }.first { !cal.isDateInWeekend($0) })
        let key = w.box.house.localDay(day.timeIntervalSince1970 * 1000)
        let row = try #require(p.day(key))
        let recorded = try #require(w.box.recordedPeak(day, nowMs: now, calendar: cal))
        #expect(row.kw == recorded.kw)
        #expect(row.startMs == recorded.startMs)
        let hour = cal.component(.hour, from: Date(timeIntervalSince1970: recorded.startMs / 1000))
        #expect((6..<20).contains(hour))
        // Every hour 06–20 that day imports no more than its peak.
        for h in 6..<20 {
            let s = try #require(cal.date(bySettingHour: h, minute: 0, second: 0, of: day)).timeIntervalSince1970 * 1000
            let buckets = (0..<12).compactMap { w.box.house.bucket(s + Double($0) * 300_000, nowMs: now) }
            let kw = buckets.map { max(0, $0.grid) }.reduce(0, +) / Double(max(1, buckets.count)) / 1000
            #expect(kw <= recorded.kw + 0.05)
        }
        // Before the record reaches, the daily ledger's weekday peaks 17–18.
        let old = try #require(cal.date(byAdding: .day, value: -50, to: today))
        #expect(w.box.recordedPeak(old, nowMs: now, calendar: cal) == nil)
    }

    @Test func everyNewWordHasSwedish() {
        for en in ["Highest hour", "Highest basis", "Basis", "Opens the peak hours.", "Opens the grid that day.", "Peak %@ · %@", "Peak"] {
            #expect(NodeWords.sv[en] != nil, "no Swedish for \"\(en)\"")
        }
    }
}
