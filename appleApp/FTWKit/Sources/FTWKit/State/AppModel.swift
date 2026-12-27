import Foundation
import FTWShared
import Observation

/// Every model one home's screens read, built once per home and kept while
/// tabs switch, so a second visit is instant and keeps its state.
@MainActor
public final class HomeModels {
    public let site: SiteModel
    /// Assistants and support, for an owner whose box takes them. Nil when
    /// this phone cannot sign for the home.
    public internal(set) var access: AccessModel?
    public let prices: PriceModel
    /// The box's stored prices further back, for the price view's history.
    public let priceHistory: PriceHistoryModel
    public let status: StatusWatch
    public let charging: ChargingWatch
    public let savings: SavingsModel
    public let loadpoints: LoadpointsModel
    /// The owner's cars, from a box that keeps them apart from chargers.
    public let cars: CarsModel
    /// Live, history, plan and mode for Now's nodes.
    public let nodes: NodeModels
    /// Today over the grid, for the grid widget.
    public let gridToday: GridTodayShare
    /// The box's answer to "Are we in control?", for the status line and
    /// the control sheet.
    public let control: ControlCheck
    /// What happened: the box's control journal, for the control sheet.
    public let journal: ControlJournal
    /// Which notifications the box sends, for Home's switches.
    public let notify: NotifyRules
    /// The box's version, and the update an owner can start from Settings.
    public let version: BoxVersion
    /// The owner's choice to share the home's days with FTW research.
    public let research: ResearchShare
    /// Whether the house is lived in or stands empty, for the plan.
    public let away: AwayModel
    /// Last night's summary (22:00–07:00), for Hem's "Inatt" card.
    public let night: NightShare
    /// What is left of the home's setup: its devices, then its plan.
    public let start: HomeStartModel

    /// `cache` is what the app left for its widgets. Each model opens on
    /// the sealed home file first, and on these records where it has none.
    init(site: SiteModel, cache: CacheReader?) {
        self.site = site
        prices = PriceModel(site: site, cache: cache)
        priceHistory = PriceHistoryModel(site: site)
        status = StatusWatch(site: site)
        charging = ChargingWatch(site: site)
        savings = SavingsModel(site: site)
        loadpoints = LoadpointsModel(site: site, charging: charging, cache: cache)
        cars = CarsModel(site: site, loadpoints: loadpoints)
        nodes = NodeModels(site: site, loadpoints: loadpoints, prices: prices, cache: cache)
        gridToday = GridTodayShare(site: site, history: nodes.history, prices: prices)
        control = ControlCheck(site: site)
        journal = ControlJournal(site: site)
        notify = NotifyRules(site: site)
        version = BoxVersion(site: site)
        research = ResearchShare(site: site)
        away = AwayModel(site: site)
        night = NightShare(site: site)
        start = HomeStartModel(site: site)
        // The nodes Now drew, so the next launch draws them in their places
        // before its first reading.
        site.keep { [weak site, weak loadpoints] home in
            guard let site, let loadpoints else { return }
            home.nodes = site.lastFrameAtMs == nil ? site.kept?.nodes : NowFlow.nodes(fields: site.session.fields, hasCar: !loadpoints.points.isEmpty)
        }
    }
}

/// Builds the carrier to a simulated home. FTWDemo supplies it; FTWKit holds
/// no fake box of its own.
public typealias DemoCarrier = @MainActor (Scheduler) -> Carrier

/// No carrier could be built from what this phone holds. Every other
/// failure heals itself because the carrier reconnects from inside; these
/// are the ones with nothing to reconnect, so the screen offers a way back.
public struct ConnectError: Error, Equatable, HelpfulError {
    public enum Kind: Sendable { case notPaired, notEnrolled, locked, stalePairing }
    public let kind: Kind
    public let help: String
}

