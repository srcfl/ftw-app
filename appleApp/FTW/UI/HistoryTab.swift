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
    @Environment(\.pull) private var pull
    let home: HomeModels
    let zoom: Namespace.ID
    @State private var visible = false
    @State private var carAsked = false
    @State private var monthAsked = false
    @State private var restored = false
    @Environment(\.tabEntry) private var tabEntry
    /// History chosen again opens at its top (HannesB, docs/01).
    @State private var top = ScrollPosition(edge: .top)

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
                // HannesB's order (Fredrik, 5 Dec 2026): the span, the
                // period with its arrows, what it saved, then a block per
                // kind, the savings first.
                SpanPicker(periods: periods)
                    .padding(.bottom, 6)
                PeriodHeader(periods: periods, nowMs: home.site.minuteMs)
                    .padding(.bottom, 4)
                HistorySavings(home: home, zoom: zoom)
                    .padding(.bottom, 8)
                SavingsBlock(home: home, zoom: zoom)
                Divider().overlay(Theme.line).padding(.leading, DayRow.indent)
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
            .padding(.vertical, 8)
            .frame(maxWidth: 640, alignment: .topLeading)
            .frame(maxWidth: .infinity)
        }
        .scrollPosition($top)
        .onChange(of: tabEntry) { top.scrollTo(edge: .top) }
        // Always, so a pull refreshes even while it all fits.
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await pull() }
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

