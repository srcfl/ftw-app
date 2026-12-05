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

    /// The box's word, `ago` before now.
    func week(_ today: JSON, ago: Double = 60_000, origin: StampOrigin = .relay) -> Stamped<Savings.Answer> {
        Stamped(answer(today), asOfMs: G.now - ago, origin: origin)
    }

    func with(_ row: JSON, forecast: JSON) -> JSON {
        guard case .object(var pairs) = row else { return row }
        pairs.append(("forecast", forecast))
        return .object(pairs)
    }

    @Test func theCostSoFarAndTheForecastSaving() {
        let today = with(G.row("2026-10-15", saved: 1_200, actual: 14_200), forecast: ["closing_saved_ore": 2_700, "plan_saved_ore": 1_500, "stored_wh": 0, "stored_ore": 0])
        AppWords.$language.withValue(.en) {
            let money = TodayMoney.make(week(today), nowMs: G.now, currency: "SEK")
            #expect(money.cost == .init(kicker: "COST SO FAR", figure: "142\u{00A0}kr", sub: "no solar or battery 154\u{00A0}kr", known: true))
            #expect(money.saving == .init(kicker: "SAVED TODAY", figure: "27.00\u{00A0}kr", sub: "forecast to midnight", known: true))
        }
        AppWords.$language.withValue(.sv) {
            let money = TodayMoney.make(week(today), nowMs: G.now, currency: "SEK")
            #expect(money.cost.kicker == "KOSTNAD HITTILLS" && money.cost.sub == "utan sol och batteri 154\u{00A0}kr")
            #expect(money.saving.figure == "27,00\u{00A0}kr" && money.saving.sub == "prognos till midnatt")
        }
    }

    /// Without the box's forecast a day's saving waits for the day's end.
    @Test func noForecastNoSavingYet() {
        AppWords.$language.withValue(.en) {
            let money = TodayMoney.make(week(G.row("2026-10-15", saved: -300)), nowMs: G.now, currency: "SEK")
            #expect(money.saving == .init(kicker: "SAVED TODAY", figure: "—", sub: "known after midnight", known: false))
        }
    }

    /// Money lost and money earned say so in words, never with a minus.
    @Test func lossAndEarningsInWords() {
        let today = with(G.row("2026-10-15", saved: 500, actual: -800), forecast: ["closing_saved_ore": -400, "plan_saved_ore": -900])
        AppWords.$language.withValue(.en) {
            let money = TodayMoney.make(week(today), nowMs: G.now, currency: "SEK")
            #expect(money.cost.kicker == "EARNED SO FAR" && money.cost.figure == "8.00\u{00A0}kr")
            #expect(money.saving.kicker == "COST MORE TODAY" && money.saving.figure == "4.00\u{00A0}kr")
        }
    }

    /// Before today's row has come the card keeps its shape, redacted, and
    /// shows no other day's figures: nothing yet, or only yesterday's copy.
    @Test func waitingForTodaysRowKeepsTheShape() {
        let nothing = TodayMoney.make(nil, nowMs: G.now, currency: "SEK")
        #expect(nothing.placeholder && nothing.footer == " ")
        let rows = Savings.answer(G.wire([G.row("2026-10-14", saved: 900)], totals: 900))
        let lastNight = G.now - 15 * 3_600_000
        for origin in [StampOrigin.cache, .relay] {
            let money = TodayMoney.make(Stamped(rows, asOfMs: lastNight, origin: origin), nowMs: G.now, currency: "SEK")
            #expect(money.placeholder && money.footer == " ")
        }
        // Kept on this phone today, without today's row: still on its way.
        #expect(TodayMoney.make(Stamped(rows, asOfMs: G.now - 60_000, origin: .cache), nowMs: G.now, currency: "SEK").placeholder)
    }

    /// The box's own word from today with no money for today: a dash and
    /// why, in the same shape.
    @Test func aDashWhenTheBoxHasNone() {
        AppWords.$language.withValue(.en) {
            let unpriced = TodayMoney.make(week(G.row("2026-10-15", saved: 0, resolution: "no_prices")), nowMs: G.now, currency: "SEK")
            #expect(!unpriced.placeholder && unpriced.cost == .init(kicker: "COST SO FAR", figure: "—", sub: "no price today", known: false))
            #expect(unpriced.saving.figure == "—" && !unpriced.saving.known)
            let rows = Savings.answer(G.wire([G.row("2026-10-14", saved: 900)], totals: 900))
            let notYet = TodayMoney.make(Stamped(rows, asOfMs: G.now - 60_000, origin: .relay), nowMs: G.now, currency: "SEK")
            #expect(!notYet.placeholder && notYet.cost.sub == "not counted yet")
            let failed = TodayMoney.make(nil, problem: "Your box did not answer.", nowMs: G.now, currency: "SEK")
            #expect(!failed.placeholder && failed.cost.sub == "Your box did not answer." && failed.cost.figure == "—")
        }
    }

    /// A copy kept on this phone says so and when, as the savings screen
    /// does; the box's word says when only once a quarter hour old.
    @Test func aKeptOrOldCopySaysWhen() {
        let today = G.row("2026-10-15", saved: 1_200, actual: 14_200)
        AppWords.$language.withValue(.en) {
            #expect(TodayMoney.make(week(today), nowMs: G.now, currency: "SEK").footer == " ")
            let kept = TodayMoney.make(week(today, ago: 22 * 60_000, origin: .cache), nowMs: G.now, currency: "SEK")
            #expect(kept.footer == "SAVED ON THIS PHONE · AS OF 14:10" && kept.cost.figure == "142\u{00A0}kr")
            #expect(TodayMoney.make(week(today, ago: 22 * 60_000), nowMs: G.now, currency: "SEK").footer == "AS OF 14:10")
            #expect(TodayMoney.widestFooter.count >= kept.footer.count)
        }
        AppWords.$language.withValue(.sv) {
            #expect(TodayMoney.make(week(today, ago: 22 * 60_000, origin: .cache), nowMs: G.now, currency: "SEK").footer == "SPARAD PÅ TELEFONEN · PER 14:10")
        }
    }
}
