import FTWShared
import SwiftUI
import WidgetKit

/// The hours ahead as the block-glyph scale (▁▂▃▄▅▆▇█): one bar per slot,
/// its height the price in eight steps from zero (`PriceScale`). Ink,
/// stronger for the slot that holds now, or where `planned` says the plan
/// acts, the colour of what it does then, stronger the dearer, as the
/// phone's price view; never red and green, because a price is a level,
/// not a state. Still paths, so a complication draws it as cheaply as the
/// app.
struct BlockBars: View {
    let bars: [PriceStrip.Bar]
    /// A stretch to stand out, by time: its bars in full ink and the rest
    /// faint. Without one, the slot that holds now does.
    var highlight: ClosedRange<Double>? = nil
    /// Per bar, what the plan does then (`PriceGlance.Moment.curvePlanned`).
    /// Empty draws every bar in ink.
    var planned: [PriceChart.Planned?] = []

    var body: some View {
        GeometryReader { geo in
            let colours = colouredPaths(geo.size)
            ZStack {
                path(geo.size, strong: false).fill(Theme.ink.opacity(highlight == nil ? 0.55 : 0.3))
                ForEach(colours.keys.sorted(by: PriceBarsStill.order), id: \.self) { key in
                    colours[key]?.fill(PriceBarsDrawing.hue(key.kind).opacity(PriceBarsDrawing.strength(key.third)))
                }
                path(geo.size, strong: true).fill(Theme.ink)
                    .widgetAccentable()
            }
        }
    }

    /// What the plan does in bar `i`, unless the bar stands out in ink.
    private func kind(_ i: Int) -> PriceChart.Planned? {
        guard i < planned.count, !strong(bars[i]) else { return nil }
        return planned[i]
    }

    /// The planned bars, by what the plan does and by third.
    private func colouredPaths(_ size: CGSize) -> [PricePaths.Planned: Path] {
        guard planned.contains(where: { $0 != nil }) else { return [:] }
        let thirds = PriceBlocks.thirds(bars.map(\.minor))
        var out: [PricePaths.Planned: Path] = [:]
        for (i, rect) in rects(size) {
            guard let k = kind(i) else { continue }
            out[PricePaths.Planned(kind: k, third: thirds[i]), default: Path()].addRect(rect)
        }
        return out
    }

    private func strong(_ b: PriceStrip.Bar) -> Bool {
        guard let highlight else { return b.current }
        return b.startMs < highlight.upperBound && b.endMs > highlight.lowerBound
    }

    private func path(_ size: CGSize, strong wanted: Bool) -> Path {
        var p = Path()
        for (i, rect) in rects(size) where strong(bars[i]) == wanted && (wanted || kind(i) == nil) {
            p.addRect(rect)
        }
        return p
    }

    /// Each bar's rectangle, its height the price in eight steps.
    private func rects(_ size: CGSize) -> [(Int, CGRect)] {
        let scale = PriceScale(bars.map(\.minor))
        let gap: CGFloat = bars.count > 30 ? 0.5 : 1
        let w = (size.width - gap * CGFloat(max(bars.count - 1, 0))) / CGFloat(max(bars.count, 1))
        let step = size.height / CGFloat(PlanDial.levels)
        return bars.enumerated().map { i, b in
            let h = step * CGFloat(scale.step(b.minor))
            return (i, CGRect(x: CGFloat(i) * (w + gap), y: size.height - h, width: max(0.6, w), height: h))
        }
    }
}
