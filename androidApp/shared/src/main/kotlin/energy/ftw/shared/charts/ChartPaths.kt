package energy.ftw.shared.charts

import energy.ftw.shared.rounded
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A path as plain values in screen points, so it can be made off the main
 * thread, kept in a geometry value and tested. It is a list of commands:
 * move, line, quad, curve and close, as CoreGraphics takes them.
 *
 * The Compose layer turns it into a `Path` one command at a time, each
 * point times the density for pixels: `Move` is `moveTo`, `Line` is
 * `lineTo`, `Quad` is `quadraticTo(control, to)`, `Curve` is
 * `cubicTo(control1, control2, to)` and `Close` is `close()`.
 */
public data class ChartPath(val elements: List<Element> = emptyList()) {
    /** One command. */
    public sealed interface Element {
        /** Starts a subpath at [to]. */
        public data class Move(val to: CGPoint) : Element

        /** A straight line to [to]. */
        public data class Line(val to: CGPoint) : Element

        /** A quadratic curve to [to] through [control]. */
        public data class Quad(val to: CGPoint, val control: CGPoint) : Element

        /** A cubic curve to [to] with two controls. */
        public data class Curve(val to: CGPoint, val control1: CGPoint, val control2: CGPoint) : Element

        /** Closes the subpath back to its start. */
        public data object Close : Element
    }

    public val isEmpty: Boolean get() = elements.isEmpty()

    /** This path, then [other]. */
    public operator fun plus(other: ChartPath): ChartPath = ChartPath(elements + other.elements)

    /**
     * Points along the path, each curve cut into [steps] straight pieces.
     * For tests and hit checks, not for drawing.
     */
    internal fun flattened(steps: Int = 24): List<CGPoint> {
        val out = ArrayList<CGPoint>()
        var at = CGPoint.zero
        var start = CGPoint.zero
        for (e in elements) {
            when (e) {
                is Element.Move -> {
                    at = e.to
                    start = e.to
                    out.add(e.to)
                }
                is Element.Line -> {
                    at = e.to
                    out.add(e.to)
                }
                is Element.Quad -> {
                    val c = e.control
                    for (k in 1..steps) {
                        val s = k.toDouble() / steps
                        val r = 1 - s
                        out.add(CGPoint(r * r * at.x + 2 * r * s * c.x + s * s * e.to.x, r * r * at.y + 2 * r * s * c.y + s * s * e.to.y))
                    }
                    at = e.to
                }
                is Element.Curve -> {
                    val c1 = e.control1
                    val c2 = e.control2
                    for (k in 1..steps) {
                        val s = k.toDouble() / steps
                        val r = 1 - s
                        val a = r * r * r
                        val b = 3 * r * r * s
                        val c = 3 * r * s * s
                        val d = s * s * s
                        out.add(CGPoint(a * at.x + b * c1.x + c * c2.x + d * e.to.x, a * at.y + b * c1.y + c * c2.y + d * e.to.y))
                    }
                    at = e.to
                }
                Element.Close -> {
                    at = start
                    out.add(start)
                }
            }
        }
        return out
    }

    /**
     * The same path walked backwards: the last point first, each curve
     * with its controls swapped, so it draws the same shape the other way.
     * A subpath that was closed stays closed.
     */
    public fun reversed(): ChartPath {
        val subpaths = ArrayList<List<Element>>()
        var start = CGPoint.zero
        var at = CGPoint.zero
        val segments = ArrayList<Pair<CGPoint, Element>>()
        var open = false
        var closed = false
        fun flush() {
            if (!open) return
            val sub = ArrayList<Element>()
            sub.add(Element.Move(at))
            for ((from, e) in segments.asReversed()) {
                when (e) {
                    is Element.Line -> sub.add(Element.Line(from))
                    is Element.Quad -> sub.add(Element.Quad(from, e.control))
                    is Element.Curve -> sub.add(Element.Curve(from, e.control2, e.control1))
                    is Element.Move, Element.Close -> {}
                }
            }
            if (closed) sub.add(Element.Close)
            subpaths.add(sub)
            segments.clear()
            open = false
            closed = false
        }
        for (e in elements) {
            when (e) {
                is Element.Move -> {
                    flush()
                    start = e.to
                    at = e.to
                    open = true
                }
                is Element.Line -> {
                    segments.add(at to e)
                    at = e.to
                }
                is Element.Quad -> {
                    segments.add(at to e)
                    at = e.to
                }
                is Element.Curve -> {
                    segments.add(at to e)
                    at = e.to
                }
                Element.Close -> {
                    closed = true
                    if (at != start) segments.add(at to Element.Line(start))
                    at = start
                }
            }
        }
        flush()
        return ChartPath(subpaths.asReversed().flatten())
    }