/// Over the savings: what the page tells, "TODAY · SAT 5 DEC", "WEEK 48 ·
/// 23–29 NOV" or "OCTOBER 2026", between the arrows that step it, as a
/// calendar's header does: back no further than the box serves, on no
/// further than today.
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
        // The period between its arrows, as a calendar's header has it
        // (HannesB's design, Fredrik 5 Dec 2026).
        HStack(spacing: 0) {
            StepButton(symbol: "chevron.left", label: L(words.back), enabled: steps.back) { periods.step(-1) }
                .accessibilityIdentifier("history.\(words.id).back")
            Spacer(minLength: 4)
            Kicker(title)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .contentTransition(.numericText())
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 4)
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
    @ScaledMetric(relativeTo: .largeTitle) private var figureSize: CGFloat = 64
    @ScaledMetric(relativeTo: .title2) private var unitSize: CGFloat = 24

    /// What the page saved, from the box's answers for the span shown.
    @MainActor
    static func glance(_ home: HomeModels) -> SavingsGlance {
        let periods = home.nodes.periods
        let savings = home.savings
        let now = home.site.minuteMs
        let week = periods.span == .week ? periods.period(nowMs: now) : nil
        return SavingsGlance.history(periods.span, month: periods.shownMonth, current: periods.currentMonth, year: periods.shownYear,
                                     day: HistoryTabView.pastDay(periods, nowMs: now), pastWeek: periods.weekBack > 0 ? week : nil,
                                     openWeek: periods.weekBack == 0 ? week : nil,
                                     week: savings.week, monthSoFar: savings.month, months: savings.months, fortnight: savings.fortnight,
                                     monthsUnread: savings.monthsUnread, problem: savings.problem, nowMs: now, currency: home.prices.currency)
    }

    var body: some View {
        let glance = Self.glance(home)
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
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(Theme.ink2)
                        .lineLimit(1)
                        .minimumScaleFactor(0.6)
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

/// The savings as the first block (HannesB's design, Fredrik 5 Dec 2026):
/// what the period saved against no solar or battery, and a bar per day or
/// month of the box's own saving, over the line what
/// it saved and under it what it cost more, in the drawing's green with
/// "kr" in a ring for its mark. Under Day the words alone: the box counts
/// a day's saving once the day is over.
private struct SavingsBlock: View {
    let home: HomeModels
    let zoom: Namespace.ID

    var body: some View {
        let periods = home.nodes.periods
        let savings = home.savings
        let now = home.site.minuteMs
        let glance = HistorySavings.glance(home)
        let period = periods.span == .today ? nil : periods.period(nowMs: now)
        let bars = SavingsGlance.bars(periods.span, period: period, week: savings.week, monthSoFar: savings.month,
                                      months: savings.months, nowMs: now, calendar: periods.calendar)
        let daySpark = periods.span == .today && periods.dayBack == 0 ? Self.todaySpark(home: home, nowMs: now) : nil
        let saved = (bars ?? []).map(\.inWh).max() ?? 0
        let cost = (bars ?? []).map(\.outWh).max() ?? 0
        let spark: DayRow.Spark = daySpark?.spark ?? bars.map { .days($0, topWh: max(1, saved, cost)) } ?? .none
        let axis: DayRow.Axis = daySpark != nil ? .hours : (period.map { .slots($0.axis(calendar: periods.calendar), count: $0.days.count, today: $0.todayIndex) } ?? .none)
        var day = DayRow.Day(node: .home, line: glance.blockLine, note: glance.reading.kicker,
                             known: !glance.placeholder, spark: spark, elapsed: daySpark?.elapsed ?? 1, opens: periods.span)
        day.savings = true
        day.unit = glance.reading.unit
        if let base = daySpark?.baseAt {
            day.baseAt = base
        } else if cost > 0 {
            day.baseAt = min(0.9, max(0.5, saved / (saved + cost)))
        }
        return NavigationLink(value: HomeRoute.savings) {
            DayRow(day: day.drawn(period?.id ?? "day", order: 0, axis: axis))
                .equatable()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("history.block.savings")
    }

    /// Cumulative saving over today from the box's grid/home samples and prices.
    @MainActor
    private static func todaySpark(home: HomeModels, nowMs: Double) -> (spark: DayRow.Spark, baseAt: Double, elapsed: Double)? {
        let history = home.nodes.history
        let midnight = history.midnightMs
        guard history.available, midnight > 0, let slots = home.prices.prices?.slots, !slots.isEmpty else { return nil }
        let grid = history.samples(.grid, fromMs: midnight)
        let load = history.samples(.home, fromMs: midnight)
        guard !grid.isEmpty, grid.count == load.count else { return nil }
        let spanMs = 24 * 3_600_000.0
        var cum = 0.0, hi = 0.0, lo = 0.0
        var pts: [DayRow.Point?] = []
        for (g, l) in zip(grid, load) {
            guard g.startMs + g.stepMs <= nowMs, let gw = g.watts, let lw = l.watts else { continue }
            let price = slots.first { g.startMs >= $0.startMs && g.startMs < $0.startMs + $0.durationMs }?.totalMinor ?? 0
            let h = g.stepMs / 3_600_000
            cum += (lw - gw) / 1000 * h * price
            hi = max(hi, cum)
            lo = min(lo, cum)
            pts.append(DayRow.Point(at: min(1, max(0, (g.startMs - midnight) / spanMs)), w: cum))
        }
        guard pts.count >= 2 else { return nil }
        let totalSpan = max(1, hi - lo)
        let baseAt = lo < 0 ? min(0.85, max(0.15, hi / totalSpan)) : 1
        let elapsed = min(1, max(0, (nowMs - midnight) / spanMs))
        return (.line(pts), baseAt, elapsed)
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
        let nodes = NowFlow.nodes(fieldIDs: site.standing.fieldIDs, hasCar: !home.loadpoints.points.isEmpty, known: site.kept?.nodes ?? [])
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
                    DayRow(day: Self.day(node, history: history, car: home.nodes.carEnergy, midnight: midnight, nowMs: now).drawn("today", order: i + 1))
                        .equatable()
                }
                .buttonStyle(.plain)
                .matchedTransitionSource(id: HomeRoute.day(node), in: zoom)
                .accessibilityIdentifier("history.node.\(node.rawValue)")
                if node == .grid { PeakLink(home: home, zoom: zoom, order: i + 2) }
            }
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

/// One block of History (HannesB's design, Fredrik 5 Dec 2026): the
/// node's mark and name, what it did in words, its day or its bars drawn
/// under them with the days or hours beneath. The bars draw in from the
/// line on the one spring when the period changes, held still under Reduce
/// Motion. The savings block is the same row in ink.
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

    /// What stands under the strip.
    enum Axis: Equatable {
        /// 00 06 12 18, at the strip's own quarter lines.
        case hours
        /// A week's, a month's or a year's labels, each under its bar.
        case slots([HistoryPeriod.AxisLabel], count: Int, today: Int? = nil)
        case none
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
        var axis = Axis.hours
        /// The savings block: money over and under the line.
        var savings = false
        /// The savings block's currency, "kr", in its mark.
        var unit = ""
        /// A new value draws the strip in again: the span and the period.
        var drawKey = ""
        /// Its place in the list, for the stagger.
        var order = 0
        /// Where the line sits, from the top: the savings block's moves
        /// down as far as the days that cost more leave room for.
        var baseAt: Double? = nil

        static func waiting(_ node: EnergyNode) -> Day {
            Day(node: node, line: DayWords.shape(node), note: nil, known: false, spark: .none, elapsed: 0)
        }

        /// Where the line sits for bars both ways on one scale: as low as
        /// the way under it needs, between the middle and nine tenths
        /// down, so a grid that sold little keeps its room for what it
        /// bought.
        static func line(over bars: [PeriodRow.Bar]) -> Double? {
            let up = bars.map(\.inWh).max() ?? 0
            let down = bars.map(\.outWh).max() ?? 0
            guard up + down > 0 else { return nil }
            return min(0.9, max(0.5, up / (up + down)))
        }

        /// The same row, drawn in again when `key` changes.
        func drawn(_ key: String, order: Int, axis: Axis = .hours) -> Day {
            var d = self
            d.drawKey = key
            d.order = order
            d.axis = axis
            return d
        }

        var title: String { savings ? L("Savings") : node.title }
        var symbol: String { savings ? "banknote" : NodeLook.symbol(node) }
        var tint: Color { savings ? Theme.savings : NodeChartLook.color(node) }
        var twoWay: Bool { !savings && (node == .battery || node == .grid) }
        /// The line's place, from the top, 0 to 1.
        var baseline: Double { baseAt ?? (twoWay ? 0.5 : 1) }
        /// One height per kind, whatever the period holds.
        var height: CGFloat { savings ? 44 : twoWay ? 46 : 38 }
        var look: TraceLook { savings ? TraceLook(up: Theme.savings, down: Theme.savings.opacity(0.5)) : NodeChartLook.look(node) }
    }

    let day: Day
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drawn = 0.0

    nonisolated static func == (a: Self, b: Self) -> Bool { a.day == b.day }

    /// From the row's edge to its words and its strip, so every strip
    /// starts at the same x and the blocks read as one period.
    static let indent: CGFloat = 48

    static func hint(_ day: Day) -> String {
        if day.savings { return L("Opens what your home saved.") }
        switch day.opens {
        case .today: return day.past ? L("Opens this day's chart.") : L("Opens today's chart.")
        case .week: return L("Opens this week's chart.")
        case .month: return L("Opens this month's chart.")
        case .year: return L("Opens this year's chart.")
        }
    }

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Group {
                if day.savings {
                    // The drawing's mark: the currency in a ring.
                    Circle()
                        .stroke(day.tint, lineWidth: 3)
                        .frame(width: 26, height: 26)
                        .overlay {
                            Text(verbatim: day.unit)
                                .font(.system(size: 12, weight: .bold))
                                .foregroundStyle(day.tint)
                                .minimumScaleFactor(0.6)
                                .lineLimit(1)
                                .padding(.horizontal, 3)
                        }
                } else {
                    Image(systemName: day.symbol)
                        .font(.title2)
                        .foregroundStyle(day.tint)
                }
            }
                // A mark in a fixed gutter: it keeps the strips' common x
                // at every text size.
                .dynamicTypeSize(...DynamicTypeSize.large)
                .frame(width: Self.indent - 12, height: 30)
            VStack(alignment: .leading, spacing: 2) {
                // What is missing sits beside the name, so a row keeps one
                // height whether or not the period lacks days (HannesB,
                // 29 Nov 2026: the rows jumped on a month with no record).
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(day.title)
                        .font(.title3.weight(.semibold))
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
                    .font(.callout)
                    .foregroundStyle(Theme.ink2)
                    .monospacedDigit()
                    .lineLimit(typeSize.isAccessibilitySize ? 3 : 1)
                    .minimumScaleFactor(0.8)
                    .redacted(reason: day.known ? [] : .placeholder)
                    .contentTransition(.numericText())
                // The savings under Day have words alone: the box counts a
                // day's saving once the day is over.
                if !(day.savings && day.spark == .none) {
                    DaySpark(spark: day.spark, elapsed: day.elapsed, baseline: day.baseline, look: day.look)
                        .mask { SparkReveal(progress: drawn, spark: day.spark, baseline: day.baseline) }
                        .frame(height: day.height)
                        .padding(.top, 3)
                        .accessibilityHidden(true)
                }
                switch day.axis {
                case .hours: DayAxis()
                case .slots(let labels, let count, let today): PeriodAxis(labels: labels, count: count, today: today)
                case .none: EmptyView()
                }
            }
        }
        .padding(.vertical, 9)
        .contentShape(Rectangle())
        .animation(Theme.spring, value: day.line)
        .onChange(of: day.drawKey + (day.known ? "+" : "-"), initial: true) { _, _ in drawIn() }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(day.title)
        // The redacted shape is not a value.
        .accessibilityValue(day.known ? [day.line, day.note].compactMap { $0 }.joined(separator: ", ") : L("Not read yet"))
        .accessibilityHint(Self.hint(day))
        .accessibilityAddTraits(.isButton)
    }

    /// From the line out, on the one spring, each block a beat after the
    /// one over it; at once under Reduce Motion.
    private func drawIn() {
        guard !reduceMotion else {
            drawn = 1
            return
        }
        var still = Transaction()
        still.disablesAnimations = true
        withTransaction(still) { drawn = 0 }
        let delay = Double(day.order) * 0.045
        Task { @MainActor in
            withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.55).delay(delay)) { drawn = 1 }
        }
    }
}

