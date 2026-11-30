import FTWKit
import SwiftUI

/// History, the third tab: what the home did, as the box recorded it. A
/// header picks a day, seven days, a calendar month (HannesB, 21 Nov 2026;
/// Fredrik chose these three first) or a calendar year (Fredrik, 29 Nov
/// 2026), each the newest first and stepped back with the header's arrows
/// (HannesB, 29 Nov 2026). What it saved first, as the savings view's hero,
/// with the period before it beside; then a row per node with the period's
/// energy in its own words, each a door into that node over the same days
/// (today into its live view), and under the grid the hour it drew most. A day draws its line from the box's
/// tiles; Week and Month a bar per day from the box's daily ledger, Year a
/// bar per month. Never live, and dated only once the figures are old.
/// Every span keeps one height, so nothing moves under the finger when a
/// span or a step changes what is told. Nothing here asks the box on a
/// timer.
struct HistoryTabView: View {
    let home: HomeModels
    let zoom: Namespace.ID
    @State private var visible = false
    @State private var carAsked = false
    @State private var monthAsked = false
    @State private var restored = false

    private var hasCharger: Bool { !home.loadpoints.points.isEmpty }

    static let key = "ftw.history.span"

    /// The last choice on this phone; debug builds take `-FTWHistorySpan
    /// month` and `-FTWHistoryMonthsBack 1`, for screenshots.
    static var remembered: HistorySpan {
        #if DEBUG
        if let asked = UserDefaults.standard.string(forKey: "FTWHistorySpan").flatMap(HistorySpan.init(rawValue:)) { return asked }
        #endif
        return UserDefaults.standard.string(forKey: key).flatMap(HistorySpan.init(rawValue:)) ?? .today
    }

    var body: some View {
        let periods = home.nodes.periods
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                SpanPicker(periods: periods)
                    .padding(.bottom, 20)
                HistorySavings(home: home, zoom: zoom)
                    .padding(.bottom, 20)
                PeriodHeader(periods: periods, nowMs: home.site.minuteMs)
                if periods.span == .today, periods.dayBack > 0 {
                    PastDayRows(home: home, zoom: zoom)
                    Foot(text: home.nodes.pastDay.problem)
                        .padding(.top, 10)
                } else if periods.span == .today {
                    DayRows(home: home, zoom: zoom)
                    DayFoot(history: home.nodes.history, minuteMs: home.site.minuteMs)
                        .padding(.top, 10)
                } else {
                    PeriodRowsView(home: home, zoom: zoom)
                    PeriodFoot(periods: periods, minuteMs: home.site.minuteMs)
                        .padding(.top, 10)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .frame(maxWidth: 640, alignment: .topLeading)
            .frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Theme.ground)
        .onAppear {
            if !restored {
                restored = true
                periods.span = Self.remembered
                #if DEBUG
                for _ in 0..<max(0, UserDefaults.standard.integer(forKey: "FTWHistoryMonthsBack")) { periods.step(-1) }
                #endif
            }
            home.nodes.history.activate()
            home.savings.activate()
            // The savings' currency.
            home.prices.activate()
            periods.activate()
            home.nodes.pastDay.activate()
            home.nodes.peaks.activate()
            visible = true
            LaunchClock.mark("first content")
        }
        .onDisappear {
            home.nodes.history.deactivate()
            home.savings.deactivate()
            home.prices.deactivate()
            periods.deactivate()
            home.nodes.pastDay.deactivate()
            home.nodes.peaks.deactivate()
            visible = false
        }
        .onChange(of: periods.span) { _, now in UserDefaults.standard.set(now.rawValue, forKey: Self.key) }
        // The car's ledger, once the box has said the home has a charger:
        // the chargers can arrive after the tab appears.
        .onChange(of: visible && hasCharger, initial: true) { _, want in
            periods.withCar = hasCharger
            home.nodes.pastDay.withCar = hasCharger
            guard want != carAsked else { return }
            carAsked = want
            if want { home.nodes.carEnergy.activate() } else { home.nodes.carEnergy.deactivate() }
        }
        // The month so far's savings, while Month shows this month.
        .onChange(of: visible && periods.span == .month, initial: true) { _, want in
            guard want != monthAsked else { return }
            monthAsked = want
            if want { home.savings.activate(month: true) } else { home.savings.deactivate(month: true) }
        }
        // The savings the period is held against, and a day, a week, a
        // month or a year by name.
        .onChange(of: Self.need(periods, nowMs: home.site.minuteMs), initial: true) { _, need in home.savings.history = need }
        // A day before today, read from the box.
        .onChange(of: Self.pastDay(periods, nowMs: home.site.minuteMs), initial: true) { _, day in home.nodes.pastDay.day = day }
    }

    static func need(_ periods: PeriodEnergyModel, nowMs: Double) -> SavingsModel.HistoryNeed? {
        let calendar = periods.calendar
        switch periods.span {
        case .today:
            guard let day = pastDay(periods, nowMs: nowMs) else { return nil }
            let m = MonthKey.of(day.startMs, calendar: calendar)
            return .months(m, m)
        case .week:
            guard periods.weekBack > 0, let p = periods.period(nowMs: nowMs), let first = p.days.first, let last = p.days.last else { return .week }
            // The seven days before it too, to hold the week against.
            return .months(MonthKey.of(first.startMs - 7 * 86_400_000, calendar: calendar), MonthKey.of(last.startMs, calendar: calendar))
        case .month: return .month(periods.shownMonth)
        case .year: return .year(periods.shownYear)
        }
    }

