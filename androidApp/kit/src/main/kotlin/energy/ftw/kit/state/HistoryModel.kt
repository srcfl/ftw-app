package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.protocol.BoxRefusal
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.shared.SessionPhase
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.base64Encode
import energy.ftw.kit.support.bool
import energy.ftw.kit.support.data
import energy.ftw.kit.support.double
import energy.ftw.kit.support.long
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.string
import energy.ftw.kit.support.texts
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.HeldTile
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.HistEnd
import energy.ftw.wire.protocol.HistGap
import energy.ftw.wire.protocol.HistQuery
import energy.ftw.wire.protocol.HistoryGeometry
import energy.ftw.wire.protocol.MISSING_SAMPLE
import energy.ftw.wire.protocol.Resolution
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The last 48 hours of the home, from the box's history tiles: one query
 * at five minutes serves every node, so opening the battery after the sun
 * asks nothing new.
 *
 * Closed tiles never change. They are sealed as `tiles-<site>` with the
 * tile still filling, so a node's history draws in frame one after a
 * kill, and the box is told which it already sent: only the tile still
 * filling crosses the wire again. That open tile stays on screen until
 * its replacement lands, so the right edge never pulls back.
 *
 * The window is primed once after the first live frame, newest tile
 * first, and asked for again when the five minutes turn while a node's
 * view is open.
 *
 * While the box cannot answer, FTW Cloud's copy can: it keeps the box's
 * signed tiles of the last 48 hours. They are asked for once per cloud
 * session and laid over what the phone holds, closed tiles being the same
 * bytes either way. They are dated, never live: [cloudUpToMs] says where
 * they end, and the box's own answer replaces them the moment it comes.
 *
 * The twin of HistoryModel.swift. [zone] stands for Swift's `calendar`:
 * the zone whose midnight starts today. Each ask runs in [scope], the
 * owner's.
 */
