import Accessibility
import FTWKit
import SwiftUI

/// One node over a day, a week, a month or a year (Fredrik, 30 Nov 2026:
/// from a month or a year in History, a node opened on today, two days from
/// the past): the History side of a node's own view. History's row opens
/// it on the span and the period the tab shows. Day, Week, Month and Year
/// over it open the newest of each, Day on yesterday since today is the
/// node's Today (HannesB's design, Fredrik 5 Dec 2026). Its arrows step
/// the period as the tab's do, and a tap on a bar goes one step in: a
/// year's month, a week's or a month's day. Back goes one step out. Under
/// the chart, three rings hold the period against the one before.
///
/// It shows the box's record and is never live: a day's line from its
/// tiles, a bar per day from the daily ledger, a bar per month from its
/// days. It asks for its own period and the one before beside the tab's,
/// so the tab still shows what it showed on the way back.
struct NodeHistoryView: View {
    let home: HomeModels
    let node: EnergyNode
    let focus: HistoryFocus
    @State private var stepped: HistoryFocus?
    @State private var viewer = UUID()
    /// Asks for the period the rings hold this one against.
    @State private var viewerBefore = UUID()
    @State private var scrub = ScrubModel()
    /// Today's tiles are asked for while today is shown.
    @State private var todayAsked = false
    /// The page holds still while a finger reads the chart.
    @State private var chartHolds = false
    @State private var chartTouch = DialTouch()
    @Environment(\.dynamicTypeSize) private var typeSize

    private var shown: HistoryFocus { stepped ?? focus }

    var body: some View {
        Group {
            if typeSize.isAccessibilitySize {
                ScrollView { page(flexible: false) }.topOnEntry()
            } else {
                FitPage { _ in page(flexible: true) }
            }
        }
        .scrollDisabled(chartHolds)
        // Every touch, beside the scroll, for the chart: a gesture on the
        // chart itself holds the page still.
        .simultaneousGesture(
            DragGesture(minimumDistance: 0, coordinateSpace: .global)
                .onChanged { chartTouch.change($0) }
                .onEnded { _ in chartTouch.end() }
        )
        .environment(\.chartPage, ChartPage(holds: $chartHolds, touch: chartTouch))
        .background(Theme.ground)
        .navigationTitle(node.title)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            let charger = !home.loadpoints.points.isEmpty
            home.nodes.periods.withCar = charger
            home.nodes.pastDay.withCar = charger
            look(at: shown)
            LaunchClock.mark("first content")
        }
        .onDisappear { look(at: nil) }
        .onChange(of: shown) { _, now in
            scrub.lift()
            look(at: now)
        }
    }

    private func page(flexible: Bool) -> some View {
        NodeHistoryBody(home: home, node: node, focus: shown, scrub: scrub, flexible: flexible, step: { by in
            stepped = shown.stepped(by, nowMs: home.site.nowMs, calendar: home.nodes.periods.calendar)
        }, pick: { span in
            withAnimation(Theme.spring) {
                stepped = HistoryFocus.newest(span, nowMs: home.site.nowMs, calendar: home.nodes.periods.calendar)
            }
        })
        .padding(.top, 0)
        .padding(.bottom, 6)
        .frame(maxWidth: 640, maxHeight: flexible ? .infinity : nil, alignment: .topLeading)
        .frame(maxWidth: .infinity)
    }

    /// Asks for what `focus` shows, and no longer for what it showed: a
    /// week, a month or a year from the daily ledger, a day before today
    /// from its tiles, today from the tiles the home already holds.
    private func look(at focus: HistoryFocus?) {
        let nodes = home.nodes
        let calendar = nodes.periods.calendar
        let day = focus?.day(calendar: calendar)
        let today = day?.key == Savings.dayName(home.site.nowMs, calendar: calendar)
        nodes.periods.watch(focus, as: viewer)
        nodes.pastDay.watch(today ? nil : day, as: viewer)
        // The period before, for the rings: today's yesterday is in the
        // tiles the home holds.
        let before = focus.map { NodeRings.before($0, nowMs: home.site.nowMs, calendar: calendar) }
        nodes.periods.watch(before, as: viewerBefore)
        nodes.pastDay.watch(today ? nil : before?.day(calendar: calendar), as: viewerBefore)
        // The grid's day marks its peak hour, from its month's peaks.
        if node == .grid { nodes.peaks.watch(day == nil ? nil : focus, as: viewer) }
        guard today != todayAsked else { return }
        todayAsked = today
        if today {
            nodes.history.activate()
            if node == .car { nodes.carEnergy.activate() }
        } else {
            nodes.history.deactivate()
            if node == .car { nodes.carEnergy.deactivate() }
        }
    }
}