    /** One slot of a stepped line, in screen points. */
    public data class Step(val x0: Double, val x1: Double, val y: Double)

    /**
     * Builds a path command by command, as the iPhone's mutating methods
     * on a `var` path do. The path it builds is a value.
     */
    public class Builder(start: ChartPath = ChartPath()) {
        private val out = ArrayList<Element>(start.elements)

        /** The commands so far. */
        public val elements: List<Element> get() = out

        public val count: Int get() = out.size

        public fun add(e: Element) {
            out.add(e)
        }

        public fun addAll(es: Iterable<Element>) {
            out.addAll(es)
        }

        public fun addAll(path: ChartPath) {
            out.addAll(path.elements)
        }

        public fun build(): ChartPath = ChartPath(out.toList())

        /**
         * One run as a smooth curve that invents nothing: Steffen's
         * monotone cubic. Between two points the curve stays between their
         * values, an extreme sits only on a data point, and a flat stretch
         * on either side of a step gives the step level shoulders. [pts]
         * run left to right; a gap is two runs, so it stays a break. A
         * lone point is a line of no length, which a round cap draws as a
         * dot.
         */
        public fun addMonotone(pts: List<CGPoint>) {
            val first = pts.firstOrNull() ?: return
            out.add(Element.Move(first))
            val n = pts.size
            if (n <= 1) {
                out.add(Element.Line(first))
                return
            }
            out.ensureCapacity(out.size + n)
            val h = DoubleArray(n - 1)
            val s = DoubleArray(n - 1)
            for (i in 0 until n - 1) {
                h[i] = max(pts[i + 1].x - pts[i].x, 1e-6)
                s[i] = (pts[i + 1].y - pts[i].y) / h[i]
            }
            val m = DoubleArray(n)
            m[0] = s[0]
            m[n - 1] = s[n - 2]
            if (n > 2) {
                for (i in 1 until n - 1) {
                    val p = (s[i - 1] * h[i] + s[i] * h[i - 1]) / (h[i - 1] + h[i])
                    val sign = (if (s[i - 1] > 0) 1.0 else if (s[i - 1] < 0) -1.0 else 0.0) + (if (s[i] > 0) 1.0 else if (s[i] < 0) -1.0 else 0.0)
                    m[i] = sign * min(min(abs(s[i - 1]), abs(s[i])), 0.5 * abs(p))
                }
            }
            for (i in 0 until n - 1) {
                val third = h[i] / 3
                out.add(
                    Element.Curve(
                        pts[i + 1],
                        control1 = CGPoint(pts[i].x + third, pts[i].y + m[i] * third),
                        control2 = CGPoint(pts[i + 1].x - third, pts[i + 1].y - m[i + 1] * third),
                    ),
                )
            }
        }

        /**
         * The same curve closed on [baseline], so the body and the line
         * always agree. A signed series fills it twice, clipped above and
         * below zero.
         */
        public fun addMonotoneBody(pts: List<CGPoint>, baseline: Double) {
            if (pts.size <= 1) return
            val first = pts.first()
            val last = pts.last()
            addMonotone(pts)
            out.add(Element.Line(CGPoint(last.x, baseline)))
            out.add(Element.Line(CGPoint(first.x, baseline)))
            out.add(Element.Close)
        }

        /**
         * A band between two curves at the same x: Steffen through [highs]
         * left to right, then back along Steffen through [lows], closed.
         * Each edge is exactly the monotone curve of its own points, so the
         * band invents no swing. Both run left to right and have the same
         * count; fewer than two points draw nothing.
         */
        public fun addBand(highs: List<CGPoint>, lows: List<CGPoint>) {
            if (highs.size <= 1 || lows.size != highs.size) return
            val last = lows.last()
            addMonotone(highs)
            out.add(Element.Line(last))
            out.addAll(ChartPaths.monotone(lows).reversed().elements.drop(1))
            out.add(Element.Close)
        }

