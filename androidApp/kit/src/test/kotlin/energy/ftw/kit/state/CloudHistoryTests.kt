package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.wire.identity.CloudIdentity
import energy.ftw.wire.carrier.CloudTiles
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.HistoryGeometry
import energy.ftw.wire.protocol.MISSING_SAMPLE
import energy.ftw.wire.protocol.Resolution
import energy.ftw.wire.protocol.decodeCbor
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The history while the box cannot answer: FTW Cloud's tiles, signed by the
 * box and dated, and the box's own answer the moment it comes back. The
 * twin of CloudHistoryTests.swift.
 *
 * Left out: `theDemosAwayBoxDrawsFromTheCopy`, which reaches the simulated
 * box's and FTW Cloud's internals across modules and runs on
 * `GridTodayShareTests` (A9). The emulator's `demoBoxAway` shows the same
 * path.
 */
class CloudHistoryTests {
    private data class Away(val w: CloudSite, val history: HistoryModel, val start: Long)

    /** A home whose box is away; FTW Cloud holds yesterday's closed tile, today's whole up to 30 buckets and six more. */
    private fun TestScope.awayBox(): Away {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        val start = w.at / SPAN * SPAN
        w.service.tiles = listOf(
            tile(w, start = start - SPAN, closed = true),
            tile(w, start = start, filled = 30),
            tile(w, start = start, first = 30, count = 6),
        )
        w.open()
        val history = HistoryModel(w.site, backgroundScope)
        w.connectCloud()
        return Away(w, history, start)
    }

    @Test
    fun aBoxAwayDrawsFTWCloudsTilesDated() = runTest {
        val (w, history, start) = awayBox()
        w.run(100.0)

        val asked = assertNotNull(w.service.received.firstOrNull { it.t == CloudTiles.MSG_TILES_GET })
        assertEquals(true, decodeCbor(asked.b)["have"]?.entries?.isEmpty())
        assertTrue(history.fromCloud)
        assertTrue(w.boxSession.sent.isEmpty(), "nothing went to a box that is not there")

        // Yesterday's tile and the six buckets appended to today's.
        val grid = history.samples(EnergyNode.GRID, fromMs = (start - SPAN).toDouble())
        assertEquals(100.0, grid.first().watts)
        val today = grid.filter { it.startMs >= start.toDouble() }
        assertEquals(135.0, today[35].watts)
        // FTW Cloud has answered: what it lacks is not on its way. Nor is
        // the time after the copy ends a hole the box confirmed: it is left
        // out, so the sum counts nothing as not recorded.
        assertFalse(grid.any { it.fetching })
        assertEquals(36, today.size)
        assertEquals(0.0, EnergyToday.sum(today, fromMs = start.toDouble()).missingMs)

        // Dated where the copy ends, never as now.
        val upTo = (start + 36 * STEP).toDouble()
        assertEquals(upTo, history.cloudUpToMs)
        val note = assertNotNull(history.cloudNote(nowMs = w.scheduler.nowMs, zone = UTC))
        assertEquals("From FTW Cloud · up to ${AppWords.clock(upTo, UTC)}", note)
        assertFalse(note.lowercase().contains("live"))
        assertFalse(note.lowercase().contains("now"))

        // A closed tile from the copy is the box's bytes: it goes into the
        // same file the box's tiles do, and is offered as held next time.
        val yesterday = HistoryGeometry.tileId(Resolution.FIVE_MINUTES, stride = 1, startMs = (start - SPAN).toDouble())
        assertEquals(true, history.file?.tiles?.any { it.tileId == yesterday && !it.partial })

        // The box sends the next bucket as it closes; FTW Cloud forwards it.
        w.service.push(tile(w, start = start, first = 36, count = 1))
        w.run(50.0)
        assertEquals((start + 37 * STEP).toDouble(), history.cloudUpToMs)
        assertEquals(136.0, history.samples(EnergyNode.GRID, fromMs = start.toDouble())[36].watts)
    }

