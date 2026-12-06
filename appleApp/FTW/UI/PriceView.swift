import FTWKit
import SwiftUI

/// The price (HannesB's design, Fredrik 5 Dec 2026). Three tabs: today
/// and tomorrow from the prices the phone already holds, and History from
/// the box's stored prices, a day of quarters or seven days, thirty days
/// or twelve months of means, stepped back with arrows. Over the chart
/// the price now, or the stretch's average, as the hero, and the choice of
/// which price; the chart is one stepped line standing on zero in the
/// plan's colours; under it three rings hold the average, the lowest and
/// the highest against an equally long stretch before. A finger on the
/// chart gives the hero the price under it and comes back on lift.
struct PriceView: View {
    let home: HomeModels
    /// A day to open on, midnight to midnight; nil opens on today.
    var dayMs: Double?
    @State private var tab: PriceTab
    @State private var span: PriceSpan
    @State private var back: Int
    @State private var scrub = ScrubModel()

    init(home: HomeModels, dayMs: Double? = nil) {
        self.home = home
        self.dayMs = dayMs
        var tab = PriceTab.today, span = PriceSpan.day, back = 1
        if let dayMs {
            // A day of history is the box's day.
            let calendar = home.priceHistory.calendar
            let today = PriceDay.midnight(home.site.nowMs, calendar: calendar)
            let asked = PriceDay.midnight(dayMs, calendar: calendar)
            let days = calendar.dateComponents([.day], from: Date(timeIntervalSince1970: asked / 1000), to: Date(timeIntervalSince1970: today / 1000)).day ?? 0
            if days == -1 { tab = .tomorrow } else if days > 0 { tab = .history; back = min(days, PriceSpan.day.maxBack) }
        }
        #if DEBUG
        // `-FTWPriceTab history -FTWPriceSpan week -FTWPriceBack 2`, so the
        // demo can photograph every tab.
        let defaults = UserDefaults.standard
        if let t = defaults.string(forKey: "FTWPriceTab").flatMap(PriceTab.init(rawValue:)) { tab = t }
        if let s = defaults.string(forKey: "FTWPriceSpan").flatMap(PriceSpan.init(rawValue:)) { span = s }
        if defaults.integer(forKey: "FTWPriceBack") > 0 { back = defaults.integer(forKey: "FTWPriceBack") }
        #endif
        _tab = State(initialValue: tab)
        _span = State(initialValue: span)
        _back = State(initialValue: back)
    }

    /// History's days and months are the box's, cut in its zone.
    private var calendar: Calendar { home.priceHistory.calendar }

    /// The stretch History shows; nil on the other tabs.
    private var period: PricePeriod? {
        tab == .history ? PricePeriod.make(span, back: back, nowMs: home.site.nowMs, calendar: calendar) : nil
    }

    var body: some View {
        PullScroll {
            VStack(alignment: .leading, spacing: 0) {
                PriceTabs(tab: $tab.animation(Theme.spring))
                    .accessibilityIdentifier("price.tab")
                if let period {
                    SpanTabs(span: $span.animation(Theme.spring)) { back = 1 }
                        .padding(.top, 12)
                    PeriodRow(label: period.label(calendar: calendar), back: period.canStepBack, forward: period.canStepForward) { step in
                        withAnimation(Theme.spring) { back = max(1, min(span.maxBack, back + step)) }
                    }
                    .padding(.top, 4)
                }
                PriceBody(home: home, tab: tab, period: period, scrub: scrub)
                    .padding(.top, period == nil ? 20 : 8)
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 24)
            .frame(maxWidth: 640, alignment: .topLeading)
            .frame(maxWidth: .infinity, alignment: .top)
        }
        .background(Theme.ground)
        .navigationTitle(L("Electricity price"))
        .onAppear {
            home.prices.activate()
            // Yesterday, for today's rings.
            home.prices.activatePast()
            home.nodes.plan.activate()
            home.priceHistory.show(period)
            LaunchClock.mark("first content")
        }
        .onDisappear {
            home.prices.deactivate()
            home.prices.deactivatePast()
            home.nodes.plan.deactivate()
            home.priceHistory.show(nil)
        }
        .onChange(of: period) { _, next in home.priceHistory.show(next) }
    }
}

/// Idag, Imorgon and Historik as `elpris.dc.html` draws them: a pill of
/// 4 pt round three tabs of 36 pt, the chosen one lit.
private struct PriceTabs: View {
    @Binding var tab: PriceTab

