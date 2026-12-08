import FTWKit
import os
import SwiftUI

/// The car's clock at the top of the Charging tab (HannesB's design,
/// Fredrik, 5 Dec 2026). Its time is the plan dial's: twelve hours a turn
/// with the same scale, figures, hand at now and "+12 H", and the same price
/// ring in three inks (`PlanDialFace` over a dial of the prices alone). On
/// that face the car's planned charge is one band, a quarter at a time,
/// stronger with more power; inside it the car's level is a ring read as
/// percent from twelve, with the goal marked on it and the level the box
/// expects at the plan's end dashed. The middle says the level, the power
/// now and what the car does, or under a finger what the plan does then.
///
/// As the drawing has it (`design/laddning.dc.html`, 6 Dec 2026, which goes
/// before the earlier "a plan never glows"): the planned charge is a band
/// with a glow under it, from the car's blue to the sun's gold by the level
/// the plan has reached, and a light box over each quarter. There is no level
/// ring and no goal to drag on the clock: the departure is a gold pin on the
/// rim with the level the plan reaches then, and the goal is set on its own
/// card. Only a charge the box confirms live pulses in the middle.
///
/// A finger on the ring reads the plan a quarter at a time, as on the plan
/// dial, but the car's clock does not wind on past its twelve hours. A
/// finger on the goal's mark drags the goal round the level ring in steps
/// of five, and the lift sends one command.
struct CarDialCard: View {
    static let most: CGFloat = 400

    let dial: CarDial
    /// The car's level now, in percent, and whether FTW guessed it.
    let levelPct: Double?
    let guessed: Bool
    /// The goal's level, nil without one or for a goal to the car's limit.
    let goalPct: Double?
    let now: CarDial.Now
    /// When the goal is due, "07:00".
    let goalAt: String?
    /// Where the plan takes the level by then, for "20 → 80 %" over the
    /// figure; nil without a goal the plan works to.
    var endPct: Double? = nil
    /// The most the plan reaches by the goal's time, when that falls short
    /// of the goal (the box's shortfall).
    var short: (reachPct: Double, at: String)? = nil
    /// When the car is to leave, which the clock marks if it falls in these twelve hours.
    var departMs: Double? = nil
    /// The car's power now, and whether the box confirms it live.
    let watts: Double?
    let live: Bool
    /// Optional second car's charging plan and filter toggle when two cars are plugged in.
    var otherDial: CarDial? = nil
    var otherName: String? = nil
    var showOther: Binding<Bool>? = nil
    /// The goal moved on the clock, on lift; nil where it may not move.
    let setGoal: ((Double) -> Void)?
    @Binding var holds: Bool
    let touch: DialTouch

    @State private var scrub = ScrubModel()
    @State private var finger = CarFinger()
    /// The goal as a finger drags it, before the lift sends it.
    @State private var dragged: Double?
    @State private var spoken: Int?

