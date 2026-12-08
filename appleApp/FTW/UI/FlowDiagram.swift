import FTWKit
import SwiftUI

/// The home and what flows through it, as the box's own dashboard lays it
/// out: the sun top left, the battery top right, the grid bottom left, the
/// car bottom right, and the home's own use in the middle of a ring. A node
/// whose partner across the middle is missing moves onto the middle axis
/// (`FlowPlan`). Each node is text on the ground, with no box, and a door to
/// its own view that grows out of it.
///
/// The ring (Ring / Quiet, chosen by Fredrik on 24 October 2026) gives each
/// node the quarter that faces it. Its arc lights from the quarter's middle
/// out, longer with more power (`Flow.ringFill`), in the node's colour,
/// brightest over its middle third, and each reading from the box sends a
/// swell from its middle out to its ends. Steady flow (J, chosen on 30
/// October 2026): thin lines of light run between the arc and the home's
/// circle all the time, faster with more power, in toward the home for
/// power coming into it and out for power leaving it. Only a reading the
/// box confirmed live glows or moves: a cached or quiet arc is a faint
/// still arc, and a node at rest shows only its quarter's track.
///
/// HannesB's design (Fredrik, 5 Dec 2026) gives the ring a heavier stroke
/// and the home a disc of its own, and the car's corner its name, its
/// level as a 10-cell meter and a chevron to its view. Every label of a
/// row starts on the same line, the car's meter under its word.
struct FlowDiagram: View {
    let readings: [NodeReading]
    /// When the newest reading from the box came, in ms by the phone clock.
    var readingAt: Double?
    let zoom: Namespace.ID
    /// Charge now, Pause and Back to the plan, held on the car.
    var car: CarActions?
    /// The car's own name, on a box that keeps cars; else the car is "Car".
    var carName: String?

    /// The labels' sizes, as `NodeLabel` scales them, for the room they take.
    @ScaledMetric(relativeTo: .subheadline) private var nameSize: CGFloat = 15
    @ScaledMetric(relativeTo: .title) private var figureSize: CGFloat = 30
    @ScaledMetric(relativeTo: .footnote) private var wordSize: CGFloat = 13

    var body: some View {
        GeometryReader { geo in
            let nodes = readings.map(\.node)
            let width = Self.nodeWidth(geo.size.width)
            // A car's corner carries its meter under the word: every label
            // keeps that room, so the rows line up.
            let label = RingGeometry.labelHeight(name: nameSize, figure: figureSize, word: wordSize) + (readings.contains { $0.node == .car || $0.meterPct != nil } ? NodeLabel.meterRow : 0)
            let axis = nodes.contains { [.top, .bottom].contains(FlowPlan.spot($0, among: nodes)) }
            let ring = RingGeometry(size: geo.size, label: label, labelWidth: width, axis: axis)
            ZStack {
                FlowRing(arcs: arcs(nodes: nodes), reading: readingAt, ring: ring)
                    .accessibilityHidden(true)
                // The labels sit in the corners of a box just tall enough
                // that none of them touches the ring.
                ZStack {
                    ForEach(readings.filter { $0.node != .home }) { r in
                        let spot = FlowPlan.spot(r.node, among: nodes)
                        // The node's place is a fixed frame, so nothing moves
                        // when a word or a figure changes width; the whole
                        // frame takes the finger. Each starts at its frame's
                        // top, so a row's names share a line.
                        door(r) {
                            NodeLabel(reading: r, spot: spot, scale: ring.labelScale, title: r.node == .car ? carName : nil)
                                .equatable()
                                .frame(width: width, height: label * ring.labelScale, alignment: Alignment(horizontal: spot.horizontal, vertical: .top))
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: spot.alignment)
                    }
                }
                .frame(width: geo.size.width, height: ring.box)
                .position(ring.center)
                if let home = readings.first(where: { $0.node == .home }) {
                    door(home) { HubLabel(reading: home, diameter: ring.hub).equatable() }
                        .position(ring.center)
                }
            }
        }
    }

    /// A corner label's width: 38 % of the flow, from 92 pt to 140 pt.
    static func nodeWidth(_ width: CGFloat) -> CGFloat {
        min(140, max(92, width * 0.38))
    }

    private func door<Label: View>(_ r: NodeReading, @ViewBuilder label: () -> Label) -> some View {
        NavigationLink(value: HomeRoute.node(r.node)) { label() }
            .buttonStyle(LockOnPress())
            .modifier(CarMenu(actions: r.node == .car ? car : nil))
            .matchedTransitionSource(id: HomeRoute.node(r.node), in: zoom)
            .accessibilityIdentifier("now.node.\(r.node.rawValue)")
    }

    private func arcs(nodes: [EnergyNode]) -> [FlowRing.Arc] {
        readings.compactMap { r in
            guard r.node != .home else { return nil }
            return FlowRing.Arc(target: Flow.BeamTarget(r), spot: FlowPlan.spot(r.node, among: nodes), color: NodeLook.hue(r))
        }
    }
}

