package energy.ftw.wire.protocol

import energy.ftw.wire.support.hex

// The bulk-lane answers history arrives in: `hist.query`, `hist.chunk` and
// `hist.end`. Shapes from ftw-webapp docs/protocol.md and the box's
// go/protocol/messages.go. FTW Cloud's tiles carry the same chunk.
//
// Every decoder ignores keys it does not know and defaults what an older box
// leaves out.

/** The stores the box keeps, named as the registry's `resolutions` names them. */
public enum class Resolution(
    /** The registry's name. */
    public val raw: String,
) {
    FIVE_MINUTES("5m"),
    HOUR("1h"),
    ;

    public companion object {
        /** The resolution named [raw], or null. */
        public fun of(raw: String): Resolution? = entries.firstOrNull { it.raw == raw }
    }
}

/** A hole on the wire. Distinct from zero, which is a real reading. */
public const val MISSING_SAMPLE: Int = Int.MIN_VALUE

/** A tile the phone already holds, by id and etag. */
public data class HeldTile(val tileId: String, val etag: String)

/** A request for history. */
public data class HistQuery(
    /** Registry field names, such as `pv_w`. */
    val series: List<String>,
    val res: Resolution,
    /** Wall clock: these are hours a person reads. */
    val fromMs: Double,
    val toMs: Double,
    /** Tiles already held, so the box sends only what changed. */
    val have: List<HeldTile> = emptyList(),
    val maxPoints: Int? = null,
) {
    /** The query as the session sends it. */
    public val cbor: Cbor
        get() = Cbor.map(
            buildList {
                add("series" to Cbor.Array(series.map { Cbor.Text(it) }))
                add("res" to Cbor.Text(res.raw))
                // Whole milliseconds: the box reads these into int64 and drops
                // a query whose times carry a fraction.
                add("fromMs" to Cbor.ms(fromMs))
                add("toMs" to Cbor.ms(toMs))
                if (have.isNotEmpty()) {
                    add("have" to Cbor.Array(have.map { Cbor.map("tileId" to Cbor.Text(it.tileId), "etag" to Cbor.Text(it.etag)) }))
                }
                if (maxPoints != null) add("maxPoints" to Cbor.int(maxPoints))
            },
        )

    public companion object {
        /** The query as the box reads it, for the simulated box. Null without a resolution or a window. */
        public fun from(c: Cbor): HistQuery? {
            val res = c["res"]?.string?.let { Resolution.of(it) } ?: return null
            val from = c["fromMs"]?.double ?: return null
            val to = c["toMs"]?.double ?: return null
            return HistQuery(
                series = c["series"]?.stringArray ?: emptyList(),
                res = res,
                fromMs = from,
                toMs = to,
                have = (c["have"]?.array ?: emptyList()).mapNotNull { h ->
                    val id = h["tileId"]?.string ?: return@mapNotNull null
                    val etag = h["etag"]?.string ?: return@mapNotNull null
                    HeldTile(id, etag)
                },
                maxPoints = c["maxPoints"]?.int32,
            )
        }
    }
}

/**
 * One tile: evenly spaced samples from [startMs], one int32 column per
 * series. Mean watts over each step, site-signed.
 */
public class HistChunk(
    public val tileId: String,
    public val etag: String,
    public val res: Resolution,
    public val startMs: Double,
    public val stepMs: Double,
    public val series: List<String>,
    data: ByteArray,
    /** The trailing tile is still filling; never kept. */
    public val partial: Boolean,
) {
    private val dataBytes: ByteArray = data.copyOf()

    /** Column-packed int32 little-endian, one block per series; a copy. */
    public val data: ByteArray get() = dataBytes.copyOf()

    internal val rawData: ByteArray get() = dataBytes

    /** A copy with the fields given changed. */
    public fun copy(
        tileId: String = this.tileId,
        etag: String = this.etag,
        res: Resolution = this.res,
        startMs: Double = this.startMs,
        stepMs: Double = this.stepMs,
        series: List<String> = this.series,
        data: ByteArray = this.dataBytes,
        partial: Boolean = this.partial,
    ): HistChunk = HistChunk(tileId, etag, res, startMs, stepMs, series, data, partial)

    /** The tile as it goes on the wire, for the simulated box. */
    public val wire: Cbor
        get() = Cbor.map(
            "tileId" to Cbor.Text(tileId), "etag" to Cbor.Text(etag), "res" to Cbor.Text(res.raw),
            "startMs" to Cbor.ms(startMs), "stepMs" to Cbor.ms(stepMs),
            "series" to Cbor.Array(series.map { Cbor.Text(it) }), "data" to Cbor.Bytes(dataBytes), "partial" to Cbor.Bool(partial),
        )

    override fun equals(other: Any?): Boolean = other is HistChunk && tileId == other.tileId && etag == other.etag &&
        res == other.res && startMs == other.startMs && stepMs == other.stepMs && series == other.series &&
        dataBytes.contentEquals(other.dataBytes) && partial == other.partial

    override fun hashCode(): Int = listOf(tileId, etag, res, startMs, stepMs, series, dataBytes.contentHashCode(), partial).hashCode()

    override fun toString(): String =
        "HistChunk(tileId=$tileId, etag=$etag, res=$res, startMs=$startMs, stepMs=$stepMs, series=$series, data=${dataBytes.hex}, partial=$partial)"

    public companion object {
        /** A chunk from the wire, or null without a tile id. */
        public fun from(c: Cbor): HistChunk? {
            val tileId = c["tileId"]?.string ?: return null
            return HistChunk(
                tileId = tileId,
                etag = c["etag"]?.string ?: "",
                res = c["res"]?.string?.let { Resolution.of(it) } ?: Resolution.FIVE_MINUTES,
                startMs = c["startMs"]?.double ?: 0.0,
                stepMs = c["stepMs"]?.double ?: 300_000.0,
                series = c["series"]?.stringArray ?: emptyList(),
                data = c["data"]?.byteString ?: ByteArray(0),
                partial = c["partial"]?.bool ?: false,
            )
        }
    }
}

/** A stretch the box has no data for, and why. */
public data class HistGap(
    val fromMs: Double,
    val toMs: Double,
    val reason: String,
)

/** The end of a history answer. */
public data class HistEnd(
    /** What the box actually served, which may be coarser than asked for. */
    val resActual: Resolution,
    val gaps: List<HistGap>,
) {
    /** The end as it goes on the wire, for the simulated box. */
    public val wire: Cbor
        get() = Cbor.map(
            "resActual" to Cbor.Text(resActual.raw),
            "gaps" to Cbor.Array(
                gaps.map { Cbor.map("fromMs" to Cbor.ms(it.fromMs), "toMs" to Cbor.ms(it.toMs), "reason" to Cbor.Text(it.reason)) },
            ),
        )

    public companion object {
        /** `hist.end` from the wire. A gap without both ends is dropped. */
        public fun from(c: Cbor): HistEnd = HistEnd(
            resActual = c["resActual"]?.string?.let { Resolution.of(it) } ?: Resolution.FIVE_MINUTES,
            gaps = (c["gaps"]?.array ?: emptyList()).mapNotNull { g ->
                val from = g["fromMs"]?.double ?: return@mapNotNull null
                val to = g["toMs"]?.double ?: return@mapNotNull null
                HistGap(from, to, g["reason"]?.string ?: "no_data")
            },
        )
    }
}
