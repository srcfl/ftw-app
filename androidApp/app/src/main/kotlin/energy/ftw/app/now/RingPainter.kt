package energy.ftw.app.now

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.core.graphics.withRotation
import energy.ftw.kit.format.Flow
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.FlowPlan
import java.util.EnumMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** One node's arc as the ring draws it: what it shows, where, and its colour as sRGB ARGB. */
internal data class RingArcSpec(val target: Flow.BeamTarget, val spot: FlowPlan.Spot, val argb: Int)

/** The ring's size, in dp, and the screen's pixels per dp. */
internal data class RingSize(val radius: Double, val thickness: Double, val hub: Double, val px: Float)

/**
 * The ring's light, frame by frame: steps one [Flow.RingMotion] per arc and
 * turns each frame into strokes of soft light in three passes, the halo,
 * the near glow and the cores, as `FlowRing` on iPhone. Lengths are worked
 * in dp, as `:kit` gives them, and drawn in pixels.
 *
 * A frame keeps no objects: the motions, the paint, the strokes' arrays and
 * the chevron's path are made once and changed in place. The one thing
 * made per stroke is its platform gradient, since Android's shaders cannot
 * change once made; the halo and the near glow share one, as on iPhone.
 */
internal class RingPainter {
    private val motions = EnumMap<EnergyNode, Flow.RingMotion>(EnergyNode::class.java)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val oval = RectF()
    private val chevron = Path()
    private val colors = IntArray(STOPS + 2)
    private val positions = FloatArray(STOPS + 2)

    /** The wide halo, blurred most. */
    val halo = Strokes()

    /** The near glow, blurred less. */
    val near = Strokes()

    /** The arcs and the lines, sharp. */
    val cores = Strokes()
    private val chevrons = Chevrons()

    private var size = RingSize(0.0, 0.0, 0.0, 1f)

    /**
     * Steps every arc to [at] seconds and lays out this frame's strokes.
     * [reading] is when the newest reading came, in ms, NaN for none.
     * [still] is Reduce Motion; [running] whether frames come at the
     * display's rate. [ink2] is the colour an arc cools to.
     */
    fun frame(arcs: List<RingArcSpec>, reading: Double, at: Double, still: Boolean, running: Boolean, dark: Boolean, ink2: Int, ring: RingSize) {
        size = ring
        halo.clear()
        near.clear()
        cores.clear()
        chevrons.count = 0
        val r = ring.radius
        val th = ring.thickness
        // The way between the arcs and the home's circle, where the lines run.
        val outer = r - th / 2 - 4
        val inner = ring.hub / 2 + 4
        for (i in arcs.indices) {
            val arc = arcs[i]
            val m = motions.getOrPut(arc.target.node) { Flow.RingMotion(arc.target, if (reading.isNaN()) null else reading, at) }
            m.advance(arc.target, reading, at, reduceMotion = still, animating = running)
            val beam = m.beam
            val k = 1 - beam.frameIdle
            val half = FlowPlan.ringLitHalf(m.frameFill)
            if (k <= 0.01 || half <= 0) continue
            val light = min(1.0, beam.frameLight)
            // Light means live: the arc's colour while the box confirms it,
            // ink once it does not, crossing over as the phosphor ignites or
            // cools.
            val color = mix(ink2, arc.argb, light)
            val strength = Flow.ringStrength(arc.target.kw)
            val mid = FlowPlan.ringAngle(arc.spot)
            val from = mid - half
            val swellAt = if (m.frameSwells) m.frameSwell else Double.NaN
            val swellHalf = half * r * PI / 180
            val glows = dark && light > 0.004
            // Brightest over its middle third, with no hot ends, lifted by
            // each reading's swell. A live arc leaves the swell the room it
            // needs.
            val base = 1 - (if (still) 0.1 else 0.3) * light
            val end = if (dark) 0.14 else 0.32
            val core = shade(from, 2 * half, r, th, color, beam.frameAlpha * k, end, base, 1 - base, swellAt, swellHalf)
            cores.add(core, from, 2 * half, r, th, 1.0, leadOf(th, r))
            if (glows) {
                // One gradient for both glows, the near one at less strength.
                val g0 = light * k
                val glow = shade(from, 2 * half, r, th * 1.6, color, 0.9 * g0, 0.0, 0.5, 0.6 * strength, swellAt, swellHalf)
                halo.add(glow, from, 2 * half, r, th * 1.6, 1.0, leadOf(th * 1.6, r))
                near.add(glow, from, 2 * half, r, th * 1.1, 0.65 / 0.9, leadOf(th * 1.6, r))
            }
            if (still) {
                if (arc.target.flowing) chevrons.add(mid, arc.target.towardHome, beam.frameAlpha * k)
                continue
            }
            if (light <= 0.004) continue
            // The lines: thin arcs of light that keep their angle, so they
            // narrow as they near the home, and fade in and out at the ends
            // of the way.
            val spread = max(8.0, half)
            Flow.forEachRingLine(beam.framePhase, outer - inner, arc.target.towardHome) { toHome ->
                val rr = outer + (inner - outer) * toHome
                val hs = spread * (1 - 0.4 * toHome)
                val a = (if (dark) 0.6 else 0.55) * strength * max(0.0, sin(PI * toHome)).pow(1.2) * light * k
                val line = shade(mid - hs, 2 * hs, rr, th * 0.4, color, a, 0.0, 1.0, 0.0, Double.NaN, 0.0)
                cores.add(line, mid - hs, 2 * hs, rr, th * 0.4, if (dark) 1.0 else 0.85, leadOf(th * 0.4, rr))
                if (glows) near.add(line, mid - hs, 2 * hs, rr, th * 0.8, 0.75, leadOf(th * 0.4, rr))
            }
        }
    }