/// The shell: which home is open, how it is reached, pairing, the demo and
/// leaving. Paints before any data arrives and never blocks on the network.
@Observable
@MainActor
public final class AppModel {
    public private(set) var home: HomeModels?
    /// What to do when no carrier could be built. Nil while one exists.
    public private(set) var connectHelp: String?
    /// The pairing screen, opened from a home that has lost its way in.
    public var recovering = false
    /// The owner asked to pair a home while one is open, or the demo: the
    /// start screen, with Back to what is open behind it.
    public var pairingAnother = false
    /// A pairing link that arrived from outside, shown before it is trusted.
    public var offeredLink: String?
    public private(set) var isDemo = false
    /// The demo leaves its records for the widgets under the home "demo".
    /// Only a Debug build sets it, to photograph the widgets; the demo
    /// otherwise writes nothing.
    public var demoSharesWidgets = false
    /// The demo keeps its sealed cache like a paired home, so a cold start
    /// can be recorded and timed. Only a Debug build sets it.
    public var demoKeepsCache = false
    /// A link from an assistant's consent page, shown before anything is
    /// granted.
    public var accessLink: OfferLink?
    /// A tap on "A newer FTW is ready": Settings opens the box's version.
    /// The home's view clears it once it has.
    public var versionAsked = false
    /// A tap on "Which car is plugged in?": the car view of the charger it
    /// named opens, "" when this phone cannot name that charger. The home's
    /// view clears it once it has.
    public var carAsked: String?
    /// This phone's approval keys, behind Face ID. The app supplies them.
    @ObservationIgnored public var approvalKeys: ApprovalKeyring?
    /// Where Get help opens a ticket. There is no help desk behind the app
    /// yet.
    @ObservationIgnored public var supportDesk: SupportDesk = NoSupportDesk()
    /// The simulated home's keys, offer key and desk, from FTWDemo.
    @ObservationIgnored public var demoAccess: (keys: ApprovalKeyring, offers: OfferKeys, desk: SupportDesk, lookup: OfferLookup)?

    @ObservationIgnored public let vault: Vault
    @ObservationIgnored public let sites: SiteList
    /// This phone's watch on its own: its key, and adding it to the box.
    public let watch: WatchAccess
    @ObservationIgnored public let pairing: Pairing
    @ObservationIgnored public let passkeys: PasskeyAuthenticator?
    @ObservationIgnored let store: SecureStore
    @ObservationIgnored let files: SealedFiles?
    @ObservationIgnored let shared: AppGroupFiles?
    @ObservationIgnored let sharedWritten: (@MainActor () -> Void)?
    @ObservationIgnored let demo: DemoCarrier?
    @ObservationIgnored let scheduler: Scheduler
    @ObservationIgnored let build: String
    @ObservationIgnored let ua: String
    @ObservationIgnored let cloudEndpoint: CloudEndpoint?
    /// FTW Cloud's socket: the app races QUIC against the WebSocket
    /// (`CloudSockets.racing`). Tests leave it nil and get `makeSocket`.
    @ObservationIgnored let makeCloudSocket: WebSocketFactory
    @ObservationIgnored private var connectGeneration = 0
    /// `suspend` closed the session; the next look builds a new one.
    @ObservationIgnored private var suspended = false

    public init(
        store: SecureStore,
        files: SealedFiles?,
        shared: AppGroupFiles? = nil,
        sharedWritten: (@MainActor () -> Void)? = nil,
        passkeys: PasskeyAuthenticator?,
        scheduler: Scheduler = LiveScheduler.shared,
        build: String,
        ua: String,
        cloudEndpoint: CloudEndpoint? = CloudEndpoint.current,
        makeSocket: @escaping WebSocketFactory = URLSessionWebSocket.factory(),
        makeCloudSocket: WebSocketFactory? = nil,
        demo: DemoCarrier? = nil,
        watchDefaults: UserDefaults = .standard
    ) {
        self.store = store
        self.files = files
        self.shared = shared
        self.sharedWritten = sharedWritten
        self.demo = demo
        self.passkeys = passkeys
        self.scheduler = scheduler
        self.build = build
        self.ua = ua
        self.cloudEndpoint = cloudEndpoint
        self.makeCloudSocket = makeCloudSocket ?? makeSocket
        vault = Vault(store: store)
        sites = SiteList(store: store)
        watch = WatchAccess(defaults: watchDefaults)
        pairing = Pairing(vault: vault, sites: sites, passkeys: passkeys, now: { [scheduler] in scheduler.nowMs })
    }

    public var site: SiteModel? { home?.site }
    public private(set) var cloudPaused = false
    /// A choice about FTW Cloud this phone could not keep, for where the
    /// choice was made. Nil once one is kept.
    public private(set) var cloudChoiceHelp: String?

