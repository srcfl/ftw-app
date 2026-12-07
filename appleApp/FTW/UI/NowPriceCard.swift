import FTWKit
import FTWShared
import SwiftUI

/// Now's two cards under the ring (HannesB's design, Fredrik 5 Dec 2026):
/// the price over the day with the battery's runs over it, and the pass
/// the price card opens on.
enum NowCards {
    /// Now's cards round more than the plan's.
    static let radius: CGFloat = 22
}

/// The price card: the price now with its quarter and "Details", which
/// opens the price view; the battery's runs as a band over the day; the
/// price as a staircase from zero in the plan's colours; and the hours
/// with now marked (`NowPrice`, drawn by `NowPriceDrawing`).
///
/// A tap opens the price; a tap on a run in the band chooses its pass for
/// the card under it. A drag of 4 pt or more reads the quarters one at a
/// time: the header gives way to the quarter's price, its span and what
/// the plan does then, and comes back on release. `.selection` ticks per
/// quarter and a light impact marks now, both ends and the day's dearest
/// and cheapest. Only the overlay and the header read the finger, so a
/// drag redraws those and nothing else.
struct NowPriceCard: View, Equatable {
    let price: NowPrice
    /// The day after, behind the "Imorgon" tab.
    let tomorrow: NowPrice
    /// Which price the chart is, "TOTAL INCL. VAT".
    let priceLabel: String?
    /// "öre", after a price.
    let unit: String
    /// The box has not answered yet: the header is drawn as its shape.
    let placeholder: Bool
    /// The card before the person's last change, while its plan stands.
    var fade: NowPriceFade?
    let zoom: Namespace.ID
    /// The pass a tap chose, by id, so it holds while the plan stands.
    @Binding var chosenID: String?
    /// Read by the breathing run alone, so a reading redraws nothing else.
    var site: SiteModel?

    @State private var scrub = ScrubModel()
    /// 0 is today, 1 tomorrow.
    @State private var day = 0
    @State private var width: CGFloat = 0
    /// Where the chart sits in the card, for the band's tap targets.
    @State private var canvas: CGRect = .zero
    @GestureState private var dragging = false
    @ScaledMetric(relativeTo: .caption2) private var axis: CGFloat = 10
    @ScaledMetric(relativeTo: .footnote) private var small: CGFloat = 13

    nonisolated static func == (a: Self, b: Self) -> Bool {
        a.price == b.price && a.tomorrow == b.tomorrow && a.priceLabel == b.priceLabel && a.unit == b.unit && a.placeholder == b.placeholder
            && a.fade == b.fade && a.zoom == b.zoom && a.chosenID == b.chosenID
    }

    /// Mono stops growing at accessibility1.
    private var layout: NowPriceLayout { NowPriceLayout(axis: min(axis, 15)) }

    /// The day the card shows.
    private var page: NowPrice { day == 1 ? tomorrow : price }

    /// "Idag" and "Imorgon" in the card's top corner, as drawn: a pill of
    /// 13 pt, the chosen one lit, each a 44 pt target.
    private var tabs: some View {
        HStack(spacing: 0) {
            ForEach([0, 1], id: \.self) { d in
                Button {
                    guard day != d else { return }
                    scrub.lift()
                    withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.4)) { day = d }
                } label: {
                    Text(L(d == 0 ? "Price today" : "Price tomorrow"))
                        .font(.system(size: small, weight: .semibold))
                        .foregroundStyle(day == d ? Theme.ink : Theme.ink2)
                        .padding(.horizontal, 11).padding(.vertical, 5)
                        .background { if day == d { Capsule().fill(Theme.ink.opacity(0.1)).overlay(Capsule().strokeBorder(Theme.hairline)) } }
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(day == d ? .isSelected : [])
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L("Show the price for"))
        .padding(.top, 5)
        .padding(.trailing, 10)
    }

    var body: some View {
        ZStack(alignment: .topTrailing) {
            link
            tabs
        }
    }

