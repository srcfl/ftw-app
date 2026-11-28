package energy.ftw.charts

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.geometry.Rect
import energy.ftw.shared.charts.BarRun
import energy.ftw.shared.charts.CGPoint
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
 * The price chart's shapes on one plot, from its [PriceChart], in points,
 * snapped to device pixels at [scale]: a value, so it is tested and made
 * once per data and size. A price holds across its slot, so each slot is a
 * bar: slot width less 1 px, top corners rounded to 1.25 pt, square on
 * zero, equal neighbours merged into one shape. A slot with no price, a
 * zero price or one that is not a number draws no bar.
 */
public data class PriceShapes(
    /** The bars by third of the window's range, the now slot apart, offset to the plot. */
    val cheap: List<BarRun>,
    val middle: List<BarRun>,
    val dear: List<BarRun>,
    val now: List<BarRun>,
    /** The bars where the plan acts, in a fixed order: storing, giving, selling, the car; by third. */
    val planned: List<Pair<PricePaths.Planned, List<BarRun>>>,
    /** Zero, the left and right ends of the plot. */
    val baseline: Double,
    val left: Double,
    val right: Double,
    val top: Double,
    val bottom: Double,
    /** The window's average, when it has one. */
    val averageY: Double?,
    /** The now rule's x, when now is in the window. */
    val nowX: Double?,
    /** Where tomorrow's prices are still to come: the stubs, and the hatch's lines. */
    val pendingRect: CGRect?,
    val pendingHatch: List<Pair<CGPoint, CGPoint>>,
    /** `└──┘` under the cheapest two hours: its four points, and its span. */
    val bracket: List<CGPoint>,
    val bracketSpan: ClosedFloatingPointRange<Double>?,
) {
    public companion object {
        public const val STUB: Double = 6.0

        public fun of(chart: PriceChart, plot: CGRect, scale: Double): PriceShapes {
            val sc = max(scale, 1.0)
            fun snap(v: Double): Double = (v * sc).roundedHalfUp() / sc
            val ox = snap(plot.minX)
            val oy = snap(plot.minY)
            val map = YMap(chart.domain, plot.height)
            val width = plot.width
            val baseline = oy + snap(map.baseline)
            val px = 1 / sc
            val n = minOf(chart.shown.size, chart.thirds.size, chart.planned.size)

            fun bars(keep: (Int) -> Boolean): List<BarRun> {
                val values = (0 until n).map { i -> chart.shown[i]?.takeIf { keep(i) && it.isFinite() } }
                return ChartPaths.runs(values, chart.grid, width, map, scale = sc, maxRadius = 1.25)
                    .filter { it.rect.size.width > 0 && it.rect.size.height > 0 }
                    .map { it.copy(rect = CGRect(ox + it.rect.minX, oy + it.rect.minY, it.rect.width, it.rect.height)) }
            }
            val nowIndex = chart.nowIndex
            fun plain(i: Int): Boolean = i != nowIndex && chart.planned[i] == null
            val keys = HashSet<PricePaths.Planned>()
            for (i in 0 until n) {
                if (i == nowIndex) continue
                val kind = chart.planned[i] ?: continue
                val third = chart.thirds[i] ?: continue
                keys.add(PricePaths.Planned(kind, third))
            }
            val planned = keys.sortedWith(compareBy({ it.kind.ordinal }, { it.third.ordinal })).map { key ->
                key to bars { it != nowIndex && chart.planned[it] == key.kind && chart.thirds[it] == key.third }
            }

            val mean = chart.meanShown?.takeIf { it.isFinite() }
            val averageY = mean?.let { oy + snap(map.y(it)) + px / 2 }?.takeIf { it.isFinite() }
            val nowX = if (nowIndex != null && width > 0) ox + snap(chart.grid.x(atMs = chart.nowMs, width = width)) + px / 2 else null

            var pendingRect: CGRect? = null
            val hatch = ArrayList<Pair<CGPoint, CGPoint>>()
            chart.pending?.let { pend ->
                val x0 = ox + snap(chart.grid.x(atMs = chart.grid.startMs(pend.first), width = width))
                val x1 = ox + snap(chart.grid.x(atMs = chart.grid.endMs(pend.last), width = width))
                val rect = CGRect(x0, baseline - STUB, max(0.0, x1 - x0), STUB)
                pendingRect = rect
                var x = x0 - STUB
                while (x < x1) {
                    hatch.add(CGPoint(x, rect.maxY) to CGPoint(x + STUB, rect.minY))
                    x += 3
                }
            }

            var bracket = emptyList<CGPoint>()
            var bracketSpan: ClosedFloatingPointRange<Double>? = null
            chart.cheapest?.let { c ->
                val x0 = ox + snap(chart.grid.x(atMs = chart.grid.startMs(c.first), width = width)) + px / 2
                val x1 = max(x0, ox + snap(chart.grid.x(atMs = chart.grid.endMs(c.last), width = width)) - px * 1.5)
                val y = oy + plot.height + 6
                bracket = listOf(CGPoint(x0, y - 3), CGPoint(x0, y), CGPoint(x1, y), CGPoint(x1, y - 3))
                bracketSpan = x0..x1
            }

            return PriceShapes(
                cheap = bars { plain(it) && chart.thirds[it] == PriceChart.Third.CHEAP },
                middle = bars { plain(it) && chart.thirds[it] == PriceChart.Third.MIDDLE },
                dear = bars { plain(it) && chart.thirds[it] == PriceChart.Third.DEAR },
                now = bars { it == nowIndex },
                planned = planned,
                baseline = baseline,
                left = ox,
                right = ox + width,
                top = oy,
                bottom = oy + plot.height,
                averageY = averageY,
                nowX = nowX,
                pendingRect = pendingRect,
                pendingHatch = hatch,
                bracket = bracket,
                bracketSpan = bracketSpan,
            )
        }
    }
}

