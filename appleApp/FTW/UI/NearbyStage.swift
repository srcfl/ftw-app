import FTWKit
import SwiftUI

/// The pairing screen's one drawing: the phone looking for a new box beside
/// it, and the box from the moment it is found. Light gathers, a fine ring
/// draws itself closed, and the mark rises inside it. Slow and quiet on
/// purpose. Nothing bounces, nothing flashes.
///
/// The mark keeps its place whatever the words under it say: the words of a
/// found box hold their room from the start, so a box that comes on show
/// moves nothing.
struct NearbyStage: View {
    /// The box on show, when one is.
    let box: NearbyBox?
    /// The phone is looking. Before the owner asked it to, and after a look
    /// that saw no box, it is not: the stage is the start.
    let looking: Bool
    /// The owner chose a box on iOS's card and the phone is reaching it.
    var reaching = false
    /// The box on show is handing over its link.
    let connecting: Bool
    /// Why Bluetooth cannot look, when it cannot.
    let trouble: NearbyTrouble?
    /// What the box needs now, in place of "ready to connect": a network,
    /// or a moment while it joins one.
    var note: String? = nil
    /// Room is short, as while the owner types a network: the mark draws
    /// smaller and the words stay.
    var compact = false
    /// The start's one action, under the mark: the owner asks for a look.
    var discover: (() -> Void)? = nil
    /// The headline over the box's name: where the setup is now.
    var title = ""
    /// What the start's action accepts, under it, with where to read it.
    var terms: (words: String, page: URL)? = nil
    /// A pairing link stands in for a box found: the same mark draws itself,
    /// and the words carry no name, since a link has none to check.
    var linked = false

    @Environment(\.accessibilityReduceMotion) private var still
    /// When the box came on show. The mark draws from this moment; the
    /// distant past is a mark that has long settled.
    @State private var born: Date?
    @State private var worded = false
    @State private var closed = false
    /// The point of light was going round when the box came on show: it
    /// fades where it stood. A box found after a look that saw none has no
    /// point to fade.
    @State private var wasSearching = false

    /// The point of light goes round: a look is under way and can see.
    private var searching: Bool { looking && trouble == nil }
    /// A box is on show: one found, or the one a link is for.
    private var shown: Bool { box != nil || linked }
    /// The start: no box, no look and nothing wrong. The mark waits, alive.
    private var waiting: Bool { !shown && !looking && trouble == nil }

    var body: some View {
        // At the start the button stands close under the ring; the light
        // around the ring takes the room between them.
        VStack(spacing: compact ? 14 : waiting ? -4 : 26) {
            NearbyMark(
                born: born,
                // Between the box coming on show and its first frame the
                // point stays where it was.
                looking: !shown ? searching : born == nil && wasSearching,
                idle: waiting,
                handsOver: wasSearching, connecting: connecting, still: still
            )
            // Small enough while the owner types that a reason of two lines
            // and the other ways still stand above the action and the keys.
            .frame(width: compact ? 104 : 244, height: compact ? 104 : 244)
            .animation(still ? nil : Theme.spring, value: compact)
            ZStack(alignment: .top) {
                found
                if !shown {
                    quiet
                        .id(wait)
                        .transition(.opacity)
                }
            }
            .animation(still ? nil : .easeOut(duration: 0.45), value: wait)
            .animation(still ? nil : .easeOut(duration: 0.45), value: box)
            .animation(still ? nil : .easeOut(duration: 0.3), value: title)
            .animation(still ? nil : .easeOut(duration: 0.3), value: note)
        }
        .frame(maxWidth: .infinity)
        // One soft touch, as the ring closes.
        .sensoryFeedback(.impact(flexibility: .soft, intensity: 0.8), trigger: closed) { _, now in now }
        .onChange(of: searching, initial: true) { _, now in
            if !shown { wasSearching = now }
        }
        .task(id: linked ? "link" : box?.id) { await arrive() }
    }

    /// How one line hands over to the next: out quickly, then in.
    private static let handOver = AnyTransition.asymmetric(
        insertion: .opacity.animation(.easeOut(duration: 0.28).delay(0.14)),
        removal: .opacity.animation(.easeIn(duration: 0.12))
    )

