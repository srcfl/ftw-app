import FTWShared
import SwiftUI
import WidgetKit

/// The plan dial, drawn from a `PlanDial`. The phone's plan view, its dial
/// widget, the watch app and the watch's complication all draw this one
/// face, so the four never differ.
///
/// HannesB's planning clock (G, chosen by Fredrik on 29 Nov 2026), from the
/// outside in: the hours at the top, the right, the foot and the left, with
/// "NOW" just past the seam and "+12 H" just behind it; a scale with a mark
/// at each quarter's edge and a hairline rim, stopping either side of the
/// seam so the hand's knob sits in a gap; the price as a thin ring in three
/// inks, by the thirds of the turn's prices, the dearer the stronger
/// (Fredrik: grey, not the battery's colours); the battery's runs as one
/// band over a faint track, cyan where it charges and gold where it
/// discharges, its colour stronger with more planned power, with its outer
/// edge in the grid's magenta as far as the home sells what the battery
/// gives (Anders, 4 Nov 2026); the car's dotted arc with its goal; and the
/// sun as a thin arc that brightens with the box's forecast. The hand, the
/// orb on the sun, the dark disc in the middle and the arc over a chosen
/// quarter are drawn apart (`PlanDialHand`), so a finger moves them without
/// redrawing the face.
///
/// The pass a tap chose (`lit`) stands at full strength; the rest stay a
/// ghost.
///
/// On the phone the car's charging and the heat the box writes are rings
/// outside the clock that the viewer switches on (`rings`; HannesB's
/// design, Fredrik 5 Dec 2026), and the clock draws smaller to make room.
/// The widgets and the watch keep the car's dotted arc inside the band.
///
/// On a clock the end of the twelve hours sits just behind the hand, where
/// the eye looks for what has just been: at 23:30 tomorrow's sun read as
/// sun that had just set (xorath, 6 Nov 2026). So the marks fade out over
/// the turn's last three hours, sharp at the hand, and a sun on the next
/// day says so on the rim.
///
/// Every mark is a still path. On the phone in full colour on a dark ground
/// the battery's band is drawn as HannesB's drawing has it (`design/plan.dc.html`,
/// 6 Dec 2026: the drawing goes before the earlier "nothing glows"): whole
/// colour dark to light by the power, a glow under it and a light box per
/// quarter. Elsewhere every hue is a ghost at `Theme.plan`, as on Now's strip.
/// A tinted or clear face is one colour already.
struct PlanDialFace: View, Equatable {
    enum Size: Equatable {
        /// The phone's plan view and the watch app: the scale, the hours,
        /// the price ring and the car's goal where the dial is large enough.
        case app
        /// A widget or a complication: the marks alone.
        case small
    }