    var body: some View {
        // The touch's handlers outlive this body, as on the plan's dial:
        // they read the clock, the goal and its lift from the finger,
        // which each body brings up to date, so a car that loads after the
        // tab appears is the one a drag sets.
        let _ = finger.keep(dial: dial, goalPct: goalPct, setGoal: nil)
        let goal = dragged ?? goalPct
        ZStack {
            PlanDialFace(dial: dial.time, carClock: true)
                .equatable()
            CarDialFace(dial: dial, otherDial: showOther?.wrappedValue == true ? otherDial : nil, levelPct: levelPct, guessed: guessed, goalPct: goal, departMs: departMs, endPct: endPct, isShort: short != nil)
                .equatable()
            if live, now == .charging { CentrePulse() }
            CarHand(dial: dial, model: scrub)
            CarCentre(dial: dial, model: scrub, spoken: spoken, levelPct: levelPct, guessed: guessed, endPct: endPct, now: now, goalAt: goalAt, short: short, watts: watts, live: live)
        }
        .aspectRatio(1, contentMode: .fit)
        .frame(maxWidth: Self.most)
        .frame(maxWidth: .infinity)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { finger.frame = $0 }
        .onAppear {
            touch.take(finger, changed: { value in
                if finger.startAt != value.startLocation {
                    end()
                    start(value)
                }
                move(value)
            }, ended: { end() })
        }
        .onDisappear {
            touch.release(finger)
            end()
        }
        .sensoryFeedback(.selection, trigger: dragged)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(CarDial.title)
        .accessibilityValue(spokenValue)
        .accessibilityHint(L("Swipe up or down to move an hour."))
        .accessibilityAdjustableAction { step($0) }
        .accessibilityIdentifier("car.dial")
        .overlay(alignment: .bottomTrailing) {
            if let otherName, let showOther {
                CarRingFilter(name: otherName, isOn: showOther)
            }
        }
        #if DEBUG
        .task { await autoScrub() }
        .task { await autoDrag() }
        #endif
    }

    // MARK: The finger

    private var side: CGFloat { min(finger.frame.width, finger.frame.height) }
    private var centre: CGPoint { CGPoint(x: finger.frame.width / 2, y: finger.frame.height / 2) }

    private func local(_ p: CGPoint) -> CGPoint {
        CGPoint(x: p.x - finger.frame.minX, y: p.y - finger.frame.minY)
    }

    /// Where the goal's mark sits in the dial's frame.
    private func goalPoint(_ pct: Double) -> CGPoint {
        let a = pct / 100 * 2 * .pi
        let r = side * CarDialFace.level / 420
        return CGPoint(x: centre.x + r * sin(a), y: centre.y - r * cos(a))
    }

    private func knobPoint() -> CGPoint {
        let g = DialGeometry(side: side, size: .app, rings: 0)
        let d = (finger.dial ?? dial).time
        return g.point(d.angle(quarter: scrub.index ?? 0), g.handTo)
    }

    private func start(_ v: DragGesture.Value) {
        finger.startAt = v.startLocation
        finger.startMs = ProcessInfo.processInfo.systemUptime * 1000
        finger.decision = nil
        finger.goal = false
        let at = local(v.startLocation)
        guard v.startLocation.x >= EdgeRule.edge else {
            finger.decision = .pass
            return
        }
        // The goal's mark or the drag pin takes the finger at once.
        if finger.setGoal != nil, let goalPct = finger.goalPct, hypot(at.x - goalPoint(goalPct).x, at.y - goalPoint(goalPct).y) <= max(22, side * 0.06) {
            finger.goal = true
            finger.decision = .scrub
            holds = true
            dragged = goalPct
            return
        }
        if side > 0, hypot(at.x - knobPoint().x, at.y - knobPoint().y) <= max(26, side * 0.08) {
            finger.last = at
            decide(.scrub, at: at)
            return
        }
        let r = hypot(at.x - centre.x, at.y - centre.y)
        guard r >= side * 0.26, r <= side / 2 else {
            finger.decision = .pass
            return
        }
        finger.hold = Task {
            try? await Task.sleep(for: .milliseconds(Int(RingIntent.holdMs)))
            guard !Task.isCancelled else { return }
            rested()
        }
    }

    private func move(_ v: DragGesture.Value) {
        let at = local(v.location)
        finger.last = at
        if finger.goal {
            drag(at)
            return
        }
        guard finger.decision == nil else {
            if finger.decision == .scrub { follow(at) }
            return
        }
        let ms = ProcessInfo.processInfo.systemUptime * 1000
        decide(RingIntent.decide(start: local(v.startLocation), now: at, centre: centre, heldMs: ms - (finger.startMs ?? ms)), at: at)
    }

    private func rested() {
        guard finger.decision == nil, let at = finger.last else { return }
        decide(.scrub, at: at)
    }