    var body: some View {
        HStack(spacing: 0) {
            ForEach(PriceTab.allCases, id: \.self) { t in
                Button { tab = t } label: {
                    Text(t.label)
                        .font(.system(size: 15, weight: .semibold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .foregroundStyle(t == tab ? Theme.ink : Theme.ink2)
                        .frame(maxWidth: .infinity, minHeight: 36)
                        .background { if t == tab { Capsule().fill(Theme.ink.opacity(0.1)) } }
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(t == tab ? [.isSelected] : [])
            }
        }
        .padding(4)
        .background(Theme.ink.opacity(0.04), in: Capsule())
        .overlay(Capsule().strokeBorder(Theme.hairline))
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L("Which prices"))
    }
}

/// Day, Week, Month and Year under History, a line under the chosen one.
private struct SpanTabs: View {
    @Binding var span: PriceSpan
    let picked: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(PriceSpan.allCases, id: \.self) { s in
                Button {
                    span = s
                    picked()
                } label: {
                    Text(s.label)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .foregroundStyle(s == span ? Theme.ink : Theme.ink3)
                        .frame(maxWidth: .infinity, minHeight: 36)
                        .overlay(alignment: .bottom) {
                            Rectangle()
                                .fill(s == span ? Theme.ink : .clear)
                                .frame(height: 2)
                        }
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(s == span ? [.isSelected] : [])
                .accessibilityIdentifier("price.span.\(s.rawValue)")
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L("Span"))
    }
}

/// "‹ FRI 4 DEC ›": the stretch, and the arrows that step it, back no
/// further than its reach and on no further than yesterday.
private struct PeriodRow: View {
    let label: String
    let back: Bool
    let forward: Bool
    let step: (Int) -> Void

    var body: some View {
        HStack(spacing: 0) {
            StepButton(symbol: "chevron.left", label: L("Earlier"), enabled: back) { step(1) }
                .accessibilityIdentifier("price.back")
            Spacer(minLength: 4)
            Kicker(label)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .contentTransition(.numericText())
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 4)
            StepButton(symbol: "chevron.right", label: L("Later"), enabled: forward) { step(-1) }
                .accessibilityIdentifier("price.forward")
        }
        .frame(minHeight: 36)
    }
}

/// Everything one tab draws, as values, so the page below redraws once per
/// change of prices, plan, choice or minute.
struct PriceScreen: Equatable {
    var chart: PriceChart
    /// The hero at rest: the price now, or the stretch's average.
    var restFigure: String
    var restWord: String
    var restPriced: Bool
    /// Over an empty chart: why it is empty.
    var note: String?
    /// "TOMORROW", "~13:00", while tomorrow's prices are on their way.
    var upcoming: [String]
    /// The whole chart is on its way: tomorrow before it is out.
    var waiting: Bool
    var rings: [PriceRing]?
    var compare: String
    var vatPermille: Int?
    /// What the price holds, for a finger on a slot the plan leaves alone.
    var included: String
    var planned: Bool
}

/// Reads the minute, the prices, the plan, the history and the choice of
/// price, and hands the tab on as one value.
private struct PriceBody: View {
    @AppStorage(PriceShown.feesKey, store: PriceShown.defaults) private var fees = true
    @AppStorage(PriceShown.vatKey, store: PriceShown.defaults) private var vat = true
    let home: HomeModels
    let tab: PriceTab
    let period: PricePeriod?
    let scrub: ScrubModel

