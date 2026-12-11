import FTWKit
import SwiftUI

/// How Plan and Charging draw the plan ahead: round on a clock, or
/// straight in a chart (Fredrik, 8 Dec 2026). The clock comes first; the
/// chart is one tap away in the bar, and the phone keeps each page's
/// choice.
enum PlanStyle: String, CaseIterable {
    case dial, lanes

    /// Plan's choice. `-FTWPlanStyle lanes` at launch holds it, for
    /// screenshots and tests.
    static let planKey = "FTWPlanStyle"
    /// Charging's choice. `-FTWCarStyle lanes` at launch holds it.
    static let carKey = "FTWCarStyle"

    var label: String {
        switch self {
        case .dial: return L("Clock")
        case .lanes: return L("Chart")
        }
    }

    var symbol: String {
        switch self {
        case .dial: return "circle.dashed"
        case .lanes: return "chart.bar.xaxis"
        }
    }
}

/// The switch in the bar's trailing corner: the clock or the chart.
struct PlanStylePicker: View {
    @Binding var style: PlanStyle
    let id: String

    var body: some View {
        Picker(L("Show the plan as"), selection: $style.animation(.easeInOut(duration: 0.25))) {
            ForEach(PlanStyle.allCases, id: \.self) { s in
                Image(systemName: s.symbol)
                    .accessibilityLabel(s.label)
                    .tag(s)
            }
        }
        .pickerStyle(.segmented)
        .haptic(.selection, trigger: style)
        .fixedSize()
        .accessibilityIdentifier(id)
    }
}

/// A page that fits one screen (Fredrik, 8 Dec 2026): a picture over a
/// foot. The foot takes its own height and the picture the rest, centred
/// in it. Where that leaves the picture less than `least`, or less than
/// the picture itself needs, the picture keeps that and the page grows
/// past the screen, so it scrolls. The foot is offered the height the
/// picture leaves, so a foot with a shorter form can choose it; a foot of
/// one form holds its own height (`fixedSize`). With no room, as at the
/// largest text sizes, it is a plain column that scrolls.
struct FitColumn: Layout {
    /// The height to fit, or nil to stack.
    var room: CGFloat?
    /// The least the picture takes before the page scrolls.
    var least: CGFloat
    var spacing: CGFloat = 12

    /// The room a page fits: its height less its padding, and none at the
    /// accessibility sizes, where the words need the scroll.
    static func room(_ height: CGFloat, inset: CGFloat, typeSize: DynamicTypeSize) -> CGFloat? {
        guard height > 0, !typeSize.isAccessibilitySize else { return nil }
        return height - 2 * inset
    }

    /// A tab's scroll view's height: it starts under the bar and ends over
    /// the tab menu, which `tabRoom()` keeps clear.
    static func height(_ geo: GeometryProxy) -> CGFloat {
        geo.size.height
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let (picture, foot) = sizes(width: proposal.width, subviews)
        let width = proposal.width ?? max(picture.width, foot.width)
        return CGSize(width: width, height: max(room ?? 0, picture.height + spacing + foot.height))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard subviews.count == 2 else { return }
        let (picture, foot) = sizes(width: bounds.width, subviews)
        let above = bounds.height - foot.height - spacing
        let top = bounds.minY + max(0, (above - picture.height) / 2)
        subviews[0].place(at: CGPoint(x: bounds.minX, y: top), anchor: .topLeading, proposal: ProposedViewSize(width: bounds.width, height: picture.height))
        subviews[1].place(at: CGPoint(x: bounds.minX, y: bounds.maxY - foot.height), anchor: .topLeading, proposal: ProposedViewSize(width: bounds.width, height: foot.height))
    }

    private func sizes(width: CGFloat?, _ subviews: Subviews) -> (picture: CGSize, foot: CGSize) {
        guard subviews.count == 2 else { return (.zero, .zero) }
        guard let room else {
            let foot = subviews[1].sizeThatFits(ProposedViewSize(width: width, height: nil))
            return (subviews[0].sizeThatFits(ProposedViewSize(width: width, height: nil)), foot)
        }
        let floor = max(least, subviews[0].sizeThatFits(ProposedViewSize(width: width, height: 0)).height)
        let foot = subviews[1].sizeThatFits(ProposedViewSize(width: width, height: max(0, room - floor - spacing)))
        let picture = subviews[0].sizeThatFits(ProposedViewSize(width: width, height: max(floor, room - foot.height - spacing)))
        return (picture, foot)
    }
}
