package energy.ftw.charts

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartPath
import java.util.IdentityHashMap
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What a chart draws, as a value: equal values draw the same picture, so
 * the surface redraws only when its data changes, never under a finger.
 * Stable, so Compose compares two drawings with `equals` and skips an
 * equal one.
 */
@Stable
public interface ChartDrawing {
    public fun DrawScope.draw(chart: ChartContext)
}

/**
 * Where the plot sits inside a chart's frame, in points: room above for the
 * scrub tag, below for the time axis, and a gutter on the right for the
 * mono labels. The surface and the overlay take the same frame, so a
 * finger and a bar meet at the same x.
 */
@Immutable
public data class ChartFrame(
    val top: Double = 0.0,
    val bottom: Double = 0.0,
    val trailing: Double = 0.0,
    /** Room before the first slot, so a finger can reach it whole. */
    val leading: Double = 0.0,
) {
    public fun plot(size: CGSize): CGRect =
        CGRect(x = leading, y = top, width = max(0.0, size.width - leading - trailing), height = max(0.0, size.height - top - bottom))
}

/**
 * One chart's picture: a single surface that never sees the scrub. The
 * finger has its own small layer on top (`ScrubOverlay`), so a touch
 * redraws that and nothing here. It draws in a layer of its own, so a
 * neighbour that redraws every frame (a live trace) never makes it record
 * its paths again.
 */
@Composable
public fun ChartSurface(drawing: ChartDrawing, modifier: Modifier = Modifier) {
    val chart = rememberChartContext()
    Spacer(modifier.graphicsLayer().drawBehind { with(drawing) { draw(chart) } })
}

/** The context every chart on this screen draws with. */
@Composable
public fun rememberChartContext(): ChartContext {
    val palette = Theme.palette
    val dark = Theme.dark
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 48)
    return remember(palette, dark, density, measurer) { ChartContext(palette, dark, density.density, density.fontScale, measurer) }
}

/**
 * What a chart draws with, the twin of what SwiftUI's GraphicsContext
 * carries: the palette, whether it is dark, the density and the mono
 * labels. Geometry stays in points as `:shared` builds it; [f] and [at]
 * turn points into the pixels Compose draws in. The paths it hands out
 * are made once per path value and kept while that value is drawn, so a
 * frame that only moves the scale makes no new path.
 */