    private func decide(_ decision: RingIntent.Decision?, at p: CGPoint) {
        guard let decision else { return }
        finger.decision = decision
        finger.hold?.cancel()
        if decision == .scrub {
            holds = true
            follow(p)
        }
    }

    private func end() {
        guard finger.startMs != nil else { return }
        let mine = finger.decision == .scrub
        finger.hold?.cancel()
        finger.hold = nil
        finger.startAt = nil
        finger.startMs = nil
        finger.decision = nil
        finger.last = nil
        if finger.goal {
            finger.goal = false
            if let dragged, dragged != finger.goalPct { finger.setGoal?(dragged) }
            withAnimation(Theme.spring) { dragged = nil }
        }
        if mine, holds { holds = false }
        if mine, scrub.isDown { withAnimation(Theme.spring) { scrub.lift() } }
    }

    private func follow(_ p: CGPoint) {
        guard side > 0 else { return }
        let dial = finger.dial ?? dial
        let i = dial.index(x: p.x - centre.x, y: p.y - centre.y)
        guard i != scrub.index else { return }
        scrub.move(to: i, landmark: i == dial.next)
    }

    /// The goal round the level ring, in steps of five from 10 to 100; past
    /// twelve it stays at the end it came from.
    private func drag(_ p: CGPoint) {
        var a = atan2(Double(p.x - centre.x), Double(centre.y - p.y))
        if a < 0 { a += 2 * .pi }
        var pct = a / (2 * .pi) * 100
        let was = dragged ?? finger.goalPct ?? 50
        if was > 75, pct < 25 { pct = 100 }
        if was < 25, pct > 75 { pct = 10 }
        let next = min(100, max(10, (pct / 5).rounded() * 5))
        if next != dragged { dragged = next }
    }

    // MARK: VoiceOver

    private func step(_ direction: AccessibilityAdjustmentDirection) {
        let at = spoken ?? 0
        switch direction {
        case .increment: spoken = min(dial.quarters.count - 1, at + 4)
        case .decrement: spoken = max(0, at - 4)
        @unknown default: return
        }
    }

    private var spokenValue: String {
        if let spoken { return dial.spoken(spoken) }
        let rows = dial.rest(now, goalAt: goalAt, short: short).map { "\($0.label) \($0.text)".lowercased() }
        return ([CarDial.level(levelPct, guessed: guessed, endPct: endPct).lowercased()] + rows).joined(separator: ", ")
    }

    #if DEBUG
    /// With `-FTWDialScrub YES`, a finger goes once round the ring and
    /// back, through the path a touch takes, for recordings.
    private func autoScrub() async {
        guard UserDefaults.standard.bool(forKey: "FTWDialScrub") else { return }
        try? await Task.sleep(for: .seconds(2))
        let began = ContinuousClock.now
        let r = side * 0.33
        while ContinuousClock.now - began < .seconds(10) {
            let t = (ContinuousClock.now - began) / .milliseconds(5_000)
            let along = t < 1 ? t : 2 - t
            let a = (finger.dial ?? dial).time.seam + 0.01 + along * 2 * .pi * 0.98
            follow(CGPoint(x: centre.x + r * sin(a), y: centre.y - r * cos(a)))
            try? await Task.sleep(for: .milliseconds(8))
        }
        withAnimation(Theme.spring) { scrub.lift() }
    }

    /// With `-FTWGoalDrag 90`, a finger takes the goal's mark to 90 % in
    /// steps of five, holds it four seconds and lets go, as a touch does.
    private func autoDrag() async {
        let target = UserDefaults.standard.double(forKey: "FTWGoalDrag")
        guard target > 0 else { return }
        try? await Task.sleep(for: .seconds(2))
        guard finger.setGoal != nil, let from = finger.goalPct else { return }
        holds = true
        var at = from
        while at != target {
            at = target > at ? min(target, at + 5) : max(target, at - 5)
            dragged = at
            try? await Task.sleep(for: .milliseconds(150))
        }
        try? await Task.sleep(for: .seconds(4))
        if at != finger.goalPct { finger.setGoal?(at) }
        withAnimation(Theme.spring) { dragged = nil }
        holds = false
    }
    #endif
}