extension FlowPlan.Spot {
    /// Where the node sits in the flow's frame.
    var alignment: Alignment {
        switch self {
        case .topLeading: return .topLeading
        case .topTrailing: return .topTrailing
        case .bottomLeading: return .bottomLeading
        case .bottomTrailing: return .bottomTrailing
        case .top: return .top
        case .bottom: return .bottom
        case .center: return .center
        }
    }

    /// How its text lines up in its frame.
    var textAlignment: Alignment { leading ? .leading : (trailing ? .trailing : .center) }
    var horizontal: HorizontalAlignment { leading ? .leading : (trailing ? .trailing : .center) }
}

/// The ring, in one Canvas inside one `TimelineView`. The lines run at the
/// display's rate while an arc is live and Now is on screen in an active
/// app, at 20 frames a second in Low Power Mode, and for a moment after a
/// change so an arc can grow, ignite or cool; otherwise the timeline rests
/// and nothing draws. Under Reduce Motion nothing runs or swells, ignite
/// and decay are instant, and a still chevron on the way to the home says
/// which way the power flows.
private struct FlowRing: View {
    struct Arc: Equatable {
        let target: Flow.BeamTarget
        let spot: FlowPlan.Spot
        let color: Color
    }

    let arcs: [Arc]
    /// When the newest reading from the box came, in ms by the phone clock.
    let reading: Double?
    let ring: RingGeometry
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var onScreen = false
    @State private var clock = RingClock()
    /// Changes seen, and the last one the arcs have settled after.
    @State private var changes = 0
    @State private var settled = 0
    @State private var resumeCount = 0

    /// Long enough for an arc to grow (τ 0.4 s) and a glow to cool.
    static let settle: Duration = .milliseconds(2_400)