    var body: some View {
        if let screen {
            PricePage(screen: screen, scrub: scrub)
                .equatable()
        } else {
            Text(L("Reading the prices from your box…"))
                .font(.subheadline)
                .foregroundStyle(Theme.ink2)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var screen: PriceScreen? {
        let site = home.site
        let calendar = Calendar.current
        let clock = ZoneClock.of(.current)
        let choice = PriceShown(fees: fees, vat: vat)
        let held = home.prices.prices
        let vatPermille = held?.vatPermille
        let currency = held?.currency ?? home.prices.currency
        let zone = held?.zone ?? ""
        func named(_ word: String) -> String { zone.isEmpty ? word : word + " · " + zone }
        let nowMs = site.minuteMs
        let today = PriceDay.midnight(nowMs, calendar: calendar)
        let tomorrow = PriceDay.midnight(nowMs, days: 1, calendar: calendar)
        let after = PriceDay.midnight(nowMs, days: 2, calendar: calendar)
        let yesterday = PriceDay.midnight(nowMs, days: -1, calendar: calendar)
        func shown(_ from: Double, _ to: Double) -> [PriceSlot] {
            choice.apply(home.prices.slots(fromMs: from - 3_600_000, toMs: to + 3_600_000), vatPermille: vatPermille)
        }
        func included(_ slots: [PriceSlot]) -> String {
            let kind = choice.kind(vatPermille: vatPermille)
            return kind == .totalWithVAT ? PriceGlance.text(PriceGlance.included(slots)) : PriceShown.words(kind)
        }

        switch tab {
        case .today, .tomorrow:
            guard held != nil else { return nil }
            let isToday = tab == .today
            let from = isToday ? today : tomorrow, to = isToday ? tomorrow : after
            let slots = shown(from, to)
            let plan = home.nodes.planShare.entry
            let chart = PriceDay.chart(slots, fromMs: from, toMs: to, nowMs: nowMs, plan: plan, currency: currency, clock: clock)
            let mine = PriceStats.of(slots, fromMs: from, toMs: to)
            let before = isToday ? PriceStats.of(shown(yesterday, today), fromMs: yesterday, toMs: today) : PriceStats.of(shown(today, tomorrow), fromMs: today, toMs: tomorrow)
            // Tomorrow's prices are the market's: the box serves them once
            // it has them, and the phone asks again after the hour they
            // usually come.
            let tomorrowOut = home.prices.slots(fromMs: tomorrow, toMs: after).contains { $0.startMs >= tomorrow }
            let early = clock.minuteOfDay(nowMs) < 13 * 60
            let nowIndex = chart.nowIndex
            return PriceScreen(
                chart: chart,
                restFigure: isToday ? (nowIndex.map { chart.figure[$0] } ?? "—") : (chart.meanText.isEmpty ? "—" : chart.meanText),
                restWord: isToday ? (zone.isEmpty ? L("Now") : NodeWords.format("Now · %@", zone)) : named(L("Average tomorrow")),
                restPriced: isToday ? nowIndex.map { chart.minor[$0] != nil } ?? false : !chart.isEmpty,
                note: chart.isEmpty ? (isToday ? L("No prices for this time.") : L("Not out yet. Usually around 13:00.")) : nil,
                upcoming: isToday && !tomorrowOut ? (early ? [PriceChart.tomorrowWord, "~13:00"] : [PriceChart.tomorrowWord]) : [],
                waiting: !isToday && chart.isEmpty,
                rings: PriceRing.three(mine, before: before, currency: currency),
                compare: isToday ? L("The rings show the price against yesterday") : L("The rings show the price against today"),
                vatPermille: vatPermille,
                included: included(slots),
                planned: true
            )
        case .history:
            guard let period else { return nil }
            let history = home.priceHistory
            // The box's rows are cut in its zone, so the stretch, its names
            // and its axis are too.
            let calendar = history.calendar
            let clock = ZoneClock.of(calendar.timeZone)
            let summary = history.summary(period)
            let split = summary.map(period.split)
            let mine = split.flatMap { PriceStats.of($0.now, shown: choice, vatPermille: vatPermille) }
            let before = split.flatMap { PriceStats.of($0.before, shown: choice, vatPermille: vatPermille) }
            let chart: PriceChart
            var slots: [PriceSlot] = []
            if period.span == .day {
                let day = history.quarters(period)
                slots = choice.apply(day?.slots ?? [], vatPermille: vatPermille ?? day?.vatPermille)
                chart = PriceDay.chart(slots, fromMs: period.fromMs, toMs: period.toMs, nowMs: nowMs, plan: nil, currency: currency, clock: clock)
            } else {
                let points = summary.map { period.points($0, shown: choice, vatPermille: vatPermille, calendar: calendar) }
                    ?? period.edges.dropLast().map { _ in PriceChart.Point(minor: nil, partial: false, name: "") }
                chart = PriceChart.series(points, meanMinor: mine?.meanMinor, ticks: period.ticks(calendar: calendar), caption: period.caption, currency: currency)
            }
            // What the box answered, or why it has nothing yet.
            let note: String? = !history.available ? L("Your box needs an update to show price history.")
                : summary == nil ? (history.problem ?? L("Reading the prices from your box…"))
                : mine == nil ? L("Your box has no prices for this time.")
                : nil
            let meanText = mine.map { PriceRing.money($0.meanMinor, currency) }
            return PriceScreen(
                chart: chart,
                restFigure: meanText ?? "—",
                restWord: named(period.averageWord),
                restPriced: mine != nil,
                note: note,
                upcoming: [],
                waiting: false,
                rings: history.available ? PriceRing.three(mine, before: before, currency: currency) : nil,
                compare: period.compareWord,
                vatPermille: vatPermille,
                included: period.span == .day ? included(slots) : "",
                planned: false
            )
        }
    }
}

private struct PricePage: View, Equatable {
    let screen: PriceScreen
    let scrub: ScrubModel

    nonisolated static func == (a: Self, b: Self) -> Bool {
        a.screen == b.screen && a.scrub === b.scrub
    }

    var body: some View {
        let chart = screen.chart
        VStack(alignment: .leading, spacing: 0) {
            PriceHero(chart: chart, screen: screen, scrub: scrub)
                .fixedSize(horizontal: false, vertical: true)
            PriceReadout(chart: chart, included: screen.included, planned: screen.planned, scrub: scrub, vatPermille: screen.vatPermille)
                .padding(.top, 6)
                .fixedSize(horizontal: false, vertical: true)
            ZStack {
                PriceCurveChart(chart: chart, upcoming: screen.upcoming, waiting: screen.waiting, scrub: scrub)
                if let note = screen.note {
                    Text(note)
                        .font(.subheadline)
                        .foregroundStyle(Theme.ink2)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 28)
                        .allowsHitTesting(false)
                        .accessibilityIdentifier("price.note")
                }
            }
            .frame(height: 290)
            .padding(.top, 12)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            .accessibilityElement()
            .accessibilityLabel(L("Electricity price"))
            .accessibilityHint(L("Drag to read the price."))
            .accessibilityChartDescriptor(PriceDescriptor(chart: chart))
            .accessibilityIdentifier("price.chart")
            if !chart.planParts.isEmpty {
                PlanAtThesePrices(line: chart.planLine, parts: chart.planParts, unit: " " + PriceUnits.unit(chart.currency).label.uppercased())
                    .padding(.top, 16)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let rings = screen.rings {
                PriceRings(rings: rings, unit: PriceUnits.unit(chart.currency).label, compare: screen.compare)
                    .padding(.top, 28)
            }
        }
    }
}

/// "128 öre/kWh", and under it "Now · SE3" or the stretch's average.
/// Under a finger it gives way to the price and time there with no
/// animation; on lift it comes back with the spring.
private struct PriceHero: View {
    let chart: PriceChart
    let screen: PriceScreen
    let scrub: ScrubModel
    @ScaledMetric(relativeTo: .largeTitle) private var figureSize: CGFloat = 60
    @ScaledMetric(relativeTo: .title2) private var unit: CGFloat = 24

    var body: some View {
        let spanMean = scrub.span.flatMap(chart.mean)
        let i = scrub.index
        let priced = spanMean != nil || i.map { chart.minor[$0] != nil } ?? screen.restPriced
        let figure = spanMean.map(chart.figure) ?? i.map { chart.figure[$0] } ?? screen.restFigure
        let word = scrub.span.map(chart.when) ?? i.map { chart.when[$0] } ?? screen.restWord
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(figure)
                    .font(Theme.figure(figureSize))
                    .tracking(-1)
                    .foregroundStyle(priced ? Theme.ink : Theme.ink3)
                    .contentTransition(.numericText())
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                    .layoutPriority(1)
                Text(chart.unit)
                    .font(.system(size: unit, weight: .semibold))
                    .foregroundStyle(Theme.ink2)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
            }
            Text(word)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(Theme.ink2)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .padding(.top, 6)
                .accessibilityIdentifier("price.when")
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .transaction { $0.animation = scrub.isDown ? nil : Theme.spring }
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("price.hero")
    }
}

/// The surface and the finger's overlay on the same frame. Mono labels
/// are sized with the text and stop growing at accessibility1.
private struct PriceCurveChart: View {
    let chart: PriceChart
    let upcoming: [String]
    let waiting: Bool
    let scrub: ScrubModel
    @ScaledMetric(relativeTo: .caption2) private var axis: CGFloat = 10
    @ScaledMetric(relativeTo: .caption2) private var kicker: CGFloat = 10.5
    @ScaledMetric(relativeTo: .caption) private var tag: CGFloat = 11

