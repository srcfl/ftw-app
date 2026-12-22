import FTWKit
import SwiftUI

/// Now, the first screen, titled "Hem" as HannesB's drawing has it
/// (`design/nu.dc.html`): the energy flowing through the home right now,
/// and what comes next. The status line under the title says whether this
/// is now and who controls the home; the mode changes in Plan. Every node
/// of the flow opens its own view, the car's corner the car's; the price
/// card opens the price, and the pass under it the plan.
///
/// On a phone the page fits one screen, the iPhone SE included (Fredrik,
/// 8 Dec 2026: "informationen som finns på skärmen ska få plats på
/// skärmen"). The flow takes the room the cards leave; under it the price
/// card, then one row of cards in brief: the pass, the car and the night,
/// each a door to the whole of it (`NowFit`). Where the home's shape needs
/// more height, the price comes in brief too. Each part keeps its size
/// whatever arrives, so nothing moves when the box answers. In a window
/// wider than it is high, as the iPhone app gets on an iPad turned on its
/// side, the flow and the plan stand side by side instead, each its own
/// column, with the pass card whole. At the accessibility sizes each node
/// gets a row of its own, so its figure can grow with the text, and the
/// page scrolls.
///
/// Until an owner answers it, the one-time research ask stands in the bar's
/// trailing corner and opens in a sheet (`ResearchAsk`; Fredrik, 1 Dec
/// 2026: very visible), so it takes no room from the page.
///
/// Lane 0 drives it. Nothing here asks the box on a timer: the readings
/// arrive on the stream, the price when the day or the published window
/// turns. Each part is its own small view reading only what it shows, so a
/// frame redraws the numbers that moved and nothing else.
struct NowView: View {
    let app: AppModel
    let home: HomeModels
    /// The devices' sheet, which a home without devices opens from here.
    @Binding var sheet: HomeSheet?
    @Environment(\.dynamicTypeSize) private var typeSize
    /// The research ask's sheet is open.
    @State private var asking = false

    private var site: SiteModel { home.site }

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(Theme.ground)
            // The first content is the first reading on screen, from the
            // cache or the box, not the bare shape before it.
            .onChange(of: !site.standing.hasReadings, initial: true) { _, empty in
                if !empty { LaunchClock.mark("first content") }
            }
            // The research ask paints from the phone's copy; the box's
            // answer, asked at most every five minutes, corrects it.
            .task(id: site.standing.phase == .streaming) { await home.research.load(maxAgeMs: 300_000) }
            // What the home still lacks, asked when the box is there, when
            // it knows this phone as an owner's, and when its first reading
            // comes: a device added from another phone ends the asking here.
            .task(id: [site.standing.phase == .streaming, site.canConfigure && site.hasPassthrough, site.standing.hasReadings]) { await home.start.load() }
            .animation(.easeOut(duration: 0.25), value: home.start.addsDevices)
            .toolbar {
                // The ask about research waits until the home has its devices.
                if home.research.asks, !home.start.addsDevices {
                    ToolbarItem(placement: .topBarTrailing) {
                        ResearchAsk { asking = true }
                    }
                }
            }
            .sheet(isPresented: $asking) { ResearchSheet(research: home.research) }
            // Answered, here or elsewhere: the sheet goes with the flask.
            .onChange(of: home.research.asks) { _, asks in if !asks { asking = false } }
            .onAppear {
                home.prices.activate()
                home.nodes.mode.activate()
                home.nodes.plan.activate()
                home.night.activate()
            }
            .onDisappear {
                home.prices.deactivate()
                home.nodes.mode.deactivate()
                home.nodes.plan.deactivate()
                home.night.deactivate()
            }
    }

    @ViewBuilder private var content: some View {
        switch site.standing.phase {
        case .booting:
            Notice(title: L("Your box is starting"), text: L("This can take a few minutes after an update."), hint: site.standing.boot.map { "\($0.pct)%" })
        case .terminated:
            Notice(title: L("Access ended"), text: site.standing.terminated == .revoked ? L("Your access to this home was withdrawn by its owner.") : L("This session ended.")) {
                if site.standing.terminated == .revoked {
                    Button(L("Your box won't let this phone in?")) { app.recovering = true }.buttonStyle(.quiet)
                }
            }
        default:
            if home.start.addsDevices {
                // Nothing to draw a flow from yet: the home says where its
                // devices are added, in the flow's place.
                AddDevices(page: app.boxSetupPage(of: site))
                    .transition(.opacity)
                    // A device is added outside the app, and nothing tells
                    // the app when: while the home asks, the box is asked
                    // again every few seconds. The first device ends it.
                    .task {
                        while !Task.isCancelled {
                            try? await Task.sleep(for: .seconds(5))
                            await home.start.load()
                        }
                    }
            } else {
                Group {
                    if typeSize.isAccessibilitySize {
                        NowList(app: app, home: home)
                    } else {
                        GeometryReader { geo in
                            if StripPlace.sideBySide(geo.size) {
                                PullPage { _ in NowPage(app: app, home: home) }
                            } else {
                                NowFit(app: app, home: home)
                            }
                        }
                    }
                }
                .haptic(trigger: home.research.answered) { _, answered in answered ? .success : nil }
                .transition(.opacity)
            }
        }
    }
}

