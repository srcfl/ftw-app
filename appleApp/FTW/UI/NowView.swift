import FTWKit
import SwiftUI

/// Now, the first screen, read at a glance and never scrolled: the energy
/// flowing through the home right now, and what comes next. The title is
/// the home's name, and the status line under it says whether this is now
/// and who controls the home; the mode changes in Plan. Every node of the
/// flow opens its own view; the plan opens the plan, and its price the
/// price.
///
/// One fixed page, laid out from the height of the screen (`NowLayout`):
/// the plan holds the foot, the flow gets a share of the room above it and
/// sits in its middle, and the plan's price row takes a share of what the
/// flow leaves. Each part keeps its size whatever arrives, so nothing
/// moves when the box answers. The plan's strip keeps that height and
/// place on Plan too (`StripPlace`). In a window wider than it is high, as
/// the iPhone app gets on an iPad turned on its side, the flow and the plan
/// stand side by side instead, each its own column (a tester's iPad,
/// 10 Nov 2026: stacked in that window the corners ran into each other).
/// At the accessibility sizes each node gets a row of its own instead, so
/// its figure can grow with the text.
///
/// Until an owner answers it, the one-time research ask stands over the
/// page (`ResearchAsk`; Fredrik, 1 Dec 2026: very visible), and the flow
/// and the plan lay out in the room it leaves.
///
/// Lane 0 drives it. Nothing here asks the box on a timer: the readings
/// arrive on the stream, the price when the day or the published window
/// turns. Each part is its own small view reading only what it shows, so a
/// frame redraws the numbers that moved and nothing else.
struct NowView: View {
    let app: AppModel
    let home: HomeModels
    let zoom: Namespace.ID
    @Environment(\.dynamicTypeSize) private var typeSize

    private var site: SiteModel { home.site }

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(Theme.ground)
            // The first content is the first reading on screen, from the
            // cache or the box, not the bare shape before it.
            .onChange(of: site.session.fields.isEmpty, initial: true) { _, empty in
                if !empty { LaunchClock.mark("first content") }
            }
            // The research ask paints from the phone's copy; the box's
            // answer, asked at most every five minutes, corrects it.
            .task(id: site.session.phase == .streaming) { await home.research.load(maxAgeMs: 300_000) }
            .onAppear {
                home.prices.activate()
                home.nodes.mode.activate()
                home.nodes.plan.activate()
            }
            .onDisappear {
                home.prices.deactivate()
                home.nodes.mode.deactivate()
                home.nodes.plan.deactivate()
            }
    }

    @ViewBuilder private var content: some View {
        switch site.session.phase {
        case .booting:
            Notice(title: L("Your box is starting"), text: L("This can take a few minutes after an update."), hint: site.session.boot.map { "\($0.pct)%" })
        case .terminated:
            Notice(title: L("Access ended"), text: site.session.terminated == .revoked ? L("Your access to this home was withdrawn by its owner.") : L("This session ended.")) {
                if site.session.terminated == .revoked {
                    Button(L("Your box won't let this phone in?")) { app.recovering = true }.buttonStyle(.quiet)
                }
            }
        default:
            Group {
                if typeSize.isAccessibilitySize {
                    NowList(app: app, home: home, zoom: zoom)
                } else {
                    PullPage { _ in
                        VStack(spacing: 0) {
                            ResearchAsk(research: home.research)
                            NowPage(app: app, home: home, zoom: zoom)
                        }
                    }
                }
            }
            .animation(Theme.spring, value: home.research.asks)
            .sensoryFeedback(.success, trigger: home.research.answered) { _, answered in answered }
        }
    }
}

/// The one-time research ask, over the page while it asks
/// (`ResearchShare.asks`: an owner, once). It takes its room from the top.
private struct ResearchAsk: View {
    let research: ResearchShare
    /// Room round the card: the fixed page's, or none in the list, whose
    /// own spacing serves.
    var room = EdgeInsets(top: 8, leading: 16, bottom: 16, trailing: 16)