public class HistoryModel(
    private val site: SiteModel,
    private val scope: CoroutineScope,
    public val zone: ZoneId = ZoneId.systemDefault(),
) {
    public var frame: HistoryGeometry.Frame? by mutableStateOf(null)
        private set
    public var gaps: List<HistGap> by mutableStateOf(emptyList())
        private set

    /** The box answered at least once for this home since launch. */
    public var loaded: Boolean by mutableStateOf(false)
        private set
    public var loading: Boolean by mutableStateOf(false)
        private set

    /** A sentence about the wire, never about the home. */
    public var problem: String? by mutableStateOf(null)
        private set

    /** What is shown came partly from FTW Cloud's copy, since the box last answered. */
    public var fromCloud: Boolean by mutableStateOf(false)
        private set

    /**
     * Where FTW Cloud's copy ends: the end of the newest five minutes with
     * a value. Null unless what is shown came from it.
     */
    public var cloudUpToMs: Double? by mutableStateOf(null)
        private set

    /**
     * The steps [withoutFillingSteps] took from the box's tile still
     * filling: on their way, not holes, until the box sends them closed.
     */
    public var stillFilling: ClosedOpen? by mutableStateOf(null)
        private set

    /** Swift's `Range<Double>`: [start] up to, not including, [end]. */
    public data class ClosedOpen(val start: Double, val end: Double) {
        public operator fun contains(t: Double): Boolean = t >= start && t < end
    }

    private var ask: LiveAsk? = null
    private var active = 0

    // `token` in Swift: an answer for an older ask lands unheard.
    private var token = 0

    /** Closed tiles, by id. Immutable once closed. */
    private var tiles: MutableMap<String, HistChunk> = HashMap()

    /**
     * The tile still filling, as last sent less its steps still filling
     * ([withoutFillingSteps]): drawn until its replacement lands, never
     * offered to the box as held.
     */
    private var open: HistChunk? = null

    /** The window has been asked for once since launch. */
    private var primed = false

    /** Tiles that land within one display frame are drawn as one change. */
    private var drawing: Cancellable? = null

    /** The load on the wire. A second caller waits for it rather than asking again. */
    private var running: CompletableDeferred<Unit>? = null

    /**
     * The closed tiles shown that came from FTW Cloud's copy, not from the
     * box. The box's own tiles win; a copy's tile replaces only a copy's.
     */
    private val fromCopy = HashSet<String>()

    /** The FTW Cloud session last asked for tiles, by when it opened, and whether its answer is complete. */
    private var cloudAsked: Double? = null
    private var cloudAsking by mutableStateOf(false)
    private var cloudAnswered by mutableStateOf(false)

    init {
        val kept = site.keptFile(TILES_FILE)?.let(TileFile::decode)
        if (kept != null && kept.version == TileFile.VERSION) {
            for (tile in kept.tiles.map { it.chunk }) {
                if (tile.partial) open = tile else tiles[tile.tileId] = tile
            }
            val (plan, from, to) = window()
            show(plan, from, to)
        }
        // Swift's closures hold the model weakly; here the site holds it
        // for as long as the site lives, which is as long as the model does.
        site.keepFile(TILES_FILE) { file?.json }
        ask = LiveAsk(site, scope, want = {
            if (!site.documentVisible || !available || !(active > 0 || !primed)) {
                null
            } else {
                // The window ends now, so which five minutes "now" is belongs
                // in the name; otherwise the right edge says "now" all day.
                "history ${(site.nowMs / STEP_MS).toLong()}"
            }
        }, ask = { load() })
        site.observeCloudTiles { end -> cloudTiles(end) }
        site.observe { askCloud() }
    }

    /** Whether this box keeps history at all. Unknown until its hello. */
    public val available: Boolean
        get() = !site.heardFromBox || Contract.CAP_HISTORY_5M in site.session.caps

    public fun activate() {
        active += 1
        ask?.evaluate()
        askCloud()
    }

    public fun deactivate() {
        active = max(0, active - 1)
        ask?.evaluate()
    }

    private data class Window(val plan: HistoryGeometry.TilePlan, val from: Double, val to: Double)

    /** The 48 hours that end now, as tiles. */
    private fun window(): Window {
        val to = site.nowMs
        val from = to - SPAN_MS
        return Window(HistoryGeometry.plan(Resolution.FIVE_MINUTES, fromMs = from, toMs = to, maxPoints = MAX_POINTS), from, to)
    }

    /**
     * Ask for the window, or wait for the ask already on the wire. It runs
     * in the owner's scope, as the iPhone starts its own task for it, so a
     * first caller that is cancelled leaves it to land for the others.
     */
    internal suspend fun load() {
        val read = running ?: CompletableDeferred<Unit>().also { done ->
            running = done
            scope.launch(currentCoroutineContext()[ReadOrder] ?: EmptyCoroutineContext, start = CoroutineStart.UNDISPATCHED) {
                try {
                    fetchWindow()
                    done.complete(Unit)
                } catch (e: Throwable) {
                    done.completeExceptionally(e)
                } finally {
                    if (running === done) running = null
                }
            }
        }
        read.await()
    }

    private suspend fun fetchWindow() {
        token += 1
        val mine = token
        val (plan, from, to) = window()
        if (frame == null && (tiles.isNotEmpty() || open != null)) show(plan, from, to)
        loading = true
        try {
            // With older tiles missing too, the tile still filling comes
            // first, so the right edge draws before the rest.
            val newest = plan.tiles.lastOrNull()
            if (newest != null && plan.tiles.dropLast(1).any { tiles[it.tileId] == null }) {
                fetch(HistQuery(series = SERIES, res = Resolution.FIVE_MINUTES, fromMs = newest.startMs, toMs = to, maxPoints = MAX_POINTS), plan, from, to, mine)
                if (mine != token) return
            }
            val held = plan.tiles.mapNotNull { tiles[it.tileId] }.map { HeldTile(it.tileId, it.etag) }
            val end = fetch(HistQuery(series = SERIES, res = Resolution.FIVE_MINUTES, fromMs = from, toMs = to, have = held, maxPoints = MAX_POINTS), plan, from, to, mine)
            if (mine != token) return
            drawing?.cancel()
            drawing = null
            // Tiles that fell out of the window are not kept.
            val ids = plan.tiles.map { it.tileId }.toSet()
            tiles = tiles.filterKeys { it in ids }.toMutableMap()
            val o = open
            if (o != null && o.tileId !in ids) {
                open = null
                stillFilling = null
            }
            show(plan, from, to)
            gaps = end.gaps
            loaded = true
            primed = true
            problem = null
            // The box's own answer: FTW Cloud's copy has nothing to add.
            fromCloud = false
            cloudUpToMs = null
        } catch (e: Exception) {
            if (mine == token) problem = failure(e, hadSome = frame != null)
            throw e
        } finally {
            if (mine == token) loading = false
        }
    }

    private suspend fun fetch(query: HistQuery, plan: HistoryGeometry.TilePlan, from: Double, to: Double, mine: Int): HistEnd =
        site.core.history(query) { chunk ->
            if (mine != token) return@history
            if (chunk.partial) {
                val now = site.nowMs
                open = withoutFillingSteps(chunk, receivedAtMs = now)
                stillFilling = fillingSteps(chunk, receivedAtMs = now)
            } else {
                tiles[chunk.tileId] = chunk
                fromCopy.remove(chunk.tileId)
                if (open?.tileId == chunk.tileId) {
                    open = null
                    stillFilling = null
                }
            }
            // Drawn as the tiles arrive, a display frame at a time: a tile
            // still on its way is a bridge the next one grows into.
            if (drawing != null) return@history
            drawing = site.scheduler.after(SiteModel.COALESCE_MS) {
                drawing = null
                show(plan, from, to)
            }
        }

    // FTW Cloud's copy

    /** The box streams: it answers for itself. */
    private val boxAnswers: Boolean get() = site.session.phase == SessionPhase.STREAMING

    /**
     * While the box cannot answer, ask FTW Cloud once per session for the
     * tiles this phone lacks: the closed tiles held go as `have`.
     */
    private fun askCloud() {
        if (boxAnswers || !available || !site.documentVisible) return
        val since = site.cloudCopyOpenSinceMs ?: return
        if (cloudAsked == since) return
        cloudAsked = since
        cloudAnswered = false
        val (plan) = window()
        val have = HashMap<String, String>()
        for (p in plan.tiles) tiles[p.tileId]?.let { have[it.tileId] = it.etag }
        cloudAsking = site.askCloudTiles(have)
        takeCloud()
    }

    private fun cloudTiles(end: Boolean) {
        if (end && cloudAsking) {
            cloudAsking = false
            cloudAnswered = true
        }
        takeCloud()
    }

    /**
     * FTW Cloud's tiles onto what is shown, unless the box answered while
     * it streams. A closed tile is the box's bytes and fills in; the tile
     * still filling is taken only when it reaches further than the one
     * shown.
     */
    private fun takeCloud() {
        if (boxAnswers && loaded) return
        val (plan, from, to) = window()
        val ids = plan.tiles.map { it.tileId }.toSet()
        var took = false
        for (c in site.cloudTiles.laid) {
            if (c.tileId !in ids) continue
            if (c.partial) {
                if (tiles[c.tileId] != null || reach(c) <= (open?.let(::reach) ?: Double.NEGATIVE_INFINITY)) continue
                open = c
                stillFilling = null
            } else {
                val held = tiles[c.tileId]
                // The box's own tile wins over the copy's.
                if (held != null && (held.etag == c.etag || c.tileId !in fromCopy)) continue
                tiles[c.tileId] = c
                fromCopy.add(c.tileId)
                if (open?.tileId == c.tileId) {
                    open = null
                    stillFilling = null
                }
            }
            took = true
        }
        if (took) fromCloud = true
        show(plan, from, to)
        // Nothing new, as after a launch with the box still away and the
        // copy's tiles already in the file: what is shown is FTW Cloud's
        // copy all the same until the box answers, and is dated as one;
        // unless the file reaches further than the copy, which then is the
        // box's.
        val end = frame?.let(::dataEndMs)
        if (!fromCloud && !loaded && cloudAnswered && end != null) {
            val reach = site.cloudTiles.laid.filter { it.tileId in ids }.maxOfOrNull(::reach)
            if (reach != null && reach >= end) fromCloud = true
        }
        cloudUpToMs = if (fromCloud) frame?.let(::dataEndMs) else null
    }

    /**
     * "From FTW Cloud · up to 17:15": where the shown history came from
     * and where it ends, dated so it never reads as now. Null unless it
     * came from FTW Cloud's copy.
     */
    public fun cloudNote(nowMs: Double, zone: ZoneId = ZoneId.systemDefault()): String? {
        val at = cloudUpToMs ?: return null
        val today = day(at, zone) == day(nowMs, zone)
        return NodeWords.format("From FTW Cloud · up to %@", if (today) AppWords.clock(at, zone) else AppWords.day(at, nowMs, zone))
    }

    /**
     * The closed tiles and the open one, laid on the window. Past the open
     * tile's newest value nothing is known yet: those steps have not
     * arrived, so they read as on their way, not as a hole the box has.
     */
    private fun show(plan: HistoryGeometry.TilePlan, from: Double, to: Double) {
        val ids = plan.tiles.map { it.tileId }
        val have = HashMap<String, HistChunk>()
        for ((id, t) in tiles) if (id in ids) have[id] = t
        val o = open
        if (o != null && have[o.tileId] == null && o.tileId in ids) have[o.tileId] = o
        var assembled = HistoryGeometry.assemble(plan, names = SERIES, tiles = have)
        val index = if (o != null && have[o.tileId] == o) ids.indexOf(o.tileId) else -1
        if (index >= 0) {
            val perTile = plan.tiles.firstOrNull()?.points ?: 0
            val base = index * perTile
            val filled = assembled.columns.maxOfOrNull { column ->
                (base until min(column.size, base + perTile)).lastOrNull { column[it] != MISSING_SAMPLE } ?: (base - 1)
            } ?: (base - 1)
            val end = min(assembled.arrived.size, base + perTile)
            if (filled + 1 < end) {
                val arrived = assembled.arrived.toMutableList()
                for (i in (filled + 1) until end) arrived[i] = false
                assembled = assembled.copy(arrived = arrived)
            }
        }
        val next = HistoryGeometry.clip(assembled, fromMs = from, toMs = to)
        if (next != frame) frame = next
    }

    /** What `tiles-<site>` keeps: the closed tiles in the window and the open one. */
    internal val file: TileFile?
        get() {
            val kept = tiles.values.sortedBy { it.startMs } + listOfNotNull(open)
            return if (kept.isEmpty()) null else TileFile(tiles = kept.map(TileFile::Tile))
        }

    // What a node draws

    /**
     * One node's samples from [fromMs], as shown (solar as what it made),
     * with a hole where the box recorded nothing.
     */
    public fun samples(node: EnergyNode, fromMs: Double): List<HistorySample> {
        val frame = frame ?: return emptyList()
        return samples(frame, node, fromMs, untilMs = cloudUpToMs, fetching = pending, stillFilling = stillFilling)
    }

    /**
     * A tile not here yet is on its way: while the box or FTW Cloud is
     * asked, or before either has answered once and nothing has failed.
     */
    internal val pending: Boolean get() = loading || cloudAsking || (!loaded && problem == null && !cloudAnswered)

    /** Local midnight today, on the phone's clock. */
    public val midnightMs: Double
        get() = Instant.ofEpochMilli(site.nowMs.toLong()).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli().toDouble()

    /**
     * Energy since midnight, from the same tiles the chart draws. Null
     * until the phone has been told any of today ([told]).
     */
    public fun today(node: EnergyNode): EnergyToday? {
        val frame = frame ?: return null
        if (node.series !in frame.names) return null
        val samples = samples(frame, node, midnightMs, untilMs = cloudUpToMs, fetching = pending, stillFilling = stillFilling)
        return told(samples, fromMs = midnightMs, answered = (loaded || cloudAnswered) && !pending)
    }

    public companion object {
        /**
         * The registry's names of what the tiles carry. The car is not among
         * them: the box keeps no `ev_w` tiles ([CarEnergyModel] reads the car).
         */
        public val SERIES: List<String> = listOf("grid_w", "pv_w", "battery_w", "load_w")
        public const val SPAN_MS: Double = 48 * 3_600_000.0
        internal const val MAX_POINTS: Int = 1500
        internal const val STEP_MS: Double = 300_000.0
        internal const val TILES_FILE: String = "tiles"

        private fun day(ms: Double, zone: ZoneId) = Instant.ofEpochMilli(ms.toLong()).atZone(zone).toLocalDate()

        /**
         * The box's tile still filling, less the steps that had not closed
         * when it came: the box sends such a step as energy so far over the
         * whole step, so a fifth of its mean one minute in. Those steps are
         * on their way until the box sends them closed, never read as their
         * mean. FTW Cloud's copy holds closed steps only and is taken as it
         * is.
         */
        internal fun withoutFillingSteps(c: HistChunk, receivedAtMs: Double): HistChunk {
            val columns = HistoryGeometry.unpack(c.data, seriesCount = c.series.size).map { it.toMutableList() }
            var changed = false
            for (s in columns.indices) {
                for (i in columns[s].indices) {
                    if (columns[s][i] != MISSING_SAMPLE && c.startMs + (i + 1) * c.stepMs > receivedAtMs) {
                        columns[s][i] = MISSING_SAMPLE
                        changed = true
                    }
                }
            }
            if (!changed) return c
            val data = HistoryGeometry.pack(columns)
            return c.copy(data = data, etag = HistoryGeometry.etag(data))
        }

        /** The steps [withoutFillingSteps] takes from [c], start to end, or null. */
        internal fun fillingSteps(c: HistChunk, receivedAtMs: Double): ClosedOpen? {
            val columns = HistoryGeometry.unpack(c.data, seriesCount = c.series.size)
            val points = columns.maxOfOrNull { it.size } ?: 0
            val cut = (0 until points).filter { i ->
                c.startMs + (i + 1) * c.stepMs > receivedAtMs && columns.any { i < it.size && it[i] != MISSING_SAMPLE }
            }
            val first = cut.firstOrNull() ?: return null
            val last = cut.last()
            return ClosedOpen(c.startMs + first * c.stepMs, c.startMs + (last + 1) * c.stepMs)
        }

        /** Where a tile's values end: the end of its newest step with a value in any series, or its start. */
        internal fun reach(c: HistChunk): Double {
            val columns = HistoryGeometry.unpack(c.data, seriesCount = c.series.size)
            val last = columns.mapNotNull { col -> col.indexOfLast { it != MISSING_SAMPLE }.takeIf { it >= 0 } }.maxOrNull()
            return c.startMs + ((last ?: -1) + 1) * c.stepMs
        }

        /** The end of a frame's newest step with a value, null when it has none. */
        internal fun dataEndMs(frame: HistoryGeometry.Frame): Double? {
            val last = frame.columns.mapNotNull { col -> col.indexOfLast { it != MISSING_SAMPLE }.takeIf { it >= 0 } }.maxOrNull()
            return last?.let { frame.time(it) + frame.stepMs }
        }

        internal fun failure(error: Throwable, hadSome: Boolean): String {
            if (error is BoxRefusal && error.detail.code == "E_UNAVAILABLE") {
                return NodeWords.text("Your box can't send its history right now. Still trying.")
            }
            return if (hadSome) NodeWords.text("Not up to date. Your box is out of reach.") else NodeWords.text("No history yet. Your box is out of reach.")
        }

        /**
         * [fetching]: a hole whose tile has not arrived is on its way, not
         * known to be empty. [stillFilling]: the steps taken from the box's
         * tile still filling are on their way however the ask went.
         * [untilMs]: where FTW Cloud's copy ends. What follows is not in the
         * copy, which says nothing about whether the box recorded it, so it
         * is left out rather than counted as a hole.
         */
        internal fun samples(
            frame: HistoryGeometry.Frame,
            node: EnergyNode,
            fromMs: Double,
            untilMs: Double? = null,
            fetching: Boolean = false,
            stillFilling: ClosedOpen? = null,
        ): List<HistorySample> {
            if (node.series !in frame.names) return emptyList()
            val out = ArrayList<HistorySample>(frame.points)
            for (i in 0 until frame.points) {
                val t = frame.time(i)
                if (!(t + frame.stepMs > fromMs && t < (untilMs ?: Double.POSITIVE_INFINITY))) continue
                val watts = frame.value(node.series, i)?.let { node.shown(it.toDouble()) }
                val onItsWay = fetching || stillFilling?.contains(t) == true
                out.add(HistorySample(startMs = t, stepMs = frame.stepMs, watts = watts, fetching = watts == null && onItsWay && !frame.hasArrived(i)))
            }
            return out
        }

        /**
         * A day the phone has been told: once any sample since [fromMs] has a
         * value, or once the box or FTW Cloud has answered for the day and
         * nothing is on its way, when its holes are what it recorded. Until
         * then null, so a day not told never reads as zero, and a tile on its
         * way never counts as missing.
         */
        internal fun told(samples: List<HistorySample>, fromMs: Double, answered: Boolean): EnergyToday? {
            val any = samples.any { it.watts != null }
            if (!(any || (answered && samples.isNotEmpty() && samples.none { it.fetching }))) return null
            return EnergyToday.sum(samples, fromMs = fromMs)
        }
    }
}

