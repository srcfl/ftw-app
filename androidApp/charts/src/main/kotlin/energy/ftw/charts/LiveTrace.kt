package energy.ftw.charts

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import energy.ftw.charts.TraceInk.band
import energy.ftw.charts.TraceInk.body
import energy.ftw.charts.TraceInk.dotted
import energy.ftw.charts.TraceInk.line
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.ChartPath
import energy.ftw.shared.charts.ChartReach
import energy.ftw.shared.charts.LiveSample
import energy.ftw.shared.charts.LiveSeries
import energy.ftw.shared.charts.ScrubStep
import kotlinx.coroutines.delay
import kotlin.math.max

/**
 * How a node's live trace is coloured: one hue each side of zero, and the
 * words for each direction when the scale holds both.
 */
@Immutable
public data class TraceLook(
    val up: Color,
    val down: Color,
    /** "↑ STORING", drawn only when the scale has both signs. */
    val upWord: String? = null,
    val downWord: String? = null,
)

/**
 * One built trace, ready to draw: the geometry for the newest reading,
 * the one before it for the slide, and the paths made once from it. A
 * view only moves and strokes them. Times are on the monotonic clock
 * ([ScrubStep.monotonicMs], the frame clock's base).
 */
@Immutable
public class TraceFrame(
    public val series: LiveSeries,
    public val previous: LiveSeries?,
    /** When this reading came: the slide runs for 0.25 s from here. */
    public val arrivedAtMs: Double,
) {
    public data class Paths(
        val line: ChartPath,
        val lineUnseen: ChartPath,
        val body: ChartPath,
        val bodyUnseen: ChartPath,
        val band: ChartPath,
        /** The runs before the last, for the slide, which redraws only the last. */
        val beforeLine: ChartPath,
        val beforeLineUnseen: ChartPath,
        val beforeBody: ChartPath,
        val beforeBodyUnseen: ChartPath,
        /** Dotted baselines across the silences. */
        val gaps: ChartPath,
        /** A source at rest: the dotted baseline under its readings. */
        val rest: ChartPath,
    )

    public val paths: Paths

    /** Every reading, oldest first, and their times for a binary search. */
    public val readings: List<LiveSample> = series.readings
    public val times: List<Double> = readings.map { it.t }

    /**
     * Readings that give a light impact under a finger: the window's high
     * and low, and the edges of each silence.
     */
    public val landmarks: Set<Int>

    init {
        val before = if (previous != null) series.pathsBeforeLast() else null
        val base = series.map.baseline
        val gaps = ChartPath.build {
            for (gap in series.gaps) {
                add(ChartPath.Element.Move(CGPoint(series.x(gap.fromMs), base)))
                add(ChartPath.Element.Line(CGPoint(series.x(gap.toMs), base)))
            }
        }
        val rest = ChartPath.build {
            if (series.atRest) {
                for (run in series.runs) {
                    val first = run.firstOrNull() ?: continue
                    val last = run.last()
                    add(ChartPath.Element.Move(CGPoint(series.x(first.t), base)))
                    add(ChartPath.Element.Line(CGPoint(series.x(last.t), base)))
                }
            }
        }
        val empty = ChartPath()
        paths = Paths(
            line = series.line, lineUnseen = series.lineUnseen, body = series.body, bodyUnseen = series.bodyUnseen, band = series.band,
            beforeLine = before?.line ?: empty, beforeLineUnseen = before?.lineUnseen ?: empty,
            beforeBody = before?.body ?: empty, beforeBodyUnseen = before?.bodyUnseen ?: empty,
            gaps = gaps, rest = rest,
        )
        val marks = HashSet<Int>()
        readings.indices.maxByOrNull { readings[it].v }?.let { marks.add(it) }
        readings.indices.minByOrNull { readings[it].v }?.let { marks.add(it) }
        var i = 0
        for (run in series.runs) {
            if (run.isEmpty()) continue
            marks.add(i)
            marks.add(i + run.size - 1)
            i += run.size
        }
        landmarks = marks
    }

    override fun equals(other: Any?): Boolean = other is TraceFrame && arrivedAtMs == other.arrivedAtMs && series == other.series

    override fun hashCode(): Int = 31 * arrivedAtMs.hashCode() + series.nowMs.hashCode()

    public companion object {
        /**
         * The frame after [old]. Its slide starts where [old] draws its head
         * now, so a reading that lands while the last one still slides
         * carries on from there rather than jumping to where that slide was
         * headed.
         */
        public fun after(old: TraceFrame?, series: LiveSeries, arrivedAtMs: Double): TraceFrame {
            var from = old?.series
            val before = old?.previous
            if (old != null && before != null) {
                val progress = TraceInk.ease((arrivedAtMs - old.arrivedAtMs) / 1_000, TraceInk.SLIDE)
                if (progress < 1) from = old.series.midSlide(before, progress)
            }
            return TraceFrame(series, from, arrivedAtMs)
        }
    }
}

