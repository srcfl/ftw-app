package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.double
import energy.ftw.kit.support.long
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.optObject
import energy.ftw.shared.charts.LiveSample
import energy.ftw.wire.protocol.Contract
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToLong

/**
 * The latest [capacity] values, oldest dropped first. Appending is O(1)
 * and never reallocates once full.
 */
public class RingBuffer<Element>(public val capacity: Int) {
    init {
        require(capacity > 0) { "a ring holds at least one element" }
    }

    private val storage = ArrayList<Element>(capacity)

    /** Where the oldest element sits once the buffer is full. */
    private var head = 0

    public val count: Int get() = storage.size
    public val isEmpty: Boolean get() = storage.isEmpty()

    public fun append(element: Element) {
        if (storage.size < capacity) {
            storage.add(element)
        } else {
            storage[head] = element
            head = (head + 1) % capacity
        }
    }

    /** Oldest first. */
    public val elements: List<Element>
        get() = if (storage.size < capacity) storage.toList() else storage.subList(head, storage.size) + storage.subList(0, head)

    public val last: Element?
        get() = if (storage.isEmpty()) null else storage[(head + storage.size - 1) % storage.size]

    public fun removeAll() {
        storage.clear()
        head = 0
    }
}

/**
 * The last minutes of every live reading, kept in memory as they arrive.
 * No request and no timer: a reading lands, its values go in.
 *
 * It records from the moment the home opens, from whichever source is
 * live: the box's own stream or FTW Cloud. A field goes in only while its
 * own reading is live, so a device that stopped answering draws nothing
 * rather than its last value over and over. Each point is stamped with
 * when the box took it, not when it reached the phone, so a slow network
 * or a switch between sources never bends the line.
 *
 * A frame that changed nothing (`tick`) still records, because the values
 * it stands for are still true; a source that falls silent past its gap
 * rule records nothing, and the curve breaks there rather than drawing a
 * line across.
 *
 * The last fifteen minutes are sealed as `ring-<site>` with the home's
 * other files, so after a kill a node's curve opens with what the app saw
 * before. Those points are marked `restored`: drawn in ink, never as live,
 * and [resumed] dates the time the app missed. The twin of LiveTrace.swift.
 */
public class LiveTrace private constructor(private val site: SiteModel?, @Suppress("UNUSED_PARAMETER") byHand: Boolean) {
    public data class Point(
        /** When the box took the reading, by the phone clock, in ms. */
        val t: Double,
        val v: Double,
        /** Points with the same run join. A silence past the source's gap starts a new one. */
        val run: Int = 0,
        /** Kept from before this launch. Drawn in ink, never as live. */
        val restored: Boolean = false,
    ) {
        /** The same point with another value: a node's view of it. */
        public fun with(v: Double): Point = copy(v = v)
    }

    /**
     * The time between the newest restored point and the first live one
     * after it. [toMs] is null until a live reading comes.
     */
    public data class Resumed(val fromMs: Double, val toMs: Double? = null)

    /**
     * Moves once per recorded reading, so a curve redraws when a value
     * moves, or once a second while none does, and nothing else does.
     */
    public var revision: Long by mutableLongStateOf(0L)
        private set

    /** Null when nothing was restored at launch. */
    public var resumed: Resumed? by mutableStateOf(null)
        private set

    private val rings = HashMap<Int, RingBuffer<Point>>()

    /**
     * Per field, how long its newest point may stand before a silence is a
     * gap, as its source said when it was taken.
     */
    private val holds = HashMap<Int, Double>()
    private var nextRun = 0
    private var lastFrameAtMs: Double? = null
    private var token: Int? = null

    public constructor(site: SiteModel) : this(site, byHand = false) {
        val file = site.keptFile(RING_FILE)?.let(RingFile::decode)
        if (file != null && file.version == RingFile.VERSION) restore(file)
        site.keepFile(RING_FILE) { this.file?.json }
        token = site.observe { take() }
        take()
    }

    /** For tests and the demo: a trace fed by hand. */
    internal constructor() : this(null, byHand = true)

    public fun stop() {
        token?.let { site?.unobserve(it) }
        token = null
    }

    private fun take() {
        val site = site ?: return
        val at = site.lastFrameAtMs ?: return
        if (at == lastFrameAtMs) return
        lastFrameAtMs = at
        val stamp = site.readingStampMs ?: return
        val live = HashMap<Int, Double>()
        for ((fid, v) in site.session.fields) {
            if (fid !in UNTRACED && site.freshness(fid = fid).live) live[fid] = v
        }
        if (live.isEmpty()) return
        record(live, atMs = stamp, gapMs = site.readingGapMs)
    }