    let dial: PlanDial
    /// The plan is old or the box could not plan: every mark in ink3.
    var grey = false
    var size: Size = .app
    /// The time of the pass a tap chose, drawn at full strength.
    var lit: ClosedRange<Double>?
    /// The rings outside the clock, innermost first. Nil draws the car as a
    /// dotted arc inside the band, as the widgets and the watch do.
    var rings: [PlanDial.Ring]?
    /// The Charging clock's face: no sun track, and every third hour marked
    /// longer and lighter, as `design/laddning.dc.html` draws it.
    var carClock = false
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.colorScheme) private var scheme
    @Environment(\.widgetRenderingMode) private var renderingMode

    /// The band and the sun as drawn in the design: full colour, dark ground,
    /// the phone's dial. The drawing has no chosen pass to stand out, so a
    /// chosen pass changes nothing here (before, it switched all of this off,
    /// since the opening pass is nearly always chosen).
    private var ramp: Bool { size == .app && renderingMode == .fullColor && scheme == .dark }

    nonisolated static func == (a: Self, b: Self) -> Bool { a.dial == b.dial && a.grey == b.grey && a.size == b.size && a.lit == b.lit && a.rings == b.rings && a.carClock == b.carClock }

    var body: some View {
        GeometryReader { geo in
            let g = DialGeometry(side: min(geo.size.width, geo.size.height), size: size, rings: rings?.count ?? 0)
            let plan = 1.0
            let sunPlan = 1.0
            ZStack {
                if size == .app {
                    g.ring(dial, radius: g.rim, gap: PlanDial.rimGap)
                        .stroke(Theme.ink.opacity(0.14), style: StrokeStyle(lineWidth: max(0.5, g.u), lineJoin: .round))
                    scale(g, hours: false).stroke(Theme.ink3.opacity(0.5), style: StrokeStyle(lineWidth: max(0.5, 1.2 * g.u), lineCap: .round, lineJoin: .round))
                    scale(g, hours: true, thirds: carClock ? false : nil).stroke(Theme.ink3, style: StrokeStyle(lineWidth: max(0.8, carClock ? 1.6 * g.u : 2 * g.u), lineCap: .round, lineJoin: .round))
                    if carClock {
                        scale(g, hours: true, thirds: true).stroke(Theme.ink2, style: StrokeStyle(lineWidth: max(0.8, 2 * g.u), lineCap: .round, lineJoin: .round))
                    }
                    Figures(g: g, dial: dial)
                    if !grey, g.side >= 200 { SunDay(g: g, dial: dial, plan: sunPlan) }
                }
                // The tracks the band and the sun run along, whole round the
                // turn, so a quarter with nothing planned keeps the shape.
                g.ring(dial, radius: g.band, gap: DialGeometry.gap)
                    .stroke(Theme.ink3.opacity(0.16), style: StrokeStyle(lineWidth: g.bandWidth, lineCap: .butt, lineJoin: .round))
                if size == .app, !carClock {
                    g.ring(dial, radius: g.sun, gap: DialGeometry.gap)
                        .stroke(Theme.ink3.opacity(0.2), style: StrokeStyle(lineWidth: max(0.5, 1.5 * g.u), lineJoin: .round))
                    // Each ring's track, stopping either side of the seam
                    // where the knob sits on the outermost.
                    ForEach(Array((rings ?? []).enumerated()), id: \.element) { k, _ in
                        g.ring(dial, radius: g.ring(k), gap: PlanDial.rimGap)
                            .stroke(Theme.ink3.opacity(0.16), style: StrokeStyle(lineWidth: g.ringWidth, lineCap: .butt, lineJoin: .round))
                    }
                }
                marks(g, plan: plan, sunPlan: sunPlan)
                    .mask(TurnFade(dial: dial, on: size == .app))
                // A pass someone chose stands at full strength wherever it
                // falls on the turn.
                if !grey, lit != nil, !ramp {
                    Band(g: g, dial: dial, strength: 1, runs: runs(lit: true))
                }
            }
            .frame(width: g.side, height: g.side)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
        .accessibilityHidden(true)
    }

    /// What the plan and the forecast say, all of it fading together.
    private func marks(_ g: DialGeometry, plan: Double, sunPlan: Double) -> some View {
        ZStack {
            if size == .app { PriceRing(g: g, dial: dial) }
            SunArc(g: g, dial: dial, grey: grey, plan: sunPlan, ramp: ramp)
            // On a light ground the band takes its whole hue, as a ghost
            // there reads pastel (Fredrik, 29 Nov 2026: "mer färg").
            let band = scheme == .light ? 1 : plan
            if grey {
                Band(g: g, dial: dial, strength: nil, runs: dial.batteryRuns)
            } else {
                if ramp {
                    // The drawing's glow: the band blurred under itself
                    // (`filter="url(#gw)"`, deviation 6), then its quarter boxes.
                    ZStack {
                        Band(g: g, dial: dial, strength: 1, runs: dial.batteryRuns, ramp: true)
                            .blur(radius: 5.5 * g.u)
                            .opacity(0.55)
                        Band(g: g, dial: dial, strength: 1, runs: dial.batteryRuns, ramp: true)
                    }
                    Band.boxes(g, dial, dial.batteryRuns)
                } else {
                    Band(g: g, dial: dial, strength: lit == nil ? band : band * 0.6, runs: runs(lit: false))
                }
            }
            if let rings {
                ForEach(Array(rings.enumerated()), id: \.element) { k, ring in
                    OuterRing(g: g, dial: dial, ring: ring, radius: g.ring(k), strength: grey ? nil : (ring == .heat ? plan : band))
                }
            } else {
                carDots(g).fill(grey ? Theme.ink3 : Theme.car.opacity(plan))
                    .widgetAccentable()
                // The goal sits at the end of the car's arc. On a watch that
                // is where the hand's time and price are, so it shows only on
                // a dial as large as the phone's.
                if size == .app, g.side >= 200 { CarGoals(g: g, dial: dial, grey: grey) }
            }
        }
    }

    /// The battery's runs inside the chosen pass, or the rest.
    private func runs(lit wanted: Bool) -> [PlanStrip.Run<PlanDial.Battery>] {
        dial.batteryRuns.filter { run in
            let mid = (dial.quarters[run.first].startMs + dial.quarters[run.last].startMs + PlanDial.quarterMs) / 2
            return (lit?.contains(mid) ?? false) == wanted
        }
    }

    // MARK: Paths

    /// The scale's marks: the hours, or the quarters between them.
    /// `thirds`: nil takes every mark of the kind; true only every third hour;
    /// false the hours between them (the Charging clock's two kinds).
    private func scale(_ g: DialGeometry, hours: Bool, thirds: Bool? = nil) -> Path {
        var p = Path()
        for m in dial.scale where m.hour == hours && (thirds == nil || m.third == thirds) {
            let (from, to) = hours ? (thirds == true ? 169 * g.u : 170 * g.u, thirds == true ? 178 * g.u : 177 * g.u) : (172 * g.u, 175 * g.u)
            p.move(to: g.point(m.angle, from))
            p.addLine(to: g.point(m.angle, to))
        }
        return p
    }

    /// The car's charging: a dotted arc inside the band, a dot every other
    /// quarter.
    private func carDots(_ g: DialGeometry) -> Path {
        var p = Path()
        for i in dial.window where dial.quarters[i].car && i % 2 == 0 {
            let c = g.point(dial.angle(quarter: i), g.car)
            p.addEllipse(in: CGRect(x: c.x - g.dot / 2, y: c.y - g.dot / 2, width: g.dot, height: g.dot))
        }
        return p
    }
}