/** Where a held window springs back from, and when the finger lifted (monotonic ms). */
@Immutable
public data class CatchUp(val fromMs: Double, val atMs: Double)

/**
 * The node view's hero chart: the last five minutes, one smooth line with
 * its band and body, the head on the raw last reading. It scrolls with
 * the clock by translation alone, at 15 fps at rest; a new reading slides
 * in over 0.25 s at the display's rate, and every value drawn on the way
 * lies between two readings the box sent. It glows only while live, and
 * only in dark mode. What this phone did not see live is drawn in ink. No
 * dot ever travels along the line.
 *
 * A source at rest (`LiveSeries.atRest`) draws no line: zero sits
 * mid-plot as a dotted baseline under its readings, in place of the solid
 * zero, as Now draws a node at rest, with the head on the last reading.
 *
 * While a finger is down the window holds still ([frozenAtMs], wall
 * clock); on lift it catches up with the spring ([catchUp]). The frame
 * clock writes one state that only the draw phase reads, so a frame
 * redraws this surface and recomposes nothing. [reduceMotion] ("Remove
 * animations"), [lowPower] (Battery Saver: 10 fps) and [onScreen] come
 * from the caller, as the ring takes them.
 */
@Composable
public fun LiveTraceSurface(
    frame: TraceFrame,
    look: TraceLook,
    live: Boolean,
    chartFrame: ChartFrame,
    modifier: Modifier = Modifier,
    frozenAtMs: Double? = null,
    catchUp: CatchUp? = null,
    axisSize: Double = 10.0,
    /** Hold still at the last reading: a trace that is not live has nothing to scroll toward. */
    paused: Boolean = false,
    reduceMotion: Boolean = false,
    lowPower: Boolean = false,
    onScreen: Boolean = true,
) {
    val chart = rememberChartContext()
    val tick = remember { mutableLongStateOf(0L) }
    val still = TraceClock.still(reduceMotion = reduceMotion, frozen = frozenAtMs != null, onScreen = onScreen, paused = paused)
    val moved = max(frame.arrivedAtMs, catchUp?.atMs ?: 0.0)
    LaunchedEffect(still, lowPower, moved) {
        if (still) {
            tick.longValue = System.nanoTime()
            return@LaunchedEffect
        }
        while (true) {
            val now = withFrameNanos { it }
            tick.longValue = now
            val every = TraceClock.everyMs(sinceMoveMs = now / 1e6 - moved, lowPower = lowPower)
            if (every > 0) delay(every - TraceClock.FRAME_MS)
        }
    }
    val strokes = remember(look, live, chart) { TraceInk.strokes(look, isLive = live, dark = chart.dark, ink = chart.palette.ink2) }
    val unseen = remember(chart) { TraceInk.strokes(TraceLook(chart.palette.ink2, chart.palette.ink2), isLive = false, dark = chart.dark, ink = chart.palette.ink2) }
    // Its own layer: a frame redraws the trace and nothing beside it.
    Spacer(
        modifier.graphicsLayer().drawBehind {
            val nanos = tick.longValue
            val monoMs = if (still && frozenAtMs == null) frame.arrivedAtMs else nanos / 1e6
            val wallMs = if (still && frozenAtMs == null) frame.series.nowMs else System.currentTimeMillis().toDouble()
            drawTrace(chart, frame, look, live, chartFrame, frozenAtMs, catchUp, axisSize, strokes, unseen, wallMs, monoMs, slides = !lowPower && !reduceMotion)
        },
    )
}