/**
 * The price chart's [PriceShapes] as Compose paths in pixels at
 * [density]. Positions named here ([averageY], [nowX], [bracketSpan],
 * [pendingRect], [baseline]) are in points.
 */
public class PricePaths(chart: PriceChart, plot: CGRect, density: Float) {
    /** The shapes these paths draw. */
    public val shapes: PriceShapes = PriceShapes.of(chart, plot, density.toDouble())

    public data class Planned(val kind: PriceChart.Planned, val third: PriceChart.Third)

    private val d = density

    private fun p(v: Double): Float = (v * d).toFloat()

    private fun bars(runs: List<BarRun>): Path = Path().apply {
        for (run in runs) {
            val r = run.rect
            val c = CornerRadius(p(run.radius))
            val up = run.value > 0
            addRoundRect(
                RoundRect(
                    left = p(r.minX), top = p(r.minY), right = p(r.maxX), bottom = p(r.maxY),
                    topLeftCornerRadius = if (up) c else CornerRadius.Zero, topRightCornerRadius = if (up) c else CornerRadius.Zero,
                    bottomRightCornerRadius = if (up) CornerRadius.Zero else c, bottomLeftCornerRadius = if (up) CornerRadius.Zero else c,
                ),
            )
        }
    }

    /** The bars by third of the window's range, the now slot apart. */
    public val cheap: Path = bars(shapes.cheap)
    public val middle: Path = bars(shapes.middle)
    public val dear: Path = bars(shapes.dear)
    public val now: Path = bars(shapes.now)

    /** The bars where the plan acts, by what it does and by third, in a fixed order. */
    public val planned: List<Pair<Planned, Path>> = shapes.planned.map { (key, runs) -> key to bars(runs) }

    /** Zero, one device pixel. */
    public val zero: Path = Path().apply {
        val y = shapes.baseline + 0.5 / max(d.toDouble(), 1.0)
        moveTo(p(shapes.left), p(y))
        lineTo(p(shapes.right), p(y))
    }

    /** The window's average, across the plot. */
    public val averageY: Double? = shapes.averageY
    public val average: Path = Path().apply {
        averageY?.let {
            moveTo(p(shapes.left), p(it))
            lineTo(p(shapes.right), p(it))
        }
    }

    /** The now rule, full height. */
    public val nowX: Double? = shapes.nowX
    public val nowRule: Path = Path().apply {
        nowX?.let {
            moveTo(p(it), p(shapes.top))
            lineTo(p(it), p(shapes.bottom))
        }
    }