    var body: some View {
        let lowPower = PowerState.shared.lowPower
        let waving = arcs.contains { $0.target.live && $0.target.flowing }
        let running = onScreen && scenePhase == .active && !reduceMotion && (waving || changes != settled)
        let still = reduceMotion
        ZStack {
            TimelineView(.animation(minimumInterval: lowPower ? 1.0 / 20 : nil, paused: !running)) { tick in
                Canvas(rendersAsynchronously: true) { g, _ in
                    #if DEBUG
                    let began = ContinuousClock.now
                    defer { ChartDraws.flow(ContinuousClock.now - began) }
                    #endif
                    draw(&g, at: (running ? tick.date : .now).timeIntervalSinceReferenceDate, still: still, running: running)
                }
            }
            .id(resumeCount)
        }
        .onAppear { onScreen = true }
        .onDisappear { onScreen = false }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { resumeCount += 1 }
        }
        .onChange(of: arcs.map(\.target)) {
            if !waving { changes += 1 }
        }
        .task(id: changes) {
            guard changes != settled else { return }
            try? await Task.sleep(for: Self.settle)
            guard !Task.isCancelled else { return }
            settled = changes
        }
    }

    /// A stroke of soft light, drawn in a pass of its own.
    private struct Soft {
        let path: Path
        let shading: GraphicsContext.Shading
        var width: Double
        var opacity: Double = 1
    }

    private func draw(_ g: inout GraphicsContext, at t: Double, still: Bool, running: Bool) {
        let dark = g.environment.colorScheme == .dark
        let track = Theme.ink.opacity(dark ? 0.13 : 0.09)
        let th = Double(ring.thickness), r = Double(ring.radius)
        // Each node's quarter, the track its arc lights.
        for arc in arcs {
            g.stroke(path(FlowPlan.ringArc(arc.spot, fill: 1).track, radius: r), with: .color(track), style: StrokeStyle(lineWidth: ring.thickness, lineCap: .round))
        }
        // The way between the arcs and the home's circle, where the lines
        // of light run.
        let outer = r - th / 2 - 4, inner = Double(ring.hub) / 2 + 4
        let ink = Theme.ink2.resolve(in: g.environment)
        // Glow in two passes for every arc and line at once, a wide halo
        // and a near one, each blurred once; then the cores over them.
        var halo = [Soft](), near = [Soft](), cores = [Soft](), chevrons = [(Double, Bool, Double)]()
        var houseFeeds = [(spot: FlowPlan.Spot, color: Color.Resolved, kw: Double, intensity: Double, waveHit: Double)]()
        for arc in arcs {
            let f = clock.frame(arc.target, reading: reading, at: t, reduceMotion: still, animating: running)
            let k = 1 - f.beam.idle
            guard k > 0.01, let lit = FlowPlan.ringArc(arc.spot, fill: f.fill).lit else { continue }
            let light = min(1, f.beam.light)
            // Light means live: the arc's colour while the box confirms it,
            // ink once it does not, crossing over as the phosphor ignites
            // or cools.
            let color = Self.mix(ink, arc.color.resolve(in: g.environment), light)
            let strength = Flow.ringStrength(kw: arc.target.kw)
            let half = (lit.upperBound - lit.lowerBound) / 2 * r * .pi / 180
            let swell = { (s: Double) in f.swell.map { Flow.ringSwell(s, k: $0, half: half) } ?? 0 }
            let glows = TraceInk.glows(live: light > 0.004, in: g)
            // The arc: brightest over its middle third, with no hot ends,
            // lifted by each reading's swell. A live arc leaves the swell
            // the room it needs.
            let base = 1 - (still ? 0.1 : 0.3) * light
            let end = dark ? 0.14 : 0.32
            cores.append(soft(lit, radius: r, width: th, color) { u, s in f.beam.alpha * k * Flow.ringEase(u, end: end) * (base + (1 - base) * swell(s)) })
            if glows {
                // One gradient for both glows, the near one at less strength.
                let g0 = light * k
                var glow = soft(lit, radius: r, width: th * 1.6, color) { u, s in 0.9 * g0 * Flow.ringEase(u, end: 0) * (0.5 + 0.6 * strength * swell(s)) }
                halo.append(glow)
                glow.width = th * 1.1
                glow.opacity = 0.65 / 0.9
                near.append(glow)
            }
            let mid = (lit.lowerBound + lit.upperBound) / 2
            if still {
                if arc.target.flowing {
                    chevrons.append((mid, arc.target.towardHome, f.beam.alpha * k))
                    if arc.target.towardHome, light > 0.004 {
                        houseFeeds.append((arc.spot, color, abs(arc.target.kw), light * k, 0.2))
                    }
                }
                continue
            }
            // The lines: thin arcs of light that keep their angle, so they
            // narrow as they near the home and widen as they leave it, and
            // fade in and out at the ends of the way.
            guard light > 0.004 else { continue }
            let spread = max(8, (lit.upperBound - lit.lowerBound) / 2)
            for toHome in Flow.ringLines(phase: f.beam.phase, length: outer - inner, towardHome: arc.target.towardHome) {
                let rr = outer + (inner - outer) * toHome
                let hs = spread * (1 - 0.4 * toHome)
                let a = (dark ? 0.6 : 0.55) * strength * pow(sin(.pi * toHome), 1.2) * light * k
                let range = (mid - hs)...(mid + hs)
                var line = soft(range, radius: rr, width: th * 0.4, color) { u, _ in a * Flow.ringEase(u, end: 0) }
                line.opacity = dark ? 1 : 0.85
                cores.append(line)
                if glows {
                    line.width = th * 0.8
                    line.opacity = 0.75
                    near.append(line)
                }
            }
            if arc.target.towardHome, arc.target.flowing {
                let hit = Self.waveImpact(phase: f.beam.phase, length: outer - inner)
                houseFeeds.append((arc.spot, color, abs(arc.target.kw), light * k, hit))
            }
        }
        // Append the house outline's glow to `near` so it shares the single
        // near blur pass instead of allocating a third blur layer per frame.
        let houseW = Double(ring.hub) * 0.90
        let houseH = Double(ring.hub) * 0.84
        let house = Self.housePath(center: ring.center, width: houseW, height: houseH)
        let houseStrokeW = max(2.0, th * 0.34)
        let houseTotalKw = max(0.05, houseFeeds.reduce(0) { $0 + $1.kw })
        func houseSmoothStops(_ c: Color, peak: Double) -> Gradient {
            Gradient(stops: [
                .init(color: c.opacity(peak), location: 0),
                .init(color: c.opacity(peak * 0.85), location: 0.25),
                .init(color: c.opacity(peak * 0.50), location: 0.52),
                .init(color: c.opacity(peak * 0.15), location: 0.78),
                .init(color: c.opacity(0), location: 1)
            ])
        }
        if !houseFeeds.isEmpty, TraceInk.glows(live: true, in: g) {
            for feed in houseFeeds {
                let share = min(1.0, max(0.04, feed.kw / houseTotalKw))
                let power = Flow.ringStrength(kw: feed.kw)
                let rad = FlowPlan.ringAngle(feed.spot) * .pi / 180
                let hit = CGPoint(x: ring.center.x + Double(ring.hub) * 0.38 * cos(rad), y: ring.center.y + Double(ring.hub) * 0.38 * sin(rad))
                let spread = Double(ring.hub) * (0.45 + 0.80 * pow(share, 0.5)) * (0.72 + 0.28 * power)
                let strength = min(0.70, (0.28 + 0.20 * feed.waveHit) * feed.intensity * (0.55 + 0.45 * power))
                let shading = GraphicsContext.Shading.radialGradient(houseSmoothStops(Color(feed.color), peak: strength), center: hit, startRadius: 0, endRadius: spread)
                near.append(Soft(path: house, shading: shading, width: max(3.2, th * 0.58), opacity: 0.48))
            }
        }
        for (pass, blur) in [(halo, th * 1.3), (near, th * 0.5)] where !pass.isEmpty {
            var glow = g
            glow.blendMode = .plusLighter
            glow.addFilter(.blur(radius: blur))
            glow.drawLayer { layer in
                for s in pass {
                    var c = layer
                    c.opacity = s.opacity
                    c.stroke(s.path, with: s.shading, style: StrokeStyle(lineWidth: s.width, lineCap: .round, lineJoin: .round))
                }
            }
        }
        for s in cores {
            var c = g
            c.opacity = s.opacity
            c.stroke(s.path, with: s.shading, style: StrokeStyle(lineWidth: s.width, lineCap: .round))
        }
        drawHouseCore(in: &g, house: house, strokeW: houseStrokeW, dark: dark, totalKw: houseTotalKw, feeds: houseFeeds)
        for (mid, inward, opacity) in chevrons { chevron(at: mid, radius: (outer + inner) / 2, inward: inward, opacity: opacity, in: g) }
    }

    /// Smooth periodic pulse (0...1) that peaks as every second inward wave
    /// reaches the house wall (`(phase - length / wavelength) / 2` crossing
    /// an integer), then gently decays while waiting for the next second wave.
    private static func waveImpact(phase: Double, length: Double) -> Double {
        guard length > 0, phase.isFinite else { return 0 }
        let arrival = (phase - length / Flow.wavelength) / 2
        let u = arrival - arrival.rounded(.down)
        let d = (u - 0.04 + 1).truncatingRemainder(dividingBy: 1)
        if d < 0.90 {
            let x = d / 0.90
            return 0.5 * (1 + cos(.pi * pow(x, 0.75)))
        } else {
            let x = (d - 0.90) / 0.10
            return 0.5 * (1 - cos(.pi * x))
        }
    }

    /// House outline core strokes (base + additive directional tint). Glow is
    /// merged into `near` above so we avoid extra offscreen blur layers.
    private func drawHouseCore(
        in g: inout GraphicsContext,
        house: Path,
        strokeW: Double,
        dark: Bool,
        totalKw: Double,
        feeds: [(spot: FlowPlan.Spot, color: Color.Resolved, kw: Double, intensity: Double, waveHit: Double)]
    ) {
        g.stroke(house, with: .color(Theme.ink.opacity(dark ? 0.24 : 0.18)), style: StrokeStyle(lineWidth: strokeW, lineCap: .round, lineJoin: .round))
        guard !feeds.isEmpty else { return }
        var lit = g
        lit.blendMode = .plusLighter
        for feed in feeds {
            let share = min(1.0, max(0.04, feed.kw / totalKw))
            let power = Flow.ringStrength(kw: feed.kw)
            let rad = FlowPlan.ringAngle(feed.spot) * .pi / 180
            let hit = CGPoint(x: ring.center.x + Double(ring.hub) * 0.38 * cos(rad), y: ring.center.y + Double(ring.hub) * 0.38 * sin(rad))
            let spread = Double(ring.hub) * (0.75 + 0.75 * pow(share, 0.5))
            let baseAlpha = 0.22 * feed.intensity * (0.45 + 0.55 * share)
            let pulseAlpha = min(0.70, (0.28 + 0.20 * feed.waveHit) * feed.intensity * (0.55 + 0.45 * power))
            let peak = min(0.85, baseAlpha + pulseAlpha)
            let c = Color(feed.color)
            let grad = Gradient(stops: [
                .init(color: c.opacity(peak), location: 0),
                .init(color: c.opacity(baseAlpha * 0.85 + pulseAlpha * 0.65), location: 0.28),
                .init(color: c.opacity(baseAlpha * 0.55 + pulseAlpha * 0.22), location: 0.55),
                .init(color: c.opacity(baseAlpha * 0.18), location: 0.80),
                .init(color: c.opacity(0), location: 1)
            ])
            lit.stroke(house, with: .radialGradient(grad, center: hit, startRadius: 0, endRadius: spread), style: StrokeStyle(lineWidth: strokeW, lineCap: .round, lineJoin: .round))
        }
    }

    private static func housePath(center: CGPoint, width w: Double, height h: Double) -> Path {
        func p(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: center.x + x * w, y: center.y + y * h) }
        var path = Path()
        path.move(to: p(0, -0.48))
        path.addLine(to: p(0.17, -0.32))
        path.addLine(to: p(0.17, -0.40))
        path.addLine(to: p(0.28, -0.40))
        path.addLine(to: p(0.28, -0.22))
        path.addLine(to: p(0.47, -0.04))
        path.addLine(to: p(0.38, -0.04))
        path.addLine(to: p(0.38, 0.44))
        path.addLine(to: p(-0.38, 0.44))
        path.addLine(to: p(-0.38, -0.04))
        path.addLine(to: p(-0.47, -0.04))
        path.closeSubpath()
        return path
    }

    /// From `a` at 0 to `b` at 1.
    static func mix(_ a: Color.Resolved, _ b: Color.Resolved, _ k: Double) -> Color.Resolved {
        let t = Float(min(1, max(0, k)))
        func lerp(_ x: Float, _ y: Float) -> Float { x + (y - x) * t }
        return Color.Resolved(red: lerp(a.red, b.red), green: lerp(a.green, b.green), blue: lerp(a.blue, b.blue), opacity: lerp(a.opacity, b.opacity))
    }

    /// An arc of a circle round the ring's middle between two angles,
    /// clockwise as drawn.
    private func path(_ range: ClosedRange<Double>, radius: Double) -> Path {
        var p = Path()
        p.addArc(center: ring.center, radius: radius, startAngle: .degrees(range.lowerBound), endAngle: .degrees(range.upperBound), clockwise: false)
        return p
    }

    /// A soft arc at `radius` over `range`: `color` at `alpha(u, s)` along
    /// it, `u` from -1 at its first angle to 1 at its last and `s` points
    /// from its middle. The stops sit 6 pt apart, and at least eight to an
    /// arc, on a conic gradient that starts half the stroke's width before
    /// the arc, so each round cap takes the colour of the end it closes.
    /// The light's shapes are soft, so a stop closer would add nothing.
    private func soft(_ range: ClosedRange<Double>, radius: Double, width: Double, _ color: Color.Resolved, alpha: (Double, Double) -> Double) -> Soft {
        let span = range.upperBound - range.lowerBound
        let perDegree = radius * .pi / 180
        let lead = width / 2 / perDegree
        func stop(_ deg: Double, at location: Double) -> Gradient.Stop {
            var c = color
            c.opacity *= Float(min(1, max(0, alpha(span > 0 ? deg / span * 2 - 1 : 0, abs(deg - span / 2) * perDegree))))
            return Gradient.Stop(color: Color(c), location: location)
        }
        var stops = [stop(0, at: 0)]
        let step = max(0.5, min(span / 8, 6 / perDegree))
        var d = 0.0
        while d < span {
            stops.append(stop(d, at: (d + lead) / 360))
            d += step
        }
        stops.append(stop(span, at: (span + lead) / 360))
        stops.append(stop(span, at: 1))
        let shading = GraphicsContext.Shading.conicGradient(Gradient(stops: stops), center: ring.center, angle: .degrees(range.lowerBound - lead))
        return Soft(path: path(range, radius: radius), shading: shading, width: width)
    }

    /// A still chevron on the way between an arc and the home, at the arc's
    /// middle, pointing the way the lines would run: 6 pt, in ink, as a mark
    /// of the interface.
    private func chevron(at angle: Double, radius: Double, inward: Bool, opacity: Double, in g: GraphicsContext) {
        let a = angle * .pi / 180
        let c = CGPoint(x: ring.center.x + radius * cos(a), y: ring.center.y + radius * sin(a))
        let dir: Double = inward ? -1 : 1
        let (ux, uy) = (cos(a) * dir, sin(a) * dir)
        let size = max(6, Double(ring.thickness) * 0.6 + 3)
        var head = Path()
        head.move(to: CGPoint(x: c.x - ux * size - uy * size, y: c.y - uy * size + ux * size))
        head.addLine(to: CGPoint(x: c.x + ux * size * 0.6, y: c.y + uy * size * 0.6))
        head.addLine(to: CGPoint(x: c.x - ux * size + uy * size, y: c.y - uy * size - ux * size))
        g.stroke(head, with: .color(Theme.ink.opacity(opacity)), style: StrokeStyle(lineWidth: 1.75, lineCap: .round, lineJoin: .round))
    }
}