/// What of a strip shows while it draws in: each bar from the line out, a
/// beat after the one before it, or a day's line from midnight on.
private struct SparkReveal: Shape {
    var progress: Double
    let spark: DayRow.Spark
    /// The line's place, from the top, 0 to 1.
    let baseline: Double

    var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let p = max(0, progress)
        guard p < 0.999 else { return Path(rect.insetBy(dx: -4, dy: -4)) }
        guard case .days(let days, _) = spark, !days.isEmpty else {
            // A line, or nothing yet: from midnight on.
            return Path(CGRect(x: rect.minX - 4, y: rect.minY - 4, width: rect.width * p + 4, height: rect.height + 8))
        }
        let n = days.count
        // A week's few bars follow each other; a month's run nearly as one.
        let stagger = n > 20 ? 0.02 : n > 8 ? 0.05 : 0.1
        let base = baseline >= 1 ? rect.maxY - 1 : rect.minY + rect.height * baseline
        let slot = rect.width / CGFloat(n)
        var path = Path()
        for i in 0..<n {
            let local = min(1, max(0, p * (1 + stagger * Double(n - 1)) - stagger * Double(i)))
            guard local > 0 else { continue }
            let up = (base - rect.minY + 4) * local, down = (rect.maxY - base + 4) * local
            path.addRect(CGRect(x: rect.minX + CGFloat(i) * slot, y: base - up, width: slot, height: up + (baseline < 1 ? down : 4)))
        }
        return path
    }
}