        /**
         * A polyline with its corners rounded. A corner's arc is cut no
         * deeper than [maxShift] from its point, starts no further out than
         * half of either segment, and is no rounder than a circle of
         * [maxRadius]. The arc stays inside the corner, so it can trim an
         * extreme but never add one or go past one.
         */
        public fun addRoundedPolyline(pts: List<CGPoint>, maxRadius: Double = 5.0, maxShift: Double = 0.5) {
            val first = pts.firstOrNull() ?: return
            out.add(Element.Move(first))
            val n = pts.size
            if (n <= 1) return
            out.ensureCapacity(out.size + 2 * n)
            if (n > 2) {
                for (i in 1 until n - 1) {
                    val p = pts[i - 1]
                    val v = pts[i]
                    val q = pts[i + 1]
                    val ax = p.x - v.x
                    val ay = p.y - v.y
                    val bx = q.x - v.x
                    val by = q.y - v.y
                    val la = sqrt(ax * ax + ay * ay)
                    val lb = sqrt(bx * bx + by * by)
                    if (!(la > 0 && lb > 0)) {
                        out.add(Element.Line(v))
                        continue
                    }
                    // θ is the angle inside the corner; the line turns by π − θ.
                    val cosInside = min(max((ax * bx + ay * by) / (la * lb), -1.0), 1.0)
                    val sinHalfTurn = sqrt((1 + cosInside) / 2)
                    val cosHalfTurn = sqrt((1 - cosInside) / 2)
                    if (!(sinHalfTurn > 1e-6)) {
                        out.add(Element.Line(v))
                        continue
                    }
                    // A quad with its control on the corner passes the corner
                    // at t·sin(turn/2)/2: that sets the shift cap.
                    var t = min(min(la / 2, lb / 2), 2 * maxShift / sinHalfTurn)
                    if (cosHalfTurn > 1e-9) t = min(t, maxRadius * sinHalfTurn / cosHalfTurn)
                    if (!(t > 1e-6)) {
                        out.add(Element.Line(v))
                        continue
                    }
                    out.add(Element.Line(CGPoint(v.x + ax / la * t, v.y + ay / la * t)))
                    out.add(Element.Quad(CGPoint(v.x + bx / lb * t, v.y + by / lb * t), control = v))
                }
            }
            out.add(Element.Line(pts[n - 1]))
        }

        /**
         * A value per slot, constant across it (prices, the plan), as steps
         * with rounded corners. A corner's radius is at most [radius], half
         * a slot and half the rise, so a step still reads as a step and no
         * part of the line sits between two slots' values except the riser.
         * A gap between slots breaks the line.
         */
        public fun addRoundedSteps(steps: List<Step>, radius: Double = 3.0) {
            var drawing = false
            for ((i, s) in steps.withIndex()) {
                if (!drawing) {
                    out.add(Element.Move(CGPoint(s.x0, s.y)))
                    drawing = true
                }
                val next = if (i + 1 < steps.size) steps[i + 1] else null
                if (next == null || !(next.x0 - s.x1 <= 0.5)) {
                    out.add(Element.Line(CGPoint(s.x1, s.y)))
                    drawing = false
                    continue
                }
                val rise = next.y - s.y
                val r = min(min(radius, (s.x1 - s.x0) / 2), min((next.x1 - next.x0) / 2, abs(rise) / 2))
                if (!(r > 0)) {
                    out.add(Element.Line(CGPoint(s.x1, s.y)))
                    continue
                }
                val dir = if (rise > 0) 1.0 else -1.0
                out.add(Element.Line(CGPoint(s.x1 - r, s.y)))
                out.add(Element.Quad(CGPoint(s.x1, s.y + dir * r), control = CGPoint(s.x1, s.y)))
                out.add(Element.Line(CGPoint(s.x1, next.y - dir * r)))
                out.add(Element.Quad(CGPoint(s.x1 + r, next.y), control = CGPoint(s.x1, next.y)))
            }
        }
    }

    public companion object {
        /** A path made by [block] on a fresh builder. */
        public inline fun build(block: Builder.() -> Unit): ChartPath = Builder().apply(block).build()
    }
}

/** The paths the charts draw, made whole. */
public object ChartPaths {
    public fun monotone(pts: List<CGPoint>): ChartPath = ChartPath.build { addMonotone(pts) }

    public fun roundedPolyline(pts: List<CGPoint>, maxRadius: Double = 5.0, maxShift: Double = 0.5): ChartPath =
        ChartPath.build { addRoundedPolyline(pts, maxRadius, maxShift) }

