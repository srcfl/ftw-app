import Foundation

/// Where the plan's strip sits on Now, and so on Plan: one height and one
/// place on both, so a switch of tab leaves the strip where it was (Hannes,
/// 21 Nov 2026: the price chart the same size on Home and Plan, "so it stays
/// in the exact same spot when switching between pages").
///
/// Now sets it. Its column runs from the bar to `foot` over the tab bar.
/// The plan block (the car's row where the home has a car, then the strip)
/// holds the column's foot at its least height plus what `NowLayout` grows
/// the price row by, and the flow takes the room above. Plan works the same
/// out from the same page and the same home, and puts the dial in the room
/// over the strip (`dial`), so either tab may open first. A function of the
/// page, the type sizes and the home's shape alone, so nothing moves when
/// data arrives.
public struct StripPlace: Equatable, Sendable {
    /// Under Now's plan, over the tab bar.
    public static let foot: CGFloat = 16
    /// Between the car's row and the strip on Now.
    public static let carGap: CGFloat = 18
    /// Wider than high by this much, and Now's flow and plan stand side by
    /// side: the strip has no place Plan could share.
    public static let wide: CGFloat = 1.2
    /// The dial at its largest, and the least it may shrink to before the
    /// plan stacks it over the strip and scrolls instead.
    public static let mostDial: CGFloat = 340
    public static let leastDial: CGFloat = 200
    /// The least ground between the dial and the strip.
    public static let dialGap: CGFloat = 16

    /// Now's layout of the page: the flow, its place and the price row.
    public let now: NowLayout
    /// From the top of the column to the top of Now's plan block.
    public let planTop: CGFloat
    /// The plan block's height: its least, plus what the price row grows by.
    public let planHeight: CGFloat
    /// From the top of the column to the top of the strip.
    public let top: CGFloat
    /// The strip's height: its least, plus what the price row grows by.
    public let height: CGFloat

    /// The height of the strip's price row.
    public var price: CGFloat { now.price }

    /// - column: from the bar to `foot` over the tab bar.
    /// - plan: Now's plan block at its least, with a 20 pt price row.
    /// - carRow: the part of that block over the strip: the car's row and
    ///   `carGap`, or none.
    /// - least: the height the home's shape needs (`FlowPlan.least`).
    public init(column: CGFloat, plan: CGFloat, carRow: CGFloat = 0, least: CGFloat = NowLayout.minFlow) {
        let column = max(0, column)
        now = NowLayout(room: column - plan, least: least)
        planHeight = plan + now.grow
        planTop = column - planHeight
        top = planTop + carRow
        height = planHeight - carRow
    }

    /// From the parts Plan measures: the strip at its least, and Now's car
    /// row where the home has a car.
    public static func parts(column: CGFloat, strip: CGFloat, car: CGFloat?, least: CGFloat = NowLayout.minFlow) -> StripPlace {
        let over = car.map { $0 + carGap } ?? 0
        return StripPlace(column: column, plan: strip + over, carRow: over, least: least)
    }

    /// Now stands its flow and plan side by side in a window this shape.
    public static func sideBySide(_ size: CGSize) -> Bool {
        size.width > size.height * wide
    }

    /// The dial's side, and its top from the top of the column.
    public struct Dial: Equatable, Sendable {
        public let side: CGFloat
        public let y: CGFloat
    }

    /// The dial over the strip on Plan, whose content starts `inset` under
    /// the bar: as large as the room allows, up to `mostDial` and the width,
    /// and centred in that room, at least `dialGap` over the strip, with
    /// `under` kept between it and the strip for its legend. Nil where the
    /// room holds less than `leastDial`: there the plan stacks the dial over
    /// the strip and scrolls.
    public func dial(width: CGFloat, inset: CGFloat, under: CGFloat = 0) -> Dial? {
        let room = top - inset - Self.dialGap - under
        let side = min(Self.mostDial, width, room)
        guard side >= Self.leastDial else { return nil }
        return Dial(side: side, y: inset + (room - side) / 2)
    }
}

extension NowFlow {
    /// What Now's drawing shows: the stream's readings, the cached home's
    /// nodes before the first one, or the bare shape of a home on a phone
    /// that has never heard from its box. The nodes give the flow its
    /// least height and say whether the car's row stands over the strip,
    /// so Plan reads them too.
    @MainActor
    public static func drawn(site: SiteModel, loadpoints: LoadpointsModel) -> [NodeReading] {
        if site.session.fields.isEmpty, (site.kept?.nodes ?? []).isEmpty { return skeleton }
        // The stream carries the car's watts; a box that leaves them out
        // gets the charger's last answer, with its age.
        return readings(site: site, loadpoints: loadpoints)
    }
}