/// The battery's runs as one band: each run a stroke with round ends that
/// stay inside its time, shaded quarter by quarter, the stronger the more
/// power the plan moves, and the grid's magenta along its outer edge as far
/// as the home sells what the battery gives. `strength` nil draws an old
/// plan in ink.
private struct Band: View {
    let g: DialGeometry
    let dial: PlanDial
    let strength: Double?
    let runs: [PlanStrip.Run<PlanDial.Battery>]
    /// The drawing's own band (`bseg` in `design/plan.dc.html`): whole
    /// colour from dark to light by the power, and a light box per quarter.
    /// Only on the phone's dial in full colour on a dark ground.
    var ramp = false
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            ForEach(runs, id: \.first) { run in
                let pad = run.first == run.last ? 0.03 * 2 * .pi / 12 : 0
                let (path, from, to) = g.capped(dial, run, radius: g.band, width: g.bandWidth, pad: pad)
                if let strength, ramp {
                    let (low, high) = run.value == .stores ? (Theme.planChargeLow, Theme.planChargeHigh) : (Theme.planGiveLow, Theme.planGiveHigh)
                    path.stroke(g.shade(dial, run.first, run.last, from: from, to: to) { low.mix(with: high, by: dial.reach($0) ?? 0) },
                                style: StrokeStyle(lineWidth: g.bandWidth, lineCap: .round, lineJoin: .round))
                    if run.value == .gives {
                        sold(run, from: from, to: to).fill(Theme.grid.opacity(strength))
                    }
                } else if let strength {
                    let hue = run.value == .stores ? Theme.stores : Theme.gives
                    path.stroke(g.shade(dial, run.first, run.last, from: from, to: to) { hue.opacity(strength * Self.power(dial, $0, light: scheme == .light)) },
                                style: StrokeStyle(lineWidth: g.bandWidth, lineCap: .round, lineJoin: .round))
                        .widgetAccentable(run.value == .stores)
                    if run.value == .gives {
                        sold(run, from: from, to: to).fill(Theme.grid.opacity(strength))
                    }
                } else {
                    path.stroke(Theme.oldPlan, style: StrokeStyle(lineWidth: g.bandWidth, lineCap: .round, lineJoin: .round))
                }
            }
        }
    }

    /// The light box over each quarter of a run, from the band's inner to its
    /// outer edge, 0.012 h short of the next (`iq`, `gq` in the drawing),
    /// white at 0.08 up to 0.5 with the power.
    static func boxes(_ g: DialGeometry, _ dial: PlanDial, _ runs: [PlanStrip.Run<PlanDial.Battery>]) -> some View {
        ZStack {
            ForEach(runs, id: \.first) { run in
                ForEach(Array(run.first...run.last), id: \.self) { i in
                    let span = dial.span(i, i)
                    let trim = 0.022 * 2 * .pi / 12
                    let a = max(span.lowerBound + trim, DialGeometry.gap), b = min(span.upperBound - trim, 2 * .pi - DialGeometry.gap)
                    if b - a > 0.02 * 2 * .pi / 12 {
                        g.arc(from: dial.seam + a, to: dial.seam + b, radius: g.band)
                            .stroke(Color.white.opacity(0.06 + 0.28 * (dial.reach(i) ?? 0)), style: StrokeStyle(lineWidth: max(2, g.bandWidth - 3 * g.u), lineCap: .butt, lineJoin: .round))
                    }
                }
            }
        }
    }

    /// How strong a quarter's colour stands: from four tenths for a trickle
    /// to whole at the most the battery moves. On a light ground a weak hue
    /// turns pastel, so there it starts at three quarters (Fredrik, 29 Nov
    /// 2026: "mer färg").
    static func power(_ dial: PlanDial, _ i: Int, light: Bool) -> Double {
        let least = light ? 0.75 : 0.4
        return least + (1 - least) * (dial.reach(i) ?? 0)
    }

    /// What the home sells of what the battery gives: a stripe along the
    /// band's outer edge, as wide as its share, quarter by quarter, inside
    /// the run's rounded ends.
    private func sold(_ run: PlanStrip.Run<PlanDial.Battery>, from: Double, to: Double) -> Path {
        var p = Path()
        for i in run.first...run.last {
            let share = CGFloat(dial.soldShare(i))
            guard share > 0 else { continue }
            let span = dial.span(i, i)
            let a = max(span.lowerBound, from), b = min(span.upperBound, to)
            guard b > a else { continue }
            let width = g.bandWidth * share
            p.addPath(g.arc(from: dial.seam + a, to: dial.seam + b, radius: g.band + g.bandWidth / 2 - width / 2)
                .strokedPath(StrokeStyle(lineWidth: width, lineCap: .butt, lineJoin: .round)))
        }
        return p
    }
}

