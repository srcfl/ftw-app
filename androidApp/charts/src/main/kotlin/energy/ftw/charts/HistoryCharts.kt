package energy.ftw.charts

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import energy.ftw.charts.TraceInk.band
import energy.ftw.charts.TraceInk.body
import energy.ftw.charts.TraceInk.dotted
import energy.ftw.charts.TraceInk.line
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.charts.AheadPicture
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartGutter
import energy.ftw.shared.charts.ChartPath
import energy.ftw.shared.charts.ChartPaths
import energy.ftw.shared.charts.ChartReach
import energy.ftw.shared.charts.CornerWords
import energy.ftw.shared.charts.HistoryPicture
import energy.ftw.shared.charts.SlotGrid
import energy.ftw.shared.charts.YDomain
import energy.ftw.shared.charts.YMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The fixed words a history or ahead chart draws, worded by the app. */
@Immutable
public data class ChartLabels(
    /** "FETCHING…", over a hole on its way. */
    val fetching: String = "FETCHING…",
    /** "AS OF 15:30", where the newest data ends when it is old. */
    val asOf: String? = null,
    /** "NOW", under the now rule. */
    val now: String = "NOW",
)

/**
 * Today or the last two days, on one surface, in the live trace's
 * material ([TraceInk]): per series its band of the five-minute means,
 * the chart's own series' body, and the line through the exact slot
 * means. Glow means live, so only the slot still filling glows, and only
 * while the node is live. A hole on its way is a hatch with a dashed
 * estimate across it; a hole the box has no record for is a dotted
 * baseline. Axes are drawn here too, so they never reflow: zero as one
 * device pixel, the scale's ends in the right gutter, the direction words
 * when both signs show, the hours, and NOW.
 *
 * When a tile lands in the same window, each slot slides from its old
 * mean to its new one ([from], [slide]), as a new reading slides into the
 * live trace; a new scale and a series coming or going move as one spring
 * ([spring]). A new window draws at once, on the scale's spring.
 */
