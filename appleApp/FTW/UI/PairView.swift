import FTWKit
import SwiftUI

/// Pairing, the first thing anyone sees. It opens as a start screen: the
/// mark, alive, and one button under it, Discover FTW box, in the middle of
/// the screen; nothing looks before the owner taps it. Then
/// iOS's card finds a new box beside the phone and pairs with it over
/// Bluetooth, and the box it hands over connects without another tap; the
/// card's Set Up was the owner's yes. A look that ends with no box comes
/// back to the start screen. A box with no network gets one first: the
/// iPhone's Wi-Fi, one typed, or a cable.
///
/// Discover is for a new box. One that is already set up, in Home Assistant
/// or Docker, from before Bluetooth or on another phone, comes in by its QR:
/// one row further down leads to the camera, and from there to the typed
/// code, a pasted link and a picture (`PairByCode.swift`). A link the iPhone
/// Camera opened asks first, "Connect this box?", and then for Face ID.
///
/// Where the owner chooses and nothing is under way (the network step, a
/// box that stopped, a look Bluetooth cannot make) Back stands at the top's
/// leading edge: from the typed network to the choices, and from there to
/// the start. What is under way has Cancel at the foot, or is over in a
/// moment.
///
/// The one prominent action is pinned at the foot, so it is in reach on
/// every iPhone whatever the text size. The page fits one screen and
/// scrolls only where the largest text makes it taller.
struct PairView: View {
    let app: AppModel
    @State private var model: PairModel
    @FocusState private var typing: PairModel.NetworkField?
    /// The Wi-Fi password shows as typed, so a slip is seen before the box
    /// tries it; the eye hides it.
    @State private var hidePassword = false

    init(app: AppModel) {
        self.app = app
        _model = State(initialValue: PairModel(app: app, nearby: .forThisPhone()))
    }

