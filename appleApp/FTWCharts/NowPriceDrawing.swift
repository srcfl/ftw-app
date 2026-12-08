import FTWShared
import SwiftUI

/// Where the parts of Now's price card sit in its Canvas, from the top: the
/// battery's band, the price as a staircase from zero, and the hours under
/// it (HannesB's design, Fredrik 5 Dec 2026). The surface and the finger's
/// overlay share it, so a quarter and its step meet.
struct NowPriceLayout: Equatable {
    static let band: CGFloat = 8
    static let bandGap: CGFloat = 14
    /// Room on the left for the öre scale so numbers never sit on the curve.
    static let leftGutter: CGFloat = 26
    /// The chart's height, fixed as the drawing has it (`HB11 = 68`); the card does not grow or shrink with the page.
    static let leastChart: CGFloat = 68
    static let mostGrow: CGFloat = 0

    /// The hours' and the scale's mono size, scaled with the text.
    var axis: CGFloat = 10

    var chartTop: CGFloat { Self.band + Self.bandGap }
    /// Room under the chart for the hours.
    var axisHeight: CGFloat { (axis * 1.3).rounded(.up) + 10 }
    /// Room over the top grid line for its figure.
    var labelRoom: CGFloat { (axis * 1.2).rounded(.up) }
    var least: CGFloat { chartTop + Self.leastChart + axisHeight }
    var most: CGFloat { least + Self.mostGrow }

    /// Where the day line runs in a canvas `size`: right of the öre gutter,
    /// under the band down to the hours.
    func plot(in size: CGSize) -> CGRect {
        let top = chartTop
        let x = min(Self.leftGutter, size.width * 0.15)
        return CGRect(x: x, y: top, width: max(1, size.width - x), height: max(1, size.height - axisHeight - top))
    }

    /// Where a price sits, from its scale.
    func y(_ minor: Double, _ range: NowPrice.DayRange, plot: CGRect) -> CGFloat {
        plot.maxY - CGFloat(range.fraction(minor)) * plot.height
    }

    /// A quarter run's left and right edge, pixel-snapped.
    static func span(first: Int, last: Int, grid: SlotGrid, width: CGFloat, scale: CGFloat) -> (x0: CGFloat, x1: CGFloat) {
        func snap(_ v: CGFloat) -> CGFloat { (v * scale).rounded() / scale }
        let x0 = snap(max(0, grid.x(atMs: grid.startMs(first), width: width)))
        let x1 = snap(min(width, grid.x(atMs: grid.endMs(last), width: width)))
        return (x0, max(x0, x1))
    }
}

/// Now's price card, in one Canvas: the battery's band over the day, the
/// day as a line with a gradient body (blue at the cheapest quarter, gold
/// at the dearest), a grid line every 100 with its figure, now as a dot
/// with a halo and a mark among the hours. It never sees a finger.
///
/// The band is the plan, so its runs are a ghost at `Theme.plan`; the run
/// a tap chose stands in full colour over a faint column of its colour.
/// The line takes its colour from the price alone, as HannesB's code does
/// (`mk11`); the hours gone by are faint. A plan that is old, that the
/// box could not make, or from a box this phone cannot reach draws its
/// marks in ink. Nothing glows: a price and a plan are not live readings.
struct NowPriceDrawing: ChartDrawing {
    /// A price's colour on the day line: the cheapest quarter's blue to the
    /// dearest's gold, by where it falls between them.
    static func tint(_ price: NowPrice, _ m: Double) -> Color {
        let known = price.minor.compactMap { $0 }
        guard let lo = known.min(), let hi = known.max(), hi > lo else { return Theme.dayLow }
        return Theme.dayLow.mix(with: Theme.dayHigh, by: (m - lo) / (hi - lo))
    }

    let price: NowPrice
    var layout = NowPriceLayout()
    /// The pass a tap chose, or the one the card opens on.
    var chosen: PlanPass?

