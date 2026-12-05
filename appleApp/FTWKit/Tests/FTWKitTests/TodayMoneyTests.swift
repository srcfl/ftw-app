import Foundation
import Testing
@testable import FTWKit
import FTWShared

/// Today's money under the plan's clock, from the box's own row for today:
/// the cost so far beside a home with no solar or battery, and the saving
/// where the box's forecast puts it at midnight.
@Suite struct TodayMoneyTests {
    typealias G = SavingsGlanceTests

    func answer(_ today: JSON) -> Savings.Answer {
        Savings.answer(G.wire([G.row("2026-10-14", saved: 900), today], totals: 1_900))
    }

    func with(_ row: JSON, forecast: JSON) -> JSON {
        guard case .object(var pairs) = row else { return row }
        pairs.append(("forecast", forecast))
        return .object(pairs)
    }

    @Test func theCostSoFarAndTheForecastSaving() throws {
        let today = with(G.row("2026-10-15", saved: 1_200, actual: 14_200), forecast: ["closing_saved_ore": 2_700, "plan_saved_ore": 1_500, "stored_wh": 0, "stored_ore": 0])
        try AppWords.$language.withValue(.en) {
            let money = try #require(TodayMoney.make(answer(today), nowMs: G.now, currency: "SEK"))
            #expect(money.cost == .init(kicker: "COST SO FAR", figure: "142\u{00A0}kr", sub: "no solar or battery 154\u{00A0}kr", known: true))
            #expect(money.saving == .init(kicker: "SAVED TODAY", figure: "27.00\u{00A0}kr", sub: "forecast to midnight", known: true))
        }
        try AppWords.$language.withValue(.sv) {
            let money = try #require(TodayMoney.make(answer(today), nowMs: G.now, currency: "SEK"))
            #expect(money.cost.kicker == "KOSTNAD HITTILLS" && money.cost.sub == "utan sol och batteri 154\u{00A0}kr")
            #expect(money.saving.figure == "27,00\u{00A0}kr" && money.saving.sub == "prognos till midnatt")
        }
    }

    /// Without the box's forecast a day's saving waits for the day's end.
    @Test func noForecastNoSavingYet() throws {
        try AppWords.$language.withValue(.en) {
            let money = try #require(TodayMoney.make(answer(G.row("2026-10-15", saved: -300)), nowMs: G.now, currency: "SEK"))
            #expect(money.saving == .init(kicker: "SAVED TODAY", figure: "—", sub: "known after midnight", known: false))
        }
    }

    /// Money lost and money earned say so in words, never with a minus.
    @Test func lossAndEarningsInWords() throws {
        let today = with(G.row("2026-10-15", saved: 500, actual: -800), forecast: ["closing_saved_ore": -400, "plan_saved_ore": -900])
        try AppWords.$language.withValue(.en) {
            let money = try #require(TodayMoney.make(answer(today), nowMs: G.now, currency: "SEK"))
            #expect(money.cost.kicker == "EARNED SO FAR" && money.cost.figure == "8.00\u{00A0}kr")
            #expect(money.saving.kicker == "COST MORE TODAY" && money.saving.figure == "4.00\u{00A0}kr")
        }
    }

    /// Nothing before the box has today's row, or without a price for it.
    @Test func nothingWithoutTodaysPricedRow() {
        #expect(TodayMoney.make(nil, nowMs: G.now, currency: "SEK") == nil)
        let yesterday = Savings.answer(G.wire([G.row("2026-10-14", saved: 900)], totals: 900))
        #expect(TodayMoney.make(yesterday, nowMs: G.now, currency: "SEK") == nil)
        #expect(TodayMoney.make(answer(G.row("2026-10-15", saved: 0, resolution: "no_prices")), nowMs: G.now, currency: "SEK") == nil)
    }
}
