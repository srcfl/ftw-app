import FTWKit
import SwiftUI

/// Help, the one way to it (Fredrik, 1 Dec 2026: support is community
/// support and nothing else). First the owner's own AI assistant, which can
/// read the box; then the FTW community on Discord. In Settings and in
/// About FTW, which pairing reaches too.
///
/// On an owner's phone whose box takes assistants, the first row opens
/// Access, where they are let in and listed. Anywhere else it opens the
/// start page's steps for connecting one. Discord is ftw.energy's address,
/// which redirects to the current invite.
struct HelpSection: View {
    let app: AppModel
    let access: AccessModel?

    var body: some View {
        Section {
            if let access, access.available {
                NavigationLink { AccessView(app: app, access: access) } label: { assistant }
                    .accessibilityIdentifier("help.assistant")
            } else {
                Link(destination: Origin.assistantURL()) { assistant.foregroundStyle(Theme.ink) }
                    .accessibilityIdentifier("help.assistant")
            }
            Link(destination: Origin.discordURL()) {
                Label(AboutWords.text("Ask the community on Discord"), systemImage: "bubble.left.and.bubble.right")
                    .foregroundStyle(Theme.ink)
            }
            .accessibilityIdentifier("help.discord")
        } header: {
            Text(AboutWords.text("Help"))
        } footer: {
            Text(AboutWords.text("Start here for setup, device connections, settings and troubleshooting."))
        }
    }

    private var assistant: some View {
        Label(AboutWords.text("Ask your assistant first"), systemImage: "sparkles")
    }
}