/** One step of a node's history: mean watts as shown, null for a hole. */
public data class HistorySample(
    val startMs: Double,
    val stepMs: Double,
    /**
     * Signed as the node shows it: positive for solar making power, the
     * battery charging, the home buying, the house using.
     */
    val watts: Double?,
    /**
     * A hole that is only not here yet: its tile is on its way. A hole
     * that is not fetching is one the box has no record for.
     */
    val fetching: Boolean = false,
) {
    public val id: Double get() = startMs
}

/**
 * A node's history as the chart draws it: one point per step on a fixed
 * grid, so a point keeps its identity as data arrives; a break where the
 * box has no record; and over a stretch still being fetched, a straight
 * estimate between the measured points either side, never a value.
 */
public object HistoryPlot {
    public data class Point(
        /** The middle of the step, or `fromMs` for a step cut by it. */
        val t: Double,
        val v: Double,
        val kind: Kind,
        /**
         * Measured points in the same run join; a hole the box confirms
         * starts a new run. Estimates carry the run they bridge from.
         */
        val run: Int,
        /**
         * The step's start: the same for a point whether it is estimated
         * or measured, so the one can grow into the other.
         */
        val id: Double,
    ) {
        public enum class Kind { MEASURED, ESTIMATE }
    }

    public fun points(samples: List<HistorySample>, fromMs: Double): List<Point> {
        val out = ArrayList<Point>(samples.size)
        var run = 0
        var last: Point? = null
        val waiting = ArrayList<HistorySample>()
        fun t(s: HistorySample): Double = max(fromMs, s.startMs + s.stepMs / 2)

        fun settleWaiting(next: Point?) {
            try {
                if (waiting.isEmpty()) return
                // A bridge needs a measured point on each side; without one the
                // stretch is simply not drawn yet.
                val a = last
                if (a == null || a.kind != Point.Kind.MEASURED || next == null) {
                    run += 1
                    return
                }
                for (s in waiting) {
                    val x = t(s)
                    val f = if (next.t == a.t) 0.0 else (x - a.t) / (next.t - a.t)
                    out.add(Point(t = x, v = a.v + (next.v - a.v) * f, kind = Point.Kind.ESTIMATE, run = run, id = s.startMs))
                }
                // The measured line breaks under the bridge, so it never claims
                // a value there.
                run += 1
            } finally {
                waiting.clear()
            }
        }

        for (s in samples) {
            val w = s.watts
            if (w != null) {
                val p = Point(t = t(s), v = w, kind = Point.Kind.MEASURED, run = run, id = s.startMs)
                if (waiting.isNotEmpty()) settleWaiting(next = p.copy(run = run + 1))
                val point = p.copy(run = run)
                out.add(point)
                last = point
            } else if (s.fetching) {
                waiting.add(s)
            } else {
                settleWaiting(next = null)
                if (last?.kind == Point.Kind.MEASURED && last.run == run) run += 1
                last = null
            }
        }
        settleWaiting(next = null)
        return out
    }
}

