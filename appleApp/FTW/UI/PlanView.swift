import Charts
import FTWKit
import SwiftUI

/// The plan, opened from Now: the next twelve hours round the plan dial, a
/// clock that a finger winds on into the rest of the plan, or
/// the whole plan the box sent in lanes (to tomorrow's last priced quarter
/// in the evening), then each thing the box means to do,
/// when, and why, in the box's own reasons. The dial is the default; the
/// lanes are one tap away in the toolbar, and the phone keeps the viewer's
/// choice.
///
/// On the dial the first screen is the dial over Now's strip, at Now's
/// height and in Now's place (`StripPlace`, Hannes, 21 Nov 2026), so a
/// switch between the two tabs leaves the strip where it was. The rest
/// follows under it as the page scrolls.
struct PlanView: View {
    let app: AppModel
    let home: HomeModels
    @State private var choosingMode = false
    /// The viewer's own choice, kept on this phone. `-FTWPlanStyle lanes`
    /// at launch holds it there, for screenshots and tests.
    @AppStorage("FTWPlanStyle") private var style: PlanStyle = .dial
    /// A finger scrubs the dial or the strip: the page holds still under it.
    @State private var dialHolds = false
    @State private var dialTouch = DialTouch()

    /// How far under the bar the page's content starts.
    static let inset: CGFloat = 12

    private var models: NodeModels { home.nodes }

    var body: some View {
        // The page's size, as Now's has it, in the same pass as the page:
        // the strip's place comes from it, so the first frame has it.
        GeometryReader { page in
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        PlanBody(site: home.site, models: models, control: home.control, loadpoints: home.loadpoints, prices: home.prices, style: style, page: page.size, chooseMode: { choosingMode = true }, dialHolds: $dialHolds, dialTouch: dialTouch) { levers in
                            withAnimation(.easeInOut(duration: 0.35)) { proxy.scrollTo(levers ? PlanBody.leversID : PlanBody.topID, anchor: levers ? .bottom : .top) }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, Self.inset)
                    .frame(maxWidth: 640, alignment: .topLeading)
                    .frame(maxWidth: .infinity)
                }
                .scrollDisabled(dialHolds)
                // Every touch, beside the scroll, for the dial's ring: a
                // gesture on the ring itself stops the page scrolling. None
                // from the screen's leading 20 pt, which are the back swipe's.
                .leavesTheEdge()
                .simultaneousGesture(
                    DragGesture(minimumDistance: 0, coordinateSpace: .global)
                        .onChanged { dialTouch.change($0) }
                        .onEnded { _ in dialTouch.end() }
                )
            }
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Theme.ground)
        .navigationTitle(PlanGlance.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Picker(L("Show the plan as"), selection: $style.animation(.easeInOut(duration: 0.25))) {
                    ForEach(PlanStyle.allCases, id: \.self) { s in
                        Image(systemName: s.symbol)
                            .accessibilityLabel(s.label)
                            .tag(s)
                    }
                }
                .pickerStyle(.segmented)
                .fixedSize()
                .accessibilityIdentifier("plan.style")
            }
        }
        .onAppear {
            // The forecast gives the dial its sky: the same read the sun's
            // and the home's views make.
            models.plan.activate(forecast: true)
            models.mode.activate()
            home.prices.activate()
            LaunchClock.mark("first content")
        }
        .onDisappear {
            models.plan.deactivate(forecast: true)
            models.mode.deactivate()
            home.prices.deactivate()
        }
        // A command answers once, when the box says what it did: here, so it
        // plays with the mode sheet open or closed, and only here.
        .sensoryFeedback(trigger: models.mode.outcome?.tone) { _, tone in ModeSheet.feedback(tone) }
        .sheet(isPresented: $choosingMode) {
            ModeSheet(mode: models.mode, plan: models.planShare)
        }
    }
}

/// How the plan view draws the plan: round on the dial, or straight in
/// lanes.
enum PlanStyle: String, CaseIterable {
    case dial, lanes

    var label: String {
        switch self {
        case .dial: return L("Dial")
        case .lanes: return L("Lanes")
        }
    }

    var symbol: String {
        switch self {
        case .dial: return "circle.dashed"
        case .lanes: return "chart.bar.xaxis"
        }
    }
}

