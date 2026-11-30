import FTWKit
import SwiftUI

/// The peak hours over a week, a month or a year (Fredrik, 30 Nov 2026:
/// History's peak row opened the grid, not the peak hours). The period's
/// highest hour as the figure, a bar per day's highest counted hour (per
/// month's basis or highest hour in a year), and with a demand tariff the
/// basis dashed across them and its rule, its hours and what would raise
/// it under the bars. Its arrows step the period as History's do; a tap on
/// a month opens the month, a tap on a day the grid that day. It asks the
/// box for its own months beside the tab's, so the tab is as it was.
struct PeakHistoryView: View {
    @Environment(\.pull) private var pull
    let home: HomeModels
    let focus: HistoryFocus
    @State private var stepped: HistoryFocus?
    @State private var viewer = UUID()
    @State private var scrub = ScrubModel()
    @Environment(\.openRoute) private var open

    private var shown: HistoryFocus { stepped ?? focus }

    var body: some View {
        let periods = home.nodes.periods
        let calendar = periods.calendar
        let now = home.site.minuteMs
        let period = shown.period(nowMs: now, calendar: calendar)
        let row = home.nodes.peaks.row(for: shown, nowMs: now)
        let glance = row.flatMap { r in period.map { PeakGlance.make(row: r, period: $0, nowMs: now, calendar: calendar) { home.nodes.peaks.months[$0.description]?.value } } }
            ?? NodeHistoryGlance(reading: NodeHistoryGlance.shape(.grid), slots: [], tags: [], note: nil)
        let bars = NodeBars(bars: row?.periodBars ?? [], labels: period?.axis(calendar: calendar) ?? [], today: period?.todayIndex,
                            limit: max(0, (period?.begun.count ?? 1) - 1), byMonth: period?.isYear ?? false, opens: true,
                            power: true, basis: row?.basisKW.map { $0 * 1000 }, dayHint: "Opens the grid that day.")
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                NodeHistoryHeader(title: shown.title(nowMs: now, calendar: calendar), span: shown.span,
                                  steps: shown.steps(nowMs: now, earliest: periods.earliest, calendar: calendar)) { by in
                    stepped = shown.stepped(by, nowMs: home.site.nowMs, calendar: calendar)
                }
                .padding(.horizontal, 20)
                NodeHistoryHero(node: .grid, glance: glance, scrub: scrub)
                    .padding(.horizontal, 20)
                    .padding(.top, 4)
                NodeBarsChart(node: .grid, bars: bars, glance: glance, scrub: scrub) { i in
                    guard let next = shown.into(i, nowMs: home.site.nowMs, calendar: calendar) else { return }
                    open(Self.route(next, nowMs: home.site.nowMs, calendar: calendar))
                }
                .frame(height: 300)
                .padding(.horizontal, 16)
                .padding(.top, 16)
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                if let fee = row?.fee {
                    FeeLines(fee: fee)
                        .padding(.horizontal, 20)
                        .padding(.top, 24)
                }
            }
            .padding(.top, 8)
            .padding(.bottom, 24)
            .frame(maxWidth: 640, alignment: .topLeading)
            .frame(maxWidth: .infinity)
        }
        // Always, so a pull refreshes even while it all fits.
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await pull() }
        .background(Theme.ground)
        .navigationTitle(L("Peak hour"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            home.nodes.peaks.watch(shown, as: viewer)
            LaunchClock.mark("first content")
        }
        .onDisappear { home.nodes.peaks.watch(nil, as: viewer) }
        .onChange(of: shown) { _, now in
            scrub.lift()
            home.nodes.peaks.watch(now, as: viewer)
        }
    }

    /// A month of a year opens its peak hours; a day opens the grid that
    /// day, today its live view.
    static func route(_ next: HistoryFocus, nowMs: Double, calendar: Calendar) -> HomeRoute {
        guard case .day(let key) = next else { return .peaks(next) }
        return key == Savings.dayName(nowMs, calendar: calendar) ? .day(.grid) : .history(.grid, next)
    }
}