/// Each arc's motion between frames. Not observed: the Canvas steps it and
/// nothing else reads it, so it redraws nothing.
@MainActor
private final class RingClock {
    private var motions: [EnergyNode: Flow.RingMotion] = [:]

    func frame(_ target: Flow.BeamTarget, reading: Double?, at t: Double, reduceMotion: Bool, animating: Bool) -> Flow.RingFrame {
        var m = motions[target.node] ?? Flow.RingMotion(target, reading: reading, at: t)
        let f = m.step(target, reading: reading, at: t, reduceMotion: reduceMotion, animating: animating)
        motions[target.node] = m
        return f
    }
}

/// What a long press on the car can do: each of Charge now, Pause and Back
/// to the plan that is not what the charger does already. Nil when there
/// is no car plugged in or this phone may not command it.
struct CarActions {
    var chargeNow: (() -> Void)?
    var pause: (() -> Void)?
    var backToPlan: (() -> Void)?
}

/// The car's long-press menu, only where there is something to offer.
private struct CarMenu: ViewModifier {
    let actions: CarActions?

    func body(content: Content) -> some View {
        if let actions {
            content.contextMenu {
                if let run = actions.chargeNow { Button(L("Charge now"), systemImage: "bolt.fill", action: run) }
                if let run = actions.pause { Button(L("Pause"), systemImage: "pause.fill", action: run) }
                if let run = actions.backToPlan { Button(L("Back to the plan"), systemImage: "calendar.badge.clock", action: run) }
            }
        } else {
            content
        }
    }
}