    var body: some View {
        let frame = PriceCurveDrawing.frame(axis: axis, kicker: kicker, tag: tag, labels: [PriceChart.averageWord, chart.meanText] + chart.lines.map(\.label) + upcoming)
        ZStack {
            ChartSurface(drawing: PriceCurveDrawing(chart: chart, frame: frame, axis: axis, kicker: kicker, upcoming: upcoming, waiting: waiting))
                .equatable()
            ScrubOverlay(
                track: ScrubTrack(grid: chart.grid, domain: chart.domain, values: chart.shown, tags: chart.tag, landmarks: chart.landmarks),
                frame: frame,
                model: scrub,
                tagSize: tag,
                spanTag: { [chart] r in chart.when(r) + "  " + (chart.mean(r).map { NodeWords.format("avg %@", chart.figure($0)) } ?? "—") }
            )
        }
    }
}

/// The average, the lowest and the highest, each in a ring against the
/// stretch before: the ring fills as far as this is of that, and a dearer
/// stretch fills it and lays its excess on top in the warm colour
/// (HannesB's design, Fredrik 5 Dec 2026). Under each, the change and
/// what it was; under all three, what they are held against.
private struct PriceRings: View {
    let rings: [PriceRing]
    let unit: String
    let compare: String
    @ScaledMetric(relativeTo: .title2) private var figureSize: CGFloat = 24
    @ScaledMetric(relativeTo: .caption2) private var nameSize: CGFloat = 11