private struct PlanBody: View {
    let site: SiteModel
    let models: NodeModels
    let control: ControlCheck
    let loadpoints: LoadpointsModel
    let prices: PriceModel
    let style: PlanStyle
    /// The page between the bar and the tab bar, as Now has it.
    let page: CGSize
    let chooseMode: () -> Void
    @Binding var dialHolds: Bool
    let dialTouch: DialTouch
    /// Scrolls to the levers, or back to the plan, for the style scale's
    /// recording.
    let reveal: (Bool) -> Void
    @State private var dials = DialMemo()
    @State private var strips = StripMemo()
    /// The pass a tap chose on the strip, lit on the dial too.
    @State private var chosenID: String?
    /// The finger on the dial or on the strip under it: both read the
    /// same quarter (Fredrik, 30 Nov 2026: a scrub on the strip left the
    /// clock where it was).
    @State private var scrub = ScrubModel()
    @AppStorage(PriceShown.feesKey, store: PriceShown.defaults) private var fees = true
    @AppStorage(PriceShown.vatKey, store: PriceShown.defaults) private var vat = true
    @Environment(\.dynamicTypeSize) private var typeSize
    @Namespace private var zoom

    static let topID = "plan.top"
    static let leversID = "plan.levers"

    var body: some View {
        // The plan marks the minute: it redraws once a minute, not a second.
        // The lanes show the whole plan the box sent; the dial twelve hours,
        // as on a clock, and a finger winds it on through the rest.
        let minute = site.minuteMs
        let moment = models.planShare.moment(nowMs: minute, whole: style == .lanes)
        let entry = models.planShare.entry
        let quarters = Int(((moment.toMs - minute) / PlanStrip.quarterMs).rounded(.up)) + 1
        // The price this phone chose to show, in the strip and its header.
        let choice = PriceShown(fees: fees, vat: vat)
        let window = prices.prices.map(choice.apply)
        let reach = PlanGlance.reach(entry, fromMs: minute, calendar: ZoneClock.of(moment.timeZone).calendar)
        let dial = style == .dial ? dials.dial(entry, nowMs: minute, untilMs: reach) : nil
        let strip = strips.strip(entry, moment: moment, hasCar: !loadpoints.points.isEmpty, quarters: style == .lanes ? quarters : PlanStrip.count, prices: window?.slots)
        let chosen = strip.passes.first { $0.id == chosenID } ?? PlanPass.opening(strip.passes)
        // Under the block below, the strip's line says it is the plan
        // rather than show "Charges" as a figure.
        let offPlan = moment.state == .plan && control.planWords != nil
        // On the dial, where Now is a page with the plan under the flow,
        // the strip stands where Now has it and the dial over it. The
        // lanes, the accessibility sizes and a window wider than high
        // scroll from the top, as before.
        let placed = style == .dial && !typeSize.isAccessibilitySize && !StripPlace.sideBySide(page)
        // The same strip as Now's, under the dial or as the lanes: the
        // passes, the price from zero, and the chosen pass's figures. On the
        // lanes it runs the whole plan, with the battery's level.
        let stripView = PlanStripView(
            strip: strip,
            sentence: offPlan ? ControlWords.format("The plan: %@", moment.nextText) : moment.nextText,
            shorter: offPlan ? moment.nextShorter.map { ControlWords.format("The plan: %@", $0) } : moment.nextShorter,
            placeholder: moment.placeholder,
            priceNow: priceNow(window, minute),
            unit: PriceUnits.unit(prices.prices?.currency).label.uppercased(),
            zoom: zoom,
            sharedScrub: style == .dial ? scrub : nil,
            chosenID: $chosenID,
            opensPlan: false,
            sentenceFirst: offPlan,
            levelHeight: style == .lanes ? 50 : 0,
            // Placed, the strip measures as Now's does and takes the
            // height Now gives it.
            leastPrice: placed ? PlanStripLayout.leastPrice : 56,
            priceLabel: window.map { PriceShown.label(choice.kind(vatPermille: $0.vatPermille)) },
            touch: dialTouch,
            holds: $dialHolds,
            site: site,
            clock: style == .dial,
            cheapest: style == .dial ? dial?.cheapestText : nil
        )
        .equatable()
        .fitCap(.xLarge)
        if placed, let dial {
            // HannesB's lower part (29 Nov 2026): the legend right under the
            // clock, the strip in the band's colours, then cards.
            PlanTop(column: page.height - StripPlace.foot, inset: PlanView.inset) {
                PlanDialCard(dial: dial, grey: moment.isGrey, fade: DialFade.make(models.planShare.before, dial: dial, nowMs: minute), lit: chosen.map { $0.startMs...$0.endMs }, holds: $dialHolds, touch: dialTouch, sharedScrub: scrub)
                legend(dial: dial, strip: strip, centred: true)
                NowShapeProbe(site: site, loadpoints: loadpoints)
                stripView
            }
            .transition(.opacity)
            .id(Self.topID)
            nowBlock(moment)
            cards(strip: strip, chosen: chosen, moment: moment, entry: entry, minute: minute, offPlan: offPlan)
        } else if style == .dial {
            if let dial {
                PlanDialCard(dial: dial, grey: moment.isGrey, fade: DialFade.make(models.planShare.before, dial: dial, nowMs: minute), lit: chosen.map { $0.startMs...$0.endMs }, holds: $dialHolds, touch: dialTouch, sharedScrub: scrub)
                    .transition(.opacity)
                    .id(Self.topID)
                legend(dial: dial, strip: strip, centred: true)
            }
            nowBlock(moment)
            stripView
            cards(strip: strip, chosen: chosen, moment: moment, entry: entry, minute: minute, offPlan: offPlan)
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Text(moment.summary)
                    .font(.headline)
                    .foregroundStyle(moment.isGrey ? Theme.fgDim : Theme.fg)
                    .fixedSize(horizontal: false, vertical: true)
                    .redacted(reason: moment.placeholder ? .placeholder : [])
                Text(stateLine(moment))
                    .font(.footnote)
                    .foregroundStyle(moment.state == .boxStale ? Theme.alarm : Theme.fgDim)
            }
            .transition(.opacity)
            .id(Self.topID)
            nowBlock(moment)
            VStack(alignment: .leading, spacing: 10) {
                stripView
                notes(strip: strip, moment: moment, entry: entry, minute: minute)
            }
        }
        PriceRow(prices: prices, minute: minute, card: style == .dial)
        Levers(mode: models.mode, loadpoints: loadpoints, minute: minute, cards: style == .dial, choose: chooseMode, reveal: reveal)
            .id(Self.leversID)
    }

    /// What each colour means, under the dial.
    private func legend(dial: PlanDial, strip: PlanStrip, centred: Bool) -> some View {
        Legend(sun: !dial.sun.isEmpty, sells: dial.quarters.contains { $0.soldW > 0 } || strip.battery.contains(.sells),
               car: strip.hasCar || !loadpoints.points.isEmpty, price: dial.thirds.contains { $0 != nil }, centred: centred)
    }

    /// Under the dial's strip: the moved line, then the pass in a card with
    /// when the box planned and what the plan is worth at its foot. The
    /// card keeps the pass when the batteries stray from the plan: the
    /// block over it says what they do now, and the card flipped to the
    /// sentence and back each time the check changed its mind (HannesB,
    /// 30 Nov 2026).
    @ViewBuilder private func cards(strip: PlanStrip, chosen: PlanPass?, moment: PlanGlance.Moment, entry: PlanEntry, minute: Double, offPlan: Bool) -> some View {
        MovedLine(text: models.planShare.moved)
        PassCard(pass: chosen,
                 sentence: offPlan ? ControlWords.format("The plan: %@", moment.nextText) : moment.nextText,
                 placeholder: moment.placeholder, grey: strip.grey,
                 planned: plannedLine(moment, zone: moment.timeZone), alarm: moment.state == .boxStale,
                 saving: models.plan.saving?.text(currency: entry.currency, nowMs: minute, zone: moment.timeZone),
                 site: site)
            .padding(.top, 8)
    }

    /// What the batteries do now, when it is not what the plan said. On
    /// the dial it stands under the strip, so the strip never moves when it
    /// comes or goes.
    @ViewBuilder private func nowBlock(_ moment: PlanGlance.Moment) -> some View {
        if moment.state == .plan, let words = control.planWords {
            PlanNowBlock(words: words)
                .padding(12)
                .background(Theme.raised, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .transition(.opacity)
        }
    }

    /// Under the lanes' strip: what each colour means, the moved line, and
    /// the mono lines on the saving and the style. The lanes say when the
    /// box planned over them.
    @ViewBuilder private func notes(strip: PlanStrip, moment: PlanGlance.Moment, entry: PlanEntry, minute: Double) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Legend(sells: strip.battery.contains(.sells), car: strip.hasCar || !loadpoints.points.isEmpty,
                   level: strip.levelPct.contains { $0 != nil })
            MovedLine(text: models.planShare.moved)
            // Mono stops growing at accessibility1.
            Group {
                // What the planner reckons the plan saves, only where it
                // compares honestly.
                if let saving = models.plan.saving?.text(currency: entry.currency, nowMs: minute, zone: moment.timeZone) {
                    Text(saving).foregroundStyle(Theme.ink2)
                }
                // What the plan rests on: the prices are known, the sun and
                // the home's use are a forecast, and a style other than
                // balanced leans on it less or more.
                if let lean = styleLine {
                    Text(lean).foregroundStyle(Theme.ink3)
                }
            }
            .font(Theme.mono())
            .tracking(0.5)
            .fixedSize(horizontal: false, vertical: true)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        }
    }

    /// The price now in whole units, for the strip's header.
    private func priceNow(_ window: Prices?, _ minute: Double) -> String? {
        guard let window else { return nil }
        let current = window.slots.first { minute >= $0.startMs && minute < $0.startMs + $0.durationMs }
        return current.map { PriceStrip.whole($0.totalMinor, window.currency) }
    }

    /// "PLANNED 16:51", or that the box could not.
    private func plannedLine(_ m: PlanGlance.Moment, zone: TimeZone) -> String {
        if m.state == .boxStale { return L("Your box couldn't plan ahead just now, so it runs on safe defaults.") }
        guard let at = models.plan.receivedAtMs ?? m.readAtMs else { return L("Reading the plan from your box…") }
        return PlanDial.planned(atMs: at, old: m.state == .old, zone: zone)
    }

    /// "CAREFUL WITH THE FORECAST", when the planning style is not
    /// balanced. Nothing when it is, or before the box has said.
    private var styleLine: String? {
        guard let style = models.mode.shownStyle, style.key != "balanced" else { return nil }
        return NodeWords.format("%@ with the forecast", NodeWords.text(style.name)).uppercased()
    }

    /// When the box made it, or that it could not.
    private func stateLine(_ m: PlanGlance.Moment) -> String {
        if m.state == .boxStale { return L("Your box couldn't plan ahead just now, so it runs on safe defaults.") }
        guard let at = models.plan.receivedAtMs ?? m.readAtMs else { return L("Reading the plan from your box…") }
        return NodeWords.format("Planned %@", AppWords.clock(at, zone: m.timeZone))
    }
}

