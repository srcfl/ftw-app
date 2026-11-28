package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Flow
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.protocol.BoxRefusal
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.Scheduler
import energy.ftw.kit.support.double
import energy.ftw.kit.support.long
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.present
import energy.ftw.kit.swiftOrder
import energy.ftw.shared.PriceDay
import energy.ftw.shared.PriceEntry
import energy.ftw.shared.charts.ZoneClock
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.Prices
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Source
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.obj
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A screen that is on screen. Models only ask the box for what someone can
 * see; a hidden tab keeps its state and stops asking.
 */
public interface Activatable {
    public fun activate()

    public fun deactivate()
}

/**
 * Repeats a read on a fixed period while [shouldRun] holds. Each read runs
 * in [scope], the owner's.
 */
internal class Poller(
    private val scheduler: Scheduler,
    private val scope: CoroutineScope,
    private val periodMs: Double,
    private val shouldRun: () -> Boolean,
    private val work: suspend () -> Unit,
) {
    private var timer: Cancellable? = null
    private var running = false
    private var busy = false
    private var again = false

    fun start() {
        if (running) return
        running = true
        tick()
    }

    fun stop() {
        running = false
        timer?.cancel()
    }

    /**
     * Read now, rather than at the next period. A confirmed action should
     * reach the screen before its next timer.
     */
    fun refresh() {
        if (busy) again = true else if (running) tick()
    }

    private fun tick() {
        timer?.cancel()
        if (!running) return
        busy = true
        again = false
        scope.launch {
            if (shouldRun()) work()
            busy = false
            if (!running) return@launch
            timer = scheduler.after(if (again) 0.0 else periodMs) { tick() }
        }
    }
}

/**
 * The dashboard's own live document, GET /api/status, every two seconds
 * while the Now screen is up. Per-driver nodes, energy today, the fuse.
 */
public class StatusWatch(private val site: SiteModel, scope: CoroutineScope) : Activatable {
    public var status: JsonElement? by mutableStateOf(null)
        private set
    public var receivedAtMs: Double? by mutableStateOf(null)
        private set
    public var fresh: Boolean by mutableStateOf(false)
        private set

    private val poller = Poller(site.scheduler, scope, periodMs = 2_000.0, shouldRun = {
        site.documentVisible && site.session.phase == SessionPhase.STREAMING && site.hasPassthrough
    }, work = { read() })
    private var expiry: Cancellable? = null
    private var active = 0L

    override fun activate() {
        active += 1
        if (active == 1L) poller.start()
    }

    override fun deactivate() {
        active = max(0L, active - 1)
        if (active == 0L) {
            poller.stop()
            fresh = false
        }
    }

    private suspend fun read() {
        try {
            val started = site.scheduler.nowMs
            val json = site.callBox(ApiMethod.GET, "/api/status")
            if (json?.obj == null) throw BoxApiError("E_BAD_BODY", "", null)
            val took = site.scheduler.nowMs - started
            status = json
            receivedAtMs = site.scheduler.nowMs
            fresh = took < MAX_AGE_MS && site.session.phase == SessionPhase.STREAMING
            expiry?.cancel()
            expiry = site.scheduler.after(max(0.0, MAX_AGE_MS - took)) { fresh = false }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            expiry?.cancel()
            fresh = false
        }
    }

    public companion object {
        public const val MAX_AGE_MS: Double = 15_000.0
    }
}

/**
 * The chargers, read every five seconds for the Now diagram and the car
 * notice. Hidden phones stop polling.
 *
 * Left out: handing each read to the widgets' car record
 * (`site.shareCars`, A9).
 */
public class ChargingWatch(private val site: SiteModel, scope: CoroutineScope) : Activatable {
    public var points: List<Loadpoint> by mutableStateOf(emptyList())
        private set
    public var fresh: Boolean by mutableStateOf(false)
        private set

    private val poller = Poller(site.scheduler, scope, periodMs = 5_000.0, shouldRun = {
        if (!(site.documentVisible && site.session.phase == SessionPhase.STREAMING && site.hasPassthrough)) {
            fresh = false
            false
        } else {
            true
        }
    }, work = { read() })
    private var expiry: Cancellable? = null
    private var active = 0L

    override fun activate() {
        active += 1
        if (active == 1L) poller.start()
    }

    override fun deactivate() {
        active = max(0L, active - 1)
        if (active == 0L) {
            poller.stop()
            fresh = false
        }
    }

    public fun refresh() {
        poller.refresh()
    }

    /** Charger watts for the diagram, zero unless fresh. */
    public val chargeW: Double get() = if (fresh) Flow.loadpointChargeW(points) else 0.0

