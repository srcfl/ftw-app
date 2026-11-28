package energy.ftw.charts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.PlanPass
import energy.ftw.shared.charts.PlanStrip
import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.PriceScale
import energy.ftw.shared.charts.SlotGrid
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Where the parts of Now's plan strip sit, from the top of its surface, in
 * points: room for the lock-on's brackets, two 6 pt lanes 4 pt apart
 * (battery, then car), on the plan's lanes a row for the battery's level,
 * the price bars from zero in a row of 20 pt or more, and the hours under
 * them. The price's scale takes a gutter on the right, so the quarters run
 * across the rest. The surface and the finger's overlay share it, so a lit
 * quarter and its bar meet.
 */
@Immutable
public data class PlanStripLayout(
    /** The hours' mono size, scaled with the text. */
    val axis: Double = 10.0,
    /** The price row's height: 20 pt, or what Now gives it. */
    val priceHeight: Double = LEAST_PRICE,
    /**
     * The battery level's row, between the lanes and the price: none on
     * Now, where the strip stays small.
     */
    val levelHeight: Double = 0.0,
) {
    val priceTop: Double get() = LANES_BOTTOM + levelHeight
    val priceBottom: Double get() = priceTop + priceHeight

    /**
     * 100 % and 0 % in the level's row, clear of the lanes and the bars,
     * and 0 %'s figure clear of the price's top figure at any text size.
     */
    val levelTop: Double get() = LANES_BOTTOM + 5
    val levelBottom: Double get() = priceTop - max(14.0, ceil(axis * 1.2))

    public fun levelY(pct: Double): Double = levelBottom - min(100.0, max(0.0, pct)) / 100 * (levelBottom - levelTop)

    val hoursTop: Double get() = priceBottom + 3

    /**
     * Room on the right for the scale's figures, "600", in the axis's mono
     * at nine tenths of its size, or "100 %" beside a level row.
     */
    val gutter: Double get() = ceil(axis * (if (levelHeight > 0) 3.4 else 2.4)) + 4

    /** The width the quarters run across. */
    public fun plotWidth(width: Double): Double = max(0.0, width - gutter)

    val height: Double get() = hoursTop + ceil(axis * 1.25)

    /** The tallest the strip's drawing grows to. */
    val tallest: Double get() = height + MOST_PRICE - priceHeight

    /** What a finger lights: the lanes and the bars, not the hours or the scale. */
    public fun plot(width: Double): CGRect = CGRect(0.0, 0.0, plotWidth(width), priceBottom)

    /** The same parts in a drawing [height] tall: the price row takes what the lanes and the hours leave. */
    public fun fitting(height: Double): PlanStripLayout =
        copy(priceHeight = min(MOST_PRICE, max(LEAST_PRICE, height - (this.height - priceHeight))))

    /** Where a price sits in the row, from its scale. */
    public fun priceY(minor: Double, scale: PriceScale): Double = priceBottom - scale.fraction(minor) * priceHeight

    public companion object {
        public const val LANE: Double = 6.0
        public const val BATTERY_Y: Double = 3.0
        public const val CAR_Y: Double = 13.0

        /** Where the lanes end; the level row, or the price, starts here. */
        public const val LANES_BOTTOM: Double = 25.0

        /**
         * The price row at its least, and the most it grows to when Now has
         * room: the same two Now's layout reads.
         */
        public const val LEAST_PRICE: Double = PlanStrip.LEAST_PRICE
        public const val MOST_PRICE: Double = PlanStrip.MOST_PRICE

        /** A quarter run's left and right edge, pixel-snapped, with a 1 px gap before the next run. */
        public fun span(first: Int, last: Int, grid: SlotGrid, width: Double, scale: Double): Pair<Double, Double> {
            fun snap(v: Double) = (v * scale).roundedHalfUp() / scale
            val x0 = snap(max(0.0, grid.x(atMs = grid.startMs(first), width = width)))
            val x1 = snap(min(width, grid.x(atMs = grid.endMs(last), width = width))) - 1 / scale
            return x0 to max(x0, x1)
        }
    }
}

