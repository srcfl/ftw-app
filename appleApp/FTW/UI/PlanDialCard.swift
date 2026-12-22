import FTWKit
import os
import SwiftUI

/// Points of interest for Instruments: each drag event on the dial, and
/// each change of the quarter under the finger.
private let signposts = OSSignposter(subsystem: "energy.ftw.app", category: .pointsOfInterest)

/// The plan dial at the top of the plan view: the next twelve hours as one
/// turn of a clock, the time and the price in the middle. A finger dragged
/// round the ring reads the plan a quarter at a time: the hand follows,
/// an arc marks its quarter, the middle shows that quarter, `.selection`
/// ticks per quarter and a light impact marks now, the cheapest hours'
/// edges and the car's goal. A finger that runs on past the twelve hours
/// turns the face to the next twelve, the one melting into the other, and
/// back across the seam the same way (Fredrik, 4 Nov 2026: small, smooth
/// transitions matter). On lift the face and the hand go back to now.
/// VoiceOver steps it an hour at a time, as far as the plan reaches.
///
/// The dial sits in the plan's scroll, so a finger on the ring scrubs only
/// once it moves along the ring or rests 0.1 s (`RingIntent`); a move up or
/// down, or across the ring, scrolls the page. While it scrubs, the page
/// holds still (`holds`). The screen's leading 20 pt are the back swipe's.
///
/// The ring has no gesture of its own: any gesture there, even one beside
/// the scroll's, held the page still for every swipe that started on the
/// ring (the simulator showed it for a drag, a long press, raw touches and
/// a 6 pt drag alike). The page takes every touch beside its scroll and
/// hands it here (`DialTouch`); the dial asks whether it started on the
/// ring.
///
/// The face never sees the finger: it reads only which turn the scrub
/// model is on, so a drag redraws the hand and the middle alone, once per
/// quarter, and the face only when the finger crosses the seam.
///
/// A filter at the dial's foot switches on rings outside the clock for the
/// car's charging and the heat the box writes; the clock draws smaller to
/// make room, and a line under the clock says each ring's power, as
/// `plan.dc.html` has it.
struct PlanDialCard: View {
    /// The dial at its largest: the page's width on a phone (Fredrik,
    /// 30 Nov 2026: with the strip gone from under it, the dial takes the
    /// room).
    static let most: CGFloat = 400

    let dial: PlanDial
    /// The plan is old or the box could not plan.
    let grey: Bool
    /// The dial before the person's last change, while its plan stands.
    var fade: DialFade?
    /// The time of the pass a tap chose on the strip under the dial.
    var lit: ClosedRange<Double>?
    /// True while a finger scrubs: the page around holds still.
    @Binding var holds: Bool
    /// The page's touches, handed on.
    let touch: DialTouch
    /// The rings outside the clock, innermost first.
    var rings: [PlanDial.Ring] = []
    /// The filter that switches them, at the dial's foot.
    var filter: RingFilter?
    /// What flows now, pulsing from the middle. Nil draws none.
    var pulses: DialPulses?

    @State private var scrub = ScrubModel()
    /// The quarter the finger was last on, so a step past the seam reads
    /// as the turn after, never the one before. Written on every drag event
    /// and read by nothing that draws.
    @State private var finger = Finger()
    /// Where VoiceOver has stepped to.
    @State private var spoken: Int?

    var body: some View {
        VStack(spacing: 10) {
            clock
            RingLine(dial: dial, model: scrub, spoken: spoken, rings: rings)
        }
    }