/// The top of the plan on the dial: the strip at Now's height and in Now's
/// place, and the dial centred in the room over it with its legend right
/// under it (`StripPlace`). Four parts: the dial, the legend, Now's shape
/// (`NowShapeProbe`, hidden) and the strip. It ends where Now's strip
/// ends, so what follows starts under the fold. Where the room over the
/// strip holds no dial worth the name, the dial stands at its own size
/// over the legend and the strip, and the page scrolls.
private struct PlanTop: Layout {
    /// Now's column on this screen: from the bar to `StripPlace.foot` over
    /// the tab bar.
    let column: CGFloat
    /// How far under the bar the page's content starts.
    let inset: CGFloat
    /// Between the dial and its legend.
    static let legendGap: CGFloat = 10

    private struct Parts {
        var dialY: CGFloat = 0
        var dial: CGFloat = 0
        var legendY: CGFloat = 0
        var legend: CGFloat = 0
        var stripY: CGFloat = 0
        var strip: CGFloat = 0
        var height: CGFloat { stripY + strip }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? StripPlace.mostDial
        return CGSize(width: width, height: parts(width, subviews).height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard subviews.count == 4 else { return }
        let p = parts(bounds.width, subviews)
        let x = bounds.minX
        subviews[0].place(at: CGPoint(x: x, y: bounds.minY + p.dialY), anchor: .topLeading, proposal: ProposedViewSize(width: bounds.width, height: p.dial))
        subviews[1].place(at: CGPoint(x: x, y: bounds.minY + p.legendY), anchor: .topLeading, proposal: ProposedViewSize(width: bounds.width, height: p.legend))
        subviews[2].place(at: CGPoint(x: x, y: bounds.minY + p.stripY), anchor: .topLeading, proposal: ProposedViewSize(width: bounds.width, height: 0))
        subviews[3].place(at: CGPoint(x: x, y: bounds.minY + p.stripY), anchor: .topLeading, proposal: ProposedViewSize(width: bounds.width, height: p.strip))
    }

