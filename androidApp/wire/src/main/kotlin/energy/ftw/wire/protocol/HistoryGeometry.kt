package energy.ftw.wire.protocol

import kotlin.math.ceil
import kotlin.math.floor

/**
 * History geometry: tiles, resolutions and the column packing. The same
 * numbers the box uses, so a tile asked for and a tile built are one tile.
 *
 * Downsampling always happens on the box. When a window is too wide the box
 * clamps to a coarser store and reports `resActual`; when even that is too
 * wide it averages whole buckets and widens `stepMs`.
 */
public object HistoryGeometry {
    /** One store's step, tile span and how long the box keeps it. */
    public data class Spec(
        val stepMs: Double,
        val tileSpanMs: Double,
        val retentionMs: Double,
    )

    public const val DAY_MS: Double = 86_400_000.0

    /** Mirrors `resolutions` in protocol/registry.yaml. */
    public fun spec(res: Resolution): Spec = when (res) {
        Resolution.FIVE_MINUTES -> Spec(stepMs = 300_000.0, tileSpanMs = 43_200_000.0, retentionMs = 30 * DAY_MS)
        Resolution.HOUR -> Spec(stepMs = 3_600_000.0, tileSpanMs = 604_800_000.0, retentionMs = 730 * DAY_MS)
    }

    /** Fine to coarse: the order the box clamps along. */
    public val ORDER: List<Resolution> = listOf(Resolution.FIVE_MINUTES, Resolution.HOUR)

    public fun pointsPerTile(res: Resolution): Int {
        val s = spec(res)
        return (s.tileSpanMs / s.stepMs).toInt()
    }

    /** Tiles are epoch-aligned, so two peers never disagree where one starts. */
    public fun tileStart(res: Resolution, atMs: Double): Double {
        val span = spec(res).tileSpanMs
        return floor(atMs / span) * span
    }

    /** One tile a plan asks for. */
    public data class PlannedTile(
        val tileId: String,
        val startMs: Double,
        val points: Int,
    )

    /** The store, stride and tiles for one window. */
    public data class TilePlan(
        val res: Resolution,
        val stride: Int,
        val stepMs: Double,
        val tiles: List<PlannedTile>,
    )

    /**
     * Resolution, stride and tile list for a window, deterministically, so
     * the client plans the same tiles the box will send.
     */
    public fun plan(res: Resolution, fromMs: Double, toMs: Double, maxPoints: Int = 2000): TilePlan {
        val cap = maxOf(1, maxPoints)

        // Transfer is whole tiles, so what must fit under the cap is the
        // tile-aligned span, not the requested one.
        fun alignedSpan(r: Resolution): Double {
            val first = tileStart(r, fromMs)
            val last = tileStart(r, maxOf(fromMs, toMs - 1))
            return last + spec(r).tileSpanMs - first
        }

        // Clamp to a coarser store before aggregating: coarser stored data is
        // real data, an aggregate of finer data is an average of it.
        var chosen = ORDER.last()
        for (candidate in ORDER.drop(ORDER.indexOf(res))) {
            chosen = candidate
            if (alignedSpan(candidate) / spec(candidate).stepMs <= cap) break
        }

        val base = spec(chosen).stepMs
        val total = alignedSpan(chosen)
        val n = pointsPerTile(chosen)
        val options = (1..n).filter { n % it == 0 }
        val stride = options.firstOrNull { total / (base * it) <= cap } ?: options.last()
        val span = spec(chosen).tileSpanMs
        val firstStart = tileStart(chosen, fromMs)
        val lastStart = tileStart(chosen, maxOf(fromMs, toMs - 1))

        val tiles = ArrayList<PlannedTile>()
        var start = firstStart
        while (start <= lastStart) {
            tiles += PlannedTile(tileId = tileId(chosen, stride, start), startMs = start, points = n / stride)
            start += span
        }
        return TilePlan(res = chosen, stride = stride, stepMs = base * stride, tiles = tiles)
    }

    /**
     * The stride is part of a tile's identity: six buckets averaged hold
     * different numbers from the same hours at full detail.
     */
    public fun tileId(res: Resolution, stride: Int, startMs: Double): String =
        "${res.raw}/$stride/${(startMs / spec(res).tileSpanMs).toLong()}"

    /** One contiguous int32 LE block per series. */
    public fun pack(columns: List<List<Int>>): ByteArray {
        val out = ByteArray(columns.sumOf { it.size } * 4)
        var at = 0
        for (column in columns) {
            for (v in column) {
                out[at] = v.toByte()
                out[at + 1] = (v ushr 8).toByte()
                out[at + 2] = (v ushr 16).toByte()
                out[at + 3] = (v ushr 24).toByte()
                at += 4
            }
        }
        return out
    }

