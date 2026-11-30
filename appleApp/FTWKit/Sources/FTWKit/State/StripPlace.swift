import Foundation

/// Where the plan's strip sits on Now. Its column runs from the bar to
/// `foot` over the tab bar. The plan block (the car's row where the home
/// has a car, then the strip) holds the column's foot at its least height
/// plus what `NowLayout` grows the price row by, and the flow takes the
/// room above. A function of the page, the type sizes and the home's shape
/// alone, so nothing moves when data arrives. Plan once put its own strip
/// in the same place (Hannes, 21 Nov 2026); since 30 Nov 2026 the strip is
/// Now's alone.
public struct StripPlace: Equatable, Sendable {
    /// Under Now's plan, over the tab bar.
    public static let foot: CGFloat = 16
    /// Between the car's row and the strip on Now.
    public static let carGap: CGFloat = 18
    /// Wider than high by this much, and Now's flow and plan stand side by
    /// side.
    public static let wide: CGFloat = 1.2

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

    /// Now stands its flow and plan side by side in a window this shape.
    public static func sideBySide(_ size: CGSize) -> Bool {
        size.width > size.height * wide
    }
}

extension NowFlow {
    /// What Now's drawing shows: the stream's readings, the cached home's
    /// nodes before the first one, or the bare shape of a home on a phone
    /// that has never heard from its box. The nodes give the flow its
    /// least height and say whether the car's row stands over the strip.
    @MainActor
    public static func drawn(site: SiteModel, loadpoints: LoadpointsModel) -> [NodeReading] {
        if site.session.fields.isEmpty, (site.kept?.nodes ?? []).isEmpty { return skeleton }
        // The stream carries the car's watts; a box that leaves them out
        // gets the charger's last answer, with its age.
        return readings(site: site, loadpoints: loadpoints)
    }
}