    private func parts(_ width: CGFloat, _ subviews: Subviews) -> Parts {
        guard subviews.count == 4 else { return Parts() }
        let dial = subviews[0], legend = subviews[1], shape = subviews[2], strip = subviews[3]
        let now = shape[NowShape.self]
        let key = legend.sizeThatFits(ProposedViewSize(width: width, height: nil)).height
        // Each measured as Now measures its plan block: at no height.
        let least = ProposedViewSize(width: width, height: 0)
        let place = StripPlace.parts(column: column, strip: strip.sizeThatFits(least).height,
                                     car: now.car ? shape.sizeThatFits(least).height : nil, least: now.least)
        if let d = place.dial(width: width, inset: inset, under: key + Self.legendGap) {
            return Parts(dialY: d.y - inset, dial: d.side, legendY: d.y - inset + d.side + Self.legendGap, legend: key,
                         stripY: place.top - inset, strip: place.height)
        }
        let side = dial.sizeThatFits(ProposedViewSize(width: width, height: nil)).height
        let legendY = side + Self.legendGap
        return Parts(dialY: 0, dial: side, legendY: legendY, legend: key, stripY: legendY + key + StripPlace.dialGap, strip: place.height)
    }
}

/// Now's shape, for the plan's top: the height Now's flow needs and
/// whether its car row stands over the strip, from the nodes Now draws.
private struct NowShape: LayoutValueKey, Equatable {
    static let defaultValue = NowShape(least: NowLayout.minFlow, car: false)
    let least: CGFloat
    let car: Bool
}

/// Now's car row with no words, hidden, carrying Now's shape: `PlanTop`
/// measures it as Now's row. Only this reads the stream, so a reading
/// redraws it and nothing over or under it.
private struct NowShapeProbe: View {
    let site: SiteModel
    let loadpoints: LoadpointsModel