    var body: some View {
        VStack(spacing: 12) {
            HStack(alignment: .top, spacing: 8) {
                ForEach(rings, id: \.name) { ring in
                    VStack(spacing: 8) {
                        Text(ring.name)
                            .font(.system(size: min(nameSize, 15), weight: .medium, design: .monospaced))
                            .tracking(1.2)
                            .foregroundStyle(Theme.ink2)
                            .lineLimit(1)
                        ZStack {
                            Circle().stroke(Theme.ink.opacity(0.1), lineWidth: 7)
                            Circle()
                                .trim(from: 0, to: ring.fill)
                                .stroke(Theme.dayLow, style: StrokeStyle(lineWidth: 7, lineCap: .round))
                                .rotationEffect(.degrees(-90))
                                .opacity(ring.fill > 0.005 ? 1 : 0)
                            Circle()
                                .trim(from: 0, to: ring.over)
                                .stroke(Theme.dayHigh, style: StrokeStyle(lineWidth: 7, lineCap: .round))
                                .rotationEffect(.degrees(-90))
                                .opacity(ring.over > 0.005 ? 1 : 0)
                            VStack(spacing: 0) {
                                Text(ring.figure)
                                    .font(Theme.figure(figureSize, weight: .bold))
                                    .foregroundStyle(Theme.ink)
                                    .contentTransition(.numericText())
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.5)
                                Text(unit)
                                    .font(.system(size: 11))
                                    .foregroundStyle(Theme.ink3)
                            }
                            .padding(.horizontal, 12)
                        }
                        .frame(width: 96, height: 96)
                        .animation(Theme.spring, value: ring.fill)
                        .animation(Theme.spring, value: ring.over)
                        Text(ring.change.isEmpty ? " " : ring.change)
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(Theme.ink)
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                        Text(ring.was.isEmpty ? " " : ring.was)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(Theme.ink3)
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                    }
                    .frame(maxWidth: .infinity)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel([ring.name, ring.figure + " " + unit, ring.change, ring.was].filter { !$0.isEmpty }.joined(separator: ", "))
                }
            }
            // Said only when there is a stretch before to hold against;
            // its line is kept, so nothing moves when a step finds one.
            Text(compare)
                .font(.caption)
                .foregroundStyle(Theme.ink3)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .opacity(rings.contains { $0.before != nil } ? 1 : 0)
                .accessibilityHidden(!rings.contains { $0.before != nil })
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L("Price against the period before"))
        .accessibilityIdentifier("price.rings")
    }
}

/// What the plan already read does at these prices, a line per run in
/// the kickers' mono and in the colour of the steps it names, so it is the
/// chart's legend too: `CHARGES 10:30–15:15 AT 38–55 ÖRE`, then
/// `DISCHARGES 16–21 AT 59–133 ÖRE` (Erik, 21 Nov 2026).
private struct PlanAtThesePrices: View {
    let line: String
    let parts: [PriceChart.PlanPart]
    let unit: String
    @ScaledMetric(relativeTo: .caption2) private var size: CGFloat = 10.5

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(parts.enumerated()), id: \.offset) { _, part in
                Text(verbatim: part.text + unit)
                    .foregroundStyle(PriceBarsDrawing.hue(part.kind))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
        }
        .font(.system(size: min(size, 15), weight: .medium, design: .monospaced))
        .tracking(0.5)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(line)
        .accessibilityIdentifier("price.plan")
    }
}