/// A paired home with no device yet, as a new box's is: what FTW needs, and
/// where it is given. The app adds no device. The box's own page does, on
/// the home's network, and so does an assistant the owner has let in.
private struct AddDevices: View {
    /// The box's guide, on its own page.
    let page: URL?
    @Environment(\.openURL) private var openURL

    var body: some View {
        ScrollView {
            VStack(spacing: 22) {
                Image(systemName: "dot.radiowaves.left.and.right")
                    .font(.system(size: 34, weight: .medium))
                    .foregroundStyle(Theme.solar)
                    .frame(width: 88, height: 88)
                    .background(Theme.solar.opacity(0.14), in: Circle())
                    .accessibilityHidden(true)
                VStack(spacing: 8) {
                    Text(L("Add your devices"))
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(Theme.fg)
                    Text(L("FTW shows your home once it reads your inverter, battery, meter or charger."))
                        .foregroundStyle(Theme.fgDim)
                    Text(L("Add them on the box's page, on your home Wi-Fi, or ask your AI assistant."))
                        .foregroundStyle(Theme.fgDim)
                }
                .multilineTextAlignment(.center)
                VStack(spacing: 10) {
                    SetupButton(L("Open the box's page")) {
                        if let page { openURL(page) }
                    }
                    .accessibilityIdentifier("start.page")
                    Button(AboutWords.text("Ask your AI assistant")) { openURL(Origin.assistantURL()) }
                        .buttonStyle(.quiet)
                        .accessibilityIdentifier("start.assistant")
                }
                .padding(.top, 6)
            }
            .padding(.horizontal, 28)
            .padding(.vertical, 24)
            .frame(maxWidth: 480)
            .frame(maxWidth: .infinity)
            .containerRelativeFrame(.vertical, alignment: .center)
        }
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("start.devices")
    }
}

/// The one-time research ask (`ResearchShare.asks`: an owner, once), in the
/// bar's trailing corner: a flask, as the bar draws its buttons, and a tap
/// opens the ask itself in a sheet.
private struct ResearchAsk: View {
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            Label(ResearchWords.text("Help FTW plan better"), systemImage: "flask")
        }
        .accessibilityIdentifier("research.ask")
    }
}

/// Now on a phone, fitted to one screen (Fredrik, 8 Dec 2026), as Plan
/// is: the flow is the picture and takes the room the cards leave, never
/// less than the home's shape needs (`FlowPlan.least`); the price card and
/// the row of cards in brief stand at the foot at their own height. Where
/// they do not fit under the flow, the price comes in brief too. The
/// scroll view is there for the pull alone while it all fits.
private struct NowFit: View {
    @Environment(\.pull) private var pull
    @Environment(\.dynamicTypeSize) private var typeSize
    let app: AppModel
    let home: HomeModels
    /// The page's height between the bar and the tab menu.
    @State private var height: CGFloat = 0