/** Whether the palette on screen is one with increased contrast. */
internal val ChartContext.highContrast: Boolean get() = palette == Palette.DarkHighContrast || palette == Palette.LightHighContrast

/**
 * A price's bar from the zero line in [layout]'s row: rounded at its far
 * end, and never thinner than a point, so a price near zero still shows.
 */
internal fun ChartContext.addBar(into: Path, layout: PlanStripLayout, minor: Double, scale: PriceScale, x0: Double, x1: Double) {
    val zero = layout.priceY(0.0, scale)
    val end = layout.priceY(minor, scale)
    val up = end <= zero
    val h = max(1.0, abs(zero - end))
    val top = if (up) zero - h else zero
    val r = CornerRadius(f(min(1.25, (x1 - x0) / 2)))
    into.addRoundRect(
        RoundRect(
            left = f(x0), top = f(top), right = f(x1), bottom = f(top + h),
            topLeftCornerRadius = if (up) r else CornerRadius.Zero, topRightCornerRadius = if (up) r else CornerRadius.Zero,
            bottomRightCornerRadius = if (up) CornerRadius.Zero else r, bottomLeftCornerRadius = if (up) CornerRadius.Zero else r,
        ),
    )
}

/**
 * Now's plan strip, on one surface: the battery's lane (gold gives, cyan
 * stores, the grid's magenta where most of what it gives leaves the home),
 * the car's (violet, a 2 pt tick at its goal), an idle hairline where a
 * lane has nothing, 48 price bars from zero by ink third under two grid
 * lines with their figures, a dashed line at the price now, the now rule
 * across lanes and bars, and the hours. Equal neighbours are one shape, so
 * no run shows a seam. The lanes are a plan, so they are a ghost: their
 * colour at [Theme.plan], never the full strength that says live. A plan
 * that is old, that the box could not make, or from a box this phone
 * cannot reach, is ink3 throughout. It never sees a finger.
 *
 * The pass a tap chose stands out (Now, proposal 5): its run in full
 * colour, a faint column of its colour behind it, and the bars under it in
 * its colour, so the prices it meets read at a glance. The bars under the
 * battery's other runs take their colour faintly. Nothing glows: a plan is
 * not live.
 */