/// A ring outside the clock: the car's charging in its slate, or the heat
/// the box writes in the drawing's warm grey (`Theme.grid`, `#A7A285`), held to a light ghost in
/// both looks so it reads as a plan and never as a frame round the clock.
/// Each run a stroke with round ends inside its time, where the plan runs
/// it, stronger with more power, as the band. A plan, so never a glow;
/// `strength` nil draws an old plan in ink.
private struct OuterRing: View {
    let g: DialGeometry
    let dial: PlanDial
    let ring: PlanDial.Ring
    let radius: CGFloat
    let strength: Double?
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let hue = ring == .car ? Theme.car : Theme.grid
        // The heat stays a ghost on a light ground too; the car takes its
        // hue there as the band does.
        let (least, most) = ring == .heat ? (0.3, 0.8) : (scheme == .light ? 0.75 : 0.4, 1.0)
        ZStack {
            ForEach(dial.runs(ring), id: \.first) { run in
                let (path, from, to) = g.capped(dial, run, radius: radius, width: g.ringWidth, gap: PlanDial.rimGap)
                let style = StrokeStyle(lineWidth: g.ringWidth, lineCap: .round, lineJoin: .round)
                if let strength {
                    path.stroke(g.shade(dial, run.first, run.last, from: from, to: to) { hue.opacity(strength * (least + (most - least) * (dial.reach(ring, $0) ?? 0))) }, style: style)
                } else {
                    path.stroke(Theme.oldPlan, style: style)
                }
            }
        }
    }
}

/// The price as a thin ring in three inks, a run per third of the turn's
/// prices, the dearer the stronger, each run a little short of the next so
/// the steps read. No colour: a price is a level, never energy.
private struct PriceRing: View {
    let g: DialGeometry
    let dial: PlanDial

    var body: some View {
        ZStack {
            ForEach(dial.priceRuns, id: \.first) { run in
                let span = dial.span(run.first, run.last)
                let trim = 1.2 * .pi / 180
                let a = max(span.lowerBound, PlanDial.rimGap) + trim, b = min(span.upperBound, 2 * .pi - PlanDial.rimGap) - trim
                g.arc(from: dial.seam + a, to: dial.seam + max(a + 0.0001, b), radius: g.price)
                    .stroke(Theme.level(run.value), style: StrokeStyle(lineWidth: g.priceWidth, lineCap: .round, lineJoin: .round))
            }
        }
    }
}

extension PlanDialFace {
    /// The price ring's ink for a third: the strip's, quieter, since the
    /// ring sits beside the band and must not outshout it.
    static func priceInk(_ third: PriceChart.Third) -> Double { PlanStripDrawing.ink(third) * 0.6 }
}

