package energy.ftw.charts

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.ChartGutter
import energy.ftw.shared.charts.ChartPaths
import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.YMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The price chart's shapes on one plot, from its [PriceChart], in pixels.
 * A price holds across its slot, so each slot is a bar: slot width less
 * 1 px, top corners rounded to 1.25 pt, square on zero, equal neighbours
 * merged into one pixel-snapped shape. Positions named here ([averageY],
 * [nowX], [bracketSpan], [pendingRect], [baseline]) are in points.
 */
public class PricePaths(chart: PriceChart, plot: CGRect, density: Float) {
    /** The bars by third of the window's range, the now slot apart. */
    public val cheap: Path = Path()
    public val middle: Path = Path()
    public val dear: Path = Path()
    public val now: Path = Path()

    /**
     * The bars where the plan acts, by what it does and by third, in a
     * fixed order (storing, giving, selling, the car) so a redraw never
     * shuffles them. Empty for a chart built without a plan.
     */
    public val planned: List<Pair<Planned, Path>>

    public data class Planned(val kind: PriceChart.Planned, val third: PriceChart.Third)

    /** Zero, one device pixel. */
    public val zero: Path = Path()

    /** The window's average, across the plot. */
    public val average: Path = Path()
    public val averageY: Double?

    /** The now rule, full height. */
    public val nowRule: Path = Path()
    public val nowX: Double?

    /** Stubs where tomorrow's prices are still to come, and their hatch. */
    public val pending: Path = Path()
    public val pendingHatch: Path = Path()
    public val pendingRect: CGRect?

    /** `└──┘` under the cheapest two hours. */
    public val bracket: Path = Path()
    public val bracketSpan: ClosedFloatingPointRange<Double>?
    public val baseline: Double

    init {
        val scale = max(density.toDouble(), 1.0)
        fun snap(v: Double): Double = (v * scale).roundedHalfUp() / scale
        fun p(v: Double): Float = (v * density).toFloat()
        val ox = snap(plot.minX)
        val oy = snap(plot.minY)
        val map = YMap(chart.domain, plot.height)
        val width = plot.width
        baseline = oy + snap(map.baseline)
        val px = 1 / scale

        fun bars(into: Path, keep: (Int) -> Boolean) {
            val values = chart.shown.indices.map { if (keep(it)) chart.shown[it] else null }
            for (run in ChartPaths.runs(values, chart.grid, width, map, scale = scale, maxRadius = 1.25)) {
                val r = run.rect
                val c = CornerRadius(p(run.radius))
                val up = run.value > 0
                into.addRoundRect(
                    RoundRect(
                        left = p(ox + r.minX), top = p(oy + r.minY), right = p(ox + r.maxX), bottom = p(oy + r.maxY),
                        topLeftCornerRadius = if (up) c else CornerRadius.Zero, topRightCornerRadius = if (up) c else CornerRadius.Zero,
                        bottomRightCornerRadius = if (up) CornerRadius.Zero else c, bottomLeftCornerRadius = if (up) CornerRadius.Zero else c,
                    ),
                )
            }
        }
        val nowIndex = chart.nowIndex
        fun plain(i: Int): Boolean = i != nowIndex && chart.planned[i] == null
        bars(cheap) { plain(it) && chart.thirds[it] == PriceChart.Third.CHEAP }
        bars(middle) { plain(it) && chart.thirds[it] == PriceChart.Third.MIDDLE }
        bars(dear) { plain(it) && chart.thirds[it] == PriceChart.Third.DEAR }
        bars(now) { it == nowIndex }
        val keys = HashSet<Planned>()
        for (i in chart.planned.indices) {
            if (i == nowIndex) continue
            val kind = chart.planned[i] ?: continue
            val third = chart.thirds[i] ?: continue
            keys.add(Planned(kind, third))
        }
        planned = keys.sortedWith(compareBy({ it.kind.ordinal }, { it.third.ordinal })).map { key ->
            key to Path().also { path -> bars(path) { it != nowIndex && chart.planned[it] == key.kind && chart.thirds[it] == key.third } }
        }

        zero.moveTo(p(ox), p(baseline + px / 2))
        zero.lineTo(p(ox + width), p(baseline + px / 2))

        val mean = chart.meanShown
        averageY = if (mean != null) {
            val y = oy + snap(map.y(mean)) + px / 2
            average.moveTo(p(ox), p(y))
            average.lineTo(p(ox + width), p(y))
            y
        } else {
            null
        }

        nowX = if (nowIndex != null) {
            val x = ox + snap(chart.grid.x(atMs = chart.nowMs, width = width)) + px / 2
            nowRule.moveTo(p(x), p(oy))
            nowRule.lineTo(p(x), p(oy + plot.height))
            x
        } else {
            null
        }

        val pend = chart.pending
        pendingRect = if (pend != null) {
            val x0 = ox + snap(chart.grid.x(atMs = chart.grid.startMs(pend.first), width = width))
            val x1 = ox + snap(chart.grid.x(atMs = chart.grid.endMs(pend.last), width = width))
            val rect = CGRect(x0, baseline - STUB, max(0.0, x1 - x0), STUB)
            pending.addRect(androidx.compose.ui.geometry.Rect(p(rect.minX), p(rect.minY), p(rect.maxX), p(rect.maxY)))
            var x = x0 - STUB
            while (x < x1) {
                pendingHatch.moveTo(p(x), p(rect.maxY))
                pendingHatch.lineTo(p(x + STUB), p(rect.minY))
                x += 3
            }
            rect
        } else {
            null
        }

        val c = chart.cheapest
        bracketSpan = if (c != null) {
            val x0 = ox + snap(chart.grid.x(atMs = chart.grid.startMs(c.first), width = width)) + px / 2
            val x1 = max(x0, ox + snap(chart.grid.x(atMs = chart.grid.endMs(c.last), width = width)) - px * 1.5)
            val y = oy + plot.height + 6
            bracket.moveTo(p(x0), p(y - 3))
            bracket.lineTo(p(x0), p(y))
            bracket.lineTo(p(x1), p(y))
            bracket.lineTo(p(x1), p(y - 3))
            x0..x1
        } else {
            null
        }
    }