/// Reads the models and the minute, and hands each part a value.
private struct NodeHistoryBody: View {
    let home: HomeModels
    let node: EnergyNode
    let focus: HistoryFocus
    let scrub: ScrubModel
    var flexible = false
    let step: (Int) -> Void
    /// Day, Week, Month or Year, each on its newest.
    let pick: (HistorySpan) -> Void
    @Environment(\.openRoute) private var open

    var body: some View {
        let periods = home.nodes.periods
        let calendar = periods.calendar
        let now = home.site.minuteMs
        let content = Self.content(node, focus: focus, home: home, nowMs: now)
        let rings = NodeRings.history(node, focus: focus, home: home, nowMs: now)
        let period = focus.period(nowMs: now, calendar: calendar)
        let running = period.map { $0.todayIndex != nil } ?? (focus.day(calendar: calendar)?.key == Savings.dayName(now, calendar: calendar))
        VStack(alignment: .leading, spacing: 0) {
            UnderlineTabs(tabs: HistorySpan.allCases.map { .init(value: $0, label: $0.label, id: "nodehistory.span.\($0.rawValue)") },
                          selected: focus.span, pick: pick)
                .padding(.horizontal, 16)
            NodeHistoryHeader(title: focus.title(nowMs: now, calendar: calendar), span: focus.span,
                              steps: focus.steps(nowMs: now, earliest: periods.earliest, calendar: calendar), step: step)
                .padding(.horizontal, 8)
                .padding(.top, 2)
            NodeHistoryHero(node: node, glance: content.glance, scrub: scrub)
                .padding(.horizontal, 20)
                .padding(.top, 2)
            Group {
                switch content.chart {
                case .bars(let bars):
                    NodeBarsChart(node: node, bars: bars, glance: content.glance, scrub: scrub, open: bars.opens ? { i in
                        guard let next = focus.into(i, nowMs: home.site.nowMs, calendar: calendar) else { return }
                        open(.history(node, next))
                    } : nil)
                case .day(let day):
                    NodeDayChart(node: node, day: day, glance: content.glance, scrub: scrub)
                }
            }
            .frame(minHeight: flexible ? 104 : 176, maxHeight: 176)
            .layoutPriority(flexible ? -1 : 0)
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            Text(content.foot ?? " ")
                .font(Theme.mono())
                .tracking(0.5)
                .foregroundStyle(Theme.ink3)
                .lineLimit(2)
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                .padding(.horizontal, 20)
                .padding(.top, 6)
                .accessibilityIdentifier("nodehistory.foot")
            CompareRingsView(node: node, rings: rings, note: CompareRings.note(focus.span, open: running))
                .padding(.horizontal, 20)
                .padding(.top, 8)
                .animation(Theme.spring, value: rings == nil)
            if flexible { Spacer(minLength: 0) }
        }
    }

    struct Content {
        var glance: NodeHistoryGlance
        var chart: Chart
        /// Why something is missing, or when old figures are from.
        var foot: String?
    }

    enum Chart {
        case bars(NodeBars)
        case day(NodeDay)
    }