    /// Air under the bar and over the tab menu. On the iPhone SE the page
    /// has 529 pt; the four-corner flow at its least, the price card and
    /// the row take 520 of them.
    static let inset: CGFloat = 2
    /// Between the flow and the price card, and between the cards: as
    /// between the cards of the row.
    static let gap: CGFloat = 8

    var body: some View {
        ScrollView {
            FitColumn(room: FitColumn.room(height, inset: Self.inset, typeSize: typeSize), least: 0, spacing: Self.gap) {
                FlowSection(site: home.site, loadpoints: home.loadpoints, cars: home.cars, canCommand: home.site.canConfigure && home.site.heardFromBox, fits: true)
                    .padding(.horizontal, 4)
                // Offered the room the flow leaves, so the price card can
                // give way to the price in brief (`PlanSection`).
                PlanSlot(app: app, home: home, tiles: true)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, Self.inset)
            .frame(maxWidth: NowColumn.readable)
            .frame(maxWidth: .infinity)
        }
        .onGeometryChange(for: CGFloat.self) { FitColumn.height($0) } action: { height = $0 }
        // Always, so a pull refreshes while it all fits.
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await pull() }
        .topOnEntry()
    }
}

/// The page in a window wider than it is high: the flow and the plan side
/// by side, each column laid out from the window's height.
private struct NowPage: View {
    let app: AppModel
    let home: HomeModels
    /// The flow and the plan stand side by side (`StripPlace.sideBySide`).
    @State private var wide = false

    var body: some View {
        NowColumn {
            FlowSection(site: home.site, loadpoints: home.loadpoints, cars: home.cars, canCommand: home.site.canConfigure && home.site.heardFromBox)
            if wide {
                // A window too short for both cards at their least (the
                // iPhone app on its side) scrolls the cards in their own
                // column; the flow keeps its place.
                ViewThatFits(in: .vertical) {
                    plan
                    ScrollView { plan }
                        .scrollBounceBehavior(.basedOnSize)
                        .scrollIndicators(.hidden)
                }
            } else {
                plan
            }
        }
        .onGeometryChange(for: Bool.self) { StripPlace.sideBySide($0.size) } action: { wide = $0 }
        .padding(.horizontal, 16)
        .padding(.bottom, StripPlace.foot)
    }

    private var plan: some View { PlanSlot(app: app, home: home) }
}