@Immutable
public data class HistoryDrawing(
    val picture: HistoryPicture,
    /** The colours per series key, each side of zero. */
    val looks: Map<String, TraceLook>,
    val frame: ChartFrame,
    val words: ChartLabels = ChartLabels(),
    val axis: Double = 10.0,
    /** Whether the node's reading is live now: the slot still filling glows. */
    val live: Boolean = false,
    val from: HistoryPicture? = null,
    val slide: Double = 1.0,
    val spring: Double = 1.0,
    /**
     * The scale on screen when the caller moves it itself, as the timeline
     * does between two scales; otherwise [from] and [spring].
     */
    val shownDomain: YDomain? = null,
    /**
     * Source runs can cover the stored means without changing them. A
     * lone point hides no history, and a silence hides no later mean.
     */
    val observationRuns: Map<String, List<ClosedFloatingPointRange<Double>>> = emptyMap(),
    val showsFetchingEstimate: Boolean = true,
) : ChartDrawing {
    override fun DrawScope.draw(chart: ChartContext) {
        val size = chart.size(this)
        val plot = frame.plot(size)
        val px = chart.px
        val ink = chart.palette
        val primary = picture.layers.firstOrNull()?.key

        val k = min(max(spring, 0.0), 1.0)
        val shown = shownDomain ?: from?.let { TraceInk.between(it.domain, picture.domain, k) } ?: picture.domain
        val toShown = TraceInk.rescale(picture.domain, shown, plot.height)
        val base = YMap(shown, plot.height).baseline
        val baseline = chart.f(base)
        val height = chart.f(plot.height)
        val width = chart.f(plot.width)

        ChartAxes.draw(this, chart, plot, picture.domain, axis, primary?.let { looks[it] }, shown, picture.reach(plot.width))

        val inkLook = TraceLook(ink.ink2, ink.ink2)
        clipRect(chart.f(plot.minX), chart.f(plot.minY - 12), chart.f(plot.maxX), chart.f(plot.maxY + 12)) {
            translate(chart.f(plot.minX), chart.f(plot.minY)) {
                // The slot still filling, the only part of the day that is live.
                var filling: Float? = null
                val now = picture.nowMs
                if (TraceInk.glows(live, chart.dark) && now != null) {
                    picture.grid.index(atMs = now)?.let { i ->
                        filling = chart.f(picture.grid.x(atMs = max(picture.grid.startMs(i), picture.grid.fromMs), width = plot.width))
                    }
                }

                // A series taken away, fading out on the moving scale.
                if (from != null && k < 1) {
                    for (gone in from.layers) {
                        if (picture.layers.any { it.key == gone.key }) continue
                        val look = looks[gone.key] ?: inkLook
                        val path = TraceInk.rescale(from.domain, shown, plot.height).apply(chart.path(gone.series.line), chart.density, chart.scratch(0), chart.matrix)
                        line(chart, path, TraceInk.strokes(look, isLive = false, dark = chart.dark, ink = ink.ink2, width = TraceInk.OTHER_LINE, opacity = 1 - k, keepsColour = true), baseline)
                    }
                }

                // The rest of the day: the plan's or the forecast's ghost, as
                // Ahead draws it, from now on.
                if (now != null) {
                    val x = chart.f(picture.grid.x(atMs = now, width = plot.width))
                    clipRect(x, -chart.f(40.0), width + chart.f(20.0), height + chart.f(40.0)) {
                        for (layer in picture.layers.asReversed()) {
                            val ghost = layer.ghost ?: continue
                            val look = looks[layer.key] ?: inkLook
                            val fade = if (from != null && from.layers.firstOrNull { it.key == layer.key }?.ghost == null && k < 1) k else 1.0
                            when (ghost.kind) {
                                AheadPicture.Kind.PLAN -> Ghost.bars(this, chart, ghost.values, ghost.grid, look, plot.width, YMap(shown, plot.height), fade)
                                AheadPicture.Kind.FORECAST -> Ghost.forecast(this, chart, toShown.apply(chart.path(ghost.line), chart.density, chart.scratch(1), chart.matrix), look, fade)
                            }
                        }
                    }
                }

                // The others first, the chart's own series last, on top.
                for (layer in picture.layers.asReversed()) {
                    val look = looks[layer.key] ?: TraceLook(ink.ink, ink.ink)
                    val series = layer.series
                    val own = layer.key == primary
                    val before = from?.layers?.firstOrNull { it.key == layer.key }?.series
                    val mixed = before?.let { series.blended(it, slide) }
                    val line = toShown.apply(if (mixed != null) mixed.line.toPath(chart.density, chart.scratch(2)) else chart.path(series.line), chart.density, chart.scratch(3), chart.matrix)
                    val body = toShown.apply(if (mixed != null) mixed.body.toPath(chart.density, chart.scratch(4)) else chart.path(series.body), chart.density, chart.scratch(5), chart.matrix)
                    val band = toShown.apply(if (mixed != null) mixed.band.toPath(chart.density, chart.scratch(6)) else chart.path(series.band), chart.density, chart.scratch(7), chart.matrix)
                    val fade = if (from != null && before == null && k < 1) k else 1.0

                    val runs = observationRuns[layer.key].orEmpty()
                    val visible = if (runs.isEmpty()) null else Path().apply {
                        for (span in visible(runs, series.grid, plot.width)) addRect(chart.rect(span.start, -40.0, span.endInclusive - span.start, plot.height + 80))
                    }
                    chart.faded(this, fade) {
                        clipOptional(visible) {
                            band(chart, band, look, baseline)
                            if (own) body(chart, body, look, baseline, height)
                            // Holes: a hatch on its way with a dashed estimate,
                            // a dotted baseline where the box has no record.
                            if (own) {
                                for (r in series.fetching) {
                                    val x0 = series.grid.x(atMs = series.grid.startMs(r.first), width = plot.width)
                                    val end = min(series.grid.endMs(r.last), picture.nowMs ?: series.grid.toMs)
                                    val x1 = series.grid.x(atMs = end, width = plot.width)
                                    if (!(x1 > x0)) continue
                                    val rect = CGRect(x0, 0.0, max(px, x1 - x0), plot.height)
                                    clipRect(chart.f(rect.minX), chart.f(rect.minY), chart.f(rect.maxX), chart.f(rect.maxY)) {
                                        drawRect(ink.ink.copy(alpha = 0.04f), topLeft = chart.at(rect.minX, rect.minY), size = chart.size(rect))
                                        drawPath(hatch(rect).toPath(chart.density, chart.scratch(0)), ink.ink.copy(alpha = 0.10f), style = chart.hair)
                                    }
                                    // Named only where it shows: the live readings
                                    // drawn over the interval still filling leave
                                    // no gap to name.
                                    val text = chart.label(words.fetching, axis)
                                    val w = chart.width(text)
                                    if (uncovered(x0..x1, observationRuns[layer.key].orEmpty(), series.grid, plot.width) < w + 8) continue
                                    val x = min(max(0.0, rect.midX - w / 2), max(0.0, plot.width - w))
                                    chart.draw(this, text, x, 4.0, LabelAnchor.TOP_LEADING)
                                }
                                if (series.missing.isNotEmpty()) {
                                    val dottedPath = ChartPath.build {
                                        for (r in series.missing) {
                                            add(ChartPath.Element.Move(CGPoint(series.grid.x(atMs = series.grid.startMs(r.first), width = plot.width), base)))
                                            add(ChartPath.Element.Line(CGPoint(series.grid.x(atMs = series.grid.endMs(r.last), width = plot.width), base)))
                                        }
                                    }
                                    dotted(chart, dottedPath.toPath(chart.density, chart.scratch(0)))
                                }
                            }
                            if (showsFetchingEstimate && !series.estimate.isEmpty) {
                                val estimate = toShown.apply(chart.path(series.estimate), chart.density, chart.scratch(0), chart.matrix)
                                drawPath(estimate, look.up.copy(alpha = look.up.alpha * 0.6f), style = chart.estimate)
                            }
                            line(chart, line, strokes(layer.key, look, own, own && filling != null, chart), baseline, glowFromX = if (own) filling else null)
                        }
                    }
                }
            }
        }

        // Now, and where old data ends.
        val now = picture.nowMs
        if (now != null && now > picture.grid.fromMs && now < picture.grid.toMs) {
            val x = plot.minX + (picture.grid.x(atMs = now, width = plot.width) / px).roundedHalfUp() * px + px / 2
            drawLine(ink.ink.copy(alpha = 0.5f), chart.at(x, plot.minY), chart.at(x, plot.maxY), strokeWidth = 1f)
        }
        val asOf = picture.asOfMs
        val asOfText = words.asOf
        if (asOf != null && asOfText != null) {
            val x = plot.minX + picture.grid.x(atMs = asOf, width = plot.width)
            val label = chart.label(asOfText, axis)
            val w = chart.width(label)
            chart.draw(this, label, min(max(plot.minX, x - w / 2), plot.maxX - w), plot.minY + 2, LabelAnchor.TOP_LEADING)
        }
        ChartAxes.time(this, chart, plot, size, picture.grid, picture.ticks.map { it.ms to it.label }, picture.nowMs, words.now, axis)
    }

    // Each series' strokes, made once per look and darkness rather than
    // in every draw.
    private var strokesDark: Boolean? = null
    private val strokesMade = HashMap<String, TraceStrokes>()

    private fun strokes(key: String, look: TraceLook, own: Boolean, glowing: Boolean, chart: ChartContext): TraceStrokes {
        if (strokesDark != chart.dark) {
            strokesMade.clear()
            strokesDark = chart.dark
        }
        val name = if (glowing) "$key+glow" else key
        return strokesMade.getOrPut(name) {
            TraceInk.strokes(
                look, isLive = glowing, dark = chart.dark, ink = chart.palette.ink2,
                width = if (own) TraceInk.LINE else TraceInk.OTHER_LINE, opacity = if (own) 1.0 else 0.85, keepsColour = true,
            )
        }
    }

    public companion object {
        /**
         * The stretches of a plot [width] wide that no observed run covers:
         * the stored means show there, and only there. None on a plot with
         * no width.
         */
        public fun visible(runs: List<ClosedFloatingPointRange<Double>>, grid: SlotGrid, width: Double): List<ClosedFloatingPointRange<Double>> {
            if (!(width > 0)) return emptyList()
            val out = ArrayList<ClosedFloatingPointRange<Double>>()
            var cursor = 0.0
            for (run in runs) {
                val a = min(max(grid.x(atMs = run.start, width = width), 0.0), width)
                val b = min(max(grid.x(atMs = run.endInclusive, width = width), 0.0), width)
                if (a > cursor) out.add(cursor..a)
                cursor = max(cursor, b)
            }
            if (cursor < width) out.add(cursor..width)
            return out
        }

        /** How wide a stretch of the plot is once the observed runs are taken out of it. */
        public fun uncovered(span: ClosedFloatingPointRange<Double>, runs: List<ClosedFloatingPointRange<Double>>, grid: SlotGrid, width: Double): Double {
            var left = span.endInclusive - span.start
            for (run in runs) {
                val a = max(span.start, grid.x(atMs = run.start, width = width))
                val b = min(span.endInclusive, grid.x(atMs = run.endInclusive, width = width))
                if (b > a) left -= b - a
            }
            return max(0.0, left)
        }

        /** Diagonal hairlines 4 pt apart across a rect. */
        public fun hatch(rect: CGRect): ChartPath = ChartPath.build {
            var x = rect.minX - rect.height
            while (x < rect.maxX) {
                add(ChartPath.Element.Move(CGPoint(x, rect.maxY)))
                add(ChartPath.Element.Line(CGPoint(x + rect.height, rect.minY)))
                x += 4
            }
        }
    }
}