    var body: some View {
        if research.asks {
            ResearchCard(research: research)
                .frame(maxWidth: NowColumn.readable)
                .padding(room)
                .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}

/// The fixed page. The plan holds the foot at a height that does not
/// depend on what the plan says; the flow is placed in the room above.
private struct NowPage: View {
    let app: AppModel
    let home: HomeModels
    let zoom: Namespace.ID

    var body: some View {
        NowColumn {
            FlowSection(site: home.site, loadpoints: home.loadpoints, zoom: zoom, canCommand: home.site.canConfigure && home.site.heardFromBox)
            PlanSlot(app: app, home: home, zoom: zoom)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, StripPlace.foot)
    }
}

/// Places Now's two parts by `StripPlace`, which Plan reads too: the plan
/// at the foot, at its least height plus what its price row grows by
/// (`NowLayout`), and the flow centred in the room above. The plan's least
/// height is the same whatever it says, so the places come from the screen
/// and the home's shape alone. A window wider than it is high gets two
/// columns: the flow on the left at the window's height, the plan on the
/// right, centred. Each column, and the single one, is at most `readable`
/// wide.
private struct NowColumn: Layout {
    static let readable: CGFloat = 640
    static let gap: CGFloat = 24

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        proposal.replacingUnspecifiedDimensions()
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard subviews.count == 2 else { return }
        let flow = subviews[0], plan = subviews[1]
        if StripPlace.sideBySide(bounds.size) {
            let column = min(Self.readable, (bounds.width - Self.gap) / 2)
            let x = bounds.midX - (2 * column + Self.gap) / 2
            flow.place(at: CGPoint(x: x, y: bounds.minY), anchor: .topLeading, proposal: ProposedViewSize(width: column, height: bounds.height))
            let tall = plan.sizeThatFits(ProposedViewSize(width: column, height: bounds.height)).height
            plan.place(at: CGPoint(x: x + column + Self.gap, y: bounds.midY - tall / 2), anchor: .topLeading,
                       proposal: ProposedViewSize(width: column, height: tall))
            return
        }
        let width = min(Self.readable, bounds.width)
        let x = bounds.midX - width / 2
        let least = plan.sizeThatFits(ProposedViewSize(width: width, height: 0)).height
        let place = StripPlace(column: bounds.height, plan: least, least: flow[FlowLeast.self])
        plan.place(at: CGPoint(x: x, y: bounds.minY + place.planTop), anchor: .topLeading, proposal: ProposedViewSize(width: width, height: place.planHeight))
        flow.place(at: CGPoint(x: x, y: bounds.minY + place.now.above), anchor: .topLeading, proposal: ProposedViewSize(width: width, height: place.now.flow))
    }
}

/// The height the home's shape needs, from the flow to the page's layout.
private struct FlowLeast: LayoutValueKey {
    static let defaultValue = NowLayout.minFlow
}

/// The accessibility sizes: a row per node, then the plan. Only here may Now
/// scroll, since a figure that grows with the text needs the room.
private struct NowList: View {
    @Environment(\.pull) private var pull
    let app: AppModel
    let home: HomeModels
    let zoom: Namespace.ID

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                ResearchAsk(research: home.research, room: EdgeInsets())
                NodeList(readings: FlowSection.readings(site: home.site, loadpoints: home.loadpoints), zoom: zoom)
                PlanSlot(app: app, home: home, zoom: zoom)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
        // Always, so a pull refreshes even while the rows fit.
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await pull() }
    }
}

/// A screen with nothing to draw yet but a sentence: the box starting, or
/// access ended.
private struct Notice<Actions: View>: View {
    let title: String
    let text: String
    var hint: String?
    @ViewBuilder var actions: Actions

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Title(title)
            Text(text)
            if let hint { Hint(hint) }
            actions
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: 640, alignment: .leading)
    }
}

extension Notice where Actions == EmptyView {
    init(title: String, text: String, hint: String? = nil) {
        self.init(title: title, text: text, hint: hint) { EmptyView() }
    }
}

/// The foot of Now: the plan, or, on a phone that has never heard from its
/// box, what is true about that once the wait has run out. The plan's
/// shape holds the room either way, so the flow above never moves.
private struct PlanSlot: View {
    let app: AppModel
    let home: HomeModels
    let zoom: Namespace.ID

    private var site: SiteModel { home.site }

    /// Paired, never a reading, and the app has stopped expecting one soon.
    private var nothingYet: Bool {
        guard !app.isDemo, site.session.fields.isEmpty else { return false }
        return app.connectHelp != nil || site.freshness(noCarrier: false).tone == .lost
    }