    /// The day Day shows when it is not today.
    static func pastDay(_ periods: PeriodEnergyModel, nowMs: Double) -> PeriodDay? {
        periods.span == .today && periods.dayBack > 0 ? periods.day(nowMs: nowMs) : nil
    }
}

/// Day · Week · Month · Year, in the thumb's reach over everything it
/// changes.
private struct SpanPicker: View {
    let periods: PeriodEnergyModel

    var body: some View {
        Picker(L("Period"), selection: Binding(get: { periods.span }, set: { periods.span = $0 }).animation(.easeInOut(duration: 0.2))) {
            ForEach(HistorySpan.allCases, id: \.self) { Text($0.label).tag($0) }
        }
        .pickerStyle(.segmented)
        .accessibilityIdentifier("history.span")
    }
}

/// Over the rows: what they tell, "TODAY", "TUE 25 NOV", "15–21 NOV · SO
/// FAR" or "OCTOBER", with the arrows that step it, as a calendar's header
/// does: back no further than the box serves, on no further than today.
/// One height for every span, so the rows never move when the span does.
struct PeriodHeader: View {
    let periods: PeriodEnergyModel
    let nowMs: Double

    var body: some View {
        let title = periods.span == .today
            ? PeriodEnergyModel.dayTitle(back: periods.dayBack, nowMs: nowMs, calendar: periods.calendar)
            : periods.period(nowMs: nowMs)?.title(nowMs: nowMs, calendar: periods.calendar) ?? ""
        let steps = periods.steps
        let words = Self.words(periods.span)
        HStack(spacing: 0) {
            Kicker(title)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .contentTransition(.numericText())
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 8)
            StepButton(symbol: "chevron.left", label: L(words.back), enabled: steps.back) { periods.step(-1) }
                .accessibilityIdentifier("history.\(words.id).back")
            StepButton(symbol: "chevron.right", label: L(words.on), enabled: steps.forward) { periods.step(1) }
                .accessibilityIdentifier("history.\(words.id).forward")
        }
        .frame(minHeight: 36)
    }

    static func words(_ span: HistorySpan) -> (back: String, on: String, id: String) {
        switch span {
        case .today: return ("Previous day", "Next day", "day")
        case .week: return ("Previous week", "Next week", "week")
        case .month: return ("Previous month", "Next month", "month")
        case .year: return ("Previous year", "Next year", "year")
        }
    }
}

struct StepButton: View {
    let symbol: String
    let label: String
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.body.weight(.semibold))
                .foregroundStyle(enabled ? Theme.ink : Theme.ink3.opacity(0.5))
                .frame(width: 44, height: 36)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityLabel(label)
    }
}

/// "18,40 kr", "Saved yesterday", into the savings view. A day's saving
/// is said once the day is over, so today says yesterday's; a day before
/// today its own. Week says the seven days shown and Month the month, as
/// the savings view does.
private struct HistorySavings: View {
    let home: HomeModels
    let zoom: Namespace.ID
    @ScaledMetric(relativeTo: .largeTitle) private var figureSize: CGFloat = 44
    @ScaledMetric(relativeTo: .title2) private var unitSize: CGFloat = 20

    var body: some View {
        let periods = home.nodes.periods
        let savings = home.savings
        let now = home.site.minuteMs
        let pastWeek = periods.span == .week && periods.weekBack > 0 ? periods.period(nowMs: now) : nil
        let glance = SavingsGlance.history(periods.span, month: periods.shownMonth, current: periods.currentMonth, year: periods.shownYear,
                                           day: HistoryTabView.pastDay(periods, nowMs: now), pastWeek: pastWeek, week: savings.week, monthSoFar: savings.month, months: savings.months, fortnight: savings.fortnight,
                                           monthsUnread: savings.monthsUnread, problem: savings.problem, nowMs: home.site.minuteMs, currency: home.prices.currency)
        let r = glance.reading
        NavigationLink(value: HomeRoute.savings) {
            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        // The figure rolls to the next period's, digit by digit.
                        Text(r.figure)
                            .font(Theme.figure(figureSize))
                            .tracking(-1)
                            .foregroundStyle(r.known ? Theme.ink : Theme.ink3)
                            .contentTransition(.numericText(value: Self.value(r.figure)))
                            .lineLimit(1)
                            .minimumScaleFactor(0.5)
                        Text(r.unit)
                            .font(.system(size: unitSize, weight: .medium))
                            .foregroundStyle(Theme.ink2)
                            .lineLimit(1)
                    }
                    Text(r.word)
                        .font(.headline)
                        .foregroundStyle(Theme.ink2)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                    // Against the period before; kept as a line, so the
                    // rows never move when a span has none.
                    Text(glance.compare ?? " ")
                        .font(Theme.mono())
                        .tracking(0.5)
                        .foregroundStyle(Theme.ink2)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                        .padding(.top, 2)
                    // `AS OF 14:32`, or saved on this phone, once the
                    // figure is old; kept as a line when it is not.
                    Text(glance.footer.isEmpty ? " " : glance.footer)
                        .font(Theme.mono())
                        .tracking(0.5)
                        .foregroundStyle(Theme.ink3)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                        .padding(.top, 2)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Theme.ink3)
            }
            .redacted(reason: glance.placeholder ? .placeholder : [])
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .matchedTransitionSource(id: HomeRoute.savings, in: zoom)
        .animation(Theme.spring, value: r)
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .modifier(NotReadYet(placeholder: glance.placeholder, label: L("Savings")))
        .accessibilityHint(L("Opens what your home saved."))
        .accessibilityIdentifier("history.savings")
    }

    /// The figure as a number, so the digits roll the right way.
    static func value(_ figure: String) -> Double {
        Double(figure.replacingOccurrences(of: ",", with: ".").filter { $0.isNumber || $0 == "." }) ?? 0
    }
}

