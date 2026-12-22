package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.carrier.CloudCarrier
import energy.ftw.kit.carrier.CloudTileStore
import energy.ftw.kit.carrier.WebSocketFactory
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Explanation
import energy.ftw.kit.format.shownName
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.CachedSnapshot
import energy.ftw.kit.protocol.Session
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.rounded
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.ProcessClock
import energy.ftw.kit.support.Scheduler
import energy.ftw.kit.support.byteList
import energy.ftw.kit.support.byteListJson
import energy.ftw.kit.support.encoded
import energy.ftw.kit.support.long
import energy.ftw.kit.support.optObject
import energy.ftw.kit.support.sortedKeys
import energy.ftw.kit.support.string
import energy.ftw.kit.support.swiftInt
import energy.ftw.kit.support.textMap
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.CloudHome
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.shared.Freshness
import energy.ftw.shared.PriceEntry
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.Prices
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.carrier.CloudTiles
import energy.ftw.wire.carrier.CloudView
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.identity.CloudEndpoint
import energy.ftw.wire.identity.CloudIdentity
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.ApiResponse
import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.FieldDef
import energy.ftw.wire.protocol.Guard
import energy.ftw.wire.protocol.Source
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The bridge between the session and the screens.
 *
 * The session owns protocol state; this exposes it, restores the cached
 * snapshot on start, keeps freshness honest and derives what the screens
 * ask for. Nothing above this touches a frame.
 *
 * Readings come from one of two places. With FTW Cloud on, the cloud is the
 * first: its copy arrives from memory within a round trip and every change
 * follows on the same socket, each envelope signed by the box and checked
 * here. The box session over the relay stays open beside it for commands,
 * and its readings take over when the cloud fails, is out of reach, or has
 * nothing better. [session] is what the screens read either way.
 *
 * Confined to the models' thread. [scope] is the owner's, for the work
 * that outlives a call (offering the phone's zone to the box).
 *
 * Left out against the iPhone, each with the step that brings it: the
 * records the widgets read (`shared`, `sharesWidgets`, `sharePrices`,
 * `shareCars`, `shareCarEntry`, `shareGridToday`, `sharePlan`, `write`,
 * `flushShared`, `sharedPricesEndMs`, `refreshSharedPrices`,
 * `sharedWritten`, the demo's records, the handing on of FTW Cloud's
 * prices in `takeCloudPrices`, and FTW Cloud's chargers, `cloudCars` and
 * the chargers' half of `takeCloudCars`, which need `CarEntry`: A9); push tokens and what the notifications read
 * (`PushTokenSource`, `CloudPushSink`, `installPushSink`,
 * `uninstallPushSink`, `registerPush`, `takesAlerts`, `cloudKeys`,
 * `shareCloudHome`, `carButtons`, and the `shareCloudHome` in
 * [shareCarNames]: A8). The iPhone's logs and signposts are
 * gone; the first live reading still marks [ProcessClock].
 */
public class SiteModel(
    public val siteId: String?,
    build: String,
    ua: String,
    internal val scheduler: Scheduler,
    /** The owner's: the site's work, and its settings screens' calls, run in it. */
    internal val scope: CoroutineScope,
    private val files: SealedFiles?,
    /** True for the demo: nothing is written, and the screens say so. */
    public val isDemo: Boolean = false,
    /** When this phone added the home. Null in the demo. */
    private val addedAtMs: Long? = null,
) {
    /**
     * The home came to this phone within the last few hours: its first look
     * is at the power flow, and what can wait, waits. (David, 16 Dec 2026:
     * "kanske några timmar".)
     */
    public val isNew: Boolean get() = addedAtMs != null && minuteMs - addedAtMs < NEW_FOR_MS

    public var session: SessionState by mutableStateOf(SessionState())
        private set

    /** Wall clock the cached view was captured. Null when live. */
    public var cachedAtMs: Double? by mutableStateOf(null)
        private set

    /**
     * The box's uptime when the cached view was captured. Its sources'
     * ages count against this until the box streams: hello names the
     * uptime now, which is not the clock those readings were taken on.
     */
    private var cachedUptimeMs: Double? = null

    public var lastFrameAtMs: Double? by mutableStateOf(null)
        private set

    /**
     * When the box took the newest reading on screen, by the phone clock.
     * From the box's own stream: its uptime, placed by the smallest gap
     * seen this connection between the phone's clock and the box's, so a
     * frame a slow network held back lands where it was taken. Through
     * FTW Cloud: the send time rule U gives. The live trace stamps by it.
     */
    public var readingStampMs: Double? = null
        private set

    /**
     * How long the newest reading stands before a silence is a gap. The
     * box beats at least once a second in front and every 5 s hidden, and
     * misses a beat now and then; FTW Cloud's copy sends on change and a
     * heartbeat at least every H.
     */
    public var readingGapMs: Double = LiveTrace.GAP_MS
        private set

    public var documentVisible: Boolean by mutableStateOf(true)
        private set

    /** The app itself is on screen; [documentVisible] also counts a watch. */
    private var appVisible = true

    /** Watches looking at Now through this phone. */
    private var watchers = 0

    /**
     * The clock screens read for ages. It moves with every reading, and
     * between readings only when something on screen would change: the
     * minute, a stream going quiet, a grade lapsing, or a counter the band
     * shows in seconds.
     */
    public var nowMs: Double by mutableStateOf(scheduler.nowMs)
        private set

    /**
     * The current minute. Text that needs no finer clock reads this and
     * redraws once a minute.
     */
    public var minuteMs: Double by mutableStateOf(floor(scheduler.nowMs / 60_000) * 60_000)
        private set

    /**
     * When each value on screen was read, by the phone clock. A view can
     * glide from one value to the next over the time between them.
     */
    public var fieldAtMs: Map<Int, Double> by mutableStateOf(emptyMap())
        private set

    /** When the newest reading on screen was read, by the phone clock. */
    public var readingAtMs: Double? by mutableStateOf(null)
        private set

    /** Import ceiling the optimiser defends, when known. */
    public var ceilingW: Double? by mutableStateOf(null)

    /**
     * What the last launch kept of this home beside its readings, read
     * once when the model is made, so every model of the home opens on it.
     */
    public val kept: HomeCache? = siteId?.let { id -> files?.readJson("home-$id")?.let(HomeCache::decode) }
        ?.takeIf { it.version == HomeCache.VERSION && it.siteId == siteId }

    internal val core: Session = Session(build, ua, scheduler = scheduler)

    /** The phone's zone, offered to a box on UTC. A seam for tests. */
    internal var phoneTimeZone: () -> String? = { ZoneId.systemDefault().id }

    /** Boxes this run has offered the phone's zone, by box id. */
    private val zoneOffered = mutableSetOf<String>()
    private var attemptStartedAtMs: Double = scheduler.nowMs

    /**
     * The app went to the background: the next return starts a new
     * attempt ([returned]).
     */
    private var suspended = false
    private var clock: Cancellable? = null
    private var resumeTimer: Cancellable? = null
    private var resumeWaiting = false
    private var lastSnapshotMs: Double = 0.0
    private var snapshotTimer: Cancellable? = null

    /** The last snapshot written, without its time, so the same home is not written twice. */
    private var lastSnapshot: CachedSnapshot? = null

    /** Each model's part of the home file, filled in at every write. */
    private val keepers = mutableListOf<(HomeCache) -> HomeCache>()

    /** The home file as last read or written, so the same home is not written twice. */
    private var lastHome: HomeCache? = kept?.asRead

    /** The models' own sealed files beside the home file. */
    private val fileKeepers = mutableListOf<FileKeeper>()

    /**
     * FTW Cloud's price window as last accepted, for the price model. Each
     * change comes with a notify.
     */
    public var cloudPrices: Stamped<PriceEntry>? = null
        private set

    /**
     * FTW Cloud's car class under the cars' own ids, from a box that keeps
     * cars: each car's level, goal and surplus choice, and nothing that
     * names it.
     */
    public var cloudCarList: Stamped<List<Car>>? = null
        internal set

    /** The owner's cars by name, in the box's order, for FTW Cloud's table. */
    internal var carNames: List<CloudHome.Car> = emptyList()
        private set

    /** The cars as [CarsModel] last read them, kept by name for FTW Cloud's table and the notifications' buttons (A8). */
    internal fun shareCarNames(cars: List<Car>) {
        val names = cars.map { CloudHome.Car("", it.id, it.shownName) }
        if (names == carNames) return
        carNames = names
    }

    private var destroyed = false

    /** The box session's own state, as the last frame left it. */
    private var relay = SessionState()

    /**
     * When the box session last delivered a reading, on the monotonic
     * clock ([Scheduler.monoMs]), so a phone that sets its wall clock
     * neither keeps a silent stream live nor ages a fresh one. Waking after
     * sleep waits for this one, whatever the cloud does meanwhile.
     */
    private var relayFrameMono: Double? = null

    /**
     * How long ago a monotonic moment was. It reads [nowMs], the clock the
     * screens watch, so whatever shows an age redraws as that ticks.
     */
    private fun ageOf(mono: Double?): Double? = nowMs.let { _ -> mono?.let { scheduler.monoMs - it } }

    /** A monotonic moment on the wall clock as it reads now. */
    private fun wallOf(mono: Double): Double = scheduler.nowMs - (scheduler.monoMs - mono)

    /** [relayFrameMono] on the wall clock as it reads now. */
    private val relayFrameAtMs: Double? get() = relayFrameMono?.let(::wallOf)

    /**
     * The monotonic clock minus the box's uptime, the smallest seen since
     * this carrier's hello: where a frame's uptime sits on the phone's
     * clocks. Android keeps it on the monotonic clock, so a wall clock that
     * steps moves the readings' dates at once and a late delivery never
     * does; Swift keeps it on the wall clock.
     */
    private var relayOffsetMono: Double? = null
    private val listeners = LinkedHashMap<Int, () -> Unit>()

    /**
     * A burst of messages within one display frame reaches the screens as
     * one change: the first goes at once, the rest together after it.
     */
    private var publishTimer: Cancellable? = null
    /** On the monotonic clock. */
    private var lastPublishMono: Double = Double.NEGATIVE_INFINITY

    /** Whether a source delivered a reading since the last publish. */
    private var relayDelivered = false
    private var cloudDelivered = false

    /**
     * From a start or a return to the front until the screen is live. The
     * iPhone keeps it as a signpost interval; here it only gates the
     * process's first live mark.
     */
    private var liveSpan: String? = null

    /**
     * What the band and the cards derive from, taken in the same change as
     * [session], so they never disagree while a burst waits for its frame.
     */
    private var shown by mutableStateOf(Shown())

    private data class Shown(
        val source: ReadingSource = ReadingSource.RELAY,
        val relay: SessionState = SessionState(),
        val relayFrameMono: Double? = null,
        val cloudOpen: Boolean = false,
        val cloudView: CloudView? = null,
    )

    // FTW Cloud. All null while this phone knows no home id for the box or
    // this build has no endpoint.
    private var cloud: CloudCarrier? = null

    /** The home the running session dials. */
    private var cloudHome: String? = null

    /**
     * The home id as the phone keeps it with the home, from the QR or an
     * earlier hello. The box's word at hello wins.
     */
    private var storedHome: String? = null

    /** The pairing proof for message 1, while the phone holds a code. */
    private var cloudPair: ByteArray? = null

    /**
     * The box named its home id at hello and it was not the one kept. The
     * shell keeps it with the home, so the next start can dial it.
     */
    public var learnedHome: ((String) -> Unit)? = null

    internal var cloudView: CloudView? = null
        private set
    internal var cloudIdentity: CloudIdentity? = null
        private set
    private var cloudDevice: Primitives.KeyPair? = null
    private var cloudSocket: WebSocketFactory? = null
    private var cloudEndpoint: CloudEndpoint? = null

    /**
     * Rule U's anchor as last learned, kept with the identity so a cold
     * start can age the cloud's copy of a box without a clock.
     */
    private var ruleU: CloudHome.Offset? = null
    private var cloudDirty = false

    /**
     * When the newest cloud envelope arrived, for the time of a reading the
     * anchor cannot place.
     */
    private var cloudArrivalMs: Double? = null

    /**
     * FTW Cloud's history tiles of this home, each signed by the box and
     * checked here, for the history while the box cannot answer.
     */
    internal var cloudTiles: CloudTileStore = CloudTileStore()
        private set

    /** Hear each tile taken, and with `true` each answer to `tiles.get`. */
    private val tileListeners = mutableListOf<(Boolean) -> Unit>()

    /** Where the readings on screen came from at the last change. */
    internal var source: ReadingSource = ReadingSource.RELAY
        private set

    /** Which stay in front this is, and the session's request count when it began. */
    private var visitNumber = 1
    private var visitFromRequests = 0

    /** The cloud session, for the About screen. Null while there is none. */
    public var cloudStatus: CloudCarrier.Status? by mutableStateOf(null)
        private set
    private var nextListener = 0

    /** Runs the passkey ceremony a write needs. Set by the app. */
    public var stepUp: (suspend () -> StepUpOutcome)? = null

    init {
        core.onChange = { onSession(it) }
    }

    // Lifecycle

    /**
     * Paint from cache, then let the shell connect. The cache is a carrier,
     * not a failure: it is how the first frame has something honest.
     */
    public fun start() {
        beginLiveSpan("cold start to live")
        val cached = siteId?.let { id -> files?.readJson("snapshot-$id")?.let(CachedSnapshot::decode) }?.takeIf { it.siteId == siteId }
        if (cached != null) {
            cachedAtMs = cached.savedAtMs
            cachedUptimeMs = cached.uptimeMs
            lastSnapshot = cached.timeless
        }
        if (cached != null || kept?.hello != null) core.restore(cached, kept?.hello)
        if (siteId != null) {
            files?.readJson("cloud-$siteId")?.let(CloudCache::decode)?.let { adoptCloud(it.identity, it.offset) }
        }
        scheduleClock()
    }

    /**
     * Attach a carrier. Refused once the model is gone, so a slow connect
     * can never hand an old home's stream to a new one.
     *
     * A carrier made for this call is already dialling. Waking it would
     * only report a reconnect that never happened, so it gets the deadline
     * and nothing more.
     */
    public fun connect(carrier: Carrier): Boolean {
        if (destroyed) {
            carrier.close("superseded connection")
            return false
        }
        returned()
        core.connect(carrier)
        if (documentVisible) beginResume(wake = false)
        return true
    }

    /**
     * Back from the background: a new attempt starts now. The wait the
     * band counts is this visit's, not the time the app spent hidden,
     * which said "can't reach" and greyed the plan on every return until
     * the first frame. Once per return: a reconnect loop while on screen
     * keeps its clock, so a real outage is still said as one.
     */
    private fun returned() {
        if (!suspended) return
        suspended = false
        if (relay.phase != SessionPhase.STREAMING) attemptStartedAtMs = scheduler.nowMs
    }

    public fun destroy() {
        destroyed = true
        clock?.cancel()
        resumeTimer?.cancel()
        snapshotTimer?.cancel()
        publishTimer?.cancel()
        core.onChange = null
        core.close()
        cloud?.close()
        cloud = null
        listeners.clear()
    }

    /**
     * The app went to the background. Close the session and write what is
     * on screen, once: the system may stop the app within seconds anyway,
     * and an open socket holds one of the four streams the relay allows a
     * home. The readings stay, and the band dates them until a new carrier
     * streams again.
     */
    public fun suspend() {
        if (destroyed) return
        suspended = true
        core.close()
        closeCloud()
        // After the close, so no last change of rate goes out on the wire.
        hide()
        // Settle what the screens say before the app stops.
        publishTimer?.cancel()
        publishTimer = null
        source = readingSource()
        publishNow()
        persistNow(wait = true)
    }

    /**
     * Match the stream's cadence to whether anyone can see it: this app on
     * screen, or a watch looking through it.
     */
    public fun setVisible(visible: Boolean) {
        if (visible) returned()
        appVisible = visible
        if (!visible) persistNow()
        follow()
    }

    /**
     * A watch looks at Now through this phone. While one does, the stream
     * runs as it does with the app on screen, whatever the phone's own
     * state: 1 Hz from the box, looking on FTW Cloud, and reads as for a
     * screen. Pair each call with [endWatching].
     */
    public fun beginWatching() {
        watchers += 1
        follow()
    }

    public fun endWatching() {
        watchers = max(0, watchers - 1)
        follow()
    }

    /** A watch looks: the session stays open while the app is in the background, until the look ends. */
    public val watched: Boolean get() = watchers > 0

    private fun follow() {
        if (!appVisible && watchers <= 0) {
            hide()
            return
        }
        val was = documentVisible
        documentVisible = true
        core.setTelemetryHz(1.0)
        cloud?.setLooking(true)
        if (!was) {
            visitNumber += 1
            visitFromRequests = core.requestsSent
            // A start passes through inactive on its way to the front; its
            // own interval keeps running.
            if (liveSpan == null) beginLiveSpan("foreground to live")
            beginResume(wake = relay.phase != SessionPhase.STREAMING || relayFrameMono == null)
        }
        scheduleClock()
    }

    private fun hide() {
        documentVisible = false
        core.setTelemetryHz(0.2)
        cloud?.setLooking(false)
        cancelResume()
        scheduleClock()
    }

    /** Request frames sent since the app last came to the front. */
    public val requestsThisVisit: Int get() = core.requestsSent - visitFromRequests

    /** A new network path should replace the old one without waiting. */
    public fun networkOnline() {
        if (!documentVisible) return
        cloud?.wake()
        beginResume(wake = true)
    }

    /** Pull to refresh: ask for a fresh stream in place. */
    public fun refresh() {
        core.wake()
        cloud?.wake()
    }

    // Observation for feature models

    /** Called after every change the screens see, and when the clock moves. */
    public fun observe(listener: () -> Unit): Int {
        nextListener += 1
        listeners[nextListener] = listener
        return nextListener
    }

    public fun unobserve(token: Int) {
        listeners.remove(token)
    }

    private fun notifyListeners() {
        for (f in listeners.values.toList()) f()
    }

    // Session changes

    private fun onSession(s: SessionState) {
        val previous = relay
        val now = scheduler.nowMs
        if (previous.phase == SessionPhase.STREAMING && s.phase != SessionPhase.STREAMING) {
            attemptStartedAtMs = now
        }
        // Only a streaming session is a reading arriving. Restoring the cache
        // and answering hello both move the clock and carry no reading.
        val reading = s.phase == SessionPhase.STREAMING && (previous.phase != SessionPhase.STREAMING || s.uptimeMs != previous.uptimeMs)
        // A new hello, or a box that restarted, starts the clock over.
        if (s.phase == SessionPhase.HANDSHAKING && previous.phase != SessionPhase.HANDSHAKING) relayOffsetMono = null
        if (reading) {
            val mono = scheduler.monoMs
            val offset = mono - s.uptimeMs
            val held = relayOffsetMono
            relayOffsetMono = if (held != null && s.uptimeMs >= previous.uptimeMs) min(held, offset) else offset
            relayFrameMono = mono
            relayDelivered = true
            finishResume()
        }
        relay = s
        if (s.heardFromBox && (!previous.heardFromBox || previous.cloud != s.cloud)) {
            cloudHello(s.cloud)
        }
        // Every box message over Noise that names its uptime is a chance to
        // learn rule U, once hello has named the boot it belongs to.
        val boot = s.cloud?.boot
        if (s.heardFromBox && boot != null && s.carrier in NOISE_CARRIERS && (s.uptimeMs != previous.uptimeMs || !previous.heardFromBox)) {
            learnRuleU(boot, s.uptimeMs, now)
        }
        if (s.phase == SessionPhase.STREAMING) {
            scheduleSnapshot()
            offerTimeZone(s)
        }
        publish()
        scheduleClock()
    }

    /**
     * Offers the phone's zone to a box on UTC, once per box per run. The box
     * decides; once it takes the zone it restarts, and the next hello names
     * it.
     */
    private fun offerTimeZone(s: SessionState) {
        val box = s.box ?: return
        if (box.id in zoneOffered) return
        val zone = HouseholdClock.zoneToOffer(box.tz, phoneTimeZone(), s.scopes) ?: return
        zoneOffered += box.id
        scope.launch {
            try {
                command(Contract.OP_SITE_TIME_ZONE_PROPOSE, listOf("tz" to Cbor.Text(zone)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The box decides; a zone it did not take is offered again next run.
            }
        }
    }

    /**
     * Picks where readings come from now, and draws the change: at once
     * when the screens have been still for a frame, else together with
     * whatever else arrives within it.
     */
    private fun publish() {
        source = readingSource()
        if (publishTimer != null) return
        // On the monotonic clock: a wall clock that stepped back would
        // make the last publish look ahead of now and hold every reading
        // for as long as the step.
        val since = scheduler.monoMs - lastPublishMono
        if (since >= COALESCE_MS) {
            publishNow()
            return
        }
        publishTimer = scheduler.after(COALESCE_MS - since) {
            if (destroyed) return@after
            publishTimer = null
            source = readingSource()
            publishNow()
        }
    }

    /**
     * What the screens read: the box session's state, with the cloud's
     * readings in it while the cloud is where readings come from, each value
     * with the time it was read. The clock moves in the same change, so a
     * reading redraws a screen once.
     */
    private fun publishNow() {
        val now = scheduler.nowMs
        lastPublishMono = scheduler.monoMs
        val s = composed()
        val delivered = if (source == ReadingSource.CLOUD) cloudDelivered else relayDelivered
        relayDelivered = false
        cloudDelivered = false
        val at = readingTime(source) ?: now
        val times = fieldAtMs.toMutableMap()
        for ((fid, v) in s.fields) {
            if (session.fields[fid] != v || times[fid] == null) times[fid] = at
        }
        times.keys.retainAll(s.fields.keys)
        if (delivered) {
            lastFrameAtMs = now
            readingStampMs = readingStamp(source, s) ?: at
            readingGapMs = readingGap(source)
        }
        if (times != fieldAtMs) fieldAtMs = times
        if (delivered || readingAtMs == null || s.fields.isEmpty() != session.fields.isEmpty()) {
            readingAtMs = if (s.fields.isEmpty()) null else at
        }
        // A stream, or a reading from the cloud, retires the cache's claim.
        if ((relay.phase == SessionPhase.STREAMING || (source == ReadingSource.CLOUD && delivered)) && cachedAtMs != null) cachedAtMs = null
        advanceClock()
        shown = Shown(source, relay, relayFrameMono, cloud?.status?.isOpen == true, cloudView)
        session = s
        endLiveSpanIfLive()
        notifyListeners()
    }

    /** The readings the source in use gives, aged to now. */
    private fun composed(): SessionState {
        val view = cloudView
        val identity = cloudIdentity
        if (source == ReadingSource.CLOUD && view != null && identity != null) return compose(relay, view, identity)
        return relay
    }

    /**
     * When the newest reading from a source was read, by the phone clock.
     * For the cloud that is the anchor's send time; null when it cannot be
     * placed.
     */
    private fun readingTime(from: ReadingSource): Double? = when (from) {
        ReadingSource.RELAY -> relayFrameAtMs ?: cachedAtMs
        ReadingSource.CLOUD -> cloudView?.let { view -> view.anchorSentMs(scheduler.nowMs.toLong())?.toDouble() ?: cloudArrivalMs }
    }

    /** When the box took the newest reading from a source, by the phone clock. */
    private fun readingStamp(from: ReadingSource, s: SessionState): Double? = when (from) {
        ReadingSource.RELAY -> relayOffsetMono?.let { wallOf(s.uptimeMs + it) }
        ReadingSource.CLOUD -> readingTime(ReadingSource.CLOUD)
    }

    /**
     * How long a reading from a source stands before a silence is a gap:
     * three and a half of the box's beats, or twice FTW Cloud's heartbeat
     * and a margin.
     */
    private fun readingGap(from: ReadingSource): Double = when (from) {
        ReadingSource.RELAY -> LiveTrace.GAP_MS * (if (documentVisible) 1 else 5)
        ReadingSource.CLOUD -> max(LiveTrace.GAP_MS, 2 * (cloudView?.heartbeatMs ?: 15_000L).toDouble() + 500)
    }

    // The clock

    /**
     * Arms the one timer the clock needs: the next moment something on
     * screen would change with no reading arriving. While live that is the
     * minute, the moment the stream would count as quiet, or a cloud grade
     * lapsing. A counter in seconds runs only while the band shows one.
     */
    private fun scheduleClock() {
        clock?.cancel()
        clock = null
        if (destroyed) return
        val now = scheduler.nowMs
        var next = (floor(now / 60_000) + 1) * 60_000
        if (documentVisible) {
            val since = relayFrameMono?.let { scheduler.monoMs - it }
            if (relay.phase == SessionPhase.STREAMING && since != null && since < STREAM_QUIET_AFTER_MS) {
                next = min(next, now + STREAM_QUIET_AFTER_MS - since)
            }
            if (source == ReadingSource.CLOUD) {
                cloudView?.nextGradeChange(now.toLong())?.let { next = min(next, it.toDouble()) }
            }
            if (bandCountsSeconds) {
                next = min(next, now + 1_000)
            }
        }
        clock = scheduler.after(max(1.0, next - now)) {
            if (destroyed) return@after
            clock = null
            advanceClock()
            notifyListeners()
            scheduleClock()
        }
    }

    /**
     * The band shows seconds while it counts a wait or an age under a
     * minute; the clock ticks each second only then.
     */
    private val bandCountsSeconds: Boolean
        get() {
            val band = freshness(noCarrier = false)
            if (band.wait != null) return true
            val age = ageMs
            if (band.age != null && age != null && age < 60_000) return true
            return false
        }

    private fun advanceClock() {
        nowMs = scheduler.nowMs
        val minute = floor(nowMs / 60_000) * 60_000
        if (minute != minuteMs) minuteMs = minute
    }

    // Snapshots

    private fun scheduleSnapshot() {
        if (siteId == null || files == null || snapshotTimer != null) return
        val due = max(0.0, lastSnapshotMs + SNAPSHOT_INTERVAL_MS - scheduler.nowMs)
        snapshotTimer = scheduler.after(due) {
            snapshotTimer = null
            persistNow()
        }
    }

    /**
     * Write what is on screen, unless it is what was written last. The seal
     * and the file write run off the models' thread; [wait] keeps them on
     * it, for the moment before the app stops, and lands what was queued
     * first: a file queued unchanged is not written again here.
     */
    public fun persistNow(wait: Boolean = false) {
        val siteId = siteId ?: return
        val files = files ?: return
        if (destroyed) return
        if (wait) files.settle()
        // A write was lost, on a full disk or before the store had a key:
        // what is marked as written may not be, so all of it goes again.
        if (files.takeLost()) {
            cloudDirty = true
            lastHome = null
            lastSnapshot = null
            for (keeper in fileKeepers) keeper.last = null
        }
        val identity = cloudIdentity
        if (cloudDirty && identity != null) {
            cloudDirty = false
            files.writeJson("cloud-$siteId", CloudCache(identity, ruleU).json, wait)
        }
        writeHome(siteId, files, wait)
        for (keeper in fileKeepers) {
            val data = keeper.encode() ?: continue
            if (keeper.last?.contentEquals(data) == true) continue
            keeper.last = data
            val name = "${keeper.prefix}-$siteId"
            if (wait) files.write(name, data) else files.writeLater(name, data)
        }
        if (!(session.phase == SessionPhase.STREAMING || session.fields.isNotEmpty()) || cachedAtMs != null) return
        // The cloud's ages move with the clock; take them as of now.
        val state = if (source == ReadingSource.CLOUD) composed() else session
        val snapshot = CachedSnapshot(siteId, scheduler.nowMs, state)
        if (snapshot.timeless == lastSnapshot) return
        lastSnapshot = snapshot.timeless
        lastSnapshotMs = scheduler.nowMs
        files.writeJson("snapshot-$siteId", snapshot.json, wait)
    }

    /**
     * A model's part of the home file: [fill] adds it at every write. Swift
     * changes the file in place; here [fill] returns it changed.
     */
    public fun keep(fill: (HomeCache) -> HomeCache) {
        keepers += fill
    }

    /**
     * A model's own sealed file beside the home file, `<prefix>-<site>`,
     * written on the same triggers when what [value] gives differs from
     * what was written last. Null writes nothing. Written with its keys in
     * order, so the same value is the same bytes.
     */
    public fun keepFile(prefix: String, value: () -> JsonElement?) {
        fileKeepers += FileKeeper(prefix) { value()?.sortedKeys()?.encoded() }
    }

    /** The file [keepFile] wrote for this home, as the last launch left it. */
    public fun keptFile(prefix: String): JsonElement? {
        val siteId = siteId ?: return null
        return files?.readJson("$prefix-$siteId")
    }

    /**
     * Write the home file when it says something new. Hello is the box's
     * own once it has spoken, else what the last launch kept.
     */
    private fun writeHome(siteId: String, files: SealedFiles, wait: Boolean) {
        var home = HomeCache(siteId, hello = if (relay.heardFromBox) HomeCache.Hello(relay) else kept?.hello)
        for (fill in keepers) home = fill(home)
        val read = home.asRead
        if (read == lastHome || read == HomeCache(siteId)) return
        lastHome = read
        files.writeJson("home-$siteId", home.json, wait)
    }

    // Time to live

    private fun beginLiveSpan(name: String) {
        liveSpan = name
    }

    /**
     * Ends the span the first time the screen is live after a start or a
     * return, and marks the process's first live beside its first frame.
     */
    private fun endLiveSpanIfLive() {
        if (liveSpan == null || !isLive) return
        liveSpan = null
        ProcessClock.markOnce("live")
    }

    // Waking after sleep

    /**
     * Give a foreground stream a deadline to prove itself, and with [wake]
     * ask the carrier to replace a path that may have slept stale.
     */
    private fun beginResume(wake: Boolean) {
        if (destroyed || !documentVisible) return
        resumeTimer?.cancel()
        resumeWaiting = true
        if (wake) core.wake()
        val frameAtStart = relayFrameMono
        resumeTimer = scheduler.after(FOREGROUND_FRAME_DEADLINE_MS) {
            if (destroyed || !documentVisible || relayFrameMono != frameAtStart) return@after
            core.wake()
        }
    }

    private fun finishResume() {
        if (!resumeWaiting) return
        resumeTimer?.cancel()
        resumeWaiting = false
    }

    private fun cancelResume() {
        resumeTimer?.cancel()
        resumeWaiting = false
    }

    // What the screens read

    public val role: String get() = session.role

    /** Whether to draw controls at all. Hiding is presentation; the box is what refuses. */
    public val canConfigure: Boolean get() = session.role == Contract.ROLE_OWNER

    /**
     * Before the box's hello, role and caps are this app's assumptions, and
     * a sentence about the box built on them would be invented.
     */
    public val heardFromBox: Boolean get() = session.heardFromBox
    public val paired: Boolean get() = session.box != null || session.fields.isNotEmpty()
    public val hasPassthrough: Boolean get() = Contract.CAP_API_PASSTHROUGH in session.caps

    /**
     * How the readings on screen reach us. A carrier is claimed only once it
     * has delivered a reading: an open socket is evidence of nothing.
     */
    public val carrier: CarrierKind
        get() {
            val shown = shown
            if (shown.source == ReadingSource.CLOUD) {
                if (shown.cloudOpen) return CarrierKind.CLOUD
                return if (cachedAtMs != null) CarrierKind.CACHE else CarrierKind.NONE
            }
            if (shown.relay.phase == SessionPhase.STREAMING && shown.relayFrameMono != null) return shown.relay.carrier
            return if (cachedAtMs != null) CarrierKind.CACHE else CarrierKind.NONE
        }

    public val connectionWaitMs: Double get() = max(0.0, nowMs - attemptStartedAtMs)

    /**
     * The relay turned this phone away: the home has as many phones
     * watching as it serves. Said as such, never as a fault.
     */
    public val busy: Boolean get() = session.busy

    /** The band for this home, read the way the web app's shell reads it. */
    public fun freshness(noCarrier: Boolean): Freshness.Band = Freshness.band(
        carrier = carrier,
        transport = session.carrier,
        srcState = srcState,
        ageMs = ageMs,
        phase = session.phase,
        waitMs = connectionWaitMs,
        bootPct = session.boot?.pct,
        noCarrier = noCarrier,
        busy = busy,
        lastReading = (readingAtMs ?: cachedAtMs)?.let { AppWords.clock(it, householdZone) },
    )

    /** The household's time zone, as the box names it, else the phone's. */
    internal val householdZone: ZoneId
        get() = session.box?.tz?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()

    /**
     * The box session's sources behind what Now draws. The cloud's are
     * graded by `CloudView`, not by these.
     */
    internal val nowSourceIDs: List<String> get() = nowSourceIDs(shown.relay)

    public val srcState: SourceState
        get() {
            if (session.fields.isEmpty()) return SourceState.NEVER
            val shown = shown
            val view = shown.cloudView
            if (shown.source == ReadingSource.CLOUD && view != null) return cloudState(view, nowMs)
            return relayState(shown.relay, ageOf(shown.relayFrameMono))
        }

    /** The same grade from the newest state, for choosing a source. */
    private val relaySrcState: SourceState get() = relayState(relay, relayFrameMono?.let { scheduler.monoMs - it })

    public val sinceLastFrameMs: Double
        get() {
            val since = ageOf(shown.relayFrameMono) ?: return 0.0
            return if (since < STREAM_QUIET_AFTER_MS) 0.0 else since
        }

    /**
     * Age of the oldest reading on screen. Null means unknown, which is the
     * honest answer after a box restart.
     */
    public val ageMs: Double?
        get() {
            val shown = shown
            val view = shown.cloudView
            if (shown.source == ReadingSource.CLOUD && view != null) {
                val age = cloudAge(view, nowMs) ?: return null
                val at = cachedAtMs
                if (carrier == CarrierKind.CACHE && at != null) return max(age, nowMs - at)
                return age
            }
            val r = asCached(shown.relay)
            val ages = nowSourceIDs.mapNotNull { id ->
                val src = r.sources[id] ?: return@mapNotNull null
                val age = r.uptimeMs - src.lastOkMs
                if (age < 0) null else age
            }
            val at = cachedAtMs
            if (carrier == CarrierKind.CACHE && at != null) {
                val shelf = nowMs - at
                return shelf + (ages.maxOrNull() ?: 0.0)
            }
            val oldest = ages.maxOrNull() ?: return null
            return oldest + sinceLastFrameMs
        }

    /** The state with its clock as the cache left it, while what is on screen is the cache. */
    internal fun asCached(s: SessionState): SessionState {
        val uptime = cachedUptimeMs
        if (carrier != CarrierKind.CACHE || uptime == null) return s
        return s.copy(uptimeMs = uptime)
    }

    /** Live is three claims at once: streaming, not the cache, and every source answering. */
    public val isLive: Boolean
        get() {
            val shown = shown
            val streaming = if (shown.source == ReadingSource.CLOUD) shown.cloudOpen else session.phase == SessionPhase.STREAMING
            return streaming && carrier != CarrierKind.CACHE && srcState == SourceState.LIVE
        }

    public val explanation: Explanation.Result
        get() = Explanation.explain(session.fields, session.dispatchBlockedBy, ceilingW)

    public val socPercent: Double? get() = session.fields[Contract.FID.BATTERY_SOC]?.let { (it / 10).rounded() }

    // Requests, through this layer

    public suspend fun prices(fromMs: Double, toMs: Double): Prices = core.prices(fromMs, toMs)

    public suspend fun command(op: String, args: List<Pair<String, Cbor>>, guards: List<Guard> = emptyList()): CmdResult =
        core.command(op, args, guards)

    public suspend fun api(req: ApiRequest): ApiResponse = core.api(req)

    /** One of the box's agent messages, answered with `agent.ok`. */
    public suspend fun ask(t: String, body: Cbor): Cbor = core.ask(t, body)

    /**
     * True once the session streams, false if it has not [within] ms. The
     * timer settles it even if the model is gone, so a caller always ends.
     * Its one reader on iPhone is the widgets' background refresh (A9).
     */
    internal suspend fun streaming(within: Double): Boolean {
        if (session.phase == SessionPhase.STREAMING) return true
        val wait = StreamWait()
        try {
            return suspendCancellableCoroutine { cont ->
                wait.continuation = cont
                wait.token = observe { if (session.phase == SessionPhase.STREAMING) wait.settle(true) }
                wait.timer = scheduler.after(within) { wait.settle(false) }
            }
        } finally {
            wait.timer?.cancel()
            wait.token?.let { unobserve(it) }
        }
    }

    // FTW Cloud

    /**
     * Open the home's FTW Cloud session with the same device key, once a
     * home id is known: from the box at this or an earlier hello, or as the
     * phone keeps it ([home]). It carries the readable copy while the
     * owner has it on, and the box session when the box takes the tunnel.
     *
     * [pairingCode] makes the pairing proof a phone needs while the roster
     * does not list it: a new phone, or one paired again after it was
     * removed. FTW Cloud ignores the proof from a phone the roster lists.
     */
    public fun connectCloud(
        deviceKey: Primitives.KeyPair,
        makeSocket: WebSocketFactory,
        endpoint: CloudEndpoint? = CloudEndpoint.current,
        home: String? = null,
        pairingCode: ByteArray? = null,
    ) {
        if (destroyed || isDemo) return
        cloudDevice = deviceKey
        cloudSocket = makeSocket
        cloudEndpoint = endpoint
        if (home != null && CloudWire.validHome(home)) storedHome = home
        cloudPair = null
        val stored = storedHome
        if (pairingCode != null && stored != null) {
            cloudPair = CloudWire.pairingHash(stored, pairingCode)
        }
        startCloud()
    }

    /**
     * The demo's FTW Cloud (`SimulatedCloud`), for pictures of a box that
     * goes away. It asks the person nothing.
     */
    @DebugBuildOnly
    public fun connectDemoCloud(endpoint: CloudEndpoint, makeSocket: WebSocketFactory) {
        if (!isDemo || destroyed) return
        cloudDevice = Primitives.generateKeyPair()
        cloudSocket = makeSocket
        cloudEndpoint = endpoint
        startCloud()
    }

    /** The box has not spoken to this phone, now or at an earlier launch. */
    internal val neverHeard: Boolean get() = !core.state.heardFromBox && kept?.hello == null

    /**
     * The box session always rides FTW Cloud. A cached hello never chooses
     * a different route for a new session.
     */
    public fun tunnelCloud(): CloudCarrier? {
        if (destroyed) return null
        return cloud
    }

    /**
     * An owner pauses FTW Cloud for one of the home's phones, or lifts the
     * pause. It only narrows what the box allows.
     */
    public fun suspendAtCloud(deviceID: String, on: Boolean): Boolean = cloud?.suspend(deviceID, on) ?: false

    /**
     * Whether the box said the readable copy is on for this home. A linked
     * box names its home with the copy off too, for the tunnel; its tables
     * are empty then.
     */
    public val cloudOn: Boolean get() = cloudIdentity?.copyOn ?: false

    /** How FTW Cloud's session travels now. Null while it is closed. */
    public val cloudTransport: String? get() = cloud?.transportName

    private fun startCloud() {
        if (cloud != null || destroyed) return
        val endpoint = cloudEndpoint ?: return
        val device = cloudDevice ?: return
        val socket = cloudSocket ?: return
        val home = storedHome ?: cloudIdentity?.home ?: return
        val c = CloudCarrier(endpoint, home, device, documentVisible, cloudPair, scheduler, socket)
        c.setHandlers(
            onSnapshot = { snap, at -> onCloudSnapshot(snap, at) },
            onEnvelope = { env, at -> onCloudEnvelope(env, at) },
            onStatus = { status ->
                cloudStatus = status
                publish()
                scheduleClock()
            },
        )
        cloud = c
        cloudHome = home
        cloudStatus = c.status
        c.start()
    }

    /** Close the session and keep what it delivered, which ages on screen. */
    private fun closeCloud() {
        cloud?.close()
        cloud = null
        cloudHome = null
        cloudStatus = null
        publish()
    }

    private fun adoptCloud(identity: CloudIdentity, offset: CloudHome.Offset?) {
        if (!identity.sameHome(cloudIdentity)) {
            // A session dialled from the kept home id is this home's, and may
            // carry the very session that brought this hello.
            if (cloudHome != identity.home) closeCloud()
            cloudView = CloudView(identity.home, identity.pk)
            cloudTiles = CloudTileStore()
            ruleU = null
        }
        cloudIdentity = identity
        val view = cloudView
        if (offset != null && view != null) {
            cloudView = view.learnOffset(offset.boot, offset.learnedAtMs, offset.learnedAtMs - offset.offsetMs)
            ruleU = offset
        }
    }

    /** The box answered hello: FTW Cloud is on with this key, or off. */
    private fun cloudHello(identity: CloudIdentity?) {
        if (identity == null) {
            // Off, or never on. What the cloud delivered goes with it. A
            // session that carries the box session stays: it is how this
            // hello arrived. The iPhone also drops the home's push keys and
            // its push sink here (A8).
            if (cloud?.tunnel == null) closeCloud()
            cloudView = null
            cloudIdentity = null
            cloudTiles = CloudTileStore()
            ruleU = null
            cloudDirty = false
            if (siteId != null) files?.remove("cloud-$siteId")
            publish()
            return
        }
        adoptCloud(identity, null)
        // A fresh table can name cars the last car class could not.
        takeCloudCarList(scheduler.nowMs)
        if (identity.home != storedHome) {
            storedHome = identity.home
            learnedHome?.invoke(identity.home)
        }
        cloudDirty = true
        persistNow()
        startCloud()
    }

    /**
     * Ask the box again for hello's session information: FTW Cloud's table
     * of opaque car ids lacks a car added since.
     */
    internal fun refreshHello() {
        core.refreshHello()
    }

    /** Rule U: phone time minus box uptime, the smallest seen per boot. */
    private fun learnRuleU(boot: ByteArray, uptimeMs: Double, phoneMs: Double) {
        val view = cloudView ?: return
        if (uptimeMs <= 0) return
        val up = uptimeMs.toLong()
        val now = phoneMs.toLong()
        cloudView = view.learnOffset(boot, now, up)
        val offset = now - up
        val held = ruleU
        ruleU = if (held != null && held.boot.contentEquals(boot) && held.offsetMs <= offset) {
            // Not smaller: only the time it was confirmed moves, which the
            // drift margin counts from. Kept in memory; written with the
            // next snapshot.
            CloudHome.Offset(boot, held.offsetMs, now)
        } else {
            CloudHome.Offset(boot, offset, now)
        }
        cloudDirty = true
    }

    private fun onCloudSnapshot(snapshot: CloudWire.Snapshot, at: Double) {
        var any = false
        for (env in snapshot.envelopes) {
            if (env.t != CloudWire.MSG_TILES && acceptCloud(env, at)) any = true
        }
        for (env in snapshot.envelopes) {
            if (env.t == CloudWire.MSG_TILES) takeCloudTile(env)
        }
        if (any) cloudRead(at) else publish()
        scheduleClock()
    }

    private fun onCloudEnvelope(env: CloudWire.Envelope, at: Double) {
        // Tiles are history, not the newest of a class: they skip the
        // freshness rules, and are checked and kept apart.
        when (env.t) {
            CloudWire.MSG_TILES -> {
                takeCloudTile(env)
                return
            }
            CloudTiles.MSG_TILES_END -> {
                for (f in tileListeners.toList()) f(true)
                return
            }
        }
        if (!acceptCloud(env, at)) return
        cloudRead(at)
    }

    /**
     * Check one envelope against the box's key and the freshness rules.
     * The service cannot sign, so whatever fails here never reaches a
     * screen. The iPhone also hands the chargers and the prices to the
     * widgets here (`takeCloudCars`, and `sharePrices` in
     * [takeCloudPrices]: A9).
     */
    private fun acceptCloud(env: CloudWire.Envelope, at: Double): Boolean {
        val view = cloudView ?: return false
        cloudView = try {
            view.accept(env, at.toLong())
        } catch (_: Exception) {
            return false
        }
        when (env.t) {
            CloudWire.MSG_LP, CloudWire.MSG_CAR -> takeCloudCarList(at)
            CloudWire.MSG_PRICES -> takeCloudPrices(at)
        }
        return true
    }

    /**
     * One history tile from FTW Cloud: kept only when the box signed it,
     * checked with the key the box gave this phone over Noise, and it is
     * one of the shapes the box sends. Whatever fails is never laid.
     */
    private fun takeCloudTile(env: CloudWire.Envelope) {
        val identity = cloudIdentity ?: return
        if (!CloudWire.verify(identity.pk, identity.home, env)) return
        val tile = try {
            CloudTiles.Tiles.from(env.b).also { it.check() }
        } catch (_: Exception) {
            return
        }
        cloudTiles = cloudTiles.take(tile, scheduler.nowMs.toLong())
        for (f in tileListeners.toList()) f(false)
    }

    /**
     * Hear FTW Cloud's tiles: `false` for each tile taken, `true` when an
     * answer to `tilesGet` is complete.
     */
    internal fun observeCloudTiles(listener: (Boolean) -> Unit) {
        tileListeners += listener
    }

    /**
     * When the FTW Cloud session that carries the readable copy opened, or
     * null while there is none. Tiles come only with the copy.
     */
    internal val cloudCopyOpenSinceMs: Double?
        get() {
            if (!cloudOn || cloudIdentity == null) return null
            return (cloud?.status as? CloudCarrier.Status.Open)?.sinceMs
        }

    /** Ask FTW Cloud for the tiles this phone lacks. False when nothing went out. */
    internal fun askCloudTiles(have: Map<String, String>): Boolean {
        if (cloudCopyOpenSinceMs == null) return false
        return cloud?.tilesGet(have) ?: false
    }

    private fun cloudRead(at: Double) {
        cloudArrivalMs = at
        if (readingSource() == ReadingSource.CLOUD) {
            cloudDelivered = true
            scheduleSnapshot()
        }
        publish()
        scheduleClock()
    }

    /**
     * The box's own stream is where live readings come from: straight from
     * the box, at its own rate. FTW Cloud gives the first frame before that
     * stream is up, and stands in when it falls silent. Numbers never step
     * back in time: a copy that is not live takes over only when it is at
     * least as new as what is on screen. With neither live, the newer copy
     * stays.
     */
    private fun readingSource(): ReadingSource {
        val view = cloudView
        if (view?.live == null) return ReadingSource.RELAY
        val now = scheduler.nowMs
        val relayStreaming = relay.phase == SessionPhase.STREAMING && relayFrameMono != null
        if (relayStreaming && relaySrcState == SourceState.LIVE) return ReadingSource.RELAY
        val cloudLive = cloudState(view, now) == SourceState.LIVE
        if (cloud?.status?.isOpen == true && cloudLive) return ReadingSource.CLOUD
        val cloudAt = view.anchorSentMs(now.toLong())?.toDouble()
        val relayAt = relayFrameAtMs ?: cachedAtMs ?: return ReadingSource.CLOUD
        return if ((cloudAt ?: Double.NEGATIVE_INFINITY) >= relayAt) ReadingSource.CLOUD else ReadingSource.RELAY
    }

    /**
     * The cloud's readings in the shape the box session gives them, under
     * the names the box session uses, aged to now.
     */
    private fun compose(s: SessionState, view: CloudView, identity: CloudIdentity): SessionState {
        val live = view.live ?: return s
        val now = scheduler.nowMs
        val g = view.grade(now.toLong())
        val name = { id: String -> identity.sources[id] ?: id }
        val fields = LinkedHashMap<Int, Double>()
        for ((k, v) in live.fields) {
            swiftInt(k)?.let { fields[it] = v.toDouble() }
        }
        val dict = LinkedHashMap<Int, FieldDef>()
        for (fid in fields.keys) {
            val known = relay.dict[fid]
            dict[fid] = FieldDef(known?.name ?: "", known?.unit, view.fieldSources[fid.toString()]?.firstOrNull()?.let(name))
        }
        val anchor = view.anchorReadings
        val t = (g.ageMs ?: 0L).toDouble()
        val upNow = (anchor?.uptimeMs ?: live.header.uptimeMs).toDouble() + t
        val sources = LinkedHashMap<String, Source>()
        for ((id, src) in view.sources) {
            val n = name(id)
            val age = anchor?.ages?.get(id)?.let { it.toDouble() + t } ?: (upNow - src.lastOkMs.toDouble())
            sources[n] = Source(
                kind = src.kind,
                name = relay.sources[n]?.name ?: n,
                lastOkMs = upNow - age,
                staleAfterMs = src.staleAfterMs.toDouble(),
                state = g.sources[id] ?: SourceState.NEVER,
            )
        }
        return s.copy(
            fields = fields,
            dict = dict,
            sources = sources,
            dispatchBlockedBy = live.dispatchBlockedBy.map(name),
            uptimeMs = upNow,
            carrier = if (cloud?.status?.isOpen == true) CarrierKind.CLOUD else CarrierKind.NONE,
        )
    }

    /** The cloud's grade for one field, never live without an anchor. Null when Now is not reading through FTW Cloud. */
    internal fun cloudGrade(fid: Int): SourceState? {
        val shown = shown
        if (shown.source != ReadingSource.CLOUD) return null
        val view = shown.cloudView ?: return null
        val g = view.grade(nowMs.toLong())
        var grade = g.fields[fid.toString()] ?: g.sources.values.maxOrNull() ?: SourceState.LIVE
        if (!g.anchored) grade = maxOf(grade, SourceState.STALE)
        return grade
    }

    /** The car class under the ids the box gave over Noise, dated when the box sent it. A car the table does not name is left out. */
    private fun takeCloudCarList(at: Double) {
        val view = cloudView ?: return
        val wire = view.cars ?: return
        val names = cloudIdentity?.cars ?: return
        val sent = view.sentMs(wire.header, at.toLong())?.toDouble() ?: at
        val list = wire.cars.mapNotNull { c ->
            val id = names[c.id] ?: return@mapNotNull null
            Car(
                id = id,
                name = "",
                socPermille = c.socPermille?.toInt(),
                socSource = c.socSource,
                socAgeS = c.socAgeS?.toDouble(),
                energySinceWh = c.energySinceWh.toDouble(),
                socEstimate = c.socEstimate,
                chargeLimitPermille = c.chargeLimitPermille?.toInt(),
                goal = c.goal?.let { Car.Goal(it.targetPermille.toInt(), it.readyByMin.toInt(), it.days.toInt(), it.finishAtLimit) },
                surplusOnly = c.surplusOnly,
            )
        }
        val next = Stamped(list, sent, StampOrigin.CLOUD)
        if (next != cloudCarList) cloudCarList = next
    }

    /**
     * The cloud's price window in the box session's shape, for the price
     * model. The iPhone also hands it to the widgets here (`sharePrices`,
     * A9).
     */
    private fun takeCloudPrices(at: Double) {
        val view = cloudView ?: return
        val p = view.prices ?: return
        if (p.slotMs <= 0) return
        val slots = mutableListOf<PriceSlot>()
        for (i in p.spotMinor.indices) {
            val spot = p.spotMinor[i] ?: continue
            if (i >= p.totalMinor.size) continue
            val total = p.totalMinor[i] ?: continue
            slots += PriceSlot(
                startMs = (p.t0Ms + i.toLong() * p.slotMs).toDouble(),
                durationMs = p.slotMs.toDouble(),
                spotMinor = spot.toDouble(),
                totalMinor = total.toDouble(),
            )
        }
        if (slots.isEmpty()) return
        // Swift's Int holds any rate; one past Kotlin's Int reads as none,
        // as the box session's answer reads it.
        val vat = p.vatPermille?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
        val prices = Prices(zone = p.zone, currency = p.currency, slots = slots, stale = false, vatPermille = vat)
        cloudPrices = Stamped(
            PriceEntry(fromMs = p.t0Ms.toDouble(), prices = prices, timeZone = session.box?.tz),
            asOfMs = view.sentMs(p.header, at.toLong())?.toDouble() ?: at,
            origin = StampOrigin.CLOUD,
        )
    }

    public companion object {
        internal const val NEW_FOR_MS: Double = 3 * 3_600_000.0

        /** Fields the Now screen draws. Their sources drive the freshness band. */
        internal val NOW_FIDS: List<Int> = listOf(
            Contract.FID.GRID_W,
            Contract.FID.PV_W,
            Contract.FID.BATTERY_W,
            Contract.FID.BATTERY_SOC,
            Contract.FID.LOAD_W,
            Contract.FID.EV_W,
        )

        /**
         * The box beats at least once a second, and through FTW Cloud sends
         * each reading between beats as it lands. A dropped frame is normal
         * on a phone; past a couple of beats the silence is real.
         */
        internal const val STREAM_QUIET_AFTER_MS: Double = 3_000.0

        /** How long a foreground stream gets to prove its socket still works. */
        public const val FOREGROUND_FRAME_DEADLINE_MS: Double = 2_500.0
        internal const val SNAPSHOT_INTERVAL_MS: Double = 15_000.0

        /** One display frame: what arrives within it is drawn together. */
        internal const val COALESCE_MS: Double = 16.0


        /** The box session's own carriers, over Noise: where rule U is learned. */
        private val NOISE_CARRIERS = setOf(CarrierKind.RELAY, CarrierKind.TUNNEL, CarrierKind.WEBRTC)

        internal fun nowSourceIDs(r: SessionState): List<String> {
            val ids = mutableListOf<String>()
            for (fid in NOW_FIDS) {
                if (r.fields[fid] == null) continue
                val src = r.dict[fid]?.srcId ?: continue
                if (src !in ids) ids += src
            }
            return ids
        }

        /**
         * The box session's grade for what Now draws, from the box's own
         * source states and how long the stream has been quiet.
         */
        internal fun relayState(r: SessionState, sinceFrameMs: Double?): SourceState {
            if (r.fields.isEmpty()) return SourceState.NEVER
            // Every source state was read off the disk: true when written.
            if (sinceFrameMs == null) return SourceState.STALE
            val ids = nowSourceIDs(r)
            val keys = ids.ifEmpty { r.sources.keys.toList() }
            val worst = if (keys.isEmpty()) SourceState.LIVE else keys.maxOfOrNull { r.sources[it]?.state ?: SourceState.NEVER } ?: SourceState.LIVE
            // A stream gone quiet is not live however healthy it looked.
            if (worst == SourceState.LIVE && sinceFrameMs >= STREAM_QUIET_AFTER_MS) return SourceState.LAGGING
            return worst
        }

        /**
         * The worst grade among the fields Now draws. Never live without an
         * anchor: a copy whose age cannot be checked is at best stale.
         */
        internal fun cloudState(view: CloudView, nowMs: Double): SourceState {
            val g = view.grade(nowMs.toLong())
            val graded = NOW_FIDS.mapNotNull { g.fields[it.toString()] }
            var worst = graded.maxOrNull() ?: g.sources.values.maxOrNull() ?: SourceState.LIVE
            if (!g.anchored) worst = maxOf(worst, SourceState.STALE)
            return worst
        }

        /**
         * The age of the oldest reading Now draws, by the anchor. Null when
         * the copy cannot be anchored: unverified, shown as "—".
         */
        internal fun cloudAge(view: CloudView, nowMs: Double): Double? {
            val g = view.grade(nowMs.toLong())
            val t = g.ageMs
            if (!g.anchored || t == null) return null
            val anchor = view.anchorReadings ?: return null
            val ids = NOW_FIDS.flatMap { view.fieldSources[it.toString()] ?: emptyList() }.toSet()
            val ages = ids.mapNotNull { id -> anchor.ages[id] ?: view.sources[id]?.let { anchor.uptimeMs - it.lastOkMs } }
            val oldest = ages.maxOrNull() ?: return t.toDouble()
            return (max(0L, oldest) + t).toDouble()
        }

        /**
         * The cars under the opaque ids FTW Cloud names them by, in the
         * order given. Null from a box whose hello carries no car table; a
         * car the table does not have yet is left out.
         */
        internal fun cloudCars(names: List<CloudHome.Car>, table: Map<String, String>?): List<CloudHome.Car>? {
            if (table == null) return null
            val opaque = LinkedHashMap<String, String>()
            for ((k, v) in table) opaque.putIfAbsent(v, k)
            return names.mapNotNull { c -> opaque[c.id]?.let { CloudHome.Car(it, c.id, c.name) } }
        }
    }
}

/** One model's sealed file, and what was written to it last. */
private class FileKeeper(val prefix: String, val encode: () -> ByteArray?) {
    var last: ByteArray? = null
}

/**
 * One wait for the stream, settled once. The timer settles it even if the
 * model is gone, so the caller always ends.
 */
private class StreamWait {
    var continuation: CancellableContinuation<Boolean>? = null
    var token: Int? = null
    var timer: Cancellable? = null

    fun settle(ok: Boolean) {
        val cont = continuation ?: return
        continuation = null
        timer?.cancel()
        cont.resume(ok)
    }
}

/** Where the readings on screen come from. */
internal enum class ReadingSource { RELAY, CLOUD }

/**
 * What the app keeps of a home's FTW Cloud between launches: the box's word
 * on its key and names, and rule U's anchor (`CloudHome.Offset`, with which
 * the notification check dates events too). Both came from the box over
 * Noise; neither from the service. Stored as the JSON Swift's `Codable`
 * writes for it.
 */
internal data class CloudCache(val identity: CloudIdentity, val offset: CloudHome.Offset?) {
    val json: JsonElement
        get() = buildJsonObject {
            put(
                "identity",
                buildJsonObject {
                    put("pk", byteListJson(identity.pk))
                    put("home", identity.home)
                    put("boot", byteListJson(identity.boot))
                    put("sources", JsonObject(identity.sources.mapValues { JsonPrimitive(it.value) }))
                    put("loadpoints", JsonObject(identity.loadpoints.mapValues { JsonPrimitive(it.value) }))
                    identity.cars?.let { cars -> put("cars", JsonObject(cars.mapValues { JsonPrimitive(it.value) })) }
                },
            )
            offset?.let { o ->
                put(
                    "offset",
                    buildJsonObject {
                        put("boot", byteListJson(o.boot))
                        put("offsetMs", o.offsetMs)
                        put("learnedAtMs", o.learnedAtMs)
                    },
                )
            }
        }

    companion object {
        /** The cache, or null for anything JSONDecoder would refuse. */
        fun decode(e: JsonElement): CloudCache? = try {
            val m = e as? JsonObject ?: throw JsonShape("the cloud cache is not an object")
            val i = m.optObject("identity") ?: throw JsonShape("identity is missing")
            // The home as the file has it, not worked out again from the
            // key: Swift's decoder reads every stored field as written.
            val identity = CloudIdentity(
                pk = i.byteList("pk"),
                boot = i.byteList("boot"),
                sources = i.textMap("sources") ?: throw JsonShape("sources is missing"),
                loadpoints = i.textMap("loadpoints") ?: throw JsonShape("loadpoints is missing"),
                cars = i.textMap("cars"),
                home = i.string("home"),
            )
            val offset = m.optObject("offset")?.let { o -> CloudHome.Offset(o.byteList("boot"), o.long("offsetMs"), o.long("learnedAtMs")) }
            CloudCache(identity, offset)
        } catch (_: JsonShape) {
            null
        }
    }
}

/** The same snapshot without the time it was written, to tell whether a new one says anything new. */
internal val CachedSnapshot.timeless: CachedSnapshot get() = copy(savedAtMs = 0.0)