    @MainActor
    static func content(_ node: EnergyNode, focus: HistoryFocus, home: HomeModels, nowMs: Double) -> Content {
        let nodes = home.nodes
        let periods = nodes.periods
        let calendar = periods.calendar
        if let p = focus.period(nowMs: nowMs, calendar: calendar) {
            let row = periods.row(node, period: p, nowMs: nowMs)
            let glance = NodeHistoryGlance.period(node, row: row, period: p, nowMs: nowMs, calendar: calendar)
            let bars = NodeBars(bars: row.bars, labels: p.axis(calendar: calendar), today: p.todayIndex,
                                limit: max(0, p.begun.count - 1), byMonth: p.isYear, opens: true)
            return Content(glance: glance, chart: .bars(bars), foot: periods.problem(for: p) ?? periods.asOf(p, nowMs: nowMs))
        }
        guard let day = focus.day(calendar: calendar) else {
            return Content(glance: NodeHistoryGlance(reading: NodeHistoryGlance.shape(node), slots: [], tags: [], note: nil),
                           chart: .bars(NodeBars(bars: [], labels: [], today: nil, limit: 0, byMonth: false, opens: false)), foot: nil)
        }
        let zone = calendar.timeZone
        // Today from the tiles the home holds, as History's own rows.
        if day.key == Savings.dayName(nowMs, calendar: calendar) {
            let history = nodes.history
            if node == .car {
                let car = nodes.carEnergy
                let hours = car.hours.filter { $0.startMs + $0.lenMs > day.startMs }
                return Content(glance: .car(wh: car.loaded ? car.wh(sinceMs: day.startMs) : nil, problem: car.problem),
                               chart: .day(NodeDay(day: day, samples: Self.car(hours), stepMs: 3_600_000, nowMs: nowMs, zone: zone)), foot: car.problem)
            }
            let step = history.frame?.stepMs ?? 300_000
            // Five minutes still filling are no mean yet: they wait to
            // close, as on the node's timeline.
            let samples = history.samples(node, fromMs: day.startMs).map { s in
                s.startMs + step <= home.site.nowMs ? ChartSample(startMs: s.startMs, value: s.watts, fetching: s.fetching) : ChartSample(startMs: s.startMs, value: nil, fetching: true)
            }
            let peak = Self.peak(node, day: day, home: home, calendar: calendar)
            var glance = NodeHistoryGlance.day(node, energy: history.today(node), problem: history.problem)
            if glance.note == nil { glance.note = peak?.note }
            return Content(glance: glance, chart: .day(NodeDay(day: day, samples: samples, stepMs: step, nowMs: nowMs, zone: zone, peak: peak?.mark)),
                           foot: history.cloudNote(nowMs: nowMs) ?? history.problem)
        }
        let past = nodes.pastDay
        let problem = past.problem(on: day)
        if node == .car {
            let hours = past.held[day.key]?.car ?? []
            return Content(glance: .car(wh: past.carWh(on: day), problem: problem),
                           chart: .day(NodeDay(day: day, samples: Self.car(hours), stepMs: 3_600_000, nowMs: nil, zone: zone)), foot: problem)
        }
        let held = past.held[day.key]
        let samples: [ChartSample]
        if held == nil {
            // On its way: the day's shape, fetching, never a value.
            samples = stride(from: day.startMs, to: day.endMs, by: 300_000).map { ChartSample(startMs: $0, value: nil, fetching: problem == nil) }
        } else {
            samples = past.samples(node, on: day).map { ChartSample(startMs: $0.startMs, value: $0.watts, fetching: $0.fetching) }
        }
        let peak = Self.peak(node, day: day, home: home, calendar: calendar)
        var glance = NodeHistoryGlance.day(node, energy: past.energy(node, on: day), problem: problem)
        if glance.note == nil { glance.note = peak?.note }
        // A day the box holds nothing for says so, never 0 kWh.
        if held != nil, !samples.contains(where: { $0.value != nil }) {
            glance = NodeHistoryGlance(reading: NodeHistoryGlance.none(node, saying: L("Nothing recorded")), slots: [], tags: [], note: nil)
        }
        return Content(glance: glance, chart: .day(NodeDay(day: day, samples: samples, stepMs: held?.frame.stepMs ?? 300_000, nowMs: nil, zone: zone, peak: peak?.mark)), foot: problem)
    }