    var body: some View {
        // The car row's place follows the ring's: the car's corner and its
        // row come and go together, from the same nodes.
        let hasCar = FlowSection.readings(site: site, loadpoints: home.loadpoints).contains { $0.node == .car }
        ZStack(alignment: .topLeading) {
            VStack(alignment: .leading, spacing: StripPlace.carGap) {
                if hasCar { NowCarRow(home: home, zoom: zoom) }
                PlanSection(site: site, models: home.nodes, control: home.control, prices: home.prices, loadpoints: home.loadpoints, zoom: zoom)
            }
                .opacity(nothingYet ? 0 : 1)
                .allowsHitTesting(!nothingYet)
                .accessibilityHidden(nothingYet)
            if nothingYet {
                NothingYet(app: app)
                    .transition(.opacity)
            }
        }
        .animation(Theme.spring, value: nothingYet)
    }
}

/// The car under the ring: its goal and its level, and a door into the
/// car's view. On a box that keeps cars, the car by name; on one that does
/// not, the charger's car. The row is there whenever the ring has a car,
/// from the cache on frame one, and holds the shape of its two lines until
/// the box has said, so the page never moves when the cars arrive.
private struct NowCarRow: View {
    let home: HomeModels
    let zoom: Namespace.ID

    /// What the row says, and where it goes.
    struct Line: Equatable {
        var title: String
        var detail: String
        /// The level is FTW's assumption or estimate, not the car's.
        var guessed: Bool
        var plugged: Bool
        var route: HomeRoute
    }

    @MainActor
    static func line(_ home: HomeModels) -> Line? {
        let cars = home.cars, chargers = home.loadpoints
        let now = home.site.minuteMs, zone = chargers.zone
        let date = Date(timeIntervalSince1970: now / 1000)
        if cars.keepsCars, let car = cars.ordered.first {
            let level = cars.level(car)
            let goal = car.goal.map { CarsModel.schedule($0, nowMs: now, zone: zone) }
            return Line(
                title: goal.map { "\(car.shownName) · \(EVText.goal($0, at: date, zone: zone))" } ?? car.shownName,
                detail: level.map { "\(CarText.percent($0)) · \(CarText.origin($0, nowMs: now, zone: zone))" } ?? C("Level unknown"),
                guessed: level?.guessed == true,
                plugged: cars.charger(of: car)?.pluggedIn == true,
                route: .car(car.id)
            )
        }
        guard let lp = chargers.points.first(where: \.pluggedIn) ?? chargers.points.first else { return nil }
        let level = chargers.carLevel
        let guessed = level.map { [.assumed, .estimated, .unconfirmed].contains($0.origin) } ?? false
        let goal = lp.schedule.map { EVText.goal($0, at: date, zone: zone) } ?? L("No goal")
        return Line(
            title: "\(L("Car")) · \(goal)",
            detail: level.map { "\(guessed ? "≈\u{00A0}" : "")\(AppWords.percent($0.pct)) · \(EVText.originShort($0, zone: zone))" } ?? (lp.pluggedIn ? C("Level unknown") : L("Not plugged in")),
            guessed: guessed,
            plugged: lp.pluggedIn,
            route: .car(lp.id)
        )
    }

    var body: some View {
        let line = Self.line(home)
        let shown = line ?? Line(title: L("Car"), detail: C("Level unknown"), guessed: false, plugged: false, route: .car(nil))
        NavigationLink(value: shown.route) {
            CarRowFace(title: shown.title, detail: shown.detail, guessed: shown.guessed, plugged: shown.plugged,
                       live: home.site.isLive, placeholder: line == nil)
        }
        .buttonStyle(.plain)
        .disabled(line == nil)
        .matchedTransitionSource(id: shown.route, in: zoom)
        .animation(Theme.spring, value: line)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("now.car")
    }
}