    var body: some View {
        let nodes = NowFlow.drawn(site: site, loadpoints: loadpoints).map(\.node)
        CarRowFace.shape
            .hidden()
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .layoutValue(key: NowShape.self, value: NowShape(least: FlowPlan.least(nodes), car: nodes.contains(.car)))
    }
}

/// The dial worked out once per plan and minute, so a body that runs again
/// for any other reason reads it. `untilMs` runs its quarters on to the
/// end of the plan, for a finger to wind into.
@MainActor
private final class DialMemo {
    private var key: (entry: PlanEntry, minute: Double, until: Double?)?
    private var kept: PlanDial?

    func dial(_ entry: PlanEntry, nowMs: Double, untilMs: Double? = nil) -> PlanDial {
        if let key, key.entry == entry, key.minute == nowMs, key.until == untilMs, let kept { return kept }
        let d = PlanDial(plan: entry, prices: nil, nowMs: nowMs, untilMs: untilMs)
        key = (entry, nowMs, untilMs)
        kept = d
        return d
    }
}

/// The strip worked out once per plan, minute and length, like the dial.
@MainActor
private final class StripMemo {
    private var key: (entry: PlanEntry, moment: PlanGlance.Moment, hasCar: Bool, quarters: Int, prices: [PriceSlot]?)?
    private var kept: PlanStrip?

    func strip(_ entry: PlanEntry, moment: PlanGlance.Moment, hasCar: Bool, quarters: Int, prices: [PriceSlot]?) -> PlanStrip {
        if let key, key.entry == entry, key.moment == moment, key.hasCar == hasCar, key.quarters == quarters, key.prices == prices, let kept { return kept }
        let s = PlanStrip.build(entry, moment: moment, hasCar: hasCar, quarters: quarters, prices: prices)
        key = (entry, moment, hasCar, quarters, prices)
        kept = s
        return s
    }
}

/// What each colour means, in short words. Under the dial it stands right
/// under the clock in one centred row, or two (HannesB, 29 Nov 2026):
/// charging and discharging as the band draws them, darker to brighter;
/// magenta, the grid's colour, for what the battery gives that the home
/// sells, while the plan sells; the car; the sun's thin gold arc with its
/// orb, the box's sun forecast (xorath, 3 Nov 2026, found nothing that said
/// so); and the grey price ring by thirds. On the lanes it lists the
/// battery's level too, flush left.
private struct Legend: View {
    var sun = false
    var sells = false
    var car = false
    var level = false
    var price = false
    var centred = false
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.dynamicTypeSize) private var typeSize

    /// One line each, or as many as the words need at the largest sizes.
    private var lines: Int? { typeSize.isAccessibilitySize ? nil : 1 }

    enum Item: Hashable { case charges, discharges, sells, car, sun, price, level }

    private var items: [Item] {
        [.charges, .discharges] + (sells ? [.sells] : []) + (car ? [.car] : []) + (sun ? [.sun] : []) + (price ? [.price] : []) + (level ? [.level] : [])
    }

    var body: some View {
        let all = items
        let half = (all.count + 1) / 2
        ViewThatFits(in: .horizontal) {
            row(all)
            VStack(alignment: centred ? .center : .leading, spacing: 6) {
                row(Array(all.prefix(half)))
                row(Array(all.dropFirst(half)))
            }
            VStack(alignment: .leading, spacing: 4) {
                ForEach(all, id: \.self) { view($0) }
            }
        }
        .frame(maxWidth: .infinity, alignment: centred ? .center : .leading)
        .font(.caption)
        .foregroundStyle(Theme.ink2)
        .accessibilityElement(children: .combine)
    }

    private func row(_ items: [Item]) -> some View {
        HStack(spacing: 14) {
            ForEach(items, id: \.self) { view($0) }
        }
    }

