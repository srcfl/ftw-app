import SwiftUI

/// A page laid out to fit the screen that a pull still refreshes (Fredrik,
/// 30 Nov 2026: "när man drar nedåt i appen så vill jag att det ska tydligt
/// visas att den uppdaterar som i alla andra appar"). The page sits in a
/// scroll view exactly its own size, so it lays out as before and moves
/// only under a pull, when the system's spinner shows above it. The pull
/// is the one its tab sets (`\.pull`). The page reads the outer geometry,
/// so a size it takes from the screen is the same as without the scroll
/// view.
struct PullPage<Content: View>: View {
    @ViewBuilder let content: (GeometryProxy) -> Content
    @Environment(\.pull) private var pull

    var body: some View {
        GeometryReader { geo in
            ScrollView {
                AtLeast(height: geo.size.height) { content(geo) }
                    .frame(width: geo.size.width)
            }
            .scrollBounceBehavior(.always, axes: .vertical)
            .refreshable { await pull() }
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

/// The same pull for a page that scrolls, at the accessibility sizes.
struct PullScroll<Content: View>: View {
    @ViewBuilder let content: Content
    @Environment(\.pull) private var pull

    var body: some View {
        ScrollView { content }
            .scrollBounceBehavior(.always, axes: .vertical)
            .refreshable { await pull() }
            .topOnEntry()
    }
}
