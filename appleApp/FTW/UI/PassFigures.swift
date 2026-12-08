import FTWKit
import SwiftUI

/// The three figures for the pass a tap chose, in Now's pass card and under
/// the plan: when it runs, what it does to the level, and the price it
/// meets. Each a mono title, a figure and a line, with space between them
/// and no borders. The first title takes the pass's colour; a plan that is
/// old reads in ink3. It swaps with the pass, with no animation, so a tap
/// answers at once. Where the three do not fit side by side, as at the
/// largest text sizes, they stand one under another rather than end in "…".
struct PassFigures: View, Equatable {
    let pass: PlanPass
    var grey = false
    /// The battery's level now, where a run under way starts from.
    var levelNow: Double?
    @ScaledMetric(relativeTo: .title3) private var figure: CGFloat = 21

    nonisolated static func == (a: Self, b: Self) -> Bool { a.pass == b.pass && a.grey == b.grey && a.levelNow == b.levelNow }

    var body: some View {
        let figures = Array(pass.figures(levelNow: levelNow).enumerated())
        let grey = self.grey
        let size = figure
        // Each closure makes a view and nothing more, as `Legend` explains.
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .top, spacing: 12) {
                ForEach(figures, id: \.offset) { @Sendable i, f in
                    PassFigure(figure: f, grey: grey, size: size, trailing: i == 2, fill: true)
                }
            }
            VStack(alignment: .leading, spacing: 12) {
                ForEach(figures, id: \.offset) { @Sendable _, f in
                    PassFigure(figure: f, grey: grey, size: size, trailing: false, fill: false)
                }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(pass.spoken)
    }
}

/// One of `PassFigures`: a mono title, a figure and a line.
private struct PassFigure: View {
    let figure: PlanPass.Figure
    let grey: Bool
    let size: CGFloat
    let trailing: Bool
    /// As wide as the row lets it, at its side of the row.
    let fill: Bool

    var body: some View {
        if fill {
            column.frame(maxWidth: .infinity, alignment: trailing ? .trailing : .leading)
        } else {
            column
        }
    }

    private var column: some View {
        VStack(alignment: trailing ? .trailing : .leading, spacing: 1) {
            Text(figure.title)
                .font(Theme.mono())
                .tracking(0.5)
                .foregroundStyle(grey ? Theme.ink3 : tint(figure.tint))
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            Text(figure.value)
                .font(Theme.figure(size))
                .foregroundStyle(grey ? Theme.ink3 : Theme.ink)
                .minimumScaleFactor(0.7)
            Text(figure.sub)
                .font(.caption)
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

/// The figures with the battery's level now. Only this reads the site, so
/// a reading redraws the figures, and only when the whole percent moves.
struct LevelNowFigures: View {
    let pass: PlanPass
    var grey = false
    var site: SiteModel?

    var body: some View {
        PassFigures(pass: pass, grey: grey, levelNow: site?.socPercent)
            .equatable()
    }
}