/**
 * Energy one way and the other since a moment, in Wh. A mean power over a
 * step times the step is the energy the box's ledger recorded for it, so
 * these add up to what the box counted, less any hole.
 */
public data class EnergyToday(
    /** Into the site: solar made, the battery charged, bought, used. */
    val inWh: Double,
    /** Out of the site: the battery gave, the home sold. */
    val outWh: Double,
    /** Time inside the window the box has no record for. */
    val missingMs: Double,
) {
    public companion object {
        public fun sum(samples: List<HistorySample>, fromMs: Double): EnergyToday {
            var inWh = 0.0
            var outWh = 0.0
            var missingMs = 0.0
            for (s in samples) {
                // Only the part of the step since `fromMs`.
                val covered = max(0.0, s.startMs + s.stepMs - max(s.startMs, fromMs))
                if (covered <= 0) continue
                val w = s.watts
                if (w == null) {
                    // A step on its way is not missing yet.
                    if (!s.fetching) missingMs += covered
                    continue
                }
                val wh = abs(w) * covered / 3_600_000
                if (w >= 0) inWh += wh else outWh += wh
            }
            return EnergyToday(inWh, outWh, missingMs)
        }
    }
}

/**
 * What the car drew, hour by hour, from the box's energy ledger. The tiles
 * carry no car, so this reads `GET /api/energy/history` once when the car's
 * view opens and when the hour turns while it is open.
 */
