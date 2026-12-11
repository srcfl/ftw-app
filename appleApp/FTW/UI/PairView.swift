import FTWKit
import SwiftUI
import PhotosUI

/// Pairing, the first thing anyone sees. Scan, then Face ID. Everything that
/// can fail does so before the passkey prompt.
///
/// A large title the system collapses as the page scrolls, the words above,
/// and one prominent action pinned at the foot, so it is in reach on every
/// iPhone whatever the text size.
struct PairView: View {
    let app: AppModel
    @State private var model: PairModel
    @State private var picture: PhotosPickerItem?

    init(app: AppModel) {
        self.app = app
        _model = State(initialValue: PairModel(app: app, nearby: .forThisPhone()))
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    content
                    AboutLink(app: app)
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 8)
                .frame(maxWidth: 520, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .background(Theme.surface)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.large)
            .safeAreaBar(edge: .bottom) {
                // The foot stops growing at the first accessibility size,
                // as the system's own bars do: at the largest it took more
                // than half the screen and covered the code field. The page
                // above it follows the text size in full.
                VStack(spacing: 8) { actions }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                    .frame(maxWidth: 520)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    .animation(Theme.spring, value: model.stage)
                    .animation(Theme.spring, value: model.nearby.phase)
            }
            .task { model.lookNearby() }
            .onDisappear { model.nearby.stop() }
        }
    }

    /// The box found beside the phone is handing over its link.
    private var nearbyConnecting: Bool {
        if case .connecting = model.nearby.phase { return true }
        return false
    }

    /// A screen reached from a home says what this phone cannot do.
    private var problem: String? { app.recovering ? app.connectHelp : nil }
    private var canDismiss: Bool { app.recovering }

    private var title: String {
        switch model.stage {
        case .scanning: return L("Scan the pairing QR")
        case .enteringCode: return L("Enter pairing code")
        case .pairing: return model.nearby.box != nil ? "" : L("Securing this phone")
        case .demoing: return L("Starting the demo")
        case .intro:
            if model.offeredFingerprint != nil {
                return model.known != nil ? L("Connect to a different box?") : L("Connect this box?")
            }
            // A box found beside the phone carries the headline itself.
            if model.nearby.box != nil { return "" }
            return problem != nil ? L("Get this phone back in") : model.canOpen ? L("Welcome back") : L("Connect FTW")
        }
    }

    @ViewBuilder private var content: some View {
        switch model.stage {
        case .scanning:
            QRScanner { code in Task { await model.pair(code) } }
                .frame(height: 360)
                .clipShape(RoundedRectangle(cornerRadius: Theme.radius))
                .overlay(RoundedRectangle(cornerRadius: 24).strokeBorder(Theme.accentFill, lineWidth: 3).padding(60))
            Hint(L("On the box's page in your browser (where you set FTW up), open Settings → FTW app. Hold the pairing QR inside the frame."))

        case .enteringCode:
            Text(L("Stay on your home Wi-Fi.")).font(.callout)
            Text(L("Box address")).font(.caption).foregroundStyle(Theme.ink2)
            TextField(L("Box address"), text: $model.boxAddress)
                .textFieldStyle(.roundedBorder)
                .textContentType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .accessibilityIdentifier("pair.address")
            Text(L("Pairing code")).font(.caption).foregroundStyle(Theme.ink2)
            TextField(L("Pairing code"), text: $model.code)
                .textFieldStyle(.roundedBorder)
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled()
                .accessibilityIdentifier("pair.code")
            PasteButton(payloadType: String.self) { values in
                if let value = values.first { model.code = value }
            }
            if model.needsPassword {
                SecureField(L("House password"), text: $model.password)
                    .textContentType(.password)
                    .accessibilityIdentifier("pair.password")
            }
            if let message = model.message { Problem(message) }
            if model.codeBusy { ProgressView(L("Connecting to your box")) }
            DisclosureGroup(L("How?")) {
                VStack(alignment: .leading, spacing: 8) {
                    Text(L("On this iPhone, open the box's page in Safari. In Settings → FTW app, choose Use a pairing code. Return here and enter it while on your home Wi-Fi."))
                    Hint(L("Copying the code in Safari includes the box address. You can also paste a full pairing link here."))
                }
                .font(.callout)
                .padding(.top, 6)
            }

        case .pairing:
            if let box = model.nearby.box {
                NearbyHero(box: box, connecting: true, arrived: true)
            } else {
                ProgressView()
            }

        case .demoing:
            Text(L("Loading a simulated home."))
            ProgressView()

        case .intro:
            if let fingerprint = model.offeredFingerprint {
                offer(fingerprint)
            } else {
                intro
            }
        }
    }

    /// The pinned foot: the one prominent action for this step, and its
    /// quiet way out.
    @ViewBuilder private var actions: some View {
        switch model.stage {
        case .enteringCode:
            prominent(L("Connect")) { Task { await model.connectCode() } }
                .disabled(model.codeBusy || model.code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            Button(L("Cancel")) { model.cancel() }.buttonStyle(.quiet)
            termsNote
        case .scanning, .pairing:
            Button(L("Cancel")) { model.cancel() }
                .buttonStyle(.glass)
                .controlSize(.large)
        case .demoing:
            EmptyView()
        case .intro:
            if let fingerprint = model.offeredFingerprint {
                prominent(model.known != nil ? NodeWords.format("Connect %@", fingerprint) : L("Connect this box")) {
                    Task { await model.acceptOffer() }
                }
                Button(L("Not now")) { model.declineOffer() }.buttonStyle(.quiet)
                termsNote
            } else if model.canOpen, let known = model.known {
                prominent(NodeWords.format("Open %@", known.label)) { model.openKnown() }
                Button(L("Scan a new pairing QR")) { model.stage = .scanning }.buttonStyle(.quiet)
                Button(L("Enter pairing code")) { model.enterCode() }.buttonStyle(.quiet)
                // A new QR pairs again, and so accepts the terms again.
                termsNote
            } else if let box = model.nearby.box {
                prominent(L("Connect this box")) { Task { await model.connectNearby() } }
                    .disabled(nearbyConnecting)
                    .id(box.id)
                Button(L("Scan the pairing QR")) { model.stage = .scanning }.buttonStyle(.quiet)
                Button(L("Enter pairing code")) { model.enterCode() }
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("pair.enterCode")
                termsNote
            } else {
                prominent(L("Scan the pairing QR")) { model.stage = .scanning }
                Button(L("Enter pairing code")) { model.enterCode() }
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("pair.enterCode")
                if canDismiss {
                    Button(L("Not now")) { model.dismiss() }.buttonStyle(.quiet)
                }
                termsNote
            }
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
        .accessibilityIdentifier("pair.primary")
    }

    /// A link that arrived from outside, shown with the box it names before
    /// anything trusts it.
    @ViewBuilder private func offer(_ fingerprint: String) -> some View {
        if let known = model.known {
            mono(NodeWords.format("This link points at box %@. Connecting it replaces %@ as the home this app shows and controls. Your key for %@ stays on this phone.", fingerprint, known.label, known.label), fingerprint)
        } else {
            mono(NodeWords.format("This link points at box %@. Only continue if you just opened Settings → FTW app on this box's page and chose Show pairing code.", fingerprint), fingerprint)
        }
        if let message = model.message { Problem(message) }
    }

    /// A sentence with the box's fingerprint set in mono, so it reads
    /// character by character against the box's own page.
    private func mono(_ sentence: String, _ code: String) -> Text {
        var text = AttributedString(sentence)
        if let range = text.range(of: code) { text[range].font = Theme.mono(.callout, weight: .semibold) }
        return Text(text)
    }

    @ViewBuilder private var intro: some View {
        if let problem {
            Text(problem)
        } else if model.canOpen {
            Text(L("Your key is still on this phone. Nothing to set up again."))
        }
        if let message = model.message { Problem(message) }
        if model.appBehind {
            Link(L("Update in the App Store"), destination: Origin.appStoreURL)
                .buttonStyle(.glass)
                .accessibilityIdentifier("pair.appStore")
        }

        if let box = model.nearby.box {
            NearbyHero(box: box, connecting: nearbyConnecting)
                .id(box.id)
                .transition(.scale(scale: 0.92).combined(with: .opacity))
        } else {
            if model.nearby.phase == .looking { NearbyLooking(trouble: model.nearby.trouble) }

            if model.noBoxYet { noBoxYet }

            if model.canOpen {
                Hint(L("Use a new QR from Settings → FTW app if this key no longer works."))
            } else {
                setup
            }

            if problem == nil, !canDismiss, !model.canOpen, app.canDemo {
                demoOffer
            }
        }
    }

    /// For someone who has the app and no FTW: what it runs on, and the
    /// one page that says how to start.
    private var noBoxYet: some View {
        Card {
            Text(L("No FTW yet?")).font(.title3.weight(.semibold))
                .accessibilityAddTraits(.isHeader)
            Text(L("FTW runs on a computer at home: Home Assistant, a Raspberry Pi or another Linux computer."))
                .font(.callout)
                .foregroundStyle(Theme.fgDim)
            Link(L("See how to start"), destination: Origin.startURL)
                .buttonStyle(.glass)
                .controlSize(.large)
                .accessibilityIdentifier("pair.start")
        }
    }

    private var demoOffer: some View {
        Card {
            Kicker(L("Interactive demo"))
            Text(L("See a home running")).font(.title3.weight(.semibold))
            Text(L("Simulated data. Nothing is saved."))
                .foregroundStyle(Theme.fgDim)
            Button(L("Try the live demo")) { model.tryDemo() }
                .buttonStyle(.glass)
                .controlSize(.large)
                .accessibilityIdentifier("pair.demo")
        }
    }

    /// Where the QR is, in one line; the single phone and the rest behind
    /// "How?", in the box's own button names.
    private var setup: some View {
        Card {
            Text(L("Connect your own box")).font(.title3.weight(.semibold))
                .accessibilityAddTraits(.isHeader)
            Text(L("On the box's page in your browser (where you set FTW up), open Settings → FTW app and choose Show pairing code. Scan the QR here."))
                .font(.callout)
            DisclosureGroup(L("How?")) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(L("Only this iPhone? Choose Show pairing code, then Open in FTW on this phone. Or choose Use a pairing code (not shown in Home Assistant) and enter it under Enter pairing code."))
                    Hint(L("The QR code is inside FTW Settings. It is not printed on the Raspberry Pi or its case."))
                    Hint(L("Next, your phone asks for Face ID or Touch ID to protect your FTW key. There is no FTW account or password. If this phone loses its key, a new Settings QR is the way back."))
                    Hint(L("Can't see Show pairing code? Turn on Let the FTW app connect to this box, then choose Save and restart FTW on the box's page."))
                }
                .font(.callout)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.top, 6)
            }
            .font(.footnote.weight(.medium))
            PhotosPicker(L("Choose a picture of the QR"), selection: $picture, matching: .images)
                .buttonStyle(.quiet)
                .accessibilityIdentifier("pair.picture")
                .onChange(of: picture) { _, item in read(item) }
        }
    }
}

extension PairView {
    private func read(_ item: PhotosPickerItem?) {
        guard let item else { return }
        Task {
            let data = try? await item.loadTransferable(type: Data.self)
            picture = nil
            if let link = data.flatMap(PairingImage.link(in:)) {
                await model.pair(link)
            } else {
                model.noCodeFound()
            }
        }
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