    /**
     * A launch after one that drew FTW Cloud's copy, with the box still
     * away: the file draws it at once, the copy's answer brings nothing
     * new, and what is shown stays dated as the copy.
     */
    @Test
    fun aRelaunchWithTheBoxStillAwayStaysDated() = runTest {
        val (w, history, start) = awayBox()
        w.run(100.0)
        assertTrue(history.fromCloud)
        w.site.persistNow(wait = true)
        w.site.destroy()
        // A file already queued off this thread is skipped by the waited
        // write as unchanged: let it land before the next launch reads it.
        w.files.writeLater("drain", ByteArray(0))?.get()

        w.open()
        val again = HistoryModel(w.site, backgroundScope)
        assertNotNull(again.frame, "the file draws before the copy answers")
        w.connectCloud()
        w.run(100.0)
        assertTrue(again.fromCloud)
        assertEquals((start + 36 * STEP).toDouble(), again.cloudUpToMs)
        assertNotNull(again.cloudNote(nowMs = w.scheduler.nowMs, zone = UTC))
        val today = again.samples(EnergyNode.GRID, fromMs = start.toDouble())
        assertEquals(0.0, EnergyToday.sum(today, fromMs = start.toDouble()).missingMs)
    }

    private fun CloudSite.boxAnswers(start: Long) {
        boxSession.history = listOf(
            boxTile(start = start - SPAN, filled = 144, closed = true, base = 500),
            boxTile(start = start, filled = 37, closed = false, base = 500),
        )
        site.connect(boxSession)
        boxSession.open(scheduler.nowMs)
        boxSession.helloOk(uptimeMs = uptime, cloud = identity, caps = listOf(Contract.CAP_CLOUD_LINK, Contract.CAP_API_PASSTHROUGH, Contract.CAP_HISTORY_5M))
        boxSession.snap(uptimeMs = uptime, gridW = 900)
    }

    /** The box answered, then went away again: a closed tile from the copy with other values does not replace the box's own. */
    @Test
    fun theBoxsOwnClosedTileWinsOverTheCopys() = runTest {
        val (w, history, start) = awayBox()
        w.run(100.0)
        w.boxAnswers(start)
        w.run(200.0)
        assertEquals(500.0, history.samples(EnergyNode.GRID, fromMs = (start - SPAN).toDouble()).first().watts)

        w.boxSession.drop()
        w.run(50.0)
        w.service.push(tile(w, start = start - SPAN, closed = true, base = 700))
        w.run(50.0)
        assertEquals(500.0, history.samples(EnergyNode.GRID, fromMs = (start - SPAN).toDouble()).first().watts)
    }

    /**
     * A launch whose file holds the box's own history, further than the
     * copy reaches: the box away, the copy's answer adds nothing, and what
     * is shown is not labelled as the copy.
     */
    @Test
    fun theBoxsCachedHistoryIsNotLabelledTheCopy() = runTest {
        val (w, history, start) = awayBox()
        w.run(100.0)
        w.boxAnswers(start)
        w.run(200.0)
        assertFalse(history.fromCloud)
        w.site.persistNow(wait = true)
        w.site.destroy()
        // A file already queued off this thread is skipped by the waited
        // write as unchanged: let it land before the next launch reads it.
        w.files.writeLater("drain", ByteArray(0))?.get()

        w.open()
        val again = HistoryModel(w.site, backgroundScope)
        w.connectCloud()
        w.run(100.0)
        assertFalse(again.fromCloud)
        assertNull(again.cloudNote(nowMs = w.scheduler.nowMs, zone = UTC))
        assertEquals(536.0, again.samples(EnergyNode.GRID, fromMs = start.toDouble())[36].watts)
    }

    @Test
    fun theBoxsAnswerReplacesTheCopy() = runTest {
        val (w, history, start) = awayBox()
        w.run(100.0)
        assertTrue(history.fromCloud)

        // The box comes back and answers for itself.
        w.boxAnswers(start)
        w.run(200.0)
        assertTrue("hist.query" in w.boxSession.sent)
        assertFalse(history.fromCloud)
        assertNull(history.cloudUpToMs)
        assertNull(history.cloudNote(nowMs = w.scheduler.nowMs))
        assertEquals(536.0, history.samples(EnergyNode.GRID, fromMs = start.toDouble())[36].watts)

        // While the box streams and has answered, the copy adds nothing.
        val before = history.frame
        w.service.push(tile(w, start = start, first = 37, count = 1, base = 900))
        w.run(50.0)
        assertEquals(before, history.frame)
    }