/// A node's door: the press goes down to the label, which closes the
/// lock-on on its own text.
private struct LockOnPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .environment(\.lockedOn, configuration.isPressed)
            .contentShape(Rectangle().inset(by: -8))
    }
}

extension EnvironmentValues {
    /// A finger is on this node.
    @Entry var lockedOn = false
}

/// The lock-on under a finger: four 7 pt corner brackets close on what is
/// pressed, from 1.15× to its size, with the app's spring. Nothing else
/// moves.
private struct LockOnBrackets: View {
    let on: Bool

    var body: some View {
        Brackets()
            .stroke(Theme.ink, style: StrokeStyle(lineWidth: 1, lineCap: .round, lineJoin: .round))
            .padding(-6)
            .scaleEffect(on ? 1 : 1.15)
            .opacity(on ? 1 : 0)
            .animation(Theme.spring, value: on)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

/// Four corners of a rectangle, 7 pt arms.
private struct Brackets: Shape {
    func path(in rect: CGRect) -> Path {
        let arm: CGFloat = 7
        var p = Path()
        for (corner, sx, sy) in [(CGPoint(x: rect.minX, y: rect.minY), 1.0, 1.0), (CGPoint(x: rect.maxX, y: rect.minY), -1.0, 1.0),
                                 (CGPoint(x: rect.maxX, y: rect.maxY), -1.0, -1.0), (CGPoint(x: rect.minX, y: rect.maxY), 1.0, -1.0)] {
            p.move(to: CGPoint(x: corner.x, y: corner.y + sy * arm))
            p.addLine(to: corner)
            p.addLine(to: CGPoint(x: corner.x + sx * arm, y: corner.y))
        }
        return p
    }
}

/// One node of the flow, as text on the ground in three fixed rows: the
/// symbol and name in its energy's colour, the figure, and what it does
/// with the battery's or the car's level beside it ("Charging · 68 %", "≈
/// 20 %" for a level FTW assumes). Every row is kept, filled or not, so
/// nothing moves when a word or a level arrives. Light means live: a node
/// the box has not confirmed live is ink, its name and symbol too, and
/// the status line says how old.
struct NodeLabel: View, Equatable {
    let reading: NodeReading
    let spot: FlowPlan.Spot
    /// Of the label's size, where the room is short (`RingGeometry`).
    var scale: CGFloat = 1
    /// The car's own name, in place of "Car".
    var title: String?
    /// The car's meter row under its word: 5 pt of air and the cells.
    static let meterRow: CGFloat = 5 + CarMeter.height + 1
    /// The name stops at a large size; the figure grows on.
    @ScaledMetric(relativeTo: .subheadline) private var scaledName: CGFloat = 15
    private var name: CGFloat { min(scaledName, 18) * scale }
    @ScaledMetric(relativeTo: .title) private var scaledFigure: CGFloat = 30
    @ScaledMetric(relativeTo: .subheadline) private var scaledUnit: CGFloat = 15
    @ScaledMetric(relativeTo: .footnote) private var scaledWord: CGFloat = 13
    private var figure: CGFloat { scaledFigure * scale }
    private var unit: CGFloat { scaledUnit * scale }
    private var word: CGFloat { scaledWord * scale }
    @Environment(\.lockedOn) private var lockedOn

    nonisolated static func == (a: Self, b: Self) -> Bool { a.reading == b.reading && a.spot == b.spot && a.scale == b.scale && a.title == b.title }

    var body: some View {
        let live = reading.freshness.live
        let hue = NodeLook.hue(reading)
        let car = reading.node == .car
        VStack(alignment: spot.horizontal, spacing: 2 * scale) {
            // The symbol on the outer side: before the name on the left,
            // after it on the right.
            HStack(spacing: 6) {
                if !spot.trailing { symbol }
                Text(title ?? reading.node.title)
                    .font(.system(size: name, weight: .semibold))
                    .minimumScaleFactor(0.75)
                if spot.trailing { symbol }
            }
            .foregroundStyle(live ? (reading.node == .battery ? Theme.batteryNode : hue) : Theme.ink2)
            .lineLimit(1)
            NodeValue(watts: reading.watts, size: figure, unit: unit)
                .foregroundStyle(reading.watts == nil || !live ? Theme.ink2 : Theme.ink)
            // The car's level is its meter's; the word says what it does.
            Text(car ? NodeLook.word(reading) : NodeLook.doing(reading))
                .font(.system(size: word))
                .foregroundStyle(live ? Theme.ink2 : Theme.ink3)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            if car {
                HStack(spacing: 6) {
                    CarMeter(pct: reading.levelPct, assumed: reading.levelAssumed, live: live,
                             sweep: live && reading.flowing && !reading.towardHome, scale: scale)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 9 * scale, weight: .bold))
                        .foregroundStyle(Theme.ink3)
                }
                .padding(.top, 5 * scale - 2 * scale)
            } else if let pct = reading.meterPct {
                // The battery's charge fills while it charges; the grid's
                // share of the fuse and the sun's of its inverters only stand.
                CarMeter(pct: pct, live: live, flow: live && reading.flowing ? (reading.node == .battery ? (reading.towardHome ? -1 : 1) : (reading.node == .grid && !reading.towardHome ? -1 : 0)) : 0,
                         scale: scale, tint: NodeLabel.meterTint(reading))
                    .padding(.top, 5 * scale - 2 * scale)
            }
        }
        .overlay { LockOnBrackets(on: lockedOn) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(reading.node.title)
        .accessibilityValue(NodeLook.spoken(reading))
        .accessibilityHint(L("Opens live readings, history and the plan."))
    }
}

extension NodeLabel {
    /// The meter's colour: the sun's gold, the grid's own until 80 % of the
    /// fuse and amber from there, and the battery's.
    static func meterTint(_ reading: NodeReading) -> Color {
        switch reading.node {
        case .solar: return Theme.solar
        case .grid: return (reading.meterPct ?? 0) >= 80 ? Theme.amber : Theme.grid
        default: return Theme.batteryNode
        }
    }

