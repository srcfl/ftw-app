package energy.ftw.wire.carrier

import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.HistoryGeometry
import energy.ftw.wire.protocol.MISSING_SAMPLE
import energy.ftw.wire.protocol.Resolution
import energy.ftw.wire.support.hex

/**
 * FTW Cloud's tiles: the last 48 hours of the box's five-minute history, so
 * a phone can draw it while the box cannot answer (srcfl/ftw
 * `docs/protocol-cloud.md`, tiles). A port of Go's `cloudwire/tiles.go`;
 * `CloudTilesTests` replays its vectors.
 *
 * A tiles body is the box's `hist.chunk` with the common header, signed by
 * the box. It comes in three shapes, all at five minutes and stride 1:
 * closed (every point, the same bytes the box serves over Noise), whole (a
 * trailing tile with every point, missing where a bucket has not closed),
 * and an append (only the buckets that closed since the last piece).
 *
 * On iPhone these are members of `CloudWire` (an extension in
 * CloudTiles.swift); Kotlin cannot add a nested type to an object from
 * another file, so they live here.
 */
public object CloudTiles {
    /**
     * Phone to service, `{have}`: the closed tiles the phone holds, by id
     * and etag. The service answers with the box's tiles the phone lacks.
     */
    public const val MSG_TILES_GET: String = "tiles.get"

    /** Service to phone, `{n}`: the answer to `tiles.get` is complete. */
    public const val MSG_TILES_END: String = "tiles.end"

    /**
     * The columns the box sends, in this order, and the only ones a tile
     * may carry: what the history asks the box for, so a closed tile is the
     * same bytes either way.
     */
    public val TILE_SERIES: List<String> = listOf("grid_w", "pv_w", "battery_w", "load_w")

    /** How far back the service keeps tiles, and the phone holds them. */
    public const val TILE_KEEP_MS: Long = 48 * 3_600_000L

    /** How many pieces of the trailing tile a holder keeps. */
    public const val TILE_PIECES_MAX: Int = 16
    public const val TILE_STEP_MS: Long = 300_000
    public const val TILE_SPAN_MS: Long = 43_200_000
    public const val TILE_POINTS: Int = 144

    /** One tile, or one piece of the trailing tile. */
    public class Tiles(
        public val header: CloudWire.Header,
        public val tileId: String,
        public val etag: String,
        public val res: String,
        public val startMs: Long,
        public val stepMs: Long,
        public val series: List<String>,
        data: ByteArray,
        public val partial: Boolean,
    ) {
        private val dataBytes: ByteArray = data.copyOf()

        /** int32 LE, one block per series, [MISSING_SAMPLE] for a hole; a copy. */
        public val data: ByteArray get() = dataBytes.copyOf()

        /** The start of the tile this body belongs to. */
        public val tileStart: Long get() = startMs / TILE_SPAN_MS * TILE_SPAN_MS
        public val tileEnd: Long get() = tileStart + TILE_SPAN_MS

        /** Points per series. */
        public val points: Int get() = if (series.isEmpty()) 0 else dataBytes.size / 4 / series.size

        /** A closed tile, or a whole piece that replaces every piece of its tile before it. */
        public val whole: Boolean get() = startMs == tileStart

        /** Whether this is one of the three shapes. Nothing else is held or laid. Throws [CloudWire.WireError]. */
        public fun check() {
            fun bad(why: String) = CloudWire.WireError("E_CLOUD_TILE", why)
            if (res != Resolution.FIVE_MINUTES.raw || stepMs != TILE_STEP_MS) throw bad("not 5-minute steps")
            if (startMs < 0 || startMs % stepMs != 0L) throw bad("start off the 5-minute grid")
            if (tileId != HistoryGeometry.tileId(Resolution.FIVE_MINUTES, 1, tileStart.toDouble())) {
                throw bad("tile id does not name the tile its start is in")
            }
            if (series != TILE_SERIES) throw bad("series are not tileSeries")
            val n = points
            if (n < 1 || dataBytes.size != n * 4 * series.size) throw bad("data is not whole columns")
            if (((startMs - tileStart) / stepMs).toInt() + n > TILE_POINTS) throw bad("data runs past the tile")
            if (!(partial || (whole && n == TILE_POINTS))) throw bad("a closed tile that is not the whole tile")
            if (etag != HistoryGeometry.etag(dataBytes)) throw bad("etag")
        }

        /** The tile as the box session carries it. */
        public val chunk: HistChunk
            get() = HistChunk(tileId, etag, Resolution.FIVE_MINUTES, startMs.toDouble(), stepMs.toDouble(), series, dataBytes, partial)

        /** A copy with the fields given changed. */
        public fun copy(
            header: CloudWire.Header = this.header,
            tileId: String = this.tileId,
            etag: String = this.etag,
            res: String = this.res,
            startMs: Long = this.startMs,
            stepMs: Long = this.stepMs,
            series: List<String> = this.series,
            data: ByteArray = this.dataBytes,
            partial: Boolean = this.partial,
        ): Tiles = Tiles(header, tileId, etag, res, startMs, stepMs, series, data, partial)

        override fun equals(other: Any?): Boolean = other is Tiles && header == other.header && tileId == other.tileId &&
            etag == other.etag && res == other.res && startMs == other.startMs && stepMs == other.stepMs &&
            series == other.series && dataBytes.contentEquals(other.dataBytes) && partial == other.partial

        override fun hashCode(): Int = listOf(header, tileId, etag, res, startMs, stepMs, series, dataBytes.contentHashCode(), partial).hashCode()

        override fun toString(): String =
            "Tiles(seq=${header.seq}, tileId=$tileId, etag=$etag, startMs=$startMs, points=$points, partial=$partial, data=${dataBytes.hex})"

        public companion object {
            /** A tiles body. Throws [CloudWire.WireError] for one Go would refuse. */
            public fun from(body: ByteArray): Tiles {
                val f = CloudWire.Fields.of(body)
                return Tiles(
                    header = CloudWire.Header.from(f),
                    tileId = f.text("tileId"),
                    etag = f.text("etag"),
                    res = f.text("res"),
                    startMs = f.int("startMs"),
                    stepMs = f.int("stepMs"),
                    series = CloudWire.texts(f["series"], "series"),
                    data = f.bytes("data"),
                    partial = f.bool("partial"),
                )
            }
        }
    }