    func draw(in g: inout GraphicsContext, size: CGSize) {
        let scale = max(g.environment.displayScale, 1)
        let px = 1 / scale
        func snap(_ v: CGFloat) -> CGFloat { (v * scale).rounded() / scale }
        let plot = layout.plot(in: size)
        let x0 = plot.minX
        let width = plot.width
        let grid = price.grid
        let grey = price.grey
        let chosen = grey ? nil : self.chosen

        // The chosen pass's column, behind everything, from the band down
        // to the foot of the steps.
        if let chosen, chosen.first < grid.count {
            let first = max(chosen.first, price.nowIndex)
            if first <= min(chosen.last, grid.count - 1) {
                let s = NowPriceLayout.span(first: first, last: min(chosen.last, grid.count - 1), grid: grid, width: width, scale: scale)
                let rect = CGRect(x: max(x0, x0 + s.x0 - 2), y: 0, width: min(plot.maxX, x0 + s.x1 + 2) - max(x0, x0 + s.x0 - 2), height: plot.maxY)
                let hue = PlanStripDrawing.hue(chosen.kind)
                g.fill(Path(roundedRect: rect, cornerRadius: 5, style: .continuous),
                       with: .linearGradient(Gradient(colors: [hue.opacity(0.16), hue.opacity(0.02)]), startPoint: CGPoint(x: rect.midX, y: rect.minY), endPoint: CGPoint(x: rect.midX, y: rect.maxY)))
            }
        }

        // The band: a faint track, and a pill per battery run ahead.
        let band = CGRect(x: x0, y: 0, width: width, height: NowPriceLayout.band)
        g.fill(Path(roundedRect: band, cornerRadius: band.height / 2), with: .color(Theme.ink.opacity(0.07)))
        var runs: [PlanStrip.Battery: Path] = [:], pastRuns: [PlanStrip.Battery: Path] = [:], lit: [PlanStrip.Battery: Path] = [:]
        for run in price.batteryRuns {
            let s = NowPriceLayout.span(first: run.first, last: run.last, grid: grid, width: width, scale: scale)
            let rect = CGRect(x: x0 + s.x0, y: 0, width: max(2, s.x1 - s.x0 - px), height: NowPriceLayout.band)
            let p = Path(roundedRect: rect, cornerRadius: min(rect.height / 2, rect.width / 2))
            if price.live && run.last < price.nowIndex {
                pastRuns[run.value, default: Path()].addPath(p)
            } else if let chosen, chosen.isBattery, run.first >= chosen.first, run.last <= chosen.last {
                lit[run.value, default: Path()].addPath(p)
            } else {
                runs[run.value, default: Path()].addPath(p)
            }
        }
        for (b, path) in pastRuns { g.fill(path, with: .color(grey ? Theme.oldPlan : PlanStripDrawing.hue(b).opacity(0.45))) }
        for (b, path) in runs { g.fill(path, with: .color(grey ? Theme.oldPlan : PlanStripDrawing.hue(b))) }
        for (b, path) in lit { g.fill(path, with: .color(PlanStripDrawing.hue(b))) }

        // The day as HannesB's code draws it (`mk11`): a grid line every
        // 100 with its figure above it, a column under every quarter
        // filled by one vertical gradient from the cheapest's blue to the
        // dearest's gold, and over it a 2 pt line in the quarter's own
        // colour with its riser. The hours gone by are faint.
        let zero = plot.maxY
        let range = price.range
        func yy(_ m: Double) -> CGFloat { zero - CGFloat(range.fraction(m)) * plot.height }
        var lines = Path()
        for v in range.lines { lines.addRect(CGRect(x: x0, y: snap(yy(v)), width: width, height: px)) }
        g.fill(lines, with: .color(Theme.ink.opacity(0.07)))
        for v in range.lines {
            let text = g.resolve(ChartText.label(String(Int(v)), size: layout.axis * 0.95, color: Theme.ink3))
            g.draw(text, at: CGPoint(x: x0 - 4, y: yy(v)), anchor: .trailing)
        }
        let known = price.minor.compactMap { $0 }
        if let dmin = known.min(), let dmax = known.max() {
            let low = Theme.dayLow, high = Theme.dayHigh
            let lowAt = CGFloat(range.fraction(dmin))
            let highAt = max(lowAt, CGFloat(range.fraction(dmax)))
            // The fill: dayLow at 4 % at the foot, 22 % at the cheapest
            // quarter's height, dayHigh at 36 % from the dearest's up.
            let stops: [Gradient.Stop] = [
                .init(color: low.opacity(0.04), location: 0),
                .init(color: low.opacity(0.22), location: lowAt),
                .init(color: high.opacity(0.36), location: highAt),
                .init(color: high.opacity(0.36), location: 1),
            ]
            let fill = GraphicsContext.Shading.linearGradient(Gradient(stops: stops), startPoint: CGPoint(x: 0, y: zero), endPoint: CGPoint(x: 0, y: plot.minY))
            var pastBody = Path(), body = Path()
            for i in price.minor.indices {
                guard let m = price.minor[i] else { continue }
                let s = NowPriceLayout.span(first: i, last: i, grid: grid, width: width, scale: scale)
                let r = CGRect(x: x0 + s.x0, y: yy(m), width: s.x1 - s.x0 + 0.6, height: zero - yy(m))
                if price.live && i < price.nowIndex { pastBody.addRect(r) } else { body.addRect(r) }
            }
            g.fill(body, with: fill)
            var faint = g
            faint.opacity = 0.35
            faint.fill(pastBody, with: fill)

            // One continuous staircase path per half (past / ahead) stroked
            // with a single vertical gradient, so small price steps stay calm
            // and past corners never double-blend.
            var pastLine = Path(), aheadLine = Path()
            var pastOpen = false, aheadOpen = false
            var lastY: CGFloat?
            var lastWasPast = false
            for i in price.minor.indices {
                guard let m = price.minor[i] else {
                    pastOpen = false
                    aheadOpen = false
                    lastY = nil
                    continue
                }
                let s = NowPriceLayout.span(first: i, last: i, grid: grid, width: width, scale: scale)
                let y = snap(yy(m))
                let isPast = price.live && i < price.nowIndex
                if isPast {
                    if pastOpen {
                        pastLine.addLine(to: CGPoint(x: x0 + s.x0, y: y))
                    } else {
                        pastLine.move(to: CGPoint(x: x0 + s.x0, y: y))
                        pastOpen = true
                    }
                    pastLine.addLine(to: CGPoint(x: x0 + s.x1, y: y))
                } else {
                    if aheadOpen {
                        aheadLine.addLine(to: CGPoint(x: x0 + s.x0, y: y))
                    } else if let prev = lastY, lastWasPast {
                        aheadLine.move(to: CGPoint(x: x0 + s.x0, y: prev))
                        aheadLine.addLine(to: CGPoint(x: x0 + s.x0, y: y))
                        aheadOpen = true
                    } else {
                        aheadLine.move(to: CGPoint(x: x0 + s.x0, y: y))
                        aheadOpen = true
                    }
                    aheadLine.addLine(to: CGPoint(x: x0 + s.x1, y: y))
                }
                lastY = y
                lastWasPast = isPast
            }
            let lineStops: [Gradient.Stop] = [
                .init(color: low, location: 0),
                .init(color: low, location: lowAt),
                .init(color: high, location: highAt),
                .init(color: high, location: 1),
            ]
            let lineShading: GraphicsContext.Shading = grey
                ? .color(Theme.ink.opacity(0.5))
                : .linearGradient(Gradient(stops: lineStops), startPoint: CGPoint(x: 0, y: zero), endPoint: CGPoint(x: 0, y: plot.minY))
            let stroke = StrokeStyle(lineWidth: 2, lineCap: .square, lineJoin: .miter)
            if !pastLine.isEmpty {
                var ctx = g
                ctx.opacity = 0.4
                ctx.stroke(pastLine, with: lineShading, style: stroke)
            }
            if !aheadLine.isEmpty {
                g.stroke(aheadLine, with: lineShading, style: stroke)
            }
        }

        // Not priced yet: a hatched stub on zero, so a guess never looks
        // like a price.
        if price.live, !price.pending.isEmpty {
            var stubs = Path(), hatch = Path()
            let stub = max(6, plot.height / 5)
            for run in price.pending {
                let s = NowPriceLayout.span(first: run.first, last: run.last, grid: grid, width: width, scale: scale)
                let rect = CGRect(x: x0 + s.x0, y: zero - stub, width: s.x1 - s.x0, height: stub)
                stubs.addRect(rect)
                var x = rect.minX - stub
                while x < rect.maxX {
                    hatch.move(to: CGPoint(x: x, y: rect.maxY))
                    hatch.addLine(to: CGPoint(x: x + stub, y: rect.minY))
                    x += 3
                }
            }
            var clipped = g
            clipped.clip(to: stubs)
            clipped.stroke(hatch, with: .color(Theme.ink3), style: StrokeStyle(lineWidth: px, lineCap: .butt, lineJoin: .round))
        }

        // Now: a halo and an 8 pt dot on its step, as `dot11` and `halo11`
        // draw them at rest. A price is not a live reading, so it never
        // glows.
        if price.live, let now = price.nowMinor {
            let x = x0 + grid.x(atMs: price.nowMs, width: width)
            let p = CGPoint(x: x, y: yy(now))
            g.fill(Path(ellipseIn: CGRect(x: p.x - 10, y: p.y - 10, width: 20, height: 20)), with: .color(NowPriceDrawing.tint(price, now).opacity(0.28)))
            g.fill(Path(ellipseIn: CGRect(x: p.x - 4, y: p.y - 4, width: 8, height: 8)), with: .color(Theme.ink))
        }

        // The hour ticks under the chart: 5 pt every sixth hour, 3 pt
        // between; the labels follow.
        var minorTicks = Path(), majorTicks = Path()
        for h in 0...24 {
            let x = x0 + min(width - 1, CGFloat(h) / 24 * width)
            let r = CGRect(x: snap(x), y: plot.maxY, width: 1, height: h % 6 == 0 ? 5 : 3)
            if h % 6 == 0 { majorTicks.addRect(r) } else { minorTicks.addRect(r) }
        }
        g.fill(minorTicks, with: .color(Theme.ink3.opacity(0.6)))
        g.fill(majorTicks, with: .color(Theme.ink3))
        // And now, a 2 × 11 pt mark among them (`nowD11`).
        if price.live {
            let x = x0 + grid.x(atMs: price.nowMs, width: width)
            g.fill(Path(roundedRect: CGRect(x: x - 1, y: plot.maxY, width: 2, height: 11), cornerRadius: 1), with: .color(Theme.ink))
        }

        // The hours, with now named where it is.
        ChartAxes.time(in: &g, plot: plot, size: size, grid: grid, ticks: price.ticks.map { ($0.ms, $0.label) }, nowMs: nil, nowWord: PriceChart.nowWord, axis: layout.axis)
    }
}