    /// The box, in the room its words hold from the start.
    private var found: some View {
        VStack(spacing: 10) {
            Text(title.isEmpty ? L("FTW box found") : title)
                .font(.title.weight(.semibold))
                .multilineTextAlignment(.center)
                // One headline at a time: the last is gone before the
                // next comes, so two never read over each other.
                .id(title)
                .transition(Self.handOver)
                .tracking(worded ? 0.2 : 2.4)
                .foregroundStyle(Theme.fg)
                .blur(radius: worded ? 0 : 7)
                .opacity(worded ? 1 : 0)
                .animation(still ? nil : .easeOut(duration: 0.9), value: worded)
                .accessibilityAddTraits(.isHeader)
            if !linked {
                Text(box?.name ?? " ")
                    .font(Theme.mono(.footnote, weight: .medium))
                    .tracking(1.6)
                    .foregroundStyle(Theme.fgMuted)
                    .opacity(worded ? 1 : 0)
                    .animation(still ? nil : .easeOut(duration: 0.7).delay(0.35), value: worded)
            }
            Text(note ?? " ")
                .id(note ?? "")
                .transition(Self.handOver)
                .font(.callout)
                .foregroundStyle(Theme.fgDim)
                .multilineTextAlignment(.center)
                .contentTransition(.opacity)
                .opacity(worded ? 1 : 0)
                .animation(still ? nil : .easeOut(duration: 0.7).delay(0.55), value: worded)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(linked ? "pair.offer" : "pair.nearby")
        .accessibilityHidden(!shown)
    }

    /// What the screen says while there is no box: the start, a look
    /// under way, or why Bluetooth cannot look.
    private enum Wait: Hashable {
        case looking, start, trouble(NearbyTrouble)
    }

    private var wait: Wait {
        if let trouble { return .trouble(trouble) }
        return looking ? .looking : .start
    }

    @ViewBuilder private var quiet: some View {
        switch wait {
        case .trouble(let trouble):
            line(trouble.help).accessibilityIdentifier("pair.trouble")
        case .looking:
            line(reaching ? L("Connecting to your box…") : L("Looking for your box. Keep this iPhone close to it."))
                .accessibilityIdentifier("pair.looking")
        case .start:
            if let discover {
              VStack(spacing: 0) {
                Button(action: discover) {
                    Text(L("Discover FTW box"))
                        .font(.body.weight(.semibold))
                        .padding(.horizontal, 22)
                }
                .buttonStyle(.glassProminent)
                .controlSize(.large)
                .tint(Theme.accentFill)
                .foregroundStyle(Theme.onAccent)
                .accessibilityIdentifier("pair.discover")
                if let terms {
                    Link(terms.words, destination: terms.page)
                        .font(.footnote)
                        .foregroundStyle(Theme.fgDim)
                        .multilineTextAlignment(.center)
                        .padding(.top, 14)
                        .accessibilityIdentifier("pair.terms")
                }
              }
            }
        }
    }

    private func line(_ text: String) -> some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(Theme.fgDim)
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            // Level with the headline it stands in for.
            .padding(.top, 6)
    }

    /// The words follow the mark: they come as the ring is nearly round, and
    /// the touch lands as it closes. A box that leaves takes them with it.
    private func arrive() async {
        guard shown else {
            born = nil
            worded = false
            closed = false
            return
        }
        guard !worded else { return }
        if still {
            born = .distantPast
            worded = true
            return
        }
        born = Date()
        try? await Task.sleep(for: .milliseconds(950))
        guard !Task.isCancelled else { return }
        worded = true
        try? await Task.sleep(for: .milliseconds(300))
        guard !Task.isCancelled else { return }
        closed = true
    }
}

/// The mark. At the start it waits: a soft light breathes behind the ring
/// and the bolt rests in it. While the phone looks it is the ring alone,
/// faint, and a point of light goes round it. A box draws it by its age in
/// seconds:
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
    /// When the box came on show; nil while there is none.
    let born: Date?
    let looking: Bool
    /// The start, before any look: the mark waits, breathing, the bolt in it.
    let idle: Bool
    /// The looking point fades as the box's own drawing starts.
    let handsOver: Bool
    let connecting: Bool
    let still: Bool
    /// When the start ended: what it drew fades as the look begins.
    @State private var left: Date?

    var body: some View {
        // With no box, no look under way and nothing waiting nothing
        // moves, so nothing is drawn again.
        let resting = born == nil && !looking && !idle
        TimelineView(.animation(minimumInterval: PowerState.shared.lowPower ? 1.0 / 20 : nil, paused: still || resting)) { tick in
            Canvas { context, size in
                let drawing = MarkDrawing(connecting: connecting, handsOver: handsOver, still: still)
                let clock = tick.date.timeIntervalSinceReferenceDate
                let rest = idle ? 1 : left.map { max(0, 1 - tick.date.timeIntervalSince($0) / 0.5) } ?? 0
                guard let born else { return drawing.search(&context, size, looking: looking, rest: rest, clock: clock) }
                var age = still ? 60 : tick.date.timeIntervalSince(born)
                #if DEBUG
                // `-FTWNearbyFrame 0.9` holds the mark at one age, for a
                // screenshot of that moment.
                let held = UserDefaults.standard.double(forKey: "FTWNearbyFrame")
                if held > 0 { age = held }
                #endif
                drawing.draw(&context, size, age: age, clock: clock)
            }
        }
        .accessibilityHidden(true)
        .onChange(of: idle) { was, now in
            left = was && !now ? Date() : nil
        }
    }
}

/// What the mark looks like at one age. A plain value, so the canvas may
/// draw it from wherever it draws.
private struct MarkDrawing: Sendable {
    let connecting: Bool
    let handsOver: Bool
    let still: Bool