/// The car row's face: the icon, its two lines and the chevron, at least
/// 48 pt tall. Plan lays out one with no words, hidden, to know how far
/// under Now's plan block the strip starts at this text size
/// (`StripPlace`): each line is one line at the sizes where Now is a page.
struct CarRowFace: View {
    let title: String
    let detail: String
    /// The level is FTW's assumption or estimate, not the car's.
    var guessed = false
    var plugged = false
    /// Light means live: the car's colour while the home is live, ink once
    /// it is not, as the ring's nodes do.
    var live = false
    var placeholder = false
    @Environment(\.dynamicTypeSize) private var typeSize
    /// The icon's column grows with the text, so it never hangs over it.
    @ScaledMetric(relativeTo: .title3) private var iconWidth: CGFloat = 32

    /// The row's shape and no words, for Plan to measure.
    static let shape = CarRowFace(title: " ", detail: " ")

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: plugged ? "bolt.car.fill" : "car.side.fill")
                .font(.title3)
                .foregroundStyle(live ? Theme.car : Theme.ink3)
                .frame(width: iconWidth)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.ink)
                Text(detail)
                    .font(.footnote)
                    .foregroundStyle(guessed ? Theme.ink3 : Theme.ink2)
                    .monospacedDigit()
            }
            // One line each, scaled a little; at the accessibility
            // sizes the words wrap rather than end in "…".
            .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
            .minimumScaleFactor(typeSize.isAccessibilitySize ? 1 : 0.85)
            .redacted(reason: placeholder ? .placeholder : [])
            Spacer(minLength: 0)
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.ink3)
        }
        .frame(minHeight: 48)
        .contentShape(Rectangle())
    }
}

/// Paired, and not one reading has ever arrived. A hollow house would
/// read as a home at zero, so this says what is true instead.
private struct NothingYet: View {
    let app: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(L("Nothing from your box yet"))
                .font(.headline)
                .foregroundStyle(Theme.ink)
            Text(app.connectHelp ?? L("This phone keeps trying on its own."))
                .font(.subheadline)
                .foregroundStyle(Theme.ink2)
                .fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 16) {
                RetryButton(app: app)
                Button(L("Your box won't let this phone in?")) { app.recovering = true }
                    .buttonStyle(.quiet)
            }
            .font(.subheadline.weight(.semibold))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityIdentifier("now.nothingYet")
    }
}

// MARK: The flow

/// The flow in the height the page gives it, from the room and the home's
/// shape (`NowLayout`), which the node set fixes from the cache on frame
/// one.
private struct FlowSection: View {
    let site: SiteModel
    let loadpoints: LoadpointsModel
    let zoom: Namespace.ID
    let canCommand: Bool

    /// What the drawing shows (`NowFlow.drawn`).
    @MainActor
    static func readings(site: SiteModel, loadpoints: LoadpointsModel) -> [NodeReading] {
        NowFlow.drawn(site: site, loadpoints: loadpoints)
    }

    var body: some View {
        let readings = Self.readings(site: site, loadpoints: loadpoints)
        FlowDiagram(readings: readings, readingAt: site.lastFrameAtMs, zoom: zoom, car: carActions)
            // A drawing with fixed places: its figures grow with the text
            // to the largest standard size, its names stop at the default
            // one. Capped here, so the drawing's scaled sizes see the cap.
            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            .layoutValue(key: FlowLeast.self, value: FlowPlan.least(readings.map(\.node)))
            .sensoryFeedback(trigger: carPoint.flatMap { loadpoints.outcome(hold: $0)?.tone }) { _, tone in ModeSheet.feedback(tone) }
    }

    /// The charger with a car in it, else the first.
    private var carPoint: Loadpoint? {
        loadpoints.points.first { $0.pluggedIn } ?? loadpoints.points.first
    }

    private var carActions: CarActions? {
        guard canCommand, let lp = carPoint, lp.pluggedIn, !loadpoints.holdSending(lp) else { return nil }
        let paused = EVText.isPaused(lp)
        let holding = EVText.isHolding(lp)
        let model = loadpoints
        return CarActions(
            chargeNow: holding ? nil : { Task { await model.chargeNow(lp) } },
            pause: paused ? nil : { Task { await model.pause(lp) } },
            backToPlan: holding || paused || lp.manualRestoreUnconfirmed ? { Task { await model.backToPlan(lp) } } : nil
        )
    }
}

