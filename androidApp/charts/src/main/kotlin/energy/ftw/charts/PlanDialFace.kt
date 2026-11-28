package energy.ftw.charts

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.PlanDial
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The plan dial, drawn from a [PlanDial]. The plan view draws this face;
 * the dial widget and the watch will draw the same one, so they never
 * differ.
 *
 * From the outside in: the rim, a hairline with a 2° gap at the seam where
 * the twelve hours end and begin; the sun as an area hanging in from it,
 * as deep as the box's forecast expects the panels to make, a ghost with a
 * dashed edge because it is a guess (Fredrik, 3 Nov 2026); the whole hours
 * just outside the rim, as on a clock; a tick per quarter, as long as the
 * battery's planned power, cyan where it charges, gold where it
 * discharges, with its outer end in the grid's magenta as far as the home
 * sells what the battery gives (Anders, 4 Nov 2026), a faint stub where it
 * waits; the car's dotted arc with its goal. It draws the quarters of the
 * dial's `window`, so a face wound on shows the hours after. The hand is
 * drawn apart ([PlanDialHand]), so a finger moves it without redrawing the
 * face.
 *
 * The pass a tap chose ([lit]) has its ticks at full strength; the rest
 * stay a ghost. The marks fade over the turn's last three hours, sharp at
 * the hand (xorath, 6 Nov 2026), and a sun on the next day says so on the
 * rim. Every mark is a still path filled once, in one surface of its own
 * that redraws only when the dial does. Nothing glows but the sun's area
 * in the dark, held still: a plan is intent, not a reading.
 */
@Composable
public fun PlanDialFace(
    dial: PlanDial,
    modifier: Modifier = Modifier,
    /** The plan is old or the box could not plan: every tick in ink3. */
    grey: Boolean = false,
    size: PlanDialSize = PlanDialSize.APP,
    /** The time of the pass a tap chose, drawn at full strength. */
    lit: ClosedFloatingPointRange<Double>? = null,
    /** Reduce Transparency's twin: no blur under the sun. */
    reduceTransparency: Boolean = false,
) {
    val chart = rememberChartContext()
    val face = remember(dial, grey, size, lit, reduceTransparency) { PlanDialDrawing(dial, grey, size, lit, reduceTransparency) }
    Canvas(modifier.graphicsLayer()) { with(face) { draw(chart) } }
}

/** How much of the face to draw. */
public enum class PlanDialSize {
    /** The phone's plan view: rim, hours, and the car's goal where the dial is large enough. */
    APP,

    /** A widget or a complication: the marks alone. */
    SMALL,
}