/// One element for VoiceOver: what it says, or while it holds only the
/// shape of what will come, its name and that it is not read yet.
private struct NotReadYet: ViewModifier {
    let placeholder: Bool
    let label: String

    func body(content: Content) -> some View {
        if placeholder {
            content
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(label)
                .accessibilityValue(L("Not read yet"))
        } else {
            content.accessibilityElement(children: .combine)
        }
    }
}

/// A row per node of the home, in the order a day is told: what the sun
/// made, what the home used, what the battery stored and gave, what the
/// grid sold and bought, what the car took. This view reads the stream
/// only for which nodes the home has; the rows below it redraw when the
/// tiles, the car's ledger or the minute move, never on a reading.
private struct DayRows: View {
    let home: HomeModels
    let zoom: Namespace.ID

    static let order: [EnergyNode] = [.solar, .home, .battery, .grid, .car]

    var body: some View {
        let site = home.site
        let nodes = NowFlow.nodes(fields: site.session.fields, hasCar: !home.loadpoints.points.isEmpty, known: site.kept?.nodes ?? [])
        if home.nodes.history.available {
            DayList(nodes: Self.order.filter { nodes.contains($0) }, home: home, zoom: zoom)
                .equatable()
        } else {
            Hint(L("Your box keeps no history."))
                .padding(.vertical, 12)
        }
    }
}

private struct DayList: View, Equatable {
    let nodes: [EnergyNode]
    let home: HomeModels
    let zoom: Namespace.ID

    nonisolated static func == (a: Self, b: Self) -> Bool { a.nodes == b.nodes }

    var body: some View {
        let history = home.nodes.history
        let midnight = history.midnightMs
        let now = home.site.minuteMs
        VStack(spacing: 0) {
            ForEach(Array(nodes.enumerated()), id: \.element) { i, node in
                if i > 0 { Divider().overlay(Theme.line).padding(.leading, DayRow.indent) }
                NavigationLink(value: HomeRoute.day(node)) {
                    DayRow(day: Self.day(node, history: history, car: home.nodes.carEnergy, midnight: midnight, nowMs: now))
                        .equatable()
                }
                .buttonStyle(.plain)
                .matchedTransitionSource(id: HomeRoute.day(node), in: zoom)
                .accessibilityIdentifier("history.node.\(node.rawValue)")
                if node == .grid { PeakLink(home: home, zoom: zoom) }
            }
            DayAxis()
                .padding(.leading, DayRow.indent)
        }
    }

    /// One row's values, made once per change of tiles or minute. A row
    /// is known once something since midnight is: until then it holds its
    /// shape, redacted, and a tile on its way never counts as missing, so a
    /// day the phone has not been told yet never reads as zero.
    @MainActor
    static func day(_ node: EnergyNode, history: HistoryModel, car: CarEnergyModel, midnight: Double, nowMs: Double) -> DayRow.Day {
        let elapsed = min(1, max(0, (nowMs - midnight) / 86_400_000))
        if node == .car {
            guard car.loaded else {
                return car.problem.map { DayRow.Day(node: node, line: $0, note: nil, known: true, spark: .none, elapsed: elapsed) } ?? .waiting(node)
            }
            let hours = car.hours.filter { $0.startMs + $0.lenMs > midnight }
            let bars = hours.map { DayRow.Bar(at: ($0.startMs - midnight) / 86_400_000, width: $0.lenMs / 86_400_000, wh: $0.wh) }
            return DayRow.Day(node: node, line: DayWords.car(wh: car.wh(sinceMs: midnight)), note: nil, known: true, spark: .bars(bars), elapsed: elapsed)
        }
        // Nothing told since midnight: the box has not been asked, or its
        // answer is on its way.
        guard let e = history.today(node) else {
            return history.problem.map { DayRow.Day(node: node, line: $0, note: nil, known: true, spark: .none, elapsed: elapsed) } ?? .waiting(node)
        }
        let samples = history.samples(node, fromMs: midnight)
        let line = samples.map { s in s.watts.map { DayRow.Point(at: (s.startMs - midnight) / 86_400_000, w: $0) } }
        return DayRow.Day(node: node, line: DayWords.line(node, e), note: DayWords.missing(e), known: true, spark: .line(line), elapsed: elapsed)
    }
}

