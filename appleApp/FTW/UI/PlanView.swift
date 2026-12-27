import Charts
import FTWKit
import SwiftUI

/// The plan ahead, as a clock or as a chart (Fredrik, 8 Dec 2026). The
/// clock is `plan.dc.html`'s: the next twelve hours round the plan dial, a
/// clock that a finger winds on into the rest of the plan, with a filter
/// for rings outside it, the car's charging and the heat the box writes.
/// The chart is the whole plan the box sent in lanes, to tomorrow's last
/// priced quarter in the evening. The clock comes first; the chart is one
/// tap away in the bar, and the phone keeps the choice.
///
/// The page fits one screen on every phone, the iPhone SE included
/// (Fredrik, 8 Dec 2026): the picture takes what the cards under it leave,
/// and today's money, the price and the mode stand in one row of tiles,
/// each a door to the whole of it. At the largest text sizes the page
/// scrolls, and they are cards again.
struct PlanView: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let app: AppModel
    let home: HomeModels
    @State private var choosingMode = false
    /// The viewer's own choice, kept on this phone. `-FTWPlanStyle lanes`
    /// at launch holds it there, for screenshots and tests.
    @AppStorage(PlanStyle.planKey) private var style: PlanStyle = .dial
    /// A finger scrubs the dial or the lanes: the page holds still under it.
    @State private var dialHolds = false
    @State private var dialTouch = DialTouch()
    /// The page's height between the bar and the tab menu.
    @State private var height: CGFloat = 0

    /// How far under the bar the page's content starts.
    static let inset: CGFloat = 12

    private var models: NodeModels { home.nodes }

    var body: some View {
        ScrollView {
            PlanBody(site: home.site, models: models, control: home.control, loadpoints: home.loadpoints, prices: home.prices, savings: home.savings, away: home.away, style: style, room: FitColumn.room(height, inset: Self.inset, typeSize: typeSize), chooseMode: { choosingMode = true }, dialHolds: $dialHolds, dialTouch: dialTouch)
                .padding(.horizontal, 16)
                .padding(.vertical, Self.inset)
                .frame(maxWidth: 640, alignment: .topLeading)
                .frame(maxWidth: .infinity)
        }
        .onGeometryChange(for: CGFloat.self) { FitColumn.height($0) } action: { height = $0 }
        .scrollDisabled(dialHolds)
        .topOnEntry()
        // Every touch, beside the scroll, for the dial's ring and the
        // lanes: a gesture on them stops the page moving. None from the
        // screen's leading 20 pt, which are the back swipe's.
        .leavesTheEdge()
        .simultaneousGesture(
            DragGesture(minimumDistance: 0, coordinateSpace: .global)
                .onChanged { dialTouch.change($0) }
                .onEnded { _ in dialTouch.end() }
        )
        .background(Theme.ground)
        .navigationTitle(HomeTab.plan.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                PlanStylePicker(style: $style, id: "plan.style")
            }
        }
        .onAppear {
            // The forecast gives the dial its sky: the same read the sun's
            // and the home's views make.
            models.plan.activate(forecast: true)
            models.mode.activate()
            // Home or Away, for the mode's row.
            home.away.activate()
            home.prices.activate()
            // Today's money under the clock: the box's row for today.
            home.savings.activate()
            LaunchClock.mark("first content")
        }
        .onDisappear {
            models.plan.deactivate(forecast: true)
            models.mode.deactivate()
            home.away.deactivate()
            home.prices.deactivate()
            home.savings.deactivate()
        }
        // A command answers once, when the box says what it did: here, so it
        // plays with the mode sheet open or closed, and only here.
        .haptic(trigger: models.mode.outcome?.tone) { _, tone in tone?.haptic }
        .sheet(isPresented: $choosingMode) {
            ModeSheet(mode: models.mode, away: home.away, plan: models.planShare)
        }
    }
}

