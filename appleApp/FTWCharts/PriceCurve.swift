import FTWShared
import SwiftUI

/// The price view's chart, as `elpris.dc.html` draws it: one stepped line
/// over a filled body, a price holding across its slot or its day, on the
/// scale `PriceScale.drawn` gives. The line runs from the cheapest
/// price's blue to the dearest's gold by height. What has gone by today
/// is fainter, as is a day or month the box holds only part of; a slot or
/// day it holds nothing for is a dotted baseline. Dashed lines at three to five round prices carry their
/// figures in the right gutter, the average is a dotted rule with its word
/// and figure there, now is a thin rule with a dot on the line, the
/// cheapest two hours are bracketed and named under the plot, and the
/// time runs along the foot. Before tomorrow's prices are out, a hatched
/// stub in the gutter says when they come.
struct PriceCurveDrawing: ChartDrawing {
    let chart: PriceChart
    let frame: ChartFrame
    var axis: CGFloat = 10
    var kicker: CGFloat = 10.5
    /// "TOMORROW", "~13:00", in the gutter's hatched stub; empty for none.
    var upcoming: [String] = []
    /// The whole window is on its way, as tomorrow before the market
    /// publishes it: a hatch at the foot rather than a dotted baseline.
    var waiting = false

    /// The frame, with room in the gutter for the widest of `labels`.
    static func frame(axis: CGFloat, kicker: CGFloat, tag: CGFloat, labels: [String]) -> ChartFrame {
        PriceBarsDrawing.frame(axis: axis, kicker: kicker, tag: tag, labels: labels)
    }

    /// One look a step takes: its colour's source and how faint it is.
    struct Style: Hashable {
        var kind: PriceChart.Planned?
        var third: PriceChart.Third
        var faint: Bool
    }