/// One node's day: its name in its colour, what it did in words, and the
/// day so far drawn small on the right, midnight to midnight, so the line
/// ends where the day has got to.
private struct DayRow: View, Equatable {
    struct Point: Equatable { var at: Double; var w: Double }
    struct Bar: Equatable { var at: Double; var width: Double; var wh: Double }
    enum Spark: Equatable {
        case none
        /// Five-minute means; nil is a hole the box has no record for.
        case line([Point?])
        /// The car's hours from the box's energy ledger.
        case bars([Bar])
        /// A bar per day of a week or a month, from the box's daily
        /// ledger, on a scale of `topWh`.
        case days([PeriodRow.Bar], topWh: Double)
    }

    struct Day: Equatable {
        var node: EnergyNode
        var line: String
        var note: String?
        /// The box said; false holds the row's shape before it does.
        var known: Bool
        var spark: Spark
        /// How far the day has got, 0 to 1.
        var elapsed: Double
        /// What the row opens: the node over today, a day before it, the
        /// week, the month or the year shown.
        var opens = HistorySpan.today
        var past = false

        static func waiting(_ node: EnergyNode) -> Day {
            Day(node: node, line: DayWords.shape(node), note: nil, known: false, spark: .none, elapsed: 0)
        }
    }

    let day: Day
    @Environment(\.dynamicTypeSize) private var typeSize

    nonisolated static func == (a: Self, b: Self) -> Bool { a.day == b.day }

    /// From the row's edge to its words and its strip, so every strip
    /// starts at the same x and the five read as one day.
    static let indent: CGFloat = 40

    static func hint(_ day: Day) -> String {
        switch day.opens {
        case .today: return day.past ? L("Opens this day's chart.") : L("Opens today's chart.")
        case .week: return L("Opens this week's chart.")
        case .month: return L("Opens this month's chart.")
        case .year: return L("Opens this year's chart.")
        }
    }

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: NodeLook.symbol(day.node))
                .font(.title3)
                .foregroundStyle(NodeChartLook.color(day.node))
                // A mark in a fixed gutter: it keeps the strips' common x
                // at every text size.
                .dynamicTypeSize(...DynamicTypeSize.large)
                .frame(width: Self.indent - 12, height: 24)
            VStack(alignment: .leading, spacing: 4) {
                // What is missing sits beside the name, so a row keeps one
                // height whether or not the period lacks days (HannesB,
                // 29 Nov 2026: the rows jumped on a month with no record).
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(day.node.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.ink)
                        .layoutPriority(1)
                    Spacer(minLength: 0)
                    if let note = day.note {
                        Text(note)
                            .font(.footnote)
                            .foregroundStyle(Theme.ink3)
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                    }
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Theme.ink3)
                }
                Text(day.line)
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink2)
                    .monospacedDigit()
                    .lineLimit(typeSize.isAccessibilitySize ? 3 : 1)
                    .minimumScaleFactor(0.8)
                    .redacted(reason: day.known ? [] : .placeholder)
                    .contentTransition(.numericText())
                DaySpark(node: day.node, spark: day.spark, elapsed: day.elapsed)
                    .frame(height: 30)
                    .padding(.top, 4)
                    .accessibilityHidden(true)
            }
        }
        .padding(.vertical, 12)
        .contentShape(Rectangle())
        .animation(Theme.spring, value: day.line)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(day.node.title)
        // The redacted shape is not a value.
        .accessibilityValue(day.known ? [day.line, day.note].compactMap { $0 }.joined(separator: ", ") : L("Not read yet"))
        .accessibilityHint(Self.hint(day))
        .accessibilityAddTraits(.isButton)
    }
}

/// The day so far, small: a hairline from midnight to midnight, and the
/// node's power on it in its colour, the battery's giving and the grid's
/// selling under the line. No glow: history is never live.
private struct DaySpark: View {
    let node: EnergyNode
    let spark: DayRow.Spark
    let elapsed: Double
    @Environment(\.colorScheme) private var scheme

    /// Nodes whose power runs both ways draw from a middle line.
    private var twoWay: Bool { node == .battery || node == .grid }

