package energy.ftw.kit.state

import energy.ftw.kit.carrier.Rig
import energy.ftw.kit.format.CarTextTests
import energy.ftw.shared.SessionPhase
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.HeldTile
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.HistEnd
import energy.ftw.wire.protocol.HistQuery
import energy.ftw.wire.protocol.HistoryGeometry
import energy.ftw.wire.protocol.MISSING_SAMPLE
import energy.ftw.wire.protocol.Resolution
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// From FTWKitTests/NodeTests.swift: the live ring buffer and history from
// the box's tiles. `HistoryGeometryTests` is :wire's; `ReadoutTests` waits
// for `Readouts.ahead` (A6).

class RingBufferTests {
    @Test
    fun keepsTheLatestInOrder() {
        val ring = RingBuffer<Int>(3)
        assertTrue(ring.isEmpty)
        assertNull(ring.last)
        for (i in 1..2) ring.append(i)
        assertEquals(listOf(1, 2), ring.elements)
        assertEquals(2, ring.last)
        for (i in 3..5) ring.append(i)
        // Full: the oldest go first, and the order is still oldest first.
        assertEquals(3, ring.count)
        assertEquals(listOf(3, 4, 5), ring.elements)
        assertEquals(5, ring.last)
        ring.append(6)
        assertEquals(listOf(4, 5, 6), ring.elements)
        ring.removeAll()
        assertTrue(ring.isEmpty)
        ring.append(7)
        assertEquals(listOf(7), ring.elements)
    }

    @Test
    fun aStreamThatStopsBreaksTheCurve() {
        val trace = LiveTrace()
        val t0 = 1_000_000.0
        for (i in 0 until 5) trace.record(mapOf(Contract.FID.PV_W to -1000.0 - i), atMs = t0 + i * 1000)
        // Ten seconds of silence, then the stream again.
        for (i in 0 until 3) trace.record(mapOf(Contract.FID.PV_W to -900.0), atMs = t0 + 15_000 + i * 1000)
        val points = trace.points(Contract.FID.PV_W, sinceMs = 0.0)
        assertEquals(8, points.size)
        assertEquals(points.map { it.t }.sorted(), points.map { it.t })
        val runs = LiveTrace.runs(points)
        assertEquals(setOf(0, 1), runs.map { it.first }.toSet())
        assertEquals(5, runs.count { it.first == 0 })
        // The window is a window: older points are not drawn.
        assertEquals(3, trace.points(Contract.FID.PV_W, sinceMs = t0 + 15_000).size)
        // The mode is not a reading.
        trace.record(mapOf(Contract.FID.MODE to 1.0), atMs = t0 + 20_000)
        assertTrue(trace.points(Contract.FID.MODE, sinceMs = 0.0).isEmpty())
    }

    @Test
    fun theRingHoldsFiveMinutesAtTheFastestAndNoMore() {
        val trace = LiveTrace()
        // Five frames a second, the most the box sends through FTW Cloud.
        for (i in 0 until LiveTrace.CAPACITY + 50) trace.record(mapOf(Contract.FID.GRID_W to i.toDouble()), atMs = i * 200.0)
        val points = trace.points(Contract.FID.GRID_W, sinceMs = 0.0)
        assertEquals(LiveTrace.CAPACITY, points.size)
        assertEquals(50.0, points.first().v)
        assertEquals((LiveTrace.CAPACITY + 49).toDouble(), points.last().v)
        assertTrue(points.last().t - points.first().t >= LiveTrace.WINDOW_MS - 200)
    }

    /**
     * Frames come as readings land, so most carry another device's news. A
     * device whose value did not move repeats once a second, as it did at
     * 1 Hz, and its curve keeps one run.
     */
    @Test
    fun aFrameThatCarriesAnotherDevicesReadingAddsNoPoint() {
        val trace = LiveTrace()
        val t0 = 1_000_000.0
        for (i in 0 until 50) {
            trace.record(mapOf(Contract.FID.GRID_W to 1000.0 + i, Contract.FID.PV_W to -2000.0), atMs = t0 + i * 200)
        }
        assertEquals(50, trace.points(Contract.FID.GRID_W, sinceMs = 0.0).size)
        val pv = trace.points(Contract.FID.PV_W, sinceMs = 0.0)
        assertEquals(10, pv.size)
        assertEquals(1, LiveTrace.runs(pv).map { it.first }.toSet().size)
        // A move goes in at once, whatever the last point's age.
        trace.record(mapOf(Contract.FID.PV_W to -2100.0), atMs = t0 + 50 * 200)
        assertEquals(-2100.0, trace.points(Contract.FID.PV_W, sinceMs = 0.0).last().v)
    }