    private var clock: some View {
        ZStack {
            WoundFace(dial: dial, model: scrub, spoken: spoken, grey: grey, lit: lit, rings: rings)
            if let fade {
                MovedFade(fresh: fade.fresh, mask: QuarterWedges(dial: fade.old, quarters: fade.moved)) {
                    PlanDialFace(dial: fade.old, grey: grey, lit: lit, rings: rings)
                        .equatable()
                }
                .id(fade.atMs)
            }
            DialHand(dial: dial, model: scrub, rings: rings.count)
            // Over the hand's dark disc, which would hide it, under the words.
            if let pulses { pulses }
            DialCentre(dial: dial, model: scrub, spoken: spoken, rings: rings)
        }
        .animation(Theme.spring, value: rings)
        .aspectRatio(1, contentMode: .fit)
        .frame(maxWidth: Self.most)
        // Where the dial is on the screen, for the page's touches: written
        // to a plain reference, so a scroll redraws nothing here.
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { finger.frame = $0 }
        .onChange(of: dial, initial: true) { _, now in finger.dial = now }
        .onAppear {
            touch.take(finger, changed: { value in
                // A new touch has a new start; one the system took away
                // never ended.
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
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(PlanDial.title)
        .accessibilityValue(spokenValue(spoken ?? 0))
        .accessibilityHint(L("Swipe up or down to move an hour."))
        .accessibilityAdjustableAction { step($0) }
        .accessibilityIdentifier("plan.dial")
        #if DEBUG
        .task { await autoScrub() }
        #endif
        // Beside the dial, not in it: VoiceOver reaches the filter on its own.
        .overlay(alignment: .bottomTrailing) { filter }
        .frame(maxWidth: .infinity)
    }

    /// The dial's side and its centre in its own frame, which is the whole
    /// width the dial sits in.
    private var side: CGFloat { min(finger.frame.width, finger.frame.height) }
    private var centre: CGPoint { CGPoint(x: finger.frame.width / 2, y: finger.frame.height / 2) }

    /// Where a point on the screen sits in the dial's frame.
    private func local(_ p: CGPoint) -> CGPoint {
        CGPoint(x: p.x - finger.frame.minX, y: p.y - finger.frame.minY)
    }

    private func knobPoint() -> CGPoint {
        let g = DialGeometry(side: side, size: .app, rings: rings.count)
        let base = finger.dial ?? dial
        let wound = base.wound(to: base.offset(keeping: scrub.index ?? 0))
        return g.point(wound.angle(quarter: scrub.index ?? 0), g.handTo)
    }

    /// A finger came down somewhere on the page. The dial takes it only on
    /// the ring (`DialRing`), and never within 20 pt of the screen's
    /// leading edge, where the back swipe starts.
    private func start(_ v: DragGesture.Value) {
        finger.startAt = v.startLocation
        finger.startMs = ProcessInfo.processInfo.systemUptime * 1000
        finger.decision = nil
        let at = local(v.startLocation)
        guard v.startLocation.x >= EdgeRule.edge else {
            finger.decision = .pass
            return
        }
        if side > 0, hypot(at.x - knobPoint().x, at.y - knobPoint().y) <= max(26, side * 0.08) {
            finger.last = at
            decide(.scrub, at: at)
            return
        }
        guard DialRing.contains(at, in: CGRect(origin: .zero, size: finger.frame.size), rings: rings.count) else {
            finger.decision = .pass
            return
        }
        finger.hold = Task {
            try? await Task.sleep(for: .milliseconds(Int(RingIntent.holdMs)))
            guard !Task.isCancelled else { return }
            rested()
        }
    }

    /// Each event costs a little arithmetic and writes nothing a view
    /// reads, until the touch is a scrub. A change of quarter moves the
    /// scrub model.
    private func move(_ v: DragGesture.Value) {
        let at = local(v.location)
        finger.last = at
        guard finger.decision == nil else {
            if finger.decision == .scrub { follow(at) }
            return
        }
        let ms = ProcessInfo.processInfo.systemUptime * 1000
        let held = ms - (finger.startMs ?? ms)
        let decision = RingIntent.decide(start: local(v.startLocation), now: at, centre: centre, heldMs: held)
        if decision != nil {
            DialLog.log.debug("dial decides after \(Int(held)) ms on a move of \(Double(v.translation.width), format: .fixed(precision: 1)), \(Double(v.translation.height), format: .fixed(precision: 1)) pt")
        }
        decide(decision, at: at)
    }

    /// No move came, and the finger rests on the ring: it scrubs.
    private func rested() {
        guard finger.decision == nil, let at = finger.last else { return }
        DialLog.log.debug("dial rested \(Int(RingIntent.holdMs)) ms")
        decide(.scrub, at: at)
    }

    private func decide(_ decision: RingIntent.Decision?, at p: CGPoint) {
        guard let decision else { return }
        finger.decision = decision
        finger.hold?.cancel()
        switch decision {
        case .scrub:
            DialLog.log.debug("dial scrubs")
            holds = true
            follow(p)
        case .pass:
            DialLog.log.debug("dial passes the touch to the page")
        }
    }

    private func end() {
        guard finger.startMs != nil else { return }
        // Only a touch that read the dial lets go of the finger: one on
        // the strip is the strip's to lift.
        let mine = finger.decision == .scrub
        finger.hold?.cancel()
        finger.hold = nil
        finger.startAt = nil
        finger.startMs = nil
        finger.decision = nil
        finger.last = nil
        finger.previous = nil
        if mine, holds { holds = false }
        if mine, scrub.isDown { withAnimation(Theme.spring) { scrub.lift() } }
    }

    private func follow(_ p: CGPoint) {
        let event = signposts.beginInterval("dial drag")
        defer { signposts.endInterval("dial drag", event) }
        guard side > 0 else { return }
        let base = finger.dial ?? dial
        let now = base.wound(to: base.offset(keeping: finger.previous ?? 0))
        let i = now.index(x: p.x - centre.x, y: p.y - centre.y, from: finger.previous)
        finger.previous = i
        guard i != scrub.index else { return }
        signposts.emitEvent("dial quarter")
        scrub.move(to: i, landmark: now.landmarks.contains(i))
    }

    // MARK: VoiceOver

    /// An hour a step, from now to the end of the plan and back.
    private func step(_ direction: AccessibilityAdjustmentDirection) {
        let at = spoken ?? 0
        switch direction {
        case .increment: spoken = min(dial.quarters.count - 1, at + 4)
        case .decrement: spoken = max(0, at - 4)
        @unknown default: return
        }
    }

    /// "14:00, 98 öre/kWh, battery stores 3.0 kW".
    private func spokenValue(_ i: Int) -> String {
        [dial.when(i), dial.price(i), dial.what(i)].joined(separator: ", ")
    }

    #if DEBUG
    /// With `-FTWDialScrub YES`, a finger goes round the ring one and a half
    /// times, winding the face on into tomorrow, and back, through the same
    /// path a touch takes, for recordings and frame measurements where
    /// nothing can touch.
    private func autoScrub() async {
        guard UserDefaults.standard.bool(forKey: "FTWDialScrub") else { return }
        try? await Task.sleep(for: .seconds(2))
        let began = ContinuousClock.now
        let r = side * 0.42
        while ContinuousClock.now - began < .seconds(16) {
            let t = (ContinuousClock.now - began) / .milliseconds(8_000)
            let along = (t < 1 ? t : 2 - t) * 1.5
            let a = dial.seam + 0.01 + along * 2 * .pi
            follow(CGPoint(x: centre.x + r * sin(a), y: centre.y - r * cos(a)))
            try? await Task.sleep(for: .milliseconds(8))
        }
        finger.previous = nil
        withAnimation(Theme.spring) { scrub.lift() }
    }
    #endif
}

/// The finger's last quarter, what its touch is, and where the dial sits:
/// a plain reference, so a touch or a scroll writes nothing SwiftUI
/// watches.
@MainActor
private final class Finger {
    var previous: Int?
    /// Where and when the touch came down, on the screen.
    var startAt: CGPoint?
    var startMs: Double?
    var decision: RingIntent.Decision?
    var last: CGPoint?
    var hold: Task<Void, Never>?
    /// On the screen.
    var frame: CGRect = .zero
    /// The dial on screen: the page's handler outlives a minute's dial.
    var dial: PlanDial?
}

/// A page's touches, handed to the charts on it: on the plan page the dial
/// and the strip under it, or the strip alone, and on the car view its
/// plan. The page holds the one gesture, beside its scroll, and each chart
/// says what a touch that started on it is; it lets every other touch
/// pass. Each chart takes and releases its own handlers by its `owner`, so
/// one leaving after another came does not take theirs away.
@MainActor
final class DialTouch {
    private var takers: [(owner: AnyObject, changed: (DragGesture.Value) -> Void, ended: () -> Void)] = []

    func take(_ owner: AnyObject, changed: @escaping (DragGesture.Value) -> Void, ended: @escaping () -> Void) {
        release(owner)
        takers.append((owner, changed, ended))
    }

    func release(_ owner: AnyObject) {
        takers.removeAll { $0.owner === owner }
    }

    func change(_ value: DragGesture.Value) {
        for t in takers { t.changed(value) }
    }

    func end() {
        for t in takers { t.ended() }
    }
}

private enum DialLog {
    static let log = Logger(subsystem: "energy.ftw.app", category: "scrub")
}

/// The face of the twelve hours that hold the quarter under the finger, or
/// the one VoiceOver has stepped to. Within one turn it is the same face,
/// which the comparison skips; across the seam the one melts into the
/// other, blurring as it fades, or under Reduce Motion simply fades.
private struct WoundFace: View {
    let dial: PlanDial
    let model: ScrubModel
    let spoken: Int?
    let grey: Bool
    let lit: ClosedRange<Double>?
    let rings: [PlanDial.Ring]
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let shown = dial.wound(to: dial.offset(keeping: model.index ?? spoken ?? 0))
        ZStack {
            PlanDialFace(dial: shown, grey: grey, lit: lit, rings: rings)
                .equatable()
                .id(shown.offset)
                .transition(reduceMotion ? AnyTransition.opacity : AnyTransition(.blurReplace))
        }
        .animation(Theme.spring, value: shown.offset)
    }
}

/// The hand and the lock-on, the only marks that move with a finger, on
/// the face as far as it is wound. Haptics ride here too, in the same
/// update as the quarter.
private struct DialHand: View {
    let dial: PlanDial
    let model: ScrubModel
    let rings: Int

    var body: some View {
        PlanDialHand(dial: dial.wound(to: dial.offset(keeping: model.index ?? 0)), selected: model.index, rings: rings)
            .scrubHaptics(ticks: model.ticks, bumps: model.bumps)
    }
}

/// The middle pulses with what flows now: the battery in the colour of its
/// way (`stores` while it charges, `gives` while it discharges) and the car
/// in its own. Light means live, so only a live reading above the idle line
/// pulses; with two at once they take turns, half a period apart. It reads
/// the stream itself, so the dial around it keeps to its minute.
struct DialPulses: View {
    let site: SiteModel
    let loadpoints: LoadpointsModel
    var rings = 0

    var body: some View {
        let colors = Self.colors(NowFlow.readings(site: site, loadpoints: loadpoints))
        ZStack {
            ForEach(colors.indices, id: \.self) { i in
                CentrePulse(color: colors[i], offset: Double(i) / Double(colors.count), rings: rings)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    /// The battery first, then the car; nothing else pulses.
    static func colors(_ readings: [NodeReading]) -> [Color] {
        let pulsing = readings.filter { $0.flowing && $0.freshness.live }
        var out = [Color]()
        if let battery = pulsing.first(where: { $0.node == .battery }) { out.append(battery.tone == .discharging ? Theme.gives : Theme.stores) }
        if pulsing.contains(where: { $0.node == .car }) { out.append(Theme.car) }
        return out
    }
}

/// The middle, on the dark disc (HannesB's G, 29 Nov 2026): the price in
/// mono over the time at 40 pt, and two lines under it. With no finger
/// down they say what the battery does now and what it does next, and
/// from when; under a finger, what the plan does then, and the car's
/// charging or the sun the forecast expects. Over the price, a line kept
/// for the day, so tomorrow's "04:15" is never cut to fit beside it.
private struct DialCentre: View {
    let dial: PlanDial
    let model: ScrubModel
    let spoken: Int?
    let rings: [PlanDial.Ring]

    var body: some View {
        let i = model.index ?? spoken ?? 0
        let rows = dial.lines(model.index == nil && spoken == nil ? nil : i, rings: [])
        GeometryReader { geo in
            // The clock's own size: smaller with rings round it.
            let side = DialGeometry(side: min(geo.size.width, geo.size.height), size: .app, rings: rings.count).clock
            let small = max(9, side * 0.028)
            VStack(spacing: side * 0.008) {
                // Kept whether or not the time is tomorrow's, so nothing moves.
                Text(dial.day(i) ?? " ")
                    .font(.system(size: small, weight: .medium, design: .monospaced))
                    .tracking(1.2)
                    .foregroundStyle(Theme.ink2)
                Text(dial.prices[i])
                    .font(.system(size: small, weight: .medium, design: .monospaced))
                    .tracking(1.2)
                    .foregroundStyle(Theme.ink2)
                Text(dial.time(i))
                    .font(Theme.figure(side * 0.112))
                    .tracking(-0.5)
                    .foregroundStyle(Theme.ink)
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
        .accessibilityHidden(true)
    }

    /// A line's words in the colour of the kind they name; a plan with
    /// nothing to say in ink2.
    static func color(_ tint: PlanDial.Tint) -> Color {
        switch tint {
        case .stores: return Theme.stores
        case .gives: return Theme.gives
        case .sells: return Theme.grid
        case .car: return Theme.car
        case .solar: return Theme.solar
        case .ink: return Theme.ink
        case .faint: return Theme.ink2
        case .warn: return Theme.amber
        }
    }
}

/// Under the clock, one mono line per ring shown: "CAR FROM 22:30" and
/// "HEAT FROM 18:30" side by side, each ring's power under a finger. The
/// line keeps its room with no ring on, so nothing under it moves.
private struct RingLine: View {
    let dial: PlanDial
    let model: ScrubModel
    let spoken: Int?
    let rings: [PlanDial.Ring]
    @ScaledMetric(relativeTo: .caption2) private var size: CGFloat = 11

    var body: some View {
        let i = model.index ?? spoken
        let rows = dial.ringLines(i, rings: rings)
        HStack(spacing: 18) {
            ForEach(rows.indices, id: \.self) { k in
                HStack(spacing: 6) {
                    Text(rows[k].label).foregroundStyle(Theme.ink3)
                    Text(rows[k].text).foregroundStyle(DialCentre.color(rows[k].tint))
                }
            }
            if rows.isEmpty { Text(verbatim: " ") }
        }
        .font(.system(size: min(size, 15), weight: .medium, design: .monospaced))
        .tracking(0.55)
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
        .accessibilityHidden(rows.isEmpty)
    }
}

/// Where a finger scrubs: the ring of ticks, the rim and the rings
/// outside it, not the middle.
private enum DialRing {
    static func contains(_ p: CGPoint, in rect: CGRect, rings: Int = 0) -> Bool {
        let side = min(rect.width, rect.height)
        let r = hypot(p.x - rect.midX, p.y - rect.midY)
        let g = DialGeometry(side: side, size: .app, rings: rings)
        return r >= 109 * g.u && r <= side / 2
    }
}

/// The filter at the dial's foot (HannesB's design, Fredrik 5 Dec 2026):
/// which rings stand outside the clock. It offers only what the home has:
/// the car's charging where there is a charger, the heat where the box
/// writes a heat zone. Its edge is brighter while a ring is on.
struct RingFilter: View {
    @Binding var car: Bool
    @Binding var heat: Bool
    let offersCar: Bool
    let offersHeat: Bool
    @State private var open = false

    /// The button and its menu as the drawing has them (`filterBtn`,
    /// `filters` and the group "Ringar i klockan" in design/plan.dc.html):
    /// a 44 pt disc 4 pt out at the dial's corner, three bars of 16, 10 and 4
    /// in 20, and a menu of 168 over it with a dot in the ring's colour, the
    /// name and a tick.
    var body: some View {
        let on = (offersCar && car) || (offersHeat && heat)
        ZStack(alignment: .bottomTrailing) {
            if open {
                Color.clear
                    .frame(width: 2000, height: 2000)
                    .contentShape(Rectangle())
                    .onTapGesture { withAnimation(Theme.spring) { open = false } }
                    .accessibilityHidden(true)
                VStack(spacing: 2) {
                    if offersCar { row(L("Charging"), color: Theme.car, isOn: $car) }
                    if offersHeat { row(L("Heat"), color: Theme.grid, isOn: $heat) }
                }
                .padding(6)
                .frame(width: 168)
                .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Theme.raised))
                .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
                .shadow(color: .black.opacity(0.6), radius: 15, y: 12)
                .offset(x: 2, y: -46)
                .accessibilityElement(children: .contain)
                .accessibilityLabel(L("Rings on the clock"))
            }
            Button { withAnimation(Theme.spring) { open.toggle() } } label: {
                Bars()
                    .stroke(Theme.ink2, style: StrokeStyle(lineWidth: 1.8 * 1.1, lineCap: .round))
                    .frame(width: 22, height: 22)
                    .frame(width: 44, height: 44)
                    .background(Circle().fill(Theme.raised))
                    .overlay(Circle().strokeBorder(on ? Theme.ink3 : Theme.hairline, lineWidth: 1))
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .offset(x: 4, y: 4)
            .accessibilityLabel(L("Rings on the clock"))
            .accessibilityIdentifier("plan.rings")
        }
    }

    private func row(_ name: String, color: Color, isOn: Binding<Bool>) -> some View {
        Button { withAnimation(Theme.spring) { isOn.wrappedValue.toggle() } } label: {
            HStack(spacing: 10) {
                Circle().fill(color).frame(width: 10, height: 10)
                Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(isOn.wrappedValue ? "✓" : "").foregroundStyle(Theme.ink)
            }
            .padding(.horizontal, 10)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(.isToggle)
        .accessibilityValue(isOn.wrappedValue ? L("On") : L("Off"))
    }
}

/// The filter's icon: `M2 5h16M5 10h10M8 15h4` in a 20-unit square.
private struct Bars: Shape {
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