    private var link: some View {
        NavigationLink(value: HomeRoute.price(nil)) {
            VStack(alignment: .leading, spacing: 9) {
                HStack(alignment: .top, spacing: 8) {
                    NowPriceHead(price: page, kicker: price.kicker, unit: unit, model: scrub, placeholder: placeholder)
                    Spacer(minLength: 0)
                }
                chart(page)
                    .id(day)
                    .transition(.asymmetric(insertion: .move(edge: day == 1 ? .trailing : .leading), removal: .move(edge: day == 1 ? .leading : .trailing)))
            }
            .clipped()
            .padding(.top, 14)
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .modifier(PlanCard(radius: NowCards.radius))
            .contentShape(RoundedRectangle(cornerRadius: NowCards.radius, style: .continuous))
        }
        .buttonStyle(.plain)
        .matchedTransitionSource(id: HomeRoute.price(nil), in: zoom)
        .accessibilityElement(children: .ignore)
        .accessibilityAddTraits(.isButton)
        .accessibilityLabel(L("Price now"))
        .accessibilityValue(price.nowMinor == nil ? "" : "\(price.quarters[price.nowIndex].price ?? "") \(unit)" + (priceLabel.map { ", " + $0.lowercased() } ?? ""))
        .accessibilityHint(L("Opens the price ahead."))
        .accessibilityIdentifier("now.price")
        .overlay(alignment: .topLeading) {
            if day == 0 {
                NowPassTargets(price: price, chosenID: $chosenID)
                    .frame(width: canvas.width, height: canvas.height, alignment: .topLeading)
                    .offset(x: canvas.minX, y: canvas.minY)
            }
        }
        .coordinateSpace(.named(Self.space))
        .sensoryFeedback(.selection, trigger: chosenID)
        #if DEBUG
        .task { await autoScrub() }
        #endif
    }

    private static let space = "now.price"

    private func chart(_ price: NowPrice) -> some View {
        let chosen = day == 0 ? price.pass(chosenID) : nil
        return ZStack {
            ChartSurface(drawing: NowPriceDrawing(price: price, layout: layout, chosen: chosen))
                .equatable()
            if let fade, day == 0 {
                MovedFade(fresh: fade.fresh, mask: QuarterColumns(grid: fade.old.grid, quarters: fade.moved), ground: Theme.raised) {
                    ChartSurface(drawing: NowPriceDrawing(price: fade.old, layout: layout, chosen: fade.old.passes.first { $0.id == chosen?.id }))
                        .equatable()
                }
                .id(fade.atMs)
            }
            if day == 0 { NowPillBreath(price: price, width: width, layout: layout, site: site) }
            NowPriceOverlay(price: price, model: scrub, layout: layout)
            if day == 1, price.minor.allSatisfy({ $0 == nil }) {
                Text(L("Tomorrow's prices are available after 14:30"))
                    .font(.system(size: small))
                    .foregroundStyle(Theme.ink2)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .overlay(RoundedRectangle(cornerRadius: 6, style: .continuous).strokeBorder(Theme.hairline, style: StrokeStyle(lineWidth: 1, dash: [4, 3])))
                    .allowsHitTesting(false)
            }
        }
        // At its least on a short page; Now grows it with the room there is.
        .frame(minHeight: layout.least, maxHeight: layout.most)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(Self.space)) } action: { canvas = $0 }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .contentShape(Rectangle())
        // A tap is the link's; only a finger that moves reads the price.
        .gesture(
            DragGesture(minimumDistance: 4)
                .updating($dragging) { _, state, _ in state = true }
                .onChanged { follow($0.location.x) }
                .onEnded { _ in scrub.lift() }
        )
        // A gesture the system takes away ends without onEnded.
        .onChange(of: dragging) { _, now in if !now { scrub.lift() } }
    }

    private func follow(_ x: CGFloat) {
        guard width > 0, let i = page.grid.index(atX: min(max(x, 0), width - 0.5), width: width) else { return }
        scrub.move(to: i, landmark: page.landmarks.contains(i))
    }

    #if DEBUG
    /// With `-FTWStripScrub YES`, a thumb sweeps the chart back and forth
    /// for ten seconds through the path a finger takes, for recordings and
    /// frame measurements where nothing can touch.
    private func autoScrub() async {
        guard UserDefaults.standard.bool(forKey: "FTWStripScrub") else { return }
        try? await Task.sleep(for: .seconds(2))
        let began = ContinuousClock.now
        while ContinuousClock.now - began < .seconds(10) {
            let t = (ContinuousClock.now - began) / .milliseconds(2_400)
            let phase = t.truncatingRemainder(dividingBy: 2)
            follow(CGFloat(phase < 1 ? phase : 2 - phase) * width)
            try? await Task.sleep(for: .milliseconds(8))
        }
        scrub.lift()
    }
    #endif
}