    private suspend fun read() {
        try {
            val list = site.callBox(ApiMethod.GET, "/api/loadpoints")?.get("loadpoints")?.array
                ?: throw BoxApiError("E_BAD_BODY", "", null)
            val next = list.map(Loadpoint::from).map { lp ->
                // A charger that went out of touch keeps its last known cable.
                if (lp.charger?.available == false && points.firstOrNull { it.id == lp.id }?.pluggedIn == true) lp.copy(pluggedIn = true) else lp
            }
            points = next
            fresh = site.documentVisible && site.session.phase == SessionPhase.STREAMING
            expiry?.cancel()
            expiry = site.scheduler.after(15_000.0) { fresh = false }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fresh = false
        }
    }
}

/**
 * Prices across today and tomorrow, from local midnight, asked for again
 * when the day turns and when tomorrow's rates publish.
 *
 * It opens on the last window this phone had, from the sealed home file,
 * and keeps it over midnight: yesterday's tomorrow is today. The box's
 * answer, or FTW Cloud's copy, replaces it only when it differs.
 *
 * The days behind today are a second window and a second read, asked for
 * once a day by the screens that draw them. Both in one request would not
 * fit: two days of quarter hours is 192 slots and about 11 kB, and the box
 * drops the far end of anything past the bulk frame it has
 * (`appproto/price.go` in srcfl/ftw). Keeping them apart also leaves the
 * widgets' record exactly what it was: today forward, nothing behind.
 *
 * [zone] stands for Swift's `calendar`: the zone whose days the windows
 * start at.
 *
 * Left out, each with the step that brings it: the widgets' record a
 * launch opens on when the sealed home file has none (`cache`,
 * `CacheReader`) and handing each read to it (`site.sharePrices`): A9.
 * Whether the window misses hours (`hasHole`, which
 * takes `PriceUnits`, and which nothing on iPhone reads): A6, with the
 * price view.
 */