private struct PlanBody: View {
    let site: SiteModel
    let models: NodeModels
    let control: ControlCheck
    let loadpoints: LoadpointsModel
    let prices: PriceModel
    let savings: SavingsModel
    let away: AwayModel
    let style: PlanStyle
    /// The height the page fits, or nil where it scrolls.
    let room: CGFloat?
    let chooseMode: () -> Void
    @Binding var dialHolds: Bool
    let dialTouch: DialTouch
    @State private var dials = DialMemo()
    @State private var strips = StripMemo()
    /// The pass a tap chose on the lanes.
    @State private var chosenID: String?
    @AppStorage(PriceShown.feesKey, store: PriceShown.defaults) private var fees = true
    @AppStorage(PriceShown.vatKey, store: PriceShown.defaults) private var vat = true
    /// The rings outside the clock, kept on this phone and on from the
    /// start, as the drawing has them (HannesB's design); the filter at the
    /// dial's foot switches either off. `-FTWPlanRingCar NO` and
    /// `-FTWPlanRingHeat NO` at launch switch them off, for screenshots.
    @AppStorage("FTWPlanRingCar") private var ringCar = true
    @AppStorage("FTWPlanRingHeat") private var ringHeat = true
    /// The lanes the strip shows over the price (`PlanLaneMenu`).
    @AppStorage(PlanLaneMenu.key) private var storedLanes: String?

    /// The clock, with its legend, at the least it draws at before the
    /// page scrolls; the lanes have their own least.
    private var least: CGFloat { style == .dial ? 220 : 0 }