/// The price card before a change, and the quarters the change moved.
struct NowPriceFade: Equatable {
    let old: NowPrice
    let moved: [Int]
    let atMs: Double
    let fresh: Bool

    /// Nil when the change moved nothing the card draws.
    static func make(_ before: (entry: PlanEntry, atMs: Double, fresh: Bool)?, price: NowPrice, prices: [PriceSlot]?) -> NowPriceFade? {
        guard let before else { return nil }
        let old = NowPrice.build(before.entry, moment: PlanGlance.live(before.entry, nowMs: price.nowMs), prices: prices, currency: price.currency)
        let moved = price.moved(from: old)
        return moved.isEmpty ? nil : NowPriceFade(old: old, moved: moved, atMs: before.atMs, fresh: before.fresh)
    }
}

/// The header's left side: the price and its quarter, and under them the
/// card's words at rest or, under a finger, what the plan does in that
/// quarter. Each line keeps its room, so nothing moves under the finger,
/// and the finger's quarter swaps in with no animation.
private struct NowPriceHead: View {
    let price: NowPrice
    /// "PLANNED 14:05" or "OLD PLAN · 14:05", where the plan is kept or old.
    let kicker: String?
    let unit: String
    let model: ScrubModel
    let placeholder: Bool
    @ScaledMetric(relativeTo: .title) private var figure: CGFloat = 26
    @ScaledMetric(relativeTo: .subheadline) private var unitSize: CGFloat = 15
    @ScaledMetric(relativeTo: .footnote) private var small: CGFloat = 13
    @ScaledMetric(relativeTo: .caption) private var tip: CGFloat = 12

    var body: some View {
        let finger = model.index
        // At rest: the price now, or tomorrow's cheapest two hours' first
        // quarter, as the drawing's `q11` has it.
        let rest = price.live ? price.nowIndex : (price.cheapest?.first ?? 0)
        let i = min(max(finger ?? rest, 0), price.quarters.count - 1)
        let q = price.quarters[i]
        let doing = finger == nil ? "" : q.doing
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: 5) {
                Text(verbatim: q.price ?? "–")
                    .font(Theme.figure(figure, weight: .bold))
                    .foregroundStyle(q.price == nil ? Theme.ink3 : Theme.ink)
                    .contentTransition(.numericText())
                Text(verbatim: unit)
                    .font(.system(size: unitSize))
                    .foregroundStyle(Theme.ink2)
            }
            .redacted(reason: placeholder && price.nowMinor == nil ? .placeholder : [])
            // At rest "Detaljer ›"; under a finger the quarter's span in
            // its price's colour and what the plan does then, on one line.
            ZStack(alignment: .leading) {
                HStack(spacing: 6) {
                    Text(L("Details"))
                        .font(.system(size: small, weight: .semibold))
                        .foregroundStyle(Theme.ink2)
                    Image(systemName: "chevron.right")
                        .font(.system(size: small * 0.8, weight: .semibold))
                        .foregroundStyle(Theme.ink3)
                    if let kicker {
                        Text(kicker)
                            .font(.system(size: tip, weight: .medium, design: .monospaced))
                            .foregroundStyle(Theme.ink3)
                    }
                }
                .opacity(finger == nil ? 1 : 0)
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(verbatim: q.range)
                        .font(Theme.figure(small))
                        .foregroundStyle(price.minor[i].map { NowPriceDrawing.tint(price, $0) } ?? Theme.ink2)
                    Text(verbatim: doing)
                        .font(.system(size: tip, weight: .semibold))
                        .foregroundStyle(Self.doingTint(price, i))
                }
                .opacity(finger == nil ? 0 : 1)
            }
            .padding(.top, 4)
        }
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .transaction { if finger != nil { $0.animation = nil } }
        .animation(Theme.spring, value: price.nowIndex)
        .accessibilityHidden(false)
    }

    /// What the plan does then, in the battery's colour, else the car's.
    static func doingTint(_ price: NowPrice, _ i: Int) -> Color {
        if price.grey { return Theme.ink2 }
        if let b = price.battery[i] { return PlanStripDrawing.hue(b) }
        return price.planned[i] == .car ? Theme.car : Theme.ink2
    }
}