    /** Stubs where tomorrow's prices are still to come, and their hatch. */
    public val pendingRect: CGRect? = shapes.pendingRect
    public val pending: Path = Path().apply { pendingRect?.let { addRect(Rect(p(it.minX), p(it.minY), p(it.maxX), p(it.maxY))) } }
    public val pendingHatch: Path = Path().apply {
        for ((a, b) in shapes.pendingHatch) {
            moveTo(p(a.x), p(a.y))
            lineTo(p(b.x), p(b.y))
        }
    }

    /** `└──┘` under the cheapest two hours. */
    public val bracketSpan: ClosedFloatingPointRange<Double>? = shapes.bracketSpan
    public val bracket: Path = Path().apply {
        shapes.bracket.forEachIndexed { i, pt -> if (i == 0) moveTo(p(pt.x), p(pt.y)) else lineTo(p(pt.x), p(pt.y)) }
    }
    public val baseline: Double = shapes.baseline

    public companion object {
        public const val STUB: Double = PriceShapes.STUB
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
        val p = paths(c, plot, chart.density)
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
        // The window's dearest and cheapest price, each by its bar.
        val ticks = chart.scratch(2)
        for (f in figures(c, plot, scale) { chart.width(chart.label(it, axis)) }) {
            val text = chart.label(f.text, axis, color = ink.ink2)
            chart.draw(this, text, f.x, f.y, if (f.below) LabelAnchor.TOP else LabelAnchor.BOTTOM)
            f.tick?.let { (x, y0, y1) ->
                ticks.moveTo(chart.f(x), chart.f(y0))
                ticks.lineTo(chart.f(x), chart.f(y1))
            }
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

    // The paths, made once per data and size: the surface draws again only
    // when one of them changes, and an equal drawing keeps its own.
    private var made: PricePaths? = null
    private var madePlot: CGRect? = null
    private var madeDensity = 0f

    private fun paths(chart: PriceChart, plot: CGRect, density: Float): PricePaths {
        val kept = made
        if (kept != null && madePlot == plot && madeDensity == density) return kept
        return PricePaths(chart, plot, density).also {
            made = it
            madePlot = plot
            madeDensity = density
        }
    }

    /** A price figure by its bar: where it stands, and the tick down to the bar where they part. */
    public data class Figure(val index: Int, val text: String, val x: Double, val y: Double, val below: Boolean, val tick: Triple<Double, Double, Double>?)

    public companion object {
        /**
         * The window's dearest and cheapest price, each by its bar, clear of
         * the bars beside it: over the tallest bar under the figure, with a
         * tick down to its own bar where they part (a bar below zero has its
         * figure under it). Inside the plot's width. One figure when the two
         * are the same slot; none for a price that is not a number.
         * [width] measures a figure in points.
         */
        public fun figures(chart: PriceChart, plot: CGRect, scale: Double, width: (String) -> Double): List<Figure> {
            val sc = max(scale, 1.0)
            val px = 1 / sc
            val map = YMap(chart.domain, plot.height)
            val out = ArrayList<Figure>()
            for (i in listOfNotNull(chart.high, chart.low).distinct()) {
                val value = chart.shown.getOrNull(i)?.takeIf { it.isFinite() } ?: continue
                val text = chart.figure.getOrNull(i) ?: continue
                val w = width(text)
                fun x(ms: Double) = plot.minX + chart.grid.x(atMs = ms, width = plot.width)
                val mid = (x(chart.grid.startMs(i)) + x(chart.grid.endMs(i))) / 2
                val cx = max(min(mid, plot.maxX - w / 2), plot.minX + w / 2).takeIf { plot.width >= w } ?: mid
                val top = plot.minY + map.y(value)
                if (value < 0) {
                    out.add(Figure(i, text, cx, top + 3, below = true, tick = null))
                    continue
                }
                // The tallest bar the figure would sit over.
                var clear = top
                for (j in chart.shown.indices) {
                    if (x(chart.grid.endMs(j)) > cx - w / 2 - 2 && x(chart.grid.startMs(j)) < cx + w / 2 + 2) {
                        val v = chart.shown[j]
                        if (v != null && v.isFinite() && v > 0) clear = min(clear, plot.minY + map.y(v))
                    }
                }
                val y = clear - 4
                val tick = if (top - y > 7) Triple((mid * sc).roundedHalfUp() / sc + px / 2, y + 2, top - 2) else null
                out.add(Figure(i, text, cx, y, below = false, tick = tick))
            }
            return out
        }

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
