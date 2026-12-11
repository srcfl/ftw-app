import FTWKit
import SwiftUI

/// A new box beside the phone, from the moment it is found: light gathers, a
/// fine ring draws itself closed, and the mark rises inside it. Slow and
/// quiet on purpose. Nothing bounces, nothing flashes.
struct NearbyHero: View {
    let box: NearbyBox
    let connecting: Bool
    /// The box was on show a moment ago: it stands as it settled.
    var arrived = false

    @Environment(\.accessibilityReduceMotion) private var still
    /// When the box came on show. The mark draws from this moment; the
    /// distant past is a mark that has long settled.
    @State private var born = Date.distantPast
    @State private var worded = false
    @State private var closed = false

    var body: some View {
        VStack(spacing: 26) {
            NearbyMark(born: born, connecting: connecting, still: still)
                .frame(width: 244, height: 244)
            words
        }
        .frame(maxWidth: .infinity)
        .padding(.bottom, 8)
        // One soft touch, as the ring closes.
        .sensoryFeedback(.impact(flexibility: .soft, intensity: 0.8), trigger: closed) { _, now in now }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("pair.nearby")
        .task { await arrive() }
    }

    private var words: some View {
        VStack(spacing: 10) {
            Text(L("FTW box found"))
                .font(.title.weight(.semibold))
                .tracking(worded ? 0.2 : 2.4)
                .foregroundStyle(Theme.fg)
                .blur(radius: worded ? 0 : 7)
                .opacity(worded ? 1 : 0)
                .animation(still ? nil : .easeOut(duration: 0.9), value: worded)
                .accessibilityAddTraits(.isHeader)
            Text(box.name)
                .font(Theme.mono(.footnote, weight: .medium))
                .tracking(1.6)
                .foregroundStyle(Theme.fgMuted)
                .opacity(worded ? 1 : 0)
                .animation(still ? nil : .easeOut(duration: 0.7).delay(0.35), value: worded)
            Text(connecting ? L("Connecting…") : L("Right beside you and ready to connect."))
                .font(.callout)
                .foregroundStyle(Theme.fgDim)
                .multilineTextAlignment(.center)
                .contentTransition(.opacity)
                .opacity(worded ? 1 : 0)
                .animation(still ? nil : .easeOut(duration: 0.7).delay(0.55), value: worded)
        }
    }

    /// The words follow the mark: they come as the ring is nearly round, and
    /// the touch lands as it closes.
    private func arrive() async {
        guard !worded else { return }
        if still || arrived {
            worded = true
            return
        }
        born = Date()
        try? await Task.sleep(for: .milliseconds(950))
        worded = true
        try? await Task.sleep(for: .milliseconds(300))
        closed = true
    }
}

/// The mark, drawn by its age in seconds:
///
///     0.0  light gathers behind it
///     0.15 a hairline ring starts at the top and draws itself round
///     0.7  the disc rises inside the ring, then the bolt on it
///     1.25 the ring closes
///     1.35 one glint crosses the disc
///     1.6  it rests: the light breathes, and a faint ring leaves now and then
///
/// While the box hands over its link, a point of light travels the ring.
private struct NearbyMark: View {
    let born: Date
    let connecting: Bool
    let still: Bool

    var body: some View {
        TimelineView(.animation(minimumInterval: PowerState.shared.lowPower ? 1.0 / 20 : nil, paused: still)) { tick in
            Canvas { context, size in
                var age = still ? 60 : tick.date.timeIntervalSince(born)
                #if DEBUG
                // `-FTWNearbyFrame 0.9` holds the mark at one age, for a
                // screenshot of that moment.
                let held = UserDefaults.standard.double(forKey: "FTWNearbyFrame")
                if held > 0 { age = held }
                #endif
                MarkDrawing(connecting: connecting, still: still)
                    .draw(&context, size, age: age, clock: tick.date.timeIntervalSinceReferenceDate)
            }
        }
        .accessibilityHidden(true)
    }
}

/// What the mark looks like at one age. A plain value, so the canvas may
/// draw it from wherever it draws.
private struct MarkDrawing: Sendable {
    let connecting: Bool
    let still: Bool

    func draw(_ context: inout GraphicsContext, _ size: CGSize, age: Double, clock: Double) {
        let centre = CGPoint(x: size.width / 2, y: size.height / 2)
        let reach = min(size.width, size.height) / 2
        let ringRadius = reach * 0.52
        let discRadius = reach * 0.37

        light(&context, centre, reach, age: age, clock: clock)
        if age > 1.6, !still { leaving(&context, centre, from: ringRadius, to: reach, age: age) }
        ring(&context, centre, ringRadius, age: age, clock: clock)
        disc(&context, centre, discRadius, age: age)
    }

    /// Light gathers behind the mark, then breathes.
    private func light(_ context: inout GraphicsContext, _ centre: CGPoint, _ reach: CGFloat, age: Double, clock: Double) {
        let dawn = Ease.out(age / 1.2)
        let breath = still ? 0 : sin(clock * 2 * .pi / 5.2) * 0.07
        let glow = Gradient(stops: [
            .init(color: Theme.solar.opacity(0.30 * dawn * (1 + breath)), location: 0),
            .init(color: Theme.solar.opacity(0.11 * dawn), location: 0.48),
            .init(color: Theme.solar.opacity(0), location: 1),
        ])
        context.fill(circle(centre, reach), with: .radialGradient(glow, center: centre, startRadius: 0, endRadius: reach))
    }