/// A tap target over each battery run in the band, as wide as its run and
/// at least 28 pt, from over the band to just under it. A tap chooses the
/// pass; VoiceOver reads each as a button that says the pass.
private struct NowPassTargets: View {
    let price: NowPrice
    @Binding var chosenID: String?

    var body: some View {
        GeometryReader { geo in
            let width = geo.size.width
            let chosen = price.pass(chosenID)?.id
            ForEach(price.passes.filter { $0.isBattery && $0.first < price.grid.count }) { pass in
                let r = rect(pass, width: width)
                Button {
                    chosenID = pass.id
                } label: {
                    Color.clear
                        .frame(width: r.width, height: r.height)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .position(x: r.midX, y: r.midY)
                .accessibilityLabel(pass.spoken)
                .accessibilityAddTraits(pass.id == chosen ? .isSelected : [])
            }
        }
    }

    private func rect(_ pass: PlanPass, width: CGFloat) -> CGRect {
        let first = max(pass.first, price.nowIndex)
        let x0 = price.grid.x(atMs: price.grid.startMs(first), width: width)
        let x1 = price.grid.x(atMs: price.grid.endMs(pass.last), width: width)
        let w = max(28, x1 - x0)
        let x = min(max(0, (x0 + x1) / 2 - w / 2), max(0, width - w))
        let top: CGFloat = -10, bottom = NowPriceLayout.band + NowPriceLayout.bandGap + 4
        return CGRect(x: x, y: top, width: w, height: bottom - top)
    }
}

/// The pass card under the price: the chosen pass's three figures, the
/// battery's, its level from and to with a bar, and the dearest price it
/// meets, between hairlines; or, with no pass, what comes next. It keeps
/// a pass's room either way, so the page never moves when the plan
/// arrives. A tap opens the plan.
struct NowPassCard: View {
    let pass: PlanPass?
    let sentence: String
    /// The sentence one clause shorter each, for a width with no room.
    var shorter: [String] = []
    let placeholder: Bool
    let grey: Bool
    let zoom: Namespace.ID
    /// The battery's level now, read by the figures alone.
    var site: SiteModel?

