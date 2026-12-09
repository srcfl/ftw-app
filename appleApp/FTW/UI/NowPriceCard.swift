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
    /// 13 pt, the chosen one lit, each a 44 pt target. Two plain calls, not
    /// a `ForEach`: the card may stand in a `ViewThatFits`, where SwiftUI can
    /// run a `ForEach` closure off the main thread while an animation runs
    /// (FB20692404).
    private var tabs: some View {
        HStack(spacing: 0) {
            dayTab(0)
            dayTab(1)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L("Show the price for"))
        .padding(.top, 5)
        .padding(.trailing, 10)
    }

    private func dayTab(_ d: Int) -> some View {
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
        let gutter = min(NowPriceLayout.leftGutter, width * 0.15)
        let plotW = width - gutter
        guard plotW > 0, let i = page.grid.index(atX: min(max(x - gutter, 0), plotW - 0.5), width: plotW) else { return }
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
                    .contentTransition(finger == nil ? .numericText() : .identity)
                    .fixedSize()
                Text(verbatim: unit)
                    .font(.system(size: unitSize))
                    .foregroundStyle(Theme.ink2)
                    .lineLimit(1)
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
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .padding(.top, 4)
        }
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
/// pass; VoiceOver reads each as a button that says the pass. The places
/// are worked out first, and the `ForEach` closure only makes a target:
/// under a `ViewThatFits` it may run off the main thread (FB20692404).
private struct NowPassTargets: View {
    let price: NowPrice
    @Binding var chosenID: String?

    var body: some View {
        GeometryReader { geo in
            let width = geo.size.width
            let chosen = price.pass(chosenID)?.id
            let spots = price.passes
                .filter { $0.isBattery && $0.first < price.grid.count }
                .map { PassSpot(pass: $0, rect: rect($0, width: width), chosen: $0.id == chosen) }
            let pick = $chosenID
            ForEach(spots, id: \.pass.id) { @Sendable spot in
                PassSpotButton(spot: spot, chosenID: pick)
            }
        }
    }

    private func rect(_ pass: PlanPass, width: CGFloat) -> CGRect {
        let gutter = min(NowPriceLayout.leftGutter, width * 0.15)
        let plotW = max(1, width - gutter)
        let first = max(pass.first, price.nowIndex)
        let x0 = gutter + price.grid.x(atMs: price.grid.startMs(first), width: plotW)
        let x1 = gutter + price.grid.x(atMs: price.grid.endMs(pass.last), width: plotW)
        let w = max(28, x1 - x0)
        let x = min(max(gutter, (x0 + x1) / 2 - w / 2), max(gutter, width - w))
        let top: CGFloat = -10, bottom = NowPriceLayout.band + NowPriceLayout.bandGap + 4
        return CGRect(x: x, y: top, width: w, height: bottom - top)
    }
}

/// Where a pass's tap target stands, and whether it is the chosen one.
private struct PassSpot: Sendable {
    let pass: PlanPass
    let rect: CGRect
    let chosen: Bool
}

private struct PassSpotButton: View {
    let spot: PassSpot
    @Binding var chosenID: String?

