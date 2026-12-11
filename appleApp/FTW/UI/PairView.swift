import FTWKit
import SwiftUI

/// Pairing, the first thing anyone sees. A box is paired one way here: the
/// phone finds a new box beside it over Bluetooth, and one tap connects it.
/// The screen holds the search, the box once found, and nothing about any
/// other way in.
///
/// The one prominent action is pinned at the foot, so it is in reach on
/// every iPhone whatever the text size. The page fits one screen and
/// scrolls only where the largest text makes it taller.
struct PairView: View {
    let app: AppModel
    @State private var model: PairModel

    init(app: AppModel) {
        self.app = app
        _model = State(initialValue: PairModel(app: app, nearby: .forThisPhone()))
    }

    var body: some View {
        NavigationStack {
            GeometryReader { geo in
                ScrollView {
                    VStack(spacing: 16) {
                        if model.noBoxYet {
                            search.padding(.top, Self.headroom(geo.size.height))
                        } else {
                            known
                        }
                        Spacer(minLength: 0)
                        AboutLink(app: app)
                    }
                    .padding(.horizontal, 20)
                    .padding(.bottom, 8)
                    .frame(maxWidth: 520)
                    .frame(maxWidth: .infinity, minHeight: geo.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            .background(Theme.surface)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.large)
            // The search carries its own headline.
            .toolbar(model.noBoxYet ? .hidden : .automatic, for: .navigationBar)
            .safeAreaBar(edge: .bottom) {
                // The foot stops growing at the first accessibility size,
                // as the system's own bars do. The page above it follows
                // the text size in full.
                foot
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                    .frame(maxWidth: 520)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    .animation(Theme.spring, value: model.stage)
                    .animation(Theme.spring, value: model.nearby.phase)
            }
            .task {
                // Bluetooth is the one way in: a pairing link from outside
                // is let go, not offered.
                model.declineOffer()
                model.lookNearby()
            }
            .onDisappear { model.nearby.stop() }
        }
    }

    /// The room above the search: a sixth of the page, less on a short
    /// screen, so the search and a sentence under it still fit.
    private static func headroom(_ height: CGFloat) -> CGFloat {
        max(24, min(height * 0.16, height - 500))
    }

    /// The box found beside the phone is handing over its link, or the link
    /// is pairing.
    private var connecting: Bool {
        if case .connecting = model.nearby.phase { return true }
        return model.stage == .pairing
    }

    /// A screen reached from a home says what this phone cannot do.
    private var problem: String? { app.recovering ? app.connectHelp : nil }

    /// A phone with a home has a title; the search needs none.
    private var title: String {
        if model.noBoxYet { return "" }
        return problem != nil ? L("Get this phone back in") : model.canOpen ? L("Welcome back") : L("Connect FTW")
    }

    /// The search and what it found, and under it whatever went wrong.
    private var search: some View {
        VStack(spacing: 16) {
            NearbyStage(
                box: model.nearby.box,
                looking: model.nearby.phase != .nothing,
                connecting: connecting,
                trouble: model.nearby.trouble
            )
            if let message = model.message {
                Problem(message).multilineTextAlignment(.center)
            }
            appStore
        }
    }

    /// A phone that holds a home: what it cannot do, or that nothing needs
    /// setting up again.
    private var known: some View {
        VStack(alignment: .leading, spacing: 16) {
            if let problem {
                Text(problem)
            } else if model.canOpen {
                Text(L("Your key is still on this phone. Nothing to set up again."))
            }
            if let message = model.message { Problem(message) }
            appStore
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// A box newer than this app sends its owner to the store.
    @ViewBuilder private var appStore: some View {
        if model.appBehind {
            Link(L("Update in the App Store"), destination: Origin.appStoreURL)
                .buttonStyle(.glass)
                .accessibilityIdentifier("pair.appStore")
        }
    }

    /// The pinned foot: the one action for this moment. While the phone
    /// has no home it keeps the room of its tallest state, so the page
    /// above never moves when a box comes on show.
    @ViewBuilder private var foot: some View {
        if model.noBoxYet {
            VStack(spacing: 8) {
                prominent(L("Connect this box")) {}
                termsNote
            }
            .hidden()
            .accessibilityHidden(true)
            .overlay(alignment: .top) {
                VStack(spacing: 8) { searchActions }
            }
        } else {
            VStack(spacing: 8) { knownActions }
        }
    }

    @ViewBuilder private var searchActions: some View {
        if model.stage == .pairing {
            Button(L("Cancel")) { model.cancel() }
                .buttonStyle(.glass)
                .controlSize(.large)
        } else if let box = model.nearby.box {
            prominent(L("Connect this box")) { Task { await model.connectNearby() } }
                .disabled(connecting)
                .id(box.id)
                .accessibilityIdentifier("pair.primary")
            termsNote
        } else if model.nearby.phase == .nothing, model.nearby.trouble == nil {
            prominent(L("Look again")) { model.lookAgain() }
                .accessibilityIdentifier("pair.again")
        }
    }

    @ViewBuilder private var knownActions: some View {
        if model.canOpen, let known = model.known {
            prominent(NodeWords.format("Open %@", known.label)) { model.openKnown() }
                .accessibilityIdentifier("pair.primary")
        } else if app.recovering {
            Button(L("Not now")) { model.dismiss() }.buttonStyle(.quiet)
        }
    }

    /// Pairing accepts the FTW Cloud terms; a tap opens them.
    private var termsNote: some View {
        Link(CloudWords.text(CloudConsent.pairingNote), destination: Origin.termsURL())
            .font(.footnote)
            .foregroundStyle(Theme.fgDim)
            .multilineTextAlignment(.center)
    }

    private func prominent(_ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.body.weight(.semibold))
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.glassProminent)
        .controlSize(.large)
        .tint(Theme.accentFill)
        .foregroundStyle(Theme.onAccent)
    }
}

struct Title: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .font(.largeTitle.weight(.bold))
            .foregroundStyle(Theme.fg)
            .fixedSize(horizontal: false, vertical: true)
    }
}

struct Problem: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(Theme.alarm)
            .fixedSize(horizontal: false, vertical: true)
    }
}