/// The sun as a thin arc on its track, brighter where the box's forecast
/// expects more of it, from nothing at sunrise to whole at its most. A
/// guess, so never a glow; the orb that marks its strongest is the hand's.
private struct SunArc: View {
    let g: DialGeometry
    let dial: PlanDial
    let grey: Bool
    /// `Theme.planSun`, or 1 on a tinted face.
    let plan: Double
    /// The drawing's sun (`sunCol`, `spast`, the sunrise tick): a colour from
    /// dark to bright by the forecast, a faint tail of the sun gone by, and a
    /// tick where it rose. Phone, full colour, dark ground.
    var ramp = false
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        // As the band: a faint sun on a light ground starts stronger.
        let least = scheme == .light ? 0.45 : 0.15
        ZStack {
            if ramp, !grey {
                // 0.3 + 0.62 of the forecast's depth, as `sunT` in the drawing.
                let colour: (Double) -> Color = { Theme.planSunLow.mix(with: Theme.planSunHigh, by: 0.3 + 0.62 * $0) }
                ForEach(Array(dial.sunGone.enumerated()), id: \.offset) { _, gone in
                    let a = max(gone.along.lowerBound, DialGeometry.gap), b = min(gone.along.upperBound, 2 * .pi - DialGeometry.gap)
                    let n = 24
                    ForEach(0..<n, id: \.self) { k in
                        let t0 = Double(k) / Double(n), t1 = Double(k + 1) / Double(n)
                        let day = gone.day.lowerBound + (gone.day.upperBound - gone.day.lowerBound) * (t0 + t1) / 2
                        g.arc(from: dial.seam + a + (b - a) * t0, to: dial.seam + a + (b - a) * t1 + 0.004, radius: g.sun)
                            .stroke(colour(pow(sin(.pi * day), 1.2)).opacity(0.42), style: StrokeStyle(lineWidth: max(1, 2 * g.u), lineCap: .butt, lineJoin: .round))
                    }
                }
                ForEach(Array(dial.sunRises.enumerated()), id: \.offset) { _, rise in
                    Path { p in
                        p.move(to: g.point(dial.seam + rise, g.sun - 5 * g.u))
                        p.addLine(to: g.point(dial.seam + rise, g.sun + 5 * g.u))
                    }
                    .stroke(Theme.planSunRise, style: StrokeStyle(lineWidth: max(1, 1.5 * g.u), lineCap: .round, lineJoin: .round))
                }
            }
            ForEach(dial.sunRuns, id: \.first) { run in
                let span = dial.span(run.first, run.last)
                let a = max(span.lowerBound, DialGeometry.gap), b = min(span.upperBound, 2 * .pi - DialGeometry.gap)
                let path = g.arc(from: dial.seam + a, to: dial.seam + max(a + 0.0001, b), radius: g.sun)
                if grey {
                    path.stroke(Theme.ink3, style: StrokeStyle(lineWidth: g.sunWidth, lineCap: .round, lineJoin: .round))
                } else if ramp {
                    path.stroke(g.shade(dial, run.first, run.last, from: a, to: b) {
                        Theme.planSunLow.mix(with: Theme.planSunHigh, by: 0.3 + 0.62 * (dial.sunReach($0) ?? 0))
                    }, style: StrokeStyle(lineWidth: g.sunWidth, lineCap: .round, lineJoin: .round))
                } else {
                    path.stroke(g.shade(dial, run.first, run.last, from: a, to: b) {
                        Theme.solar.opacity(plan * (least + (1 - least) * (dial.sunReach($0) ?? 0)))
                    }, style: StrokeStyle(lineWidth: g.sunWidth, lineCap: .round, lineJoin: .round))
                }
            }
        }
    }
}

/// The dial's hand and what moves with it: the orb on the sun's arc, the
/// dark disc in the middle that hides the orb's inner half, the arc over
/// the quarter a finger or the Crown chose, and the knob where the hand
/// meets the rim. Apart from the face, so moving them redraws only this.
struct PlanDialHand: View {
    let dial: PlanDial
    /// The quarter chosen; nil, or now's, points the hand at now.
    var selected: Int?
    var size: PlanDialFace.Size = .app
    /// How many rings stand outside the clock: the hand runs out to the
    /// outermost, and its knob sits there.
    var rings = 0
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        GeometryReader { geo in
            let g = DialGeometry(side: min(geo.size.width, geo.size.height), size: size, rings: rings)
            ZStack {
                if size == .app {
                    if let i = dial.orb(selected: selected) { orb(g, i) }
                    Circle()
                        .fill(RadialGradient(colors: [Theme.raised, Theme.ground], center: UnitPoint(x: 0.5, y: 0.45), startRadius: 0, endRadius: g.face * 1.2))
                        .overlay(Circle().stroke(Theme.hairline, style: StrokeStyle(lineWidth: max(0.5, 1.5 * g.u), lineJoin: .round)))
                        .frame(width: 2 * g.face, height: 2 * g.face)
                        .position(g.centre)
                    Circle()
                        .stroke(Theme.hairline.opacity(0.6), style: StrokeStyle(lineWidth: max(0.5, g.u), lineJoin: .round))
                        .frame(width: 2 * g.faceInner, height: 2 * g.faceInner)
                        .position(g.centre)
                    if let i = selected, i > 0 {
                        let span = dial.span(i, i)
                        let pad = 0.6 * .pi / 180
                        g.arc(from: dial.seam + span.lowerBound + pad, to: dial.seam + max(span.lowerBound + 2 * pad, span.upperBound - pad), radius: g.band + g.bandWidth / 2 + 5 * g.u)
                            .stroke(Theme.ink, style: StrokeStyle(lineWidth: max(1.5, 2.5 * g.u), lineCap: .round, lineJoin: .round))
                    }
                }
                HandLine(along: along, seam: dial.seam, from: g.handFrom, to: g.handTo)
                    .stroke(Theme.ink, style: StrokeStyle(lineWidth: size == .app ? max(1.5, 2 * g.u) : 1.2, lineCap: .round, lineJoin: .round))
                if size == .app {
                    Knob(along: along, seam: dial.seam, radius: g.knob, size: max(4, 7 * g.u))
                        .fill(Theme.ink)
                    Knob(along: along, seam: dial.seam, radius: g.knob, size: max(4, 7 * g.u))
                        .stroke(Theme.ground, style: StrokeStyle(lineWidth: max(1.5, 2.5 * g.u), lineJoin: .round))
                }
            }
            .frame(width: g.side, height: g.side)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
        .accessibilityHidden(true)
    }