    /// The grid's peak hour that day, from its month's peaks: a band on the
    /// chart and the words beside the figure.
    @MainActor
    static func peak(_ node: EnergyNode, day: PeriodDay, home: HomeModels, calendar: Calendar) -> (mark: NodeDay.Peak, note: String)? {
        guard node == .grid, let d = home.nodes.peaks.months[MonthKey.of(day.startMs, calendar: calendar).description]?.value.day(day.key),
              let kw = d.kw, let start = d.startMs, let end = d.endMs, let note = PeakRows.dayNote(d, calendar: calendar) else { return nil }
        return (NodeDay.Peak(startMs: start, endMs: end, label: (L("Peak") + " " + PeakRows.kwText(kw)).uppercased()), note)
    }

    /// The car's hours as the mean power over each.
    static func car(_ hours: [CarEnergyModel.Hour]) -> [ChartSample] {
        hours.map { ChartSample(startMs: $0.startMs, value: $0.wh * 3_600_000 / max(1, $0.lenMs)) }
    }
}

/// What the bars draw, as a value.
struct NodeBars: Equatable {
    var bars: [PeriodRow.Bar]
    var labels: [HistoryPeriod.AxisLabel]
    var today: Int?
    /// The last slot a finger reaches: the rest has not begun.
    var limit: Int
    /// A year's bars are months.
    var byMonth: Bool
    /// A tap on a bar opens it.
    var opens: Bool
    /// The bars are power, in W, as the peak view's: kW in the gutter.
    var power = false
    /// The peak view's basis, in W: a dashed line across the bars.
    var basis: Double?
    /// What a tap on a day's bar opens, for VoiceOver.
    var dayHint = "Opens this day."
}

/// What the day's line draws, as a value.
struct NodeDay: Equatable {
    var day: PeriodDay
    var samples: [ChartSample]
    var stepMs: Double
    /// Today's clock; nil for a day that is over.
    var nowMs: Double?
    var zone: TimeZone
    /// The grid's peak hour that day.
    var peak: Peak?

    struct Peak: Equatable {
        var startMs: Double
        var endMs: Double
        /// "PEAK 6.8 KW".
        var label: String
    }
}

/// "MARCH 2026" between the arrows that step it, as History's header.
struct NodeHistoryHeader: View {
    let title: String
    let span: HistorySpan
    let steps: MonthSteps
    let step: (Int) -> Void

    var body: some View {
        let words = PeriodHeader.words(span)
        // The period between its arrows, as History's header (HannesB's
        // design, Fredrik 5 Dec 2026).
        HStack(spacing: 0) {
            StepButton(symbol: "chevron.left", label: L(words.back), enabled: steps.back) { step(-1) }
                .accessibilityIdentifier("nodehistory.back")
            Spacer(minLength: 4)
            Kicker(title)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .contentTransition(.numericText())
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("nodehistory.title")
            Spacer(minLength: 4)
            StepButton(symbol: "chevron.right", label: L(words.on), enabled: steps.forward) { step(1) }
                .accessibilityIdentifier("nodehistory.forward")
        }
        .frame(minHeight: 36)
    }
}

/// "31 kWh", "Charged" in the node's colour, and the other way under it.
/// Under a finger on a bar it gives that day or that month, at once; on
/// lift it comes back with the spring. Every line is kept, so the chart
/// never moves.
struct NodeHistoryHero: View {
    let node: EnergyNode
    let glance: NodeHistoryGlance
    let scrub: ScrubModel
    @ScaledMetric(relativeTo: .largeTitle) private var figureSize: CGFloat = 40
    @ScaledMetric(relativeTo: .title2) private var unit: CGFloat = 17

    var body: some View {
        let r = scrub.index.flatMap { glance.slots.indices.contains($0) ? glance.slots[$0] : nil } ?? glance.reading
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(r.figure)
                    .font(Theme.figure(figureSize))
                    .tracking(-1)
                    .foregroundStyle(r.known ? Theme.ink : Theme.ink3)
                    .contentTransition(.numericText())
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                    .layoutPriority(1)
                Text(r.unit)
                    .font(.system(size: unit, weight: .medium))
                    .foregroundStyle(Theme.ink2)
                    .lineLimit(1)
            }
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(r.word)
                    .font(.headline)
                    .foregroundStyle(NodeChartLook.color(node))
                    .lineLimit(1)
                Spacer(minLength: 0)
                // What the period lacks, beside the word, as on History's rows.
                Text(scrub.isDown ? " " : glance.note ?? " ")
                    .font(.footnote)
                    .foregroundStyle(Theme.ink3)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            Text(r.other ?? " ")
                .font(.subheadline)
                .foregroundStyle(Theme.ink2)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .redacted(reason: r.known ? [] : .placeholder)
        .frame(maxWidth: .infinity, alignment: .leading)
        .transaction { $0.animation = scrub.isDown ? nil : Theme.spring }
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("nodehistory.hero")
    }
}

