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
///
/// The card keeps one shape from the first frame, so its arrival moves
/// nothing under it: redacted while today's row is on its way, the box's
/// figures once it comes, and a dash where the box has none. Figures come
/// from today's row alone, never another day's.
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
    /// Nothing of today from the box yet: the shape alone, redacted.
    public var placeholder: Bool
    /// "SAVED ON THIS PHONE · AS OF 14:10" for a copy kept on this phone,
    /// "AS OF 14:10" once a quarter hour old, as the savings screen says
    /// it; " " while fresh, so the line holds its room.
    public var footer: String

    /// The widest the footer gets, for the room it holds.
    public static var widestFooter: String {
        (NodeWords.text("SAVED ON THIS PHONE") + " · " + NodeWords.format("AS OF %@", AppWords.text("Wed") + " 23:59")).uppercased()
    }

    /// Today's row of the week, on the household's clock.
    public static func make(_ week: Stamped<Savings.Answer>?, problem: String? = nil, nowMs: Double, currency: String) -> TodayMoney {
        let money = SavingsMoney(currency: currency)
        guard let week else {
            return problem.map { none(money, line: $0, footer: " ") } ?? waiting(money)
        }
        let zone = EVText.householdZone(boxTZ: week.value.tz)
        let calendar = EVText.calendar(zone)
        let today = Savings.dayName(nowMs, calendar: calendar)
        let fresh = !week.fromCache && nowMs - week.asOfMs < PeriodEnergyModel.oldMs
        let footer = fresh ? " " : SavingsGlance.footer(week, nowMs: nowMs, zone: zone)
        guard let row = week.value.days.last(where: { $0.day == today }) else {
            // A copy from before today, or kept on this phone, says nothing
            // of today: the box's answer is on its way. The box's own word
            // from today without the row has nothing to show.
            let askedToday = !week.fromCache && Savings.dayName(week.asOfMs, calendar: calendar) == today
            return askedToday ? none(money, line: NodeWords.text("not counted yet"), footer: footer) : waiting(money)
        }
        guard row.priced else { return none(money, line: NodeWords.text("no price today"), footer: footer) }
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
        return TodayMoney(cost: cost, saving: saving, placeholder: false, footer: footer)
    }

    /// The card's shape before today's row has come, redacted: never a
    /// figure the box gave.
    static func waiting(_ money: SavingsMoney) -> TodayMoney {
        TodayMoney(
            cost: Column(kicker: NodeWords.text("COST SO FAR"), figure: money.text(14_200),
                         sub: NodeWords.format("no solar or battery %@", money.text(15_400)), known: false),
            saving: Column(kicker: NodeWords.text("SAVED TODAY"), figure: money.text(1_200),
                           sub: NodeWords.text("forecast to midnight"), known: false),
            placeholder: true, footer: " ")
    }

    /// No money for today, and why under the cost.
    static func none(_ money: SavingsMoney, line: String, footer: String) -> TodayMoney {
        TodayMoney(
            cost: Column(kicker: NodeWords.text("COST SO FAR"), figure: "—", sub: line, known: false),
            saving: Column(kicker: NodeWords.text("SAVED TODAY"), figure: "—", sub: " ", known: false),
            placeholder: false, footer: footer)
    }
}
