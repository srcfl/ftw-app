package energy.ftw.charts

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import energy.ftw.shared.charts.YDomain
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * The material every power trace is drawn in, live or past: the band, the
 * body, the line and its glow, and how a change of data moves. One place,
 * so a viewer who goes from Live to Today sees the time change and
 * nothing else.
 *
 * The drawing calls take a scope already moved to the plot's corner, in
 * pixels, and split it at [baseline]: what lies above zero takes the
 * look's `up`, what lies below its `down`.
 */
public object TraceInk {
    /** The line's width, in points. */
    public const val LINE: Double = 2.5

    /** A glow pass: as wide as this times the line and as strong as [alpha], with no blur. */
    public data class Glow(val width: Double, val alpha: Double)

    /** The glow: two strokes under the line. */
    public val glowWide: Glow = Glow(2.8, 0.12)
    public val glowNear: Glow = Glow(1.8, 0.25)

    /** A second series on the same chart: thinner, under the node's own. */
    public const val OTHER_LINE: Double = 2.0

    /** A new value slides in over this long, in seconds. */
    public const val SLIDE: Double = 0.25

    /** A new scale, a series coming or going, moves as one spring over this, in seconds. */
    public const val SPRING: Double = 0.35

    /** A critically damped ease from 0 to 1 over [duration]. */
    public fun ease(elapsed: Double, duration: Double): Double {
        if (!(elapsed < duration)) return 1.0
        val w = 6.0 / duration
        val t = max(0.0, elapsed)
        return min(1.0, 1 - (1 + w * t) * exp(-w * t))
    }

    /**
     * Glow means live: only while the reading is live and only in the
     * dark. Android has no Reduce Transparency to drop it further.
     */
    public fun glows(live: Boolean, dark: Boolean): Boolean = live && dark

    /**
     * The palette's roles and whether the reading is live, as the passes a
     * line is drawn in: the two glows under it while it glows, then the
     * line itself. A trace that is not live is ink and never glows; one
     * that [keepsColour] (a stored mean, which is measured, not live)
     * keeps its colour and still never glows. Light mode has no glow.
     * [strength] dims the glow as live decays.
     */
    public fun strokes(
        look: TraceLook,
        isLive: Boolean,
        dark: Boolean,
        ink: Color,
        width: Double = LINE,
        opacity: Double = 1.0,
        keepsColour: Boolean = false,
        strength: Double = 1.0,
    ): TraceStrokes {
        val up = if (isLive || keepsColour) look.up else ink
        val down = if (isLive || keepsColour) look.down else ink
        fun passes(color: Color): List<TraceStrokes.Pass> {
            val line = TraceStrokes.Pass(color.copy(alpha = (color.alpha * opacity).toFloat()), width)
            if (!glows(isLive, dark) || strength <= 0) return listOf(line)
            return listOf(glowWide, glowNear).map { TraceStrokes.Pass(color.copy(alpha = (color.alpha * it.alpha * strength).toFloat()), width * it.width) } + line
        }
        return TraceStrokes(up = passes(up), down = passes(down))
    }

    /** How far the readings swung, under everything, in each direction's colour. */
    public fun DrawScope.band(chart: ChartContext, band: Path, look: TraceLook, baseline: Float) {
        val a = if (chart.dark) 0.14f else 0.10f
        sides(baseline, look.up, look.down) { color -> drawPath(band, color.copy(alpha = color.alpha * a)) }
    }

    /**
     * The body: one gradient from nothing at zero to the scale's edge, in
     * each direction's colour, or in ink at half strength. [height] is the
     * plot's, in pixels.
     */
    public fun DrawScope.body(chart: ChartContext, body: Path, look: TraceLook, baseline: Float, height: Float, ink: Boolean = false) {
        val peak = if (chart.dark) 0.30f else 0.18f
        val top = if (ink) peak * 0.5f else peak
        clipRect(-FAR, -FAR, FAR, baseline) {
            val c = if (ink) chart.palette.ink else look.up
            drawPath(body, Brush.verticalGradient(listOf(c.copy(alpha = 0f), c.copy(alpha = c.alpha * top)), startY = baseline, endY = 0f))
        }
        clipRect(-FAR, baseline, FAR, FAR) {
            val c = if (ink) chart.palette.ink else look.down
            drawPath(body, Brush.verticalGradient(listOf(c.copy(alpha = 0f), c.copy(alpha = c.alpha * top)), startY = baseline, endY = height))
        }
    }

