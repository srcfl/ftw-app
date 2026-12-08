import FTWKit
import SwiftUI

// MARK: - Which series a chart shows

/// The series a node's history shows, per chart kind, kept per viewer.
/// The node's own series first; at least one always stays.
enum SeriesChoice {
    static func key(_ node: EnergyNode) -> String { "ftw.chart.series.\(node.rawValue)" }
    static func planKey(_ node: EnergyNode) -> String { "ftw.chart.plan.\(node.rawValue)" }
    static func bandKey(_ node: EnergyNode) -> String { "ftw.chart.band.\(node.rawValue)" }

    static func load(_ node: EnergyNode) -> [EnergyNode] {
        var list = SeriesPick.read(UserDefaults.standard.string(forKey: key(node)), own: node)
        if !list.contains(node) { list.insert(node, at: 0) }
        return list
    }

    static func save(_ series: [EnergyNode], for node: EnergyNode) {
        UserDefaults.standard.set(series.map(\.rawValue).joined(separator: ","), forKey: key(node))
    }

    /// The plan ahead and its band show until the viewer turns them off:
    /// a viewer who never chose sees them.
    static func showPlan(_ node: EnergyNode) -> Bool {
        shown(planKey(node))
    }

    static func setShowPlan(_ on: Bool, for node: EnergyNode) {
        UserDefaults.standard.set(on, forKey: planKey(node))
    }

    static func showBand(_ node: EnergyNode) -> Bool {
        shown(bandKey(node))
    }

    private static func shown(_ key: String) -> Bool {
        UserDefaults.standard.object(forKey: key) as? Bool ?? true
    }

    static func setShowBand(_ on: Bool, for node: EnergyNode) {
        UserDefaults.standard.set(on, forKey: bandKey(node))
    }
}

/// Quiet chips for the series a history can show: on, a series speaks in
/// its colour with a short stroke, the line it draws; off, it is ink with
/// an empty stroke. Never a dot: a filled or hollow dot is the status line's
/// word for live and not live. A tap adds or takes away a series, and the
/// last one stays.
struct SeriesChips: View {
    let own: EnergyNode
    let available: [EnergyNode]
    @Binding var chosen: [EnergyNode]
    var showPlan: Binding<Bool>? = nil
    var showBand: Binding<Bool>? = nil
    @State private var taps = 0
    @ScaledMetric(relativeTo: .caption2) private var size: CGFloat = 10.5

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(available.filter { $0 != own }, id: \.self) { node in
                    let on = chosen.contains(node)
                    Button {
                        let next = SeriesPick.toggled(chosen, node, own: own)
                        guard next != chosen else { return }
                        withAnimation(Theme.spring) { chosen = next }
                        SeriesChoice.save(next, for: own)
                        taps += 1
                    } label: {
                        HStack(spacing: 4) {
                            Capsule()
                                .fill(on ? NodeChartLook.color(node) : Color.clear)
                                .strokeBorder(on ? Color.clear : Theme.ink3, lineWidth: 1)
                                .frame(width: 10, height: 3)
                            Text(node.caps)
                                .font(.system(size: size, weight: .medium, design: .monospaced))
                                .tracking(0.5)
                                .foregroundStyle(on ? NodeChartLook.color(node) : Theme.ink3)
                        }
                        .padding(.horizontal, 8)
                        .frame(minHeight: 28)
                        .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(node.title)
                    .accessibilityAddTraits(on ? .isSelected : [])
                    .accessibilityIdentifier("chart.series.\(node.rawValue)")
                }
                if let showPlan {
                    let on = showPlan.wrappedValue
                    Button {
                        withAnimation(Theme.spring) { showPlan.wrappedValue.toggle() }
                        SeriesChoice.setShowPlan(showPlan.wrappedValue, for: own)
                        taps += 1
                    } label: {
                        HStack(spacing: 4) {
                            Capsule()
                                .fill(on ? NodeChartLook.color(own) : Color.clear)
                                .strokeBorder(on ? Color.clear : Theme.ink3, lineWidth: 1)
                                .frame(width: 10, height: 3)
                            Text(NodeWords.text("PLANNING"))
                                .font(.system(size: size, weight: .medium, design: .monospaced))
                                .tracking(0.5)
                                .foregroundStyle(on ? NodeChartLook.color(own) : Theme.ink3)
                        }
                        .padding(.horizontal, 8)
                        .frame(minHeight: 28)
                        .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(NodeWords.text("Planning"))
                    .accessibilityAddTraits(on ? .isSelected : [])
                    .accessibilityIdentifier("chart.series.plan")
                }
                if let showBand {
                    let on = showBand.wrappedValue
                    Button {
                        withAnimation(Theme.spring) { showBand.wrappedValue.toggle() }
                        SeriesChoice.setShowBand(showBand.wrappedValue, for: own)
                        taps += 1
                    } label: {
                        HStack(spacing: 4) {
                            RoundedRectangle(cornerRadius: 1.5)
                                .fill(on ? NodeChartLook.color(own).opacity(0.45) : Color.clear)
                                .strokeBorder(on ? Color.clear : Theme.ink3, lineWidth: 1)
                                .frame(width: 10, height: 6)
                            Text(NodeWords.text("SHADING"))
                                .font(.system(size: size, weight: .medium, design: .monospaced))
                                .tracking(0.5)
                                .foregroundStyle(on ? NodeChartLook.color(own) : Theme.ink3)
                        }
                        .padding(.horizontal, 8)
                        .frame(minHeight: 28)
                        .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(NodeWords.text("Shading"))
                    .accessibilityAddTraits(on ? .isSelected : [])
                    .accessibilityIdentifier("chart.series.band")
                }
                Spacer(minLength: 0)
            }
        }
        .lineLimit(1)
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .sensoryFeedback(.selection, trigger: taps)
    }
}

