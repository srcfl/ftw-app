import Foundation

/// Where Now's plan block sits: the price card and the pass card under it
/// (HannesB's design, Fredrik 5 Dec 2026). Its column runs from the bar to
/// `foot` over the tab bar. The block holds the column's foot at its least
/// height plus what `NowLayout` grows the price chart by, and the flow
/// takes the room above. A function of the page, the type sizes and the
/// home's shape alone, so nothing moves when data arrives.
public struct StripPlace: Equatable, Sendable {
    /// Under Now's plan, over the tab bar.
    public static let foot: CGFloat = 16
    /// Between the price card and the pass card on Now.
    public static let cardGap: CGFloat = 12
    /// Wider than high by this much, and Now's flow and plan stand side by
    /// side.
    public static let wide: CGFloat = 1.2

    /// Now's layout of the page: the flow, its place and the price chart.
    public let now: NowLayout
    /// From the top of the column to the top of Now's plan block.
    public let planTop: CGFloat
    /// The plan block's height: its least, plus what the chart grows by.
    public let planHeight: CGFloat

    /// What the price chart grows by past its least.
    public var grow: CGFloat { now.grow }

    /// - column: from the bar to `foot` over the tab bar.
    /// - plan: Now's plan block at its least.
    /// - least: the height the home's shape needs (`FlowPlan.least`).
    public init(column: CGFloat, plan: CGFloat, least: CGFloat = NowLayout.minFlow) {
        let column = max(0, column)
        now = NowLayout(room: column - plan, least: least)
        planHeight = plan + now.grow
        planTop = column - planHeight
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
    /// least height.
    @MainActor
    public static func drawn(site: SiteModel, loadpoints: LoadpointsModel) -> [NodeReading] {
        if site.session.fields.isEmpty, (site.kept?.nodes ?? []).isEmpty { return skeleton }
        // The stream carries the car's watts; a box that leaves them out
        // gets the charger's last answer, with its age.
        return readings(site: site, loadpoints: loadpoints)
    }
}
