package energy.ftw.wire.carrier

import energy.ftw.wire.protocol.HistoryGeometry
import energy.ftw.wire.protocol.Resolution
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.support.bytesFromHex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The twin of CloudTilesTests.swift. The store's own tests
 * (`theStoreKeepsTheBoxsOrder`, the store half of
 * `aLaterClosedTileReplacesTheFirst`) are `:kit`'s CloudTileStoreTests;
 * `theHistoryAsksForTheTilesSeries` reads `:kit`'s HistoryModel and is
 * `CloudTilesHistoryTests` in :kit.
 */
class CloudTilesTests {
    @Test
    fun everyShapeVerifiesDecodesAndChecks() {
        val v = CloudTileVectors.load()
        val pk = bytesFromHex(v.boxKey.pk)
        val home = assertNotNull(v.boxKey.home)
        assertEquals(home, CloudWire.homeId(pk))
        assertEquals(CloudTiles.TILE_SERIES, v.series)
        for (t in v.tiles) {
            val env = v.envelope(t)
            assertContentEquals(bytesFromHex(t.envelope), CloudWire.decodeFrame(bytesFromHex(t.frame)), t.name)
            assertEquals(CloudWire.MSG_TILES, env.t)
            assertTrue(CloudWire.verify(pk, home, env), t.name)
            val body = CloudTiles.Tiles.from(env.b)
            body.check()
            assertTrue(body.tileId == t.tileId && body.etag == t.etag && body.startMs == t.startMs, t.name)
            assertTrue(body.points == t.points && body.partial == t.partial && body.header.seq == t.seq, t.name)
        }
    }

    @Test
    fun aForgedTileDoesNotVerify() {
        val v = CloudTileVectors.load()
        val home = assertNotNull(v.boxKey.home)
        val env = v.envelope(v.forged)
        assertFalse(CloudWire.verify(bytesFromHex(v.boxKey.pk), home, env))
        // An unsigned copy of a real tile fails too.
        val bare = v.envelope(v.tiles[0]).copy(sig = ByteArray(0))
        assertFalse(CloudWire.verify(bytesFromHex(v.boxKey.pk), home, bare))
    }

    @Test
    fun layMatchesGoForEveryCase() {
        val v = CloudTileVectors.load()
        val cases = LinkedHashMap<List<String>, MutableList<CloudTileVectors.Laid>>()
        for (l in v.laid) cases.getOrPut(l.of) { mutableListOf() }.add(l)
        assertEquals(5, cases.size)
        for ((of, want) in cases) {
            val got = CloudTiles.lay(of.map { v.body(it) })
            assertEquals(want.size, got.size, "$of")
            for ((g, w) in got.zip(want)) {
                assertTrue(g.tileId == w.tileId && g.etag == w.etag && g.partial == w.partial && g.startMs.toLong() == w.startMs, "$of")
                assertContentEquals(bytesFromHex(w.data), g.data, "$of ${w.tileId}")
            }
        }
    }

    @Test
    fun tilesGetAndTilesEndAreGosBytes() {
        val v = CloudTileVectors.load()
        val closed = v.body("closed")
        val env = CloudWire.encodeUnsigned(CloudTiles.MSG_TILES_GET, CloudTiles.tilesGet(mapOf(closed.tileId to closed.etag)))
        assertContentEquals(bytesFromHex(v.tilesGet.envelope), env)
        val end = CloudWire.Envelope.decode(bytesFromHex(v.tilesEnd.envelope))
        assertEquals(CloudTiles.MSG_TILES_END, end.t)
        assertEquals(3L, decodeCbor(end.b)["n"]?.int64)
    }

    @Test
    fun checkRefusesWhatIsNotATile() {
        val v = CloudTileVectors.load()
        val good = v.body("append 17:00")
        val cases: Map<String, (CloudTiles.Tiles) -> CloudTiles.Tiles> = mapOf(
            "etag" to { t -> t.copy(etag = "00000000") },
            "hourly" to { t -> t.copy(res = "1h") },
            "step" to { t -> t.copy(stepMs = 600_000) },
            "off the grid" to { t -> t.copy(startMs = t.startMs + 1) },
            "another tile's id" to { t -> t.copy(tileId = HistoryGeometry.tileId(Resolution.FIVE_MINUTES, 1, (t.tileStart - 43_200_000).toDouble())) },
            "stride 2" to { t -> t.copy(tileId = HistoryGeometry.tileId(Resolution.FIVE_MINUTES, 2, t.tileStart.toDouble())) },
            "no series" to { t -> t.copy(series = emptyList()) },
            "twice a series" to { t -> t.copy(series = listOf("grid_w", "grid_w", "pv_w", "load_w")) },
            "another series" to { t -> t.copy(series = listOf("grid_w", "pv_w", "battery_w", "ev_w")) },
            "closed but a piece" to { t -> t.copy(partial = false) },
            "half a column" to { t ->
                val data = t.data.copyOf(t.data.size - 2)
                t.copy(data = data, etag = HistoryGeometry.etag(data))
            },
            "past the tile" to { t ->
                val data = t.data + t.data
                t.copy(startMs = t.tileStart + 143 * 300_000, data = data, etag = HistoryGeometry.etag(data))
            },
        )
        for ((name, mutate) in cases) {
            val t = mutate(good)
            assertFailsWith<CloudWire.WireError>(name) { t.check() }
        }
    }

    /**
     * The box sends a closed tile again when its ledger changed under it.
     * The later one replaces the first; a piece of a closed tile still
     * changes nothing. The store's half of the Swift test comes with `:kit`.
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

        assertEquals(listOf(fixed.etag), CloudTiles.lay(listOf(closed, fixed, piece)).map { it.etag })
    }
}