    /// Now and then one faint ring leaves the mark and fades on its way.
    private func leaving(_ context: inout GraphicsContext, _ centre: CGPoint, from inner: CGFloat, to outer: CGFloat, age: Double) {
        let out = ((age - 1.6) / 4.4).truncatingRemainder(dividingBy: 1)
        let radius = inner + (outer - inner) * Ease.out(out)
        context.stroke(circle(centre, radius), with: .color(Theme.solar.opacity(0.22 * (1 - out))), lineWidth: 1)
    }

    /// The ring draws itself from the top, clockwise, behind a point of
    /// light. Closed, the point fades; while connecting it travels the ring.
    private func ring(_ context: inout GraphicsContext, _ centre: CGPoint, _ radius: CGFloat, age: Double, clock: Double) {
        let drawn = Ease.inOut((age - 0.15) / 1.1)
        guard drawn > 0 else { return }
        var arc = Path()
        arc.addArc(center: centre, radius: radius, startAngle: .degrees(-90), endAngle: .degrees(-90 + 360 * drawn), clockwise: false)
        context.stroke(arc, with: .color(Theme.solar.opacity(0.92)), style: StrokeStyle(lineWidth: 1.25, lineCap: .round))

        let travelling = connecting && drawn >= 1 && !still
        let turn = travelling ? (clock / 1.7).truncatingRemainder(dividingBy: 1) : drawn
        let lit = travelling ? 1 : (drawn < 1 ? 1 : max(0, 1 - (age - 1.25) / 0.6))
        guard lit > 0, !still else { return }
        let angle = (-90 + 360 * turn) * .pi / 180
        let head = CGPoint(x: centre.x + radius * cos(angle), y: centre.y + radius * sin(angle))
        context.drawLayer { layer in
            layer.addFilter(.blur(radius: 5))
            layer.fill(circle(head, 5), with: .color(Theme.solar.opacity(0.9 * lit)))
        }
        context.fill(circle(head, 1.8), with: .color(Theme.fg.opacity(lit)))
    }

    /// The disc rises inside the ring, the bolt on it, and one glint crosses.
    private func disc(_ context: inout GraphicsContext, _ centre: CGPoint, _ full: CGFloat, age: Double) {
        let risen = Ease.out((age - 0.7) / 0.85)
        guard risen > 0 else { return }
        let radius = full * (0.93 + 0.07 * risen)
        let face = circle(centre, radius)

        context.drawLayer { layer in
            layer.addFilter(.blur(radius: 16))
            layer.fill(circle(centre, radius * 1.04), with: .color(Theme.solar.opacity(0.32 * risen)))
        }
        // A pearl: the ink, a little deeper toward the lower right.
        context.fill(face, with: .linearGradient(
            Gradient(colors: [Theme.fg.opacity(risen), Theme.fgDim.opacity(risen)]),
            startPoint: CGPoint(x: centre.x - radius * 0.6, y: centre.y - radius),
            endPoint: CGPoint(x: centre.x + radius, y: centre.y + radius * 1.3)
        ))

        let inked = Ease.out((age - 0.95) / 0.7)
        if inked > 0 {
            var bolt = context.resolve(Image(systemName: "bolt.fill"))
            bolt.shading = .color(Theme.onAccent.opacity(inked))
            let height = radius * 0.94
            let width = height * bolt.size.width / max(bolt.size.height, 1)
            let rise = 5 * (1 - inked)
            context.draw(bolt, in: CGRect(x: centre.x - width / 2, y: centre.y - height / 2 + rise, width: width, height: height))
        }

        let sweep = (age - 1.35) / 0.95
        if sweep > 0, sweep < 1, !still {
            context.drawLayer { layer in
                layer.clip(to: face)
                let x = centre.x - radius * 1.7 + radius * 3.4 * Ease.inOut(sweep)
                let half = radius * 0.34
                let lean = radius * 0.5
                var band = Path()
                band.move(to: CGPoint(x: x - half + lean, y: centre.y - radius))
                band.addLine(to: CGPoint(x: x + half + lean, y: centre.y - radius))
                band.addLine(to: CGPoint(x: x + half - lean, y: centre.y + radius))
                band.addLine(to: CGPoint(x: x - half - lean, y: centre.y + radius))
                band.closeSubpath()
                let sheen = Gradient(colors: [Theme.solar.opacity(0), Theme.solar.opacity(0.42), Theme.solar.opacity(0)])
                layer.fill(band, with: .linearGradient(sheen, startPoint: CGPoint(x: x - half, y: centre.y), endPoint: CGPoint(x: x + half, y: centre.y)))
            }
        }
    }

    private func circle(_ centre: CGPoint, _ radius: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: centre.x - radius, y: centre.y - radius, width: radius * 2, height: radius * 2))
    }
}

/// How a part of the mark moves from 0 to 1: it slows into place.
private enum Ease {
    static func out(_ x: Double) -> Double {
        let t = min(max(x, 0), 1)
        return 1 - pow(1 - t, 3)
    }

    static func inOut(_ x: Double) -> Double {
        let t = min(max(x, 0), 1)
        return t < 0.5 ? 4 * t * t * t : 1 - pow(-2 * t + 2, 3) / 2
    }
}

/// The quiet line while the phone looks, or why it cannot.
struct NearbyLooking: View {
    let trouble: NearbyTrouble?
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        if let trouble {
            // No Bluetooth at all is nothing the owner can act on.
            if trouble != .unsupported { Hint(trouble.help) }
        } else {
            HStack(spacing: 8) {
                Image(systemName: "dot.radiowaves.left.and.right")
                    .symbolEffect(.variableColor.iterative, options: .repeating, isActive: !still)
                    .foregroundStyle(Theme.solar)
                    .accessibilityHidden(true)
                Text(L("Looking for a new box near you"))
                    .font(.footnote)
                    .foregroundStyle(Theme.fgDim)
            }
            .accessibilityIdentifier("pair.looking")
        }
    }
}
