import FTWShared
import SwiftUI

/// The price chart's shapes on one plot, from its `PriceChart`. A price
/// holds across its slot, so each slot is a bar: slot width less 1 px, top
/// corners rounded to 1.25 pt, square on zero, equal neighbours merged into
/// one pixel-snapped shape. The widget's still shapes draw these.
struct PricePaths {
    /// The bars by third of the window's range, the now slot apart.
    var cheap = Path()
    var middle = Path()
    var dear = Path()
    var now = Path()
    /// The bars where the plan acts, by what it does and by third. Empty
    /// for a chart built without a plan, or once the plan is old.
    var planned: [Planned: Path] = [:]
    struct Planned: Hashable {
        var kind: PriceChart.Planned
        var third: PriceChart.Third
    }
    /// Zero, one device pixel.
    var zero = Path()
    /// The window's average, across the plot.
    var average = Path()
    var averageY: CGFloat?
    /// The now rule, full height.
    var nowRule = Path()
    var nowX: CGFloat?
    /// Stubs where tomorrow's prices are still to come, and their hatch.
    var pending = Path()
    var pendingHatch = Path()
    /// `└──┘` under the cheapest two hours.
    var bracket = Path()
    var bracketSpan: ClosedRange<CGFloat>?
    var baseline: CGFloat = 0

    static let stub: CGFloat = 6

    init(_ chart: PriceChart, plot: CGRect, scale: CGFloat) {
        let scale = max(scale, 1)
        func snap(_ v: CGFloat) -> CGFloat { (v * scale).rounded() / scale }
        let origin = CGPoint(x: snap(plot.minX), y: snap(plot.minY))
        let map = YMap(domain: chart.domain, height: plot.height)
        let width = plot.width
        baseline = origin.y + snap(map.baseline)
        let px = 1 / scale

        func bars(_ keep: (Int) -> Bool) -> Path {
            let values = chart.shown.indices.map { keep($0) ? chart.shown[$0] : nil }
            var path = Path()
            for run in ChartPaths.runs(values, grid: chart.grid, width: width, map: map, scale: scale, maxRadius: 1.25) {
                let r = run.rect.offsetBy(dx: origin.x, dy: origin.y)
                let radii = run.value > 0
                    ? RectangleCornerRadii(topLeading: run.radius, bottomLeading: 0, bottomTrailing: 0, topTrailing: run.radius)
                    : RectangleCornerRadii(topLeading: 0, bottomLeading: run.radius, bottomTrailing: run.radius, topTrailing: 0)
                path.addPath(Path(roundedRect: r, cornerRadii: radii, style: .circular))
            }
            return path
        }
        let nowIndex = chart.nowIndex
        func plain(_ i: Int) -> Bool { i != nowIndex && chart.planned[i] == nil }
        cheap = bars { plain($0) && chart.thirds[$0] == .cheap }
        middle = bars { plain($0) && chart.thirds[$0] == .middle }
        dear = bars { plain($0) && chart.thirds[$0] == .dear }
        now = bars { $0 == nowIndex }
        var keys = Set<Planned>()
        for i in chart.planned.indices where i != nowIndex {
            if let kind = chart.planned[i], let third = chart.thirds[i] { keys.insert(Planned(kind: kind, third: third)) }
        }
        for key in keys {
            planned[key] = bars { $0 != nowIndex && chart.planned[$0] == key.kind && chart.thirds[$0] == key.third }
        }

        zero.move(to: CGPoint(x: origin.x, y: baseline + px / 2))
        zero.addLine(to: CGPoint(x: origin.x + width, y: baseline + px / 2))

        if let mean = chart.meanShown {
            let y = origin.y + snap(map.y(mean)) + px / 2
            averageY = y
            average.move(to: CGPoint(x: origin.x, y: y))
            average.addLine(to: CGPoint(x: origin.x + width, y: y))
        }

        if nowIndex != nil {
            let x = origin.x + snap(chart.grid.x(atMs: chart.nowMs, width: width)) + px / 2
            nowX = x
            nowRule.move(to: CGPoint(x: x, y: origin.y))
            nowRule.addLine(to: CGPoint(x: x, y: origin.y + plot.height))
        }

        if let p = chart.pending {
            let x0 = origin.x + snap(chart.grid.x(atMs: chart.grid.startMs(p.lowerBound), width: width))
            let x1 = origin.x + snap(chart.grid.x(atMs: chart.grid.endMs(p.upperBound), width: width))
            let rect = CGRect(x: x0, y: baseline - Self.stub, width: max(0, x1 - x0), height: Self.stub)
            pending = Path(rect)
            var x = x0 - Self.stub
            while x < x1 {
                pendingHatch.move(to: CGPoint(x: x, y: rect.maxY))
                pendingHatch.addLine(to: CGPoint(x: x + Self.stub, y: rect.minY))
                x += 3
            }
        }

        if let c = chart.cheapest {
            let x0 = origin.x + snap(chart.grid.x(atMs: chart.grid.startMs(c.lowerBound), width: width)) + px / 2
            let x1 = origin.x + snap(chart.grid.x(atMs: chart.grid.endMs(c.upperBound), width: width)) - px * 1.5
            let y = origin.y + plot.height + 6
            bracketSpan = x0...max(x0, x1)
            bracket.move(to: CGPoint(x: x0, y: y - 3))
            bracket.addLine(to: CGPoint(x: x0, y: y))
            bracket.addLine(to: CGPoint(x: max(x0, x1), y: y))
            bracket.addLine(to: CGPoint(x: max(x0, x1), y: y - 3))
        }
    }
}