    /**
     * One reading's values, taken by the box at [atMs]. Only what a trace
     * draws is kept ([UNTRACED]). A value no newer than what the ring holds
     * is not a new reading.
     */
    internal fun record(fields: Map<Int, Double>, atMs: Double, gapMs: Double = GAP_MS) {
        var any = false
        for ((fid, v) in fields) {
            if (fid in UNTRACED) continue
            val ring = rings.getOrPut(fid) { RingBuffer(CAPACITY) }
            val last = ring.last
            if (last != null && atMs <= last.t) continue
            if (last != null && !last.restored && last.v == v && atMs - last.t < REPEAT_MS) continue
            val run = if (last != null && !last.restored && atMs - last.t <= (holds[fid] ?: gapMs)) {
                last.run
            } else {
                nextRun += 1
                nextRun
            }
            ring.append(Point(t = atMs, v = v, run = run))
            holds[fid] = gapMs
            any = true
        }
        if (!any) return
        resumed?.let { if (it.toMs == null) resumed = it.copy(toMs = atMs) }
        revision += 1
    }

    // The sealed ring

    /** The last fifteen minutes of every ring, as the file keeps them. */
    internal val file: RingFile?
        get() {
            val newest = rings.values.mapNotNull { it.last?.t }.maxOrNull() ?: return null
            val lanes = HashMap<String, RingFile.Lane>()
            for ((fid, ring) in rings) {
                val kept = ring.elements.filter { it.t >= newest - WINDOW_MS }
                val first = kept.firstOrNull() ?: continue
                val t0 = swiftRounded(first.t)
                val dt = ArrayList<Long>()
                val v = ArrayList<Double>()
                val starts = ArrayList<Int>()
                var previous: Point? = null
                for ((i, p) in kept.withIndex()) {
                    dt.add((swiftRounded(p.t) - (previous?.let { swiftRounded(it.t) } ?: t0)).toLong())
                    v.add(p.v)
                    if (previous?.let { it.run != p.run || it.restored != p.restored } != false) starts.add(i)
                    previous = p
                }
                lanes[fid.toString()] = RingFile.Lane(t0 = t0, dt = dt, v = v, starts = starts)
            }
            return RingFile(lanes = lanes)
        }

    /** What the last launch kept, as points that are no longer live. */
    internal fun restore(file: RingFile) {
        var newest: Double? = null
        for ((key, lane) in file.lanes) {
            val fid = key.toIntOrNull() ?: continue
            if (fid in UNTRACED || lane.dt.size != lane.v.size || lane.v.isEmpty()) continue
            val ring = RingBuffer<Point>(CAPACITY)
            var t = lane.t0
            for (i in lane.v.indices) {
                t += lane.dt[i].toDouble()
                if (i == 0 || i in lane.starts) nextRun += 1
                ring.append(Point(t = t, v = lane.v[i], run = nextRun, restored = true))
            }
            rings[fid] = ring
            newest = maxOf(newest ?: t, t)
        }
        newest?.let { resumed = Resumed(fromMs = it, toMs = null) }
    }

    /** The time the app missed, while restored points still show in the window that ends at [nowMs]. */
    public fun missed(nowMs: Double): Resumed? {
        val r = resumed ?: return null
        return if (r.fromMs >= nowMs - WINDOW_MS) r else null
    }

    /** One field from [sinceMs] on, oldest first. */
    public fun points(fid: Int, sinceMs: Double): List<Point> {
        // Read, so a view that draws the points redraws with each reading.
        if (revision < 0) return emptyList()
        return (rings[fid]?.elements ?: emptyList()).filter { it.t >= sinceMs }
    }

    /**
     * One node's readings as its trace draws them: solar as what it makes,
     * and a point kept from before this launch not seen live.
     */
    public fun samples(node: EnergyNode, sinceMs: Double): List<LiveSample> =
        points(node.fid, sinceMs).map { LiveSample(t = it.t, v = node.shown(it.v), seen = !it.restored) }