    public fun roundedSteps(steps: List<ChartPath.Step>, radius: Double = 3.0): ChartPath = ChartPath.build { addRoundedSteps(steps, radius) }

    /**
     * The live trace: simplified, then rounded, with half of the 0.5 pt
     * budget for each step, so no sample ends up more than 0.5 pt from the
     * line drawn through it.
     */
    public fun trace(pts: List<CGPoint>, maxRadius: Double = 5.0): ChartPath =
        roundedPolyline(simplify(pts, epsilon = 0.25), maxRadius = maxRadius, maxShift = 0.25)

    /**
     * Ramer–Douglas–Peucker: drops every point that lies within [epsilon]
     * of the line kept through its neighbours. Every point of [pts] stays
     * within [epsilon] of the result, and the ends are kept.
     */
    public fun simplify(pts: List<CGPoint>, epsilon: Double = 0.5): List<CGPoint> {
        val n = pts.size
        if (n <= 2) return pts
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val e2 = epsilon * epsilon
        val stack = ArrayList<Pair<Int, Int>>()
        stack.add(0 to n - 1)
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeAt(stack.size - 1)
            if (b - a <= 1) continue
            val pa = pts[a]
            val dx = pts[b].x - pa.x
            val dy = pts[b].y - pa.y
            val len2 = dx * dx + dy * dy
            var worst = -1.0
            var at = a
            for (i in a + 1 until b) {
                val p = pts[i]
                var t = 0.0
                if (len2 > 0) {
                    t = ((p.x - pa.x) * dx + (p.y - pa.y) * dy) / len2
                    t = if (t < 0) 0.0 else if (t > 1) 1.0 else t
                }
                val ex = pa.x + t * dx - p.x
                val ey = pa.y + t * dy - p.y
                val d = ex * ex + ey * ey
                if (d > worst) {
                    worst = d
                    at = i
                }
            }
            if (worst > e2) {
                keep[at] = true
                stack.add(a to at)
                stack.add(at to b)
            }
        }
        val out = ArrayList<CGPoint>(n)
        for (i in 0 until n) if (keep[i]) out.add(pts[i])
        return out
    }

    /** The square of the distance from [p] to the segment [a]–[b]. */
    internal fun distance2(p: CGPoint, a: CGPoint, b: CGPoint): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        var t = 0.0
        if (len2 > 0) t = min(max(((p.x - a.x) * dx + (p.y - a.y) * dy) / len2, 0.0), 1.0)
        val x = a.x + t * dx - p.x
        val y = a.y + t * dy - p.y
        return x * x + y * y
    }

    /**
     * Slots with equal values merged into one shape each, from the
     * baseline to the value, with every edge on a device pixel and a gap
     * of [gapPx] device pixels after each shape, so neighbours never blur
     * into one another or leave a seam inside a run. A slot with no value
     * or a zero value draws nothing.
     */
    public fun runs(values: List<Double?>, grid: SlotGrid, width: Double, map: YMap, scale: Double, maxRadius: Double, gapPx: Double = 1.0): List<BarRun> {
        val sc = max(scale, 1.0)
        fun snap(v: Double): Double = (v * sc).rounded() / sc
        val base = snap(map.baseline)
        val out = ArrayList<BarRun>()
        var i = 0
        val n = min(values.size, grid.count)
        while (i < n) {
            val v = values[i]
            if (v == null || v == 0.0) {
                i += 1
                continue
            }
            var j = i + 1
            while (j < n && values[j]?.let { it == v } == true) j += 1
            val x0 = snap(max(0.0, grid.x(atMs = grid.startMs(i), width = width)))
            val x1 = snap(min(width, grid.x(atMs = grid.endMs(j - 1), width = width))) - gapPx / sc
            val y = snap(map.y(v))
            val rect = CGRect(x = x0, y = min(y, base), width = x1 - x0, height = abs(y - base))
            if (rect.width > 0 && rect.height > 0) {
                out.add(BarRun(first = i, count = j - i, value = v, rect = rect, radius = min(min(maxRadius, rect.width / 2), rect.height)))
            }
            i = j
        }
        return out
    }
}

/** Equal neighbouring slots drawn as one shape. */
public data class BarRun(
    val first: Int,
    val count: Int,
    val value: Double,
    /** Snapped to device pixels, the gap already taken off its right side. */
    val rect: CGRect,
    /** For the corners away from the baseline. */
    val radius: Double,
)