    var body: some View {
        Canvas { g, size in
            let base = twoWay ? size.height / 2 : size.height - 1
            var axis = Path()
            axis.move(to: CGPoint(x: 0, y: base))
            axis.addLine(to: CGPoint(x: size.width, y: base))
            g.stroke(axis, with: .color(Theme.ink.opacity(scheme == .dark ? 0.16 : 0.12)), lineWidth: 1)
            if case .days = spark {} else {
                for quarter in 1...3 {
                    let x = size.width * CGFloat(quarter) / 4
                    var hour = Path()
                    hour.move(to: CGPoint(x: x, y: 0))
                    hour.addLine(to: CGPoint(x: x, y: size.height))
                    g.stroke(hour, with: .color(Theme.ink.opacity(scheme == .dark ? 0.08 : 0.06)), style: StrokeStyle(lineWidth: 1, dash: [1, 3]))
                }
            }
            let look = NodeChartLook.look(node)
            switch spark {
            case .none:
                break
            case .days(let days, let top):
                DayBars.draw(days, top: top, in: &g, size: size, base: base, twoWay: twoWay, look: look, dark: scheme == .dark)
            case .bars(let bars):
                let top = max(1_000, bars.map(\.wh).max() ?? 0)
                for b in bars where b.wh > 0 {
                    let h = max(1.5, (size.height - 2) * b.wh / top)
                    let rect = CGRect(x: b.at * size.width + 0.5, y: base - h, width: max(1, b.width * size.width - 1), height: h)
                    g.fill(Path(roundedRect: rect, cornerRadius: 1), with: .color(look.up.opacity(0.85)))
                }
            case .line(let points):
                let top = max(200, points.compactMap { $0.map { abs($0.w) } }.max() ?? 0)
                let reach = twoWay ? size.height / 2 - 1 : size.height - 2
                func y(_ w: Double) -> CGFloat { base - CGFloat(w / top) * reach }
                var line = Path(), body = Path()
                var open = false, firstX: CGFloat = 0, lastX: CGFloat = 0
                func close() {
                    guard open else { return }
                    body.addLine(to: CGPoint(x: lastX, y: base))
                    body.addLine(to: CGPoint(x: firstX, y: base))
                    body.closeSubpath()
                    open = false
                }
                for p in points {
                    guard let p else { close(); continue }
                    let pt = CGPoint(x: p.at * size.width, y: y(p.w))
                    if open {
                        line.addLine(to: pt); body.addLine(to: pt)
                    } else {
                        line.move(to: pt)
                        body.move(to: CGPoint(x: pt.x, y: base)); body.addLine(to: pt)
                        firstX = pt.x; open = true
                    }
                    lastX = pt.x
                }
                close()
                let above = Path(CGRect(x: 0, y: 0, width: size.width, height: base))
                let below = Path(CGRect(x: 0, y: base, width: size.width, height: size.height - base))
                for (side, color, strength) in [(above, look.up, 1.0), (below, look.down, DayBars.underStrength)] {
                    var s = g
                    s.clip(to: side)
                    s.fill(body, with: .color(color.opacity((scheme == .dark ? 0.22 : 0.14) * strength)))
                    s.stroke(line, with: .color(color.opacity(strength)), style: StrokeStyle(lineWidth: 1.5, lineCap: .round, lineJoin: .round))
                }
            }
            // Where the day has got to.
            if elapsed > 0, elapsed < 1 {
                let x = elapsed * size.width
                var tick = Path()
                tick.move(to: CGPoint(x: x, y: base - 3))
                tick.addLine(to: CGPoint(x: x, y: base + 3))
                g.stroke(tick, with: .color(Theme.ink3), lineWidth: 1)
            }
        }
    }
}

/// A bar per day or month, as History's rows and a node's own History
/// draw it.
enum DayBars {
    /// The way under the line, the battery's discharging and the grid's
    /// selling, in its node's colour at half strength, so the two ways read
    /// apart at a glance (Discord, 29 Nov 2026; Fredrik chose this over the
    /// battery's gold, which on a chart reads as the sun).
    static let underStrength = 0.5

    /// A bar per day, in the three tenses' grammar: a day that is over is
    /// the box's measure, solid; one it recorded in part is fainter; today
    /// is hatched, energy on its way to a whole day; a day the box has no
    /// record of is a dotted baseline; a day still to come is empty. The
    /// battery's charging and the grid's buying stand over the line, their
    /// other way hangs under it at `underStrength`. Never a glow: a day is
    /// never live.
    /// `reach` is the height `top` stands at, both ways; by default half
    /// the height for a node that runs both ways, all of it for one that
    /// runs one way.
    static func draw(_ days: [PeriodRow.Bar], top: Double, in g: inout GraphicsContext, size: CGSize, base: CGFloat, twoWay: Bool, look: TraceLook, dark: Bool,
                     widest: CGFloat = 22, reach given: CGFloat? = nil) {
        guard !days.isEmpty else { return }
        let slot = size.width / CGFloat(days.count)
        let gap: CGFloat = slot > 8 ? 2 : 1
        // A week's few days stand apart as bars; a month's sit close.
        let w = max(1, slot > 12 ? min(widest, slot * 0.6) : slot - gap)
        let reach = given ?? (twoWay ? size.height / 2 - 1.5 : size.height - 2)
        for (i, d) in days.enumerated() {
            let x = CGFloat(i) * slot + (slot - w) / 2
            switch d.kind {
            case .ahead:
                continue
            case .unrecorded:
                var dots = Path()
                dots.move(to: CGPoint(x: x, y: base))
                dots.addLine(to: CGPoint(x: x + w, y: base))
                g.stroke(dots, with: .color(Theme.ink3), style: StrokeStyle(lineWidth: 1.5, lineCap: .round, dash: [0.5, 3]))
            case .waiting:
                g.fill(Path(CGRect(x: x, y: 0, width: w, height: size.height)), with: .color(Theme.ink.opacity(dark ? 0.035 : 0.025)))
            case .measured, .gaps, .soFar:
                for (wh, up) in [(d.inWh, true), (d.outWh, false)] where wh > 0 {
                    let h = max(1.5, reach * CGFloat(min(1, wh / top)))
                    // The two ways part at the line, so one never reads as the other.
                    let rect = CGRect(x: x, y: up ? base - h - 0.5 : base + 0.5, width: w, height: h)
                    let color = (up ? look.up : look.down).opacity(up ? 1 : underStrength)
                    let bar = Path(roundedRect: rect, cornerRadius: min(1.5, w / 3))
                    switch d.kind {
                    case .soFar:
                        g.fill(bar, with: .color(color.opacity(dark ? 0.22 : 0.16)))
                        var hatch = Path()
                        var t = -rect.height
                        while t < rect.width {
                            hatch.move(to: CGPoint(x: rect.minX + t, y: rect.maxY))
                            hatch.addLine(to: CGPoint(x: rect.minX + t + rect.height, y: rect.minY))
                            t += 3.5
                        }
                        var clipped = g
                        clipped.clip(to: bar)
                        clipped.stroke(hatch, with: .color(color.opacity(0.9)), lineWidth: 1)
                    case .gaps:
                        g.fill(bar, with: .color(color.opacity(0.4)))
                    default:
                        g.fill(bar, with: .color(color.opacity(0.85)))
                    }
                }
            }
        }
    }
}