    @Test
    fun recordsWhatArrivesAndNothingWhileTheStreamIsQuiet() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        rig.run(5_000.0)
        val before = home.nodes.live.points(Contract.FID.BATTERY_W, sinceMs = 0.0)
        assertTrue(before.size >= 3)
        // Silence: no frames, so no points, however long the clock runs.
        box.mute = true
        rig.run(10_000.0)
        assertEquals(before.size, home.nodes.live.points(Contract.FID.BATTERY_W, sinceMs = 0.0).size)
        box.mute = false
        rig.run(3_000.0)
        val after = home.nodes.live.points(Contract.FID.BATTERY_W, sinceMs = 0.0)
        assertTrue(after.size > before.size)
        assertEquals(2, LiveTrace.runs(after).map { it.first }.toSet().size)
    }
}

class HistoryPlotTests {
    private val step = 300_000.0

    private fun sample(i: Int, w: Double?, fetching: Boolean = false) = HistorySample(startMs = i * step, stepMs = step, watts = w, fetching = fetching)

    @Test
    fun everyPointSitsOnTheGrid() {
        val points = HistoryPlot.points(listOf(sample(0, 100.0), sample(1, 200.0), sample(2, 300.0)), fromMs = 0.0)
        assertEquals(listOf(0.0, step, 2 * step), points.map { it.id })
        assertEquals(listOf(step / 2, step * 1.5, step * 2.5), points.map { it.t })
        assertEquals(1, points.map { it.run }.toSet().size)
        assertTrue(points.all { it.kind == HistoryPlot.Point.Kind.MEASURED })
    }

    @Test
    fun aStretchBeingFetchedIsAStraightEstimate() {
        val points = HistoryPlot.points(listOf(sample(0, 100.0), sample(1, null, fetching = true), sample(2, null, fetching = true), sample(3, 400.0)), fromMs = 0.0)
        val estimates = points.filter { it.kind == HistoryPlot.Point.Kind.ESTIMATE }
        assertEquals(listOf(step, 2 * step), estimates.map { it.id })
        assertEquals(listOf(200.0, 300.0), estimates.map { it.v })
        // The measured line breaks under the bridge: it never claims a value
        // there.
        val measured = points.filter { it.kind == HistoryPlot.Point.Kind.MEASURED }
        assertEquals(2, measured.size)
        assertNotEquals(measured[0].run, measured[1].run)
        // Once the data arrives, the same points are measured: an estimate
        // grows into its value.
        val arrived = HistoryPlot.points(listOf(sample(0, 100.0), sample(1, 150.0), sample(2, 380.0), sample(3, 400.0)), fromMs = 0.0)
        assertEquals(points.map { it.id }, arrived.map { it.id })
        assertTrue(arrived.all { it.kind == HistoryPlot.Point.Kind.MEASURED })
        assertEquals(1, arrived.map { it.run }.toSet().size)
    }

    @Test
    fun aHoleTheBoxConfirmsIsABreak() {
        val points = HistoryPlot.points(listOf(sample(0, 100.0), sample(1, null), sample(2, null), sample(3, 400.0)), fromMs = 0.0)
        assertEquals(listOf(0.0, 3 * step), points.map { it.id })
        assertTrue(points.all { it.kind == HistoryPlot.Point.Kind.MEASURED })
        assertNotEquals(points[0].run, points[1].run)
    }

    @Test
    fun noBridgeWithoutAMeasuredPointOnEachSide() {
        val tail = HistoryPlot.points(listOf(sample(0, 100.0), sample(1, null, fetching = true)), fromMs = 0.0)
        assertEquals(listOf(HistoryPlot.Point.Kind.MEASURED), tail.map { it.kind })
        val head = HistoryPlot.points(listOf(sample(0, null, fetching = true), sample(1, 100.0)), fromMs = 0.0)
        assertEquals(listOf(HistoryPlot.Point.Kind.MEASURED), head.map { it.kind })
        val afterHole = HistoryPlot.points(listOf(sample(0, 100.0), sample(1, null), sample(2, null, fetching = true), sample(3, 300.0)), fromMs = 0.0)
        assertTrue(afterHole.none { it.kind == HistoryPlot.Point.Kind.ESTIMATE })
    }

    /**
     * A tile that has not arrived is on its way while the model loads; a
     * hole in a tile that arrived is the box saying it has nothing.
     */
    @Test
    fun onlyATileNotYetHereIsFetching() {
        val frame = HistoryGeometry.Frame(
            startMs = 0.0, stepMs = step, points = 4, names = listOf("pv_w"),
            columns = listOf(listOf(100, MISSING_SAMPLE, MISSING_SAMPLE, 400)),
            arrived = listOf(true, true, false, true),
        )
        val loading = HistoryModel.samples(frame, EnergyNode.SOLAR, fromMs = 0.0, fetching = true)
        assertEquals(listOf(false, false, true, false), loading.map { it.fetching })
        val settled = HistoryModel.samples(frame, EnergyNode.SOLAR, fromMs = 0.0, fetching = false)
        assertTrue(settled.none { it.fetching })
    }
}

