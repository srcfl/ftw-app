package energy.ftw.shared.charts

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * A chart's scale on its way to a new one: a pan or a pinch that brings a
 * higher peak into view moves the lines on a critically damped spring that
 * settles in about `settle` seconds. A new target mid-way keeps each end's
 * speed toward it, but never more than lands on it, so a pinch through
 * several steps of scale glides on, a turn back stops at once, and an end
 * never passes its target. Each call moves the ends along the spring's
 * exact path, so the motion is the same at any frame rate. The first
 * scale, and any under Reduce Motion, is there at once.
 *
 * A value: [target] and [shown] give the next spring with their answer,
 * where Swift mutates the struct in place.
 */
@ConsistentCopyVisibility
@MustUseReturnValues
public data class ScaleSpring private constructor(
    private val lower: End,
    private val upper: End,
    /** The scale it is moving to; null before the first. */
    val to: YDomain?,
    private val last: Double?,
    private val omega: Double,
) {
    public constructor(settle: Double = 0.35) : this(End(), End(), null, null, 7.5 / settle)

    /** A target's next spring, and whether the scale will move to it. */
    public data class Targeted(val spring: ScaleSpring, val moves: Boolean)

    /** The next spring and the scale on screen; null before the first. */
    public data class Shown(val spring: ScaleSpring, val domain: YDomain?)

    /** Both ends on the target and still, or no scale yet. */
    public val resting: Boolean
        get() {
            val to = to ?: return true
            return lower == End(to.lower) && upper == End(to.upper)
        }

    /**
     * A new scale at [t] seconds. Moves when the scale will move to it. A
     * scale that is not a number, or a time that is not, changes nothing.
     */
    public fun target(domain: YDomain, t: Double, still: Boolean): Targeted {
        if (domain == to || !domain.lower.isFinite() || !domain.upper.isFinite() || !t.isFinite()) return Targeted(this, false)
        if (to == null || still) {
            return Targeted(copy(to = domain, lower = End(domain.lower), upper = End(domain.upper), last = t), false)
        }
        // On from where the ends are now.
        val now = shown(t).spring
        return Targeted(now.copy(to = domain, lower = now.lower.aim(domain.lower, omega), upper = now.upper.aim(domain.upper, omega)), true)
    }

    /**
     * The scale on screen at [t] seconds; null before the first. A time
     * earlier than one seen before moves nothing.
     */
    public fun shown(t: Double): Shown {
        val to = to ?: return Shown(this, null)
        if (!t.isFinite()) return Shown(this, if (resting) to else YDomain(lower.x, upper.x))
        val dt = max(0.0, t - (last ?: t))
        val seen = max(last ?: t, t)
        if (resting) return Shown(copy(last = seen), to)
        val lo = lower.advance(to.lower, dt, omega)
        val hi = upper.advance(to.upper, dt, omega)
        // Within a thousandth of the scale and nearly still: there.
        val span = max(1.0, abs(to.span))
        if (lo.near(to.lower, span) && hi.near(to.upper, span)) {
            return Shown(copy(lower = End(to.lower), upper = End(to.upper), last = seen), to)
        }
        return Shown(copy(lower = lo, upper = hi, last = seen), YDomain(lo.x, hi.x))
    }

    private data class End(val x: Double = 0.0, val v: Double = 0.0) {
        override fun equals(other: Any?): Boolean = other is End && x == other.x && v == other.v

        override fun hashCode(): Int = 31 * (x + 0.0).hashCode() + (v + 0.0).hashCode()

        /** [dt] seconds on toward [target], on the path x = target + (a + b·t)·e^(−ω·t). */
        fun advance(target: Double, dt: Double, w: Double): End {
            val a = x - target
            val b = v + w * a
            val e = exp(-w * dt)
            return End(target + (a + b * dt) * e, (b - w * (a + b * dt)) * e)
        }

        /**
         * Keeps only speed toward [target], and at most the speed that
         * comes to rest on it: then the path cannot cross it.
         */
        fun aim(target: Double, w: Double): End {
            val lands = -w * (x - target)
            return copy(v = min(max(v, min(0.0, lands)), max(0.0, lands)))
        }

        fun near(target: Double, span: Double): Boolean = abs(x - target) <= span * 0.001 && abs(v) <= span * 0.01
    }
}