// MARK: - The bars

/// A bar per day, or per month of a year, in the node's colour, as
/// History's rows draw them, and the finger's overlay on the same frame. A
/// finger reads a bar; a tap opens it.
struct NodeBarsChart: View {
    let node: EnergyNode
    let bars: NodeBars
    let glance: NodeHistoryGlance
    let scrub: ScrubModel
    let open: ((Int) -> Void)?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.chartPage) private var page
    @ScaledMetric(relativeTo: .caption2) private var axis: CGFloat = 10
    @ScaledMetric(relativeTo: .caption) private var tag: CGFloat = 11

    var body: some View {
        let frame = NodeBarsDrawing.frame(axis: axis, tag: tag, bars: bars)
        let n = bars.bars.count
        ZStack {
            ChartSurface(drawing: NodeBarsDrawing(node: node, bars: bars, frame: frame, axis: axis, dark: scheme == .dark))
                .equatable()
            if n > 0 {
                ScrubOverlay(
                    track: ScrubTrack(grid: SlotGrid(firstMs: 0, stepMs: 1, count: n, fromMs: 0, toMs: Double(n)), domain: YDomain(lower: 0, upper: 1),
                                      values: Array(repeating: nil, count: n), tags: glance.tags, landmarks: bars.today.map { [$0] } ?? [], bars: true, limit: bars.limit),
                    frame: frame,
                    model: scrub,
                    tagSize: tag,
                    onTapSlot: open,
                    page: page?.scrub
                )
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L(bars.byMonth ? "By month" : "By day"))
        .accessibilityChildren {
            HStack(spacing: 0) {
                ForEach(0..<min(n, bars.limit + 1), id: \.self) { i in
                    let r = glance.slots.indices.contains(i) ? glance.slots[i] : glance.reading
                    Color.clear
                        .accessibilityElement()
                        .accessibilityLabel(glance.tags.indices.contains(i) ? glance.tags[i].capitalized : "")
                        .accessibilityValue([r.word + " " + r.figure + " " + r.unit, r.other].compactMap { $0 }.joined(separator: ", "))
                        .accessibilityHint(open == nil ? "" : L(bars.byMonth ? "Opens this month." : bars.dayHint))
                        .accessibilityAddTraits(open == nil ? [] : .isButton)
                        .accessibilityAction { open?(i) }
                }
            }
        }
        .accessibilityIdentifier("nodehistory.bars")
    }
}

/// The bars from zero, the battery's and the grid's other way under it,
/// the scale's top in the right gutter, and the days or months under the
/// plot. Never a glow: the record is never live.
struct NodeBarsDrawing: ChartDrawing {
    let node: EnergyNode
    let bars: NodeBars
    let frame: ChartFrame
    var axis: CGFloat = 10
    var dark = true

    static func frame(axis: CGFloat, tag: CGFloat, bars: NodeBars) -> ChartFrame {
        let scale = Scale(bars)
        return ChartFrame(top: tag * 1.35 + 8, bottom: 8 + axis * 1.35, trailing: ChartGutter.trailing([label(scale.upWh, bars), label(scale.downWh, bars)], size: axis))
    }

    /// The scale's figure: energy, or the peak view's power.
    static func label(_ v: Double, _ bars: NodeBars) -> String {
        bars.power ? PeakRows.kwText(v / 1000) : AppWords.energy(v)
    }

    /// One scale for both ways: the most a slot took in over the line, the
    /// most it gave out under it, so the height splits as the energy did
    /// and a grid that mostly bought leaves no empty half.
    struct Scale {
        var upWh: Double
        var downWh: Double