/// What the price charts share: the frame, the plan's hues and how strong
/// a level makes them, and mono labels that fit. The price view draws its
/// curve (`PriceCurveDrawing`) and the widgets their still bars with these.
enum PriceBarsDrawing {
    /// The frame a price chart draws in, for axis and kicker sizes; the
    /// right gutter holds the widest of `labels` (the average's word and
    /// figure).
    static func frame(axis: CGFloat, kicker: CGFloat, tag: CGFloat, labels: [String]) -> ChartFrame {
        ChartFrame(top: tag * 1.35 + 6, bottom: 6 + 3 + kicker * 1.35 + 3 + axis * 1.35, trailing: ChartGutter.trailing(labels, size: axis),
                   leading: 8)
    }

    /// The colour of what the plan does, as Now's strip has it.
    static func hue(_ kind: PriceChart.Planned) -> Color {
        switch kind {
        case .stores: return Theme.stores
        case .gives: return Theme.gives
        case .sells: return Theme.grid
        case .car: return Theme.car
        }
    }

    /// The dearer the price, the stronger its colour, so the level still
    /// reads where the plan colours the bar.
    static func strength(_ third: PriceChart.Third) -> Double {
        switch third {
        case .cheap: return 0.55
        case .middle: return 0.72
        case .dear: return 0.9
        }
    }

    /// A mono label that fits `width`: at its size if it can, else as much
    /// smaller as it needs, down to 70 %.
    static func fitted(_ string: String, size: CGFloat, width: CGFloat, color: Color = Theme.ink3, in g: GraphicsContext) -> GraphicsContext.ResolvedText {
        let text = g.resolve(ChartText.label(string, size: size, color: color))
        let w = text.measure(in: CGSize(width: CGFloat.infinity, height: .infinity)).width
        guard w > width, w > 0 else { return text }
        return g.resolve(ChartText.label(string, size: max(size * 0.7, (size * width / w).rounded(.down)), color: color))
    }
}

/// The same bars as still shapes, for a widget: no Canvas, no motion and
/// no finger, in the plan's colours where it acts, as the price view.
/// Tinted and clear home screens draw them in one colour, by level.
struct PriceBarsStill: View {
    let chart: PriceChart
    var monochrome = false
    /// A price axis in a right gutter, as the price view has: a faint dashed
    /// line at each round price with its figure, and the average's word and
    /// figure by its dotted rule (HuggeK, srcfl/ftw-app#97: what does the
    /// dashed line say?).
    var axis = false
    @Environment(\.displayScale) private var scale

    /// The axis figures' mono size.
    static let axisSize: CGFloat = 9