    @ViewBuilder private func view(_ item: Item) -> some View {
        switch item {
        case .charges: swatch(Theme.stores, L("charging").capitalizedFirst)
        case .discharges: swatch(Theme.gives, L("discharging").capitalizedFirst)
        case .sells: swatch(Theme.grid, L("selling").capitalizedFirst)
        case .car: swatch(Theme.car, L("Car"))
        case .sun:
            // The dial's sun in small: a thin arc brightest at its middle,
            // with the orb.
            HStack(spacing: 6) {
                ZStack {
                    Capsule()
                        .fill(LinearGradient(colors: [Theme.solar.opacity(0.15), Theme.solar.opacity(Theme.planSun(contrast)), Theme.solar.opacity(0.15)], startPoint: .leading, endPoint: .trailing))
                        .frame(width: 20, height: 2)
                    Circle().fill(Theme.solar).frame(width: 6, height: 6)
                }
                .frame(width: 20, height: 8)
                Text(L("sun forecast").capitalizedFirst).lineLimit(lines)
            }
        case .price:
            HStack(spacing: 6) {
                HStack(spacing: 2) {
                    ForEach([PriceChart.Third.cheap, .middle, .dear], id: \.self) { t in
                        Capsule().fill(Theme.ink.opacity(PlanDialFace.priceInk(t))).frame(width: 7, height: 4)
                    }
                }
                Text(L("price low · normal · high").capitalizedFirst).lineLimit(lines)
            }
        case .level:
            HStack(spacing: 6) {
                Capsule().fill(Theme.ink2).frame(width: 12, height: 1.75)
                Text(L("battery level").capitalizedFirst).lineLimit(lines)
            }
        }
    }

    /// A short capsule from the colour's ghost to its whole, as the band
    /// grows stronger with power.
    private func swatch(_ color: Color, _ text: String) -> some View {
        HStack(spacing: 6) {
            Capsule()
                .fill(LinearGradient(colors: [color.opacity(Theme.plan(contrast) * 0.5), color], startPoint: .leading, endPoint: .trailing))
                .frame(width: 20, height: 7)
            Text(text).lineLimit(lines)
        }
    }
}

/// The price the plan stands on, in one row, and the way to its chart.
/// Under the dial a card, its figure at the size of the pass's.
private struct PriceRow: View {
    let prices: PriceModel
    let minute: Double
    var card = false
    @ScaledMetric(relativeTo: .title3) private var figure: CGFloat = 20

    var body: some View {
        if let window = prices.prices {
            let current = window.slots.first { minute >= $0.startMs && minute < $0.startMs + $0.durationMs }
            NavigationLink(value: HomeRoute.price(nil)) {
                HStack(alignment: .firstTextBaseline) {
                    Kicker(L("Electricity price"))
                    Spacer(minLength: 8)
                    if let current {
                        Text("\(Text(AppWords.decimal(PriceStrip.text(current.totalMinor, window.currency))).font(Theme.figure(card ? figure : 15)).foregroundStyle(Theme.fg)) \(Text(PriceUnits.unit(window.currency).perKwh).font(card ? .footnote : .caption2).foregroundStyle(Theme.fgMuted))")
                            .lineLimit(1)
                            .minimumScaleFactor(0.6)
                            .contentTransition(.numericText())
                    }
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Theme.fgMuted)
                }
                .padding(.vertical, 10)
                .padding(.horizontal, card ? PlanCard.inset : 0)
                .frame(minHeight: card ? 54 : 44)
                .contentShape(Rectangle())
                .modifier(PlanCard(on: card))
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("plan.price")
        }
    }
}

/// Under the dial the pass, the price and the levers each stand in a
/// card (HannesB's lower part; Fredrik, 29 Nov 2026): the raised ground,
/// a hairline round it and round corners. Elsewhere, space and no boxes.
private struct PlanCard: ViewModifier {
    var on = true
    static let radius: CGFloat = 18
    static let inset: CGFloat = 16

    func body(content: Content) -> some View {
        if on {
            content
                .background(Theme.raised, in: RoundedRectangle(cornerRadius: Self.radius, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: Self.radius, style: .continuous).strokeBorder(Theme.hairline, style: StrokeStyle(lineWidth: 1, lineJoin: .round)))
        } else {
            content
        }
    }
}

/// The pass the strip opens on, in a card under the dial's strip: what the
/// battery does and when, the level it leaves with a bar for it, and the
/// price it meets, between hairlines; at its foot when the box planned and
/// what the plan is worth. With no pass, the sentence in
/// its place. Only this reads the battery's level now, so a reading
/// redraws the card and nothing round it.
private struct PassCard: View {
    let pass: PlanPass?
    let sentence: String
    let placeholder: Bool
    let grey: Bool
    /// "PLANNED 15:26", or that the box could not plan.
    let planned: String
    let alarm: Bool
    let saving: String?
    var site: SiteModel?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let pass, !placeholder {
                PassColumns(pass: pass, grey: grey, levelNow: site?.socPercent)
                    .equatable()
            } else {
                Text(sentence)
                    .font(.subheadline)
                    .foregroundStyle(grey ? Theme.ink3 : Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
                    .redacted(reason: placeholder ? .placeholder : [])
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 14)
            }
            Rectangle().fill(Theme.hairline).frame(height: 1)
            VStack(alignment: .leading, spacing: 4) {
                Text(planned).foregroundStyle(alarm ? Theme.alarm : Theme.ink3)
                if let saving { Text(saving).foregroundStyle(Theme.ink2) }
            }
            .font(Theme.mono())
            .tracking(0.5)
            .fixedSize(horizontal: false, vertical: true)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
        }
        .modifier(PlanCard())
        .animation(.easeOut(duration: 0.2), value: sentence)
    }
}

