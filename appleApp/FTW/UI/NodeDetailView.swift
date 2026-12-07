import FTWKit
import SwiftUI

/// A node's own view (HannesB's design, Fredrik 5 Dec 2026): Today and
/// History at the top. Today is the node's timeline, the whole day or the
/// last two minutes live, with three rings that hold today so far against
/// yesterday at the same time. History is the node over a day, a week, a
/// month or a year, with rings against the period before. A row of History
/// for today opens Today; any other row opens History on its own days.
struct NodeDetailView: View {
    enum Side: Hashable { case today, history }

    let app: AppModel
    let home: HomeModels
    let node: EnergyNode
    let zoom: Namespace.ID
    /// What History opens on: the days the row came from, or yesterday.
    let focus: HistoryFocus?
    @State private var side: Side

    init(app: AppModel, home: HomeModels, node: EnergyNode, zoom: Namespace.ID, focus: HistoryFocus? = nil) {
        self.app = app
        self.home = home
        self.node = node
        self.zoom = zoom
        self.focus = focus
        _side = State(initialValue: focus == nil ? .today : .history)
    }

    var body: some View {
        Group {
            switch side {
            case .today:
                NodeView(app: app, home: home, node: node, zoom: zoom)
            case .history:
                NodeHistoryView(home: home, node: node,
                                focus: focus ?? HistoryFocus.newest(.today, nowMs: home.site.nowMs, calendar: home.nodes.periods.calendar))
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            Picker(node.title, selection: $side.animation(Theme.spring)) {
                Text(L("Today")).tag(Side.today)
                Text(L("History")).tag(Side.history)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.top, 4)
            .padding(.bottom, 6)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
            .background(Theme.ground)
            .accessibilityIdentifier("node.side")
        }
    }
}

/// A row of choices with a line under the one chosen, as the design's
/// "Whole day · Live 2 min" and "Day · Week · Month · Year". None is
/// chosen when the view has moved off them all.
struct UnderlineTabs<Value: Hashable>: View {
    struct Tab: Identifiable {
        var value: Value
        var label: String
        /// The accessibility identifier.
        var id: String
    }

    let tabs: [Tab]
    let selected: Value?
    let pick: (Value) -> Void
    @Namespace private var mark

