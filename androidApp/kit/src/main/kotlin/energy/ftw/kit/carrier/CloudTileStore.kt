package energy.ftw.kit.carrier

import energy.ftw.wire.carrier.CloudTiles
import energy.ftw.wire.protocol.HistChunk

/**
 * FTW Cloud's tiles of one home as this phone holds them: each body as the
 * box signed it and the phone checked it, at most the last 48 hours, the
 * trailing tile's pieces in the order the box sent them.
 *
 * A value, as the Swift struct is: [take] gives a new store, so a model
 * that holds one in snapshot state sees each change.
 */
public data class CloudTileStore(val bodies: List<CloudTiles.Tiles> = emptyList()) {
    /**
     * The store with one checked body kept. A closed tile replaces every
     * piece of its tile, and a closed one the box sent before it, never one
     * it sent after; a whole piece every piece the box sent before it. A
     * body held already (a forwarded append that came again in an answer)
     * changes nothing.
     */
    public fun take(t: CloudTiles.Tiles, nowMs: Long): CloudTileStore {
        val keep = nowMs - CloudTiles.TILE_KEEP_MS
        val out = bodies.filterTo(mutableListOf()) { it.tileEnd > keep }
        val unchanged = CloudTileStore(out)
        if (t.tileEnd <= keep) return unchanged
        if (out.any { it.header.boot.contentEquals(t.header.boot) && it.header.seq == t.header.seq }) return unchanged
        if (t.partial && out.any { it.tileId == t.tileId && !it.partial }) return unchanged
        if (!t.partial) {
            val held = out.firstOrNull { it.tileId == t.tileId && !it.partial }
            if (held != null && ORDER.compare(t, held) < 0) return unchanged
            out.removeAll { it.tileId == t.tileId }
        } else if (t.whole) {
            out.removeAll { it.tileId == t.tileId && ORDER.compare(it, t) < 0 }
        }
        out += t
        out.sortWith(ORDER)
        val pieces = out.filter { it.tileId == t.tileId && it.partial }
        if (pieces.size > CloudTiles.TILE_PIECES_MAX) {
            val oldest = pieces.first()
            out.removeAll { it == oldest }
        }
        return CloudTileStore(out)
    }

    /** The tiles laid back together, oldest first. */
    val laid: List<HistChunk> get() = CloudTiles.lay(bodies)

    val isEmpty: Boolean get() = bodies.isEmpty()

    private companion object {
        /**
         * The order the box sent them: by its clock, then by `seq` within one
         * send time. Tiles go only while the box's clock is synced, so every
         * one carries `wallMs`.
         */
        val ORDER: Comparator<CloudTiles.Tiles> = compareBy<CloudTiles.Tiles>({ it.header.wallMs ?: 0L }, { it.header.seq })
    }
}