    func draw(in g: inout GraphicsContext, size: CGSize) {
        let plot = frame.plot(in: size)
        let scale = max(g.environment.displayScale, 1)
        let px = 1 / scale
        func snap(_ v: CGFloat) -> CGFloat { (v * scale).rounded() / scale }
        let map = YMap(domain: chart.domain, height: plot.height)
        let baseline = plot.minY + snap(map.baseline)
        func x(_ i: Int) -> CGFloat { plot.minX + chart.grid.x(atMs: chart.grid.startMs(i), width: plot.width) }
        func y(_ v: Double) -> CGFloat { plot.minY + map.y(v) }
        let averageY = chart.meanShown.map { snap(y($0)) + px / 2 }

        // The y axis: a dashed line at each round price, its figure in the
        // gutter unless the average's own figure sits there.
        // A window with no price has no scale to read either.
        let upcomingTop = upcoming.isEmpty ? plot.maxY + axis : (plot.maxY - 14 - 3 - CGFloat(upcoming.count) * axis * 1.15 - axis * 0.6)
        var grid = Path()
        for line in chart.lines where line.value != 0 && !chart.isEmpty {
            let ly = snap(y(line.value)) + px / 2
            grid.move(to: CGPoint(x: plot.minX, y: ly))
            grid.addLine(to: CGPoint(x: plot.maxX, y: ly))
            if let averageY, abs(averageY - ly) < axis * 2.4 { continue }
            if ly > upcomingTop { continue }
            let figure = g.resolve(ChartText.label(line.label, size: axis, color: Theme.ink3))
            g.draw(figure, at: CGPoint(x: plot.maxX + 4, y: ly), anchor: .leading)
        }
        g.stroke(grid, with: .color(Theme.ink.opacity(0.1)), style: StrokeStyle(lineWidth: px, lineCap: .butt, lineJoin: .round, dash: [5, 5]))

        // The steps, a path per look, so a redraw fills a handful.
        var lines: [Style: Path] = [:]
        var bodies: [Style: Path] = [:]
        var gaps = Path()
        var previous: CGFloat?
        for i in chart.shown.indices {
            let x0 = x(i), x1 = x(i + 1)
            guard let v = chart.shown[i], let third = chart.thirds[i] else {
                previous = nil
                if !waiting, chart.pending.map({ $0.contains(i) }) != true {
                    gaps.move(to: CGPoint(x: x0 + 1, y: baseline))
                    gaps.addLine(to: CGPoint(x: x1 - 1, y: baseline))
                }
                continue
            }
            let faint = (chart.nowIndex.map { i < $0 } ?? false) || (chart.partial.indices.contains(i) && chart.partial[i])
            let style = Style(kind: nil, third: .middle, faint: faint)
            let top = y(v)
            var line = lines[style] ?? Path()
            line.move(to: CGPoint(x: x0, y: previous ?? top))
            line.addLine(to: CGPoint(x: x0, y: top))
            line.addLine(to: CGPoint(x: x1, y: top))
            lines[style] = line
            var body = bodies[style] ?? Path()
            body.addRect(CGRect(x: x0, y: min(top, baseline), width: x1 - x0, height: abs(baseline - top)))
            bodies[style] = body
            previous = top
        }
        // As `elpris.dc.html` has it: one gradient from the cheapest price's
        // blue at its height to the dearest's gold at its, under the line
        // and, in three stops, under the body; the hours gone by faint.
        let known = chart.shown.compactMap { $0 }
        let lowY = known.min().map { y($0) } ?? plot.maxY, highY = known.max().map { y($0) } ?? plot.minY
        let lineShade: GraphicsContext.Shading = known.min() == known.max()
            ? .color(Theme.dayLow)
            : .linearGradient(Gradient(colors: [Theme.dayLow, Theme.dayHigh]), startPoint: CGPoint(x: 0, y: lowY), endPoint: CGPoint(x: 0, y: highY))
        let bodyShade = GraphicsContext.Shading.linearGradient(
            Gradient(stops: [.init(color: Theme.dayLow.opacity(0.03), location: 0), .init(color: Theme.dayLow.opacity(0.2), location: 0.45), .init(color: Theme.dayHigh.opacity(0.38), location: 1)]),
            startPoint: CGPoint(x: 0, y: plot.maxY), endPoint: CGPoint(x: 0, y: highY))
        for (style, body) in bodies {
            var c = g
            c.opacity = style.faint ? 0.35 : 1
            c.fill(body, with: bodyShade)
        }
        for (style, line) in lines {
            var c = g
            c.opacity = style.faint ? 0.4 : 1
            c.stroke(line, with: lineShade, style: StrokeStyle(lineWidth: style.faint ? 2 : 2.5, lineCap: .round, lineJoin: .round))
        }
        g.stroke(gaps, with: .color(Theme.ink3), style: StrokeStyle(lineWidth: 1.5, lineCap: .round, lineJoin: .round, dash: [0.5, 4]))

        // Zero, where a price below it hangs.
        var zero = Path()
        zero.move(to: CGPoint(x: plot.minX, y: baseline + px / 2))
        zero.addLine(to: CGPoint(x: plot.maxX, y: baseline + px / 2))
        g.stroke(zero, with: .color(Theme.ink.opacity(0.5)), style: StrokeStyle(lineWidth: px, lineCap: .butt, lineJoin: .round))

        if let averageY {
            var average = Path()
            average.move(to: CGPoint(x: plot.minX, y: averageY))
            average.addLine(to: CGPoint(x: plot.maxX, y: averageY))
            g.stroke(average, with: .color(Theme.ink2), style: StrokeStyle(lineWidth: 1.4, lineCap: .round, lineJoin: .round, dash: [1.5, 5]))
            let word = g.resolve(ChartText.label(PriceChart.averageWord, size: axis))
            let figure = g.resolve(ChartText.label(chart.meanText, size: axis, color: Theme.ink2))
            g.draw(word, at: CGPoint(x: plot.maxX + 4, y: averageY - 1), anchor: .bottomLeading)
            g.draw(figure, at: CGPoint(x: plot.maxX + 4, y: averageY + 1), anchor: .topLeading)
        }

        // On its way: a hatch at the foot.
        func hatch(_ band: CGRect) {
            var hatch = Path()
            var hx = band.minX - band.height
            while hx < band.maxX {
                hatch.move(to: CGPoint(x: hx, y: band.maxY))
                hatch.addLine(to: CGPoint(x: hx + band.height, y: band.minY))
                hx += 3
            }
            var clipped = g
            clipped.clip(to: Path(band))
            clipped.stroke(hatch, with: .color(Theme.ink3), style: StrokeStyle(lineWidth: px, lineCap: .butt, lineJoin: .round))
        }
        if waiting { hatch(CGRect(x: plot.minX, y: baseline - 14, width: plot.width, height: 14)) }

        // Tomorrow on its way: a hatched stub at the gutter's foot, its
        // words over it.
        if !upcoming.isEmpty {
            let stub = CGRect(x: plot.maxX + 4, y: plot.maxY - 14, width: max(0, size.width - plot.maxX - 4), height: 14)
            hatch(stub)
            var ty = stub.minY - 3
            for word in upcoming.reversed() {
                let text = PriceBarsDrawing.fitted(word, size: axis * 0.85, width: stub.width, in: g)
                g.draw(text, at: CGPoint(x: stub.minX, y: ty), anchor: .bottomLeading)
                ty -= axis * 1.15
            }
        }

        // Now: a thin rule, and a dot where it meets the line.
        if let i = chart.nowIndex {
            let nx = snap(plot.minX + chart.grid.x(atMs: chart.nowMs, width: plot.width)) + px / 2
            var rule = Path()
            rule.move(to: CGPoint(x: nx, y: plot.minY))
            rule.addLine(to: CGPoint(x: nx, y: plot.maxY))
            g.stroke(rule, with: .color(Theme.ink), style: StrokeStyle(lineWidth: px, lineCap: .butt, lineJoin: .round))
            if let v = chart.shown[i] {
                let t = known.min().flatMap { lo in known.max().map { hi in hi > lo ? (v - lo) / (hi - lo) : 0 } } ?? 0
                g.fill(Path(ellipseIn: CGRect(x: nx - 10, y: y(v) - 10, width: 20, height: 20)), with: .color(Theme.dayLow.mix(with: Theme.dayHigh, by: t).opacity(0.32)))
                g.fill(Path(ellipseIn: CGRect(x: nx - 4, y: y(v) - 4, width: 8, height: 8)), with: .color(Theme.ink))
            }
        }

        ChartAxes.time(in: &g, plot: plot, size: size, grid: chart.grid, ticks: chart.hours.map { ($0.ms, $0.label) },
                       nowMs: chart.nowIndex == nil ? nil : chart.nowMs, nowWord: PriceChart.nowWord, axis: axis)

        // Under the plot: the cheapest two hours bracketed and named, or
        // what a longer stretch's points are.
        let textY = plot.maxY + 6 + 3
        if let c = chart.cheapest {
            let x0 = snap(x(c.lowerBound)) + px / 2
            let x1 = max(x0, snap(x(c.upperBound + 1)) - px * 1.5)
            var bracket = Path()
            bracket.move(to: CGPoint(x: x0, y: plot.maxY + 3))
            bracket.addLine(to: CGPoint(x: x0, y: plot.maxY + 6))
            bracket.addLine(to: CGPoint(x: x1, y: plot.maxY + 6))
            bracket.addLine(to: CGPoint(x: x1, y: plot.maxY + 3))
            g.stroke(bracket, with: .color(Theme.ink.opacity(0.7)), style: StrokeStyle(lineWidth: 1, lineCap: .round, lineJoin: .round))
            let text = PriceBarsDrawing.fitted(chart.cheapestText, size: kicker, width: size.width - plot.minX, color: Theme.ink2, in: g)
            let w = text.measure(in: size).width
            g.draw(text, at: CGPoint(x: min(max(x0, plot.minX), max(plot.minX, size.width - w)), y: textY), anchor: .topLeading)
        } else if !chart.cheapestText.isEmpty {
            let text = PriceBarsDrawing.fitted(chart.cheapestText, size: kicker, width: size.width - plot.minX, color: Theme.ink2, in: g)
            g.draw(text, at: CGPoint(x: plot.minX, y: textY), anchor: .topLeading)
        }
    }
}