/// Day on a day before today: the same rows as today's from the box's
/// tiles for that day, drawn midnight to midnight with no mark for now,
/// and the grid's highest hour that day. Each row opens its node over that
/// day.
private struct PastDayRows: View {
    let home: HomeModels
    let zoom: Namespace.ID

    var body: some View {
        let site = home.site
        let nodes = NowFlow.nodes(fields: site.session.fields, hasCar: !home.loadpoints.points.isEmpty, known: site.kept?.nodes ?? [])
        let past = home.nodes.pastDay
        VStack(spacing: 0) {
            ForEach(Array(DayRows.order.filter { nodes.contains($0) }.enumerated()), id: \.element) { i, node in
                if i > 0 { Divider().overlay(Theme.line).padding(.leading, DayRow.indent) }
                // Into the node over this day, not today (Fredrik, 30 Nov 2026).
                let route = past.day.map { HomeRoute.history(node, .day($0.key)) } ?? .day(node)
                NavigationLink(value: route) {
                    DayRow(day: Self.day(node, past: past))
                        .equatable()
                }
                .buttonStyle(.plain)
                .matchedTransitionSource(id: route, in: zoom)
                .accessibilityIdentifier("history.node.\(node.rawValue)")
                if node == .grid { PeakLink(home: home, zoom: zoom) }
            }
            DayAxis()
                .padding(.leading, DayRow.indent)
        }
    }

    /// One row's values. Until the box has answered for the day the row
    /// holds its shape; a node the box recorded nothing for says so.
    @MainActor
    static func day(_ node: EnergyNode, past: PastDayModel) -> DayRow.Day {
        guard let d = past.day else { return .waiting(node) }
        func told(_ line: String, _ note: String?, _ spark: DayRow.Spark) -> DayRow.Day {
            DayRow.Day(node: node, line: line, note: note, known: true, spark: spark, elapsed: 1, past: true)
        }
        let unknown = past.problem.map { told($0, nil, .none) } ?? .waiting(node)
        if node == .car {
            guard let hours = past.shown?.car, let wh = past.carWh() else { return unknown }
            let bars = hours.filter { $0.startMs + $0.lenMs > d.startMs && $0.startMs < d.endMs }
                .map { DayRow.Bar(at: ($0.startMs - d.startMs) / d.lengthMs, width: $0.lenMs / d.lengthMs, wh: $0.wh) }
            return told(DayWords.car(wh: wh), nil, .bars(bars))
        }
        guard let e = past.energy(node) else { return unknown }
        let samples = past.samples(node)
        guard samples.contains(where: { $0.watts != nil }) else { return told(L("Nothing recorded"), nil, .none) }
        let line = samples.map { s in s.watts.map { DayRow.Point(at: (s.startMs - d.startMs) / d.lengthMs, w: $0) } }
        return told(DayWords.line(node, e), DayWords.missing(e), .line(line))
    }
}

/// A mono line under the rows, or a blank one kept so the page never moves.
private struct Foot: View {
    let text: String?

    var body: some View {
        Text(text ?? " ")
            .font(Theme.mono())
            .tracking(0.5)
            .foregroundStyle(Theme.ink3)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }
}

/// Week's and Month's rows: one per node, in Today's order, from the box's
/// daily ledger. Reads the model and the minute; each row is a value.
private struct PeriodRowsView: View {
    let home: HomeModels
    let zoom: Namespace.ID

    var body: some View {
        let site = home.site
        let nodes = NowFlow.nodes(fields: site.session.fields, hasCar: !home.loadpoints.points.isEmpty, known: site.kept?.nodes ?? [])
        PeriodList(nodes: DayRows.order.filter { nodes.contains($0) }, home: home, zoom: zoom)
            .equatable()
    }
}