/**
 * The demo's slow tile, end to end: while it is on its way the chart has
 * an estimate there; once it lands the same points are measured.
 */
class HistoryGapTests {
    @Test
    fun aTileHeldBackIsBridgedThenFilled() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val box = assertNotNull(rig.box)
        box.holdTileMs = 2_000.0
        val history = assertNotNull(rig.app.home).nodes.history
        history.activate()
        rig.run(1_000.0)
        val from = rig.scheduler.nowMs - HistoryModel.SPAN_MS
        val waiting = history.samples(EnergyNode.HOME, fromMs = from)
        assertTrue(history.loading)
        assertTrue(waiting.any { it.fetching })
        val bridged = HistoryPlot.points(waiting, fromMs = from)
        val estimates = bridged.filter { it.kind == HistoryPlot.Point.Kind.ESTIMATE }
        assertTrue(estimates.isNotEmpty())
        rig.run(2_500.0)
        assertFalse(history.loading)
        val filled = HistoryPlot.points(history.samples(EnergyNode.HOME, fromMs = from), fromMs = from)
        assertTrue(filled.all { it.kind == HistoryPlot.Point.Kind.MEASURED })
        // The points that were estimates are now measured, with the same
        // identity.
        val ids = filled.map { it.id }.toSet()
        assertTrue(estimates.all { it.id in ids })
    }
}

/**
 * The step the box is still filling: energy so far over the whole five
 * minutes, so a fifth of the sun one minute in. It is on its way until the
 * box sends it closed, never read as the step's mean.
 */
class OpenStepTests {
    private val step = CarTextTests.t

    private fun sample(history: HistoryModel): HistorySample? =
        history.samples(EnergyNode.SOLAR, fromMs = step - 300_000).firstOrNull { it.startMs == step }

    @Test
    fun aStepAskedForWhileFillingHasNoValue() = runTest {
        val rig = DemoRig(this, nowMs = step + 60_000)
        rig.app.startDemo()
        val history = assertNotNull(rig.app.home).nodes.history
        history.activate()
        rig.run(3_000.0)
        assertTrue(history.loaded)
        assertNotNull(sample(history))
        assertNull(sample(history)?.watts)
        // The step before it closed and has its mean.
        val before = history.samples(EnergyNode.SOLAR, fromMs = step - 300_000).firstOrNull { it.startMs == step - 300_000 }
        assertTrue((before?.watts ?: 0.0) > 100)
        // Past its end with no new answer it stays on its way: not a
        // value, and not five minutes the box did not record.
        history.deactivate()
        rig.run(5 * 60_000.0, step = 1_000.0)
        assertNull(sample(history)?.watts)
        assertEquals(true, sample(history)?.fetching)
        val today = assertNotNull(history.today(EnergyNode.SOLAR))
        assertEquals(0.0, today.missingMs)
    }

    /** Only steps that had not closed when the tile came go: on a five-minute boundary the step that just closed stays. */
    @Test
    fun onlyStepsStillFillingGo() {
        val step = 300_000.0
        val data = HistoryGeometry.pack(listOf(listOf(100, 200, 7), listOf(-1, -2, -3)))
        val tile = HistChunk("t", HistoryGeometry.etag(data), Resolution.FIVE_MINUTES, 0.0, step, listOf("pv_w", "grid_w"), data, partial = true)
        fun kept(atMs: Double): List<List<Int>> {
            val c = HistoryModel.withoutFillingSteps(tile, receivedAtMs = atMs)
            assertEquals(HistoryGeometry.etag(c.data), c.etag)
            return HistoryGeometry.unpack(c.data, seriesCount = 2)
        }
        // Half way through the third step.
        assertEquals(listOf(listOf(100, 200, MISSING_SAMPLE), listOf(-1, -2, MISSING_SAMPLE)), kept(2.5 * step))
        // On the boundary: the second step has just closed.
        assertEquals(listOf(listOf(100, 200, MISSING_SAMPLE), listOf(-1, -2, MISSING_SAMPLE)), kept(2 * step))
        // A phone a few seconds behind the box asks before the boundary:
        // the second step goes too, and comes closed on the next ask.
        assertEquals(listOf(listOf(100, MISSING_SAMPLE, MISSING_SAMPLE), listOf(-1, MISSING_SAMPLE, MISSING_SAMPLE)), kept(2 * step - 3_000))
        // Every step closed: nothing changes.
        assertEquals(tile, HistoryModel.withoutFillingSteps(tile, receivedAtMs = 3 * step))
        // What is taken is what goes on its way.
        assertEquals(HistoryModel.ClosedOpen(2 * step, 3 * step), HistoryModel.fillingSteps(tile, receivedAtMs = 2.5 * step))
        assertNull(HistoryModel.fillingSteps(tile, receivedAtMs = 3 * step))
    }