@Stable
public class ChartContext(
    public val palette: Palette,
    public val dark: Boolean,
    /** Pixels per point. */
    public val density: Float,
    public val fontScale: Float,
    private val measurer: TextMeasurer,
) {
    /** One device pixel, in points. */
    public val px: Double = 1.0 / max(density, 1f)

    private val textDensity = Density(density, fontScale)
    private val made = IdentityHashMap<ChartPath, Path>()
    private val scratch = Array(SCRATCH) { Path() }

    /** Points to pixels. */
    public fun f(v: Double): Float = (v * density).toFloat()

    /** A point in points, as an offset in pixels. */
    public fun at(x: Double, y: Double): Offset = Offset(f(x), f(y))

    /** A rect in points, as pixels. */
    public fun rect(x: Double, y: Double, width: Double, height: Double): Rect = Rect(f(x), f(y), f(x + width), f(y + height))

    /** A rect's size in points, as pixels. */
    public fun size(rect: CGRect): Size = Size(f(rect.width), f(rect.height))

    private val layerPaint = Paint()

    /** Draws [block] at [alpha] as one layer, as SwiftUI's context opacity does. */
    public fun faded(scope: DrawScope, alpha: Double, block: DrawScope.() -> Unit) {
        if (alpha >= 1.0) {
            scope.block()
            return
        }
        layerPaint.alpha = alpha.toFloat().coerceIn(0f, 1f)
        val canvas = scope.drawContext.canvas
        canvas.saveLayer(Rect(-TraceInk.FAR, -TraceInk.FAR, TraceInk.FAR, TraceInk.FAR), layerPaint)
        scope.block()
        canvas.restore()
    }

    /** The scope's size in points. */
    public fun size(scope: DrawScope): CGSize = CGSize(scope.size.width / density.toDouble(), scope.size.height / density.toDouble())

    /** [path] as a Compose path in pixels, made the first time it is drawn. */
    public fun path(path: ChartPath): Path {
        made[path]?.let { return it }
        if (made.size >= KEPT) made.clear()
        val out = path.toPath(density)
        made[path] = out
        return out
    }

    /** A path to draw a changed copy into: one of a few, reused each frame. */
    public fun scratch(i: Int): Path = scratch[i % SCRATCH].apply { rewind() }

    /** A matrix to move a path with, reused. */
    public val matrix: Matrix = Matrix()

    private val widths = DoubleArray(STROKES)
    private val strokeMade = arrayOfNulls<Stroke>(STROKES)
    private var strokeCount = 0

    /** A stroke [width] points wide with round caps and round joins, made once per width. */
    public fun stroke(width: Double): Stroke {
        for (i in 0 until strokeCount) if (widths[i] == width) return strokeMade[i]!!
        val out = Stroke(width = f(width), cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (strokeCount < STROKES) {
            widths[strokeCount] = width
            strokeMade[strokeCount] = out
            strokeCount += 1
        }
        return out
    }

    private fun dashed(width: Float, cap: StrokeCap, on: Double, off: Double): Stroke =
        Stroke(width = width, cap = cap, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(f(on), f(off))))

    /** One device pixel, square ends: zero, rules and the hatch. */
    public val hair: Stroke = Stroke(width = 1f, cap = StrokeCap.Butt, join = StrokeJoin.Round)

    /** One device pixel, round ends: the lock-on's rule. */
    public val hairRound: Stroke = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    /** One device pixel dotted 1 on, 3 off: a silence, and the scale's grid lines. */
    public val dotted: Stroke = dashed(1f, StrokeCap.Butt, 1.0, 3.0)

    /** A forecast or an estimate: 1.75 pt dashed 3 on, 4 off. */
    public val estimate: Stroke = dashed(f(1.75), StrokeCap.Round, 3.0, 4.0)

    /** The price view's grid: one pixel dashed 3 on, 3 off. */
    public val gridDashed: Stroke = dashed(1f, StrokeCap.Butt, 3.0, 3.0)

    /** The price view's midnights: one pixel dotted 1 on, 2 off. */
    public val dayDotted: Stroke = dashed(1f, StrokeCap.Butt, 1.0, 2.0)

    /** The price view's average: two pixels dotted 1 on, 3 off. */
    public val average: Stroke = dashed(2f, StrokeCap.Butt, 1.0, 3.0)

    /** A mono label at [size] points, laid out once per text and look. */
    public fun label(text: String, size: Double, weight: FontWeight = FontWeight.Normal, color: Color = palette.ink3): TextLayoutResult =
        measurer.measure(
            text,
            style = ChartText.style(size, weight, color, fontScale),
            overflow = TextOverflow.Clip,
            softWrap = false,
            maxLines = 1,
            constraints = Constraints(),
            density = textDensity,
        )

    /** A label's width in points. */
    public fun width(label: TextLayoutResult): Double = label.size.width / density.toDouble()

    /** A label's height in points. */
    public fun height(label: TextLayoutResult): Double = label.size.height / density.toDouble()

    /** Draws [label] with its [anchor] at ([x], [y]) in points. */
    public fun draw(scope: DrawScope, label: TextLayoutResult, x: Double, y: Double, anchor: LabelAnchor) {
        val w = label.size.width.toFloat()
        val h = label.size.height.toFloat()
        scope.drawText(label, topLeft = Offset(f(x) - w * anchor.fx, f(y) - h * anchor.fy))
    }

    private companion object {
        const val SCRATCH = 8
        const val KEPT = 256
        const val STROKES = 16
    }
}