private struct PeriodList: View, Equatable {
    let nodes: [EnergyNode]
    let home: HomeModels
    let zoom: Namespace.ID

    nonisolated static func == (a: Self, b: Self) -> Bool { a.nodes == b.nodes }

    var body: some View {
        let periods = home.nodes.periods
        let now = home.site.minuteMs
        if let period = periods.period(nowMs: now) {
            VStack(spacing: 0) {
                let focus = periods.focus(nowMs: now)
                ForEach(Array(nodes.enumerated()), id: \.element) { i, node in
                    if i > 0 { Divider().overlay(Theme.line).padding(.leading, DayRow.indent) }
                    // Into the node over the same days (Fredrik, 30 Nov 2026).
                    let route = HomeRoute.history(node, focus)
                    NavigationLink(value: route) {
                        DayRow(day: Self.day(periods.row(node, period: period, nowMs: now), span: periods.span))
                            .equatable()
                    }
                    .buttonStyle(.plain)
                    .matchedTransitionSource(id: route, in: zoom)
                    .accessibilityIdentifier("history.node.\(node.rawValue)")
                    if node == .grid { PeakLink(home: home, zoom: zoom) }
                }
                PeriodAxis(labels: period.axis(calendar: periods.calendar), count: period.days.count)
                    .padding(.leading, DayRow.indent)
            }
        }
    }

    static func day(_ row: PeriodRow, span: HistorySpan) -> DayRow.Day {
        DayRow.Day(node: row.node, line: row.line, note: row.note, known: row.known, spark: .days(row.bars, topWh: row.topWh), elapsed: 0, opens: span)
    }
}

/// The days under the strips, each label under its own bar.
private struct PeriodAxis: View {
    let labels: [HistoryPeriod.AxisLabel]
    let count: Int

    var body: some View {
        GeometryReader { geo in
            let slot = geo.size.width / CGFloat(max(count, 1))
            ForEach(labels, id: \.index) { label in
                Text(verbatim: label.text)
                    .font(Theme.mono())
                    .foregroundStyle(Theme.ink3)
                    .fixedSize()
                    .position(x: (CGFloat(label.index) + 0.5) * slot, y: geo.size.height / 2)
            }
        }
        .frame(height: 16)
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .accessibilityHidden(true)
    }
}

/// `AS OF 14:35` for today's figures, or what happens now. A period that
/// is over says nothing: its days never change.
private struct PeriodFoot: View {
    let periods: PeriodEnergyModel
    let minuteMs: Double

    var body: some View {
        let text = periods.problem(nowMs: minuteMs) ?? periods.period(nowMs: minuteMs).flatMap { periods.asOf($0, nowMs: minuteMs) }
        Text(text ?? " ")
            .font(Theme.mono())
            .tracking(0.5)
            .foregroundStyle(Theme.ink3)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }
}

/// The hours under the strips, at the strips' own quarter lines.
private struct DayAxis: View {
    var body: some View {
        GeometryReader { geo in
            ForEach(0..<4) { q in
                Text(verbatim: String(format: "%02d", q * 6))
                    .font(Theme.mono())
                    .foregroundStyle(Theme.ink3)
                    .fixedSize()
                    .position(x: q == 0 ? 8 : geo.size.width * CGFloat(q) / 4, y: geo.size.height / 2)
            }
        }
        .frame(height: 16)
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .accessibilityHidden(true)
    }
}

/// `AS OF 14:35` once the tiles end a quarter hour or more ago, or FTW
/// Cloud's dated copy, or why there is nothing; else a blank line, kept so
/// the page never moves.
private struct DayFoot: View {
    let history: HistoryModel
    let minuteMs: Double

    var body: some View {
        // The five minutes still filling end after now; the tiles reach no
        // further than the clock.
        let text = history.cloudNote(nowMs: minuteMs) ?? history.problem ?? end.flatMap { at in
            let t = min(at, minuteMs)
            // A fresh day needs no time beside it (HannesB and Fredrik,
            // 29 Nov 2026).
            guard minuteMs - t >= PeriodEnergyModel.oldMs else { return nil }
            return NodeWords.format("AS OF %@", t < history.midnightMs ? Clock.dayAndTime(t).uppercased() : Clock.time(t))
        }
        Text(text ?? " ")
            .font(Theme.mono())
            .tracking(0.5)
            .foregroundStyle(Theme.ink3)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }

    /// The end of the newest five minutes with a value.
    private var end: Double? {
        guard let frame = history.frame, frame.points > 0 else { return nil }
        for i in stride(from: frame.points - 1, through: 0, by: -1) where HistoryModel.series.contains(where: { frame.value($0, at: i) != nil }) {
            return frame.time(at: i) + frame.stepMs
        }
        return nil
    }
}

/// The grid's peak row and the door it opens: the grid over the same days.
/// Reads the
/// peaks and the minute and hands the row a value. Gone on a box that
/// serves no peaks.
private struct PeakLink: View {
    let home: HomeModels
    let zoom: Namespace.ID