    /// The hand's place as a distance round the turn from the seam, so a
    /// spring back to now runs back along the day, never across the seam.
    private var along: Double {
        var a = dial.handAngle(selected: selected) - dial.seam
        if a < 0 { a += 2 * .pi }
        return a
    }

    /// The sun's orb: on the quarter chosen while it has sun, else where
    /// the forecast expects the most, larger the more it expects. Warm and
    /// still in the dark, as the forecast's blur always was; a plain disc
    /// in light, with Reduce Transparency and on a tinted face.
    @ViewBuilder private func orb(_ g: DialGeometry, _ i: Int) -> some View {
        let k = 0.55 + 0.55 * (dial.sunReach(i) ?? 0)
        let halo = scheme == .dark && !reduceTransparency && renderingMode == .fullColor
        ZStack {
            if halo {
                Circle().fill(RadialGradient(stops: [
                    .init(color: Theme.solar.opacity(0.95), location: 0),
                    .init(color: Theme.solar.opacity(0.5), location: 0.35),
                    .init(color: Theme.solar.opacity(0), location: 1),
                ], center: .center, startRadius: 0, endRadius: 17 * g.u))
                .frame(width: 34 * g.u, height: 34 * g.u)
            }
            Circle()
                .fill(halo ? Theme.solar.mix(with: Theme.ink, by: 0.55) : Theme.solar)
                .frame(width: 9.2 * g.u, height: 9.2 * g.u)
        }
        .scaleEffect(k)
        .position(g.point(dial.angle(quarter: i), g.sun))
        .animation(.spring(duration: 0.35, bounce: 0.15), value: i)
    }
}

/// The hand as a shape whose angle can spring.
private struct HandLine: Shape {
    var along: Double
    let seam: Double
    let from: CGFloat
    let to: CGFloat

    var animatableData: Double {
        get { along }
        set { along = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let a = seam + along
        let c = CGPoint(x: rect.midX, y: rect.midY)
        var p = Path()
        p.move(to: CGPoint(x: c.x + from * CGFloat(sin(a)), y: c.y - from * CGFloat(cos(a))))
        p.addLine(to: CGPoint(x: c.x + to * CGFloat(sin(a)), y: c.y - to * CGFloat(cos(a))))
        return p
    }
}

/// The knob where the hand meets the rim, springing with it.
private struct Knob: Shape {
    var along: Double
    let seam: Double
    let radius: CGFloat
    let size: CGFloat

    var animatableData: Double {
        get { along }
        set { along = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let a = seam + along
        let c = CGPoint(x: rect.midX + radius * CGFloat(sin(a)), y: rect.midY - radius * CGFloat(cos(a)))
        return Path(ellipseIn: CGRect(x: c.x - size, y: c.y - size, width: 2 * size, height: 2 * size))
    }
}

/// The face and its hand together, for the places a finger never touches:
/// the watch, where the Crown moves the hand, and the widgets.
struct PlanDialView: View {
    let dial: PlanDial
    var selected: Int?
    var grey = false
    var size: PlanDialFace.Size = .app

    var body: some View {
        ZStack {
            PlanDialFace(dial: dial, grey: grey, size: size)
                .equatable()
            PlanDialHand(dial: dial, selected: selected, size: size)
        }
    }
}

/// Where things sit on a dial `side` points across. On the phone and the
/// watch app the radii are Hannes's drawing, 420 units across; a widget
/// spreads the marks out to its edge.
struct DialGeometry {
    let side: CGFloat
    let size: PlanDialFace.Size
    /// How many rings stand outside the clock, on the phone.
    var rings = 0

    /// The rings' middles in the drawing's units, innermost first, outside
    /// the hours (HannesB's design, Fredrik 5 Dec 2026).
    static let ringRadii: [CGFloat] = [208, 224]