    /// Stopping FTW Cloud is a privacy choice. One the store did not keep
    /// would end at the next start, and the phone would use FTW Cloud again
    /// unasked, so it is not taken: the earlier choice stands and the
    /// person is told to try again.
    public func pauseCloud() {
        guard let id = site?.siteId, keepCloudChoice(id, paused: true) else { return }
        cloudPaused = true
        connectGeneration += 1
        site?.destroy()
        connectHelp = CloudWords.text("This phone has stopped using FTW Cloud. Your box keeps working locally.")
    }
    public func resumeCloud() {
        guard let id = site?.siteId, keepCloudChoice(id, paused: false) else { return }
        cloudPaused = false
        open(id)
    }

    private func keepCloudChoice(_ id: String, paused: Bool) -> Bool {
        do {
            try sites.update(id) { $0.cloudPaused = paused }
            cloudChoiceHelp = nil
            return true
        } catch {
            cloudChoiceHelp = CloudWords.text("Not saved. Your earlier choice stands. Try again.")
            return false
        }
    }

    /// Nothing paired and nothing to show: the only screen is pairing.
    public var needsPairing: Bool { home == nil || recovering || pairingAnother || offeredLink != nil }

    /// The launch path: a paired phone paints its cached home at once and
    /// connects behind it.
    public func launch() {
        guard home == nil, let current = sites.current() else { return }
        open(current.siteId)
    }

    /// Point the app at a home and connect to it.
    public func open(_ siteId: String) {
        cloudPaused = sites.get(siteId)?.cloudPaused ?? false
        cloudChoiceHelp = nil
        exitDemo()
        home?.site.destroy()
        let site = SiteModel(siteId: siteId, build: build, ua: ua, scheduler: scheduler, files: files, shared: shared,
                             addedAtMs: sites.get(siteId)?.addedAtMs)
        site.stepUp = { [weak self] in await self?.stepUp() ?? .unavailable }
        site.sharedWritten = sharedWritten
        // The box names its home at every hello, so one not kept is learned
        // again.
        site.learnedHome = { [weak self] home in
            try? self?.sites.update(siteId) { $0.cloudHome = home }
        }
        let models = HomeModels(site: site, cache: shared.map { CacheReader(sources: [$0]) })
        if let stored = sites.get(siteId), let device = try? vault.deviceIDOnBox {
            models.access = AccessModel(site: site, signedFor: SignedFor(boxKey: stored.boxStaticKey.byteArray, deviceID: device), keyring: approvalKeys,
                                        wallMs: { [scheduler] in scheduler.nowMs })
        }
        home = models
        sites.setCurrent(siteId)
        site.start()
        recovering = false
        pairingAnother = false
        suspended = false
        Task { await connect() }
    }

    /// The watch's link to the open home, once this phone added it. Nil in
    /// the demo.
    public func watchLink() -> WatchLink? {
        guard !isDemo, let home, let siteId = home.site.siteId, let stored = sites.get(siteId) else { return nil }
        return watch.link(home, boxKey: stored.boxStaticKey, cloudHome: stored.cloudHome)
    }

    func stepUp() async -> StepUpOutcome {
        if let pairedAtMs, scheduler.nowMs - pairedAtMs < Self.pairingCountsMs { return .done }
        return await vault.stepUp(passkeys)
    }

