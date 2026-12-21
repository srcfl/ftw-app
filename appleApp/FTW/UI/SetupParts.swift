import FTWKit
import SwiftUI

extension AppModel {
    /// The box's guide for this home, where its first devices are added:
    /// at the address pairing kept, or `ftw.local` when it kept none, as
    /// Bluetooth setup does.
    func boxSetupPage(of site: SiteModel) -> URL? {
        URL(string: BoxPage.setup(hint: site.siteId.flatMap { sites.get($0)?.lanHint }))
    }

    /// The devices step of the box's guide, where a new device is added.
    func boxDevicesPage(of site: SiteModel) -> URL? {
        URL(string: BoxPage.devices(hint: site.siteId.flatMap { sites.get($0)?.lanHint }))
    }
}

/// A step of the setup: its headline, its one part, and the actions at the
/// foot.
struct SetupPage<Content: View, Foot: View>: View {
    let title: String
    var middle = false
    @ViewBuilder let content: Content
    @ViewBuilder let foot: Foot

    var body: some View {
        NavigationStack {
            GeometryReader { geo in
                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        Text(title)
                            .font(.largeTitle.weight(.bold))
                            .foregroundStyle(Theme.fg)
                            .accessibilityAddTraits(.isHeader)
                        if middle { Spacer(minLength: 0) }
                        content
                        if middle {
                            Spacer(minLength: 0)
                            // The headline's height again, so the middle is
                            // the page's and not what is left under it.
                            Color.clear.frame(height: 64)
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 24)
                    .frame(maxWidth: 520)
                    .frame(maxWidth: .infinity, minHeight: geo.size.height, alignment: .top)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            .background(Theme.surface)
            .safeAreaBar(edge: .bottom) {
                // The actions swap at once: two sets never cross on the bar.
                VStack(spacing: 8) { foot }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                    .frame(maxWidth: 520)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            }
        }
    }
}

/// The one prominent action of a setup step.
struct SetupButton: View {
    let label: String
    let action: () -> Void

    init(_ label: String, _ action: @escaping () -> Void) {
        self.label = label
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.body.weight(.semibold))
                .frame(maxWidth: .infinity)
                .contentTransition(.opacity)
        }
        .buttonStyle(.glassProminent)
        .controlSize(.large)
        .tint(Theme.accentFill)
        .foregroundStyle(Theme.onAccent)
    }
}