/// The day so far, small: a hairline from midnight to midnight, and the
/// node's power on it in its colour, the battery's discharging and the
/// grid's selling under the line. No glow: history is never live.
private struct DaySpark: View {
    let spark: DayRow.Spark
    let elapsed: Double
    /// The line's place from the top: the middle for nodes whose power
    /// runs both ways, the foot for one way.
    let baseline: Double
    let look: TraceLook
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Canvas { g, size in
            let twoWay = baseline < 1
            let base = twoWay ? size.height * baseline : size.height - 1
            let pad: CGFloat = 4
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
            switch spark {
            case .none:
                break
            case .days(let days, let top):
                let up = (days.map(\.inWh).max() ?? 0) / max(top, 1)
                let down = (days.map(\.outWh).max() ?? 0) / max(top, 1)
                let reach = twoWay
                    ? Self.twoWayReach(base: base, height: size.height, pad: pad + 0.5, upRatio: up, downRatio: down)
                    : max(1, base - pad - 0.5)
                DayBars.draw(days, top: top, in: &g, size: size, base: base, twoWay: twoWay, look: look, dark: scheme == .dark,
                             reach: reach, spaced: true)
            case .bars(let bars):
                let top = max(1_000, bars.map(\.wh).max() ?? 0)
                let reach = max(1, base - pad)
                for b in bars where b.wh > 0 {
                    let h = max(1.5, reach * CGFloat(b.wh / top))
                    let rect = CGRect(x: b.at * size.width + 0.5, y: base - h, width: max(1, b.width * size.width - 1), height: h)
                    g.fill(Path(roundedRect: rect, cornerRadius: 1), with: .color(look.up.opacity(0.85)))
                }
            case .line(let points):
                let hi = max(0, points.compactMap { $0?.w }.max() ?? 0)
                let lo = min(0, points.compactMap { $0?.w }.min() ?? 0)
                let top = max(200, hi, -lo)
                let reach = twoWay
                    ? Self.twoWayReach(base: base, height: size.height, pad: pad, upRatio: hi / top, downRatio: -lo / top)
                    : max(1, base - pad)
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

    /// Maximum scale height so neither upward nor downward values clip `pad` from the edge.
    private static func twoWayReach(base: CGFloat, height: CGFloat, pad: CGFloat, upRatio: Double, downRatio: Double) -> CGFloat {
        let upLimit = max(1, base - pad)
        let downLimit = max(1, height - base - pad)
        return min(upLimit / CGFloat(max(upRatio, 0.001)), downLimit / CGFloat(max(downRatio, 0.001)), max(upLimit, downLimit))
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

    /// Where bar `i` of `n` stands in History's rows, as HannesB drew them:
    /// 12 pt between a week's bars, 7 between a year's, 3 between a
    /// month's, and the bars share the rest.
    static func frame(_ i: Int, of n: Int, width: CGFloat) -> (x: CGFloat, w: CGFloat) {
        let gap: CGFloat = n <= 7 ? 12 : n <= 12 ? 7 : 3
        let w = max(1, (width - gap * CGFloat(n - 1)) / CGFloat(n))
        return (CGFloat(i) * (w + gap), w)
    }

    /// A bar per day, in the three tenses' grammar: a day that is over is
    /// the box's measure, solid; one it recorded in part is fainter; today
    /// is hatched, energy on its way to a whole day; a day the box has no
    /// record of is a dotted baseline; a day still to come is empty, or a
    /// low stub in History's rows. The
    /// battery's charging and the grid's buying stand over the line, their
    /// other way hangs under it at `underStrength`. Never a glow: a day is
    /// never live.
    /// `reach` is the height `top` stands at, both ways; by default half
    /// the height for a node that runs both ways, all of it for one that
    /// runs one way.
    static func draw(_ days: [PeriodRow.Bar], top: Double, in g: inout GraphicsContext, size: CGSize, base: CGFloat, twoWay: Bool, look: TraceLook, dark: Bool,
                     widest: CGFloat = 22, reach given: CGFloat? = nil, spaced: Bool = false) {
        guard !days.isEmpty else { return }
        let slot = size.width / CGFloat(days.count)
        let gap: CGFloat = slot > 8 ? 2 : 1
        // A week's few days stand apart as bars; a month's sit close.
        let narrow = max(1, slot > 12 ? min(widest, slot * 0.6) : slot - gap)
        let reach = given ?? (twoWay ? size.height / 2 - 1.5 : size.height - 2)
        for (i, d) in days.enumerated() {
            let (x, w) = spaced ? frame(i, of: days.count, width: size.width) : (CGFloat(i) * slot + (slot - narrow) / 2, narrow)
            switch d.kind {
            case .ahead:
                // A day still to come: a low stub on the line, as drawn.
                guard spaced else { continue }
                g.fill(Path(roundedRect: CGRect(x: x, y: base - 3, width: w, height: 3), cornerRadius: 1), with: .color(Theme.hairline))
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
                    // Round at the far end, near square at the line, as drawn.
                    let far = min(3, w / 2), near = min(1, w / 2)
                    let bar = Path(roundedRect: rect, cornerRadii: up
                        ? RectangleCornerRadii(topLeading: far, bottomLeading: near, bottomTrailing: near, topTrailing: far)
                        : RectangleCornerRadii(topLeading: near, bottomLeading: far, bottomTrailing: far, topTrailing: near))
                    switch d.kind {
                    case .soFar:
                        // The day under way: its colour at half, with dark
                        // stripes over it.
                        g.fill(bar, with: .color(color.opacity(0.5)))
                        var hatch = Path()
                        var t = -rect.height
                        while t < rect.width {
                            hatch.move(to: CGPoint(x: rect.minX + t, y: rect.maxY))
                            hatch.addLine(to: CGPoint(x: rect.minX + t + rect.height, y: rect.minY))
                            t += 5
                        }
                        var clipped = g
                        clipped.clip(to: bar)
                        clipped.stroke(hatch, with: .color(Theme.ground.opacity(0.55)), lineWidth: 2)
                    case .gaps:
                        g.fill(bar, with: .color(color.opacity(0.4)))
                    default:
                        g.fill(bar, with: .color(color))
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
        let nodes = NowFlow.nodes(fieldIDs: site.standing.fieldIDs, hasCar: !home.loadpoints.points.isEmpty, known: site.kept?.nodes ?? [])
        let past = home.nodes.pastDay
        VStack(spacing: 0) {
            ForEach(Array(DayRows.order.filter { nodes.contains($0) }.enumerated()), id: \.element) { i, node in
                if i > 0 { Divider().overlay(Theme.line).padding(.leading, DayRow.indent) }
                // Into the node over this day, not today (Fredrik, 30 Nov 2026).
                let route = past.day.map { HomeRoute.history(node, .day($0.key)) } ?? .day(node)
                NavigationLink(value: route) {
                    DayRow(day: Self.day(node, past: past).drawn(past.day?.key ?? "", order: i + 1))
                        .equatable()
                }
                .buttonStyle(.plain)
                .matchedTransitionSource(id: route, in: zoom)
                .accessibilityIdentifier("history.node.\(node.rawValue)")
                if node == .grid { PeakLink(home: home, zoom: zoom, order: i + 2) }
            }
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
        let nodes = NowFlow.nodes(fieldIDs: site.standing.fieldIDs, hasCar: !home.loadpoints.points.isEmpty, known: site.kept?.nodes ?? [])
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
                        DayRow(day: Self.day(periods.row(node, period: period, nowMs: now), span: periods.span)
                            .drawn(period.id, order: i + 1, axis: .slots(period.axis(calendar: periods.calendar), count: period.days.count, today: period.todayIndex)))
                            .equatable()
                    }
                    .buttonStyle(.plain)
                    .matchedTransitionSource(id: route, in: zoom)
                    .accessibilityIdentifier("history.node.\(node.rawValue)")
                    if node == .grid { PeakLink(home: home, zoom: zoom, order: i + 2) }
                }
            }
        }
    }

    static func day(_ row: PeriodRow, span: HistorySpan) -> DayRow.Day {
        var day = DayRow.Day(node: row.node, line: row.line, note: row.note, known: row.known, spark: .days(row.bars, topWh: row.topWh), elapsed: 0, opens: span)
        if day.twoWay { day.baseAt = DayRow.Day.line(over: row.bars) }
        return day
    }
}

/// The days under the strips, each label under its own bar, today's in
/// ink as drawn.
private struct PeriodAxis: View {
    let labels: [HistoryPeriod.AxisLabel]
    let count: Int
    var today: Int?

    var body: some View {
        GeometryReader { geo in
            ForEach(labels, id: \.index) { label in
                let bar = DayBars.frame(label.index, of: max(count, 1), width: geo.size.width)
                Text(verbatim: label.text)
                    .font(Theme.mono())
                    .foregroundStyle(label.index == today ? Theme.ink : Theme.ink3)
                    .fixedSize()
                    .position(x: bar.x + bar.w / 2, y: geo.size.height / 2)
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
            // 00 to 24, the ends flush with the strip, as drawn.
            ForEach(0..<5) { q in
                Text(verbatim: String(format: "%02d", q * 6))
                    .font(Theme.mono())
                    .foregroundStyle(Theme.ink3)
                    .fixedSize()
                    .position(x: q == 0 ? 8 : q == 4 ? geo.size.width - 8 : geo.size.width * CGFloat(q) / 4, y: geo.size.height / 2)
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

/// The grid's peak row and the door it opens: the peak hours over the
/// same days. Under it the fee, one line that opens to its rule, its sum
/// and its hours (HannesB's design, Fredrik 5 Dec 2026). Reads the peaks
/// and the minute and hands the row a value. Gone on a box that serves no
/// peaks.
private struct PeakLink: View {
    let home: HomeModels
    let zoom: Namespace.ID
    var order = 0
    @State private var open = false

    var body: some View {
        if let row = home.nodes.peaks.row(nowMs: home.site.minuteMs) {
            let periods = home.nodes.periods
            let now = home.site.minuteMs
            let period = periods.span == .today ? nil : periods.period(nowMs: now)
            let dayPoints = periods.span == .today && periods.dayBack == 0 ? Self.todayPoints(home: home, nowMs: now) : nil
            let axis: DayRow.Axis = dayPoints != nil ? .hours : (period.map { .slots($0.axis(calendar: periods.calendar), count: $0.days.count, today: $0.todayIndex) } ?? .none)
            // The peak hours over the days the tab shows, or under Day over
            // its month (Fredrik, 30 Nov 2026: the row opened the grid).
            let route = HomeRoute.peaks(Self.focus(periods, nowMs: now))
            Divider().overlay(Theme.line).padding(.leading, DayRow.indent)
            NavigationLink(value: route) {
                PeakRowView(row: row, axis: axis, dayPoints: dayPoints,
                            drawKey: period?.id ?? "day", order: order)
                    .equatable()
            }
            .buttonStyle(.plain)
            .matchedTransitionSource(id: route, in: zoom)
            .accessibilityIdentifier("history.peak")
            if let fee = row.fee {
                FeeCard(fee: fee, currency: home.prices.currency, open: $open)
                    .padding(.leading, DayRow.indent)
                    .padding(.bottom, 8)
            }
        }
    }

    static func focus(_ periods: PeriodEnergyModel, nowMs: Double) -> HistoryFocus {
        let f = periods.focus(nowMs: nowMs)
        guard let day = f.day(calendar: periods.calendar) else { return f }
        return .month(MonthKey.of(day.startMs, calendar: periods.calendar))
    }

    @MainActor
    private static func todayPoints(home: HomeModels, nowMs: Double) -> [DayRow.Point]? {
        let history = home.nodes.history
        let midnight = history.midnightMs
        guard history.available, midnight > 0 else { return nil }
        let spanMs = 24 * 3_600_000.0
        let pts: [DayRow.Point] = history.samples(.grid, fromMs: midnight).compactMap { s in
            guard s.startMs + s.stepMs <= nowMs, let w = s.watts else { return nil }
            return DayRow.Point(at: min(1, max(0, (s.startMs - midnight) / spanMs)), w: max(0, w) / 1000)
        }
        return pts.count >= 2 ? pts : nil
    }
}

/// The hour the home drew most from the grid: in words, and a bar per day
/// (a month's basis per month in a year) against the basis dashed across
/// them, named at its end. The top hours stand in full colour, the rest
/// fainter, so what the grid company charges on reads at a glance.
private struct PeakRowView: View, Equatable {
    let row: PeakRow
    let axis: DayRow.Axis
    var dayPoints: [DayRow.Point]? = nil
    let drawKey: String
    let order: Int
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drawn = 0.0

    nonisolated static func == (a: Self, b: Self) -> Bool { a.row == b.row && a.axis == b.axis && a.dayPoints == b.dayPoints && a.drawKey == b.drawKey }

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "chart.line.uptrend.xyaxis")
                .font(.title2)
                .foregroundStyle(Theme.peak)
                .dynamicTypeSize(...DynamicTypeSize.large)
                .frame(width: DayRow.indent - 12, height: 30)
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline) {
                    Text(L("Peak hour"))
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(Theme.ink)
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Theme.ink3)
                }
                Text(row.line)
                    .font(.callout)
                    .foregroundStyle(Theme.ink2)
                    .monospacedDigit()
                    .lineLimit(2)
                    .redacted(reason: row.known ? [] : .placeholder)
                    .contentTransition(.numericText())
                if !row.bars.isEmpty || dayPoints != nil {
                    PeakSpark(row: row, dayPoints: dayPoints)
                        .mask {
                            if dayPoints != nil {
                                Rectangle().scaleEffect(x: drawn, y: 1, anchor: .leading)
                            } else {
                                SparkReveal(progress: drawn, spark: .days(row.periodBars, topWh: 1), baseline: 1)
                            }
                        }
                        .frame(height: 38)
                        .padding(.top, 3)
                        .accessibilityHidden(true)
                    if case .slots(let labels, let count, let today) = axis { PeriodAxis(labels: labels, count: count, today: today) } else if case .hours = axis { DayAxis() }
                }
            }
        }
        .padding(.vertical, 9)
        .contentShape(Rectangle())
        .animation(Theme.spring, value: row.line)
        .onChange(of: drawKey + (row.known ? "+" : "-"), initial: true) { _, _ in
            guard !reduceMotion else { drawn = 1; return }
            var still = Transaction()
            still.disablesAnimations = true
            withTransaction(still) { drawn = 0 }
            let delay = Double(order) * 0.045
            Task { @MainActor in withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.55).delay(delay)) { drawn = 1 } }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L("Peak hour"))
        .accessibilityValue(row.known ? row.line : L("Not read yet"))
        .accessibilityHint(L("Opens the peak hours."))
        .accessibilityAddTraits(.isButton)
    }
}