    var body: some View {
        NavigationLink(value: HomeRoute.plan) {
            ZStack(alignment: .topLeading) {
                // The room of a pass, never drawn.
                PassColumns(pass: .shape, oneRow: true).hidden()
                if let pass, !placeholder {
                    LevelNowColumns(pass: pass, grey: grey, site: site)
                } else {
                    said
                        .foregroundStyle(grey ? Theme.ink3 : Theme.ink2)
                        .redacted(reason: placeholder ? .placeholder : [])
                        .padding(14)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .fixedSize(horizontal: false, vertical: true)
            .modifier(PlanCard(radius: NowCards.radius))
            .contentShape(RoundedRectangle(cornerRadius: NowCards.radius, style: .continuous))
            .animation(.easeOut(duration: 0.2), value: sentence)
        }
        .buttonStyle(.plain)
        .matchedTransitionSource(id: HomeRoute.plan, in: zoom)
        .accessibilityElement(children: .combine)
        .accessibilityHint(L("Opens the plan."))
        .accessibilityIdentifier("now.plan")
    }

    /// The longest form of the sentence that fits the pass's room.
    private var said: some View {
        ViewThatFits(in: .vertical) {
            ForEach(Array(([sentence] + shorter).enumerated()), id: \.offset) { _, form in
                Text(form).font(.subheadline)
            }
        }
    }
}

/// The pass's columns with the battery's level now, on Hem's pass card
/// and Plan's. Only this reads the site, so a reading redraws the
/// columns, and only when the whole percent moves.
struct LevelNowColumns: View {
    let pass: PlanPass
    var grey = false
    var site: SiteModel?

    var body: some View {
        if pass.isBattery {
            BatteryPassFace(pass: pass, grey: grey, levelNow: site?.socPercent, now: site?.batteryNow)
        } else {
            PassColumns(pass: pass, grey: grey, levelNow: site?.socPercent, oneRow: true)
                .equatable()
        }
    }
}

/// The battery's pass as HannesB drew it: BATTERI over what it does and
/// when, TOPPRIS at the right, a bar of the charge with a bright cap and a
/// dot where a run under way has got to, a tick at the level the run
/// leaves it at, and under it the level from and to and the energy in all.
/// A car's pass keeps the three columns.
private struct BatteryPassFace: View {
    let pass: PlanPass
    let grey: Bool
    let levelNow: Double?
    /// Which way the battery runs on a live reading: the dot moves only
    /// while it does what the run says.
    var now: Flow.BatteryNow?
    @ScaledMetric(relativeTo: .headline) private var title: CGFloat = 17
    @ScaledMetric(relativeTo: .footnote) private var small: CGFloat = 13

    var body: some View {
        let levels = pass.levels(levelNow: levelNow)
        let hue = grey ? Theme.ink3 : (pass.kind == .gives ? Theme.gives : Theme.batteryNode)
        VStack(alignment: .leading, spacing: 5) {
            HStack(alignment: .bottom) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(PlanWord.passBattery.text)
                        .font(Theme.mono()).tracking(1.4)
                        .foregroundStyle(grey ? Theme.ink3 : Theme.amber)
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(pass.state).font(.system(size: title, weight: .semibold))
                        Text(pass.whenText).font(.system(size: small)).foregroundStyle(Theme.ink2).monospacedDigit()
                    }
                }
                Spacer(minLength: 8)
                VStack(alignment: .trailing, spacing: 2) {
                    Text(PlanWord.passTopPrice.text)
                        .font(Theme.mono()).tracking(1.4)
                        .foregroundStyle(Theme.ink2)
                    Text(pass.peak ?? "—").font(.system(size: title, weight: .semibold)).monospacedDigit()
                }
            }
            .foregroundStyle(grey ? Theme.ink3 : Theme.ink)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            bar(levels: levels, hue: hue)
                .frame(height: 8)
                .accessibilityHidden(true)
            HStack {
                Text(range(levels))
                Spacer(minLength: 8)
                Text(pass.totalText ?? "")
            }
            .font(.system(size: small))
            .monospacedDigit()
            .foregroundStyle(Theme.ink2)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 9)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(pass.spoken)
    }

    private func range(_ levels: (from: Double, to: Double)?) -> String {
        if let levels { return "\(Int(levels.from.rounded())) → \(Int(levels.to.rounded())) %" }
        return levelNow.map { "\(Int($0.rounded())) %" } ?? ""
    }

    /// The charge up to now in the battery's blue, its last 4.5 % a
    /// brighter cap while a run is under way, the dot on its end, and a
    /// white tick where the run ends.
    private func bar(levels: (from: Double, to: Double)?, hue: Color) -> some View {
        GeometryReader { geo in
            let w = geo.size.width
            let cur = ((pass.running ? levels?.from : levelNow) ?? 0).clamped / 100
            let cap = pass.running && levels != nil ? 0.045 : 0
            ZStack(alignment: .leading) {
                Capsule().fill(Theme.ink.opacity(0.1))
                UnevenRoundedRectangle(topLeadingRadius: 4, bottomLeadingRadius: 4, bottomTrailingRadius: cap > 0 ? 0 : 4, topTrailingRadius: cap > 0 ? 0 : 4)
                    .fill((grey ? Theme.ink3 : Theme.batteryNode).opacity(0.55))
                    .frame(width: w * max(0, cur - cap))
                if cap > 0 {
                    UnevenRoundedRectangle(bottomTrailingRadius: 4, topTrailingRadius: 4)
                        .fill(LinearGradient(colors: [hue.opacity(0.55), hue], startPoint: .leading, endPoint: .trailing))
                        .frame(width: w * cap)
                        .offset(x: w * (cur - cap))
                    // The drawing animates the dot for as long as the pass runs on
                    // the plan; it does not wait for the box to confirm (an old
                    // version here did, and the dot never showed on a quiet battery).
                    if !grey {
                        PassDot(hue: hue, gives: pass.kind == .gives)
                            .offset(x: w * cur - 6, y: 0)
                    }
                }
                if let to = levels?.to {
                    Capsule().fill(Theme.ink).frame(width: 2, height: 12)
                        .offset(x: w * min(0.99, max(0.01, to / 100)) - 1)
                }
            }
        }
    }
}

