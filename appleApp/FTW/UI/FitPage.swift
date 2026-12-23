import SwiftUI

/// A page laid out to fit the screen. It holds still there; a page too tall
/// for the screen scrolls. The page reads the outer geometry, so a size it
/// takes from the screen is the same as without the scroll view.
struct FitPage<Content: View>: View {
    @ViewBuilder let content: (GeometryProxy) -> Content

    var body: some View {
        GeometryReader { geo in
            ScrollView {
                AtLeast(height: geo.size.height) { content(geo) }
                    .frame(width: geo.size.width)
            }
            .topOnEntry()
        }
    }
}

/// Its one view at the height given, or at the height it takes there where
/// that is more. A page too tall for the screen then scrolls from its top,
/// where before it overflowed both ways and its head could not be reached.
/// The view is measured once, at the height it is then placed at, so a
/// page that fits is laid out once; measured at no height first, every
/// page was laid out twice as it opened.
private struct AtLeast: Layout {
    let height: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let view = subviews.first else { return .zero }
        let taken = view.sizeThatFits(ProposedViewSize(width: proposal.width, height: height)).height
        return CGSize(width: proposal.width ?? 0, height: max(height, taken))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(at: bounds.origin, proposal: ProposedViewSize(width: bounds.width, height: bounds.height))
    }
}