/**
 * When the live trace draws. Whether the reading is live does not enter:
 * a trace that is not live still scrolls with the clock (its line in
 * ink); only [paused] holds it at its last reading.
 */
public object TraceClock {
    /** A reading slides, or the window catches up, for this long at the display's rate. */
    public const val SETTLE_MS: Double = 300.0

    /** One frame of a 60 Hz display, the least a wait between two frames takes off. */
    public const val FRAME_MS: Long = 16L

    /** Whether the trace holds still and draws once. */
    public fun still(reduceMotion: Boolean, frozen: Boolean, onScreen: Boolean, paused: Boolean): Boolean =
        reduceMotion || frozen || !onScreen || paused

    /**
     * The least time between two frames: 0 (the display's rate) while a
     * reading slides, then 66 ms (15 fps) for the scroll alone, and 100 ms
     * (10 fps) under Battery Saver.
     */
    public fun everyMs(sinceMoveMs: Double, lowPower: Boolean): Long = when {
        lowPower -> 100L
        sinceMoveMs < SETTLE_MS -> 0L
        else -> 66L
    }
}

/** The reused paths one frame of the trace draws into, by what they hold. */
private object Slot {
    const val LINE = 0
    const val LINE_UNSEEN = 1
    const val BODY = 2
    const val BODY_UNSEEN = 3
    const val LAST_RUN = 4
    const val SCALED_LINE = 5
    const val SCALED_LINE_UNSEEN = 6
    const val SCALED_BODY = 7
}