/// The finger on the price card, in one small Canvas over the surface: the
/// other quarters dim, a 1 px rule runs through the quarter under it and a
/// dot sits on its step. It reads only the scrub model, so a finger redraws
/// this and nothing else, once per quarter. The marks fade in over 80 ms
/// and out over 150 ms.
struct NowPriceOverlay: View {
    let price: NowPrice
    let model: ScrubModel
    var layout = NowPriceLayout()

    var body: some View {
        let down = model.isDown
        let shown = model.shown
        Canvas(rendersAsynchronously: false) { g, size in
            #if DEBUG
            let began = ContinuousClock.now
            defer { ChartDraws.overlayDrew(ContinuousClock.now - began) }
            #endif
            guard case let .slot(i)? = shown, i < price.grid.count else { return }
            draw(i, in: &g, size: size)
        }
        .opacity(down ? 1 : 0)
        .animation(.easeOut(duration: down ? 0.08 : 0.15), value: down)
        .allowsHitTesting(false)
        .sensoryFeedback(.selection, trigger: model.ticks)
        .sensoryFeedback(.impact(weight: .light), trigger: model.bumps)
    }

    private func draw(_ i: Int, in g: inout GraphicsContext, size: CGSize) {
        let scale = max(g.environment.displayScale, 1)
        let px = 1 / scale
        let plot = layout.plot(in: size)
        let x0 = plot.minX
        let s = NowPriceLayout.span(first: i, last: i, grid: price.grid, width: plot.width, scale: scale)
        let area = CGRect(x: x0, y: layout.chartTop, width: plot.width, height: plot.maxY - layout.chartTop)
        g.fill(Path(CGRect(x: x0, y: area.minY, width: s.x0, height: area.height)), with: .color(Theme.raised.opacity(0.55)))
        g.fill(Path(CGRect(x: x0 + s.x1, y: area.minY, width: max(0, area.maxX - (x0 + s.x1)), height: area.height)), with: .color(Theme.raised.opacity(0.55)))
        let x = x0 + ((s.x0 + s.x1) / 2 * scale).rounded() / scale + px / 2
        LockOn.rule(at: x, plot: area, px: px, in: &g)
        if let m = price.minor[i] {
            let p = CGPoint(x: x, y: layout.y(m, price.range, plot: plot))
            // A halo in the quarter's own colour, then a dot of 8 pt.
            let known = price.minor.compactMap { $0 }
            let t = (known.min().flatMap { lo in known.max().map { hi in hi > lo ? (m - lo) / (hi - lo) : 0 } }) ?? 0
            g.fill(Path(ellipseIn: CGRect(x: p.x - 10, y: p.y - 10, width: 20, height: 20)), with: .color(Theme.dayLow.mix(with: Theme.dayHigh, by: t).opacity(0.28)))
            g.fill(Path(ellipseIn: CGRect(x: p.x - 4, y: p.y - 4, width: 8, height: 8)), with: .color(Theme.ink))
        }
    }
}