    /// Build the carrier stack silently. Reading your own house is not a
    /// privilege; a device enrolled before the local copy pays one last
    /// prompt, and never again.
    public func connect() async {
        guard !cloudPaused else { return }
        guard let site = home?.site, let siteId = site.siteId else { return }
        connectGeneration += 1
        let mine = connectGeneration
        do {
            guard let stored = sites.get(siteId) else {
                throw ConnectError(kind: .notPaired, help: AppWords.text("This phone has no record of that home."))
            }
            // A store that cannot answer throws here, and never reads as no key.
            guard try vault.isEnrolled else {
                throw ConnectError(kind: .notEnrolled, help: AppWords.text("This device has no key for that home."))
            }
            guard let cloudHomeID = stored.cloudHome, CloudWire.validHome(cloudHomeID) else {
                throw ConnectError(kind: .stalePairing, help: AppWords.text("Pair this home again with a new QR from Settings → FTW app on your box."))
            }
            var wrapping = try vault.silentWrappingKey()
            if wrapping == nil {
                let prompted = try await vault.unlockWrappingKey(passkeys)
                try vault.ensureLocalCopy(prompted)
                wrapping = prompted
            }
            let device = try vault.deviceKey(wrapping!)
            guard mine == connectGeneration, home?.site === site else { return }

            let box = stored.boxStaticKey.byteArray
            let code = stored.pairingCode?.byteArray
            site.connectCloud(deviceKey: device, makeSocket: makeCloudSocket, endpoint: cloudEndpoint, home: cloudHomeID, pairingCode: code)
            guard let cloud = site.tunnelCloud() else {
                throw ConnectError(kind: .stalePairing, help: AppWords.text("Pair this home again with a new QR from Settings → FTW app on your box."))
            }
            let inner = TunnelCarrier(cloud: cloud, scheduler: scheduler)
            let noise = NoiseCarrier(
                inner: inner,
                staticKey: device,
                remoteStatic: box,
                prologue: NoiseCarrier.prologue(boxStaticKey: box),
                handshakePayload: code ?? [],
                scheduler: scheduler
            )
            if site.connect(noise) { connectHelp = nil }
        } catch is PasskeyCancelled {
            // A closed sheet is not a lost key: say what happened and let
            // the person try again.
            guard mine == connectGeneration else { return }
            connectHelp = AppWords.text("Unlocking was cancelled. Try again to open your home.")
        } catch let e as HelpfulError {
            guard mine == connectGeneration else { return }
            connectHelp = e.help
        } catch {
            guard mine == connectGeneration else { return }
            connectHelp = AppWords.text(Vault.lockedHelp)
        }
    }

    /// Pull to refresh: a fresh stream in place, or a new carrier if there
    /// was none.
    public func refresh() async {
        guard !cloudPaused else { return }
        if isDemo {
            site?.refresh()
            return
        }
        if connectHelp != nil || site?.core.hasCarrier == false {
            await connect()
        } else {
            site?.refresh()
        }
    }

    /// A pull on the box's version or in Settings (Fredrik, 30 Nov 2026: "då ska det ju vara en
    /// force"): a fresh stream or a new carrier, then everything on screen
    /// asked for again however fresh. Back once it has landed, so the
    /// spinner shows for as long as the asking takes.
    public func pulled() async {
        await refresh()
        await site?.pull()
    }

    /// Whether anyone is looking. Coming back from the background builds a
    /// new carrier, because `suspend` closed the old one.
    public func setVisible(_ visible: Bool) {
        guard !cloudPaused else { return }
        guard let site else { return }
        site.setVisible(visible)
        if visible, suspended {
            suspended = false
            Task { await connect() }
        }
    }

    /// Inactive: a glance at Control Center or the app switcher, or the app
    /// on its way back to the front. The stream keeps its rate, a return
    /// from the background dials at once, so the handshake runs beside the
    /// app switch, and what is on screen is written in case the app is
    /// closed from the switcher.
    public func glance() {
        setVisible(true)
        site?.persistNow()
    }

    /// The app went to the background: close the session and keep what is
    /// on screen. The demo has no socket to free and keeps running. While an
    /// Apple Watch looks through this phone nothing closes; the look's end
    /// calls this again.
    public func suspend() {
        // A watch looking keeps the session; the end of its look suspends.
        guard let site, !site.watched else { return }
        if isDemo {
            site.setVisible(false)
        } else {
            site.suspend()
            suspended = true
        }
    }

    public func networkOnline() {
        guard !cloudPaused else { return }
        site?.networkOnline()
    }

    /// A pairing link arrived. It is an offer, never an instruction: anyone
    /// can send a link, so it is shown with the box it names first. A link
    /// to a current pairing is dropped, unless that home no longer lets this
    /// phone in: its new link is then the way back, and is asked about. An
    /// old pairing needs its replacement QR.
    public func offer(_ link: String) {
        // An assistant's consent page, not a box: its own sheet.
        if let access = OfferLink(link) {
            accessLink = access
            return
        }
        guard let enrollment = try? Enrollment.parse(scanned: link) else {
            offeredLink = link
            return
        }
        if connectHelp == nil, !recovering, !pairingAnother, let current = site?.siteId, SiteList.siteID(enrollment.boxStaticPublic) == current, let saved = sites.get(current), saved.cloudHome != nil {
            return
        }
        offeredLink = link
    }