private fun DrawScope.drawTrace(
    chart: ChartContext,
    frame: TraceFrame,
    look: TraceLook,
    live: Boolean,
    chartFrame: ChartFrame,
    frozenAtMs: Double?,
    catchUp: CatchUp?,
    axisSize: Double,
    strokes: TraceStrokes,
    unseen: TraceStrokes,
    wallMs: Double,
    monoMs: Double,
    slides: Boolean,
) {
    val series = frame.series
    val size = chart.size(this)
    val plot = chartFrame.plot(size)
    val glows = TraceInk.glows(live, chart.dark)

    // The window's moment: held under a finger, springing back on lift.
    var viewMs = frozenAtMs ?: wallMs
    if (frozenAtMs == null && catchUp != null) {
        val k = TraceInk.ease((monoMs - catchUp.atMs) / 1_000, TraceInk.SPRING)
        viewMs = catchUp.fromMs + (viewMs - catchUp.fromMs) * k
    }
    val shift = series.shift(viewMs)
    val map = series.map
    val base = map.baseline

    // A new scale moves as one spring, never jumps: y on the new scale
    // back to watts, then onto the scale on its way.
    var scale = Rescale.identity
    var shown = series.domain
    val previous = frame.previous
    if (previous != null && previous.domain != series.domain) {
        val k = TraceInk.ease((monoMs - frame.arrivedAtMs) / 1_000, TraceInk.SPRING)
        shown = TraceInk.between(previous.domain, series.domain, k)
        scale = TraceInk.rescale(series.domain, shown, series.size.height)
    }
    val baseline = scale.y(base)

    // Axes first, still: zero, the magnitudes in the gutter, and the
    // direction words when both signs show and no reading runs under them.
    // Only the left of the window can run under a word.
    val reach = ArrayList<ChartReach>()
    for (r in frame.readings) {
        val x = series.x(r.t) - shift
        if (x > 120) break
        reach.add(ChartReach(x = x, low = r.v, high = r.v))
    }
    ChartAxes.draw(this, chart, plot, series.domain, axisSize, look, shown, reach, zero = !series.atRest, rungs = chartFrame.trailing > 0)

    val d = chart.density
    clipRect(chart.f(plot.minX), chart.f(plot.minY - 12), chart.f(plot.maxX), chart.f(plot.maxY + 12)) {
        translate(chart.f(plot.minX - shift), chart.f(plot.minY)) {
            // The paths for this frame: as built, or the last run on its way.
            val p = frame.paths
            var line = chart.path(p.line)
            var lineUnseen = chart.path(p.lineUnseen)
            var body = chart.path(p.body)
            var bodyUnseen = chart.path(p.bodyUnseen)
            var head = series.head
            if (slides && previous != null) {
                val progress = TraceInk.ease((monoMs - frame.arrivedAtMs) / 1_000, TraceInk.SLIDE)
                val curve = series.sliding(previous, progress)
                if (curve != null) {
                    val last = series.paths(curve)
                    line = chart.scratch(Slot.LINE).apply { addPath(chart.path(p.beforeLine)); addPath(last.line.toPath(d, chart.scratch(Slot.LAST_RUN))) }
                    lineUnseen = chart.scratch(Slot.LINE_UNSEEN).apply { addPath(chart.path(p.beforeLineUnseen)); addPath(last.lineUnseen.toPath(d, chart.scratch(Slot.LAST_RUN))) }
                    body = chart.scratch(Slot.BODY).apply { addPath(chart.path(p.beforeBody)); addPath(last.body.toPath(d, chart.scratch(Slot.LAST_RUN))) }
                    bodyUnseen = chart.scratch(Slot.BODY_UNSEEN).apply { addPath(chart.path(p.beforeBodyUnseen)); addPath(last.bodyUnseen.toPath(d, chart.scratch(Slot.LAST_RUN))) }
                    curve.lastOrNull()?.let { head = CGPoint(series.x(it.t), map.y(it.v)) }
                }
            }
            var band = chart.path(p.band)
            var gaps = chart.path(p.gaps)
            var rest = chart.path(p.rest)
            if (!scale.isIdentity) {
                // Each scaled copy goes into a slot whose source has been
                // copied already: the slide's four (0-3) are read before
                // they are written again.
                line = scale.apply(line, d, chart.scratch(Slot.SCALED_LINE), chart.matrix)
                lineUnseen = scale.apply(lineUnseen, d, chart.scratch(Slot.SCALED_LINE_UNSEEN), chart.matrix)
                body = scale.apply(body, d, chart.scratch(Slot.SCALED_BODY), chart.matrix)
                bodyUnseen = scale.apply(bodyUnseen, d, chart.scratch(Slot.LINE), chart.matrix)
                band = scale.apply(band, d, chart.scratch(Slot.LINE_UNSEEN), chart.matrix)
                gaps = scale.apply(gaps, d, chart.scratch(Slot.BODY), chart.matrix)
                rest = scale.apply(rest, d, chart.scratch(Slot.BODY_UNSEEN), chart.matrix)
                head = head?.let { CGPoint(it.x, scale.y(it.y)) }
            }
            val y0 = chart.f(baseline)
            val height = chart.f(series.size.height)

            // At rest: the dotted baseline under the readings, the head on
            // the last, and nothing else.
            if (series.atRest) {
                dotted(chart, rest)
                dotted(chart, gaps)
                head?.let { head(chart, it, baseline, look, live, glows) }
                return@translate
            }

            // The band, under everything: how far the raw readings swung.
            // Then the body; what this phone did not see live in ink.
            band(chart, band, look, y0)
            body(chart, body, look, y0, height)
            body(chart, bodyUnseen, look, y0, height, ink = true)

            // A silence the line does not join: a dotted baseline across it.
            dotted(chart, gaps)

            // What this phone did not see live: ink, no glow.
            line(chart, lineUnseen, unseen, y0)

            // The line, each side of zero in its colour; glowing only while
            // live, and in ink once the reading is not.
            line(chart, line, strokes, y0)

            head?.let { head(chart, it, baseline, look, live, glows) }
        }
    }
}

/** The head: quiet, on the raw last reading, a small halo only while live in the dark. */
private fun DrawScope.head(chart: ChartContext, head: CGPoint, baseline: Double, look: TraceLook, live: Boolean, glows: Boolean) {
    val color = if (head.y <= baseline) look.up else look.down
    val at = chart.at(head.x, head.y)
    if (glows) drawCircle(color.copy(alpha = color.alpha * 0.3f), radius = chart.f(4.5), center = at)
    drawCircle(if (live) chart.palette.ink else chart.palette.ink2, radius = chart.f(1.75), center = at)
}