/// Now's nodes as rows, for the largest text: the home first, then each
/// node with its figure, its word and how full. A node that is not live is
/// drawn in ink. Each row is the same door as its bubble.
private struct NodeList: View {
    let readings: [NodeReading]
    let zoom: Namespace.ID
    /// The figure grows with the text, the way the drawing's cannot.
    @ScaledMetric(relativeTo: .title) private var figure: CGFloat = 28

    var body: some View {
        let ordered = readings.filter { $0.node == .home } + readings.filter { $0.node != .home }
        VStack(spacing: 0) {
            ForEach(Array(ordered.enumerated()), id: \.element.id) { i, r in
                if i > 0 { Divider().overlay(Theme.line) }
                NavigationLink(value: HomeRoute.node(r.node)) {
                    row(r)
                }
                .buttonStyle(.plain)
                .matchedTransitionSource(id: HomeRoute.node(r.node), in: zoom)
                .accessibilityIdentifier("now.node.\(r.node.rawValue)")
            }
        }
    }

    private func row(_ r: NodeReading) -> some View {
        let live = r.freshness.live
        let color = live ? Theme.color(r.tone) : Theme.fgMuted
        return VStack(alignment: .leading, spacing: 2) {
            Label {
                // One word on one line: smaller before it breaks.
                Text(r.node.title).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.fgDim)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
            } icon: {
                Image(systemName: NodeLook.symbol(r.node, levelPct: r.levelPct, flowing: r.flowing)).foregroundStyle(color)
            }
            NodeValue(watts: r.watts, size: figure)
                .foregroundStyle(r.watts == nil ? Theme.fgMuted : (r.node == .home ? Theme.fg : color))
            Text(r.word).font(.body).foregroundStyle(Theme.fgDim)
            if let level = r.levelPct {
                Text(AppWords.percent(level)).font(Theme.percent(.body)).foregroundStyle(r.levelAssumed ? Theme.fgMuted : Theme.fg)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 10)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(r.node.title)
        .accessibilityValue(NodeLook.spoken(r))
        .accessibilityHint(L("Opens live readings, history and the plan."))
        .accessibilityAddTraits(.isButton)
    }
}

// MARK: The plan, with the price under it

private struct PlanSection: View {
    let site: SiteModel
    let models: NodeModels
    let control: ControlCheck
    let prices: PriceModel
    let loadpoints: LoadpointsModel
    let zoom: Namespace.ID
    /// The pass a tap chose on the strip.
    @State private var chosenID: String?
    @AppStorage(PriceShown.feesKey, store: PriceShown.defaults) private var fees = true
    @AppStorage(PriceShown.vatKey, store: PriceShown.defaults) private var vat = true

    var body: some View {
        // The plan marks the minute, not the second: it redraws once a
        // minute however often the clock ticks.
        let minute = site.minuteMs
        // The price this phone chose to show, in the strip and its header.
        let choice = PriceShown(fees: fees, vat: vat)
        let window = prices.prices.map(choice.apply)
        let current = window.flatMap { w in w.slots.first { minute >= $0.startMs && minute < $0.startMs + $0.durationMs } }
        let shown = models.planShare.shown(nowMs: minute)
        let hasCar = !loadpoints.points.isEmpty
        let strip = PlanStrip.build(shown.entry, moment: shown.moment, hasCar: hasCar, prices: window?.slots)
        // The strip stays the plan. Its line says what happens now when
        // that is not the plan.
        let offPlan = shown.moment.state == .plan ? control.planWords : nil
        PlanStripView(
            strip: strip,
            sentence: offPlan?.sentence ?? shown.moment.nextText,
            shorter: offPlan?.shorter ?? shown.moment.nextShorter,
            placeholder: shown.moment.placeholder,
            priceNow: current.map { PriceStrip.whole($0.totalMinor, window?.currency) },
            unit: PriceUnits.unit(window?.currency).label.uppercased(),
            fade: StripFade.make(models.planShare.before, strip: strip, nowMs: minute, hasCar: hasCar),
            zoom: zoom,
            chosenID: $chosenID,
            sentenceFirst: offPlan != nil,
            priceLabel: window.map { PriceShown.label(choice.kind(vatPermille: $0.vatPermille)) },
            site: site
        )
        .equatable()
        // Capped where it is placed, so the strip's scaled sizes read the
        // cap too.
        .fitCap(.xLarge)
    }
}