@Immutable
public data class PlanStripDrawing(
    val strip: PlanStrip,
    val layout: PlanStripLayout = PlanStripLayout(),
    /** The pass a tap chose; null draws every run as a ghost. */
    val chosen: PlanPass? = null,
) : ChartDrawing {
    override fun DrawScope.draw(chart: ChartContext) {
        val pts = chart.size(this)
        val layout = layout.fitting(pts.height)
        val scale = max(chart.density.toDouble(), 1.0)
        val px = 1 / scale
        fun snap(v: Double) = (v * scale).roundedHalfUp() / scale
        val width = layout.plotWidth(pts.width)
        val grid = strip.grid
        val grey = strip.grey
        val p = chart.palette
        val ghost = Theme.plan(chart.highContrast)
        val oldInk = p.oldPlan
        val chosen = if (grey) null else this@PlanStripDrawing.chosen
        fun inChosen(first: Int, last: Int, battery: Boolean): Boolean {
            val c = chosen ?: return false
            if (c.isBattery != battery) return false
            return first >= c.first && last <= c.last
        }
        fun rectPath(into: Path, x: Double, y: Double, w: Double, h: Double) = into.addRect(chart.rect(x, y, w, h))

        // The chosen pass's column, behind everything: its colour fading
        // from the lanes down to the bars' foot.
        if (chosen != null) {
            val (s0, s1) = PlanStripLayout.span(chosen.first, chosen.last, grid, width, scale)
            val x0 = max(0.0, s0 - 3)
            val x1 = min(width, s1 + 3)
            val hue = hue(chosen.kind, p)
            drawRoundRect(
                Brush.verticalGradient(listOf(hue.copy(alpha = 0.16f), hue.copy(alpha = 0.03f)), startY = 0f, endY = chart.f(layout.priceBottom)),
                topLeft = chart.at(x0, 0.0), size = Size(chart.f(x1 - x0), chart.f(layout.priceBottom)), cornerRadius = CornerRadius(chart.f(5.0)),
            )
        }

        // A lane with nothing keeps a hairline, so a run never appears out
        // of nothing.
        val idle = Path()
        rectPath(idle, 0.0, snap(PlanStripLayout.BATTERY_Y + PlanStripLayout.LANE / 2), width, px)
        if (strip.hasCar) rectPath(idle, 0.0, snap(PlanStripLayout.CAR_Y + PlanStripLayout.LANE / 2), width, px)
        drawPath(idle, p.ink.copy(alpha = 0.08f))

        fun capsule(into: Path, first: Int, last: Int, y: Double) {
            val (s0, s1) = PlanStripLayout.span(first, last, grid, width, scale)
            val r = CornerRadius(chart.f(min(3.0, (s1 - s0) / 2)))
            into.addRoundRect(RoundRect(chart.rect(s0, y, s1 - s0, PlanStripLayout.LANE), r))
        }

        // One path per state, and the chosen pass's runs apart at full
        // strength, each in its own state's colour.
        val runs = HashMap<PlanStrip.Battery, Path>()
        val litRuns = HashMap<PlanStrip.Battery, Path>()
        for (run in strip.batteryRuns) {
            val into = (if (inChosen(run.first, run.last, battery = true)) litRuns else runs).getOrPut(run.value) { Path() }
            capsule(into, run.first, run.last, PlanStripLayout.BATTERY_Y)
        }
        for ((state, path) in runs) drawPath(path, if (grey) oldInk else hue(state, p).copy(alpha = ghost))
        for ((state, path) in litRuns) drawPath(path, hue(state, p))

        val car = Path()
        val lit = Path()
        for (run in strip.carRuns) {
            capsule(if (inChosen(run.first, run.last, battery = false)) lit else car, run.first, run.last, PlanStripLayout.CAR_Y)
        }
        if (chosen != null) drawPath(lit, hue(chosen.kind, p))
        // The goal: a 2 pt tick at the end of its quarter, past the lane.
        for (i in strip.goals.keys) {
            val (_, s1) = PlanStripLayout.span(i, i, grid, width, scale)
            rectPath(car, s1 - 2, PlanStripLayout.CAR_Y - 2, 2.0, PlanStripLayout.LANE + 4)
        }
        drawPath(car, if (grey) p.ink3 else p.car.copy(alpha = ghost))

        if (layout.levelHeight > 0) drawLevel(chart, layout, width, px, ghost, chosen)

        // The scale: a hairline at half the top and at the top, each with
        // its figure in the gutter where there is room for it, and the zero
        // line when a price falls under it. In a short row at a large text
        // size the top keeps its figure and half the top keeps only its line.
        val priceScale = strip.scale
        val lines = Path()
        for (v in priceScale.lines + (if (priceScale.bottom < 0) listOf(0.0) else emptyList())) {
            rectPath(lines, 0.0, snap(layout.priceY(v, priceScale)), width, px)
        }
        drawPath(lines, p.ink.copy(alpha = 0.1f))
        var lastY: Double? = null
        for (v in priceScale.lines.sortedDescending()) {
            val text = chart.label(priceScale.label(v), layout.axis * 0.9)
            val y = layout.priceY(v, priceScale)
            val ly = lastY
            if (ly != null && abs(y - ly) < chart.height(text) + 2) continue
            chart.draw(this, text, width + 4, y, LabelAnchor.LEADING)
            lastY = y
        }

        // The price: a bar per stretch of equal price and equal ink. Ink by
        // third, or the colour of the pass over it: full under the chosen
        // pass, faint under the battery's other runs.
        val inks = LinkedHashMap<BarInk, Path>()
        for (seg in segments(chosen)) {
            val (s0, s1) = PlanStripLayout.span(seg.first, seg.last, grid, width, scale)
            chart.addBar(inks.getOrPut(seg.ink) { Path() }, layout, seg.minor, priceScale, s0, s1)
        }
        for ((ink, path) in inks) drawPath(path, if (grey) p.ink3.copy(alpha = 0.6f) else ink.color(chosen, p))
        // Not priced yet: a hatched stub, so a guess never looks like a price.
        if (strip.pending.isNotEmpty()) {
            val stubs = Path()
            val hatch = Path()
            val stub = layout.priceHeight / 4
            val base = layout.priceY(0.0, priceScale)
            for (run in strip.pending) {
                val (s0, s1) = PlanStripLayout.span(run.first, run.last, grid, width, scale)
                rectPath(stubs, s0, base - stub, s1 - s0, stub)
                var x = s0 - stub
                while (x < s1) {
                    hatch.moveTo(chart.f(x), chart.f(base))
                    hatch.lineTo(chart.f(x + stub), chart.f(base - stub))
                    x += 3
                }
            }
            clipPath(stubs) { drawPath(hatch, p.ink3, style = chart.hair) }
        }

        // Now, one pixel across the lanes and the bars, and the price now
        // carried on as a dashed line, so a bar over it is dearer than now.
        val nowX = snap(grid.x(atMs = strip.nowMs, width = width))
        strip.nowMinor?.let { now ->
            val y = snap(layout.priceY(now, priceScale)) + px / 2
            drawLine(
                if (grey) p.ink3 else p.ink2, chart.at(nowX, y), chart.at(width, y), strokeWidth = chart.f(1.0),
                cap = StrokeCap.Butt, pathEffect = PathEffect.dashPathEffect(floatArrayOf(chart.f(2.0), chart.f(2.0))),
            )
        }
        drawRect(if (grey) p.ink3 else p.ink, topLeft = chart.at(nowX, PlanStripLayout.BATTERY_Y), size = Size(1f, chart.f(layout.priceBottom - PlanStripLayout.BATTERY_Y)))

        // The hours, never cut at either edge.
        for (tick in strip.hours) {
            val text = chart.label(tick.label, layout.axis)
            val w = chart.width(text)
            val x = grid.x(atMs = tick.ms, width = width)
            if (x - w / 2 < 0 || x + w / 2 > width) continue
            chart.draw(this, text, x, layout.hoursTop, LabelAnchor.TOP)
        }
    }

    /**
     * The battery's planned level through the strip, between hairlines at
     * 0 and 100 % with their figures in the gutter: a line through the
     * level at each quarter's end, in gold where the battery gives power,
     * magenta where most of it is sold, cyan where it stores and ink where
     * it waits. A ghost, but the chosen pass's stretch at full strength.
     */
    private fun DrawScope.drawLevel(chart: ChartContext, layout: PlanStripLayout, width: Double, px: Double, ghost: Float, chosen: PlanPass?) {
        val p = chart.palette
        val grid = strip.grid
        val frame = Path()
        for (pct in listOf(0.0, 100.0)) frame.addRect(chart.rect(0.0, layout.levelY(pct), width, px))
        drawPath(frame, p.ink.copy(alpha = 0.08f))
        for (pct in listOf(0.0, 100.0)) {
            chart.draw(this, chart.label("${pct.toInt()} %", layout.axis * 0.9), width + 4, layout.levelY(pct), LabelAnchor.LEADING)
        }
        if (strip.levelPct.none { it != null }) return
        val paths = LinkedHashMap<PlanStrip.Battery?, Path>()
        val litPaths = LinkedHashMap<PlanStrip.Battery?, Path>()
        var last: CGPoint? = null
        for (i in strip.levelPct.indices) {
            val pct = strip.levelPct[i]
            if (pct == null) {
                last = null
                continue
            }
            val pt = CGPoint(grid.x(atMs = grid.endMs(i), width = width), layout.levelY(pct))
            val from = last
            if (from != null) {
                val lit = !strip.grey && chosen?.let { it.isBattery && i >= it.first && i <= it.last } == true
                val path = (if (lit) litPaths else paths).getOrPut(strip.battery[i]) { Path() }
                path.moveTo(chart.f(from.x), chart.f(from.y))
                path.lineTo(chart.f(pt.x), chart.f(pt.y))
            }
            last = pt
        }
        val style = chart.stroke(1.75)
        for ((lit, set) in listOf(false to paths, true to litPaths)) {
            for ((key, path) in set) {
                val color = if (strip.grey) p.ink3 else key?.let { hue(it, p) } ?: p.ink2
                drawPath(path, color.copy(alpha = if (lit) 1f else ghost), style = style)
            }
        }
    }

    /** What a price bar is filled with. */
    internal sealed interface BarInk {
        data class Third(val third: PriceChart.Third) : BarInk

        /** A quarter gone by, under the dial: its price, fainter. */
        data class Past(val third: PriceChart.Third) : BarInk

        /**
         * Under the chosen pass; dear is the top third. [sells] takes the
         * grid's colour for the quarters whose power the home sells.
         */
        data class Chosen(val sells: Boolean, val dear: Boolean) : BarInk

        /** Under another run of the battery. */
        data class Battery(val battery: PlanStrip.Battery, val dear: Boolean) : BarInk

        fun color(chosen: PlanPass?, p: Palette): Color = when (this) {
            is Third -> p.ink.copy(alpha = ink(third).toFloat())
            is Past -> p.ink.copy(alpha = (ink(third) * 0.4).toFloat())
            is Chosen -> (if (sells) p.grid else hue(chosen?.kind ?: PlanPass.Kind.GIVES, p)).copy(alpha = if (dear) 0.9f else 0.7f)
            is Battery -> hue(battery, p).copy(alpha = if (dear) 0.5f else 0.36f)
        }
    }

    internal data class Segment(val first: Int, var last: Int, val minor: Double, val ink: BarInk)

    /** The price runs cut where the ink changes, so each piece is one fill. */
    internal fun segments(chosen: PlanPass?): List<Segment> {
        fun ink(i: Int): BarInk? {
            if (strip.minor[i] == null) return null
            val third = strip.thirds[i] ?: PriceChart.Third.MIDDLE
            if (strip.grid.endMs(i) <= strip.nowMs) return BarInk.Past(third)
            if (chosen != null && i >= chosen.first && i <= chosen.last && (!chosen.isBattery || strip.battery[i] != null)) {
                return BarInk.Chosen(sells = chosen.isBattery && strip.battery[i] == PlanStrip.Battery.SELLS, dear = third == PriceChart.Third.DEAR)
            }
            val b = strip.battery[i]
            if (b != null && chosen != null) return BarInk.Battery(b, dear = third == PriceChart.Third.DEAR)
            return BarInk.Third(third)
        }
        val out = ArrayList<Segment>()
        for (i in strip.minor.indices) {
            val m = strip.minor[i] ?: continue
            val k = ink(i) ?: continue
            val prev = out.lastOrNull()
            if (prev != null && prev.last == i - 1 && prev.minor == m && prev.ink == k) prev.last = i else out.add(Segment(i, i, m, k))
        }
        return out
    }

    public companion object {
        public fun hue(kind: PlanPass.Kind, p: Palette): Color = when (kind) {
            PlanPass.Kind.GIVES -> p.gives
            PlanPass.Kind.STORES -> p.stores
            PlanPass.Kind.CAR -> p.car
        }

        public fun hue(battery: PlanStrip.Battery, p: Palette): Color = when (battery) {
            PlanStrip.Battery.GIVES -> p.gives
            PlanStrip.Battery.STORES -> p.stores
            PlanStrip.Battery.SELLS -> p.grid
        }

        /** The design's thirds: the dearer, the stronger. */
        public fun ink(third: PriceChart.Third): Double = when (third) {
            PriceChart.Third.CHEAP -> 0.32
            PriceChart.Third.MIDDLE -> 0.5
            PriceChart.Third.DEAR -> 0.8
        }
    }
}

