import FTWKit
import SwiftUI

/// Charging's chart, the other way to see the plan ahead beside the car's
/// clock (Fredrik, 8 Dec 2026): the car on the same timeline as its node,
/// what it charged from the box's hourly ledger, the live charge at now,
/// and the plan's charging after it as ghost bars. It opens on the six
/// hours behind and the eighteen ahead, following now, since the night's
/// charge is what the page is for; drag, pinch and hold read across all
/// three. Under it, the plan in one sentence. It takes the height the page
/// gives it.
struct CarChart: View {
    let lp: Loadpoint
    let home: HomeModels
    @State private var scrub = ScrubModel()
    @State private var text = PeriodText()
    @State private var window = CarChart.opening(nowMs: Date().timeIntervalSince1970 * 1000)
    @Environment(\.dynamicTypeSize) private var typeSize

    static func opening(nowMs: Double) -> TimelineWindow {
        TimelineWindow(nowMs: nowMs, spanMs: 24 * 3_600_000, nowAt: 0.25)
    }

    /// The window as the view opened, following now.
    private var atOpening: Bool { window.nowFraction == 0.25 && window.spanMs == 24 * 3_600_000 }

    var body: some View {
        let model = home.loadpoints
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Kicker(TimelineLabel.window(window.following(nowMs: home.site.nowMs, clock: .of(.current)), nowMs: home.site.minuteMs, clock: .of(.current)))
                Spacer(minLength: 8)
                if !atOpening {
                    Button {
                        withAnimation(Theme.spring) { window = Self.opening(nowMs: home.site.nowMs) }
                    } label: {
                        Label(L("Now"), systemImage: "arrow.uturn.backward")
                    }
                    .font(.footnote.weight(.semibold))
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("car.timeline.today")
                }
            }
            .padding(.horizontal, 4)
            TimelineChartArea(site: home.site, node: .car, home: home, scrub: scrub, window: $window, series: [.car], text: text)
                .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                .frame(minHeight: 160, maxHeight: .infinity)
            ZStack(alignment: .topLeading) {
                Text(verbatim: "\n")
                Text(PlanText.car(model.windows[lp.id] ?? lp.planWindows, nowMs: home.site.minuteMs, zone: model.zone))
                    .accessibilityIdentifier("car.plan.line")
            }
            .font(.subheadline)
            .foregroundStyle(Theme.ink2)
            .lineLimit(typeSize.isAccessibilitySize ? 5 : 2, reservesSpace: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .transaction { $0.animation = nil }
            .padding(.horizontal, 4)
        }
        .accessibilityIdentifier("car.chart")
    }
}
