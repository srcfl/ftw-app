import Foundation
import FTWShared

/// Today's money under the plan's clock (HannesB's design, Fredrik 5 Dec
/// 2026): what the day has cost so far beside what a home with no solar
/// or battery would have paid, and where the box expects today's saving to
/// land at midnight. From the box's own figures (`GET /api/savings/daily`),
/// never worked out on the phone.
///
/// The box gives no forecast of the day's cost, so the cost is the day so
/// far and says so. A box without today's forecast (before srcfl/ftw#2135)
/// gives no saving until the day is over: mid-day a battery charged for
/// the evening reads as a loss (xorath and Fredrik, 10 Nov 2026).
public struct TodayMoney: Equatable, Sendable {
    public struct Column: Equatable, Sendable {
        /// Mono caps: "COST SO FAR".
        public var kicker: String
        /// "142 kr", or "—" while unknown.
        public var figure: String
        /// One short line under the figure.
        public var sub: String
        public var known: Bool
    }

    public var cost: Column
    public var saving: Column

    /// Today's row of `answer`, on the household's clock. Nil before the box
    /// has a row for today, and when it had no price for it.
    public static func make(_ answer: Savings.Answer?, nowMs: Double, currency: String) -> TodayMoney? {
        guard let answer else { return nil }
        let calendar = EVText.calendar(EVText.householdZone(boxTZ: answer.tz))
        let today = Savings.dayName(nowMs, calendar: calendar)
        guard let row = answer.days.last(where: { $0.day == today }), row.priced else { return nil }
        let money = SavingsMoney(currency: currency)
        func lost(_ m: Double) -> Bool { m < 0 && money.figure(m) != money.figure(0) }

        let cost = Column(
            kicker: NodeWords.text(lost(row.actualMinor) ? "EARNED SO FAR" : "COST SO FAR"),
            figure: money.text(row.actualMinor),
            sub: NodeWords.format("no solar or battery %@", money.text(row.baselineMinor)),
            known: true
        )
        let saving: Column
        if let f = row.forecast {
            saving = Column(
                kicker: NodeWords.text(lost(f.closingMinor) ? "COST MORE TODAY" : "SAVED TODAY"),
                figure: money.text(f.closingMinor),
                sub: NodeWords.text("forecast to midnight"),
                known: true
            )
        } else {
            saving = Column(kicker: NodeWords.text("SAVED TODAY"), figure: "—", sub: NodeWords.text("known after midnight"), known: false)
        }
        return TodayMoney(cost: cost, saving: saving)
    }
}