/// One colour pair per node, for every chart of it.
///
/// On a chart gold is the sun's, as it is on the dial. The sun's curve and
/// the battery giving power are both warm, and a tester read one as the
/// other, so the battery runs in cyan both ways here, as the grid runs in
/// magenta both ways: the side of zero and the word say which way it goes.
/// Now's ring and strip keep gold, where no sun curve is drawn beside it.
enum NodeChartLook {
    static func color(_ node: EnergyNode) -> Color {
        switch node {
        case .solar: return Theme.solar
        case .battery: return Theme.batteryNode
        case .home: return Theme.ink
        case .grid: return Theme.grid
        case .car: return Theme.car
        }
    }

    static func look(_ node: EnergyNode) -> TraceLook {
        let words = node.directions
        switch node {
        case .battery: return TraceLook(up: Theme.batteryNode, down: Theme.gives, upWord: words.map { "↑ " + $0.up.uppercased() }, downWord: words.map { "↓ " + $0.down.uppercased() })
        case .grid: return TraceLook(up: Theme.grid, down: Theme.gridSold, upWord: words.map { "↑ " + $0.up.uppercased() }, downWord: words.map { "↓ " + $0.down.uppercased() })
        default: return TraceLook(up: color(node), down: color(node))
        }
    }
}

// MARK: - What the line under the chart says

/// The words for every slot of the chart on screen, made once per change of
/// data, so the line under the chart and the hero cost a subscript per
/// slot.
@Observable
@MainActor
final class PeriodText {
    /// What the hero says under a finger, as on the live trace: the node's
    /// own value and "14:30–15:00 · charging". No watts over a hole.
    struct Hero {
        var watts: Double?
        var signed: Double
        var word: String
        /// The series the value came from, when it is not the view's own.
        var node: EnergyNode? = nil
    }

    private(set) var slots: [String] = []
    private(set) var spans: (ClosedRange<Int>) -> String = { _ in "" }
    private(set) var heroes: [Hero] = []
    private(set) var heroSpans: (ClosedRange<Int>) -> Hero? = { _ in nil }

    func set(_ slots: [String], spans: @escaping (ClosedRange<Int>) -> String, heroes: [Hero] = [], heroSpans: @escaping (ClosedRange<Int>) -> Hero? = { _ in nil }) {
        self.slots = slots
        self.spans = spans
        self.heroes = heroes
        self.heroSpans = heroSpans
    }

    func text(_ scrub: ScrubModel) -> String? {
        if let i = scrub.index, slots.indices.contains(i) { return slots[i] }
        if let r = scrub.span, r.upperBound < slots.count { return spans(r) }
        return nil
    }

    func hero(_ scrub: ScrubModel) -> Hero? {
        if let i = scrub.index, heroes.indices.contains(i) { return heroes[i] }
        if let r = scrub.span, r.upperBound < heroes.count { return heroSpans(r) }
        return nil
    }
}

// MARK: - The stored past and the box's plan

/// Shared inputs for the continuous node timeline.
@MainActor
enum NodeHistory {
    static func ahead(_ node: EnergyNode, home: HomeModels, nowMs: Double) -> (kind: AheadPicture.Kind, slots: [AheadPicture.Mark])? {
        let plan = home.nodes.plan
        let marks: [AheadPicture.Mark]
        var kind = AheadPicture.Kind.plan
        switch node {
        case .battery, .grid:
            marks = (plan.plan?.slots ?? []).filter { $0.endMs > nowMs }.map { AheadPicture.Mark(startMs: $0.startMs, endMs: $0.endMs, watts: node == .battery ? $0.batteryW : $0.gridW) }
        case .solar, .home:
            kind = .forecast
            marks = plan.forecast.filter { $0.startMs + $0.durationMs > nowMs }.map { AheadPicture.Mark(startMs: $0.startMs, endMs: $0.startMs + $0.durationMs, watts: node == .solar ? $0.pvW : $0.loadW) }
        case .car:
            marks = home.loadpoints.points.flatMap { lp in
                (home.loadpoints.windows[lp.id] ?? lp.planWindows).filter { $0.toMs > nowMs }.map { w in
                    AheadPicture.Mark(startMs: w.fromMs, endMs: w.toMs, watts: w.peakW ?? (w.energyWh ?? 0) * 3_600_000 / max(1, w.toMs - w.fromMs))
                }
            }
        }
        return marks.isEmpty ? nil : (kind, marks)
    }

    /// The box's power means at their stored step. The car's ledger is
    /// hourly; those means stay hourly, including while zoomed in.
    static func samples(_ node: EnergyNode, home: HomeModels, fromMs: Double) -> [ChartSample] {
        if node == .car {
            guard home.nodes.carEnergy.loaded else { return [] }
            return home.nodes.carEnergy.hours.filter { $0.startMs + $0.lenMs > fromMs }.map { h in
                ChartSample(startMs: h.startMs, value: h.wh * 3_600_000 / max(1, h.lenMs))
            }
        }
        return home.nodes.history.samples(node, fromMs: fromMs).map { ChartSample(startMs: $0.startMs, value: $0.watts, fetching: $0.fetching) }
    }

}