    @ViewBuilder private var symbol: some View {
        if reading.node == .grid {
            Pylon()
                .stroke(style: StrokeStyle(lineWidth: 2 * name / 24 * 1.5, lineCap: .round, lineJoin: .round))
                .frame(width: name * 16 / 15, height: name * 16 / 15)
        } else {
            Image(systemName: NodeLook.symbol(reading.node, levelPct: reading.levelPct, flowing: reading.flowing))
                .font(.system(size: name, weight: .semibold))
                .contentTransition(.symbolEffect(.replace))
        }
    }
}

/// The grid's mark as HannesB drew it: a pylon on a 24 pt grid
/// (`M8 21l4-18 4 18M9.5 14.5h5M6.5 7.5h11M5 7.5l7 7 7-7M8.8 17.5h6.4`).
struct Pylon: Shape {
    func path(in rect: CGRect) -> Path {
        let k = min(rect.width, rect.height) / 24
        func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: rect.minX + x * k, y: rect.minY + y * k) }
        var path = Path()
        path.move(to: p(8, 21)); path.addLine(to: p(12, 3)); path.addLine(to: p(16, 21))
        path.move(to: p(9.5, 14.5)); path.addLine(to: p(14.5, 14.5))
        path.move(to: p(6.5, 7.5)); path.addLine(to: p(17.5, 7.5))
        path.move(to: p(5, 7.5)); path.addLine(to: p(12, 14.5)); path.addLine(to: p(19, 7.5))
        path.move(to: p(8.8, 17.5)); path.addLine(to: p(15.2, 17.5))
        return path
    }
}

