package energy.ftw.kit.carrier

import energy.ftw.wire.carrier.CloudTileVectors
import energy.ftw.wire.carrier.CloudTiles
import energy.ftw.wire.protocol.HistoryGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The store's half of CloudTilesTests.swift: `theStoreKeepsTheBoxsOrder`
 * and the store half of `aLaterClosedTileReplacesTheFirst`. The laying
 * half is `:wire`'s CloudTilesTests.
 */
class CloudTileStoreTests {
    /**
     * The store keeps what the box sent in its order: a body that came
     * twice once, a whole piece over the pieces before it, a closed tile
     * over every piece of it.
     */
    @Test
    fun theStoreKeepsTheBoxsOrder() {
        val v = CloudTileVectors.load()
        val closed = v.body("closed")
        val whole = v.body("whole")
        val a1 = v.body("append 17:00")
        val a2 = v.body("append 17:05")
        val now = whole.tileStart + 6 * 3_600_000
        val want = CloudTiles.lay(listOf(closed, whole, a1, a2))

        // A forwarded append that arrived before the answer, and the
        // answer, which carries it again.
        var s = CloudTileStore()
        for (t in listOf(a2, whole, a1, a2, closed)) s = s.take(t, now)
        assertEquals(want, s.laid)
        assertEquals(4, s.bodies.size)

        // A whole piece sent later drops the pieces before it.
        val later = whole.copy(header = whole.header.copy(seq = 99uL, wallMs = (a2.header.wallMs ?: 0) + 1))
        s = s.take(later, now)
        assertEquals(1, s.bodies.count { it.tileId == whole.tileId })

        // Two days on, both tiles have gone, and neither comes back.
        s = s.take(later, whole.tileEnd + CloudTiles.TILE_KEEP_MS)
        assertTrue(s.isEmpty)
    }

    /**
     * The box sends a closed tile again when its ledger changed under it.
     * The later one replaces the first; a piece of a closed tile still
     * changes nothing.
     */
    @Test
    fun aLaterClosedTileReplacesTheFirst() {
        val v = CloudTileVectors.load()
        val closed = v.body("closed")
        val flipped = closed.data.also { it[0] = (it[0].toInt() xor 1).toByte() }
        val fixed = closed.copy(
            data = flipped,
            etag = HistoryGeometry.etag(flipped),
            header = closed.header.copy(seq = closed.header.seq + 10uL, wallMs = (closed.header.wallMs ?: 0) + 3_600_000),
        )
        val whole = v.body("whole")
        val piece = whole.copy(tileId = closed.tileId, startMs = closed.startMs, header = whole.header.copy(wallMs = (fixed.header.wallMs ?: 0) + 1))

        var s = CloudTileStore()
        val now = closed.tileEnd + 3_600_000
        for (t in listOf(closed, fixed, piece)) s = s.take(t, now)
        assertEquals(listOf(fixed), s.bodies)

        // The first version, late: it replaces nothing.
        s = s.take(closed, now)
        assertEquals(listOf(fixed), s.bodies)
    }
}