/// The finger's touch and where the dial sits: a plain reference, so a
/// touch or a scroll writes nothing SwiftUI watches.
@MainActor
private final class CarFinger {
    var startAt: CGPoint?
    var startMs: Double?
    var decision: RingIntent.Decision?
    var last: CGPoint?
    var hold: Task<Void, Never>?
    /// The touch holds the goal's mark.
    var goal = false
    var frame: CGRect = .zero
    /// The clock, the goal and its lift as the last body had them.
    private(set) var dial: CarDial?
    private(set) var goalPct: Double?
    private(set) var setGoal: ((Double) -> Void)?

    func keep(dial: CarDial, goalPct: Double?, setGoal: ((Double) -> Void)?) {
        self.dial = dial
        self.goalPct = goalPct
        self.setGoal = setGoal
    }
}

/// The car's marks on the plan dial's face: its planned charge as one band
/// on the battery's track, and inside it the level ring with what the box
/// expects dashed on from it. Still paths; a finger never redraws them.
struct CarDialFace: View, Equatable {
    /// The level ring's middle and width, in the drawing's 420 units: over
    /// the sun's track, which the car's clock leaves empty.
    static let level: CGFloat = 113
    static let levelWidth: CGFloat = 10

    let dial: CarDial
    var otherDial: CarDial? = nil
    let levelPct: Double?
    let guessed: Bool
    let goalPct: Double?
    var departMs: Double? = nil
    var endPct: Double? = nil
    var isShort = false
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.colorScheme) private var scheme

    nonisolated static func == (a: Self, b: Self) -> Bool {
        a.dial == b.dial && a.otherDial == b.otherDial && a.levelPct == b.levelPct && a.guessed == b.guessed && a.goalPct == b.goalPct && a.departMs == b.departMs && a.endPct == b.endPct && a.isShort == b.isShort
    }

    var body: some View {
        GeometryReader { geo in
            let g = DialGeometry(side: min(geo.size.width, geo.size.height), size: .app)
            let light = scheme == .light
            // A ghost in the dark; its whole hue on a light ground, as the
            // plan's band (Fredrik, 29 Nov 2026: "mer färg").
            let plan = 1.0
            ZStack {
                CarBand(dial: dial, g: g, light: light, from: levelPct ?? 0)
                    .mask(CarTurnFade(dial: dial.time))
                if let otherDial, !otherDial.runs.isEmpty {
                    OtherCarBand(dial: otherDial, g: g)
                        .mask(CarTurnFade(dial: otherDial.time))
                }
                departure(g)
            }
            .frame(width: g.side, height: g.side)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
        .accessibilityHidden(true)
    }

    /// The departure: a gold pin from 126 to 152, a dot of 4.5 on the rim at
    /// 160, and inside it the level the plan reaches by then at 13 pt/700
    /// (`depPin`, `depX`, `depLv` in the drawing), orange when it falls short.
    @ViewBuilder private func departure(_ g: DialGeometry) -> some View {
        let t = dial.time
        if let ms = departMs, ms > t.nowMs, ms < t.nowMs + 12 * 3_600_000 {
            let a = t.angle(ms)
            Path { p in
                p.move(to: g.point(a, 126 * g.u))
                p.addLine(to: g.point(a, 152 * g.u))
            }
            .stroke(Theme.solar, style: StrokeStyle(lineWidth: max(1.5, 2.5 * g.u), lineCap: .round))
            Circle().fill(Theme.solar)
                .overlay(Circle().stroke(Theme.ground, lineWidth: max(1, 2 * g.u)))
                .frame(width: 9 * g.u, height: 9 * g.u)
                .position(g.point(a, 160 * g.u))
            if let endPct {
                Text("\(Int(endPct.rounded())) %")
                    .font(.system(size: 13 * g.u, weight: .bold).monospacedDigit())
                    .foregroundStyle(isShort ? Theme.warn : Theme.solar)
                    .position(g.point(a, 113 * g.u))
            }
        }
    }
}