/// The home in the middle of the ring, everything it uses right now: the
/// figure and its unit on one line, its name under them, on a disc of the
/// ground with a hairline round it (HannesB's design, Fredrik 5 Dec 2026).
/// The type grows with the text up to what the disc holds, so the figure
/// is never cut.
struct HubLabel: View, Equatable {
    let reading: NodeReading
    let diameter: CGFloat
    @ScaledMetric(relativeTo: .title2) private var scaledFigure: CGFloat = 24
    @ScaledMetric(relativeTo: .caption) private var scaledUnit: CGFloat = 11
    private var figure: CGFloat { min(scaledFigure, diameter * 0.28) }
    private var unit: CGFloat { min(scaledUnit, diameter * 0.13) }
    @Environment(\.lockedOn) private var lockedOn
    /// The figure on screen, held on a rounding edge.
    @State private var held: Double?

    nonisolated static func == (a: Self, b: Self) -> Bool { a.reading == b.reading && a.diameter == b.diameter }

    var body: some View {
        let live = reading.freshness.live
        let shown = reading.watts.map { Flow.quantised($0, holding: held) }
        let parts = shown.map(PowerFormat.parts)
        // As drawn: the figure at 32 pt in the middle of the disc, the top
        // of its unit 17 pt under the middle, and the top of a 22 pt house
        // 54 pt under it, in the ring's gap (nu.dc.html).
        VStack(spacing: -1) {
            Text(parts.map { AppWords.decimal($0.text) } ?? "—")
                .font(Theme.figure(figure, weight: .bold))
                .tracking(-0.02 * figure)
                .foregroundStyle(reading.watts == nil || !live ? Theme.ink2 : Theme.ink)
                .contentTransition(.numericText(value: shown ?? 0))
                .animation(Theme.spring, value: shown)
                .onChange(of: shown, initial: true) { _, now in held = now }
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                .allowsTightening(true)
            Text(parts?.unit ?? "W")
                .font(.system(size: unit, weight: .medium))
                .foregroundStyle(Theme.ink2)
        }
        .frame(maxWidth: diameter * 0.56)
        .offset(y: diameter * 0.04)
        .frame(width: diameter, height: diameter)
        .overlay { LockOnBrackets(on: lockedOn) }
        .contentShape(Circle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(EnergyNode.home.title)
        .accessibilityValue(NodeLook.spoken(reading))
        .accessibilityHint(L("Opens live readings, history and the plan."))
    }
}

/// "630 W", "7,2 kW": figure and unit, quantised (`Flow.quantised`), so
/// the figure rolls when its digits change and not every second, and held
/// on a rounding edge, so 1.45 kW does not wobble between 1.4 and 1.5.
struct NodeValue: View {
    let watts: Double?
    let size: CGFloat
    var unit: CGFloat?
    /// The figure on screen.
    @State private var held: Double?