public class CarEnergyModel(private val site: SiteModel, private val scope: CoroutineScope) {
    public data class Hour(val startMs: Double, val lenMs: Double, val wh: Double) {
        public val id: Double get() = startMs
    }

    public var hours: List<Hour> by mutableStateOf(emptyList())
        private set
    public var loaded: Boolean by mutableStateOf(false)
        private set
    public var problem: String? by mutableStateOf(null)
        private set

    private var ask: LiveAsk? = null
    private var active = 0

    public fun activate() {
        active += 1
        if (ask == null) {
            ask = LiveAsk(site, scope, want = {
                if (active > 0 && site.documentVisible && site.hasPassthrough) "car energy ${(site.nowMs / 3_600_000).toLong()}" else null
            }, ask = { load() })
        }
        ask?.evaluate()
    }

    public fun deactivate() {
        active = max(0, active - 1)
        ask?.evaluate()
    }

    internal suspend fun load() {
        val to = floor(site.nowMs)
        val from = to - HistoryModel.SPAN_MS
        try {
            val wire = site.callBox(
                ApiMethod.GET, "/api/energy/history",
                query = mapOf("since" to from.toLong().toString(), "until" to to.toLong().toString(), "bucket" to "1h", "scope" to "system"),
            )
            hours = hours(wire?.get("points")?.array ?: emptyList())
            loaded = true
            problem = null
        } catch (e: BoxApiError) {
            problem = e.help
            throw e
        }
    }