    var body: some View {
        let r = spot.rect
        Button {
            chosenID = spot.pass.id
        } label: {
            Color.clear
                .frame(width: r.width, height: r.height)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .position(x: r.midX, y: r.midY)
        .accessibilityLabel(spot.pass.spoken)
        .accessibilityAddTraits(spot.chosen ? .isSelected : [])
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
            // A closure that makes a view and nothing more, as `Legend` explains.
            ForEach(Array(([sentence] + shorter).enumerated()), id: \.offset) { @Sendable _, form in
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
    @Environment(\.tabShown) private var shown
    /// Behind, the plan's card keeps its level (`Kept`).
    @State private var kept = Kept<(level: Double?, now: Flow.BatteryNow?)>()

    var body: some View {
        let read = kept(shown) { (site?.socPercent, site?.batteryNow) }
        if pass.isBattery {
            BatteryPassFace(pass: pass, grey: grey, levelNow: read.level, now: read.now)
        } else {
            PassColumns(pass: pass, grey: grey, levelNow: read.level, oneRow: true)
                .equatable()
        }
    }
}

/// The battery's pass as a battery-shaped meter: BATTERI over what it does and
/// when, TOPPRIS at the right, a battery shell with solid blue up to the lower
/// level, a striped charge/discharge span with a direction arrow between Now and
/// Goal, and `Mål nn %`, `Nu nn %` and `totalt X,X kWh` underneath.
private struct BatteryPassFace: View {
    let pass: PlanPass
    let grey: Bool
    let levelNow: Double?
    var now: Flow.BatteryNow?
    @ScaledMetric(relativeTo: .headline) private var title: CGFloat = 17
    @ScaledMetric(relativeTo: .footnote) private var small: CGFloat = 13
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var resumeCount = 0

    var body: some View {
        let levels = pass.levels(levelNow: levelNow)
        let hue = grey ? Theme.ink3 : Theme.batteryNode
        let curPct = ((pass.running ? levels?.from : levelNow) ?? levels?.from ?? 0).clamped
        let goalPct = levels?.to.clamped
        let sv = AppWords.language == .sv
        VStack(alignment: .leading, spacing: 8) {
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

            batteryMeter(curPct: curPct, goalPct: goalPct, hue: hue)
                .frame(height: 36)
                .accessibilityHidden(true)

            footer(curPct: curPct, goalPct: goalPct, hue: hue, sv: sv)
                .frame(height: 22)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 11)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(pass.spoken)
    }

    @ViewBuilder
    private func batteryMeter(curPct: Double, goalPct: Double?, hue: Color) -> some View {
        let moving = pass.running && !grey && !reduceMotion && scenePhase == .active && goalPct != nil && abs((goalPct ?? curPct) - curPct) > 0.5
        ZStack {
            TimelineView(.animation(minimumInterval: PowerState.shared.lowPower ? 1.0 / 20 : nil, paused: !moving)) { tick in
            let raw = moving ? tick.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3.6) / 3.6 : 0
            // Smooth ease-in-out sweep over the active 70% of the cycle, resting calmly between sweeps.
            let u = min(1, raw / 0.7)
            let eased = u < 0.5 ? 4 * u * u * u : 1 - pow(-2 * u + 2, 3) / 2
            Canvas { g, size in
                let nubW: CGFloat = 4
                let nubH: CGFloat = 12
                let bodyRect = CGRect(x: 0.5, y: 0.5, width: max(10, size.width - nubW - 2), height: size.height - 1)
                let outer = Path(roundedRect: bodyRect, cornerRadius: 8)
                g.fill(outer, with: .color(Theme.ground.opacity(0.65)))
                g.stroke(outer, with: .color(Theme.ink.opacity(0.28)), lineWidth: 1)

                let nubRect = CGRect(x: bodyRect.maxX + 1, y: (size.height - nubH) / 2, width: nubW, height: nubH)
                g.fill(Path(roundedRect: nubRect, cornerRadius: 2), with: .color(Theme.ink.opacity(0.32)))

                let inner = bodyRect.insetBy(dx: 3, dy: 3)
                let innerClip = Path(roundedRect: inner, cornerRadius: 5)
                let curF = CGFloat(curPct / 100)
                let goalF = goalPct.map { CGFloat($0 / 100) } ?? curF
                let loF = min(curF, goalF)
                let hiF = max(curF, goalF)
                let loX = inner.minX + inner.width * loF
                let hiX = inner.minX + inner.width * hiF

                g.drawLayer { layer in
                    layer.clip(to: innerClip)
                    let blue = grey ? Theme.ink3 : Theme.batteryNode
                    if loF > 0 {
                        layer.fill(Path(CGRect(x: inner.minX, y: inner.minY, width: inner.width * loF, height: inner.height)),
                                   with: .color(blue.opacity(0.75)))
                    }
                    if hiX - loX > 1 {
                        let span = CGRect(x: loX, y: inner.minY, width: hiX - loX, height: inner.height)
                        layer.fill(Path(span), with: .color(hue.opacity(0.45)))
                        if moving, raw < 0.7 {
                            layer.drawLayer { sl in
                                sl.clip(to: Path(span))
                                let half = max(14, span.width * 0.28)
                                let travel = span.width + 2 * half
                                let cx = pass.kind == .gives
                                    ? span.maxX + half - CGFloat(eased) * travel
                                    : span.minX - half + CGFloat(eased) * travel
                                var sheen = sl
                                sheen.blendMode = .plusLighter
                                sheen.fill(
                                    Path(CGRect(x: cx - half, y: span.minY, width: 2 * half, height: span.height)),
                                    with: .linearGradient(
                                        Gradient(colors: [Theme.ink.opacity(0), Theme.ink.opacity(0.24), Theme.ink.opacity(0)]),
                                        startPoint: CGPoint(x: cx - half, y: span.minY),
                                        endPoint: CGPoint(x: cx + half, y: span.minY)
                                    )
                                )
                            }
                        }
                        if span.width >= 20 {
                            let arrow = g.resolve(Text(pass.kind == .gives ? "←" : "→")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(Theme.ground.opacity(0.85)))
                            layer.draw(arrow, at: CGPoint(x: span.midX, y: span.midY), anchor: .center)
                        }
                    }
                    if goalPct != nil {
                        let gx = inner.minX + inner.width * goalF
                        layer.fill(Path(CGRect(x: gx - 1, y: inner.minY, width: 2, height: inner.height)),
                                   with: .color(Theme.ink))
                    }
                }
            }
            }
            .id(resumeCount)
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { resumeCount += 1 }
        }
    }

    private func footer(curPct: Double, goalPct: Double?, hue: Color, sv: Bool) -> some View {
        Canvas { g, size in
            let nubW: CGFloat = 4
            let bodyW = max(10, size.width - nubW - 2)
            let innerMinX: CGFloat = 3.5
            let innerW = max(1, bodyW - 6)
            let curX = innerMinX + innerW * CGFloat(curPct / 100)
            let goalX = goalPct.map { innerMinX + innerW * CGFloat($0 / 100) }
            let curText = "\(sv ? "Nu" : "Now") \(Int(curPct.rounded())) %"
            let goalText = goalPct.map { "\(sv ? "Mål" : "Goal") \(Int($0.rounded())) %" }

            var rightLimit = size.width
            if let total = pass.totalText {
                let rTotal = g.resolve(Text(total).font(.system(size: small)).monospacedDigit().foregroundStyle(Theme.ink2))
                let tSize = rTotal.measure(in: size)
                g.draw(rTotal, at: CGPoint(x: size.width, y: 5), anchor: .topTrailing)
                rightLimit = max(40, size.width - tSize.width - 10)
            }

            func markerRect(text: String, x: CGFloat, color: Color) -> (GraphicsContext.ResolvedText, CGFloat, CGRect) {
                let r = g.resolve(Text(text).font(.system(size: small, weight: .medium)).monospacedDigit().foregroundStyle(color))
                let sz = r.measure(in: size)
                let half = sz.width / 2
                let center = min(max(half, x), max(half, rightLimit - half))
                return (r, center, CGRect(x: center - half, y: 6, width: sz.width, height: sz.height))
            }

            func drawTriangle(at x: CGFloat, color: Color) {
                var p = Path()
                p.move(to: CGPoint(x: x, y: 0))
                p.addLine(to: CGPoint(x: x + 4, y: 5))
                p.addLine(to: CGPoint(x: x - 4, y: 5))
                p.closeSubpath()
                g.fill(p, with: .color(color))
            }

            var goalBox: CGRect?
            if let goalX, let goalText {
                let (r, center, rect) = markerRect(text: goalText, x: goalX, color: Theme.ink)
                drawTriangle(at: goalX, color: Theme.ink)
                g.draw(r, at: CGPoint(x: center, y: 6), anchor: .top)
                goalBox = rect
            }

            let (rCur, curCenter, curRect) = markerRect(text: curText, x: curX, color: hue)
            let collides = goalBox.map { $0.insetBy(dx: -8, dy: 0).intersects(curRect) } ?? false
            if !collides {
                drawTriangle(at: curX, color: hue)
                g.draw(rCur, at: CGPoint(x: curCenter, y: 6), anchor: .top)
            }
        }
    }
}

private extension Double {
    var clamped: Double { Swift.min(100, Swift.max(0, self)) }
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
            let gutter = min(NowPriceLayout.leftGutter, width * 0.15)
            let plotW = max(1, width - gutter)
            let s = NowPriceLayout.span(first: run.first, last: run.last, grid: price.grid, width: plotW, scale: 3)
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
            .offset(x: gutter + s.x0)
            .allowsHitTesting(false)
        }
    }
}