    public companion object {
        /**
         * The readings a node's timeline draws past its last closed history
         * interval: long enough to cover the five minutes still filling and
         * a late tile, so the live line always builds on the history.
         */
        public const val WINDOW_MS: Double = 15 * 60_000.0

        /**
         * Fifteen minutes at the box's fastest: through FTW Cloud it sends
         * each reading as it lands, at most five frames a second. A slower
         * stream fills the same room more slowly, and the window still keeps
         * only the last fifteen minutes.
         */
        internal const val CAPACITY: Int = 4_500

        /**
         * A value the ring already holds, read again within this, adds no
         * point: a frame that carries another device's reading is not a new
         * reading of this one. A slow device still repeats once a second, as
         * it did when the box streamed at 1 Hz.
         */
        internal const val REPEAT_MS: Double = 1_000.0

        /**
         * Past this a silence in a 1 Hz stream is a gap: it misses a beat now
         * and then, and three are a stream that stopped. Each source says its
         * own ([SiteModel.readingGapMs]); this is the box's stream in front.
         */
        public const val GAP_MS: Double = 3_500.0

        internal const val RING_FILE: String = "ring"

        /**
         * Not kept: the mode and the source references are not readings, the
         * fuse is config, and the phases are drawn as meters of now, never as
         * a trace.
         */
        internal val UNTRACED: Set<Int> = setOf(
            Contract.FID.MODE, Contract.FID.SRC_GRID, Contract.FID.SRC_PV, Contract.FID.SRC_BATTERY, Contract.FID.GRID_FUSE_DA, Contract.FID.PV_RATED_W,
        ) + Contract.FID.GRID_PHASES

        /** Where the curve breaks: each run numbered from zero in order, so a chart draws one line per run. */
        public fun runs(points: List<Point>): List<Pair<Int, Point>> {
            val out = ArrayList<Pair<Int, Point>>(points.size)
            var run = 0
            var previous: Point? = null
            for (p in points) {
                if (previous != null && (previous.run != p.run || previous.restored != p.restored)) run += 1
                out.add(run to p)
                previous = p
            }
            return out
        }

        /** Swift's `rounded()`: half away from zero. */
        private fun swiftRounded(v: Double): Double = if (v >= 0) kotlin.math.floor(v + 0.5) else -kotlin.math.floor(-v + 0.5)
    }
}

/**
 * The live rings as `ring-<site>` keeps them: per field, times as steps in
 * whole ms after the first, the values, and where each run starts. About
 * 15 KB for five minutes of Now's fields read once a second, and up to five
 * times that when a fast driver moves them five times a second.
 */
internal data class RingFile(val version: Int = VERSION, val lanes: Map<String, Lane>) {
    data class Lane(
        val t0: Double,
        /** Each point's time after the one before; the first is 0. */
        val dt: List<Long>,
        val v: List<Double>,
        /** The indexes where a run starts. */
        val starts: List<Int>,
    )

    val json: JsonElement
        get() = buildJsonObject {
            put("version", version)
            put(
                "lanes",
                buildJsonObject {
                    for ((key, lane) in lanes) {
                        put(
                            key,
                            buildJsonObject {
                                put("t0", if (lane.t0 == kotlin.math.floor(lane.t0) && kotlin.math.abs(lane.t0) < 1e15) JsonPrimitive(lane.t0.toLong()) else JsonPrimitive(lane.t0))
                                put("dt", JsonArray(lane.dt.map { JsonPrimitive(it) }))
                                // A whole value as Swift's JSONEncoder writes it, with no ".0".
                                put("v", JsonArray(lane.v.map { if (it == kotlin.math.floor(it) && kotlin.math.abs(it) < 1e15) JsonPrimitive(it.toLong()) else JsonPrimitive(it) }))
                                put("starts", JsonArray(lane.starts.map { JsonPrimitive(it) }))
                            },
                        )
                    }
                },
            )
        }

    companion object {
        const val VERSION: Int = 1

        /** The file, or null for anything JSONDecoder would refuse. */
        fun decode(e: JsonElement): RingFile? = try {
            val m = e as? JsonObject ?: throw JsonShape("the file is not an object")
            val version = m.long("version")
            if (version !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("version is past an Int")
            val lanes = m.optObject("lanes") ?: throw JsonShape("lanes is missing")
            RingFile(
                version = version.toInt(),
                lanes = lanes.mapValues { (_, v) ->
                    val l = v as? JsonObject ?: throw JsonShape("a lane is not an object")
                    Lane(
                        t0 = l.double("t0"),
                        dt = ints(l, "dt").map { it.toLong() },
                        v = (l.optArray("v") ?: throw JsonShape("v is missing")).map {
                            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.double ?: throw JsonShape("v is not a number")
                        },
                        starts = ints(l, "starts").map {
                            if (it !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("a start is past an Int")
                            it.toInt()
                        },
                    )
                },
            )
        } catch (_: JsonShape) {
            null
        } catch (_: NumberFormatException) {
            null
        }

        private fun ints(l: JsonObject, key: String): List<Long> = (l.optArray(key) ?: throw JsonShape("$key is missing")).map {
            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.longOrNull ?: throw JsonShape("$key holds a number that is not whole")
        }
    }
}
