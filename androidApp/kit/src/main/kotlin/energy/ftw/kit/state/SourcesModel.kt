package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.rounded
import energy.ftw.kit.swiftOrder
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs
import kotlin.math.max

/**
 * A node's devices one by one, for a home with more than one: two
 * inverters, two batteries, two chargers. Lane 0 carries the home's totals
 * and each device's freshness, not each device's watts, so those are read
 * from the box's own status document.
 *
 * Read when a node's view opens and again when that node's total moves
 * enough to change the split; never on a timer. Each row says when it was
 * read and whether its device is live, from the stream.
 *
 * Confined to the models' thread. [scope] is the owner's, for the read.
 */
public class SourcesModel(private val site: SiteModel, private val scope: CoroutineScope) {
    public data class Device(
        /** The driver's name, as the box names it. */
        val name: String,
        /** Watts as the node shows them, never signed. */
        val watts: Double,
        /** What the reading means for this node, signed as the node shows it. */
        val shownW: Double,
        val levelPct: Double?,
    ) {
        public val id: String get() = name
    }

    public var devices: Map<EnergyNode, List<Device>> by mutableStateOf(emptyMap())
        private set
    public var readAtMs: Double? by mutableStateOf(null)
        private set

    private val watching = LinkedHashMap<EnergyNode, Int>()
    private var token: Int? = null
    private var inFlight = false
    private val totalsAtRead = LinkedHashMap<EnergyNode, Double>()
    private var failedAtMs: Double? = null

    public fun activate(node: EnergyNode) {
        watching[node] = (watching[node] ?: 0) + 1
        if (token == null) token = site.observe { check() }
        check(force = true)
    }

    public fun deactivate(node: EnergyNode) {
        watching[node] = max(0, (watching[node] ?: 0) - 1)
        val token = token
        if (watching.values.all { it == 0 } && token != null) {
            site.unobserve(token)
            this.token = null
        }
    }

    /** Only a node with two devices or more has a split worth showing. */
    public fun split(node: EnergyNode): List<Device>? {
        val list = devices[node] ?: return null
        return if (list.size >= 2) list else null
    }

    private fun check(force: Boolean = false) {
        if (inFlight || site.session.phase != SessionPhase.STREAMING || !site.hasPassthrough || !site.documentVisible) return
        val now = site.nowMs
        val failed = failedAtMs
        if (failed != null && now - failed < LiveAsk.RETRY_MS) return
        // Never read yet (the view opened before the stream did): read now.
        val at = readAtMs
        if (at != null && now - at < MIN_GAP_MS) return
        if (!force && readAtMs != null) {
            // A home with one device per node has no split to keep up.
            if (watching.none { (node, n) -> n > 0 && (devices[node]?.size ?: 0) >= 2 }) return
            val moved = watching.any { (node, n) ->
                if (n <= 0) return@any false
                val w = site.session.fields[node.fid] ?: return@any false
                val before = totalsAtRead[node] ?: return@any false
                abs(w - before) > max(MOVE_W, abs(before) * MOVE_SHARE)
            }
            if (!moved) return
        }
        // Claimed before the read runs, so two checks in one turn read once.
        inFlight = true
        scope.launch { read() }
    }

    private suspend fun read() {
        try {
            val fields = site.session.fields
            try {
                val status = withContext(ReadOrder.STATUS) { site.callBox(ApiMethod.GET, "/api/status") }
                devices = devices(status)
                readAtMs = site.nowMs
                failedAtMs = null
                for (node in EnergyNode.entries) {
                    val total = fields[node.fid]
                    if (total != null) totalsAtRead[node] = total else totalsAtRead.remove(node)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The totals above are from the stream and stay true; the
                // split waits for the next read.
                failedAtMs = site.nowMs
            }
        } finally {
            inFlight = false
        }
    }

    public companion object {
        /** A total that moved this much since the last read asks again. */
        internal const val MOVE_W: Double = 150.0
        internal const val MOVE_SHARE: Double = 0.15

        /**
         * Never more often than this, however much the total moves, and not
         * again on opening another node's view within it.
         */
        internal const val MIN_GAP_MS: Double = 30_000.0

        /**
         * Per-driver readings from GET /api/status, by node. Drivers the box
         * calls offline or disabled are not devices at work.
         */
        internal fun devices(status: JsonElement?): Map<EnergyNode, List<Device>> {
            val out = LinkedHashMap<EnergyNode, MutableList<Device>>()
            fun add(node: EnergyNode, d: Device) {
                out.getOrPut(node) { mutableListOf() } += d
            }
            val drivers = status?.get("drivers")?.obj ?: emptyMap()
            for ((name, d) in drivers.entries.sortedWith(compareBy(swiftOrder) { it.key })) {
                val st = d["status"]?.string ?: ""
                if (st == "offline" || st == "disabled" || d["not_running"]?.bool == true) continue
                d["pv_w"]?.number?.let { p -> add(EnergyNode.SOLAR, Device(name, abs(p), -p, null)) }
                d["bat_w"]?.number?.let { b ->
                    add(EnergyNode.BATTERY, Device(name, abs(b), b, d["bat_soc"]?.number?.let { (it * 100).rounded() }))
                }
                d["ev_w"]?.number?.let { e -> add(EnergyNode.CAR, Device(name, abs(e), e, null)) }
                d["meter_w"]?.number?.let { m -> add(EnergyNode.GRID, Device(name, abs(m), m, null)) }
            }
            return out
        }
    }
}

/** One device's freshness, from the stream's sources keyed by driver. */
public fun SiteModel.deviceFreshness(name: String): NodeFreshness {
    val src = session.sources[name]
    var state = src?.state ?: SourceState.NEVER
    var age = src?.let { s ->
        val a = session.uptimeMs - s.lastOkMs
        if (a < 0) null else a
    }
    val at = cachedAtMs
    if (carrier == CarrierKind.CACHE && at != null) {
        if (state == SourceState.LIVE) state = SourceState.STALE
        age = (age ?: 0.0) + max(0.0, nowMs - at)
    } else if (sinceLastFrameMs > 0 && state == SourceState.LIVE) {
        state = SourceState.LAGGING
    }
    return NodeFreshness(carrier = carrier, srcState = state, ageMs = age, sourceName = src?.name ?: name)
}