    /** Since a moment, in Wh. */
    public fun wh(sinceMs: Double): Double = hours.fold(0.0) { sum, h ->
        val covered = max(0.0, h.startMs + h.lenMs - max(h.startMs, sinceMs))
        sum + h.wh * min(1.0, covered / max(1.0, h.lenMs))
    }

    internal companion object {
        /** The ledger's name for energy into a car. */
        const val FLOW: String = "vehicle_charge"

        /** The ledger's rows for the car, summed per hour. A row the box marks invalid is not the car's energy. */
        fun hours(points: List<JsonElement>): List<Hour> {
            val byStart = HashMap<Double, Pair<Double, Double>>()
            for (p in points) {
                if (p["flow"]?.string != FLOW || p["quality"]?.string == "invalid") continue
                val start = p["bucket_start_ms"]?.number ?: continue
                val len = p["bucket_len_ms"]?.number ?: continue
                val wh = p["energy_wh"]?.number ?: continue
                val e = byStart[start] ?: (len to 0.0)
                byStart[start] = max(e.first, len) to e.second + max(0.0, wh)
            }
            return byStart.map { (start, v) -> Hour(startMs = start, lenMs = v.first, wh = v.second) }.sortedBy { it.startMs }
        }
    }
}

/**
 * The history tiles as `tiles-<site>` keeps them: about 11.5 KB of closed
 * tiles for 48 hours, and the tile still filling, marked partial. Written
 * as the JSON Swift's `Codable` writes, the tile's bytes in Base64.
 */