public class PriceModel(
    private val site: SiteModel,
    private val scope: CoroutineScope,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : Activatable {
    /** The window on screen, with when and where it came from. */
    public var window: Stamped<PriceEntry>? by mutableStateOf(site.kept?.prices?.cached)
        private set

    /**
     * The days behind today, as the box last had them. Its `fromMs` is the
     * midnight the window starts at, two days before today's.
     */
    public var past: Stamped<PriceEntry>? by mutableStateOf(null)
        private set

    /**
     * Why there are no days behind: a sentence about the wire, never about
     * the home.
     */
    public var pastProblem: String? by mutableStateOf(null)
        private set

    private var ask: LiveAsk? = null
    private var pastAsk: LiveAsk? = null
    private var active = 0L
    private var pastActive = 0L
    private var generation = 0L
    private var pastGeneration = 0L

    /** FTW Cloud's window as last taken, so it is taken once. */
    private var cloudTaken: Stamped<PriceEntry>? = null

    /**
     * The name asked under after the publish hour. It stays once
     * tomorrow's rates are here, so their arrival is no reason to ask
     * again.
     */
    private var publishedName: String? = null

    init {
        val kept = site.keptFile(PAST_FILE)?.let(PastPriceFile::decode)
        if (kept != null && kept.version == PastPriceFile.VERSION) {
            past = Stamped(PriceEntry(kept.fromMs, kept.prices, kept.timeZone), kept.asOfMs, StampOrigin.CACHE)
        }
        // Swift's closures hold the model weakly; here the site holds it
        // for as long as the site lives, which is as long as the model does.
        site.keep { it.copy(prices = window) }
        site.keepFile(PAST_FILE) {
            past?.let { PastPriceFile(fromMs = it.value.fromMs, asOfMs = it.asOfMs, prices = it.value.prices, timeZone = it.value.timeZone).json }
        }
        site.observe { takeCloud() }
    }

    public val prices: Prices? get() = window?.value?.prices
    public val fromMs: Double get() = window?.value?.fromMs ?: 0.0

    /**
     * Whether this box serves prices at all. Unknown until its hello, so a
     * screen holds the shape of a price row rather than hiding it.
     */
    public val available: Boolean
        get() = !site.heardFromBox || Contract.CAP_PRICE_SPOT in site.session.caps

    /**
     * Every slot the phone holds in a window, the days behind and the days
     * ahead as one series, each start once and the newer read winning. The
     * box is the record: where neither window has a slot there is a hole,
     * never a zero.
     */
    public fun slots(fromMs: Double, toMs: Double): List<PriceSlot> {
        val byStart = HashMap<Double, PriceSlot>()
        for (slot in (past?.value?.prices?.slots ?: emptyList()) + (prices?.slots ?: emptyList())) {
            if (slot.startMs < toMs && slot.startMs + slot.durationMs > fromMs) byStart[slot.startMs] = slot
        }
        return byStart.values.sortedBy { it.startMs }
    }

    /** One day as History's price row tells it, out of every slot the phone holds. */
    public fun day(fromMs: Double, toMs: Double, clock: ZoneClock = ZoneClock.of(zone)): PriceDay =
        PriceDay.make(slots(fromMs, toMs), fromMs = fromMs, toMs = toMs, currency = currency, clock = clock)

    private fun take(next: Stamped<PriceEntry>) {
        Stamped.taking(next, over = window)?.let { window = it }
    }

    private fun takeCloud() {
        val cloud = site.cloudPrices ?: return
        if (cloud == cloudTaken) return
        cloudTaken = cloud
        take(cloud)
    }

    public val currency: String get() = prices?.currency ?: "SEK"

    internal fun midnight(ms: Double): Double =
        Instant.ofEpochMilli(ms.toLong()).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli().toDouble()

    /**
     * The window, named by what would make it out of date: a new day, the
     * hour tomorrow's rates publish, and, while they are late, each quarter
     * hour until they come.
     */
    internal val wanted: String?
        get() {
            if (active <= 0 || Contract.CAP_PRICE_SPOT !in site.session.caps) return null
            val hour = Instant.ofEpochMilli(site.nowMs.toLong()).atZone(zone).hour
            val day = midnight(site.nowMs)
            if (hour < PUBLISH_HOUR) return "$day/pending"
            val here = hasTomorrow(after = day)
            val published = publishedName
            if (here && published != null && published.startsWith("$day/")) return published
            val name = if (here) "$day/published" else "$day/late ${(site.nowMs / 900_000).toLong()}"
            publishedName = name
            return name
        }

    /** Whether the window on screen holds tomorrow's rates. */
    internal fun hasTomorrow(after: Double): Boolean {
        val tomorrow = midnight(after + 36 * 3_600_000)
        return prices?.slots?.any { it.startMs >= tomorrow } ?: false
    }

    override fun activate() {
        active += 1
        if (ask == null) {
            ask = LiveAsk(site, scope, want = {
                // A box that says it no longer offers prices shows none. A
                // window from yesterday still holds today's prices, so it
                // stays until the new one lands.
                if (site.heardFromBox && Contract.CAP_PRICE_SPOT !in site.session.caps && window != null) window = null
                wanted
            }, ask = { load() })
        }
        ask?.evaluate()
    }

    override fun deactivate() {
        active = max(0L, active - 1)
        ask?.evaluate()
    }

    /**
     * A screen that draws days behind today asks for them too: History's
     * price row, and the price screen once it is dragged back. One read a
     * day, on its own window.
     */
    public fun activatePast() {
        pastActive += 1
        if (pastAsk == null) {
            pastAsk = LiveAsk(site, scope, want = {
                if (pastActive <= 0 || !available || !site.heardFromBox) {
                    null
                } else {
                    // Named by the day alone: the days behind do not change
                    // when tomorrow's rates publish.
                    "past prices ${pastFromMs.toLong()}"
                }
            }, ask = { loadPast() })
        }
        pastAsk?.evaluate()
    }

    public fun deactivatePast() {
        pastActive = max(0L, pastActive - 1)
        pastAsk?.evaluate()
    }

    /** The midnight the days behind start at. */
    internal val pastFromMs: Double get() = midnight(site.nowMs) - PAST_MS

    internal suspend fun load() {
        generation += 1
        val mine = generation
        val from = midnight(site.nowMs)
        val wire = try {
            site.prices(fromMs = from, toMs = from + HORIZON_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A window already drawn stays drawn; today's prices are still
            // today's. Thrown again so the ask heals.
            if (mine != generation) return
            throw e
        }
        if (mine != generation) return
        take(Stamped(PriceEntry(fromMs = from, prices = wire, timeZone = site.session.box?.tz), asOfMs = site.nowMs, origin = StampOrigin.RELAY))
    }

    /**
     * The days behind today. The answer is whatever the box has stored: its
     * prices table is never pruned, so a box that has run for a week answers
     * the whole window and a box installed yesterday answers part of it.
     * What it does not have stays a hole.
     */
    internal suspend fun loadPast() {
        pastGeneration += 1
        val mine = pastGeneration
        val from = pastFromMs
        val wire = try {
            site.prices(fromMs = from, toMs = from + PAST_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine != pastGeneration) return
            // A window already drawn stays drawn and says nothing; with
            // none, the screen says what happens now.
            if (past == null) pastProblem = failure(e)
            throw e
        }
        if (mine != pastGeneration) return
        val next = Stamped(PriceEntry(fromMs = from, prices = wire, timeZone = site.session.box?.tz), asOfMs = site.nowMs, origin = StampOrigin.RELAY)
        Stamped.taking(next, over = past)?.let { past = it }
        pastProblem = null
    }

    public companion object {
        internal const val HORIZON_MS: Double = 48 * 3_600_000.0

        /** How far behind today the box is asked for: the two days the node timelines reach back. */
        internal const val PAST_MS: Double = 48 * 3_600_000.0
        internal const val PUBLISH_HOUR: Int = 14

        /** The file the days behind are kept in, beside the home file. */
        private const val PAST_FILE = "prices-past"

        /**
         * Why the days behind are missing. A price window crosses the
         * session, not the API, so the errors are the session's: no carrier,
         * a timeout, or the box refusing. What happens now, never what broke
         * inside.
         */
        internal fun failure(error: Throwable): String {
            if (error is BoxRefusal && error.detail.code == "E_UNAVAILABLE") {
                return NodeWords.text("Your box can't send its prices right now. Still trying.")
            }
            return NodeWords.text("No prices yet. Your box is out of reach.")
        }
    }
}

/**
 * The days behind today, kept on this phone so History's price row paints
 * in frame one. Its own file: the widgets' record stays today forward.
 * Stored as the JSON Swift's `Codable` writes for it.
 */
internal data class PastPriceFile(
    val version: Int = VERSION,
    val fromMs: Double,
    val asOfMs: Double,
    val prices: Prices,
    val timeZone: String? = null,
) {
    val json: JsonElement
        get() = buildJsonObject {
            put("version", version)
            put("fromMs", fromMs)
            put("asOfMs", asOfMs)
            put("prices", Prices.json(prices))
            timeZone?.let { put("timeZone", it) }
        }

    companion object {
        const val VERSION: Int = 1

        /** The file, or null for anything JSONDecoder would refuse. */
        fun decode(e: JsonElement): PastPriceFile? = try {
            val m = e as? JsonObject ?: throw JsonShape("the file is not an object")
            val version = m.long("version")
            if (version !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("version is past an Int")
            PastPriceFile(
                version = version.toInt(),
                fromMs = m.double("fromMs"),
                asOfMs = m.double("asOfMs"),
                prices = Prices.decode(m.present("prices") ?: throw JsonShape("prices is missing")) ?: throw JsonShape("prices do not read"),
                timeZone = m.optString("timeZone"),
            )
        } catch (_: JsonShape) {
            null
        }
    }
}

/**
 * "Is FTW in control?" in one calm line, from the stream alone: lane 0
 * carries the box's dispatch block and each source's state, so the line
 * needs no request and no timer. It is green only while frames arrive and
 * the box says nothing blocks it; from a cache it is grey and dated. Core's
 * per-device control feedback joins it when lane 0 carries it (M5).
 */
public object InControl {
    public enum class Tone { OK, WARNING, NEUTRAL, STALE }

    public data class Answer(
        val tone: Tone,
        val title: String,
        val detail: String?,
    )

    /**
     * [streaming]: frames are arriving now over a live carrier.
     * [sources]: the box's own account of each device it reads.
     */
    public fun answer(
        streaming: Boolean,
        lastKnownMs: Double?,
        dispatchBlockedBy: List<String>,
        sources: Map<String, Source>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Answer {
        if (!streaming) {
            return Answer(
                Tone.STALE,
                AppWords.text("Not live right now"),
                lastKnownMs?.let { AppWords.format("Last known %@.", AppWords.clock(it, zone)) } ?: AppWords.text("Waiting for your box."),
            )
        }
        if (dispatchBlockedBy.isNotEmpty()) {
            return Answer(
                Tone.WARNING,
                AppWords.text("FTW is not in control right now"),
                AppWords.text("A meter stopped reporting. Your home runs on grid power as usual."),
            )
        }
        val quiet = sources.values.filter { it.state == SourceState.STALE || it.state == SourceState.DOWN }.sortedWith(compareBy(swiftOrder) { it.name })
        val first = quiet.firstOrNull()
        if (first != null) {
            val title = if (quiet.size == 1) {
                AppWords.format("%@ is not reporting", noun(first.kind))
            } else {
                AppWords.format("%@ devices are not reporting", quiet.size.toString())
            }
            return Answer(Tone.WARNING, title, first.name.ifEmpty { null })
        }
        return Answer(Tone.OK, AppWords.text("Yes, FTW is in control"), AppWords.text("Nothing blocks it, and every device reports."))
    }

    internal fun noun(kind: String): String = when (kind) {
        "meter" -> AppWords.text("The meter")
        "inverter" -> AppWords.text("The inverter")
        "battery" -> AppWords.text("The battery")
        "charger", "ev" -> AppWords.text("The charger")
        else -> AppWords.text("A device")
    }
}