        init(_ bars: NodeBars) {
            let counted = bars.bars.filter { [.measured, .gaps, .soFar].contains($0.kind) }
            let up = max(counted.map(\.inWh).max() ?? 0, bars.basis ?? 0), down = counted.map(\.outWh).max() ?? 0
            // A quiet period keeps its scale at 1 kWh, as History's rows do.
            upWh = up + down < 1_000 ? max(up, 1_000 - down) : up
            downWh = down
        }

        var totalWh: Double { upWh + downWh }
    }

    func draw(in g: inout GraphicsContext, size: CGSize) {
        let plot = frame.plot(in: size)
        guard plot.width > 0, plot.height > 0 else { return }
        let scale = max(g.environment.displayScale, 1)
        let px = 1 / scale
        func snap(_ v: CGFloat) -> CGFloat { (v * scale).rounded() / scale }
        let twoWay = node == .battery || node == .grid
        let s = Scale(bars)
        let usable = plot.height - 3
        let base = 1.5 + usable * CGFloat(s.upWh / s.totalWh)

        // The scale's ends: a dotted rule and its energy in the gutter, for
        // each way with room for its words.
        var ends: [(CGFloat, String)] = [(1.5, Self.label(s.upWh, bars))]
        if twoWay, s.downWh > 0, plot.height - base > axis * 2 { ends.append((plot.height - 1.5, Self.label(s.downWh, bars))) }
        for (y, text) in ends {
            var rule = Path()
            rule.move(to: CGPoint(x: plot.minX, y: plot.minY + snap(y) + px / 2))
            rule.addLine(to: CGPoint(x: plot.maxX, y: plot.minY + snap(y) + px / 2))
            g.stroke(rule, with: .color(Theme.ink.opacity(0.25)), style: StrokeStyle(lineWidth: px, lineCap: .butt, dash: [1, 3]))
            g.draw(g.resolve(ChartText.label(text, size: axis)), at: CGPoint(x: plot.maxX + 4, y: plot.minY + y), anchor: .leading)
        }
        var zero = Path()
        zero.move(to: CGPoint(x: plot.minX, y: plot.minY + snap(base) + px / 2))
        zero.addLine(to: CGPoint(x: plot.maxX, y: plot.minY + snap(base) + px / 2))
        g.stroke(zero, with: .color(Theme.ink.opacity(0.35)), lineWidth: px)

        var p = g
        p.translateBy(x: plot.minX, y: plot.minY)
        DayBars.draw(bars.bars, top: s.totalWh, in: &p, size: plot.size, base: base, twoWay: twoWay, look: NodeChartLook.look(node), dark: dark, widest: 30, reach: usable)
        // The basis the grid company charges on, dashed across the bars.
        if let basis = bars.basis, basis > 0 {
            let y = base - usable * CGFloat(min(1, basis / s.totalWh))
            var line = Path()
            line.move(to: CGPoint(x: 0, y: y))
            line.addLine(to: CGPoint(x: plot.width, y: y))
            p.stroke(line, with: .color(Theme.grid.opacity(0.8)), style: StrokeStyle(lineWidth: 1.5, lineCap: .round, dash: [3, 3]))
        }

        // Today first, then each label that has room.
        let slot = plot.width / CGFloat(max(1, bars.bars.count))
        var taken: [ClosedRange<CGFloat>] = []
        for label in bars.labels.sorted(by: { a, _ in a.index == bars.today }) {
            let first = label.index == bars.today
            let text = g.resolve(ChartText.label(label.text, size: axis, weight: first ? .semibold : .regular, color: first ? Theme.ink2 : Theme.ink3))
            let w = text.measure(in: size).width
            let x = plot.minX + (CGFloat(label.index) + 0.5) * slot
            let left = min(max(plot.minX, x - w / 2), max(plot.minX, plot.maxX - w))
            let span = (left - 4)...(left + w + 4)
            guard !taken.contains(where: { $0.overlaps(span) }) else { continue }
            taken.append(span)
            g.draw(text, at: CGPoint(x: left, y: size.height), anchor: .bottomLeading)
        }
    }
}

// MARK: - The day