private inline fun DrawScope.clipOptional(path: Path?, block: DrawScope.() -> Unit) {
    if (path == null) block() else clipPath(path, block = block)
}

/** What the box plans or forecasts, drawn after now on the timeline. */
public object Ghost {
    /**
     * A plan's slots as ghost bars: a faint fill in each direction's
     * colour with a 1 px cap, equal neighbours merged, on a scope moved to
     * the plot.
     */
    public fun bars(scope: DrawScope, chart: ChartContext, values: List<Double?>, grid: SlotGrid, look: TraceLook, width: Double, map: YMap, fade: Double = 1.0) {
        val px = chart.px
        for (run in ChartPaths.runs(values, grid, width, map, scale = chart.density.toDouble(), maxRadius = 4.0)) {
            // A run the plot has no room for comes back with a negative width.
            if (!(run.rect.size.width > 0 && run.rect.size.height > 0)) continue
            val color = if (run.value >= 0) look.up else look.down
            val r = run.rect
            scope.drawPath(chart.bar(r, run.radius, up = run.value > 0), color.copy(alpha = color.alpha * (0.14 * fade).toFloat()))
            val y = if (run.value > 0) r.minY + px / 2 else r.maxY - px / 2
            scope.drawLine(color.copy(alpha = color.alpha * (0.7 * fade).toFloat()), chart.at(r.minX + run.radius, y), chart.at(r.maxX - run.radius, y), strokeWidth = 1f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }

    /** A forecast: an estimate, so a dashed line, at half strength. */
    public fun forecast(scope: DrawScope, chart: ChartContext, line: Path, look: TraceLook, fade: Double = 1.0) {
        scope.drawPath(line, look.up.copy(alpha = look.up.alpha * (0.5 * fade).toFloat()), style = chart.estimate)
    }
}

/** The axes every chart on the engine draws on its own surface. */
public object ChartAxes {
    /**
     * Zero as one device pixel with "0" in the right gutter; a dotted
     * gridline and a magnitude at each end of the scale and at up to two
     * round rungs between (`YDomain.rungs`), a rung too near zero or an end
     * for its label left out; the direction words, only when the scale
     * holds both signs and, given [reach], only in a corner no data runs
     * through ([CornerWords]). [zero] false leaves zero's line to the
     * chart: a source at rest draws it dotted. [rungs] false, for a chart
     * with no gutter (the watch), draws neither the rungs nor the "0": a
     * line there would have no figure.
     */
    public fun draw(
        scope: DrawScope,
        chart: ChartContext,
        plot: CGRect,
        domain: YDomain,
        axis: Double,
        look: TraceLook?,
        shown: YDomain? = null,
        reach: List<ChartReach>? = null,
        zero: Boolean = true,
        rungs: Boolean = true,
    ) {
        val px = chart.px
        val ink = chart.palette.ink
        // Labels name the scale the chart is going to; zero sits where the
        // scale on its way puts it.
        val map = YMap(domain, plot.height)
        val base = plot.minY + (YMap(shown ?: domain, plot.height).baseline / px).roundedHalfUp() * px + px / 2
        if (zero) {
            scope.drawLine(ink.copy(alpha = 0.35f), chart.at(plot.minX, base), chart.at(plot.maxX, base), strokeWidth = 1f)
        }
        if (rungs && domain.lower <= 0 && domain.upper >= 0) {
            chart.draw(scope, chart.label("0", axis), plot.maxX + 4, base, LabelAnchor.LEADING)
        }
        val ends = listOf(domain.upper, domain.lower).filter { it != 0.0 }
        // A label is about 1.2 of its size tall: a rung keeps a clear gap
        // to the labels at zero and at each end.
        val clear = axis * 2
        val marks = if (rungs) domain.rungs.filter { r -> (listOf(0.0) + ends).all { abs(map.y(r) - map.y(it)) >= clear } } else emptyList()
        val dots = chart.dotted.pathEffect
        for (v in ends + marks) {
            val y = plot.minY + map.y(v)
            scope.drawLine(ink.copy(alpha = 0.12f), chart.at(plot.minX, y), chart.at(plot.maxX, y), strokeWidth = 1f, pathEffect = dots)
            chart.draw(scope, chart.label(PowerFormat.scale(abs(v)), axis), plot.maxX + 4, y, LabelAnchor.LEADING)
        }
        if (domain.lower < 0 && domain.upper > 0 && look != null) {
            val on = YMap(shown ?: domain, plot.height)
            fun clear(word: String, top: Boolean): Boolean = reach?.let { CornerWords.clear(word, size = axis, top = top, data = it, map = on) } ?: true
            val inset = CornerWords.INSET
            look.upWord?.let { if (clear(it, top = true)) chart.draw(scope, chart.label(it, axis), plot.minX + inset, plot.minY + inset, LabelAnchor.TOP_LEADING) }
            look.downWord?.let { if (clear(it, top = false)) chart.draw(scope, chart.label(it, axis), plot.minX + inset, plot.maxY - inset, LabelAnchor.BOTTOM_LEADING) }
        }
    }

    /** The right gutter for a power scale's labels at [axis]. */
    public fun gutter(domain: YDomain?, axis: Double): Double = ChartGutter.trailing(domain?.let { ChartGutter.scaleLabels(it) } ?: listOf("0 W"), size = axis)

    /**
     * The hour labels on the bottom row, and NOW under the now rule; a
     * label that would collide with one already placed is left out.
     */
    public fun time(
        scope: DrawScope,
        chart: ChartContext,
        plot: CGRect,
        size: CGSize,
        grid: SlotGrid,
        ticks: List<Pair<Double, String>>,
        nowMs: Double?,
        nowWord: String,
        axis: Double,
    ) {
        val taken = ArrayList<ClosedFloatingPointRange<Double>>()
        if (nowMs != null && nowMs >= grid.fromMs && nowMs < grid.toMs) {
            val label = chart.label(nowWord, axis, FontWeight.SemiBold, chart.palette.ink2)
            val w = chart.width(label)
            val x = plot.minX + grid.x(atMs = nowMs, width = plot.width)
            val left = min(max(plot.minX, x - w / 2), plot.maxX - w)
            taken.add(left..(left + w))
            chart.draw(scope, label, left, size.height, LabelAnchor.BOTTOM_LEADING)
        }
        for ((ms, text) in ticks) {
            val label = chart.label(text, axis)
            val w = chart.width(label)
            // Centred on its hour, but kept inside the chart at either end.
            val x = min(max(plot.minX + grid.x(atMs = ms, width = plot.width), plot.minX + w / 2), size.width - w / 2)
            val span = (x - w / 2 - 4)..(x + w / 2 + 4)
            if (taken.any { it.start <= span.endInclusive && span.start <= it.endInclusive }) continue
            taken.add(span)
            chart.draw(scope, label, x, size.height, LabelAnchor.BOTTOM)
        }
    }
}