    public companion object {
        public const val STUB: Double = 6.0
    }
}

/**
 * The app's price chart, drawn on one surface: dashed grid lines at three
 * to five round prices with their figures in the right gutter, a faint
 * rule at each midnight, bars in ink by thirds, or in the colour of what
 * the plan does then, stronger the dearer, as Now's strip draws them, the
 * window's dearest and cheapest slot marked with their figures, the now
 * slot in full ink with its rule, the average as a dotted rule with its
 * figure in the gutter, the cheapest two hours bracketed and named,
 * tomorrow's slots as hatched stubs, and the hours under it every three. A
 * price can be read off it without a finger (xorath, 11 Nov 2026).
 */
@Immutable
public data class PriceBarsDrawing(
    val chart: PriceChart,
    val frame: ChartFrame,
    /** The axis labels' mono size and the bracket line's, scaled with the text. */
    val axis: Double = 10.0,
    val kicker: Double = 10.5,
) : ChartDrawing {
    override fun DrawScope.draw(chart: ChartContext) {
        val c = this@PriceBarsDrawing.chart
        val size = chart.size(this)
        val plot = frame.plot(size)
        val scale = max(chart.density.toDouble(), 1.0)
        val px = 1 / scale
        val ink = chart.palette
        val p = PricePaths(c, plot, chart.density)
        val map = YMap(c.domain, plot.height)

        // The y axis: a dashed line at each round price, its figure in the
        // gutter, unless the average's own figure sits there.
        val grid = chart.scratch(0)
        for (line in c.lines) {
            val y = ((plot.minY + map.y(line.value)) * scale).roundedHalfUp() / scale + px / 2
            grid.moveTo(chart.f(plot.minX), chart.f(y))
            grid.lineTo(chart.f(plot.maxX), chart.f(y))
            val avg = p.averageY
            if (avg != null && abs(avg - y) < axis * 2.4) continue
            chart.draw(this, chart.label(line.label, axis, color = ink.ink3), plot.maxX + 4, y, LabelAnchor.LEADING)
        }
        drawPath(grid, ink.ink.copy(alpha = 0.16f), style = chart.gridDashed)
        // Where one day gives way to the next.
        val days = chart.scratch(1)
        for (ms in c.midnights) {
            val x = ((plot.minX + c.grid.x(atMs = ms, width = plot.width)) * scale).roundedHalfUp() / scale + px / 2
            days.moveTo(chart.f(x), chart.f(plot.minY))
            days.lineTo(chart.f(x), chart.f(plot.maxY))
        }
        drawPath(days, ink.ink.copy(alpha = 0.22f), style = chart.dayDotted)

        drawPath(p.cheap, ink.ink.copy(alpha = 0.32f))
        drawPath(p.middle, ink.ink.copy(alpha = 0.5f))
        drawPath(p.dear, ink.ink.copy(alpha = 0.8f))
        for ((key, path) in p.planned) {
            val hue = hue(key.kind, ink)
            drawPath(path, hue.copy(alpha = hue.alpha * strength(key.third).toFloat()))
        }
        drawPath(p.now, ink.ink)
        // The window's dearest and cheapest price, each by its bar, clear
        // of the bars beside it: over the tallest bar under the figure, with
        // a tick down to its own bar where they part (a bar below zero has
        // its figure under it). Inside the plot's width.
        val ticks = chart.scratch(2)
        for (i in listOfNotNull(c.high, c.low)) {
            val value = c.shown.getOrNull(i) ?: continue
            val text = chart.label(c.figure[i], axis, color = ink.ink2)
            val w = chart.width(text)
            fun x(ms: Double) = plot.minX + c.grid.x(atMs = ms, width = plot.width)
            val mid = (x(c.grid.startMs(i)) + x(c.grid.endMs(i))) / 2
            val cx = min(max(mid, plot.minX + w / 2), plot.maxX - w / 2)
            val top = plot.minY + map.y(value)
            if (value < 0) {
                chart.draw(this, text, cx, top + 3, LabelAnchor.TOP)
                continue
            }
            // The tallest bar the figure would sit over.
            var clear = top
            for (j in c.shown.indices) {
                if (x(c.grid.endMs(j)) > cx - w / 2 - 2 && x(c.grid.startMs(j)) < cx + w / 2 + 2) {
                    val v = c.shown[j]
                    if (v != null && v > 0) clear = min(clear, plot.minY + map.y(v))
                }
            }
            val y = clear - 4
            if (top - y > 7) {
                val tx = (mid * scale).roundedHalfUp() / scale + px / 2
                ticks.moveTo(chart.f(tx), chart.f(y + 2))
                ticks.lineTo(chart.f(tx), chart.f(top - 2))
            }
            chart.draw(this, text, cx, y, LabelAnchor.BOTTOM)
        }
        drawPath(ticks, ink.ink3, style = chart.hair)
        drawPath(p.zero, ink.ink.copy(alpha = 0.35f), style = chart.hair)

        val pending = p.pendingRect
        if (pending != null) {
            clipRect(chart.f(pending.minX), chart.f(pending.minY), chart.f(pending.maxX), chart.f(pending.maxY)) {
                drawPath(p.pendingHatch, ink.ink3, style = chart.hair)
            }
            if (c.pendingText.isNotEmpty()) {
                // From the first stub on, never over a bar to its left.
                val text = fitted(chart, c.pendingText, axis, size.width - pending.minX - 2)
                chart.draw(this, text, pending.minX + 2, pending.minY - 4, LabelAnchor.BOTTOM_LEADING)
            }
        }

        val avgY = p.averageY
        if (avgY != null) {
            drawPath(p.average, ink.ink2, style = chart.average)
            val x = plot.maxX + 4
            chart.draw(this, chart.label(PriceChart.averageWord, axis), x, avgY - 1, LabelAnchor.BOTTOM_LEADING)
            chart.draw(this, chart.label(c.meanText, axis, color = ink.ink2), x, avgY + 1, LabelAnchor.TOP_LEADING)
        }

        // The time axis as every chart draws it: NOW under its rule, then
        // each hour label that has room.
        if (p.nowX != null) drawPath(p.nowRule, ink.ink, style = chart.hair)
        ChartAxes.time(this, chart, plot, size, c.grid, c.hours.map { it.ms to it.label }, if (p.nowX == null) null else c.nowMs, PriceChart.nowWord, axis)

        val span = p.bracketSpan
        if (span != null) {
            drawPath(p.bracket, ink.ink.copy(alpha = 0.7f), style = chart.stroke(1.0))
            val text = fitted(chart, c.cheapestText, kicker, size.width - plot.minX, ink.ink2)
            val w = chart.width(text)
            val x = min(max(span.start, plot.minX), max(plot.minX, size.width - w))
            chart.draw(this, text, x, plot.maxY + 6 + 3, LabelAnchor.TOP_LEADING)
        }
    }

    public companion object {
        /**
         * The frame this chart draws in, for axis and kicker sizes; the
         * right gutter holds the widest of [labels] (the average's word and
         * figure).
         */
        public fun frame(axis: Double, kicker: Double, tag: Double, labels: List<String>): ChartFrame =
            ChartFrame(top = tag * 1.35 + 6, bottom = 6 + 3 + kicker * 1.35 + 3 + axis * 1.35, trailing = ChartGutter.trailing(labels, size = axis), leading = 8.0)

        /** The colour of what the plan does, as Now's strip has it. */
        public fun hue(kind: PriceChart.Planned, palette: Palette): Color = when (kind) {
            PriceChart.Planned.STORES -> palette.stores
            PriceChart.Planned.GIVES -> palette.gives
            PriceChart.Planned.SELLS -> palette.grid
            PriceChart.Planned.CAR -> palette.car
        }

        /** The dearer the price, the stronger its colour, so the level still reads where the plan colours the bar. */
        public fun strength(third: PriceChart.Third): Double = when (third) {
            PriceChart.Third.CHEAP -> 0.55
            PriceChart.Third.MIDDLE -> 0.72
            PriceChart.Third.DEAR -> 0.9
        }

        /** A mono label that fits [width]: at its size if it can, else as much smaller as it needs, down to 70 %. */
        public fun fitted(chart: ChartContext, text: String, size: Double, width: Double, color: Color = chart.palette.ink3): TextLayoutResult {
            val label = chart.label(text, size, color = color)
            val w = chart.width(label)
            if (!(w > width) || !(w > 0)) return label
            return chart.label(text, max(size * 0.7, floor(size * width / w)), color = color)
        }
    }
}
