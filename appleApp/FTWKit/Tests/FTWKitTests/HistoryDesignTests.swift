import Foundation
import Testing
@testable import FTWKit
import FTWShared

/// History as HannesB drew it (Fredrik, 5 Dec 2026): the calendar week's
/// savings, the savings block's bars, the peak fee in money when the box
/// sends a price, and the rings that hold a node against the period before.
@Suite struct HistoryDesignTests {
    static var calendar: Calendar { HistoryPeriodTests.calendar }
    static func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12, _ min: Int = 0) -> Double { HistoryPeriodTests.at(y, m, d, h, min) }

    static func answer(_ days: ClosedRange<Int>, saved: (Int) -> Double, priced: (Int) -> Bool = { _ in true }) -> Stamped<Savings.Answer> {
        let rows = days.map { d in
            Savings.Figures(day: String(format: "2026-11-%02d", d), priced: priced(d), savedMinor: saved(d), actualMinor: 0, baselineMinor: saved(d),
                            boughtMinor: nil, soldMinor: nil, importWh: 0, exportWh: 0, pricedCoverage: 1)
        }
        return Stamped(Savings.Answer(days: rows, totals: nil, tz: "Europe/Stockholm", month: nil), asOfMs: at(2026, 11, 25, 12), origin: .relay)
    }

    // MARK: The drawing's words

    /// The hero names the span ("this week"), and the savings block says
    /// its figure against no solar or battery; under Day the words alone,
    /// since the day's figure is a forecast or the day before's.
    @Test func theSavingsBlockSaysItsFigureAgainstNoSolarOrBattery() {
        let now = Self.at(2026, 11, 25, 12)
        let week = HistoryPeriod.week(nowMs: now, calendar: Self.calendar)
        let current = MonthKey(year: 2026, month: 11)
        AppWords.$language.withValue(.sv) {
            let g = SavingsGlance.history(.week, month: current, current: current, openWeek: week, week: Self.answer(19...25) { $0 >= 23 ? 1_100 : 500 },
                                          monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            #expect(g.reading.word == "Sparat denna vecka")
            #expect(g.blockLine == "33,00\u{00A0}kr mot utan sol och batteri")
            let lost = SavingsGlance.history(.week, month: current, current: current, openWeek: week, week: Self.answer(19...25) { _ in -500 },
                                             monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            #expect(lost.reading.word == "Kostade mer denna vecka")
            #expect(lost.blockLine == "15,00\u{00A0}kr mer än utan sol och batteri")
            let day = SavingsGlance.history(.today, month: current, current: current, week: Self.answer(19...25) { _ in 500 },
                                            monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            #expect(day.blockLine == "Mot utan sol och batteri")
            // A year's figure keeps its thousands apart, as drawn.
            #expect(SavingsMoney(currency: "SEK").figure(518_400) == "5\u{202F}184")
            #expect(SavingsMoney(currency: "SEK").figure(99_960) == "1\u{202F}000")
            #expect(SavingsMoney(currency: "SEK").figure(12_345_600) == "123\u{202F}456")
            // A day gone by in the week before today by its weekday, as drawn;
            // one further back by its date.
            #expect(SavingsGlance.recent(day: "2026-11-20", today: "2026-11-25", calendar: Self.calendar).text == "i fredags")
            #expect(SavingsGlance.recent(day: "2026-11-24", today: "2026-11-25", calendar: Self.calendar).text == "i går")
            #expect(!SavingsGlance.recent(day: "2026-11-18", today: "2026-11-25", calendar: Self.calendar).text.hasPrefix("i "))
        }
    }

    /// A week says the sun's and the home's mean per day over its whole
    /// days, today left out; the battery and the grid say none.
    @Test func aWeekSaysItsMeanPerWholeDay() {
        let now = Self.at(2026, 11, 25, 12)
        let p = HistoryPeriod.week(nowMs: now, calendar: Self.calendar)
        var days = [String: DayEnergy]()
        for d in p.begun {
            days[d.key] = DayEnergy(day: d.key, importWh: 5_000, exportWh: 1_000, pvWh: 2_000, chargedWh: 3_000, dischargedWh: 2_500, loadWh: 9_000,
                                    coverageMs: d.lengthMs, periodMs: d.lengthMs)
        }
        days["2026-11-25"]?.pvWh = 400
        AppWords.$language.withValue(.en) {
            // 2 + 2 + 0.4 kWh; the mean over Monday and Tuesday alone.
            #expect(PeriodRows.make(.solar, period: p, energy: { days[$0] }, car: { _ in nil }, problem: nil).line == "Made 4.4\u{00A0}kWh · mean 2.0/day")
            #expect(PeriodRows.make(.grid, period: p, energy: { days[$0] }, car: { _ in nil }, problem: nil).line == "Bought 15\u{00A0}kWh · sold 3.0\u{00A0}kWh")
        }
        AppWords.$language.withValue(.sv) {
            #expect(PeriodRows.make(.home, period: p, energy: { days[$0] }, car: { _ in nil }, problem: nil).line == "Använt 27\u{00A0}kWh · snitt 9,0/dag")
        }
    }

    // MARK: The calendar week's savings

    /// Wednesday 25 Nov: the week so far is Monday to today, out of the
    /// last seven days, held against Monday to Wednesday of week 47.
    @Test func theWeekSoFarSumsItsOwnDays() {
        let now = Self.at(2026, 11, 25, 12)
        let week = HistoryPeriod.week(nowMs: now, calendar: Self.calendar)
        let last7 = Self.answer(19...25) { $0 >= 23 ? 1_100 : 500 }
        let fortnight = Self.answer(12...25) { $0 >= 23 ? 1_100 : 1_000 }
        let current = MonthKey(year: 2026, month: 11)
        AppWords.$language.withValue(.en) {
            let g = SavingsGlance.history(.week, month: current, current: current, openWeek: week, week: last7, monthSoFar: nil,
                                          fortnight: fortnight, problem: nil, nowMs: now, currency: "SEK")
            // Three days of 11 kr, not the seven days before.
            #expect(g.reading.figure == "33.00")
            #expect(g.reading.word == "Saved this week")
            #expect(g.compare == "+10\u{00A0}% VS WEEK 47")
        }
    }

    /// The savings block's bars: a day saved over the line, one that cost
    /// more under it, today hatched, a day the box did not price a dotted
    /// baseline, the days to come empty. None under Day.
    @Test func theSavingsBlockDrawsTheBoxsOwnDays() throws {
        let now = Self.at(2026, 11, 26, 12)
        let week = HistoryPeriod.week(nowMs: now, calendar: Self.calendar)
        let last7 = Self.answer(20...26, saved: { $0 == 24 ? -200 : 1_000 }, priced: { $0 != 25 })
        let bars = try #require(SavingsGlance.bars(.week, period: week, week: last7, monthSoFar: nil, months: [:], nowMs: now, calendar: Self.calendar))
        #expect(bars.map(\.kind) == [.measured, .measured, .unrecorded, .soFar, .ahead, .ahead, .ahead])
        #expect(bars[0].inWh == 1_000)
        #expect(bars[1].inWh == 0)
        #expect(bars[1].outWh == 200)
        #expect(SavingsGlance.bars(.today, period: nil, week: last7, monthSoFar: nil, months: [:], nowMs: now, calendar: Self.calendar) == nil)
        // Before the box has answered, the days wait.
        let waiting = try #require(SavingsGlance.bars(.week, period: week, week: nil, monthSoFar: nil, months: [:], nowMs: now, calendar: Self.calendar))
        #expect(waiting.prefix(4).allSatisfy { $0.kind == .waiting })
    }

    // MARK: The peak fee

    /// The box's price per kW is without VAT, in minor units, and its VAT
    /// apart (`tariff` in GET /api/energy/peaks). The fee is the basis
    /// times the price with VAT, as Core counts it.
    @Test func theFeeIsTheBasisTimesTheBoxsPrice() throws {
        let wire: JSON = [
            "month": "2026-11", "days": [], "basis_kw": .number(7.6), "top": [],
            "tariff": ["top_n": 3, "price_per_kw": 5_000, "vat_percent": 25],
        ]
        let p = try #require(MonthPeaks.parse(wire))
        #expect(p.pricePerKW == 5_000)
        #expect(p.vatPercent == 25)
        #expect(p.pricePerKWWithVAT == 6_250)
        #expect(abs((p.feeMinor ?? 0) - 47_500) < 0.01)
        let fee = try #require(PeakRows.fee(p, open: true, now: MonthKey(year: 2026, month: 11), calendar: Self.calendar))
        AppWords.$language.withValue(.en) {
            let cost = fee.cost(currency: "SEK")
            #expect(cost?.cost == "475\u{00A0}kr")
            #expect(cost?.sum == "7.6\u{00A0}kW × 62.50\u{00A0}kr/kW")
        }
        AppWords.$language.withValue(.sv) {
            let sv = PeakRows.fee(p, open: true, now: MonthKey(year: 2026, month: 11), calendar: Self.calendar)
            #expect(sv?.cost(currency: "SEK")?.sum == "7,6\u{00A0}kW × 62,50\u{00A0}kr/kW")
        }

        // No price set on the box: the basis alone, never a made-up sum.
        let bare: JSON = ["month": "2026-11", "days": [], "basis_kw": .number(7.6), "top": [], "tariff": ["top_n": 3]]
        let q = try #require(MonthPeaks.parse(bare))
        #expect(q.feeMinor == nil)
        #expect(PeakRows.fee(q, open: true, now: MonthKey(year: 2026, month: 11), calendar: Self.calendar)?.cost(currency: "SEK") == nil)
        let zero: JSON = ["month": "2026-11", "days": [], "basis_kw": .number(7.6), "top": [], "tariff": ["top_n": 3, "price_per_kw": 0]]
        #expect(try #require(MonthPeaks.parse(zero)).feeMinor == nil)
    }

    /// A year's fee is the sum of its months', and only while every month
    /// with a basis has a price.
    @Test func aYearSumsItsMonthsFees() throws {
        let now = Self.at(2026, 2, 10)
        let year = try #require(HistoryPeriod.year(2026, nowMs: now, calendar: Self.calendar))
        func month(_ m: Int, basis: Double, price: Double?) -> MonthPeaks {
            MonthPeaks(month: String(format: "2026-%02d", m), days: [], topN: 3, basisKW: basis, pricePerKW: price, vatPercent: 25)
        }
        let priced = [1: month(1, basis: 8, price: 4_000), 2: month(2, basis: 6, price: 4_000)]
        let row = PeakRows.year(year, now: MonthKey(year: 2026, month: 2), calendar: Self.calendar) { priced[$0.month] }
        let fee = try #require(row.fee)
        #expect(abs((fee.feeMinor ?? 0) - 70_000) < 0.01)
        AppWords.$language.withValue(.en) {
            #expect(fee.cost(currency: "SEK")?.cost == "700\u{00A0}kr")
            #expect(fee.cost(currency: "SEK")?.sum == "Sum of 2 months")
        }
        let half = [1: month(1, basis: 8, price: 4_000), 2: month(2, basis: 6, price: nil)]
        #expect(PeakRows.year(year, now: MonthKey(year: 2026, month: 2), calendar: Self.calendar) { half[$0.month] }.fee?.feeMinor == nil)
    }

    // MARK: The rings

    static func steps(from start: Double, count: Int, watts: (Int) -> Double?) -> [HistorySample] {
        (0..<count).map { HistorySample(startMs: start + Double($0) * 300_000, stepMs: 300_000, watts: watts($0)) }
    }

    /// Today so far against yesterday to the same time: only steps that are
    /// over count, and yesterday is cut where today's last one ends.
    @Test func aDayHoldsItselfAgainstYesterdayAtTheSameTime() throws {
        let midnight = Self.at(2026, 11, 25, 0)
        let yesterday = Self.at(2026, 11, 24, 0)
        // Twelve steps over and one still filling, at 1 kW.
        let now = Self.steps(from: midnight, count: 13) { _ in 1_000 }
        let before = Self.steps(from: yesterday, count: 288) { $0 < 12 ? 500 : 3_000 }
        try AppWords.$language.withValue(.en) {
            let rings = try #require(CompareRings.day(.solar, now: now, nowFromMs: midnight, nowUntilMs: midnight + 62 * 60_000, before: before, beforeFromMs: yesterday))
            #expect(rings.map(\.name) == ["TOTAL", "TOP", "MEAN"])
            #expect(rings.map(\.value) == ["1.0", "1.0", "1.0"])
            #expect(rings.map(\.unit) == ["kWh", "kW", "kW"])
            #expect(rings[0].change == "+100\u{00A0}%")
            #expect(rings[0].before == "was 0.5")
            #expect(rings[0].share == 2)

            // The battery: both ways, and its top either way.
            let battery = Self.steps(from: midnight, count: 12) { $0 < 6 ? 2_000 : -1_000 }
            let charged = Self.steps(from: yesterday, count: 12) { _ in 2_000 }
            let b = try #require(CompareRings.day(.battery, now: battery, nowFromMs: midnight, nowUntilMs: midnight + 60 * 60_000, before: charged, beforeFromMs: yesterday))
            #expect(b.map(\.name) == ["CHARGED", "DISCHARGED", "TOP"])
            #expect(b[0].change == "−50\u{00A0}%")
            #expect(b[1].out)
            #expect(b[1].change == "+0.5\u{00A0}kWh")
            #expect(b[1].share == 1)
            #expect(b[2].change == "±0\u{00A0}%")
        }
        // Nothing recorded yesterday: no ring.
        let empty = Self.steps(from: yesterday, count: 288) { _ in nil }
        #expect(CompareRings.day(.solar, now: now, nowFromMs: midnight, nowUntilMs: midnight + 62 * 60_000, before: empty, beforeFromMs: yesterday) == nil)
    }

    /// A week so far against as many days of the week before; the ledger
    /// holds no power, so the third ring is the biggest day.
    @Test func aPeriodHoldsItselfAgainstTheOneBeforeAsFarIn() throws {
        let now: [PeriodRow.Bar] = [.init(inWh: 10_000, outWh: 0, kind: .measured), .init(inWh: 20_000, outWh: 0, kind: .measured),
                                    .init(inWh: 5_000, outWh: 0, kind: .soFar)] + Array(repeating: .init(inWh: 0, outWh: 0, kind: .ahead), count: 4)
        let before: [PeriodRow.Bar] = [.init(inWh: 5_000, outWh: 0, kind: .measured), .init(inWh: 10_000, outWh: 0, kind: .measured),
                                       .init(inWh: 30_000, outWh: 0, kind: .measured)] + Array(repeating: .init(inWh: 1_000, outWh: 0, kind: .measured), count: 4)
        try AppWords.$language.withValue(.sv) {
            let rings = try #require(CompareRings.period(.solar, now: now, before: before, byMonth: false))
            #expect(rings.map(\.name) == ["TOTALT", "HÖGSTA DYGN", "PER DYGN"])
            #expect(rings.map(\.value) == ["30", "20", "15"])
            #expect(rings[0].change == "+100\u{00A0}%")
            #expect(rings[2].before == "var 7,5")
        }
        // The week before still on its way, or never recorded: no ring.
        let waiting = before.map { PeriodRow.Bar(inWh: 0, outWh: 0, kind: $0.kind == .measured ? .waiting : $0.kind) }
        #expect(CompareRings.period(.solar, now: now, before: waiting, byMonth: false) == nil)
        let unrecorded = before.map { _ in PeriodRow.Bar(inWh: 0, outWh: 0, kind: .unrecorded) }
        #expect(CompareRings.period(.solar, now: now, before: unrecorded, byMonth: false) == nil)
        // Monday: nothing over yet this week.
        #expect(CompareRings.period(.solar, now: Array(now.dropFirst(2)), before: before, byMonth: false) == nil)
    }

    /// A month that is over holds itself against the whole month before,
    /// however many days each has.
    @Test func aClosedMonthHoldsItselfAgainstTheWholeMonthBefore() throws {
        let december = Array(repeating: PeriodRow.Bar(inWh: 1_000, outWh: 0, kind: .measured), count: 31)
        let november = Array(repeating: PeriodRow.Bar(inWh: 1_000, outWh: 0, kind: .measured), count: 30)
        try AppWords.$language.withValue(.en) {
            let rings = try #require(CompareRings.period(.home, now: december, before: november, byMonth: false))
            #expect(rings[0].value == "31")
            #expect(rings[0].before == "was 30")
            #expect(rings[2].change == "±0\u{00A0}%")
        }
    }

    /// A hole in one day leaves the same hours out of the other: the box
    /// off for six hours yesterday is no "+33 %" today.
    @Test func aDayCountsOnlyTheTimeRecordedInBoth() throws {
        let midnight = Self.at(2026, 11, 25, 0)
        let yesterday = Self.at(2026, 11, 24, 0)
        let day = midnight + 24 * 3_600_000.0
        let now = Self.steps(from: midnight, count: 288) { _ in 1_000 }
        let before = Self.steps(from: yesterday, count: 288) { (72..<144).contains($0) ? nil : 1_000 }
        try AppWords.$language.withValue(.en) {
            let rings = try #require(CompareRings.day(.home, now: now, nowFromMs: midnight, nowUntilMs: day, before: before, beforeFromMs: yesterday))
            #expect(rings.map(\.value) == ["18", "1.0", "1.0"])
            #expect(rings.map(\.change) == ["±0\u{00A0}%", "±0\u{00A0}%", "±0\u{00A0}%"])
            // The same hole today, on the other side.
            let back = try #require(CompareRings.day(.home, now: before, nowFromMs: yesterday, nowUntilMs: yesterday + 24 * 3_600_000, before: now, beforeFromMs: midnight))
            #expect(back[0].change == "±0\u{00A0}%")

            // A day four weeks back holds hours: the five minutes are held
            // by the hour, and an hour with a hole counts on neither side.
            let hourly = (0..<24).map { HistorySample(startMs: yesterday + Double($0) * 3_600_000, stepMs: 3_600_000, watts: 1_000) }
            let holed = Self.steps(from: midnight, count: 288) { $0 == 40 ? nil : 1_000 }
            let mixed = try #require(CompareRings.day(.home, now: holed, nowFromMs: midnight, nowUntilMs: day, before: hourly, beforeFromMs: yesterday))
            #expect(mixed[0].value == "23")
            #expect(mixed[0].before == "was 23")
        }
    }

    /// A day the box missed, or one with gaps, on one side leaves the same
    /// day out of the other.
    @Test func aPeriodCountsOnlyTheDaysRecordedInBoth() throws {
        let week = Array(repeating: PeriodRow.Bar(inWh: 10_000, outWh: 0, kind: .measured), count: 7)
        var before = week
        before[2] = PeriodRow.Bar(inWh: 0, outWh: 0, kind: .unrecorded)
        try AppWords.$language.withValue(.en) {
            let rings = try #require(CompareRings.period(.solar, now: week, before: before, byMonth: false))
            #expect(rings[0].value == "60")
            #expect(rings[0].change == "±0\u{00A0}%")
            #expect(rings[2].change == "±0\u{00A0}%")

            // A day with gaps this week, against a whole one before.
            var gaps = week
            gaps[4] = PeriodRow.Bar(inWh: 2_000, outWh: 0, kind: .gaps)
            let partial = try #require(CompareRings.period(.solar, now: gaps, before: before, byMonth: false))
            #expect(partial[0].value == "50")
            #expect(partial[0].before == "was 50")
        }
        // No day recorded whole on both sides: no ring.
        let none = week.map { _ in PeriodRow.Bar(inWh: 3_000, outWh: 0, kind: .gaps) }
        #expect(CompareRings.period(.solar, now: none, before: week, byMonth: false) == nil)
    }

    /// A step on its way is no figure yet: no ring until it lands.
    @Test func aDayWaitsForItsStepsOnTheirWay() {
        let midnight = Self.at(2026, 11, 25, 0)
        let yesterday = Self.at(2026, 11, 24, 0)
        let now = Self.steps(from: midnight, count: 12) { _ in 1_000 }
        var before = Self.steps(from: yesterday, count: 12) { _ in 1_000 }
        before[3] = HistorySample(startMs: before[3].startMs, stepMs: 300_000, watts: nil, fetching: true)
        #expect(CompareRings.day(.solar, now: now, nowFromMs: midnight, nowUntilMs: midnight + 60 * 60_000, before: before, beforeFromMs: yesterday) == nil)
    }

    /// The car's hours that are over, against as many of yesterday's.
    @Test func theCarHoldsItsHoursAgainstYesterdaysAsFarIn() throws {
        let midnight = Self.at(2026, 11, 25, 0)
        let yesterday = Self.at(2026, 11, 24, 0)
        let h = 3_600_000.0
        let hours = [CarEnergyModel.Hour(startMs: yesterday + 1 * h, lenMs: h, wh: 4_000),
                     CarEnergyModel.Hour(startMs: yesterday + 5 * h, lenMs: h, wh: 9_000),
                     CarEnergyModel.Hour(startMs: midnight + 1 * h, lenMs: h, wh: 2_000),
                     CarEnergyModel.Hour(startMs: midnight + 2 * h, lenMs: h, wh: 3_000)]
        try AppWords.$language.withValue(.en) {
            // 03:30: three hours over; yesterday's 05:00 hour is past them.
            let rings = try #require(CompareRings.car(hours, fromMs: midnight, nowMs: midnight + 3.5 * h, beforeFromMs: yesterday))
            #expect(rings.map(\.name) == ["TOTAL"])
            #expect(rings[0].value == "5.0")
            #expect(rings[0].before == "was 4.0")
        }
        #expect(CompareRings.car(hours, fromMs: midnight, nowMs: midnight + 0.5 * h, beforeFromMs: yesterday) == nil)
    }

    // MARK: The node's own History and its live window

    /// A node's History opens Day on yesterday, since today is its Today.
    @Test func aNodesHistoryOpensOnTheNewest() {
        let now = Self.at(2026, 12, 5, 12)
        let c = Self.calendar
        #expect(HistoryFocus.newest(.today, nowMs: now, calendar: c) == .day("2026-12-04"))
        #expect(HistoryFocus.newest(.week, nowMs: now, calendar: c) == .week("2026-11-30"))
        #expect(HistoryFocus.newest(.month, nowMs: now, calendar: c) == .month(MonthKey(year: 2026, month: 12)))
        #expect(HistoryFocus.newest(.year, nowMs: now, calendar: c) == .year(2026))
    }

    /// "Live 2 min" is the last two minutes, following now; a pinch out
    /// leaves it, and a pinch goes in no further.
    @Test func liveTwoMinutesFollowsNow() {
        let now = Self.at(2026, 12, 5, 12)
        let live = TimelineWindow.live(nowMs: now)
        #expect(live.isLive)
        #expect(live.toMs == now)
        #expect(live.spanMs == 120_000)
        var w = live
        w.follow(nowMs: now + 30_000, clock: .of(Self.calendar.timeZone))
        #expect(w.isLive)
        #expect(w.toMs == now + 30_000)
        #expect(!live.transformed(anchor: 0.5, destination: 0.5, magnification: 0.5, nowMs: now).isLive)
        #expect(live.transformed(anchor: 0.5, destination: 0.5, magnification: 4, nowMs: now).spanMs == 120_000)
        #expect(!TimelineWindow.today(nowMs: now, clock: .of(Self.calendar.timeZone)).isLive)
    }
}