    /** `tiles.get`'s body. */
    public fun tilesGet(have: Map<String, String>): Cbor =
        Cbor.map("have" to Cbor.map(have.entries.sortedBy { it.key }.map { it.key to Cbor.Text(it.value) }))

    /**
     * Puts tiles back together in the order the box sent them: a closed tile
     * as it is; the trailing tile from its newest whole piece, with each
     * later append laid over it; a later closed tile replaces an earlier
     * one. A piece of a tile already closed changes nothing, and neither
     * does a body that fails `check`. One chunk per tile, oldest first; a
     * trailing tile stays partial, its etag that of the data as laid, never
     * one to offer as held.
     */
    public fun lay(bodies: List<Tiles>): List<HistChunk> {
        val byId = LinkedHashMap<String, Laying>()
        for (t in bodies) {
            if (runCatching { t.check() }.isFailure) continue
            var held = byId[t.tileId]
            // A piece of a tile already closed. A closed tile sent again,
            // after the box's ledger changed under it, replaces the first.
            if (held != null && !held.partial && t.partial) continue
            if (!t.partial) {
                byId[t.tileId] = Laying(t.chunk)
                continue
            }
            val per = TILE_POINTS
            if (held == null || t.whole || held.series != t.series) {
                held = Laying(t.tileId, t.tileStart.toDouble(), t.stepMs.toDouble(), t.series, missing(t.series.size * per))
            }
            val n = t.points
            val at = ((t.startMs - t.tileStart) / t.stepMs).toInt()
            val src = t.data
            for (s in t.series.indices) {
                src.copyInto(held.data, (s * per + at) * 4, s * n * 4, (s + 1) * n * 4)
            }
            byId[t.tileId] = held
        }
        return byId.values.map { it.chunk() }.sortedBy { it.startMs }
    }

    /** A chunk being laid: its data is this function's own to change. */
    private class Laying(
        val tileId: String,
        val startMs: Double,
        val stepMs: Double,
        val series: List<String>,
        val data: ByteArray,
        val partial: Boolean = true,
        val etag: String = "",
    ) {
        constructor(c: HistChunk) : this(c.tileId, c.startMs, c.stepMs, c.series, c.data, c.partial, c.etag)

        fun chunk(): HistChunk =
            HistChunk(tileId, if (partial) HistoryGeometry.etag(data) else etag, Resolution.FIVE_MINUTES, startMs, stepMs, series, data, partial)
    }

    /** [n] samples of [MISSING_SAMPLE]. */
    private fun missing(n: Int): ByteArray = HistoryGeometry.pack(listOf(List(n) { MISSING_SAMPLE }))
}