    /** Only the steps taken are on their way: a gap the box confirmed before them stays a hole once the box has answered. */
    @Test
    fun aConfirmedGapIsStillAHole() {
        val step = 300_000.0
        val frame = HistoryGeometry.Frame(
            startMs = 0.0, stepMs = step, points = 4, names = listOf("pv_w"),
            columns = listOf(listOf(-100, MISSING_SAMPLE, MISSING_SAMPLE, MISSING_SAMPLE)),
            arrived = listOf(true, false, false, false),
        )
        val samples = HistoryModel.samples(frame, EnergyNode.SOLAR, fromMs = 0.0, fetching = false, stillFilling = HistoryModel.ClosedOpen(2 * step, 3 * step))
        assertEquals(listOf(false, false, true, false), samples.map { it.fetching })
    }

    /** While history is asked for, the box is asked each five minutes, so the step lands closed soon after it ends. */
    @Test
    fun theClosedStepLandsOnTheNextAsk() = runTest {
        val rig = DemoRig(this, nowMs = step + 60_000)
        rig.app.startDemo()
        val history = assertNotNull(rig.app.home).nodes.history
        history.activate()
        rig.run(4 * 60_000.0 + 10_000, step = 1_000.0)
        assertTrue((sample(history)?.watts ?: 0.0) > 100)
    }
}

class HistoryWireTests {
    /**
     * Over the whole stack (a socket, Noise, frames, session) to the simulated
     * box: tiles arrive, and a second ask with the closed tiles in `have`
     * gets only the one still filling.
     */
    @Test
    fun closedTilesCrossTheWireOnce() = runTest {
        val rig = Rig(this)
        rig.run(500.0)
        assertEquals(SessionPhase.STREAMING, rig.session.state.phase)
        val now = rig.scheduler.nowMs
        val first = ArrayList<HistChunk>()
        val ask = HistQuery(series = HistoryModel.SERIES, res = Resolution.FIVE_MINUTES, fromMs = now - HistoryModel.SPAN_MS, toMs = now, maxPoints = HistoryModel.MAX_POINTS)
        val task = backgroundScope.async { rig.session.history(ask) { first.add(it) } }
        rig.run(500.0)
        val end: HistEnd = task.await()
        assertEquals(Resolution.FIVE_MINUTES, end.resActual)
        assertEquals(HistoryGeometry.plan(Resolution.FIVE_MINUTES, fromMs = ask.fromMs, toMs = now, maxPoints = HistoryModel.MAX_POINTS).tiles.size, first.size)
        assertEquals(1, first.count { it.partial })
        for (chunk in first) {
            assertEquals(HistoryGeometry.etag(chunk.data), chunk.etag)
            assertEquals(HistoryModel.SERIES, chunk.series)
            assertEquals(HistoryModel.SERIES.size * 144 * 4, chunk.data.size)
        }

        val second = ArrayList<HistChunk>()
        val again = HistQuery(
            series = ask.series, res = Resolution.FIVE_MINUTES, fromMs = ask.fromMs, toMs = now,
            have = first.filter { !it.partial }.map { HeldTile(it.tileId, it.etag) }, maxPoints = ask.maxPoints,
        )
        val task2 = backgroundScope.async { rig.session.history(again) { second.add(it) } }
        rig.run(500.0)
        task2.await()
        assertEquals(first.filter { it.partial }.map { it.tileId }, second.map { it.tileId })
    }

    @Test
    fun aModelAssemblesTwoDaysAndToday() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val history = HistoryModel(home.site, backgroundScope, zone = CarTextTests.stockholm)
        history.activate()
        rig.run(3_000.0)
        assertTrue(history.loaded)
        val frame = assertNotNull(history.frame)
        // Two days at five minutes, ending now.
        assertTrue(abs(frame.points * frame.stepMs - HistoryModel.SPAN_MS) <= frame.stepMs * 2)
        assertTrue(frame.startMs + frame.points * frame.stepMs >= rig.scheduler.nowMs - frame.stepMs)
        // Noon in October: the sun has been up for five hours.
        val solar = assertNotNull(history.today(EnergyNode.SOLAR))
        assertTrue(solar.inWh > 500)
        assertEquals(0.0, solar.outWh)
        val home48 = history.samples(EnergyNode.HOME, fromMs = rig.scheduler.nowMs - HistoryModel.SPAN_MS)
        assertTrue(home48.all { (it.watts ?: 0.0) >= 0 })
        assertTrue(home48.count { it.watts != null } > 500)
        // The midnight is the household's.
        assertEquals(0, Instant.ofEpochMilli(history.midnightMs.toLong()).atZone(CarTextTests.stockholm).hour)
    }
}