    /// Pairing ends at the home, for a new box too. The home says where its
    /// devices are added (`HomeStartModel`).
    public func paired(_ siteId: String) {
        offeredLink = nil
        recovering = false
        pairingAnother = false
        pairedAtMs = scheduler.nowMs
        open(siteId)
    }

    /// When this phone paired, this run: making the passkey was Face ID,
    /// and it counts as the step-up for what follows at once, such as
    /// turning on the plan (proposed).
    private var pairedAtMs: Double?
    static let pairingCountsMs: Double = 5 * 60_000

    /// The question about notifications has nothing to do with what is on
    /// the screen yet: the home is new and has no charger, whose car is
    /// what most notifications are about.
    public var notificationsCanWait: Bool {
        home.map { $0.site.isNew && $0.loadpoints.points.isEmpty } ?? false
    }

    // MARK: Access

    /// The offer keys a flow checks against: the pinned ones, or the
    /// simulated home's own in the demo, where an offer reaches only the
    /// simulated box.
    public var offerKeys: OfferKeys { isDemo ? (demoAccess?.offers ?? OfferKeys(pins: [])) : .current }

    public var desk: SupportDesk { isDemo ? (demoAccess?.desk ?? supportDesk) : supportDesk }

    /// Where a typed code finds its offer: FTW Cloud, or the simulated
    /// home's own page in the demo.
    public var offerLookup: OfferLookup { isDemo ? (demoAccess?.lookup ?? .current()) : .current() }

    /// The open home's id at FTW Cloud, which an offer that names a home
    /// must match.
    public var cloudHome: String? {
        site?.session.cloud?.home ?? site?.siteId.flatMap { sites.get($0)?.cloudHome }
    }

    // MARK: The demo

    /// Whether this build carries the simulated home.
    public var canDemo: Bool { demo != nil }

    /// A simulated home in this process. Nothing is written and no passkey
    /// is asked for; leaving it touches no saved home.
    public func startDemo() {
        guard let demo else { return }
        home?.site.destroy()
        let shares = demoSharesWidgets && shared != nil
        let keeps = demoKeepsCache && files != nil
        let site = SiteModel(siteId: shares || keeps ? "demo" : nil, build: build, ua: ua, scheduler: scheduler, files: keeps ? files : nil, shared: shares ? shared : nil, isDemo: true, demoShares: shares)
        if shares { site.sharedWritten = sharedWritten }
        site.ceilingW = 11_000
        let models = HomeModels(site: site, cache: shares ? shared.map { CacheReader(sources: [$0]) } : nil)
        if let demoAccess {
            models.access = AccessModel(site: site, signedFor: AccessModel.demoFor, keyring: demoAccess.keys, wallMs: { [scheduler] in scheduler.nowMs }, invitationLookup: demoAccess.lookup)
        }
        home = models
        isDemo = true
        recovering = false
        pairingAnother = false
        offeredLink = nil
        connectHelp = nil
        site.start()
        site.connect(demo(scheduler))
    }

    public func exitDemo() {
        guard isDemo else { return }
        // The demo's Live Activity must not outlive it: its button would
        // reach the home that opens next.
        home?.loadpoints.endLiveActivities()
        home?.site.destroy()
        home = nil
        isDemo = false
        if let current = sites.current() { open(current.siteId) }
    }

    // MARK: Leaving

    /// Sign out on this phone: the stream stops first and the disk is
    /// cleared second, so a reading landing mid-clear cannot write the home
    /// back. The widgets lose their records too.
    public func leave() {
        home?.loadpoints.endLiveActivities()
        home?.site.destroy()
        home = nil
        for h in sites.all() { approvalKeys?.forget(home: h.siteId) }
        vault.reset()
        sites.clear()
        files?.clear()
        shared?.removeAll()
        sharedWritten?()
        connectHelp = nil
        recovering = false
        pairingAnother = false
    }
}