/// The pass's three figures side by side with hairlines between them, or
/// one under another where they do not fit, as at the largest text sizes.
/// The level's column carries a bar: the level kept in ink, and the part
/// the run moves in its colour, darker at the low end.
private struct PassColumns: View, Equatable {
    let pass: PlanPass
    var grey = false
    var levelNow: Double?
    @ScaledMetric(relativeTo: .title3) private var figure: CGFloat = 19

    nonisolated static func == (a: Self, b: Self) -> Bool {
        a.pass == b.pass && a.grey == b.grey && a.levelNow.map { $0.rounded() } == b.levelNow.map { $0.rounded() }
    }

    var body: some View {
        let figures = pass.figures(levelNow: levelNow)
        let levels = pass.levels(levelNow: levelNow)
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .top, spacing: 0) {
                ForEach(Array(figures.enumerated()), id: \.offset) { i, f in
                    if i > 0 { Rectangle().fill(Theme.hairline).frame(width: 1) }
                    column(f, bar: i == 1 ? levels : nil, trailing: i == figures.count - 1)
                        .frame(maxWidth: .infinity, alignment: i == figures.count - 1 ? .trailing : .leading)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 14)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(figures.enumerated()), id: \.offset) { i, f in
                    if i > 0 { Rectangle().fill(Theme.hairline).frame(height: 1) }
                    column(f, bar: i == 1 ? levels : nil, trailing: false)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(14)
                }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(pass.spoken)
    }

    private func column(_ f: PlanPass.Figure, bar: (from: Double, to: Double)?, trailing: Bool) -> some View {
        VStack(alignment: trailing ? .trailing : .leading, spacing: 4) {
            Text(f.title)
                .font(Theme.mono())
                .tracking(0.5)
                .foregroundStyle(grey ? Theme.ink3 : tint(f.tint))
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            Text(f.value)
                .font(Theme.figure(figure))
                .foregroundStyle(grey ? Theme.ink3 : Theme.ink)
                .minimumScaleFactor(0.7)
            if let bar {
                LevelBar(from: bar.from, to: bar.to, hue: grey ? Theme.ink3 : PlanStripDrawing.hue(pass.kind))
                    .frame(height: 6)
                    .padding(.vertical, 2)
                    .accessibilityHidden(true)
            }
            Text(f.sub)
                .font(.footnote)
                .foregroundStyle(grey ? Theme.ink3 : Theme.ink2)
        }
        .lineLimit(1)
    }

    private func tint(_ t: PlanPass.Figure.Tint) -> Color {
        switch t {
        case .gives: return Theme.gives
        case .stores: return Theme.stores
        case .car: return Theme.car
        case .ink: return Theme.ink2
        }
    }
}

/// The battery's level as a bar: what stays in ink, the part the run moves
/// in its colour from dark to bright, and the rest a faint track.
private struct LevelBar: View {
    let from: Double
    let to: Double
    let hue: Color

    var body: some View {
        Canvas { g, size in
            let lo = CGFloat(min(from, to) / 100).clamped, hi = CGFloat(max(from, to) / 100).clamped
            let r = size.height / 2
            g.fill(Path(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: r), with: .color(Theme.ink.opacity(0.1)))
            var clipped = g
            clipped.clip(to: Path(roundedRect: CGRect(x: 0, y: 0, width: size.width * hi, height: size.height), cornerRadius: r))
            clipped.fill(Path(CGRect(x: 0, y: 0, width: size.width * lo, height: size.height)), with: .color(Theme.ink3.opacity(0.7)))
            let run = CGRect(x: size.width * lo, y: 0, width: size.width * (hi - lo), height: size.height)
            clipped.fill(Path(run), with: .linearGradient(Gradient(colors: [hue.opacity(0.4), hue]), startPoint: CGPoint(x: run.minX, y: 0), endPoint: CGPoint(x: run.maxX, y: 0)))
        }
    }
}

private extension CGFloat {
    var clamped: CGFloat { Swift.min(1, Swift.max(0, self)) }
}

/// "New plan 16:53: stores 22:45 instead of 03:45.", after a change of the
/// person's own, until the next plan.
private struct MovedLine: View {
    let text: String?

    var body: some View {
        Group {
            if let text {
                Text(text)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(Theme.ink)
                    .fixedSize(horizontal: false, vertical: true)
                    .transition(.opacity)
                    .accessibilityIdentifier("plan.moved")
            }
        }
        .animation(.easeOut(duration: 0.2), value: text)
    }
}