/// Places Now's two parts by `StripPlace`: the plan's cards at the foot,
/// at their least height plus what the price chart grows by (`NowLayout`),
/// and the flow centred in the room above. The plan's least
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
        // The cards at their own height: a zero height would let their
        // words shrink and the measure come out short.
        let least = plan.sizeThatFits(ProposedViewSize(width: width, height: nil)).height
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

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                NodeList(readings: FlowSection.readings(site: home.site, loadpoints: home.loadpoints), carName: FlowSection.carName(home.cars))
                PlanSlot(app: app, home: home)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
        // Always, so a pull refreshes even while the rows fit.
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await pull() }
        .topOnEntry()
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
    /// The pass in brief in the row of cards, where the page fits one
    /// screen.
    var tiles = false

    private var site: SiteModel { home.site }

    /// Paired, never a reading, and the app has stopped expecting one soon.
    private var nothingYet: Bool {
        guard !app.isDemo, !site.standing.hasReadings else { return false }
        return app.connectHelp != nil || site.tone == .lost
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            PlanSection(site: site, models: home.nodes, control: home.control, prices: home.prices, loadpoints: home.loadpoints, night: home.night, tiles: tiles)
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
    let cars: CarsModel
    let canCommand: Bool
    /// The page fits one screen: the flow never takes less than the home's
    /// shape needs, so a page short of that grows and scrolls.
    var fits = false

    /// What the drawing shows (`NowFlow.drawn`).
    @MainActor
    static func readings(site: SiteModel, loadpoints: LoadpointsModel) -> [NodeReading] {
        NowFlow.drawn(site: site, loadpoints: loadpoints)
    }

    /// The car's name in its corner: on a box that keeps cars, the car on
    /// the charger with a cable in, else the first; else none, and the
    /// corner says "Car".
    @MainActor
    static func carName(_ cars: CarsModel) -> String? {
        cars.keepsCars ? cars.shownCar?.shownName : nil
    }

    var body: some View {
        let readings = Self.readings(site: site, loadpoints: loadpoints)
        let least = FlowPlan.least(readings.map(\.node))
        FlowDiagram(readings: readings, readingAt: site.lastFrameAtMs, car: carActions, carName: Self.carName(cars))
            // A drawing with fixed places: its figures grow with the text
            // to the largest standard size, its names stop at the default
            // one. Capped here, so the drawing's scaled sizes see the cap.
            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            .frame(minHeight: fits ? least : nil)
            .layoutValue(key: FlowLeast.self, value: least)
            .haptic(trigger: carPoint.flatMap { loadpoints.outcome(hold: $0)?.tone }) { _, tone in tone?.haptic }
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
    var carName: String?
    /// The figure grows with the text, the way the drawing's cannot.
    @ScaledMetric(relativeTo: .title) private var figure: CGFloat = 28

    var body: some View {
        let ordered = readings.filter { $0.node == .home } + readings.filter { $0.node != .home }
        VStack(spacing: 0) {
            ForEach(Array(ordered.enumerated()), id: \.element.id) { i, r in
                if i > 0 { Divider().overlay(Theme.line) }
                RouteLink(route: .node(r.node)) {
                    row(r)
                }
                .buttonStyle(.plain)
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
                Text(r.node == .car ? carName ?? r.node.title : r.node.title).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.fgDim)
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

// MARK: The price, and the pass under it

/// The row of cards in brief, with the car's card read here. Whether the
/// car will reach its goal reads its level and the clock, which move with
/// each reading: read here, they draw this row again, not the plan and the
/// price above it.
private struct GlanceCards: View {
    let loadpoints: LoadpointsModel
    let minute: Double
    let night: NightSummary?
    var plan: (card: HomeGlance.Card, hue: Color)?
    var price: HomeGlance.Card?
    let openCar: () -> Void
    let openNight: () -> Void

    var body: some View {
        let glance = HomeGlance.make(loadpoints: loadpoints.points, nowMs: minute, zone: loadpoints.zone, readiness: loadpoints.readiness, night: night)
        HomeCards(glance: glance, plan: plan, price: price, openCar: openCar, openNight: openNight)
    }
}

/// The plan's two cards under the ring: the price over the day with the
/// battery's runs over it, and the pass a tap on a run chose, or the one
/// under way or next. Where the page fits one screen the pass is the first
/// card of the row in brief: what it does and until when, a door to the
/// plan, where it is whole. Where the room is shorter still, the price
/// comes in brief too.
private struct PlanSection: View {
    let site: SiteModel
    let models: NodeModels
    let control: ControlCheck
    let prices: PriceModel
    let loadpoints: LoadpointsModel
    let night: NightShare
    /// The pass in brief in the row, not a card of its own.
    var tiles = false
    /// The pass a tap chose on the band.
    @State private var chosenID: String?
    /// The night's sheet, from its card.
    @State private var nightOpen = false
    @Environment(\.openRoute) private var openRoute
    @Environment(\.tabEntry) private var tabEntry
    @AppStorage(PriceShown.feesKey, store: PriceShown.defaults) private var fees = true
    @AppStorage(PriceShown.vatKey, store: PriceShown.defaults) private var vat = true

    var body: some View {
        // The plan marks the minute, not the second: it redraws once a
        // minute however often the clock ticks.
        let minute = site.minuteMs
        // The price this phone chose to show.
        let choice = PriceShown(fees: fees, vat: vat)
        let window = prices.prices.map(choice.apply)
        let shown = models.planShare.shown(nowMs: minute)
        let price = NowPrice.build(shown.entry, moment: shown.moment, prices: window?.slots, currency: window?.currency)
        let tomorrow = NowPrice.build(shown.entry, moment: shown.moment, prices: window?.slots, currency: window?.currency, dayOffset: 1)
        // Heat, the car and the night in brief, under the flow (HannesB's
        // design). Heat and the night wait for what Core sends.
        let summary = night.summary.map {
            NightShare.withPlannedSaving($0, planSlots: models.plan.plan?.slots ?? [], nowMs: minute, calendar: Calendar.household(site.standing.box?.tz))
        }
        let unit = PriceUnits.unit(window?.currency).label
        let card = NowPriceCard(
            price: price,
            tomorrow: tomorrow,
            priceLabel: window.map { PriceShown.label(choice.kind(vatPermille: $0.vatPermille)) },
            unit: unit,
            placeholder: shown.moment.placeholder,
            fade: NowPriceFade.make(models.planShare.before, price: price, prices: window?.slots),
            chosenID: $chosenID,
            site: site
        )
        .equatable()
        Group {
            if tiles {
                let pass = brief(price.pass(chosenID), moment: shown.moment, grey: price.grey)
                // The price card where the room the flow leaves holds it;
                // else the price in brief too, as for a home whose shape
                // needs more height on an iPhone SE. Past that the page
                // scrolls. Each form holds its own height: offered its
                // height back by the stack around it, a form that could
                // give a point or two would no longer fit, and give way.
                ViewThatFits(in: .vertical) {
                    VStack(alignment: .leading, spacing: NowFit.gap) {
                        card
                        cards(minute, summary, plan: pass)
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    cards(minute, summary, plan: pass, price: HomeGlance.price(price, unit: unit))
                        .fixedSize(horizontal: false, vertical: true)
                }
            } else {
                VStack(alignment: .leading, spacing: StripPlace.cardGap) {
                    card
                    NowPassCard(
                        pass: price.pass(chosenID),
                        sentence: shown.moment.nextText,
                        shorter: shown.moment.nextShorter,
                        placeholder: shown.moment.placeholder,
                        grey: price.grey,
                        site: site
                    )
                    cards(minute, summary)
                }
            }
        }
        // Capped where it is placed, so the cards' scaled sizes read the
        // cap too.
        .fitCap(.xLarge)
        .sheet(isPresented: $nightOpen) { NightSheet(night: summary) }
        // Now chosen again starts with no pass chosen (HannesB, docs/01).
        .onChange(of: tabEntry) { chosenID = nil }
    }

    private func cards(_ minute: Double, _ night: NightSummary?, plan: (card: HomeGlance.Card, hue: Color)? = nil, price: HomeGlance.Card? = nil) -> some View {
        GlanceCards(loadpoints: loadpoints, minute: minute, night: night, plan: plan, price: price, openCar: { openRoute(.car(nil)) }, openNight: { nightOpen = true })
    }

    /// The pass as a card in the row, its label in the pass's colour.
    private func brief(_ pass: PlanPass?, moment: PlanGlance.Moment, grey: Bool) -> (card: HomeGlance.Card, hue: Color) {
        // The sentence for a home with no plan yet is too long for a card.
        let none = (moment.state == .plan || moment.state == .old) && models.planShare.entry.isUnplanned
        let card = HomeGlance.pass(pass, next: none ? NodeWords.text("not told yet") : moment.nextShorter.last ?? moment.nextText)
        guard let pass, !grey else { return (card, Theme.ink2) }
        switch pass.kind {
        case .gives: return (card, Theme.gives)
        case .stores: return (card, Theme.stores)
        case .car: return (card, Theme.car)
        }
    }
}