/**
 * The finger on the strip, in one small surface over the drawing: the
 * quarter under it lights as a column with its bar in full ink, the rest
 * dims, a 1 px rule runs through it and the lock-on brackets close on it.
 * It reads only the scrub model, and only in its draw phase, so a finger
 * redraws this and nothing else, once per quarter. The position never
 * animates; the marks fade in over 80 ms and out over 150 ms.
 */
@Composable
public fun PlanStripOverlay(strip: PlanStrip, model: ScrubModel, layout: PlanStripLayout, modifier: Modifier = Modifier) {
    val chart = rememberChartContext()
    val down = model.isDown
    val alpha by animateFloatAsState(if (down) 1f else 0f, tween(if (down) 80 else 150), label = "strip lock-on")
    Canvas(modifier.graphicsLayer { this.alpha = alpha }) {
        val shown = model.shown as? ScrubModel.Shown.Slot ?: return@Canvas
        if (shown.index >= strip.grid.count) return@Canvas
        drawQuarter(chart, strip, layout, shown.index)
    }
}

private fun DrawScope.drawQuarter(chart: ChartContext, strip: PlanStrip, base: PlanStripLayout, i: Int) {
    val p = chart.palette
    val pts = chart.size(this)
    val layout = base.fitting(pts.height)
    val scale = max(chart.density.toDouble(), 1.0)
    val px = 1 / scale
    val plot = layout.plot(pts.width)
    val (s0, s1) = PlanStripLayout.span(i, i, strip.grid, plot.width, scale)
    val column = CGRect(s0, plot.minY, max(px, s1 - s0), plot.height)
    val dim = p.ground.copy(alpha = 0.5f)
    drawRect(dim, topLeft = chart.at(0.0, plot.minY), size = Size(chart.f(column.minX), chart.f(plot.height)))
    drawRect(dim, topLeft = chart.at(column.maxX, plot.minY), size = Size(chart.f(max(0.0, plot.maxX - column.maxX)), chart.f(plot.height)))
    drawRect(p.ink.copy(alpha = 0.16f), topLeft = chart.at(column.minX, column.minY), size = Size(chart.f(column.width), chart.f(column.height)))
    strip.minor[i]?.let { minor ->
        val bar = chart.scratch(2)
        chart.addBar(bar, layout, minor, strip.scale, column.minX, column.maxX)
        drawPath(bar, p.ink)
    }
    LockOn.rule(this, chart, (column.midX * scale).roundedHalfUp() / scale + px / 2, plot)
    val frame = CGRect(column.minX - 3, 0.75, column.width + 6, layout.priceBottom + 1.5)
    drawPath(slotBrackets(chart, frame, arm = 4.0), p.ink.copy(alpha = 0.8f), style = chart.stroke(1.25))
}

/** Four corners of a rectangle, each an arm long: the lock-on around a whole slot rather than a point. */
internal fun slotBrackets(chart: ChartContext, r: CGRect, arm: Double): Path {
    val path = chart.scratch(3)
    for ((x, y, sx, sy) in listOf(
        listOf(r.minX, r.minY, 1.0, 1.0), listOf(r.maxX, r.minY, -1.0, 1.0),
        listOf(r.maxX, r.maxY, -1.0, -1.0), listOf(r.minX, r.maxY, 1.0, -1.0),
    )) {
        path.moveTo(chart.f(x), chart.f(y + sy * arm))
        path.lineTo(chart.f(x), chart.f(y))
        path.lineTo(chart.f(x + sx * arm), chart.f(y))
    }
    return path
}