    var body: some View {
        GeometryReader { geo in
            let labels = [PriceChart.averageWord, chart.meanText] + chart.lines.map(\.label)
            let gutter = axis ? ChartGutter.trailing(labels, size: Self.axisSize) : 0
            let frame = ChartFrame(top: 2, bottom: 22, trailing: gutter)
            let plot = frame.plot(in: geo.size)
            let p = PricePaths(chart, plot: plot, scale: scale)
            let ink: Color = monochrome ? .primary : Theme.ink
            let dim: AnyShapeStyle = monochrome ? AnyShapeStyle(.secondary) : AnyShapeStyle(Theme.ink3)
            let px = 1 / max(scale, 1)
            let map = YMap(domain: chart.domain, height: plot.height)
            let lineYs: [(label: String, y: CGFloat)] = axis ? chart.lines.map { line in
                (line.label, ((plot.minY + map.y(line.value)) * max(scale, 1)).rounded() / max(scale, 1) + px / 2)
            } : []
            ZStack(alignment: .topLeading) {
                if axis {
                    Path { path in
                        for line in lineYs {
                            path.move(to: CGPoint(x: plot.minX, y: line.y))
                            path.addLine(to: CGPoint(x: plot.maxX, y: line.y))
                        }
                    }
                    .stroke(ink.opacity(0.16), style: StrokeStyle(lineWidth: px, lineCap: .butt, lineJoin: .round, dash: [3, 3]))
                    ForEach(lineYs.filter { line in p.averageY.map { abs($0 - line.y) >= Self.axisSize * 2.4 } ?? true }, id: \.label) { line in
                        Text(verbatim: line.label)
                            .font(.system(size: Self.axisSize, design: .monospaced))
                            .foregroundStyle(dim)
                            .fixedSize()
                            .frame(width: gutter, alignment: .leading)
                            .position(x: plot.maxX + 3 + gutter / 2, y: line.y)
                    }
                    if let y = p.averageY {
                        VStack(alignment: .leading, spacing: 0) {
                            Text(verbatim: PriceChart.averageWord)
                            Text(verbatim: chart.meanText)
                                .foregroundStyle(monochrome ? AnyShapeStyle(.primary) : AnyShapeStyle(Theme.ink2))
                        }
                        .font(.system(size: Self.axisSize, design: .monospaced))
                        .foregroundStyle(dim)
                        .fixedSize()
                        .frame(width: gutter, alignment: .leading)
                        .position(x: plot.maxX + 3 + gutter / 2, y: y)
                    }
                }
                p.cheap.fill(monochrome ? ink.opacity(0.32) : Theme.level(.cheap).opacity(PriceBarsDrawing.strength(.cheap)))
                p.middle.fill(monochrome ? ink.opacity(0.5) : Theme.level(.middle).opacity(PriceBarsDrawing.strength(.middle)))
                p.dear.fill(monochrome ? ink.opacity(0.8) : Theme.level(.dear).opacity(PriceBarsDrawing.strength(.dear)))
                ForEach(p.planned.keys.sorted(by: Self.order), id: \.self) { key in
                    p.planned[key]?.fill(monochrome ? ink.opacity(PlanStripDrawing.ink(key.third)) : PriceBarsDrawing.hue(key.kind).opacity(PriceBarsDrawing.strength(key.third)))
                }
                p.now.fill(ink).widgetAccentable()
                p.zero.stroke(ink.opacity(0.35), style: StrokeStyle(lineWidth: 1 / max(scale, 1), lineCap: .butt, lineJoin: .round))
                p.pendingHatch.stroke(ink.opacity(0.4), style: StrokeStyle(lineWidth: 1 / max(scale, 1), lineCap: .butt, lineJoin: .round))
                    .clipShape(p.pending)
                p.average.stroke(ink.opacity(0.6), style: StrokeStyle(lineWidth: 1, lineCap: .butt, lineJoin: .round, dash: [1, 3]))
                p.bracket.stroke(ink.opacity(0.7), style: StrokeStyle(lineWidth: 1, lineCap: .round, lineJoin: .round))
                ForEach(chart.hours, id: \.ms) { tick in
                    Text(verbatim: tick.label)
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(monochrome ? AnyShapeStyle(.secondary) : AnyShapeStyle(Theme.ink3))
                        .fixedSize()
                        .position(x: plot.minX + chart.grid.x(atMs: tick.ms, width: plot.width), y: geo.size.height - 6)
                }
            }
        }
    }

    /// A fixed order for the planned fills, so a redraw never shuffles them.
    static func order(_ a: PricePaths.Planned, _ b: PricePaths.Planned) -> Bool {
        (a.kind.order, a.third.rawValue) < (b.kind.order, b.third.rawValue)
    }
}

extension PriceChart.Planned {
    /// Storing first, then giving, selling and the car.
    var order: Int {
        switch self {
        case .stores: return 0
        case .gives: return 1
        case .sells: return 2
        case .car: return 3
        }
    }
}
