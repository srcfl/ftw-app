import FTWShared
import SwiftUI

/// Where the parts of Now's price card sit in its Canvas, from the top: the
/// battery's band, the price as a staircase from zero, and the hours under
/// it (HannesB's design, Fredrik 5 Dec 2026). The surface and the finger's
/// overlay share it, so a quarter and its step meet.
struct NowPriceLayout: Equatable {
    static let band: CGFloat = 8
    static let bandGap: CGFloat = 9
    /// The chart at its least; Now grows it by what `NowLayout` gives.
    static let leastChart: CGFloat = 44
    static let mostGrow: CGFloat = 56

    /// The hours' and the scale's mono size, scaled with the text.
    var axis: CGFloat = 10

    var chartTop: CGFloat { Self.band + Self.bandGap }
    /// Room under the chart for the hours.
    var axisHeight: CGFloat { (axis * 1.3).rounded(.up) + 5 }
    /// Room over the top grid line for its figure.
    var labelRoom: CGFloat { (axis * 1.2).rounded(.up) }
    var least: CGFloat { chartTop + Self.leastChart + axisHeight }
    var most: CGFloat { least + Self.mostGrow }

    /// Where the steps run in a canvas `size`: from just under the top
    /// line's figure down to zero.
    func plot(in size: CGSize) -> CGRect {
        let top = chartTop + labelRoom
        return CGRect(x: 0, y: top, width: size.width, height: max(1, size.height - axisHeight - top))
    }