    func draw(_ context: inout GraphicsContext, _ size: CGSize, age: Double, clock: Double) {
        let centre = CGPoint(x: size.width / 2, y: size.height / 2)
        let reach = min(size.width, size.height) / 2
        let ringRadius = reach * 0.52
        let discRadius = reach * 0.37

        light(&context, centre, reach, age: age, clock: clock)
        if age > 1.6, !still { leaving(&context, centre, from: ringRadius, to: reach, age: age) }
        track(&context, centre, ringRadius)
        // The point that was looking fades where it stood.
        if handsOver, age < Self.handover, !still {
            traveller(&context, centre, ringRadius, turn: Self.searchTurn(clock), lit: 1 - age / Self.handover)
        }
        ring(&context, centre, ringRadius, age: age, clock: clock)
        disc(&context, centre, discRadius, age: age)
    }

    /// No box yet: the ring the mark will draw on, and while the phone
    /// looks a point of light going round it with a short tail.
    func search(_ context: inout GraphicsContext, _ size: CGSize, looking: Bool, rest: Double, clock: Double) {
        let centre = CGPoint(x: size.width / 2, y: size.height / 2)
        let reach = min(size.width, size.height) / 2
        let radius = reach * 0.52
        if rest > 0 { waiting(&context, centre, reach, radius, shown: rest, clock: clock) }
        track(&context, centre, radius)
        if looking, !still { traveller(&context, centre, radius, turn: Self.searchTurn(clock), lit: 1) }
    }

    /// Before a look: the mark waits, alive. A soft light breathes behind
    /// the ring, the ring glows with it, and the bolt rests inside, dim.
    private func waiting(
        _ context: inout GraphicsContext, _ centre: CGPoint, _ reach: CGFloat, _ radius: CGFloat, shown: Double, clock: Double
    ) {
        let breath = still ? 0.5 : (sin(clock * 2 * .pi / 4.6) + 1) / 2
        let glow = Gradient(stops: [
            .init(color: Theme.solar.opacity((0.10 + 0.10 * breath) * shown), location: 0),
            .init(color: Theme.solar.opacity((0.04 + 0.03 * breath) * shown), location: 0.5),
            .init(color: Theme.solar.opacity(0), location: 1),
        ])
        context.fill(circle(centre, reach), with: .radialGradient(glow, center: centre, startRadius: 0, endRadius: reach))
        context.stroke(circle(centre, radius), with: .color(Theme.solar.opacity((0.26 + 0.32 * breath) * shown)), lineWidth: 1.25)
        var bolt = context.resolve(Image(systemName: "bolt.fill"))
        bolt.shading = .color(Theme.fg.opacity((0.55 + 0.25 * breath) * shown))
        let height = radius * 0.56
        let width = height * bolt.size.width / max(bolt.size.height, 1)
        context.draw(bolt, in: CGRect(x: centre.x - width / 2, y: centre.y - height / 2, width: width, height: height))
    }

    /// How long the looking point takes to fade once a box is found.
    private static let handover = 0.35

    /// Where the looking point is on its round: one turn in 2.6 s.
    private static func searchTurn(_ clock: Double) -> Double {
        (clock / 2.6).truncatingRemainder(dividingBy: 1)
    }

    /// The ring at rest, a hairline.
    private func track(_ context: inout GraphicsContext, _ centre: CGPoint, _ radius: CGFloat) {
        context.stroke(circle(centre, radius), with: .color(Theme.line), lineWidth: 1)
    }

    /// A point of light on the ring, a quarter turn of fading light behind
    /// it. `turn` is its place, 0 to 1 clockwise from the top.
    private func traveller(_ context: inout GraphicsContext, _ centre: CGPoint, _ radius: CGFloat, turn: Double, lit: Double) {
        let tail = 0.24
        let headAngle = -90 + 360 * turn
        let tailAngle = headAngle - 360 * tail
        var arc = Path()
        arc.addArc(center: centre, radius: radius, startAngle: .degrees(tailAngle), endAngle: .degrees(headAngle), clockwise: false)
        let fade = Gradient(stops: [
            .init(color: Theme.solar.opacity(0), location: 0),
            .init(color: Theme.solar.opacity(0.9 * lit), location: tail),
            .init(color: Theme.solar.opacity(0.9 * lit), location: 1),
        ])
        context.stroke(
            arc, with: .conicGradient(fade, center: centre, angle: .degrees(tailAngle)),
            style: StrokeStyle(lineWidth: 1.25, lineCap: .butt)
        )
        point(&context, at: headAngle, centre, radius, lit: lit)
    }

    /// The point of light itself: a soft glow and a bright core.
    private func point(_ context: inout GraphicsContext, at degrees: Double, _ centre: CGPoint, _ radius: CGFloat, lit: Double) {
        let angle = degrees * .pi / 180
        let head = CGPoint(x: centre.x + radius * cos(angle), y: centre.y + radius * sin(angle))
        context.drawLayer { layer in
            layer.addFilter(.blur(radius: 5))
            layer.fill(circle(head, 5), with: .color(Theme.solar.opacity(0.9 * lit)))
        }
        context.fill(circle(head, 1.8), with: .color(Theme.fg.opacity(lit)))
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
        point(&context, at: -90 + 360 * turn, centre, radius, lit: lit)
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
