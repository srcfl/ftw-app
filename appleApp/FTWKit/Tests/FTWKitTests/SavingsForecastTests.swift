import Foundation
import Testing
@testable import FTWKit
@testable import FTWDemo
import FTWShared

/// Today's saving while the day runs, as the box forecasts it
/// (srcfl/ftw#2135): Day shows where the day lands at midnight, and the
/// savings view says the energy the battery carries over it (Fredrik,
/// 29 Nov 2026).
@Suite struct SavingsForecastTests {
    static var calendar: Calendar { HistoryPeriodTests.calendar }
    static func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12, _ min: Int = 0) -> Double { HistoryPeriodTests.at(y, m, d, h, min) }

    static func wire(forecast: String?) throws -> JSON? {
        let today = forecast.map { #","forecast":\#($0)"# } ?? ""
        return try JSON(parsing: Array("""
        {"tz":"Europe/Stockholm","days":[
          {"day":"2026-11-28","saved_ore":834,"actual_cost_ore":4000,"baseline_cost_ore":4834,"priced_coverage_pct":1,"resolution":"slot"},
          {"day":"2026-11-29","saved_ore":-240,"actual_cost_ore":2240,"baseline_cost_ore":2000,"priced_coverage_pct":1,"resolution":"slot"\(today)}],
         "totals":{"saved_ore":594,"actual_cost_ore":6240,"baseline_cost_ore":6834,"priced_coverage_pct":1}}
        """.utf8))
    }

    static let shape = #"{"saved_ore":1320,"closing_saved_ore":1560,"plan_saved_ore":1800,"stored_wh":-2000,"stored_ore":-240,"stored_value_ore_kwh":120,"generated_at_ms":1,"basis":"plan_to_midnight"}"#

    /// The box's object read as it gave it; absent, null or half a
    /// forecast is none, and the totals never carry one.
    @Test func theForecastIsReadAsTheBoxGaveIt() throws {
        let a = Savings.answer(try Self.wire(forecast: Self.shape))
        let f = try #require(a.days.last?.forecast)
        #expect(f == Savings.Forecast(closingMinor: 1_560, planMinor: 1_800, storedWh: -2_000, storedMinor: -240))
        #expect(a.days.first?.forecast == nil)
        #expect(a.totals?.forecast == nil)
        #expect(Savings.answer(try Self.wire(forecast: nil)).days.last?.forecast == nil)
        #expect(Savings.answer(try Self.wire(forecast: "null")).days.last?.forecast == nil)
        #expect(Savings.answer(try Self.wire(forecast: #"{"plan_saved_ore":1800}"#)).days.last?.forecast == nil)
    }

    /// Day shows the closing figure, the day so far and the plan's part,
    /// and the stored energy the figure leaves out; yesterday stands under
    /// it, and it says when it is from once it is old.
    @Test func dayShowsWhereTheDayLands() throws {
        let now = Self.at(2026, 11, 29, 12)
        let current = MonthKey(year: 2026, month: 11)
        let week = Stamped(Savings.answer(try Self.wire(forecast: Self.shape)), asOfMs: now - 60_000, origin: .relay)
        AppWords.$language.withValue(.en) {
            let g = SavingsGlance.history(.today, month: current, current: current, week: week, monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            #expect(g.reading.figure == "15.60")
            #expect(g.reading.word == "Saved today, forecast")
            #expect(g.reading.kicker == nil)
            #expect(g.reading.lines == ["The plan adds 18.00\u{00A0}kr by midnight",
                                        "Battery: 2.0\u{00A0}kWh less at midnight, worth 2.40\u{00A0}kr"])
            // No finished day stands out on the chart under today's forecast.
            #expect(g.chart.focus == nil)
            #expect(g.compare == "YESTERDAY 8.34\u{00A0}KR")
            #expect(g.footer == " ")
            let old = Stamped(week.value, asOfMs: now - 20 * 60_000, origin: .relay)
            #expect(SavingsGlance.history(.today, month: current, current: current, week: old, monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK").footer == "AS OF 11:40")
        }
        AppWords.$language.withValue(.sv) {
            let g = SavingsGlance.history(.today, month: current, current: current, week: week, monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            #expect(g.reading.figure == "15,60")
            #expect(g.reading.word == "Sparat i dag, prognos")
            #expect(g.compare == "I GÅR 8,34\u{00A0}KR")
            #expect(g.reading.lines == ["Planen lägger till 18,00\u{00A0}kr till midnatt", "Batteriet: 2,0\u{00A0}kWh mindre vid midnatt, värt 2,40\u{00A0}kr"])
        }
    }

    /// A day the plan sees ending in a loss says so; a box with no
    /// forecast keeps yesterday, as before.
    @Test func aLossAndNoForecast() throws {
        let now = Self.at(2026, 11, 29, 12)
        let current = MonthKey(year: 2026, month: 11)
        let loss = #"{"closing_saved_ore":-500,"plan_saved_ore":-260,"stored_wh":40,"stored_ore":5}"#
        AppWords.$language.withValue(.en) {
            let week = Stamped(Savings.answer(try! Self.wire(forecast: loss)), asOfMs: now, origin: .relay)
            let g = SavingsGlance.history(.today, month: current, current: current, week: week, monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            #expect(g.reading.word == "Cost more today, forecast")
            #expect(g.reading.figure == "5.00")
            // Under 100 Wh carried over midnight is not worth a line.
            #expect(g.reading.lines.count == 1)
            let plain = Stamped(Savings.answer(try! Self.wire(forecast: nil)), asOfMs: now, origin: .relay)
            let y = SavingsGlance.history(.today, month: current, current: current, week: plain, monthSoFar: nil, problem: nil, nowMs: now, currency: "SEK")
            #expect(y.reading.word == "Saved yesterday")
            #expect(y.reading.figure == "8.34")
            #expect(y.compare == nil)
        }
    }
}

@MainActor
@Suite struct SavingsForecastModelTests {
    /// The demo box forecasts today, as Core does; an older box does not.
    @Test func theDemoBoxForecastsToday() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        w.home.savings.activate()
        await w.run(3_000)
        let today = try #require(w.home.savings.week?.value.days.last)
        let f = try #require(today.forecast)
        #expect(f.closingMinor == today.savedMinor + f.planMinor)

        let old = ReturnRig()
        old.box.forecastsToday = false
        old.dial()
        await old.run(3_000)
        old.home.savings.activate()
        await old.run(3_000)
        #expect(old.home.savings.week?.value.days.last?.forecast == nil)
    }
}