    /// Where a price sits, from its scale.
    func y(_ minor: Double, _ scale: PriceScale, plot: CGRect) -> CGFloat {
        plot.maxY - CGFloat(scale.fraction(minor)) * plot.height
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
/// price as a staircase with a body down to zero, the scale's two lines
/// with their figures, a dot at the price now, and the hours with now
/// marked. It never sees a finger.
///
/// The band is the plan, so its runs are a ghost at `Theme.plan`; the run
/// a tap chose stands in full colour over a faint column of its colour.
/// The steps ahead take the colour of what the plan does then, stronger
/// the dearer, as the price view's bars do, and ink by their third where
/// the plan does nothing; the steps gone by are faint ink, since the plan
/// says nothing about the past. A plan that is old, that the box could not
/// make, or from a box this phone cannot reach draws its marks in ink.
/// Nothing glows: a price and a plan are not live readings.
struct NowPriceDrawing: ChartDrawing {
    let price: NowPrice
    var layout = NowPriceLayout()
    /// The pass a tap chose, or the one the card opens on.
    var chosen: PlanPass?

    /// What a stretch of steps is drawn in.
    enum Ink: Hashable {
        case past
        case third(PriceChart.Third)
        case planned(PriceChart.Planned, PriceChart.Third)

        func line(grey: Bool) -> Color {
            switch self {
            case .past: return Theme.ink.opacity(0.3)
            case let .third(t): return grey ? Theme.ink.opacity(PlanStripDrawing.ink(t)) : Theme.stores.mix(with: Theme.solar, by: t == .cheap ? 0 : t == .middle ? 0.5 : 1)
            case let .planned(k, t): return grey ? Theme.ink.opacity(PlanStripDrawing.ink(t)) : PriceBarsDrawing.hue(k).opacity(PriceBarsDrawing.strength(t))
            }
        }

        func body(grey: Bool) -> Color {
            switch self {
            case .past: return Theme.ink.opacity(0.05)
            case .third: return Theme.ink.opacity(0.09)
            case let .planned(k, _): return grey ? Theme.ink.opacity(0.09) : PriceBarsDrawing.hue(k).opacity(0.2)
            }
        }
    }

    func draw(in g: inout GraphicsContext, size: CGSize) {
        let scale = max(g.environment.displayScale, 1)
        let px = 1 / scale
        func snap(_ v: CGFloat) -> CGFloat { (v * scale).rounded() / scale }
        let plot = layout.plot(in: size)
        let width = plot.width
        let grid = price.grid
        let grey = price.grey
        let ghost = Theme.plan(g.environment.colorSchemeContrast)
        let chosen = grey ? nil : self.chosen
        let priceScale = price.scale
        func y(_ m: Double) -> CGFloat { layout.y(m, priceScale, plot: plot) }

        // The chosen pass's column, behind everything, from the band down
        // to the foot of the steps.
        if let chosen, chosen.first < grid.count {
            let first = max(chosen.first, price.nowIndex)
            if first <= min(chosen.last, grid.count - 1) {
                let s = NowPriceLayout.span(first: first, last: min(chosen.last, grid.count - 1), grid: grid, width: width, scale: scale)
                let rect = CGRect(x: max(0, s.x0 - 2), y: 0, width: min(width, s.x1 + 2) - max(0, s.x0 - 2), height: plot.maxY)
                let hue = PlanStripDrawing.hue(chosen.kind)
                g.fill(Path(roundedRect: rect, cornerRadius: 5, style: .continuous),
                       with: .linearGradient(Gradient(colors: [hue.opacity(0.16), hue.opacity(0.02)]), startPoint: CGPoint(x: rect.midX, y: rect.minY), endPoint: CGPoint(x: rect.midX, y: rect.maxY)))
            }
        }

        // The band: a faint track, and a pill per battery run ahead.
        let band = CGRect(x: 0, y: 0, width: width, height: NowPriceLayout.band)
        g.fill(Path(roundedRect: band, cornerRadius: band.height / 2), with: .color(Theme.ink.opacity(0.07)))
        var runs: [PlanStrip.Battery: Path] = [:], lit: [PlanStrip.Battery: Path] = [:]
        for run in price.batteryRuns {
            let s = NowPriceLayout.span(first: run.first, last: run.last, grid: grid, width: width, scale: scale)
            let rect = CGRect(x: s.x0, y: 0, width: max(2, s.x1 - s.x0 - px), height: NowPriceLayout.band)
            let p = Path(roundedRect: rect, cornerRadius: min(rect.height / 2, rect.width / 2))
            if let chosen, chosen.isBattery, run.first >= chosen.first, run.last <= chosen.last {
                lit[run.value, default: Path()].addPath(p)
            } else {
                runs[run.value, default: Path()].addPath(p)
            }
        }
        for (b, path) in runs { g.fill(path, with: .color(grey ? Theme.oldPlan : PlanStripDrawing.hue(b).opacity(ghost))) }
        for (b, path) in lit { g.fill(path, with: .color(PlanStripDrawing.hue(b))) }

        // The scale: a hairline at half the top and at the top, each with
        // its figure over it at the left, and zero at the foot.
        var lines = Path()
        for v in priceScale.lines { lines.addRect(CGRect(x: 0, y: snap(y(v)), width: width, height: px)) }
        g.fill(lines, with: .color(Theme.ink.opacity(0.08)))
        g.fill(Path(CGRect(x: 0, y: snap(y(0)), width: width, height: px)), with: .color(Theme.ink.opacity(0.14)))
        var lastY: CGFloat?
        for v in priceScale.lines.sorted(by: >) {
            let text = g.resolve(ChartText.label(priceScale.label(v), size: layout.axis * 0.95))
            let ly = y(v)
            if let lastY, abs(ly - lastY) < text.measure(in: size).height + 2 { continue }
            g.draw(text, at: CGPoint(x: 0, y: ly - 1.5), anchor: .bottomLeading)
            lastY = ly
        }

        // The steps: one path per stretch of equal ink, its riser drawn
        // with it, over a body down to zero.
        let zero = y(0)
        for seg in segments() {
            var line = Path(), body = Path()
            var started = false
            for i in seg.first...seg.last {
                guard let m = price.minor[i] else { continue }
                let s = NowPriceLayout.span(first: i, last: i, grid: grid, width: width, scale: scale)
                let yy = y(m)
                if !started {
                    // Rise from the step before, where there is one.
                    if i > 0, let prev = price.minor[i - 1] {
                        line.move(to: CGPoint(x: s.x0, y: y(prev)))
                        line.addLine(to: CGPoint(x: s.x0, y: yy))
                    } else {
                        line.move(to: CGPoint(x: s.x0, y: yy))
                    }
                    body.move(to: CGPoint(x: s.x0, y: zero))
                    body.addLine(to: CGPoint(x: s.x0, y: yy))
                    started = true
                } else {
                    line.addLine(to: CGPoint(x: s.x0, y: yy))
                    body.addLine(to: CGPoint(x: s.x0, y: yy))
                }
                line.addLine(to: CGPoint(x: s.x1, y: yy))
                body.addLine(to: CGPoint(x: s.x1, y: yy))
                if i == seg.last {
                    body.addLine(to: CGPoint(x: s.x1, y: zero))
                    body.closeSubpath()
                }
            }
            let bodyColor = seg.ink.body(grey: grey)
            g.fill(body, with: .linearGradient(Gradient(colors: [bodyColor, bodyColor.opacity(0.15)]), startPoint: CGPoint(x: 0, y: plot.minY), endPoint: CGPoint(x: 0, y: zero)))
            g.stroke(line, with: .color(seg.ink.line(grey: grey)), style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
        }

        // Not priced yet: a hatched stub on zero, so a guess never looks
        // like a price.
        if !price.pending.isEmpty {
            var stubs = Path(), hatch = Path()
            let stub = max(6, plot.height / 5)
            for run in price.pending {
                let s = NowPriceLayout.span(first: run.first, last: run.last, grid: grid, width: width, scale: scale)
                let rect = CGRect(x: s.x0, y: zero - stub, width: s.x1 - s.x0, height: stub)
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

        // The price now: a still dot on its step, with a ring of the
        // card's ground. A price is not a live reading, so it never glows.
        if let now = price.nowMinor {
            let p = CGPoint(x: grid.x(atMs: price.nowMs, width: width), y: y(now))
            g.fill(Path(ellipseIn: CGRect(x: p.x - 5.5, y: p.y - 5.5, width: 11, height: 11)), with: .color(Theme.raised))
            g.fill(Path(ellipseIn: CGRect(x: p.x - 3.5, y: p.y - 3.5, width: 7, height: 7)), with: .color(Theme.ink))
        }

        // The hours, with now named where it is.
        ChartAxes.time(in: &g, plot: plot, size: size, grid: grid, ticks: price.ticks.map { ($0.ms, $0.label) }, nowMs: price.nowMs, nowWord: PriceChart.nowWord, axis: layout.axis)
    }

    /// The quarters cut where the ink changes, so each stretch is one
    /// stroke and one fill.
    private func segments() -> [(first: Int, last: Int, ink: Ink)] {
        func ink(_ i: Int) -> Ink {
            let third = price.thirds[i] ?? .middle
            if price.grid.endMs(i) <= price.nowMs { return .past }
            if let k = price.planned[i] { return .planned(k, third) }
            return .third(third)
        }
        var out: [(first: Int, last: Int, ink: Ink)] = []
        for i in price.minor.indices {
            guard price.minor[i] != nil else { continue }
            let k = ink(i)
            if let prev = out.last, prev.last == i - 1, prev.ink == k {
                out[out.count - 1].last = i
            } else {
                out.append((i, i, k))
            }
        }
        return out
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
        let s = NowPriceLayout.span(first: i, last: i, grid: price.grid, width: plot.width, scale: scale)
        let area = CGRect(x: 0, y: layout.chartTop, width: plot.width, height: plot.maxY - layout.chartTop)
        g.fill(Path(CGRect(x: 0, y: area.minY, width: s.x0, height: area.height)), with: .color(Theme.raised.opacity(0.55)))
        g.fill(Path(CGRect(x: s.x1, y: area.minY, width: max(0, area.maxX - s.x1), height: area.height)), with: .color(Theme.raised.opacity(0.55)))
        let x = ((s.x0 + s.x1) / 2 * scale).rounded() / scale + px / 2
        LockOn.rule(at: x, plot: area, px: px, in: &g)
        if let m = price.minor[i] {
            let p = CGPoint(x: x, y: layout.y(m, price.scale, plot: plot))
            g.fill(Path(ellipseIn: CGRect(x: p.x - 5.5, y: p.y - 5.5, width: 11, height: 11)), with: .color(Theme.raised))
            g.fill(Path(ellipseIn: CGRect(x: p.x - 3.5, y: p.y - 3.5, width: 7, height: 7)), with: .color(Theme.ink))
        }
    }
}