/// The car's planned charge round the turn. The band takes its colour
/// from the level the plan reaches: the blue of the level now to the sun's
/// gold at the level at the plan's end, as the drawing has it; a plan with
/// no level estimate stays the blue. Over it, a light box per quarter,
/// stronger with the power planned in it: 8 % at nothing, 50 % at the most
/// (HannesB's design). Its own view, so the type checker sees it apart.
private struct CarBand: View {
    let dial: CarDial
    let g: DialGeometry
    let light: Bool
    let from: Double

    private var top: Double { max(dial.endPct ?? from, from + 1) }

    private func levelHue(_ i: Int) -> Color {
        guard i < dial.quarters.count, let l = dial.quarters[i].levelPct else { return Theme.planCarLow }
        return Theme.planCarLow.mix(with: Theme.solar, by: min(1, max(0, (l - from) / (top - from))))
    }

    var body: some View {
        ZStack {
            ForEach(dial.runs, id: \.first) { run in
                band(run)
            }
            ForEach(dial.runs, id: \.first) { run in
                ForEach(Array(run.first...run.last), id: \.self) { i in
                    if i < dial.quarters.count { box(i) }
                }
            }
        }
    }

    private func band(_ run: PlanStrip.Run<Bool>) -> some View {
        let extend = run.first == run.last ? 0.03 * 2 * .pi / 12 : 0
        let (path, from, to) = g.capped(dial.time, run, radius: g.band, width: g.bandWidth, pad: extend)
        let shading = g.shade(dial.time, run.first, run.last, from: from, to: to) { levelHue($0) }
        let stroke = StrokeStyle(lineWidth: g.bandWidth, lineCap: .round, lineJoin: .round)
        // The drawing's glow (`pgw`): the band blurred 5.5 at 0.55 under itself.
        return ZStack {
            path.stroke(shading, style: stroke)
                .blur(radius: light ? 0 : 5.5 * g.u)
                .opacity(0.55)
            path.stroke(shading, style: stroke)
        }
    }

    private func box(_ i: Int) -> some View {
        let span = dial.time.span(i, i)
        let trim = 0.022 * 2 * .pi / 12
        let a = max(span.lowerBound + trim, DialGeometry.gap), b = min(span.upperBound - trim, 2 * .pi - DialGeometry.gap)
        let share = min(1, dial.quarters[i].w / dial.fullW)
        let ink: Color = light ? Theme.ground : Theme.ink
        return Group {
            if b - a > 0.02 * 2 * .pi / 12 {
                g.arc(from: dial.time.seam + a, to: dial.time.seam + b, radius: g.band)
                    .stroke(ink.opacity(0.06 + 0.28 * share), style: StrokeStyle(lineWidth: max(2, g.bandWidth - 3 * g.u), lineCap: .butt, lineJoin: .round))
            }
        }
    }
}

/// The plan dial's fade over the turn's last three hours, for the car's
/// band: sharp at the hand, faint where the twelve hours end.
private struct CarTurnFade: View {
    let dial: PlanDial

    var body: some View {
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
    }
}

