package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.access.ApprovalKeyring
import energy.ftw.kit.access.OfferKeys
import energy.ftw.kit.access.OfferLink
import energy.ftw.kit.access.OfferLookup
import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.carrier.NoiseCarrier
import energy.ftw.kit.carrier.TunnelCarrier
import energy.ftw.kit.carrier.WebSocketFactory
import energy.ftw.kit.HttpSend
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.Enrollment
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.identity.LocalPairing
import energy.ftw.kit.identity.Pairing
import energy.ftw.kit.identity.PasskeyAuthenticator
import energy.ftw.kit.identity.PasskeyCancelled
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.kit.store.SiteList
import energy.ftw.kit.store.StoredSite
import energy.ftw.kit.support.Scheduler
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.identity.CloudEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// AppModel.swift. Left out, each with the step that brings it:
// - HomeModels: `access` (AccessModel, A7),
//   `gridToday` (GridTodayShare, A9) and `notify` (NotifyRules, A8). Swift's
//   `cache: CacheReader?`, the widgets' records the models open on: A9.
// - AppModel: the watch (`watch`, `WatchAccess`, `watchLink`, Swift's
//   `watchDefaults`); the support desk (`supportDesk`, `desk`), the demo's
//   access (`demoAccess`, which holds an `ApprovalKeyring` and a
//   `SupportDesk`) with the demo's branch of `offerKeys` and
//   `offerLookup`, and the owner's AccessModel in `open` and
//   `startDemo`: A7. The widgets' files (`shared`, `sharedWritten`,
//   `demoSharesWidgets`, and clearing them in `leave`) and the Live
//   Activities ended in `exitDemo` and `leave`
//   (`loadpoints.endLiveActivities`): A9.
// - Swift's `makeCloudSocket` races QUIC against the WebSocket on iPhone;
//   Android takes one WebSocketFactory for FTW Cloud.

/**
 * Every model one home's screens read, built once per home and kept while
 * tabs switch, so a second visit is instant and keeps its state. Each
 * model's work runs in [scope], the owner's.
 */
public class HomeModels internal constructor(public val site: SiteModel, scope: CoroutineScope) {
    public val prices: PriceModel = PriceModel(site, scope)
    public val loadpoints: LoadpointsModel = LoadpointsModel(site, scope)

    /** The owner's cars, from a box that keeps them apart from chargers. */
    public val cars: CarsModel = CarsModel(site, loadpoints, scope)

    /** Everything the nodes' views read: the live trace, history, the plan, the mode and the sources. */
    public val nodes: NodeModels = NodeModels(site, loadpoints, prices, scope)

    /** What the home saved, for History, the home's node and the savings view. */
    public val savings: SavingsModel = SavingsModel(site, scope)

    /**
     * The box's answer to "Are we in control?", for the status line and
     * the control sheet.
     */
    public val control: ControlCheck = ControlCheck(site, scope)

    /** What happened, from the box's control journal, for the control sheet. */
    public val journal: ControlJournal = ControlJournal(site)

    /** The box's version, and the update an owner can start from Settings. */
    public val version: BoxVersion = BoxVersion(site, scope)

    /** Sharing with FTW research: the one-time ask and the owner's switch in Settings. */
    public val research: ResearchShare = ResearchShare(site, scope)

    init {
        // The nodes Now drew, so the next launch draws them in their places
        // before its first reading. Swift's closure holds the site and the
        // chargers weakly; here the site holds it for as long as it lives.
        site.keep { home ->
            home.copy(
                nodes = if (site.lastFrameAtMs == null) {
                    site.kept?.nodes
                } else {
                    NowFlow.nodes(site.session.fields, hasCar = loadpoints.points.isNotEmpty())
                },
            )
        }
    }
}

/**
 * Builds the carrier to a simulated home. `:demo` supplies it
 * (`SimulatedBox.loopback`); `:kit` holds no fake box of its own.
 */
public typealias DemoCarrier = (Scheduler) -> Carrier

/**
 * No carrier could be built from what this phone holds. Every other
 * failure heals itself because the carrier reconnects from inside; these
 * are the ones with nothing to reconnect, so the screen offers a way back.
 */
public class ConnectError(public val kind: Kind, override val help: String) : Exception(help), HelpfulError {
    public enum class Kind { NOT_PAIRED, NOT_ENROLLED, LOCKED, STALE_PAIRING }

    override fun equals(other: Any?): Boolean = other is ConnectError && kind == other.kind && help == other.help

    override fun hashCode(): Int = 31 * kind.hashCode() + help.hashCode()
}

/** How long making the passkey counts as the step-up, after pairing (proposed). */
private const val PAIRING_COUNTS_MS: Double = 5 * 60_000.0