/// A day's line, midnight to midnight, in the node timeline's material
/// (`TraceInk` through `TimelineDrawing`), and the finger's overlay that
/// reads each slot. A day that is over has no now.
private struct NodeDayChart: View {
    let node: EnergyNode
    let day: NodeDay
    let glance: NodeHistoryGlance
    let scrub: ScrubModel
    @Environment(\.chartPage) private var page
    @State private var size = CGSize.zero
    @ScaledMetric(relativeTo: .caption2) private var axis: CGFloat = 10
    @ScaledMetric(relativeTo: .caption) private var tag: CGFloat = 11

    private func frame(_ domain: YDomain?) -> ChartFrame {
        ChartFrame(top: tag * 1.35 + 8, bottom: axis * 1.4 + 4, trailing: ChartAxes.gutter(domain, axis: axis))
    }

    private func picture(size: CGSize) -> HistoryPicture {
        let words = ReadoutWords(value: { AppWords.power(abs($0)) }, range: { "\(AppWords.power(abs($0)))–\(AppWords.power(abs($1)))" }, none: L("no data"))
        return HistoryPicture.build([(node.rawValue, day.samples)], fromMs: day.day.startMs, toMs: day.day.endMs, nowMs: day.nowMs, size: size,
                                    floor: node.scaleFloorW(), clock: .of(day.zone), everyHours: 6, sampleSteps: [node.rawValue: day.stepMs], words: words)
    }

    var body: some View {
        let first = picture(size: frame(nil).plot(in: size).size)
        let frame = frame(first.domain)
        let picture = frame == self.frame(nil) ? first : picture(size: frame.plot(in: size).size)
        let look = NodeChartLook.look(node)
        let layer = picture.layers.first
        let buckets = layer?.series.buckets ?? []
        let readouts = layer?.series.readouts
        let tags = readouts.map { r in zip(r.when, r.what).map { "\($0)  \($1)" } } ?? []
        ZStack {
            // The grid's peak hour, behind the line: a faint band in the
            // grid's colour and its figure at the top.
            if let peak = day.peak {
                Canvas { g, size in
                    let plot = frame.plot(in: size)
                    let x0 = plot.minX + picture.grid.x(atMs: peak.startMs, width: plot.width)
                    let x1 = plot.minX + picture.grid.x(atMs: peak.endMs, width: plot.width)
                    g.fill(Path(CGRect(x: x0, y: plot.minY, width: max(1, x1 - x0), height: plot.height)), with: .color(Theme.grid.opacity(0.16)))
                    let text = g.resolve(Text(verbatim: peak.label).font(.system(size: axis, weight: .semibold, design: .monospaced)).foregroundStyle(Theme.grid))
                    let w = text.measure(in: size).width
                    g.draw(text, at: CGPoint(x: min(max(plot.minX, (x0 + x1) / 2 - w / 2), plot.maxX - w), y: plot.minY + 2), anchor: .topLeading)
                }
                .allowsHitTesting(false)
                .accessibilityHidden(true)
            }
            ChartSurface(drawing: TimelineDrawing(history: picture, traces: [:], looks: [node.rawValue: look], frame: frame, liveKeys: [], nowMs: day.nowMs,
                                                  axis: axis, words: ChartLabels(fetching: L("Waiting for history"), now: L("NOW"))))
                .equatable()
            if !buckets.isEmpty {
                ScrubOverlay(
                    track: ScrubTrack(grid: picture.grid, domain: picture.domain, values: buckets.map(\.mean), atMs: buckets.map(\.atMs), tags: tags,
                                      landmarks: readouts?.landmarks ?? [], color: look.up, downColor: look.down, limit: picture.limit),
                    frame: frame,
                    model: scrub,
                    tagSize: tag,
                    page: page?.scrub
                )
            }
        }
        .onGeometryChange(for: CGSize.self) { $0.size } action: { size = $0 }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L("Through the day"))
        .accessibilityValue([glance.reading.word + " " + glance.reading.figure + " " + glance.reading.unit, glance.reading.other, glance.note].compactMap { $0 }.joined(separator: ", "))
        .accessibilityIdentifier("nodehistory.day")
    }
}