    var body: some View {
        HStack(spacing: 0) {
            ForEach(tabs) { tab in
                let on = tab.value == selected
                Button { pick(tab.value) } label: {
                    VStack(spacing: 6) {
                        Text(tab.label)
                            .font(.subheadline.weight(on ? .semibold : .regular))
                            .foregroundStyle(on ? Theme.ink : Theme.ink2)
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                        ZStack {
                            Rectangle().fill(Theme.line).frame(height: 1)
                            if on {
                                Rectangle().fill(Theme.ink).frame(height: 2)
                                    .matchedGeometryEffect(id: "mark", in: mark)
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? [.isSelected] : [])
                .accessibilityIdentifier(tab.id)
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .animation(Theme.spring, value: selected)
    }
}

/// Three rings under a node's chart: what it did against the period
/// before, each lit in the node's colour as far as the period before, in
/// ink past it, the way out at half strength. Nothing while the box has
/// no record of either; the rings draw in on the one spring.
struct CompareRingsView: View {
    let node: EnergyNode
    let rings: [CompareRing]?
    let note: String

    var body: some View {
        if let rings, !rings.isEmpty {
            VStack(spacing: 12) {
                Divider().overlay(Theme.line)
                HStack(alignment: .top, spacing: 8) {
                    ForEach(rings) { r in
                        RingColumn(ring: r, color: NodeChartLook.color(node), over: node == .home ? Theme.ink3 : Theme.ink)
                            .frame(maxWidth: .infinity)
                    }
                }
                .padding(.top, 6)
                Text(note)
                    .font(.footnote)
                    .foregroundStyle(Theme.ink3)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
            }
            .accessibilityElement(children: .contain)
            .accessibilityLabel(L("Compared with the period before"))
            .accessibilityIdentifier("node.rings")
            .transition(.opacity)
        }
    }
}

private struct RingColumn: View {
    let ring: CompareRing
    let color: Color
    /// The share past the period before.
    let over: Color
    @State private var shown = 0.0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .body) private var size: CGFloat = 88
    @ScaledMetric(relativeTo: .title3) private var figure: CGFloat = 20

    var body: some View {
        let ringSize = min(size, 112)
        VStack(spacing: 6) {
            Text(ring.name)
                .font(Theme.mono())
                .tracking(0.5)
                .foregroundStyle(Theme.ink2)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            ZStack {
                Circle().stroke(Theme.line, lineWidth: 7)
                Circle()
                    .trim(from: 0, to: min(1, shown))
                    .stroke(color.opacity(ring.out ? DayBars.underStrength : 1), style: StrokeStyle(lineWidth: 7, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                // Past the period before, square at its ends so a little
                // more reads as a little; a hair over one draws nothing.
                Circle()
                    .trim(from: 0, to: min(1, max(0, shown - 1)))
                    .stroke(over, style: StrokeStyle(lineWidth: 7, lineCap: .butt))
                    .rotationEffect(.degrees(-90))
                    .opacity(shown > 1.01 ? 1 : 0)
                VStack(spacing: 0) {
                    Text(ring.value)
                        .font(Theme.figure(min(figure, 26)))
                        .foregroundStyle(Theme.ink)
                        .contentTransition(.numericText())
                        .lineLimit(1)
                        .minimumScaleFactor(0.45)
                        .allowsTightening(true)
                    Text(ring.unit)
                        .font(.caption2)
                        .foregroundStyle(Theme.ink3)
                        .lineLimit(1)
                }
                .padding(.horizontal, 12)
                // The ring stops growing at 112 pt, and so does its inside.
                .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            }
            .frame(width: ringSize, height: ringSize)
            Text(ring.change)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.ink)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .contentTransition(.numericText())
            Text(ring.before)
                .font(.caption)
                .foregroundStyle(Theme.ink3)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        // Three to a row: the words under the rings stop at
        // accessibility1, as the mono caps do.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .animation(Theme.spring, value: ring)
        .task(id: ring.share) {
            guard !reduceMotion else {
                shown = ring.share
                return
            }
            if shown == 0 {
                try? await Task.sleep(for: .milliseconds(60))
            }
            withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.75)) { shown = ring.share }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(ring.name.capitalized)
        .accessibilityValue("\(ring.value) \(ring.unit), \(ring.change), \(ring.before)")
    }
}

/// Which rings a node's views show, from the box's record.
enum NodeRings {
    /// Today so far against yesterday to the same time, from the tiles
    /// the home holds (48 hours) or the car's ledger.
    @MainActor
    static func today(_ node: EnergyNode, home: HomeModels) -> [CompareRing]? {
        let nodes = home.nodes
        let calendar = nodes.periods.calendar
        let now = home.site.minuteMs
        let midnight = calendar.startOfDay(for: Date(timeIntervalSince1970: now / 1000))
        guard let yesterday = calendar.date(byAdding: .day, value: -1, to: midnight) else { return nil }
        let from = midnight.timeIntervalSince1970 * 1000
        let before = yesterday.timeIntervalSince1970 * 1000
        if node == .car {
            guard nodes.carEnergy.loaded else { return nil }
            return CompareRings.car(nodes.carEnergy.hours, fromMs: from, nowMs: now, beforeFromMs: before)
        }
        let samples = nodes.history.samples(node, fromMs: before)
        return CompareRings.day(node, now: samples, nowFromMs: from, nowUntilMs: now, before: samples, beforeFromMs: before)
    }

    /// The day, week, month or year shown against the one before.
    @MainActor
    static func history(_ node: EnergyNode, focus: HistoryFocus, home: HomeModels, nowMs: Double) -> [CompareRing]? {
        let nodes = home.nodes
        let calendar = nodes.periods.calendar
        let previous = focus.stepped(-1, nowMs: nowMs, calendar: calendar)
        if let day = focus.day(calendar: calendar) {
            if day.key == Savings.dayName(nowMs, calendar: calendar) { return today(node, home: home) }
            guard let before = previous.day(calendar: calendar) else { return nil }
            let past = nodes.pastDay
            if node == .car { return CompareRings.car(nowWh: past.carWh(on: day), beforeWh: past.carWh(on: before)) }
            guard past.held[day.key] != nil, past.held[before.key] != nil else { return nil }
            return CompareRings.day(node, now: past.samples(node, on: day), nowFromMs: day.startMs, nowUntilMs: day.endMs,
                                    before: past.samples(node, on: before), beforeFromMs: before.startMs)
        }
        guard let p = focus.period(nowMs: nowMs, calendar: calendar), let b = previous.period(nowMs: nowMs, calendar: calendar) else { return nil }
        let periods = nodes.periods
        return CompareRings.period(node, now: periods.row(node, period: p, nowMs: nowMs).bars,
                                   before: periods.row(node, period: b, nowMs: nowMs).bars, byMonth: p.isYear)
    }

    /// What the rings hold the shown period against, for a view to ask for
    /// beside its own: the day before a past day, the period before.
    static func before(_ focus: HistoryFocus, nowMs: Double, calendar: Calendar) -> HistoryFocus {
        focus.stepped(-1, nowMs: nowMs, calendar: calendar)
    }
}