    var body: some View {
        NavigationStack {
            GeometryReader { geo in
                ScrollView {
                    VStack(spacing: 16) {
                        switch page {
                        case .scan:
                            PairScan(model: model, room: CGSize(width: geo.size.width - 40, height: geo.size.height - Self.underBack - 8))
                                .padding(.top, Self.underBack)
                                .transition(.opacity)
                        case .code:
                            PairCode(model: model, connect: connectCode)
                                .padding(.top, Self.underBack)
                                .transition(.opacity)
                        case .search:
                            search
                                .padding(.top, typingNetwork ? 8 : start ? Self.centred(geo.size.height) : Self.headroom(geo.size.height))
                                // The mark glides up as iOS's card rises,
                                // and back to the middle when it closes.
                                .animation(Theme.spring, value: start)
                                .transition(.opacity)
                        case .known:
                            known
                        }
                        Spacer(minLength: 0)
                        // With the keyboard up the page is short, and this
                        // row would lie under the action above the keys.
                        // The start has it at its foot, and a link asks one
                        // question alone.
                        if page == .known || page == .search && !typingNetwork && !start && chapter != .offer { AboutLink(app: app) }
                    }
                    .padding(.horizontal, 20)
                    .padding(.bottom, 8)
                    .frame(maxWidth: 520)
                    .frame(maxWidth: .infinity, minHeight: geo.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            .background(Theme.surface)
            // Back stands where iOS has it, at the top's leading edge, while
            // the owner chooses and nothing is under way.
            .overlay(alignment: .topLeading) {
                if page != .known, model.back != nil {
                    Button {
                        typing = nil
                        withAnimation(.easeOut(duration: 0.25)) { model.goBack() }
                    } label: {
                        Image(systemName: "chevron.left")
                            .font(.body.weight(.semibold))
                            .frame(width: 30, height: 30)
                    }
                    .buttonStyle(.glass)
                    .buttonBorderShape(.circle)
                    .padding(.leading, 16)
                    .padding(.top, 6)
                    .accessibilityLabel(L("Back"))
                    .accessibilityIdentifier("pair.back")
                    .transition(.opacity)
                }
            }
            .animation(.easeOut(duration: 0.2), value: model.back)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.large)
            // The search carries its own headline.
            .toolbar(page == .known ? .automatic : .hidden, for: .navigationBar)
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
                    .animation(Theme.spring, value: model.typingNetwork)
            }
            .task {
                // Nothing looks before Discover. A link from outside stands
                // here as an offer, and pairs nothing before its own yes.
                NearbyTrace.say("pair: \(chapter == .offer ? "a link, waiting for Connect" : "start screen, waiting for Discover") (phase \(model.nearby.phase))")
                #if DEBUG
                // `-FTWPairScan YES` opens on the camera, for a screenshot
                // of it on a phone nobody taps.
                if UserDefaults.standard.bool(forKey: "FTWPairScan"), chapter == .start { model.scan() }
                #endif
            }
            // A look that saw no box, or a card closed, is the start again.
            .onChange(of: model.nearby.phase) { _, now in
                if now == .nothing { model.lookEnded() }
            }
            .onChange(of: model.nearby.box?.id) { _, found in
                if found != nil { Task { await model.connectFoundBox() } }
            }
            .onDisappear { model.nearby.stop() }
        }
    }

    /// What stands on the page.
    private enum Page { case search, scan, code, known }

    private var page: Page {
        switch model.stage {
        case .scanning: return .scan
        case .enteringCode: return .code
        default:
            // A link, and the passkey it leads to, look the same on a phone
            // that has a home already.
            return model.noBoxYet || chapter == .offer || chapter == .securing ? .search : .known
        }
    }

    /// Back stands above the camera and the code, so their words start
    /// under it.
    private static let underBack: CGFloat = 52

    /// The room above the start: the mark and its button stand in the
    /// middle of the room over the foot.
    private static func centred(_ height: CGFloat) -> CGFloat {
        // What the eye sees is the ring (127 points across, 58 below the
        // mark's top), the gap under it, the button and the terms under
        // that: 258 points in all.
        max(0, (height - 258) / 2 - 58)
    }

    /// The room above the search: a sixth of the page, less on a short
    /// screen, so the search and a sentence under it still fit.
    private static func headroom(_ height: CGFloat) -> CGFloat {
        max(24, min(height * 0.16, height - 500))
    }

    /// Where the setup is: each chapter has its own headline and line.
    private var chapter: PairModel.Chapter { model.chapter }

    /// Something is under way that the owner waits for: the mark's point
    /// travels its ring.
    private var connecting: Bool {
        switch chapter {
        case .asking, .joining, .securing: true
        default: false
        }
    }

    /// The box needs a network first, and the owner is choosing how.
    private var needsNetwork: Bool { chapter == .network }

    /// Nothing looks: before the owner asked, or after a look with no box.
    private var start: Bool { chapter == .start }

    /// The owner types a network: the form needs the room.
    private var typingNetwork: Bool { needsNetwork && (model.typingNetwork || !model.nearby.canShare) }

    /// The headline over the box's name.
    private var headline: String {
        switch chapter {
        case .network, .asking: L("Connect your box to Wi-Fi")
        case .joining(let cable): cable ? L("Plug in a network cable") : L("Joining Wi-Fi…")
        case .online(let how): how == .cable ? L("Connected by cable") : L("Connected to Wi-Fi")
        case .securing: L("Secure your box")
        case .connected: L("Your box is connected")
        case .offer:
            model.offersKnownBox ? L("Connect this box again?") : model.known != nil ? L("Connect to a different box?") : L("Connect this box?")
        case .start, .looking, .found, .waiting: L("FTW box found")
        }
    }

    /// The line under the box's name: what happens now.
    private var note: String? {
        switch chapter {
        case .found: L("Paired with this iPhone.")
        case .network: typingNetwork ? L("Type the network's name and its password.") : L("Share this iPhone's Wi-Fi with it.")
        // Answered, and iOS has not said how: nothing is asked for twice.
        case .asking: model.nearby.answered ? L("One moment…") : L("Share this iPhone's Wi-Fi with it.")
        case .joining(let cable): cable ? L("The box connects by itself.") : L("This takes a few seconds.")
        // A box that cannot reach FTW Cloud yet is waited for, and said so.
        case .securing: model.reachingCloud ? L("Waiting for your box to reach FTW Cloud…") : L("A passkey lets only this iPhone in.")
        // A box that stopped says why in the sentence under it.
        case .waiting: model.message == nil ? L("Ready to connect.") : nil
        case .offer: offer
        case .start, .looking, .online, .connected: nil
        }
    }

    /// What the link would do. It names no box: six characters of a key are
    /// on no label and no page of the box, so there is nothing to check them
    /// against.
    private var offer: String {
        guard let known = model.known else {
            return L("Only continue if you asked for this link: from your assistant, or under Settings → FTW app on this box's page.")
        }
        return model.offersKnownBox
            ? L("This link is for the box this phone already has. Connect it again if the phone no longer gets in.")
            : NodeWords.format("This link points at a different box. Connecting it replaces %@ as the home this app shows and controls. Your key for %@ stays on this phone.", known.label, known.label)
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
                looking: model.nearby.phase == .looking,
                reaching: model.nearby.reaching,
                connecting: connecting,
                trouble: model.nearby.trouble,
                note: note,
                compact: typingNetwork,
                discover: {
                    NearbyTrace.say("pair: Discover tapped")
                    model.lookNearby()
                },
                title: headline,
                // The first tap is where the terms are accepted.
                terms: (CloudWords.text(CloudConsent.pairingNote), Origin.termsURL()),
                linked: model.nearby.box == nil && (chapter == .offer || chapter == .securing)
            )
            // What went wrong sits under the box's words, above the choices.
            if let message = model.message {
                Problem(message).multilineTextAlignment(.center)
            }
            if needsNetwork {
                network
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
            }
            // The box is online and FTW Cloud is not in reach from there:
            // another network may be.
            if chapter == .waiting, model.cloudUnreachable {
                Button(L("Choose another network")) { model.chooseAnotherNetwork() }
                    .buttonStyle(.quiet)
                    .font(.callout)
                    .accessibilityIdentifier("pair.otherNetwork")
            }
            appStore
        }
    }

    /// The ways to give the box a network besides the one at the foot: the
    /// form for a typed network, and the other choices.
    @ViewBuilder private var network: some View {
        VStack(spacing: 14) {
            if typingNetwork {
                VStack(spacing: 0) {
                    TextField(L("Network name"), text: $model.wifiName)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .textContentType(.none)
                        .submitLabel(.next)
                        .focused($typing, equals: .name)
                        .onSubmit { typing = .password }
                        // A name longer than Wi-Fi has room for stops here.
                        .onChange(of: model.wifiName) { _, now in
                            let fits = NearbyNetwork.clipped(now)
                            if fits != now { model.wifiName = fits }
                        }
                        .padding(14)
                        .accessibilityIdentifier("pair.wifiName")
                    Divider().overlay(Theme.line)
                    HStack(spacing: 8) {
                        // A plain field: a network's password is not a
                        // login, and iOS would offer to save it as one.
                        Group {
                            if hidePassword {
                                SecureField(L("Wi-Fi password"), text: $model.wifiPassword)
                            } else {
                                TextField(L("Wi-Fi password"), text: $model.wifiPassword)
                            }
                        }
                        .textContentType(.none)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        // A Wi-Fi password is plain characters: this keyboard
                        // has no emoji. A Swedish one still has å, ä and ö,
                        // and the model says they do not fit.
                        .keyboardType(.asciiCapable)
                        .privacySensitive()
                        .submitLabel(.join)
                        .focused($typing, equals: .password)
                        .onSubmit { joinTyped() }
                        .accessibilityIdentifier("pair.wifiPassword")
                        Button {
                            hidePassword.toggle()
                        } label: {
                            Image(systemName: hidePassword ? "eye" : "eye.slash")
                                .foregroundStyle(Theme.fgDim)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(hidePassword ? L("Show password") : L("Hide password"))
                    }
                    .padding(14)
                }
                .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: Theme.radius))
                .overlay(RoundedRectangle(cornerRadius: Theme.radius).stroke(Theme.line))
                // The cursor goes to the field the last try's fault is in:
                // at once when the form stayed, and as it comes back after
                // the box tried the network.
                .onAppear {
                    if let field = model.faultyField {
                        typing = field
                    } else if model.wifiName.isEmpty {
                        typing = .name
                    }
                }
                .onChange(of: model.faultyField) { _, field in
                    if let field { typing = field }
                }
                if model.offersHidden {
                    Button(L("Try as a hidden network")) {
                        typing = nil
                        Task { await model.joinTypedNetwork(hidden: true) }
                    }
                    .buttonStyle(.quiet)
                    .font(.callout)
                    .accessibilityIdentifier("pair.hidden")
                }
            }
            HStack(spacing: 20) {
                if typingNetwork {
                    if model.nearby.canShare {
                        Button(L("Share this iPhone's Wi-Fi")) { Task { await model.shareWifi() } }
                            .accessibilityIdentifier("pair.shareInstead")
                    }
                } else {
                    Button(L("Type a network")) { model.typingNetwork = true }
                        .accessibilityIdentifier("pair.typeWifi")
                }
                Button(L("Use a cable")) { Task { await model.useCable() } }
                    .accessibilityIdentifier("pair.cable")
            }
            .buttonStyle(.quiet)
            .font(.callout)
        }
    }

    private func joinTyped() {
        guard model.canJoinTyped else { return }
        typing = nil
        Task { await model.joinTypedNetwork() }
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
        if page == .scan {
            PairScanWays(model: model)
        } else if page == .code {
            VStack(spacing: 8) {
                prominent(model.codeBusy ? L("Connecting to your box…") : L("Connect"), connectCode)
                    .disabled(model.codeBusy || model.code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("pair.connectCode")
            }
        } else if chapter == .offer {
            VStack(spacing: 8) {
                prominent(L("Connect this box")) { Task { await model.acceptOffer() } }
                    .accessibilityIdentifier("pair.primary")
                Button(L("Not now")) { model.declineOffer() }
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("pair.notNow")
                termsNote
            }
        } else if model.noBoxYet, start {
            startFoot
        } else if page == .search {
            VStack(spacing: 8) {
                prominent(L("Connect this box")) {}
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
        switch chapter {
        // Waiting for the box to reach FTW Cloud can be stopped. Once the
        // passkey is made the box has its owner, and nothing stops.
        case .securing where model.reachingCloud:
            Button(L("Cancel")) { model.stopSecuring() }
                .buttonStyle(.glass)
                .controlSize(.large)
                .accessibilityIdentifier("pair.stopSecuring")
        case .joining:
            Button(L("Cancel")) { model.stopWaiting() }
                .buttonStyle(.glass)
                .controlSize(.large)
                .accessibilityIdentifier("pair.stopWaiting")
        case .network:
            if typingNetwork {
                prominent(L("Join this network")) { joinTyped() }
                    .disabled(!model.canJoinTyped)
                    .accessibilityIdentifier("pair.joinWifi")
            } else {
                prominent(L("Share Wi-Fi")) { Task { await model.shareWifi() } }
                    .accessibilityIdentifier("pair.shareWifi")
            }
        case .waiting:
            // The box went on by itself and stopped: Connect tries again.
            if let box = model.nearby.box {
                prominent(L("Connect this box")) { Task { await model.connectNearby() } }
                    .id(box.id)
                    .accessibilityIdentifier("pair.primary")
            }
        default:
            EmptyView()
        }
    }

    /// Under Discover: the way in for a box that is already set up, a row as
    /// wide as the page so nobody who has one misses it. Then the way in
    /// without a box, a home that runs in the app, for the curious and for
    /// the stores' reviewers; and About.
    private var startFoot: some View {
        VStack(spacing: 4) {
            PairWays {
                Button {
                    NearbyTrace.say("pair: Scan the QR code tapped")
                    withAnimation(.easeOut(duration: 0.25)) { model.scan() }
                } label: {
                    PairWayLabel(symbol: "qrcode.viewfinder", title: L("Already have a box?"), detail: L("Scan the QR code"))
                }
                .buttonStyle(PairWayStyle())
                .accessibilityIdentifier("pair.scan")
            }
            .padding(.bottom, 6)
            // Over an open home, or the demo itself, Back is the way out.
            if !app.pairingAnother {
                Button(L("Try the live demo")) { model.tryDemo() }
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink2)
                    .frame(minHeight: 44)
                    .contentShape(.rect)
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("pair.demo")
            }
            AboutLink(app: app)
        }
    }

    private func connectCode() {
        guard !model.codeBusy, !model.code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        Task { await model.connectCode() }
    }

    /// Pairing accepts the FTW Cloud terms; a tap opens them.
    private var termsNote: some View {
        Link(CloudWords.text(CloudConsent.pairingNote), destination: Origin.termsURL())
            .font(.footnote)
            .foregroundStyle(Theme.fgDim)
            .multilineTextAlignment(.center)
            .accessibilityIdentifier("pair.terms")
    }

    @ViewBuilder private var knownActions: some View {
        if model.canOpen, let known = model.known {
            prominent(NodeWords.format("Open %@", known.label)) { model.openKnown() }
                .accessibilityIdentifier("pair.primary")
            Button(L("Scan a new QR code")) { model.scan() }
                .buttonStyle(.quiet)
                .accessibilityIdentifier("pair.scan")
        } else {
            // A phone its box no longer lets in: a new QR is the way back.
            prominent(L("Scan a new QR code")) { model.scan() }
                .accessibilityIdentifier("pair.scan")
            if app.recovering {
                Button(L("Not now")) { model.dismiss() }
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("pair.notNow")
            }
        }
        termsNote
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