/// Two reserved lines under the hero: at rest the choice of which price
/// it shows, under a finger what the plan does then, or that a day holds
/// part of its prices. The page never moves.
private struct PriceReadout: View {
    let chart: PriceChart
    let included: String
    let planned: Bool
    let scrub: ScrubModel
    let vatPermille: Int?

    var body: some View {
        let resting = scrub.span == nil && scrub.index == nil
        ZStack(alignment: .topLeading) {
            Text(verbatim: "\n")
            Text(resting ? " " : text)
                .accessibilityIdentifier("chart.readout")
            PriceChoiceMenu(vatPermille: vatPermille)
                .opacity(resting ? 1 : 0)
                .allowsHitTesting(resting)
                .accessibilityHidden(!resting)
        }
        .font(.subheadline)
        .foregroundStyle(Theme.ink2)
        .lineLimit(2, reservesSpace: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .transaction { $0.animation = nil }
        // The menu's mono stops growing where every mono line does.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }

    private var text: String {
        if let r = scrub.span {
            guard let mean = chart.mean(r) else { return included }
            let average = NodeWords.format("average %@", chart.figure(mean) + " " + chart.unit)
            return mean < 0 ? PriceChart.paidWord + " · " + average : average
        }
        guard let i = scrub.index else { return included }
        let doing = chart.doing[i]
        if !doing.isEmpty { return doing }
        return planned ? L("Nothing planned then") : included
    }
}

/// Which price the chart shows, chosen here as well as in Settings: one
/// choice for the whole phone (xorath, 11 Nov 2026). A menu of its two
/// switches, named by what it shows.
private struct PriceChoiceMenu: View {
    @AppStorage(PriceShown.feesKey, store: PriceShown.defaults) private var fees = true
    @AppStorage(PriceShown.vatKey, store: PriceShown.defaults) private var vat = true
    let vatPermille: Int?

    var body: some View {
        let kind = PriceShown(fees: fees, vat: vat).kind(vatPermille: vatPermille)
        Menu {
            // A menu's own checkmarks, not the app's switches.
            Toggle(L("With grid fee and tax"), isOn: $fees).toggleStyle(.automatic)
            Toggle(L("With VAT"), isOn: $vat).toggleStyle(.automatic)
        } label: {
            HStack(spacing: 6) {
                Text(PriceShown.label(kind))
                    .font(Theme.mono())
                    .tracking(0.5)
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption2.weight(.semibold))
            }
            .foregroundStyle(Theme.ink)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .accessibilityLabel(L("Price shown"))
        .accessibilityValue(PriceShown.label(kind))
        .accessibilityIdentifier("price.choice")
    }
}

/// The prices as VoiceOver reads them: a slot or a day a step.
struct PriceDescriptor: AXChartDescriptorRepresentable {
    let chart: PriceChart

    func makeChartDescriptor() -> AXChartDescriptor {
        let values = chart.shown.compactMap { $0 }
        let lo = min(0, values.min() ?? 0), hi = max(lo + 1, values.max() ?? 1)
        let start = chart.grid.fromMs, end = max(start + 1, chart.grid.toMs)
        let series = !chart.pointNames.isEmpty
        let x = AXNumericDataAxisDescriptor(title: L("Time"), range: start...end, gridlinePositions: []) { v in
            series ? chart.pointNames[max(0, min(chart.pointNames.count - 1, Int(v)))] : Readouts.clock(v)
        }
        let y = AXNumericDataAxisDescriptor(title: L("Electricity price"), range: lo...hi, gridlinePositions: []) { "\(AppWords.decimal(PowerFormat.fixed($0, 1))) \(chart.unit)" }
        let points = chart.shown.indices.compactMap { i in
            chart.shown[i].map { AXDataPoint(x: chart.grid.startMs(i), y: $0, additionalValues: [], label: chart.doing[i].isEmpty ? nil : chart.doing[i]) }
        }
        let data = AXDataSeriesDescriptor(name: L("Electricity price"), isContinuous: false, dataPoints: points)
        return AXChartDescriptor(title: L("Electricity price"), summary: chart.cheapestText.isEmpty ? nil : chart.cheapestText, xAxis: x, yAxis: y, additionalAxes: [], series: [data])
    }
}