/** The face as a value: equal values draw the same picture. */
@Immutable
public data class PlanDialDrawing(
    val dial: PlanDial,
    val grey: Boolean = false,
    val look: PlanDialSize = PlanDialSize.APP,
    val lit: ClosedFloatingPointRange<Double>? = null,
    val reduceTransparency: Boolean = false,
) : ChartDrawing {
    override fun DrawScope.draw(chart: ChartContext) {
        val pts = chart.size(this)
        val g = DialGeometry(min(pts.width, pts.height), look)
        val p = chart.palette
        val plan = Theme.plan(chart.highContrast)
        val sunPlan = Theme.planSun(chart.highContrast)
        if (look == PlanDialSize.APP) {
            drawPath(g.arc(chart, dial.seam + DialGeometry.GAP, dial.seam + 2 * PI - DialGeometry.GAP, g.rim), p.ink.copy(alpha = 0.18f), style = Stroke(chart.f(0.5), cap = StrokeCap.Butt, join = StrokeJoin.Round))
            drawHours(chart, g)
            if (!grey && g.side >= 200) drawSunDay(chart, g, sunPlan)
        }
        // What the plan and the forecast say, all of it fading together
        // over the turn's last three hours.
        val layer = look == PlanDialSize.APP
        if (layer) drawContext.canvas.saveLayer(Rect(0f, 0f, this.size.width, this.size.height), Paint())
        drawMarks(chart, g, plan, sunPlan)
        if (layer) {
            drawTurnFade(chart, g)
            drawContext.canvas.restore()
        }
        // A pass someone chose stands at full strength wherever it falls
        // on the turn.
        if (!grey && lit != null) {
            drawPath(ticks(chart, g, PlanDial.Battery.GIVES, lit = true), p.gives)
            drawPath(ticks(chart, g, PlanDial.Battery.GIVES, lit = true, sold = true), p.grid)
            drawPath(ticks(chart, g, PlanDial.Battery.STORES, lit = true), p.stores)
        }
    }

    private fun DrawScope.drawMarks(chart: ChartContext, g: DialGeometry, plan: Float, sunPlan: Float) {
        val p = chart.palette
        // The sun is the box's forecast, a guess: a ghost with a dashed
        // edge. Too small for an area, a widget keeps the dashed arc.
        if (look == PlanDialSize.APP) {
            drawSunArea(chart, g, sunPlan)
        } else {
            drawPath(sun(chart, g), if (grey) p.ink3 else p.solar.copy(alpha = sunPlan), style = Stroke(chart.f(g.sunWidth), cap = StrokeCap.Butt, join = StrokeJoin.Round, pathEffect = g.sunDash(chart)))
        }
        drawPath(stubs(chart, g), if (grey) p.oldPlan else p.ink3.copy(alpha = 0.6f))
        val faded = if (lit == null) plan else plan * 0.6f
        drawPath(ticks(chart, g, PlanDial.Battery.GIVES, lit = false), if (grey) p.oldPlan else p.gives.copy(alpha = faded))
        drawPath(ticks(chart, g, PlanDial.Battery.GIVES, lit = false, sold = true), if (grey) p.oldPlan else p.grid.copy(alpha = faded))
        drawPath(ticks(chart, g, PlanDial.Battery.STORES, lit = false), if (grey) p.oldPlan else p.stores.copy(alpha = faded))
        drawPath(carDots(chart, g), if (grey) p.ink3 else p.car.copy(alpha = plan))
        // The goal sits inside the car's arc, only on a dial as large as
        // the phone's.
        if (look == PlanDialSize.APP && g.side >= 200) drawCarGoals(chart, g)
    }

    /**
     * Whole from the seam on, down to [PlanDial.TURN_FADE_FLOOR] over the
     * last [PlanDial.TURN_FADE_SHARE] of the turn, and whole again at the
     * seam: the marks' layer kept through a sweep from the seam.
     */
    private fun DrawScope.drawTurnFade(chart: ChartContext, g: DialGeometry) {
        val c = chart.at(g.centre.x, g.centre.y)
        val brush = Brush.sweepGradient(
            0f to Color.Black,
            (1 - PlanDial.TURN_FADE_SHARE).toFloat() to Color.Black,
            1f to Color.Black.copy(alpha = PlanDial.TURN_FADE_FLOOR.toFloat()),
            center = c,
        )
        // A sweep starts at three o'clock; the seam is measured from twelve.
        rotate(degrees = (dial.seam * 180 / PI - 90).toFloat(), pivot = c) {
            val far = max(this.size.width, this.size.height) * 2
            drawRect(brush, topLeft = Offset(c.x - far, c.y - far), size = androidx.compose.ui.geometry.Size(far * 2, far * 2), blendMode = BlendMode.DstIn)
        }
    }

    /** The sun on the rim, sunrise to sunset as the box forecasts them, clear of the seam. */
    private fun sun(chart: ChartContext, g: DialGeometry): Path {
        val path = Path()
        for (span in dial.sunAlong) {
            val a = max(span.start, DialGeometry.GAP)
            val b = min(span.endInclusive, 2 * PI - DialGeometry.GAP)
            path.addPath(g.arc(chart, dial.seam + a, dial.seam + b, g.rim))
        }
        return path
    }

    /**
     * One path per battery action, so each fills in one go: as long as the
     * planned power, never shorter than a stub. [lit] takes the quarters of
     * the chosen pass, or the rest. A tick whose power the home sells in
     * part is two pieces end to end: what the home keeps from the inside,
     * then [sold], what leaves it, out to the tick's end.
     */
    private fun ticks(chart: ChartContext, g: DialGeometry, action: PlanDial.Battery, lit: Boolean, sold: Boolean = false): Path {
        val path = Path()
        for (i in dial.window) {
            if (dial.quarters[i].battery != action) continue
            val reach = dial.reach(i) ?: continue
            val mid = dial.quarters[i].startMs + PlanDial.QUARTER_MS / 2
            if ((this.lit?.contains(mid) ?: false) != lit) continue
            val length = max(g.unit * 1.2, (g.rim - g.inner) * reach)
            val kept = length * (1 - dial.soldShare(i))
            val from = if (sold) g.inner + kept else g.inner
            val piece = if (sold) length - kept else kept
            if (piece <= 0) continue
            g.tick(chart, path, dial.angle(quarter = i), from, piece, g.tickWidth)
        }
        return path
    }

    /** Quarters in which the battery waits, or the plan says nothing: a short stub, so the turn keeps its shape. */
    private fun stubs(chart: ChartContext, g: DialGeometry): Path {
        val path = Path()
        for (i in dial.window) {
            if (dial.reach(i) != null || i % 2 != 0) continue
            g.tick(chart, path, dial.angle(quarter = i), g.inner, g.unit * 0.6, g.tickWidth * 0.8)
        }
        return path
    }

    /** The car's charging: a dotted arc inside the ticks, a dot every other quarter. */
    private fun carDots(chart: ChartContext, g: DialGeometry): Path {
        val path = Path()
        for (i in dial.window) {
            if (!dial.quarters[i].car || i % 2 != 0) continue
            val c = g.point(dial.angle(quarter = i), g.carRadius)
            path.addOval(chart.rect(c.x - g.dot / 2, c.y - g.dot / 2, g.dot, g.dot))
        }
        return path
    }

    /**
     * The sun as the forecast's area: from the rim in, as deep as the watts
     * it expects against the most it expects (half the ticks' room at
     * most), from now or sunrise to sunset, smooth, with a dashed edge. In
     * the dark it is warm: a still blur of its own colour under it, never
     * moving, so it never reads as live. Light and Reduce Transparency have
     * none.
     */
    private fun DrawScope.drawSunArea(chart: ChartContext, g: DialGeometry, plan: Float) {
        val p = chart.palette
        val (area, edge) = sunShape(chart, g)
        if (!grey && chart.dark && !reduceTransparency) {
            // The iPhone blurs a fill; a soft stroke round the area and the
            // area itself give the same still warmth in one pass.
            val glow = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = p.solar.copy(alpha = 0.3f).toArgb()
                maskFilter = android.graphics.BlurMaskFilter(chart.f(max(2.0, g.side * 0.014)), android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            drawContext.canvas.nativeCanvas.drawPath(area.asAndroidPath(), glow)
        }
        drawPath(area, if (grey) p.ink3.copy(alpha = 0.2f) else p.solar.copy(alpha = 0.2f * plan))
        drawPath(edge, if (grey) p.ink3 else p.solar.copy(alpha = plan), style = Stroke(chart.f(1.5), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = g.sunDash(chart)))
    }

    /** One area and one edge for each run of sun on the face, clear of the seam. */
    internal fun sunShape(chart: ChartContext, g: DialGeometry): Pair<Path, Path> {
        val area = Path()
        val edge = Path()
        val depth = (g.rim - g.inner) * 0.5
        val window = dial.window
        var i = window.first
        while (i <= window.last) {
            if (dial.sunReach(i) == null) {
                i += 1
                continue
            }
            var j = i
            while (j + 1 <= window.last && dial.sunReach(j + 1) != null) j += 1
            val a0 = max(dial.along(max(dial.grid.startMs(i), dial.nowMs)), DialGeometry.GAP)
            var a1 = dial.along(dial.grid.endMs(j))
            if (a1 <= a0) a1 = 2 * PI
            a1 = min(a1, 2 * PI - DialGeometry.GAP)
            // Sunrise and sunset taper to the rim. Where the sun is already
            // up at now or at the face's start, or still up at its end, the
            // area stops square.
            fun at(a: Double, k: Int): CGPoint = g.point(dial.seam + a, g.rim - depth * (dial.sunReach(k) ?: 0.0))
            val points = ArrayList<CGPoint>()
            points.add(g.point(dial.seam + a0, g.rim))
            if (i == window.first) points.add(at(a0, i))
            for (k in i..j) points.add(at(min(max(dial.along(dial.grid.startMs(k) + PlanDial.QUARTER_MS / 2), a0), a1), k))
            if (j == window.last) points.add(at(a1, j))
            points.add(g.point(dial.seam + a1, g.rim))
            val profile = smooth(chart, points)
            edge.addPath(profile)
            val run = Path().apply { addPath(profile) }
            // Back along the rim to where it began.
            val steps = max(2, ((a1 - a0) / (PI / 180)).toInt())
            for (s in 1..steps) {
                val pt = g.point(dial.seam + a1 - (a1 - a0) * s / steps, g.rim)
                run.lineTo(chart.f(pt.x), chart.f(pt.y))
            }
            run.close()
            area.addPath(run)
            i = j + 1
        }
        return area to edge
    }

    /** Through the points with no corners: a curve to each midpoint, the point between as its control. */
    private fun smooth(chart: ChartContext, p: List<CGPoint>): Path {
        val path = Path()
        val first = p.firstOrNull() ?: return path
        path.moveTo(chart.f(first.x), chart.f(first.y))
        if (p.size <= 3) {
            p.drop(1).forEach { path.lineTo(chart.f(it.x), chart.f(it.y)) }
            return path
        }
        // The first and last legs are straight, so a square end stays square.
        path.lineTo(chart.f(p[1].x), chart.f(p[1].y))
        for (k in 1 until p.size - 2) {
            val midX = (p[k].x + p[k + 1].x) / 2
            val midY = (p[k].y + p[k + 1].y) / 2
            path.quadraticTo(chart.f(p[k].x), chart.f(p[k].y), chart.f(midX), chart.f(midY))
        }
        path.lineTo(chart.f(p[p.size - 2].x), chart.f(p[p.size - 2].y))
        path.lineTo(chart.f(p[p.size - 1].x), chart.f(p[p.size - 1].y))
        return path
    }

    /**
     * The whole hours of the turn just outside the rim, in the terminal's
     * mono, where a clock has them: "18" straight down. The three, six,
     * nine and twelve o'clock places a step stronger.
     */
    private fun DrawScope.drawHours(chart: ChartContext, g: DialGeometry) {
        val p = chart.palette
        for (h in dial.hours) {
            val k = h.angle / (PI / 2)
            val onQuarter = kotlin.math.abs(k - k.roundToInt()) < 0.01
            val label = chart.label(h.label, g.label, if (onQuarter) FontWeight.SemiBold else FontWeight.Normal, if (onQuarter) p.ink2 else p.ink3)
            val at = g.point(h.angle, g.labelRadius)
            chart.draw(this, label, at.x, at.y, LabelAnchor.CENTER)
        }
    }

    /**
     * "TOMORROW" round the rim, between two hours beside tomorrow's sun, in
     * the sun's colour: the one word that tells it from the sun that has
     * just been.
     */
    private fun DrawScope.drawSunDay(chart: ChartContext, g: DialGeometry, plan: Float) {
        val angle = dial.sunTomorrowAngle ?: return
        val word = dial.tomorrowWord
        val size = g.label * 0.8
        // On the lower half the word runs the other way round, or it would
        // stand on its head.
        val lower = angle > PI / 2 && angle < 3 * PI / 2
        val pitch = size * 0.68 / g.labelRadius * (if (lower) -1 else 1)
        for (k in word.indices) {
            val a = angle + (k - (word.length - 1) / 2.0) * pitch
            val at = g.point(a, g.labelRadius)
            val letter = chart.label(word[k].toString(), size, FontWeight.SemiBold, chart.palette.solar.copy(alpha = plan))
            rotate(degrees = ((if (lower) a + PI else a) * 180 / PI).toFloat(), pivot = chart.at(at.x, at.y)) {
                chart.draw(this, letter, at.x, at.y, LabelAnchor.CENTER)
            }
        }
    }

    /** The level each car charges toward, at the end of its dotted arc. */
    private fun DrawScope.drawCarGoals(chart: ChartContext, g: DialGeometry) {
        for (i in dial.window) {
            val goal = dial.quarters[i].carGoalPct ?: continue
            val label = chart.label("${goal.roundHalfAway()} %", g.label * 0.9, FontWeight.Medium, if (grey) chart.palette.ink3 else chart.palette.car)
            val at = g.point(dial.angle(quarter = i), g.carRadius - g.label * 1.3)
            chart.draw(this, label, at.x, at.y, LabelAnchor.CENTER)
        }
    }
}

private fun Double.roundHalfAway(): Long = roundedHalfUp().toLong()


/**
 * The dial's hand, and the lock-on on the quarter a finger chose. Apart
 * from the face, so moving it redraws only this. The hand springs back to
 * now along the day, never across the seam, when the finger lifts.
 */
@Composable
public fun PlanDialHand(dial: PlanDial, selected: Int?, modifier: Modifier = Modifier, size: PlanDialSize = PlanDialSize.APP, reduceMotion: Boolean = false) {
    val chart = rememberChartContext()
    val target = run {
        var a = dial.handAngle(selected) - dial.seam
        if (a < 0) a += 2 * PI
        a.toFloat()
    }
    val along = remember { Animatable(target) }
    LaunchedEffect(target, selected == null) {
        if (selected != null || reduceMotion) along.snapTo(target) else along.animateTo(target, Theme.spring())
    }
    Canvas(modifier) {
        val pts = chart.size(this)
        val g = DialGeometry(min(pts.width, pts.height), size)
        val p = chart.palette
        if (size == PlanDialSize.APP && selected != null && selected > 0) {
            val a = dial.angle(quarter = selected)
            val tick = chart.scratch(4)
            g.tick(chart, tick, a, g.inner - g.unit * 0.8, g.rim - g.inner + g.unit * 0.8, g.tickWidth * 1.6)
            drawPath(tick, p.ink)
            val bracket = LockOn.brackets(g.point(a, g.rim - g.unit), half = g.unit * 1.6, arm = g.unit * 0.8).toPath(chart.density, chart.scratch(5))
            drawPath(bracket, p.ink, style = Stroke(chart.f(1.0), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // From inside the ticks to just past the rim, through the seam's
        // gap while it points at now.
        val a = dial.seam + along.value
        val from = g.inner - g.unit * 1.2
        val to = g.rim + (if (size == PlanDialSize.APP) 3 else 1)
        drawLine(
            p.ink, g.offset(chart, a, from), g.offset(chart, a, to),
            strokeWidth = chart.f(if (size == PlanDialSize.APP) 1.5 else 1.2), cap = StrokeCap.Round,
        )
    }
}

/** Where things sit on a dial [side] points across. */
public data class DialGeometry(val side: Double, val size: PlanDialSize) {
    val centre: CGPoint get() = CGPoint(side / 2, side / 2)

    /** The outer edge of the longest tick, and the sun's arc. */
    val rim: Double get() = side / 2 - (if (size == PlanDialSize.APP) 13.0 else 1.5)

    /** The hours sit just outside the rim, clear of the sun's arc. */
    val labelRadius: Double get() = side / 2 - 5.5

    /** Where every tick starts. */
    val inner: Double get() = rim * (if (size == PlanDialSize.APP) 0.62 else 0.56)

    /** An eighth of a tick's room: the stub, the hand's overhang and the car's arc are measured in it. */
    val unit: Double get() = (rim - inner) / 8
    val tickWidth: Double get() = max(0.9, side * (if (size == PlanDialSize.APP) 0.0085 else 0.012))
    val carRadius: Double get() = inner - unit * (if (size == PlanDialSize.APP) 1.6 else 1.4)
    val dot: Double get() = max(1.4, side * 0.012)
    val sunWidth: Double get() = if (size == PlanDialSize.APP) 2.0 else max(1.2, side * 0.015)

    /** The hours' and the car goal's mono size. */
    val label: Double get() = max(9.0, (side * 0.03).roundedHalfUp())

    /** The forecast's dash: short enough to read as a guess at any size. */
    internal fun sunDash(chart: ChartContext): PathEffect {
        val on = if (size == PlanDialSize.APP) 4.0 else max(1.5, side * 0.02)
        val off = if (size == PlanDialSize.APP) 3.0 else max(1.2, side * 0.016)
        return PathEffect.dashPathEffect(floatArrayOf(chart.f(on), chart.f(off)))
    }

    /** A point [r] from the centre, [a] radians clockwise from the top. */
    public fun point(a: Double, r: Double): CGPoint = CGPoint(centre.x + r * sin(a), centre.y - r * cos(a))

    internal fun offset(chart: ChartContext, a: Double, r: Double): Offset {
        val pt = point(a, r)
        return chart.at(pt.x, pt.y)
    }

    /** An arc clockwise from [a] to [b], as short straight steps. */
    internal fun arc(chart: ChartContext, a: Double, b: Double, r: Double): Path {
        val path = Path()
        if (b <= a) return path
        val steps = max(2, ((b - a) / (PI / 180)).toInt())
        val start = point(a, r)
        path.moveTo(chart.f(start.x), chart.f(start.y))
        for (k in 1..steps) {
            val pt = point(a + (b - a) * k / steps, r)
            path.lineTo(chart.f(pt.x), chart.f(pt.y))
        }
        return path
    }

    /** A tick as a thin quad along the radius, added to [into]. */
    internal fun tick(chart: ChartContext, into: Path, a: Double, r0: Double, length: Double, width: Double) {
        val half = width / 2
        val nx = cos(a) * half
        val ny = sin(a) * half
        val p0 = point(a, r0)
        val p1 = point(a, r0 + length)
        into.moveTo(chart.f(p0.x - nx), chart.f(p0.y - ny))
        into.lineTo(chart.f(p1.x - nx), chart.f(p1.y - ny))
        into.lineTo(chart.f(p1.x + nx), chart.f(p1.y + ny))
        into.lineTo(chart.f(p0.x + nx), chart.f(p0.y + ny))
        into.close()
    }

    public companion object {
        /** Half the seam's gap: 1° each side of where +12 h meets now. */
        public const val GAP: Double = PI / 180
    }
}
