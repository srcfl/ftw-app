package energy.ftw.charts

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import energy.ftw.charts.TraceInk.band
import energy.ftw.charts.TraceInk.body
import energy.ftw.charts.TraceInk.line
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.HistoryPicture
import energy.ftw.shared.charts.LiveSeries
import energy.ftw.shared.charts.ScaleSpring
import energy.ftw.shared.charts.YDomain
import energy.ftw.shared.charts.YMap

/**
 * The same history material and scale, with source observations at the
 * right edge. Stored means never glow. Only a fresh observed head can.
 * Light means live: readings this phone saw live take the node's colour,
 * readings kept from before this launch are ink, and a node that is not
 * live now is ink throughout.
 */
@Immutable
public data class TimelineDrawing(
    val history: HistoryPicture,
    val traces: Map<String, LiveSeries>,
    val looks: Map<String, TraceLook>,
    val frame: ChartFrame,
    val liveKeys: Set<String>,
    /** The clock, for the head's freshness; the picture's now steps by a point of the plot. */
    val nowMs: Double? = null,
    /** The scale on screen while it moves to the picture's ([ScaleMotion]). */
    val shown: YDomain? = null,
    val axis: Double = 10.0,
    val words: ChartLabels = ChartLabels(),
) : ChartDrawing {
    // The observed runs and the history under the traces, made once per
    // value rather than in every draw.
    private val runs: Map<String, List<ClosedFloatingPointRange<Double>>> by lazy { traces.mapValues { it.value.observedRanges } }
    private val under: HistoryDrawing by lazy {
        HistoryDrawing(history, looks, frame, words, axis, live = false, shownDomain = shown, observationRuns = runs, showsFetchingEstimate = false)
    }

    override fun DrawScope.draw(chart: ChartContext) {
        with(under) { draw(chart) }
        val plot = frame.plot(chart.size(this))
        val domain = shown ?: history.domain
        val map = YMap(domain, plot.height)
        val base = map.baseline
        val y0 = chart.f(base)
        val height = chart.f(plot.height)
        val d = chart.density
        val ink = TraceLook(chart.palette.ink2, chart.palette.ink2)
        val first = history.layers.firstOrNull()?.key
        clipRect(chart.f(plot.minX), chart.f(plot.minY - 12), chart.f(plot.maxX), chart.f(plot.maxY + 12)) {
            translate(chart.f(plot.minX), chart.f(plot.minY)) {
                for (layer in history.layers.asReversed()) {
                    val trace = traces[layer.key] ?: continue
                    val live = layer.key in liveKeys
                    val look = if (live) looks[layer.key] ?: TraceLook(chart.palette.ink, chart.palette.ink) else ink
                    val transform = TraceInk.rescale(trace.domain, domain, plot.height)
                    val own = layer.key == first
                    val width = if (own) TraceInk.LINE else TraceInk.OTHER_LINE
                    if (own) {
                        body(chart, transform.apply(chart.path(trace.body), d, chart.scratch(0), chart.matrix), look, y0, height, ink = !live)
                        body(chart, transform.apply(chart.path(trace.bodyUnseen), d, chart.scratch(0), chart.matrix), look, y0, height, ink = true)
                    }
                    // The band spans the whole run; it takes colour only when
                    // every reading in it was seen live.
                    val bandLook = if (trace.runs.all { run -> run.all { it.seen } }) look else ink
                    band(chart, transform.apply(chart.path(trace.band), d, chart.scratch(0), chart.matrix), bandLook, y0)
                    val (seen, unseen) = strokes(layer.key, look, live, width, chart)
                    line(chart, transform.apply(chart.path(trace.line), d, chart.scratch(0), chart.matrix), seen, y0)
                    line(chart, transform.apply(chart.path(trace.lineUnseen), d, chart.scratch(0), chart.matrix), unseen, y0)
                    val head = if (own && live) Companion.head(trace, nowMs ?: history.nowMs, map) else null
                    if (head != null) {
                        val at = chart.at(head.x, head.y)
                        val color = if ((trace.last?.v ?: 0.0) >= 0) look.up else look.down
                        if (TraceInk.glows(live = true, dark = chart.dark)) drawCircle(color.copy(alpha = color.alpha * 0.25f), radius = chart.f(5.0), center = at)
                        drawCircle(color, radius = chart.f(2.5), center = at)
                    }
                }
            }
        }
    }

    // Each trace's two strokes (what this phone saw, in its look; the rest
    // in ink), made once per trace and darkness, not in every draw.
    private var strokesDark: Boolean? = null
    private val strokesMade = HashMap<String, Pair<TraceStrokes, TraceStrokes>>()

    private fun strokes(key: String, look: TraceLook, live: Boolean, width: Double, chart: ChartContext): Pair<TraceStrokes, TraceStrokes> {
        if (strokesDark != chart.dark) {
            strokesMade.clear()
            strokesDark = chart.dark
        }
        return strokesMade.getOrPut(if (live) "$key+live" else key) {
            val ink = TraceLook(chart.palette.ink2, chart.palette.ink2)
            TraceInk.strokes(look, isLive = false, dark = chart.dark, ink = ink.up, width = width, keepsColour = true) to
                TraceInk.strokes(ink, isLive = false, dark = chart.dark, ink = ink.up, width = width, keepsColour = true)
        }
    }

    public companion object {
        /**
         * Where a live trace's head sits on the timeline: on its last reading,
         * when this phone saw it and it is fresh by the source's own gap. Null
         * otherwise, and for a point that is not a number (a plot with no width).
         */
        public fun head(trace: LiveSeries, nowMs: Double?, map: YMap): CGPoint? {
            val last = trace.last ?: return null
            if (!last.seen || nowMs == null || nowMs - last.t > trace.gapMs) return null
            val point = CGPoint(trace.x(last.t), map.y(last.v))
            return point.takeIf { it.x.isFinite() && it.y.isFinite() }
        }
    }
}

/**
 * The timeline's scale on its way to a new one ([ScaleSpring], settling in
 * about [TraceInk.SPRING]). Not observed: the timeline steps it while it
 * moves and nothing else reads it, so a step redraws no other view.
 */
public class ScaleMotion {
    private var spring = ScaleSpring(settle = TraceInk.SPRING)

    public val resting: Boolean get() = spring.resting

    /** A new scale at [t] seconds. True when the scale will move to it. */
    public fun target(domain: YDomain, t: Double, still: Boolean): Boolean {
        val next = spring.target(domain, t, still)
        spring = next.spring
        return next.moves
    }

    /** The scale on screen at [t] seconds; null before the first. */
    public fun shown(t: Double): YDomain? {
        val next = spring.shown(t)
        spring = next.spring
        return next.domain
    }
}