/// The fee as one line, "PEAK FEE 7.6 kW 475 kr ›", that opens to its
/// rule, its sum, its hours and what would raise it. Money only when the
/// box sends its price; without one, the basis alone.
private struct FeeCard: View {
    let fee: PeakRow.Fee
    let currency: String
    @Binding var open: Bool

    var body: some View {
        let cost = fee.cost(currency: currency)
        VStack(alignment: .leading, spacing: 0) {
            Button {
                withAnimation(Theme.spring) { open.toggle() }
            } label: {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text(L("PEAK FEE"))
                        .font(Theme.mono())
                        .tracking(0.5)
                        .foregroundStyle(Theme.ink3)
                        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    Spacer(minLength: 4)
                    Text(fee.value)
                        .font(.callout.weight(.semibold))
                        .foregroundStyle(Theme.ink)
                        .monospacedDigit()
                    if let cost {
                        Text(cost.cost)
                            .font(.callout.weight(.semibold))
                            .foregroundStyle(Theme.ink)
                            .monospacedDigit()
                    }
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Theme.ink3)
                        .rotationEffect(.degrees(open ? 90 : 0))
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L("PEAK FEE"))
            .accessibilityValue([fee.value, cost?.cost].compactMap { $0 }.joined(separator: ", "))
            .accessibilityHint(L("Shows more about the peak fee."))
            .accessibilityIdentifier("history.peakfee")
            if open {
                FeeLines(fee: fee, sum: cost.map { $0.sum + " = " + $0.cost })
                    .padding(.top, 4)
                    .transition(.opacity)
            }
        }
    }
}