    @Test
    fun aForgedOrUnsignedTileIsNeverLaid() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        val start = w.at / SPAN * SPAN
        val real = tile(w, start = start, filled = 30)
        val other = tile(w, start = start, filled = 30, base = 999)
        w.service.tiles = listOf(
            // Another tile's body under this tile's signature.
            CloudWire.Envelope(CloudWire.MSG_TILES, other.b, real.sig),
            // No signature at all.
            CloudWire.Envelope(CloudWire.MSG_TILES, real.b, ByteArray(0)),
            // Signed, but not a tile: the etag does not match its data.
            tile(w, start = start - SPAN, closed = true, etag = "00000000"),
        )
        w.open()
        val history = HistoryModel(w.site, backgroundScope)
        w.connectCloud()
        w.run(100.0)
        assertTrue(w.service.received.any { it.t == CloudTiles.MSG_TILES_GET })
        assertTrue(w.site.cloudTiles.isEmpty)
        assertFalse(history.fromCloud)
        assertTrue(history.samples(EnergyNode.GRID, fromMs = (start - SPAN).toDouble()).all { it.watts == null })
    }

    @Test
    fun withTheCopyOffNothingIsAsked() = runTest {
        val w = CloudSite(this)
        // The box linked for its tunnel, the readable copy off: no tables.
        w.files.writeJson("cloud-s1", CloudCache(CloudIdentity(w.box.pk, w.box.boot), null).json)
        w.open()
        val history = HistoryModel(w.site, backgroundScope)
        w.connectCloud()
        w.run(100.0)
        assertFalse(w.service.received.any { it.t == CloudTiles.MSG_TILES_GET })
        assertFalse(history.fromCloud)
    }

    /** A copy that ends on another day says which. */
    @Test
    fun anOlderCopyNamesItsDay() = runTest {
        val (w, history, start) = awayBox()
        w.run(100.0)
        val note = assertNotNull(history.cloudNote(nowMs = start.toDouble() + 3 * 86_400_000, zone = UTC))
        assertTrue(note.startsWith("From FTW Cloud · up to "))
        assertFalse(note.contains("today"))
        assertTrue(note.endsWith(AppWords.clock((start + 36 * STEP).toDouble(), UTC)))
    }

    companion object {
        const val SPAN: Long = 43_200_000
        const val STEP: Long = 300_000
        val UTC: ZoneId = ZoneId.of("UTC")

        /**
         * A tile of the box's four series as the box signs it: points
         * [first, first + count) of the tile that starts at [start], each a
         * value below [filled] and missing from there. Series s, point i
         * holds [base] × (s + 1) + i.
         */
        fun tile(
            w: CloudSite,
            start: Long,
            first: Int = 0,
            count: Int = 144,
            filled: Int = 144,
            closed: Boolean = false,
            base: Int = 100,
            etag: String? = null,
        ): CloudWire.Envelope {
            val data = HistoryGeometry.pack((0 until 4).map { s -> (first until first + count).map { i -> if (i < filled) base * (s + 1) + i else MISSING_SAMPLE } })
            val h = w.box.header(w.at)
            return w.box.seal(
                CloudWire.MSG_TILES,
                h + listOf(
                    "tileId" to Cbor.Text(HistoryGeometry.tileId(Resolution.FIVE_MINUTES, stride = 1, startMs = start.toDouble())),
                    "etag" to Cbor.Text(etag ?: HistoryGeometry.etag(data)), "res" to Cbor.Text("5m"),
                    "startMs" to Cbor.int(start + first * STEP), "stepMs" to Cbor.int(STEP),
                    "series" to Cbor.Array(CloudTiles.TILE_SERIES.map { Cbor.Text(it) }), "data" to Cbor.Bytes(data), "partial" to Cbor.Bool(!closed),
                ),
            )
        }

        /** The box's own tile over Noise, for when it answers again. */
        fun boxTile(start: Long, filled: Int, closed: Boolean, base: Int): HistChunk {
            val data = HistoryGeometry.pack((0 until 4).map { s -> (0 until 144).map { i -> if (i < filled) base * (s + 1) + i else MISSING_SAMPLE } })
            return HistChunk(
                HistoryGeometry.tileId(Resolution.FIVE_MINUTES, stride = 1, startMs = start.toDouble()), HistoryGeometry.etag(data), Resolution.FIVE_MINUTES,
                start.toDouble(), STEP.toDouble(), CloudTiles.TILE_SERIES, data, partial = !closed,
            )
        }
    }
}

/** From CloudTilesTests.swift: the test that reads the history model. */
class CloudTilesHistoryTests {
    /** The history asks the box for the series a tile carries, so a closed tile from the copy and one from the box are the same bytes. */
    @Test
    fun theHistoryAsksForTheTilesSeries() {
        assertEquals(CloudTiles.TILE_SERIES, HistoryModel.SERIES)
    }
}