/** Which point of a label sits on the spot it is drawn at. */
public enum class LabelAnchor(internal val fx: Float, internal val fy: Float) {
    LEADING(0f, 0.5f),
    TOP_LEADING(0f, 0f),
    BOTTOM_LEADING(0f, 1f),
    TOP(0.5f, 0f),
    BOTTOM(0.5f, 1f),
    CENTER(0.5f, 0.5f),
}

/** The mono labels of a chart, laid out inside its surface so they never reflow the layout. */
public object ChartText {
    /** A mono size scaled with the text, held at the most mono grows (Theme.mono). */
    public fun size(base: Double, fontScale: Float): Double = base * min(fontScale, Theme.MONO_MOST_SCALE)

    /** The style of a label [size] points tall. */
    public fun style(size: Double, weight: FontWeight, color: Color, fontScale: Float): TextStyle =
        TextStyle(color = color, fontSize = (size / fontScale).sp, fontFamily = FtwFonts.mono, fontWeight = weight, fontFeatureSettings = "tnum")
}

/** Where a [ChartPath]'s commands go: a Compose path, or a test's list. */
public interface PathSink {
    public fun moveTo(x: Float, y: Float)

    public fun lineTo(x: Float, y: Float)

    public fun quadraticTo(x1: Float, y1: Float, x2: Float, y2: Float)

    public fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float)

    public fun close()
}

/**
 * The path's commands in pixels at [density]: `Move` is `moveTo`, `Line`
 * is `lineTo`, `Quad` is `quadraticTo(control, to)`, `Curve` is
 * `cubicTo(control1, control2, to)` and `Close` is `close()`.
 */
public fun ChartPath.emit(density: Float, sink: PathSink) {
    val d = density.toDouble()
    fun p(v: Double): Float = (v * d).toFloat()
    for (e in elements) {
        when (e) {
            is ChartPath.Element.Move -> sink.moveTo(p(e.to.x), p(e.to.y))
            is ChartPath.Element.Line -> sink.lineTo(p(e.to.x), p(e.to.y))
            is ChartPath.Element.Quad -> sink.quadraticTo(p(e.control.x), p(e.control.y), p(e.to.x), p(e.to.y))
            is ChartPath.Element.Curve -> sink.cubicTo(p(e.control1.x), p(e.control1.y), p(e.control2.x), p(e.control2.y), p(e.to.x), p(e.to.y))
            ChartPath.Element.Close -> sink.close()
        }
    }
}

/** The path as a Compose path in pixels at [density], drawn into [into]. */
public fun ChartPath.toPath(density: Float, into: Path = Path()): Path {
    into.rewind()
    emit(density, ComposeSink(into))
    return into
}

private class ComposeSink(private val path: Path) : PathSink {
    override fun moveTo(x: Float, y: Float) = path.moveTo(x, y)

    override fun lineTo(x: Float, y: Float) = path.lineTo(x, y)

    override fun quadraticTo(x1: Float, y1: Float, x2: Float, y2: Float) = path.quadraticTo(x1, y1, x2, y2)

    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = path.cubicTo(x1, y1, x2, y2, x3, y3)

    override fun close() = path.close()
}

/** Swift's `rounded()`: to the nearest whole number, halves away from zero. */
internal fun Double.roundedHalfUp(): Double = if (this >= 0) floor(this + 0.5) else -floor(-this + 0.5)

/** A bar from zero: rounded at the end away from it, square on zero. */
internal fun ChartContext.bar(r: CGRect, radius: Double, up: Boolean): Path {
    val c = CornerRadius(f(radius))
    val rr = RoundRect(
        left = f(r.minX), top = f(r.minY), right = f(r.maxX), bottom = f(r.maxY),
        topLeftCornerRadius = if (up) c else CornerRadius.Zero, topRightCornerRadius = if (up) c else CornerRadius.Zero,
        bottomRightCornerRadius = if (up) CornerRadius.Zero else c, bottomLeftCornerRadius = if (up) CornerRadius.Zero else c,
    )
    return scratch(0).apply { addRoundRect(rr) }
}