/// What the person can change, at the foot of the plan: the car's goal,
/// the mode, and while the plan runs its style as a scale with five stops.
/// Under the dial the car and the mode each stand in a card, the scale in
/// the mode's (HannesB, 29 Nov 2026), and the mode's row names the style
/// too: "Plan · Careful".
private struct Levers: View {
    let mode: ModeModel
    let loadpoints: LoadpointsModel
    let minute: Double
    var cards = false
    let choose: () -> Void
    let reveal: (Bool) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: cards ? 16 : 0) {
            if let lp = loadpoints.points.first {
                NavigationLink(value: HomeRoute.car(lp.id)) {
                    row(L("Car"), value: Text(goal(lp)), tint: Theme.ink, symbol: "chevron.right")
                        .padding(.horizontal, cards ? PlanCard.inset : 0)
                        .frame(minHeight: cards ? 54 : 44)
                        .modifier(PlanCard(on: cards))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("plan.car")
                if !cards { Divider().overlay(Theme.hairline) }
            }
            VStack(alignment: .leading, spacing: 0) {
                modeRow
                    .frame(minHeight: cards ? 54 : 44)
                if showsScale {
                    if cards { Divider().overlay(Theme.hairline).padding(.horizontal, -PlanCard.inset) }
                    #if DEBUG
                    StyleScale(mode: mode, id: "plan.style.scale", drives: true, reveal: reveal)
                        .padding(.top, cards ? 14 : 6)
                        .padding(.bottom, cards ? 16 : 12)
                    #else
                    StyleScale(mode: mode, id: "plan.style.scale")
                        .padding(.top, cards ? 14 : 6)
                        .padding(.bottom, cards ? 16 : 12)
                    #endif
                }
            }
            .padding(.horizontal, cards ? PlanCard.inset : 0)
            .modifier(PlanCard(on: cards && label != nil))
        }
    }

    /// The one place the mode changes. While a change is on its way the row
    /// says what the box answered, a refusal's reason too; a phone that may
    /// not change the mode reads a plain row.
    @ViewBuilder private var modeRow: some View {
        if let label {
            let value: Text = mode.outcome.map { Text($0.text) } ?? styled(label)
            if mode.mayControl {
                Button(action: choose) {
                    row(L("Mode"), value: value, tint: Theme.accent, symbol: "chevron.up.chevron.down")
                }
                .buttonStyle(.plain)
                .disabled(!mode.canControl)
                .accessibilityHint(L("Change mode"))
                .accessibilityIdentifier("plan.mode")
                .animation(Theme.spring, value: mode.outcome)
            } else {
                row(L("Mode"), value: value, tint: Theme.ink, symbol: nil)
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("plan.mode")
            }
        }
    }

    /// Under the dial "Plan · Careful", the mode quiet and the style in
    /// ink; else, and at the largest sizes where the scale's caption names
    /// the style, the label as it is.
    private func styled(_ label: String) -> Text {
        guard cards, showsScale, !typeSize.isAccessibilitySize, let style = mode.shownStyle else { return Text(label) }
        return Text("\(Text(label + " ·").foregroundStyle(Theme.ink3).fontWeight(.medium)) \(Text(L(style.name)))")
    }

    /// The scale stands in for the style while the plan runs and this
    /// phone may change it; else the row names it.
    private var showsScale: Bool { mode.mayControl && mode.shownStyle != nil && ModeWords.isPlan(mode.shown ?? "") }

    /// "Plan" when the scale below says the style, else "Plan · Balanced"
    /// or a manual mode's name.
    private var label: String? {
        guard let key = mode.shown else { return mode.label }
        return showsScale && ModeWords.isPlan(key) ? L("Plan") : mode.label
    }

    /// "80 % by 07:00 on weekdays", the goal the plan charges for.
    private func goal(_ lp: Loadpoint) -> String {
        guard let s = lp.schedule else { return L("No goal") }
        return EVText.goal(s, at: Date(timeIntervalSince1970: minute / 1000), zone: loadpoints.zone)
    }

    private func row(_ kicker: String, value: Text, tint: Color, symbol: String?) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Kicker(kicker)
            Spacer(minLength: 8)
            value
                .font(cards ? .body.weight(.semibold) : .subheadline.weight(.semibold))
                .foregroundStyle(tint)
                .multilineTextAlignment(.trailing)
            if let symbol {
                Image(systemName: symbol)
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(tint == Theme.ink ? Theme.ink3 : tint)
            }
        }
        .padding(.vertical, 10)
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

private extension String {
    /// "Power is cheap · up to 3 kW": a sentence starts with a capital.
    var capitalizedFirst: String {
        guard let first else { return self }
        return first.uppercased() + dropFirst()
    }
}