    var body: some View {
        // The plan marks the minute: it redraws once a minute, not a second.
        // The lanes show the whole plan the box sent; the dial twelve
        // hours, as a clock does, and a finger winds it on through the rest.
        let minute = site.minuteMs
        let moment = models.planShare.moment(nowMs: minute, whole: style == .lanes)
        let entry = models.planShare.entry
        // The price this phone chose to show, for the passes' top price.
        let choice = PriceShown(fees: fees, vat: vat)
        let window = prices.prices.map(choice.apply)
        let quarters = Int(((moment.toMs - minute) / PlanStrip.quarterMs).rounded(.up)) + 1
        let strip = strips.strip(entry, moment: moment, hasCar: !loadpoints.points.isEmpty, quarters: style == .lanes ? quarters : PlanStrip.count, prices: window?.slots)
        let money = TodayMoney.make(savings.week, problem: savings.problem, nowMs: minute, currency: entry.currency)
        FitColumn(room: room, least: least) {
            Group {
                if style == .dial {
                    clock(entry: entry, moment: moment, strip: strip, minute: minute)
                } else {
                    lanes(strip: strip, moment: moment, window: window, choice: choice, minute: minute)
                }
            }
            .transition(.opacity)
            foot(strip: strip, moment: moment, money: money, minute: minute, tiles: room != nil)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// The clock with its rings, and what its colours mean under it.
    @ViewBuilder private func clock(entry: PlanEntry, moment: PlanGlance.Moment, strip: PlanStrip, minute: Double) -> some View {
        let reach = PlanGlance.reach(entry, fromMs: minute, calendar: ZoneClock.of(moment.timeZone).calendar)
        let dial = dials.dial(entry, nowMs: minute, untilMs: reach)
        // The drawing's filter always has Bil (`filters` in design/plan.dc.html).
        let offersCar = true
        let rings = PlanDial.Ring.shown(car: ringCar && offersCar, heat: ringHeat && dial.hasHeat)
        let filter = offersCar || dial.hasHeat ? RingFilter(car: $ringCar, heat: $ringHeat, offersCar: offersCar, offersHeat: dial.hasHeat) : nil
        let chosen = PlanPass.opening(strip.passes)
        VStack(spacing: 10) {
            PlanDialCard(dial: dial, grey: moment.isGrey, fade: DialFade.make(models.planShare.before, dial: dial, nowMs: minute), lit: chosen.map { $0.startMs...$0.endMs }, holds: $dialHolds, touch: dialTouch, rings: rings, filter: filter, pulses: DialPulses(site: site, loadpoints: loadpoints, rings: rings.count))
            Legend(sun: !dial.sun.isEmpty, sells: dial.quarters.contains { $0.soldW > 0 } || strip.battery.contains(.sells),
                   car: rings.contains(.car), heat: rings.contains(.heat), price: dial.thirds.contains { $0 != nil })
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// The lanes: the strip Now had, over the whole plan, with the passes,
    /// the price from zero, the chosen pass's figures and the battery's
    /// level; what each colour means under it.
    @ViewBuilder private func lanes(strip: PlanStrip, moment: PlanGlance.Moment, window: Prices?, choice: PriceShown, minute: Double) -> some View {
        // Under the block below, the strip's line says it is the plan
        // rather than show "Charges" as a figure.
        let offPlan = moment.state == .plan && control.planWords != nil
        let hasCar = strip.hasCar || !loadpoints.points.isEmpty
        let shown = PlanStrip.Lane.shown(PlanStrip.Lane.read(storedLanes), hasCar: hasCar)
        VStack(alignment: .leading, spacing: 10) {
            PlanStripView(
                strip: strip,
                sentence: offPlan ? ControlWords.format("The plan: %@", moment.nextText) : moment.nextText,
                shorter: offPlan ? moment.nextShorter.map { ControlWords.format("The plan: %@", $0) } : moment.nextShorter,
                placeholder: moment.placeholder,
                priceNow: priceNow(window, minute),
                unit: PriceUnits.unit(prices.prices?.currency).label.uppercased(),
                lanes: shown,
                chosenID: $chosenID,
                opensPlan: false,
                sentenceFirst: offPlan,
                levelHeight: 50,
                leastPrice: 56,
                mostPrice: 600,
                priceLabel: window.map { PriceShown.label(choice.kind(vatPermille: $0.vatPermille)) },
                touch: dialTouch,
                holds: $dialHolds,
                site: site
            )
            .equatable()
            .fitCap(.xLarge)
            HStack(alignment: .center, spacing: 8) {
                Legend(sells: strip.battery.contains(.sells) || (shown.contains(.export) && !strip.exportRuns.isEmpty),
                       car: shown.contains(.car),
                       level: strip.levelPct.contains { $0 != nil }, centred: false)
                PlanLaneMenu(hasCar: hasCar)
            }
            .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// Under the picture: the moved line, the pass on the clock (the lanes
    /// carry their own), then today's money, the price and the mode, as one
    /// row of tiles, or as cards where the page scrolls.
    @ViewBuilder private func foot(strip: PlanStrip, moment: PlanGlance.Moment, money: TodayMoney, minute: Double, tiles: Bool) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            MovedLine(text: models.planShare.moved)
            if style == .dial {
                PassCard(pass: PlanPass.opening(strip.passes),
                         sentence: moment.nextText,
                         placeholder: moment.placeholder, grey: strip.grey,
                         planned: planned(moment),
                         alarm: moment.state == .boxStale,
                         site: site)
            } else if let line = planned(moment) {
                Text(line)
                    .foregroundStyle(moment.state == .boxStale ? Theme.alarm : Theme.ink3)
                    .font(Theme.mono())
                    .tracking(0.5)
                    .fixedSize(horizontal: false, vertical: true)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            }
            if tiles {
                PlanTiles(prices: prices, money: money, mode: models.mode, away: away, minute: minute, choose: chooseMode)
            } else {
                TodayCard(money: money)
                PriceRow(prices: prices, minute: minute)
                Levers(mode: models.mode, away: away, choose: chooseMode)
            }
        }
    }

    /// "PLAN FROM 14:05" for a plan gone old, or that the box could not
    /// plan; nil while the plan is fresh, and where there is none.
    private func planned(_ moment: PlanGlance.Moment) -> String? {
        if moment.state == .boxStale { return plannedLine(moment, zone: moment.timeZone) }
        // With no plan there is no time it was made.
        return moment.state == .old && !models.planShare.entry.isUnplanned ? plannedLine(moment, zone: moment.timeZone) : nil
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

/// What each colour means, in short words, right under the clock in one
/// centred row or more: the rings first, "Car charging ›" opening
/// Charging as the drawing's link does; charging and discharging as the
/// band draws them; magenta for what the battery gives that the home
/// sells, while the plan sells; the sun's thin arc with its orb, the box's
/// sun forecast; and the price ring by thirds, in the ring's own colours.
///
/// No `ForEach` under a `ViewThatFits` may call into the main actor.
/// While an animation runs, SwiftUI may lay out the choices off the main
/// thread and run a `ForEach` closure there, at any depth (FB20692404); a
/// closure bound to the main actor then stops the app. So each closure
/// here is `@Sendable` and only makes a row, whose body runs on the main
/// actor, and an entry's few marks are plain calls, not a `ForEach`.
private struct Legend: View {
    var sun = false
    var sells = false
    var car = false
    var heat = false
    var price = false
    /// The lanes' battery level.
    var level = false
    /// Centred under the clock; flush left under the lanes.
    var centred = true
    @Environment(\.dynamicTypeSize) private var typeSize

    /// One line each, or as many as the words need at the largest sizes.
    private var lines: Int? { typeSize.isAccessibilitySize ? nil : 1 }

    enum Item: Hashable, Sendable { case charges, discharges, sells, car, heat, sun, price, level }

    /// The rings come first, as the drawing has them.
    private var items: [Item] {
        (car ? [.car] : []) + (heat ? [.heat] : []) + [.charges, .discharges] + (sells ? [.sells] : [])
            + (sun ? [.sun] : []) + (price ? [.price] : []) + (level ? [.level] : [])
    }

    var body: some View {
        let all = items
        let most = lines
        let mid = centred
        ViewThatFits(in: .horizontal) {
            LegendRow(items: all, lines: most)
            if all.count == 4 {
                VStack(alignment: mid ? .center : .leading, spacing: 6) {
                    LegendRow(items: Array(all.prefix(3)), lines: most)
                    LegendRow(items: Array(all.suffix(1)), lines: most)
                }
            }
            LegendRows(items: all, count: 2, lines: most, centred: mid)
            // With the rings on there are six: three rows of two, as the
            // design has them, before one a line.
            if all.count > 4 { LegendRows(items: all, count: 3, lines: most, centred: mid) }
            VStack(alignment: .leading, spacing: 4) {
                ForEach(all, id: \.self) { @Sendable item in LegendEntry(item: item, lines: most) }
            }
        }
        .frame(maxWidth: .infinity, alignment: mid ? .center : .leading)
        .font(.caption)
        .foregroundStyle(Theme.ink2)
        .accessibilityElement(children: .contain)
    }
}

/// The legend's entries in `count` rows, as even as they go.
private struct LegendRows: View {
    let items: [Legend.Item]
    let count: Int
    let lines: Int?
    var centred = true

    var body: some View {
        let all = items
        let most = lines
        let per = (all.count + count - 1) / count
        VStack(alignment: centred ? .center : .leading, spacing: 6) {
            ForEach(Array(stride(from: 0, to: all.count, by: per)), id: \.self) { @Sendable k in
                LegendRow(items: Array(all[k..<min(all.count, k + per)]), lines: most)
            }
        }
    }
}

/// The legend's entries side by side.
private struct LegendRow: View {
    let items: [Legend.Item]
    let lines: Int?

    var body: some View {
        let most = lines
        HStack(spacing: 14) {
            ForEach(items, id: \.self) { @Sendable item in LegendEntry(item: item, lines: most) }
        }
    }
}

/// One colour of the legend and its words.
private struct LegendEntry: View {
    let item: Legend.Item
    let lines: Int?

    var body: some View {
        switch item {
        case .charges: pillSwatch(low: Theme.planChargeLow, high: Theme.planChargeHigh, L("charging").capitalizedFirst)
        case .discharges: pillSwatch(low: Theme.planGiveLow, high: Theme.planGiveHigh, L("discharging").capitalizedFirst)
        case .sells: swatch(Theme.grid, L("selling").capitalizedFirst)
        case .car:
            RouteLink(route: .car(nil)) {
                HStack(spacing: 4) {
                    swatch(Theme.car, L("Car charging"))
                    Text(verbatim: "›").foregroundStyle(Theme.ink3)
                }
                .padding(.vertical, 12)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.vertical, -12)
            .accessibilityHint(L("Opens Charging."))
            .accessibilityIdentifier("plan.legend.car")
        case .heat: swatch(Theme.ink2, L("Heat"))
        case .sun:
            // The dial's sun in small: a thin arc brightest at its middle,
            // with the orb.
            HStack(spacing: 6) {
                ZStack {
                    Capsule()
                        .fill(LinearGradient(colors: [Theme.planSunLow, Theme.planSunHigh, Theme.planSunLow], startPoint: .leading, endPoint: .trailing))
                        .frame(width: 20, height: 2)
                    Circle().fill(Theme.planSunHigh).frame(width: 6, height: 6)
                }
                .frame(width: 20, height: 8)
                Text(L("sun forecast").capitalizedFirst).lineLimit(lines)
            }
        case .price:
            HStack(spacing: 6) {
                HStack(spacing: 2) {
                    third(.cheap)
                    third(.middle)
                    third(.dear)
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

    /// A segmented pill matching the dial's battery band colours (`planCharge*` / `planGive*`).
    private func pillSwatch(low: Color, high: Color, _ text: String) -> some View {
        HStack(spacing: 6) {
            ZStack {
                Capsule()
                    .fill(LinearGradient(colors: [low.mix(with: high, by: 0.65), high], startPoint: .leading, endPoint: .trailing))
                HStack(spacing: 4) {
                    tick
                    tick
                    tick
                }
            }
            .frame(width: 20, height: 7)
            .clipShape(Capsule())
            Text(text).lineLimit(lines)
        }
    }

    /// One third of the price ring, in the colour the ring gives it.
    private func third(_ t: PriceChart.Third) -> some View {
        Capsule().fill(Theme.level(t)).frame(width: 7, height: 4)
    }

    /// A gap between the pill's segments.
    private var tick: some View {
        Rectangle().fill(Theme.ground.opacity(0.25)).frame(width: 1, height: 7)
    }

    /// A short capsule from the colour's ghost to its whole, as the band
    /// grows stronger with power.
    private func swatch(_ color: Color, _ text: String) -> some View {
        HStack(spacing: 6) {
            Capsule()
                .fill(color)
                .frame(width: 20, height: 7)
            Text(text).lineLimit(lines)
        }
    }
}

/// The price the plan stands on, in a card of one row, and the way to its
/// chart: "ELPRIS 430 öre ›", as the drawing has it.
private struct PriceRow: View {
    let prices: PriceModel
    let minute: Double
    @ScaledMetric(relativeTo: .title3) private var figure: CGFloat = 22

    var body: some View {
        if let window = prices.prices {
            let current = window.slots.first { minute >= $0.startMs && minute < $0.startMs + $0.durationMs }
            NavigationLink(value: HomeRoute.price(nil)) {
                HStack(alignment: .firstTextBaseline) {
                    Kicker(L("Electricity price"))
                    Spacer(minLength: 8)
                    if let current {
                        Text("\(Text(AppWords.decimal(PriceStrip.text(current.totalMinor, window.currency))).font(Theme.figure(figure)).foregroundStyle(Theme.ink)) \(Text(PriceUnits.unit(window.currency).label).font(.footnote).foregroundStyle(Theme.ink2))")
                            .lineLimit(1)
                            .minimumScaleFactor(0.6)
                            .contentTransition(.numericText())
                    }
                    Image(systemName: "chevron.right")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Theme.ink3)
                        .padding(.leading, 6)
                }
                .padding(.vertical, 10)
                .padding(.horizontal, PlanCard.inset)
                .frame(minHeight: 54)
                .contentShape(Rectangle())
                .modifier(PlanCard())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("plan.price")
        }
    }
}

/// Under the dial the pass, the price and the levers each stand in a
/// card (HannesB's lower part; Fredrik, 29 Nov 2026): the raised ground,
/// a hairline round it and round corners. The one-time research ask over
/// Now wears it too. Elsewhere, space and no boxes.
struct PlanCard: ViewModifier {
    var on = true
    /// Now's cards round a little more (HannesB's design, Fredrik 5 Dec
    /// 2026).
    var radius = Self.radius
    static let radius: CGFloat = 18
    static let inset: CGFloat = 16

    func body(content: Content) -> some View {
        if on {
            content
                .background(Theme.raised, in: RoundedRectangle(cornerRadius: radius, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: radius, style: .continuous).strokeBorder(Theme.hairline, style: StrokeStyle(lineWidth: 1, lineJoin: .round)))
        } else {
            content
        }
    }
}

/// The pass the strip opens on, in a card under the dial's strip: what the
/// battery does and when, the level it leaves with a bar for it, and the
/// price it meets, between hairlines; at its foot when the box planned.
/// The box replans on its own interval and as the day turns out, so the
/// foot names no cadence. With no pass, the sentence in
/// its place. Only this reads the battery's level now, so a reading
/// redraws the card and nothing round it.
private struct PassCard: View {
    let pass: PlanPass?
    let sentence: String
    let placeholder: Bool
    let grey: Bool
    /// "PLAN FROM 14:05" for a plan gone old, or that the box could not
    /// plan; nil while the plan is fresh, as the drawing has no foot.
    let planned: String?
    let alarm: Bool
    var site: SiteModel?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let pass, !placeholder {
                LevelNowColumns(pass: pass, grey: grey, site: site)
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
            if let planned {
                Rectangle().fill(Theme.hairline).frame(height: 1)
                Text(planned)
                    .foregroundStyle(alarm ? Theme.alarm : Theme.ink3)
                    .font(Theme.mono())
                    .tracking(0.5)
                    .fixedSize(horizontal: false, vertical: true)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
            }
        }
        .modifier(PlanCard())
        .animation(.easeOut(duration: 0.2), value: sentence)
    }
}

/// Today's money from the box's own figures, as `plan.dc.html` has it:
/// two cards side by side, the cost so far beside a home with no solar or
/// battery, and the saving where the box's forecast puts it at midnight;
/// one under the other only at the accessibility sizes. A copy kept on this phone or
/// a quarter hour old says when under them. A tap opens what the home
/// saved, where the rest is said.
private struct TodayCard: View {
    let money: TodayMoney
    @ScaledMetric(relativeTo: .title2) private var figure: CGFloat = 24
    @ScaledMetric(relativeTo: .caption2) private var foot: CGFloat = 10
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        NavigationLink(value: HomeRoute.savings) {
            VStack(alignment: .leading, spacing: 6) {
                // Two columns sharing the row, as the drawing's grid does
                // (`repeat(2, minmax(0, 1fr))`); a line under a figure wraps
                // rather than push the other card down. They stack only at
                // the accessibility sizes, where a column is too narrow.
                let both = dynamicTypeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(spacing: 8))
                    : AnyLayout(HStackLayout(alignment: .top, spacing: 8))
                both {
                    card(money.cost)
                    card(money.saving)
                }
                .fixedSize(horizontal: false, vertical: true)
                .redacted(reason: money.placeholder ? .placeholder : [])
                .accessibilityHidden(money.placeholder)
                if !money.footer.trimmingCharacters(in: .whitespaces).isEmpty {
                    footer(money.footer)
                        .padding(.horizontal, 4)
                        .transition(.opacity)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text(L("Reading the savings from your box…")), isEnabled: money.placeholder)
        .accessibilityIdentifier("plan.today")
        .animation(.easeOut(duration: 0.2), value: money)
    }

    /// One card: the kicker, the figure and a line under it, which wraps
    /// rather than cut, since the baseline's figure is the point of it.
    private func card(_ c: TodayMoney.Column) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(c.kicker)
                .font(Theme.mono())
                .tracking(1.4)
                .foregroundStyle(Theme.ink2)
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(c.figure)
                .font(Theme.figure(figure))
                .foregroundStyle(c.known ? Theme.ink : Theme.ink3)
                .contentTransition(.numericText())
                .minimumScaleFactor(0.7)
                .lineLimit(1)
            Text(c.sub)
                .font(.footnote)
                .foregroundStyle(Theme.ink3)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
        .modifier(PlanCard())
    }

    /// `SAVED ON THIS PHONE · AS OF 14:10`, as under the savings.
    private func footer(_ text: String) -> some View {
        Text(text)
            .font(.system(size: foot, design: .monospaced))
            .tracking(0.5)
            .foregroundStyle(Theme.ink3)
            .lineLimit(2)
            .minimumScaleFactor(0.75)
            .dynamicTypeSize(...DynamicTypeSize.xxLarge)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The pass's three figures side by side with hairlines between them, or
/// one under another where they do not fit, as at the largest text sizes.
/// The level's column carries a bar: the level kept in ink, and the part
/// the run moves in its colour, darker at the low end. In the plan's pass
/// card and in Now's, where the three keep one row up to the largest
/// standard size and their words shrink a little rather than stack, as
/// HannesB drew them (Fredrik, 5 Dec 2026).
struct PassColumns: View, Equatable {
    let pass: PlanPass
    var grey = false
    var levelNow: Double?
    /// One row, whatever the words, below the accessibility sizes.
    var oneRow = false
    @ScaledMetric(relativeTo: .title3) private var figure: CGFloat = 19
    @Environment(\.dynamicTypeSize) private var typeSize

    nonisolated static func == (a: Self, b: Self) -> Bool {
        a.pass == b.pass && a.grey == b.grey && a.levelNow.map { $0.rounded() } == b.levelNow.map { $0.rounded() } && a.oneRow == b.oneRow
    }

    var body: some View {
        if oneRow && !typeSize.isAccessibilitySize {
            row(inset: 12)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(pass.spoken)
        } else {
            columns
        }
    }

    /// The three side by side, with hairlines between them.
    private func row(inset: CGFloat) -> some View {
        let look = self.look
        return HStack(alignment: .top, spacing: 0) {
            ForEach(look.figures, id: \.offset) { @Sendable i, f in
                PassColumn(figure: f, index: i, look: look, inset: inset, stacked: false)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private var columns: some View {
        let look = self.look
        return ViewThatFits(in: .horizontal) {
            row(inset: 14)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(look.figures, id: \.offset) { @Sendable i, f in
                    PassColumn(figure: f, index: i, look: look, inset: 14, stacked: true)
                }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(pass.spoken)
    }

    /// What every column needs, as values, so a `@Sendable` closure can
    /// make one (see `Legend`).
    private var look: PassColumn.Look {
        PassColumn.Look(
            figures: Array(pass.figures(levelNow: levelNow).enumerated()),
            levels: pass.levels(levelNow: levelNow),
            grey: grey,
            hue: grey ? Theme.ink3 : PlanStripDrawing.hue(pass.kind),
            figure: figure,
            oneRow: oneRow
        )
    }
}

/// One of the pass's figures in `PassColumns`, with the hairline before it.
private struct PassColumn: View {
    struct Look: Sendable {
        let figures: [(offset: Int, element: PlanPass.Figure)]
        let levels: (from: Double, to: Double)?
        let grey: Bool
        let hue: Color
        let figure: CGFloat
        let oneRow: Bool
    }

    let figure: PlanPass.Figure
    let index: Int
    let look: Look
    let inset: CGFloat
    /// One under another, as at the largest text sizes.
    let stacked: Bool

    private var trailing: Bool { !stacked && index == look.figures.count - 1 }

    var body: some View {
        if stacked {
            if index > 0 { Rectangle().fill(Theme.hairline).frame(height: 1) }
            column
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(inset)
        } else {
            if index > 0 { Rectangle().fill(Theme.hairline).frame(width: 1) }
            column
                .frame(maxWidth: .infinity, alignment: trailing ? .trailing : .leading)
                .padding(.horizontal, inset)
                .padding(.vertical, 14)
        }
    }

    private var column: some View {
        VStack(alignment: trailing ? .trailing : .leading, spacing: 4) {
            Text(figure.title)
                .font(Theme.mono())
                .tracking(0.5)
                .foregroundStyle(look.grey ? Theme.ink3 : tint(figure.tint))
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            Text(figure.value)
                .font(Theme.figure(look.figure))
                .foregroundStyle(look.grey ? Theme.ink3 : Theme.ink)
                .minimumScaleFactor(0.7)
            if index == 1, let bar = look.levels {
                LevelBar(from: bar.from, to: bar.to, hue: look.hue)
                    .frame(height: 6)
                    .padding(.vertical, 2)
                    .accessibilityHidden(true)
            }
            Text(figure.sub)
                .font(.footnote)
                .foregroundStyle(look.grey ? Theme.ink3 : Theme.ink2)
        }
        .lineLimit(1)
        .minimumScaleFactor(look.oneRow ? 0.7 : 1)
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
struct LevelBar: View {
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

/// What the person can change, at the foot of the plan: the mode, in one
/// card whose row names the style too: "Plan · Careful". The style's
/// scale is in the mode sheet, one tap away, so the page fits one screen.
/// While the house stands empty the row says so under the mode: "Away until
/// Fri 16:00".
private struct Levers: View {
    let mode: ModeModel
    let away: AwayModel
    let choose: () -> Void

    var body: some View {
        if let label = mode.label {
            let value: Text = mode.outcome.map { Text($0.text) } ?? Text(label)
            Group {
                if mode.mayControl {
                    Button(action: choose) {
                        row(value: value, tint: Theme.accent, symbol: "chevron.up.chevron.down")
                    }
                    .buttonStyle(.plain)
                    .disabled(!mode.canControl)
                    .accessibilityHint(L("Change mode"))
                    .animation(Theme.spring, value: mode.outcome)
                } else {
                    row(value: value, tint: Theme.ink, symbol: nil)
                        .accessibilityElement(children: .combine)
                }
            }
            .accessibilityIdentifier("plan.mode")
            .padding(.horizontal, PlanCard.inset)
            .frame(minHeight: 54)
            .modifier(PlanCard())
        }
    }

    private func row(value: Text, tint: Color, symbol: String?) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Kicker(L("Mode"))
            Spacer(minLength: 8)
            VStack(alignment: .trailing, spacing: 2) {
                value
                    .font(.body.weight(.semibold))
                    .foregroundStyle(tint)
                    .multilineTextAlignment(.trailing)
                if let line = away.line {
                    Text(line)
                        .font(.footnote)
                        .foregroundStyle(Theme.ink3)
                        .multilineTextAlignment(.trailing)
                        .accessibilityIdentifier("plan.away")
                }
            }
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

/// Today's money, the price and the mode in one row of three tiles, where
/// their cards do not fit one screen: each names its thing in a word and
/// a figure, and a tap opens the whole of it, the savings, the price ahead
/// or the mode sheet.
private struct PlanTiles: View {
    let prices: PriceModel
    let money: TodayMoney
    let mode: ModeModel
    let away: AwayModel
    let minute: Double
    let choose: () -> Void
    @ScaledMetric(relativeTo: .headline) private var figure: CGFloat = 17

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            NavigationLink(value: HomeRoute.savings) {
                // The saving where the box forecasts it, else the cost so far.
                let c = money.saving.known ? money.saving : money.cost
                tile(c.kicker, Text(c.figure).foregroundStyle(c.known ? Theme.ink : Theme.ink3), sub: money.saving.known ? L("forecast") : " ")
                    .redacted(reason: money.placeholder ? .placeholder : [])
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("plan.today")
            NavigationLink(value: HomeRoute.price(nil)) {
                tile(L("Price"), price, sub: prices.prices.map { PriceUnits.unit($0.currency).perKwh } ?? " ")
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("plan.price")
            modeTile
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    /// The price now, "43,5", or a dash before the box has said.
    private var price: Text {
        guard let window = prices.prices,
              let current = window.slots.first(where: { minute >= $0.startMs && minute < $0.startMs + $0.durationMs })
        else { return Text(verbatim: "—").foregroundStyle(Theme.ink3) }
        return Text(AppWords.decimal(PriceStrip.text(current.totalMinor, window.currency))).foregroundStyle(Theme.ink)
    }

    /// "Plan" over its style while the plan runs, else the mode's name.
    /// While the house stands empty the line under it says so, with the
    /// return: "Away · Fri 16:00".
    @ViewBuilder private var modeTile: some View {
        let plan = ModeWords.isPlan(mode.shown)
        let name = mode.outcome?.text ?? (plan ? L("Plan") : (mode.label ?? "—"))
        let style = plan && mode.outcome == nil ? mode.shownStyle.map { L($0.name) } ?? " " : " "
        let sub = away.brief ?? style
        if mode.mayControl {
            Button(action: choose) {
                tile(L("Mode"), Text(name).foregroundStyle(Theme.accent), sub: sub, symbol: "chevron.up.chevron.down")
            }
            .buttonStyle(.plain)
            .disabled(!mode.canControl)
            .accessibilityHint(L("Change mode"))
            .accessibilityIdentifier("plan.mode")
        } else {
            tile(L("Mode"), Text(name).foregroundStyle(Theme.ink), sub: sub, symbol: nil)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("plan.mode")
        }
    }

    private func tile(_ kicker: String, _ value: Text, sub: String, symbol: String? = "chevron.right") -> some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Kicker(kicker)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Spacer(minLength: 0)
                if let symbol {
                    Image(systemName: symbol)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(Theme.ink3)
                }
            }
            value
                .font(Theme.figure(figure))
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .contentTransition(.numericText())
            Text(sub)
                .font(.caption2)
                .foregroundStyle(Theme.ink3)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .contentShape(Rectangle())
        .modifier(PlanCard())
        .accessibilityElement(children: .combine)
    }
}

private extension String {
    /// "Power is cheap · up to 3 kW": a sentence starts with a capital.
    var capitalizedFirst: String {
        guard let first else { return self }
        return first.uppercased() + dropFirst()
    }
}