    /** Draws [pass] on a [canvas] whose origin is the ring's middle. */
    fun draw(canvas: Canvas, pass: Strokes) {
        val px = size.px
        for (i in 0 until pass.count) {
            val r = pass.radius[i] * px
            oval.set(-r, -r, r, r)
            paint.shader = pass.shader[i]
            paint.strokeWidth = pass.width[i] * px
            paint.alpha = (pass.opacity[i] * 255).roundToInt().coerceIn(0, 255)
            // The gradient starts half a stroke before the arc, so each
            // round cap takes the colour of the end it closes; the canvas
            // turns to where the arc begins.
            canvas.withRotation(pass.from[i] - pass.lead[i]) {
                drawArc(oval, pass.lead[i], pass.sweep[i], false, paint)
            }
        }
        paint.shader = null
    }

    /**
     * Under Reduce Motion, on a canvas whose origin is the ring's middle: a
     * still chevron on the way between each flowing arc and the home, at the
     * arc's middle, pointing the way the lines would run, in [ink] as a mark
     * of the interface.
     */
    fun drawChevrons(canvas: Canvas, ink: Int) {
        val px = size.px
        val radius = ((size.radius - size.thickness / 2 - 4) + (size.hub / 2 + 4)) / 2
        val s = max(6.0, size.thickness * 0.6 + 3)
        chevronPaint.strokeWidth = 1.75f * px
        for (i in 0 until chevrons.count) {
            val a = chevrons.angle[i] * PI / 180
            val x = radius * cos(a)
            val y = radius * sin(a)
            val dir = if (chevrons.inward[i]) -1.0 else 1.0
            val ux = cos(a) * dir
            val uy = sin(a) * dir
            chevron.rewind()
            chevron.moveTo(((x - ux * s - uy * s) * px).toFloat(), ((y - uy * s + ux * s) * px).toFloat())
            chevron.lineTo(((x + ux * s * 0.6) * px).toFloat(), ((y + uy * s * 0.6) * px).toFloat())
            chevron.lineTo(((x - ux * s + uy * s) * px).toFloat(), ((y - uy * s - ux * s) * px).toFloat())
            chevronPaint.color = withAlpha(ink, chevrons.opacity[i])
            canvas.drawPath(chevron, chevronPaint)
        }
    }

    /** Degrees a round cap of [width] reaches past an arc's end at [radius]. */
    private fun leadOf(width: Double, radius: Double): Double = width / 2 / (radius * PI / 180)