    /// Half the marks' gap at the seam: 1° each side of where +12 h meets
    /// now. The scale, the rim and the price leave the wider
    /// `PlanDial.rimGap` for the knob.
    static let gap = Double.pi / 180

    var centre: CGPoint { CGPoint(x: side / 2, y: side / 2) }
    /// The drawing's units across: 420 for the clock, wider with rings, so
    /// the clock draws smaller and the rings fit.
    var span: CGFloat {
        guard size == .app, rings > 0 else { return 420 }
        return 2 * (Self.ringRadii[min(rings, Self.ringRadii.count) - 1] + 10)
    }
    /// One unit of the drawing.
    var u: CGFloat { side / span }
    /// What the clock spans, without the rings.
    var clock: CGFloat { 420 * u }
    private var half: CGFloat { side / 2 }
    /// Ring `k`'s middle and the rings' width.
    func ring(_ k: Int) -> CGFloat { Self.ringRadii[min(k, Self.ringRadii.count - 1)] * u }
    var ringWidth: CGFloat { max(3, 10 * u) }
    /// Where the knob sits: on the rim, or on the outermost ring.
    var knob: CGFloat { size == .app && rings > 0 ? ring(rings - 1) : rim }

    /// The hours and the words at the seam.
    var labelRadius: CGFloat { 190 * u }
    /// The hairline rim, where the knob sits.
    var rim: CGFloat { size == .app ? 168 * u : half - 0.5 }
    var price: CGFloat { 160 * u }
    var priceWidth: CGFloat { max(1.5, 4 * u) }
    /// The band's middle and its width.
    var band: CGFloat { size == .app ? 138 * u : half - bandWidth / 2 - 0.5 }
    var bandWidth: CGFloat { size == .app ? 16 * u : max(3, side * 0.11) }
    var car: CGFloat { size == .app ? 120 * u : band - bandWidth / 2 - dot * 1.4 }
    var sun: CGFloat { size == .app ? 108 * u : car - dot * 1.8 }
    var sunWidth: CGFloat { size == .app ? max(1.5, 3 * u) : max(1.2, side * 0.025) }
    /// The disc in the middle and the ring just inside its edge.
    var face: CGFloat { 96 * u }
    var faceInner: CGFloat { 88 * u }
    var dot: CGFloat { max(1.4, clock * 0.011) }
    /// The hand runs from the disc's edge to the price ring.
    var handFrom: CGFloat { size == .app ? 100 * u : sun - dot }
    var handTo: CGFloat { size == .app ? (rings > 0 ? knob : 160 * u) : rim }
    /// The hours' and the car goal's mono size.
    var label: CGFloat { max(9, (clock * 0.031).rounded()) }

    /// A point `r` from the centre, `a` radians clockwise from the top.
    func point(_ a: Double, _ r: CGFloat) -> CGPoint {
        CGPoint(x: centre.x + r * CGFloat(sin(a)), y: centre.y - r * CGFloat(cos(a)))
    }

    /// An arc clockwise from `a` to `b`, as short straight steps.
    func arc(from a: Double, to b: Double, radius r: CGFloat) -> Path {
        var p = Path()
        guard b > a else { return p }
        let steps = max(2, Int((b - a) / (.pi / 180)))
        p.move(to: point(a, r))
        for k in 1...steps { p.addLine(to: point(a + (b - a) * Double(k) / Double(steps), r)) }
        return p
    }

    /// The whole turn at `radius`, round from just past the seam to just
    /// before it.
    func ring(_ dial: PlanDial, radius: CGFloat, gap: Double) -> Path {
        arc(from: dial.seam + gap, to: dial.seam + 2 * .pi - gap, radius: radius)
    }

    /// A run's arc, shortened by its round ends so the stroke covers the
    /// run's time and no more; a run too short for that is a dot at its
    /// middle. Also the arc's ends, round the turn from the seam.
    func capped<V>(_ dial: PlanDial, _ run: PlanStrip.Run<V>, radius: CGFloat, width: CGFloat, gap: Double = Self.gap, pad: Double = 0) -> (Path, Double, Double) {
        let span = dial.span(run.first, run.last)
        let a0 = max(span.lowerBound - pad, gap), a1 = min(span.upperBound + pad, 2 * .pi - gap)
        let cap = Double(width / 2 / radius)
        let mid = (a0 + a1) / 2
        let from = min(a0 + cap, mid), to = max(a1 - cap, mid)
        return (arc(from: dial.seam + from, to: dial.seam + max(from + 0.0001, to), radius: radius), a0, a1)
    }