internal data class TileFile(val version: Int = VERSION, val tiles: List<Tile>) {
    data class Tile(
        val tileId: String,
        val etag: String,
        val res: String,
        val startMs: Double,
        val stepMs: Double,
        val series: List<String>,
        val data: ByteArray,
        val partial: Boolean,
    ) {
        constructor(c: HistChunk) : this(c.tileId, c.etag, c.res.raw, c.startMs, c.stepMs, c.series, c.data, c.partial)

        val chunk: HistChunk
            get() = HistChunk(tileId, etag, Resolution.entries.firstOrNull { it.raw == res } ?: Resolution.FIVE_MINUTES, startMs, stepMs, series, data, partial)

        override fun equals(other: Any?): Boolean = other is Tile && tileId == other.tileId && etag == other.etag && res == other.res &&
            startMs == other.startMs && stepMs == other.stepMs && series == other.series && data.contentEquals(other.data) && partial == other.partial

        override fun hashCode(): Int = listOf(tileId, etag, res, startMs, stepMs, series, data.contentHashCode(), partial).hashCode()
    }

    val json: JsonElement
        get() = buildJsonObject {
            put("version", version)
            put(
                "tiles",
                JsonArray(
                    tiles.map { t ->
                        buildJsonObject {
                            put("tileId", t.tileId)
                            put("etag", t.etag)
                            put("res", t.res)
                            put("startMs", t.startMs)
                            put("stepMs", t.stepMs)
                            put("series", JsonArray(t.series.map { JsonPrimitive(it) }))
                            put("data", base64Encode(t.data))
                            put("partial", t.partial)
                        }
                    },
                ),
            )
        }

    companion object {
        const val VERSION: Int = 1

        /** The file, or null for anything JSONDecoder would refuse. */
        fun decode(e: JsonElement): TileFile? = try {
            val m = e as? JsonObject ?: throw JsonShape("the file is not an object")
            val version = m.long("version")
            if (version !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("version is past an Int")
            TileFile(
                version = version.toInt(),
                tiles = (m.optArray("tiles") ?: throw JsonShape("tiles is missing")).map {
                    val t = it as? JsonObject ?: throw JsonShape("a tile is not an object")
                    Tile(
                        tileId = t.string("tileId"),
                        etag = t.string("etag"),
                        res = t.string("res"),
                        startMs = t.double("startMs"),
                        stepMs = t.double("stepMs"),
                        series = (t.optArray("series") ?: throw JsonShape("series is missing")).texts("series"),
                        data = t.data("data"),
                        partial = t.bool("partial"),
                    )
                },
            )
        } catch (_: JsonShape) {
            null
        }
    }
}
