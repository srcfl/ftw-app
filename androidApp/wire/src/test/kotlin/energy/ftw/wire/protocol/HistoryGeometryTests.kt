package energy.ftw.wire.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The twin of HistoryGeometryTests in NodeTests.swift.
 * `energyIsTheMeanPowerTimesTheStep` reads the model's `EnergyToday` and
 * comes with that port.
 */
class HistoryGeometryTests {
    /**
     * Values the box's go/protocol/tiles_test.go checks against the web
     * app's own functions: the same tile on all three.
     */
    @Test
    fun tilesAreTheBoxesTiles() {
        assertEquals(144, HistoryGeometry.pointsPerTile(Resolution.FIVE_MINUTES))
        assertEquals(168, HistoryGeometry.pointsPerTile(Resolution.HOUR))
        val start = HistoryGeometry.tileStart(Resolution.FIVE_MINUTES, 1_760_000_000_000.0)
        assertEquals(0.0, start % 43_200_000)
        assertEquals("5m/3/40740", HistoryGeometry.tileId(Resolution.FIVE_MINUTES, 3, start))
        assertEquals("c8fff215", HistoryGeometry.etag(ByteArray(16) { it.toByte() }))
        assertEquals("811c9dc5", HistoryGeometry.etag(ByteArray(0)))
    }

    @Test
    fun twoDaysAtFiveMinutesIsOneQuery() {
        // HistoryModel.spanMs and maxPoints in FTWKit, which `:kit` ports.
        val spanMs = 48 * 3_600_000.0
        val maxPoints = 1500
        val now = 1_791_799_200_000.0
        val plan = HistoryGeometry.plan(Resolution.FIVE_MINUTES, fromMs = now - spanMs, toMs = now, maxPoints = maxPoints)
        assertEquals(Resolution.FIVE_MINUTES, plan.res)
        assertEquals(1, plan.stride)
        assertTrue(plan.tiles.first().startMs <= now - spanMs)
        assertTrue(plan.tiles.last().startMs + 43_200_000 >= now)
        assertTrue(plan.tiles.sumOf { it.points } <= maxPoints)
    }

    @Test
    fun aMissingTileStaysMissingAndAHoleIsNotZero() {
        val plan = HistoryGeometry.TilePlan(
            res = Resolution.FIVE_MINUTES,
            stride = 72,
            stepMs = 21_600_000.0,
            tiles = listOf(
                HistoryGeometry.PlannedTile("a", 0.0, 2),
                HistoryGeometry.PlannedTile("b", 43_200_000.0, 2),
                HistoryGeometry.PlannedTile("c", 86_400_000.0, 2),
            ),
        )
        val a = HistChunk(
            "a", "", Resolution.FIVE_MINUTES, 0.0, 21_600_000.0, listOf("pv_w", "grid_w"),
            HistoryGeometry.pack(listOf(listOf(-100, -200), listOf(5, MISSING_SAMPLE))), false,
        )
        val c = HistChunk("c", "", Resolution.FIVE_MINUTES, 86_400_000.0, 21_600_000.0, listOf("grid_w"), HistoryGeometry.pack(listOf(listOf(0, 7))), true)
        val frame = HistoryGeometry.assemble(plan, listOf("grid_w", "pv_w"), mapOf("a" to a, "c" to c))
        assertEquals(6, frame.points)
        assertEquals(listOf(5, MISSING_SAMPLE, MISSING_SAMPLE, MISSING_SAMPLE, 0, 7), frame.columns[0])
        assertEquals(listOf(-100, -200, MISSING_SAMPLE, MISSING_SAMPLE, MISSING_SAMPLE, MISSING_SAMPLE), frame.columns[1])
        assertEquals(0, frame.value("grid_w", 4))
        assertNull(frame.value("grid_w", 1))
        val clipped = HistoryGeometry.clip(frame, fromMs = 21_600_000.0, toMs = 108_000_000.0)
        assertEquals(21_600_000.0, clipped.startMs)
        assertEquals(4, clipped.points)
    }
}