    /// A shade that runs round the dial through each quarter's colour at
    /// its middle, so a run's strength changes smoothly with the plan.
    /// `from` and `to` are the run's ends round the turn from the seam.
    func shade(_ dial: PlanDial, _ first: Int, _ last: Int, from: Double, to: Double, _ color: (Int) -> Color) -> AngularGradient {
        let start = dial.seam + from - 0.2
        var stops = [Gradient.Stop(color: color(first), location: 0)]
        for i in first...last {
            let a = min(max(dial.along(dial.grid.startMs(i) + PlanDial.quarterMs / 2), from), to)
            stops.append(.init(color: color(i), location: (dial.seam + a - start) / (2 * .pi)))
        }
        stops.append(.init(color: color(last), location: min(1, (dial.seam + to + 0.2 - start) / (2 * .pi))))
        return AngularGradient(stops: stops, center: .center, startAngle: .radians(start - .pi / 2), endAngle: .radians(start - .pi / 2 + 2 * .pi))
    }
}

/// What keeps a mark's strength round the turn: whole from the seam on, down
/// to `PlanDial.turnFadeFloor` over the last `turnFadeShare`, and whole again
/// at the seam. Off, it keeps everything.
private struct TurnFade: View {
    let dial: PlanDial
    let on: Bool

    var body: some View {
        if on {
            let start = Angle.radians(dial.seam - .pi / 2)
            AngularGradient(
                stops: [
                    .init(color: .black, location: 0),
                    .init(color: .black, location: 1 - PlanDial.turnFadeShare),
                    .init(color: .black.opacity(PlanDial.turnFadeFloor), location: 1),
                ],
                center: .center,
                startAngle: start,
                endAngle: start + .radians(2 * .pi)
            )
        } else {
            Color.black
        }
    }
}

/// "TOMORROW" round the rim, between two hours beside tomorrow's sun, in the
/// sun's colour: the one word that tells it from the sun that has just been.
private struct SunDay: View {
    let g: DialGeometry
    let dial: PlanDial
    let plan: Double

    var body: some View {
        if let angle = dial.sunTomorrowAngle {
            let word = Array(dial.tomorrowWord)
            let size = g.label * 0.8
            // On the lower half the word runs the other way round, or it
            // would stand on its head.
            let lower = angle > .pi / 2 && angle < 3 * .pi / 2
            let pitch = Double(size) * 0.68 / Double(g.labelRadius) * (lower ? -1 : 1)
            ForEach(word.indices, id: \.self) { k in
                let a = angle + (Double(k) - Double(word.count - 1) / 2) * pitch
                Text(String(word[k]))
                    .font(.system(size: size, weight: .semibold, design: .monospaced))
                    .foregroundStyle(Theme.solar.opacity(plan))
                    .rotationEffect(.radians(lower ? a + .pi : a))
                    .position(g.point(a, g.labelRadius))
            }
        }
    }
}

/// The hours at the top, the right, the foot and the left of the turn, in
/// the terminal's mono, where a clock has them; "NOW" just past the seam
/// and "+12 H" just behind it, where the twelve hours end.
private struct Figures: View {
    let g: DialGeometry
    let dial: PlanDial

    var body: some View {
        ForEach(dial.figures, id: \.label) { h in
            Text(verbatim: h.label)
                .font(.system(size: g.label * 1.15, weight: .medium, design: .monospaced))
                .foregroundStyle(Theme.ink2)
                .position(g.point(h.angle, g.labelRadius))
        }
        Text(verbatim: dial.startWord)
            .font(.system(size: g.label, weight: .bold, design: .monospaced))
            .foregroundStyle(Theme.ink)
            .fixedSize()
            .position(g.point(dial.startWordAngle, g.labelRadius + 2 * g.u))
        Text(verbatim: dial.endWord)
            .font(.system(size: g.label * 0.85, weight: .medium, design: .monospaced))
            .foregroundStyle(Theme.ink3)
            .fixedSize()
            .position(g.point(dial.endWordAngle, g.labelRadius - 2 * g.u))
    }
}

/// The level each car charges toward, just past the end of its dotted arc.
private struct CarGoals: View {
    let g: DialGeometry
    let dial: PlanDial
    let grey: Bool

    var body: some View {
        ForEach(Array(dial.window.filter { dial.quarters[$0].carGoalPct != nil }), id: \.self) { i in
            let text = "\(Int((dial.quarters[i].carGoalPct ?? 0).rounded()))\u{00A0}%"
            let size = g.label * 0.9
            let past = (CGFloat(text.count) * size * 0.31 + g.dot * 1.5) / g.car
            Text(verbatim: text)
                .font(.system(size: size, weight: .medium, design: .monospaced))
                .foregroundStyle(grey ? Theme.ink3 : Theme.car)
                .fixedSize()
                .position(g.point(dial.angle(quarter: i) + Double(past), g.car))
        }
    }
}
