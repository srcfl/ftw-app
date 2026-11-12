package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Flow
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.kit.swiftOrder
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Source
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.obj
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.time.ZoneId
import kotlin.math.max

// NowModels.swift. Left out, each with the step that brings it:
// `PriceModel` and `PastPriceFile` (A9). The price window and the days
// behind are `Stamped<PriceEntry>`, the widgets' price record, and so is
// what FTW Cloud and the cache hand it; a launch opens on the widgets'
// record through `CacheReader`. What would be left without them
// (`available`, `midnight`, `pastFromMs`, `failure`) is no model, and
// `PastPriceFile` has no other reader or writer.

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