private extension Double {
    var clamped: Double { Swift.min(100, Swift.max(0, self)) }
}


/// The dot at the end of a run under way, as `dotb` and `dotf` draw it
/// every 2.4 s: a discharge's fades in and drifts 5 pt left as it goes,
/// a charge's drifts in from the left and fades out. With Reduce Motion it
/// stands still at half strength.
private struct PassDot: View {
    let hue: Color
    let gives: Bool
    @Environment(\.accessibilityReduceMotion) private var reduce

    private struct Phase {
        var opacity = 0.0
        var dx = 0.0
        var scale = 0.85
    }

    var body: some View {
        let dot = Circle()
            .fill(RadialGradient(colors: [Theme.ink.opacity(0.95), hue], center: .center, startRadius: 0, endRadius: 3.5))
            .frame(width: 6, height: 6)
            .shadow(color: hue.opacity(0.55), radius: 2.5)
        if reduce {
            dot.opacity(0.5)
        } else {
            dot.keyframeAnimator(initialValue: Phase(opacity: 0, dx: gives ? 0 : -5, scale: 0.8), repeating: true) { v, p in
                v.opacity(p.opacity).scaleEffect(p.scale).offset(x: p.dx)
            } keyframes: { _ in
                KeyframeTrack(\.opacity) {
                    if gives {
                        CubicKeyframe(0.9, duration: 0.65)
                        CubicKeyframe(0, duration: 1.75)
                    } else {
                        CubicKeyframe(0.9, duration: 1.65)
                        CubicKeyframe(0, duration: 0.75)
                    }
                }
                KeyframeTrack(\.dx) {
                    CubicKeyframe(gives ? -5 : 0, duration: 2.4)
                }
                KeyframeTrack(\.scale) {
                    CubicKeyframe(1.05, duration: 1.2)
                    CubicKeyframe(0.8, duration: 1.2)
                }
            }
        }
    }
}

/// The battery run under way breathes in the band, as `andas` has it:
/// brightness up and a glow of its own colour, 3.2 s round, for as long as
/// the plan has the run under way (the drawing does not wait for the box to
/// confirm it). With Reduce Motion it keeps a still glow.
struct NowPillBreath: View {
    let price: NowPrice
    let width: CGFloat
    let layout: NowPriceLayout
    var site: SiteModel?
    @Environment(\.accessibilityReduceMotion) private var reduce

    var body: some View {
        if price.live, !price.grey, width > 0,
           let run = price.batteryRuns.first(where: { $0.first <= price.nowIndex && price.nowIndex <= $0.last }) {
            let s = NowPriceLayout.span(first: run.first, last: run.last, grid: price.grid, width: width, scale: 3)
            let hue = PlanStripDrawing.hue(run.value)
            let pill = Capsule().fill(hue).frame(width: max(2, s.x1 - s.x0), height: NowPriceLayout.band)
            Group {
                if reduce {
                    pill.opacity(0.25).shadow(color: hue.opacity(0.6), radius: 3)
                } else {
                    pill.phaseAnimator([false, true]) { v, on in
                        v.opacity(on ? 0.35 : 0.06)
                            .shadow(color: hue.opacity(on ? 0.65 : 0), radius: on ? 3.5 : 0)
                    } animation: { _ in .easeInOut(duration: 1.6) }
                }
            }
            .blendMode(.plusLighter)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .offset(x: s.x0)
            .allowsHitTesting(false)
        }
    }
}