/// The level ring's glow while the box confirms the car draws power live:
/// in the dark a blurred copy of the lit arc that breathes, still under
/// Reduce Motion; none in light, with Reduce Transparency, or once the
/// stream goes quiet.
private struct LevelGlow: View {
    let pct: Double
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        if scheme == .dark, !reduceTransparency {
            TimelineView(.animation(minimumInterval: 1 / 30, paused: reduceMotion)) { t in
                let phase = reduceMotion ? 1 : 0.65 + 0.35 * sin(t.date.timeIntervalSinceReferenceDate * .pi)
                GeometryReader { geo in
                    let g = DialGeometry(side: min(geo.size.width, geo.size.height), size: .app)
                    g.arc(from: 0, to: max(0.02, min(1, pct / 100)) * 2 * .pi, radius: CarDialFace.level * g.u)
                        .stroke(Theme.car.opacity(0.8 * phase), style: StrokeStyle(lineWidth: CarDialFace.levelWidth * g.u * 1.6, lineCap: .round, lineJoin: .round))
                        .blur(radius: 6 * g.u)
                        .frame(width: g.side, height: g.side)
                        .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
                }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
    }
}

/// The blue pulse in the middle while the car charges live (HannesB's
/// design): a soft disc of the battery's blue starts small at the centre,
/// swells out over three seconds and fades, and begins again. It is faint
/// at first, strongest a tenth of the way out and gone by 45 %. Under
/// Reduce Motion it stands still at 35 %; with Reduce Transparency it is
/// not drawn.
private struct CentrePulse: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    /// The seconds one pulse takes.
    static let period: Double = 3

    /// The disc's size, against its resting radius, and its opacity, at `x`
    /// (0 to 1) of a pulse: 0.6 to 5.6 times, eased out; opacity from 0 up
    /// to 0.6 at a tenth, down to 0 at 45 %, and 0 after.
    static func frame(_ x: Double) -> (scale: Double, opacity: Double) {
        let e = 1 - pow(1 - x, 3)
        let u = min(1, x / 0.65)
        let o = x < 0.65 ? 0.55 * pow(sin(.pi * u), 1.4) : 0
        return (0.65 + 4.0 * e, o)
    }

    var body: some View {
        if !reduceTransparency {
            TimelineView(.animation(minimumInterval: PowerState.shared.lowPower ? 1.0 / 20 : nil, paused: reduceMotion)) { t in
                let x = t.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: Self.period) / Self.period
                let f = reduceMotion ? (scale: 1.4, opacity: 0.35) : Self.frame(x)
                GeometryReader { geo in
                    let g = DialGeometry(side: min(geo.size.width, geo.size.height), size: .app)
                    let r = 34 * g.u * f.scale
                    Circle()
                        .fill(RadialGradient(
                            stops: [
                                .init(color: Theme.stores.opacity(0.48), location: 0),
                                .init(color: Theme.stores.opacity(0.18), location: 0.42),
                                .init(color: Theme.stores.opacity(0), location: 1),
                            ],
                            center: .center,
                            startRadius: 0,
                            endRadius: max(1, r)
                        ))
                        .frame(width: 2 * r, height: 2 * r)
                        .opacity(f.opacity)
                        .blendMode(.plusLighter)
                        .position(g.centre)
                        .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
                }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
    }
}

/// The goal's mark on the level ring: its figure in a small pill, larger
/// while a finger drags it.
private struct GoalBadge: View {
    let pct: Double
    let dragging: Bool