    /** The columns of [data], one per series. A short tail that is not a whole point is ignored. */
    public fun unpack(data: ByteArray, seriesCount: Int): List<List<Int>> {
        if (seriesCount <= 0) return emptyList()
        val points = data.size / 4 / seriesCount
        if (points <= 0) return List(seriesCount) { emptyList() }
        return List(seriesCount) { s ->
            List(points) { i ->
                val at = (s * points + i) * 4
                (data[at].toInt() and 0xff) or
                    ((data[at + 1].toInt() and 0xff) shl 8) or
                    ((data[at + 2].toInt() and 0xff) shl 16) or
                    ((data[at + 3].toInt() and 0xff) shl 24)
            }
        }
    }

    /** Evenly spaced samples per series, ready to draw. */
    public data class Frame(
        val startMs: Double,
        val stepMs: Double,
        val points: Int,
        val names: List<String>,
        /** One per name. [MISSING_SAMPLE] where there is a hole. */
        val columns: List<List<Int>>,
        /**
         * Per point, whether its tile has arrived. A hole in a tile that
         * arrived is the box saying it has nothing; a hole in one that has
         * not is only not known yet. Empty means every tile arrived.
         */
        val arrived: List<Boolean> = emptyList(),
    ) {
        /** Whether the point's tile has arrived. */
        public fun hasArrived(index: Int): Boolean = arrived.isEmpty() || (index >= 0 && index < arrived.size && arrived[index])

        /** The sample of [name] at [index], or null for a hole or a name the frame does not carry. */
        public fun value(name: String, index: Int): Int? {
            val c = names.indexOf(name)
            if (c < 0 || index < 0 || index >= columns[c].size) return null
            val v = columns[c][index]
            return if (v == MISSING_SAMPLE) null else v
        }

        /** When the point at [index] starts. */
        public fun time(index: Int): Double = startMs + index * stepMs
    }

    /**
     * Lay tiles end to end. A missing tile stays missing rather than
     * shifting what follows it: closing over a gap would show the wrong day.
     */
    public fun assemble(plan: TilePlan, names: List<String>, tiles: Map<String, HistChunk>): Frame {
        val perTile = plan.tiles.firstOrNull()?.points ?: 0
        val points = perTile * plan.tiles.size
        val columns = List(names.size) { IntArray(points) { MISSING_SAMPLE } }
        val arrived = BooleanArray(points)
        for ((index, planned) in plan.tiles.withIndex()) {
            val tile = tiles[planned.tileId] ?: continue
            val unpacked = unpack(tile.rawData, tile.series.size)
            val offset = index * perTile
            for (i in offset until minOf(points, offset + perTile)) arrived[i] = true
            for ((target, name) in names.withIndex()) {
                val s = tile.series.indexOf(name)
                if (s < 0 || s >= unpacked.size) continue
                for ((i, v) in unpacked[s].take(perTile).withIndex()) columns[target][offset + i] = v
            }
        }
        return Frame(
            startMs = plan.tiles.firstOrNull()?.startMs ?: 0.0,
            stepMs = plan.stepMs,
            points = points,
            names = names,
            columns = columns.map { it.asList() },
            arrived = arrived.asList(),
        )
    }

    /** Trim a tile-aligned frame to the window asked for. */
    public fun clip(frame: Frame, fromMs: Double, toMs: Double): Frame {
        if (frame.points <= 0) return frame
        val first = maxOf(0, floor((fromMs - frame.startMs) / frame.stepMs).toInt())
        val last = minOf(frame.points, ceil((toMs - frame.startMs) / frame.stepMs).toInt())
        if (first == 0 && last == frame.points) return frame
        if (last <= first) return Frame(frame.startMs, frame.stepMs, 0, frame.names, frame.names.map { emptyList() })
        return Frame(
            startMs = frame.startMs + first * frame.stepMs,
            stepMs = frame.stepMs,
            points = last - first,
            names = frame.names,
            columns = frame.columns.map { it.subList(first, last).toList() },
            arrived = if (frame.arrived.isEmpty()) emptyList() else frame.arrived.subList(first, last).toList(),
        )
    }

    /** FNV-1a over the tile, the box's etag: eight lowercase hex digits. */
    public fun etag(data: ByteArray): String {
        var h = 0x811c9dc5.toInt()
        for (b in data) {
            h = h xor (b.toInt() and 0xff)
            h *= 0x01000193
        }
        return Integer.toHexString(h).padStart(8, '0')
    }
}