    /**
     * A soft arc's gradient: [color] at `scale · ringEase(u, end) · (base +
     * gain · swell)` along it, `u` from -1 at its first angle to 1 at its
     * last, and the swell [swellAt] of the way through (NaN for none) on an
     * arc [swellHalf] dp each side of its middle. [STOPS] stops along the
     * arc, on a sweep that starts half the stroke's width before it and
     * holds the end colours round the rest of the circle. Round the origin,
     * the ring's middle; [draw] turns the canvas to where the arc begins.
     */
    private fun shade(
        from: Double,
        span: Double,
        radius: Double,
        width: Double,
        color: Int,
        scale: Double,
        end: Double,
        base: Double,
        gain: Double,
        swellAt: Double,
        swellHalf: Double,
    ): Shader {
        val perDegree = radius * PI / 180
        val lead = leadOf(width, radius)
        fun alpha(deg: Double): Double {
            val u = if (span > 0) deg / span * 2 - 1 else 0.0
            val swell = if (swellAt.isNaN()) 0.0 else Flow.ringSwell(abs(deg - span / 2) * perDegree, swellAt, swellHalf)
            return scale * Flow.ringEase(u, end) * (base + gain * swell)
        }
        colors[0] = withAlpha(color, alpha(0.0))
        positions[0] = 0f
        for (i in 0 until STOPS) {
            val deg = span * i / (STOPS - 1)
            colors[i + 1] = withAlpha(color, alpha(deg))
            positions[i + 1] = ((deg + lead) / 360).toFloat()
        }
        colors[STOPS + 1] = colors[STOPS]
        positions[STOPS + 1] = 1f
        return SweepGradient(0f, 0f, colors, positions)
    }

    /** The strokes of one pass, in parallel arrays reused every frame. */
    internal class Strokes(capacity: Int = 48) {
        var count = 0
            private set
        val shader = arrayOfNulls<Shader>(capacity)
        val from = FloatArray(capacity)
        val sweep = FloatArray(capacity)
        val radius = FloatArray(capacity)
        val width = FloatArray(capacity)
        val opacity = FloatArray(capacity)
        val lead = FloatArray(capacity)

        fun clear() {
            shader.fill(null, 0, count)
            count = 0
        }

        fun add(s: Shader, from: Double, sweep: Double, radius: Double, width: Double, opacity: Double, lead: Double) {
            if (count == shader.size) return
            shader[count] = s
            this.from[count] = from.toFloat()
            this.sweep[count] = sweep.toFloat()
            this.radius[count] = radius.toFloat()
            this.width[count] = width.toFloat()
            this.opacity[count] = opacity.toFloat()
            this.lead[count] = lead.toFloat()
            count++
        }
    }

    private class Chevrons(capacity: Int = 8) {
        var count = 0
        val angle = DoubleArray(capacity)
        val inward = BooleanArray(capacity)
        val opacity = DoubleArray(capacity)

        fun add(angle: Double, inward: Boolean, opacity: Double) {
            if (count == this.angle.size) return
            this.angle[count] = angle
            this.inward[count] = inward
            this.opacity[count] = opacity
            count++
        }
    }

    companion object {
        /** Stops along a soft arc: about 6 dp apart on the largest ring's longest arc. */
        const val STOPS: Int = 24

        /** From [a] at 0 to [b] at 1, channel by channel, in sRGB as on iPhone. */
        fun mix(a: Int, b: Int, k: Double): Int {
            val t = min(1.0, max(0.0, k))
            fun ch(shift: Int): Int {
                val x = (a ushr shift) and 0xFF
                val y = (b ushr shift) and 0xFF
                return (x + (y - x) * t).roundToInt() and 0xFF
            }
            return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        /** [argb] at [alpha] of its own opacity. */
        fun withAlpha(argb: Int, alpha: Double): Int {
            val a = ((argb ushr 24) and 0xFF) * min(1.0, max(0.0, alpha))
            return (a.roundToInt() shl 24) or (argb and 0xFFFFFF)
        }
    }
}