/// The basis and the hours it stands on, in the terminal layer: a kicker,
/// the figure and its rule, one mono line per top hour, and while the month
/// runs what would raise it. Space, not a box.
struct FeeLines: View {
    let fee: PeakRow.Fee
    /// "7.6 kW × 62.50 kr/kW = 475 kr", when the box sends its price.
    var sum: String? = nil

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
            if let sum {
                Text(sum)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.ink)
                    .monospacedDigit()
                    .padding(.top, 4)
                Text(L("From the demand charge set on your box, with VAT."))
                    .font(.caption)
                    .foregroundStyle(Theme.ink3)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.bottom, 4)
            }
            ForEach(fee.chips, id: \.self) { chip in
                HStack(spacing: 6) {
                    Circle().fill(Theme.peak).frame(width: 6, height: 6)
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
    var dayPoints: [DayRow.Point]? = nil
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Canvas { g, size in
            let base = size.height - 1
            let pad: CGFloat = 6
            let reach = max(1, base - pad)
            var axis = Path()
            axis.move(to: CGPoint(x: 0, y: base))
            axis.addLine(to: CGPoint(x: size.width, y: base))
            g.stroke(axis, with: .color(Theme.ink.opacity(scheme == .dark ? 0.16 : 0.12)), lineWidth: 1)
            let top = max(row.topKW, row.basisKW ?? 0, dayPoints?.map(\.w).max() ?? 0, 1)
            if let dayPoints, dayPoints.count >= 2 {
                var line = Path()
                var fill = Path()
                var peak = dayPoints[0]
                for (i, pt) in dayPoints.enumerated() {
                    if pt.w > peak.w { peak = pt }
                    let p = CGPoint(x: size.width * CGFloat(pt.at), y: base - reach * CGFloat(min(1, pt.w / top)))
                    if i == 0 {
                        line.move(to: p)
                        fill.move(to: CGPoint(x: p.x, y: base))
                        fill.addLine(to: p)
                    } else {
                        line.addLine(to: p)
                        fill.addLine(to: p)
                    }
                }
                if let last = dayPoints.last {
                    fill.addLine(to: CGPoint(x: size.width * CGFloat(last.at), y: base))
                    fill.closeSubpath()
                }
                g.fill(fill, with: .color(Theme.peak.opacity(0.18)))
                g.stroke(line, with: .color(Theme.peak), style: StrokeStyle(lineWidth: 1.5, lineCap: .round, lineJoin: .round))
                let pk = CGPoint(x: size.width * CGFloat(peak.at), y: base - reach * CGFloat(min(1, peak.w / top)))
                let dot = Path(ellipseIn: CGRect(x: pk.x - 3.5, y: pk.y - 3.5, width: 7, height: 7))
                g.fill(dot, with: .color(Theme.ground))
                g.stroke(dot, with: .color(Theme.peak), lineWidth: 2)
            } else {
                let bars = row.periodBars
                DayBars.draw(bars, top: row.topKW * 1000, in: &g, size: size, base: base, twoWay: false, look: TraceLook(up: Theme.peak, down: Theme.peak), dark: scheme == .dark, reach: max(1, base - pad - 0.5), spaced: true)
            }
            if let basis = row.basisKW, basis > 0 {
                let y = base - reach * CGFloat(min(1, basis / top))
                var line = Path()
                line.move(to: CGPoint(x: 0, y: y))
                line.addLine(to: CGPoint(x: size.width, y: y))
                g.stroke(line, with: .color(Theme.peak.opacity(0.8)), style: StrokeStyle(lineWidth: 1.5, lineCap: .round, dash: [3, 3]))
                // Its name at its end, on the ground, as the drawing has it.
                let label = g.resolve(Text(NodeWords.format(row.basisIsMean ? "MEAN %@" : "BASIS %@", PeakRows.kwText(basis)).uppercased())
                    .font(Theme.mono(.caption2)).foregroundStyle(Theme.peak))
                let sz = label.measure(in: size)
                let at = CGRect(x: size.width - sz.width - 2, y: max(0, y - sz.height - 2), width: sz.width + 4, height: sz.height)
                g.fill(Path(at), with: .color(Theme.ground))
                g.draw(label, in: at.insetBy(dx: 2, dy: 0))
            }
        }
    }
}