    var body: some View {
        if let row = home.nodes.peaks.row(nowMs: home.site.minuteMs) {
            let periods = home.nodes.periods
            // The grid over the days the tab shows; today is its live day.
            let today = periods.span == .today && periods.dayBack == 0
            Divider().overlay(Theme.line).padding(.leading, DayRow.indent)
            NavigationLink(value: today ? HomeRoute.day(.grid) : .history(.grid, periods.focus(nowMs: home.site.minuteMs))) {
                PeakRowView(row: row)
                    .equatable()
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("history.peak")
        }
    }
}

/// The hour the home drew most from the grid: in words, a bar per day (a
/// month's basis per month in a year) against the basis, and with a demand
/// tariff the basis and the hours it stands on. The top hours stand in
/// full colour, the rest fainter, so what the grid company charges on
/// reads at a glance.
private struct PeakRowView: View, Equatable {
    let row: PeakRow

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "gauge.with.needle.fill")
                .font(.title3)
                .foregroundStyle(Theme.grid)
                .dynamicTypeSize(...DynamicTypeSize.large)
                .frame(width: DayRow.indent - 12, height: 24)
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline) {
                    Text(L("Peak hour"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.ink)
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Theme.ink3)
                }
                Text(row.line)
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink2)
                    .monospacedDigit()
                    .lineLimit(2)
                    .redacted(reason: row.known ? [] : .placeholder)
                    .contentTransition(.numericText())
                if !row.bars.isEmpty {
                    PeakSpark(row: row)
                        .frame(height: 30)
                        .padding(.top, 4)
                        .accessibilityHidden(true)
                }
                if let fee = row.fee {
                    FeeLines(fee: fee)
                        .padding(.top, 8)
                }
            }
        }
        .padding(.vertical, 12)
        .contentShape(Rectangle())
        .animation(Theme.spring, value: row.line)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L("Peak hour"))
        .accessibilityValue(row.known ? ([row.line] + (row.fee.map { [$0.value, $0.rule] + $0.chips + [$0.note].compactMap { $0 } } ?? [])).joined(separator: ", ") : L("Not read yet"))
        .accessibilityHint(L("Opens the grid's chart."))
        .accessibilityAddTraits(.isButton)
    }
}

/// The basis and the hours it stands on, in the terminal layer: a kicker,
/// the figure and its rule, one mono line per top hour, and while the month
/// runs what would raise it. Space, not a box.
private struct FeeLines: View {
    let fee: PeakRow.Fee

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(fee.head)
                .font(Theme.mono())
                .tracking(0.5)
                .foregroundStyle(Theme.ink3)
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            Text(fee.value)
                .font(Theme.figure(22))
                .foregroundStyle(Theme.ink)
                .contentTransition(.numericText())
            Text(fee.rule)
                .font(.footnote)
                .foregroundStyle(Theme.ink2)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.bottom, 2)
            ForEach(fee.chips, id: \.self) { chip in
                HStack(spacing: 6) {
                    Circle().fill(Theme.grid).frame(width: 6, height: 6)
                    Text(chip)
                        .font(Theme.mono())
                        .tracking(0.5)
                        .foregroundStyle(Theme.ink)
                }
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            }
            if let note = fee.note {
                Text(note)
                    .font(.footnote)
                    .foregroundStyle(Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 2)
            }
        }
    }
}

/// The peak bars, in the days' grammar: the top hours solid, the other
/// days fainter, today hatched, a day the box has no hour of a dotted
/// baseline, a day the tariff does not count empty. The basis is a dashed
/// line across them. Never a glow: a peak is history.
private struct PeakSpark: View {
    let row: PeakRow
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Canvas { g, size in
            let base = size.height - 1
            var axis = Path()
            axis.move(to: CGPoint(x: 0, y: base))
            axis.addLine(to: CGPoint(x: size.width, y: base))
            g.stroke(axis, with: .color(Theme.ink.opacity(scheme == .dark ? 0.16 : 0.12)), lineWidth: 1)
            let tariff = row.basisKW != nil
            let bars = row.bars.map { b -> PeriodRow.Bar in
                let kind: PeriodRow.Bar.Kind
                switch b.kind {
                case .top: kind = .measured
                case .measured: kind = tariff ? .gaps : .measured
                case .soFar: kind = .soFar
                case .notCounted, .ahead: kind = .ahead
                case .unrecorded: kind = .unrecorded
                case .waiting: kind = .waiting
                }
                return PeriodRow.Bar(inWh: b.kw * 1000, outWh: 0, kind: kind)
            }
            DayBars.draw(bars, top: row.topKW * 1000, in: &g, size: size, base: base, twoWay: false, look: NodeChartLook.look(.grid), dark: scheme == .dark)
            if let basis = row.basisKW, basis > 0 {
                let y = base - (size.height - 2) * CGFloat(min(1, basis / row.topKW))
                var line = Path()
                line.move(to: CGPoint(x: 0, y: y))
                line.addLine(to: CGPoint(x: size.width, y: y))
                g.stroke(line, with: .color(Theme.grid.opacity(0.8)), style: StrokeStyle(lineWidth: 1.5, lineCap: .round, dash: [3, 3]))
            }
        }
    }
}