    /**
     * The line, each side of zero in its passes, the glow under it when
     * they carry one. [glowClip] limits the glow, say to the slot still
     * filling, as a span of x in pixels.
     */
    public fun DrawScope.line(chart: ChartContext, line: Path, strokes: TraceStrokes, baseline: Float, glowFromX: Float? = null) {
        clipRect(-FAR, -FAR, FAR, baseline) { passes(chart, line, strokes.up, glowFromX) }
        clipRect(-FAR, baseline, FAR, FAR) { passes(chart, line, strokes.down, glowFromX) }
    }

    private fun DrawScope.passes(chart: ChartContext, line: Path, passes: List<TraceStrokes.Pass>, glowFromX: Float?) {
        val last = passes.size - 1
        for (i in passes.indices) {
            val p = passes[i]
            val stroke = chart.stroke(p.width)
            if (i < last && glowFromX != null) {
                clipRect(glowFromX, -FAR, FAR, FAR) { drawPath(line, p.color, style = stroke) }
            } else {
                drawPath(line, p.color, style = stroke)
            }
        }
    }

    /** The dotted baseline: the box confirms nothing was there. One device pixel. */
    public fun DrawScope.dotted(chart: ChartContext, path: Path, opacity: Double = 1.0) {
        drawPath(path, chart.palette.ink.copy(alpha = (0.35 * opacity).toFloat()), style = chart.dotted)
    }

    /** Values on scale [a] to the same values on scale [b], in plot points. */
    public fun rescale(a: YDomain, b: YDomain, height: Double): Rescale {
        if (a == b || !(a.span > 0) || !(b.span > 0)) return Rescale.identity
        val aa = -height / a.span
        val ab = height * (a.upper / a.span)
        val ba = -height / b.span
        val bb = height * (b.upper / b.span)
        val d = ba / aa
        return Rescale(d = d, ty = bb - d * ab)
    }

    /** The scale on its way from [a] to [b]. */
    public fun between(a: YDomain, b: YDomain, k: Double): YDomain {
        if (a == b || !(k < 1)) return b
        return YDomain(lower = a.lower + (b.lower - a.lower) * k, upper = a.upper + (b.upper - a.upper) * k)
    }

    /** Draws above [baseline] in [up] and below it in [down]. */
    internal inline fun DrawScope.sides(baseline: Float, up: Color, down: Color, draw: DrawScope.(Color) -> Unit) {
        clipRect(-FAR, -FAR, FAR, baseline) { draw(up) }
        clipRect(-FAR, baseline, FAR, FAR) { draw(down) }
    }

    /** Far enough past any plot that a clip there cuts nothing. */
    internal const val FAR: Float = 100_000f
}

/** The passes of one line each side of zero, from [TraceInk.strokes]. */
@Immutable
public data class TraceStrokes(val up: List<Pass>, val down: List<Pass>) {
    /** One stroke: its colour with the alpha in it, and its width in points. */
    public data class Pass(val color: Color, val width: Double)

    public val glows: Boolean get() = up.size > 1
}

/**
 * A change of y scale in plot points, y' = d·y + ty: what CoreGraphics
 * writes as an affine transform with a = 1, b = c = tx = 0.
 */
public data class Rescale(val d: Double, val ty: Double) {
    public val isIdentity: Boolean get() = d == 1.0 && ty == 0.0

    public fun y(y: Double): Double = d * y + ty

    /** [source] in pixels at [density], rescaled into [into]; [source] itself when nothing moves. */
    public fun apply(source: Path, density: Float, into: Path, matrix: Matrix): Path {
        if (isIdentity) return source
        into.rewind()
        into.addPath(source)
        matrix.reset()
        matrix.values[Matrix.ScaleY] = d.toFloat()
        matrix.values[Matrix.TranslateY] = (ty * density).toFloat()
        into.transform(matrix)
        return into
    }

    public companion object {
        public val identity: Rescale = Rescale(1.0, 0.0)
    }
}