    var body: some View {
        GeometryReader { geo in
            let g = DialGeometry(side: min(geo.size.width, geo.size.height), size: .app)
            Text(verbatim: "\(Int(pct.rounded()))")
                .font(.system(size: g.label * 0.95, weight: .bold, design: .monospaced))
                .foregroundStyle(Theme.ink)
                .padding(.horizontal, 5 * g.u)
                .padding(.vertical, 2 * g.u)
                .background(Capsule().fill(Theme.ground))
                .overlay(Capsule().stroke(Theme.ink, lineWidth: max(1, 1.5 * g.u)))
                .fixedSize()
                .scaleEffect(dragging ? 1.25 : 1)
                .position(g.point(pct / 100 * 2 * .pi, CarDialFace.level * g.u))
                .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
                .animation(Theme.spring, value: dragging)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// The hand and the quarter under a finger, apart from the face.
private struct CarHand: View {
    let dial: CarDial
    let model: ScrubModel

    var body: some View {
        PlanDialHand(dial: dial.time, selected: model.index)
            .sensoryFeedback(.selection, trigger: model.ticks)
            .sensoryFeedback(.impact(weight: .light), trigger: model.bumps)
    }
}

/// The middle, on the plan dial's dark disc: the car's level in mono, the
/// power now as the figure, and two lines on what the car does now and
/// next. Under a finger: the price and the time of that quarter, and what
/// the plan does then.
private struct CarCentre: View {
    let dial: CarDial
    let model: ScrubModel
    let spoken: Int?
    let levelPct: Double?
    let guessed: Bool
    let endPct: Double?
    let now: CarDial.Now
    let goalAt: String?
    let short: (reachPct: Double, at: String)?
    let watts: Double?
    let live: Bool

    var body: some View {
        let i = model.index ?? spoken
        let rows = i.map { dial.under($0) } ?? dial.rest(now, goalAt: goalAt, short: short)
        GeometryReader { geo in
            let side = min(geo.size.width, geo.size.height)
            let small = max(9, side * 0.028)
            VStack(spacing: side * 0.008) {
                Text(i.flatMap { dial.time.day($0) } ?? " ")
                    .font(.system(size: small, weight: .medium, design: .monospaced))
                    .tracking(1.2)
                    .foregroundStyle(Theme.ink2)
                Text(i.map { dial.time.prices[$0] } ?? CarDial.level(levelPct, guessed: guessed, endPct: endPct))
                    .font(.system(size: small, weight: .medium, design: .monospaced))
                    .tracking(1.2)
                    .foregroundStyle(Theme.ink2)
                Group {
                    if let i {
                        Text(dial.time.time(i)).foregroundStyle(Theme.ink)
                    } else {
                        Text(watts.map(AppWords.power) ?? "–")
                            .foregroundStyle(live ? Theme.ink : Theme.ink3)
                            .contentTransition(.numericText(value: watts ?? 0))
                    }
                }
                .font(Theme.figure(side * 0.1))
                .tracking(-0.5)
                .padding(.vertical, side * 0.006)
                ForEach(rows.indices, id: \.self) { k in
                    HStack(spacing: small * 0.5) {
                        Text(rows[k].label).foregroundStyle(Theme.ink3)
                        Text(rows[k].text).foregroundStyle(Self.color(rows[k].tint))
                    }
                    .font(.system(size: small * 0.92, weight: .semibold, design: .monospaced))
                    .tracking(0.4)
                }
            }
            .lineLimit(1)
            .minimumScaleFactor(0.45)
            .allowsTightening(true)
            .frame(width: side * 0.43)
            .position(x: geo.size.width / 2, y: geo.size.height / 2)
        }
        .animation(Theme.spring, value: watts)
        .accessibilityHidden(true)
    }

    static func color(_ tint: PlanDial.Tint) -> Color {
        switch tint {
        case .car: return Theme.car
        case .ink: return Theme.ink
        case .solar: return Theme.solar
        case .stores: return Theme.stores
        case .gives: return Theme.gives
        case .sells: return Theme.grid
        case .faint: return Theme.ink2
        case .warn: return Theme.amber
        }
    }
}

/// What the clock's colours mean, under it in one centred row or two.
struct CarDialLegend: View {
    var otherName: String? = nil

    var body: some View {
        FlowRow(spacing: 16, rowSpacing: 8, centred: true) {
            item(C("Departure")) { Capsule().fill(Theme.solar).frame(width: 3, height: 12) }
            item(C("Charge plan · level")) {
                // The plan from the level now to the level at its end, with
                // a light box per quarter over it.
                Capsule()
                    .fill(LinearGradient(colors: [Theme.stores, Theme.solar], startPoint: .leading, endPoint: .trailing))
                    .overlay(HStack(spacing: 1) { ForEach(0..<4, id: \.self) { _ in Rectangle().fill(Theme.ink.opacity(0.35)).frame(width: 4) } }
                        .mask(Capsule()))
                    .frame(width: 22, height: 8)
            }
            if let otherName {
                item(otherName) { Capsule().fill(Theme.car).frame(width: 18, height: 6) }
            }
            item(C("Price low · normal · high")) {
                HStack(spacing: 2) {
                    ForEach([Theme.priceCheap, Theme.priceNormal, Theme.priceDear], id: \.self) { c in
                        Capsule().fill(c).frame(width: 7, height: 4)
                    }
                }
            }
        }
        .font(.system(size: 12))
        .foregroundStyle(Theme.ink2)
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }

    private func item<Mark: View>(_ text: String, @ViewBuilder mark: () -> Mark) -> some View {
        HStack(spacing: 6) {
            mark()
            Text(text).fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// Second plugged-in car's charging plan, drawn as a slim ring inside the main car band.
private struct OtherCarBand: View {
    let dial: CarDial
    let g: DialGeometry

    var body: some View {
        let r = g.band - g.bandWidth - 3 * g.u
        let w = max(4, g.bandWidth * 0.55)
        ZStack {
            ForEach(dial.runs, id: \.first) { run in
                let (path, _, _) = g.capped(dial.time, run, radius: r, width: w)
                path.stroke(Theme.car.opacity(0.85), style: StrokeStyle(lineWidth: w, lineCap: .round, lineJoin: .round))
            }
        }
    }
}

/// Filter button at the bottom-right of the charging clock, matching Plan's RingFilter,
/// to show or hide a second plugged-in car's ring.
private struct CarRingFilter: View {
    let name: String
    @Binding var isOn: Bool
    @State private var open = false

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            if open {
                Color.clear
                    .frame(width: 2000, height: 2000)
                    .contentShape(Rectangle())
                    .onTapGesture { withAnimation(Theme.spring) { open = false } }
                    .accessibilityHidden(true)
                Button { withAnimation(Theme.spring) { isOn.toggle() } } label: {
                    HStack(spacing: 10) {
                        Circle().fill(Theme.car).frame(width: 10, height: 10)
                        Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text(isOn ? "✓" : "").foregroundStyle(Theme.ink)
                    }
                    .padding(.horizontal, 10)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(6)
                .frame(width: 168)
                .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Theme.raised))
                .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
                .shadow(color: .black.opacity(0.6), radius: 15, y: 12)
                .offset(x: 2, y: -46)
                .accessibilityAddTraits(.isToggle)
                .accessibilityValue(isOn ? L("On") : L("Off"))
            }
            Button { withAnimation(Theme.spring) { open.toggle() } } label: {
                CarFilterBars()
                    .stroke(Theme.ink2, style: StrokeStyle(lineWidth: 1.8 * 1.1, lineCap: .round))
                    .frame(width: 22, height: 22)
                    .frame(width: 44, height: 44)
                    .background(Circle().fill(Theme.raised))
                    .overlay(Circle().strokeBorder(isOn ? Theme.ink3 : Theme.hairline, lineWidth: 1))
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .offset(x: 4, y: 4)
            .accessibilityLabel(L("Rings on the clock"))
            .accessibilityIdentifier("car.rings")
        }
    }
}

private struct CarFilterBars: Shape {
    func path(in r: CGRect) -> Path {
        let k = r.width / 20
        var p = Path()
        for (x0, x1, y) in [(2.0, 18.0, 5.0), (5.0, 15.0, 10.0), (8.0, 12.0, 15.0)] {
            p.move(to: CGPoint(x: r.minX + x0 * k, y: r.minY + y * k))
            p.addLine(to: CGPoint(x: r.minX + x1 * k, y: r.minY + y * k))
        }
        return p
    }
}