/**
 * The shell: which home is open, how it is reached, pairing, the demo and
 * leaving. Paints before any data arrives and never blocks on the network.
 *
 * Confined to the models' thread. [scope] is the owner's: each connect
 * and every model's work runs in it. Time comes from [scheduler] alone.
 * [makeSocket] dials FTW Cloud. [demo] builds the simulated home's
 * carrier, in a build that carries one.
 */
public class AppModel(
    private val store: SecureStore,
    private val files: SealedFiles?,
    public val passkeys: PasskeyAuthenticator?,
    private val scope: CoroutineScope,
    private val scheduler: Scheduler,
    private val build: String,
    private val ua: String,
    private val cloudEndpoint: CloudEndpoint? = CloudEndpoint.current,
    private val makeSocket: WebSocketFactory,
    private val demo: DemoCarrier? = null,
) {
    public var home: HomeModels? by mutableStateOf(null)
        private set

    /** What to do when no carrier could be built. Null while one exists. */
    public var connectHelp: String? by mutableStateOf(null)
        private set

    /** The pairing screen, opened from a home that has lost its way in. */
    public var recovering: Boolean by mutableStateOf(false)

    /**
     * The owner asked to pair a home while one is open, or the demo: the
     * start screen, with Back to what is open behind it.
     */
    public var pairingAnother: Boolean by mutableStateOf(false)

    /** A pairing link that arrived from outside, shown before it is trusted. */
    public var offeredLink: String? by mutableStateOf(null)

    /** A link from an assistant's consent page, shown before anything is granted. */
    public var accessLink: OfferLink? by mutableStateOf(null)

    /**
     * A tap on "A newer FTW is ready": Settings opens the box's version.
     * The home's view clears it once it has. Nothing sets it on Android
     * until notifications come (A8); a launch extra does, for pictures.
     */
    public var versionAsked: Boolean by mutableStateOf(false)

    /**
     * This phone's approval keys, behind a fingerprint or face. The app
     * supplies them; the access model that signs with them comes with A7.
     */
    public var approvalKeys: ApprovalKeyring? = null
    public var isDemo: Boolean by mutableStateOf(false)
        private set

    /**
     * The demo keeps its sealed cache like a paired home, so a cold start
     * can be recorded and timed. Only a debug build sets it.
     */
    public var demoKeepsCache: Boolean by mutableStateOf(false)

    public val vault: Vault = Vault(store)
    public val sites: SiteList = SiteList(store)
    public val pairing: Pairing = Pairing(vault, sites, passkeys, now = { scheduler.nowMs.toLong() })
    private var connectGeneration = 0L

    /** [suspend] closed the session; the next look builds a new one. */
    private var suspended = false

    public val site: SiteModel? get() = home?.site

    public var cloudPaused: Boolean by mutableStateOf(false)
        private set

    /**
     * A choice about FTW Cloud this phone could not keep, for where the
     * choice was made. Null once one is kept.
     */
    public var cloudChoiceHelp: String? by mutableStateOf(null)
        private set

    /**
     * Stopping FTW Cloud is a privacy choice. One the store did not keep
     * would end at the next start, and the phone would use FTW Cloud again
     * unasked, so it is not taken: the earlier choice stands and the
     * person is told to try again.
     */
    public fun pauseCloud() {
        val id = site?.siteId ?: return
        if (!keepCloudChoice(id, paused = true)) return
        cloudPaused = true
        connectGeneration += 1
        site?.destroy()
        connectHelp = CloudWords.text("This phone has stopped using FTW Cloud. Your box keeps working locally.")
    }

    public fun resumeCloud() {
        val id = site?.siteId ?: return
        if (!keepCloudChoice(id, paused = false)) return
        cloudPaused = false
        open(id)
    }

    private fun keepCloudChoice(id: String, paused: Boolean): Boolean = try {
        sites.update(id) { it.copy(cloudPaused = paused) }
        cloudChoiceHelp = null
        true
    } catch (_: SecureStoreUnavailable) {
        cloudChoiceHelp = CloudWords.text("Not saved. Your earlier choice stands. Try again.")
        false
    }

    /** Nothing paired and nothing to show: the only screen is pairing. */
    public val needsPairing: Boolean get() = home == null || recovering || pairingAnother || offeredLink != null

    /**
     * The launch path: a paired phone paints its cached home at once and
     * connects behind it.
     */
    public fun launch() {
        if (home != null) return
        val current = sites.current() ?: return
        open(current.siteId)
    }

    /** Point the app at a home and connect to it. */
    public fun open(siteId: String) {
        cloudPaused = sites.get(siteId)?.cloudPaused ?: false
        cloudChoiceHelp = null
        exitDemo()
        home?.site?.destroy()
        val site = SiteModel(siteId, build, ua, scheduler, scope, files, addedAtMs = sites.get(siteId)?.addedAtMs)
        site.stepUp = { stepUp() }
        // The box names its home at every hello, so one not kept is learned again.
        site.learnedHome = { home -> updateSite(siteId) { it.copy(cloudHome = home) } }
        val models = HomeModels(site, scope)
        home = models
        sites.setCurrent(siteId)
        site.start()
        recovering = false
        pairingAnother = false
        suspended = false
        scope.launch { connect() }
    }

    internal suspend fun stepUp(): StepUpOutcome {
        val paired = pairedAtMs
        if (paired != null && scheduler.nowMs - paired < PAIRING_COUNTS_MS) return StepUpOutcome.DONE
        return vault.stepUp(passkeys)
    }

    /** The models' scope and clock, for a model that works beside this one ([PairModel]'s search). */
    internal val worksIn: CoroutineScope get() = scope
    internal val clock: Scheduler get() = scheduler

    /**
     * Build the carrier stack silently. Reading your own house is not a
     * privilege; a device enrolled before the local copy pays one last
     * prompt, and never again.
     */
    public suspend fun connect() {
        if (cloudPaused) return
        val site = home?.site ?: return
        val siteId = site.siteId ?: return
        connectGeneration += 1
        val mine = connectGeneration
        try {
            val stored = sites.get(siteId)
                ?: throw ConnectError(ConnectError.Kind.NOT_PAIRED, AppWords.text("This phone has no record of that home."))
            // A store that cannot answer throws here, and never reads as no key.
            if (!vault.isEnrolled) {
                throw ConnectError(ConnectError.Kind.NOT_ENROLLED, AppWords.text("This device has no key for that home."))
            }
            val cloudHomeID = stored.cloudHome
            if (cloudHomeID == null || !CloudWire.validHome(cloudHomeID)) {
                throw ConnectError(ConnectError.Kind.STALE_PAIRING, AppWords.text("Pair this home again with a new QR from Settings → FTW app on your box."))
            }
            var wrapping = vault.silentWrappingKey()
            if (wrapping == null) {
                val prompted = vault.unlockWrappingKey(passkeys)
                vault.ensureLocalCopy(prompted)
                wrapping = prompted
            }
            val device = vault.deviceKey(wrapping)
            if (mine != connectGeneration || home?.site !== site) return

            val box = stored.boxStaticKey
            val code = stored.pairingCode
            site.connectCloud(device, makeSocket, cloudEndpoint, cloudHomeID, code)
            val cloud = site.tunnelCloud()
                ?: throw ConnectError(ConnectError.Kind.STALE_PAIRING, AppWords.text("Pair this home again with a new QR from Settings → FTW app on your box."))
            val inner = TunnelCarrier(cloud, scheduler)
            val noise = NoiseCarrier(
                inner = inner,
                staticKey = device,
                remoteStatic = box,
                prologue = NoiseCarrier.prologue(box),
                handshakePayload = code ?: ByteArray(0),
                scheduler = scheduler,
            )
            if (site.connect(noise)) connectHelp = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: PasskeyCancelled) {
            // A closed sheet is not a lost key: say what happened and let
            // the person try again.
            if (mine != connectGeneration) return
            connectHelp = AppWords.text("Unlocking was cancelled. Try again to open your home.")
        } catch (e: Exception) {
            if (mine != connectGeneration) return
            connectHelp = if (e is HelpfulError) e.help else AppWords.text(Vault.LOCKED_HELP)
        }
    }

    /** Pull to refresh: a fresh stream in place, or a new carrier if there was none. */
    public suspend fun refresh() {
        if (cloudPaused) return
        if (isDemo) {
            site?.refresh()
            return
        }
        if (connectHelp != null || site?.core?.hasCarrier == false) {
            connect()
        } else {
            site?.refresh()
        }
    }

    /**
     * Whether anyone is looking. Coming back from the background builds a
     * new carrier, because [suspend] closed the old one.
     */
    public fun setVisible(visible: Boolean) {
        if (cloudPaused) return
        val site = site ?: return
        site.setVisible(visible)
        if (visible && suspended) {
            suspended = false
            scope.launch { connect() }
        }
    }

    /**
     * Inactive: a glance at the system's panels or the app switcher, or
     * the app on its way back to the front. The stream keeps its rate, a
     * return from the background dials at once, so the handshake runs
     * beside the app switch, and what is on screen is written in case the
     * app is closed from the switcher.
     */
    public fun glance() {
        setVisible(true)
        site?.persistNow()
    }

    /**
     * The app went to the background: close the session and keep what is
     * on screen. The demo has no socket to free and keeps running. While a
     * watch looks through this phone nothing closes; the look's end calls
     * this again.
     */
    public fun suspend() {
        // A watch looking keeps the session; the end of its look suspends.
        val site = site ?: return
        if (site.watched) return
        if (isDemo) {
            site.setVisible(false)
        } else {
            site.suspend()
            suspended = true
        }
    }

    public fun networkOnline() {
        if (cloudPaused) return
        site?.networkOnline()
    }

    /**
     * A pairing link arrived. It is an offer, never an instruction: anyone
     * can send a link, so it is shown with the box it names first. A link
     * to a current pairing is dropped, unless that home no longer lets this
     * phone in: its new link is then the way back, and is asked about. An
     * old pairing needs its replacement QR.
     */
    public fun offer(link: String) {
        // An assistant's consent page, not a box: its own sheet.
        val access = OfferLink.parse(link)
        if (access != null) {
            accessLink = access
            return
        }
        val enrollment = try {
            Enrollment.parseScanned(link)
        } catch (_: Exception) {
            offeredLink = link
            return
        }
        val current = site?.siteId
        if (connectHelp == null && !recovering && !pairingAnother && current != null && SiteList.siteID(enrollment.boxStaticPublic) == current && sites.get(current)?.cloudHome != null) return
        offeredLink = link
    }

    /** Pairing ends at the home, for a new box too. Its devices are added from there ([HomeStartModel]). */
    public fun paired(siteId: String) {
        offeredLink = null
        recovering = false
        pairingAnother = false
        pairedAtMs = scheduler.nowMs
        setup = null
        open(siteId)
    }

    /**
     * When this phone paired, this run: making the passkey was the owner's
     * fingerprint or face, and it counts as the step-up for the devices
     * that follow (proposed).
     */
    private var pairedAtMs: Double? = null

    /** A part of a home's setup, which stands over the home while it is open. */
    public enum class HomeSetup {
        /**
         * Adding a device: the box looks on the home's network, and one it
         * does not know is named by hand inside the same page
         * (`DeviceSetupModel`).
         */
        DEVICES,

        /** Turning on the plan (`PlanSetupModel`). */
        PLAN,
    }

    /** The part of the home's setup that is open, from the home or from Settings. */
    public var setup: HomeSetup? by mutableStateOf(null)
        private set

    /** The owner opens a part of the home's setup. */
    public fun setUp(what: HomeSetup) {
        setup = what
    }

    /** The owner is done with it, for now. */
    public fun doneSettingUp() {
        setup = null
    }

    // Access

    /**
     * The offer keys a flow checks against: the pinned ones. The iPhone's
     * demo checks against the simulated home's own (`demoAccess`, A7).
     */
    public val offerKeys: OfferKeys get() = OfferKeys.current

    /**
     * Where a typed code finds its offer: FTW Cloud, asked over the
     * platform's own HTTP as Swift's default session asks it. The
     * iPhone's demo asks the simulated home's own page (`demoAccess`, A7).
     */
    public val offerLookup: OfferLookup get() = OfferLookup.current(HttpSend { LocalPairing.request(it) })

    /** The open home's id at FTW Cloud, which an offer that names a home must match. */
    public val cloudHome: String?
        get() = site?.session?.cloud?.home ?: site?.siteId?.let { sites.get(it)?.cloudHome }

    // The demo

    /** Whether this build carries the simulated home. */
    public val canDemo: Boolean get() = demo != null

    /**
     * A simulated home in this process. Nothing is written and no passkey
     * is asked for; leaving it touches no saved home.
     */
    public fun startDemo() {
        val demo = demo ?: return
        home?.site?.destroy()
        val keeps = demoKeepsCache && files != null
        val site = SiteModel(if (keeps) "demo" else null, build, ua, scheduler, scope, if (keeps) files else null, isDemo = true)
        site.ceilingW = 11_000.0
        val models = HomeModels(site, scope)
        home = models
        isDemo = true
        recovering = false
        pairingAnother = false
        offeredLink = null
        connectHelp = null
        site.start()
        site.connect(demo(scheduler))
    }

    public fun exitDemo() {
        if (!isDemo) return
        home?.site?.destroy()
        home = null
        isDemo = false
        sites.current()?.let { open(it.siteId) }
    }

    // Leaving

    /**
     * Sign out on this phone: the stream stops first and the disk is
     * cleared second, so a reading landing mid-clear cannot write the home
     * back. Each home's approval key goes with it.
     */
    public fun leave() {
        home?.site?.destroy()
        home = null
        for (h in sites.all()) approvalKeys?.forget(h.siteId)
        vault.reset()
        sites.clear()
        files?.clear()
        connectHelp = null
        recovering = false
        pairingAnother = false
    }

    /**
     * [SiteList.update] as Swift's `try?`: a store that cannot answer
     * changes nothing and says nothing. Only for what is learned again.
     */
    private fun updateSite(siteId: String, change: (StoredSite) -> StoredSite) {
        try {
            sites.update(siteId, change)
        } catch (_: SecureStoreUnavailable) {
            // Learned again at the box's next hello.
        }
    }
}