    var body: some View {
        if let watts {
            let shown = Flow.quantised(watts, holding: held)
            let parts = PowerFormat.parts(shown)
            Text("\(Text(AppWords.decimal(parts.text)).font(Theme.figure(size)))\(Text(" \(parts.unit)").font(unit.map { .system(size: $0, weight: .medium) } ?? .caption).foregroundStyle(Theme.ink2))")
                .contentTransition(.numericText(value: shown))
                .animation(Theme.spring, value: shown)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .onChange(of: shown, initial: true) { _, now in held = now }
        } else {
            Text("—").font(Theme.figure(size))
        }
    }
}

/// How each node looks and is named, in one place, so Now and a node's own
/// view never call one thing two names.
enum NodeLook {
    static func symbol(_ node: EnergyNode, levelPct: Double? = nil, flowing: Bool = false) -> String {
        switch node {
        case .solar: return "sun.max.fill"
        case .battery:
            let pct = levelPct ?? 50
            let step = pct >= 88 ? 100 : pct >= 63 ? 75 : pct >= 38 ? 50 : pct >= 13 ? 25 : 0
            return "battery.\(step)percent"
        case .home: return "house.fill"
        case .grid: return "bolt.fill"
        case .car: return flowing ? "bolt.car.fill" : "car.side.fill"
        }
    }

    /// The node's own colour for its name: its kind, and for the battery
    /// which way it runs. At rest it keeps its kind's colour; only its beam
    /// goes still.
    static func hue(_ r: NodeReading) -> Color {
        switch r.node {
        case .solar: return Theme.solar
        case .battery: return r.tone == .discharging ? Theme.gives : Theme.batteryNode
        case .home: return Theme.ink
        case .grid: return Theme.grid
        case .car: return Theme.car
        }
    }

    /// "Charging", the node's word with a capital, as the car's corner
    /// writes it over its meter. A space when there is nothing yet.
    static func word(_ r: NodeReading) -> String {
        let word = r.word.prefix(1).uppercased() + r.word.dropFirst()
        return word.isEmpty ? " " : word
    }

    /// What a node does, as Now writes it under its figure: the word with a
    /// capital, and the battery's or the car's level after it, "Charging ·
    /// 68 %", or "≈ 20 %" for a car level FTW assumes, as the car view
    /// writes it. A space when there is nothing yet, so the row keeps its
    /// height.
    static func doing(_ r: NodeReading) -> String {
        let word = r.word.prefix(1).uppercased() + r.word.dropFirst()
        guard let level = r.levelPct else { return word.isEmpty ? " " : word }
        let pct = (r.levelAssumed ? "≈\u{00A0}" : "") + AppWords.percent(level)
        return word.isEmpty ? pct : "\(word) · \(pct)"
    }

    /// "2 min ago", or that the box cannot say.
    static func age(_ f: NodeFreshness) -> String {
        if f.srcState == .never { return L("no reading") }
        guard let ms = f.ageMs else { return L("not live") }
        return PowerFormat.age(ms)
    }

    /// What VoiceOver reads for a node: the figure, the direction, how
    /// full, and whether it is live.
    static func spoken(_ r: NodeReading) -> String {
        var parts = [String]()
        if let w = r.watts { parts.append(AppWords.power(w)) }
        parts.append(r.word)
        if let level = r.levelPct {
            parts.append(r.levelAssumed ? NodeWords.format("about %@", AppWords.percent(level)) : AppWords.percent(level))
        }
        parts.append(r.freshness.live ? L("live") : age(r.freshness))
        return parts.joined(separator: ", ")
    }
}
