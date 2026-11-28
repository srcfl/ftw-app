package energy.ftw.shared.charts

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * A chart's value axis, from zero or below it to zero or above it. It
 * comes from the data the chart is going to, never from a point in the
 * middle of a spring, and it holds still while data arrives.
 *
 * Equal as Swift's `==` has it: a lower end of −0 is the same as 0.
 */
public data class YDomain(val lower: Double, val upper: Double) {
    public val span: Double get() = upper - lower

    override fun equals(other: Any?): Boolean = other is YDomain && lower == other.lower && upper == other.upper

    override fun hashCode(): Int = 31 * (lower + 0.0).hashCode() + (upper + 0.0).hashCode()

    /**
     * The values a chart marks between its ends: the multiples of the
     * smallest round step that leaves at most two of them, never zero
     * (which has its own line) and none within half a step of an end,
     * where it would crowd the end's own mark. A −2…7.5 kW scale is
     * marked at 2.5 and 5 kW, a −3…5 kW one at 2.5 kW. A scale under
     * 10 W is not marked: its rungs would round to the watt.
     */
    public val rungs: List<Double>
        get() {
            if (!(span >= 10 && span.isFinite())) return emptyList()
            // A step under `e` leaves at least five marks inside, so the
            // search starts there.
            val e = 10.0.pow(floor(log10(span / 6)))
            for (m in listOf(1.0, 10.0)) {
                for (s in rungSteps) {
                    val step = s * e * m
                    val marks = multiples(step, this)
                    if (marks.size <= 2) return marks
                }
            }
            return emptyList()
        }

    public companion object {
        /** The steps a domain may end on: 1, 1.5, 2, 3, 5 or 7.5 times a power of ten. */
        internal val steps: List<Double> = listOf(1.0, 1.5, 2.0, 3.0, 5.0, 7.5, 10.0)

        /** The smallest step at or above [x]. */
        public fun nice(x: Double): Double {
            if (!(x > 0 && x.isFinite())) return 0.0
            val e = 10.0.pow(floor(log10(x)))
            // 0.9999 keeps 300 from becoming 500 through rounding in log10.
            return (steps.firstOrNull { it * e >= x * 0.9999 } ?: 10.0) * e
        }

        /**
         * The steps a scale is marked in between its ends: round to read,
         * so 1, 2, 2.5 or 5 times a power of ten, never 1.5 or 7.5.
         */
        internal val rungSteps: List<Double> = listOf(1.0, 2.0, 2.5, 5.0, 10.0)

        /** The multiples of [step] at least half a step inside [domain], zero left out. */
        internal fun multiples(step: Double, domain: YDomain): List<Double> {
            val eps = step * 1e-6
            val out = ArrayList<Double>()
            var v = ceil(domain.lower / step) * step
            while (v < domain.upper - eps) {
                val room = min(v - domain.lower, domain.upper - v)
                if (room >= step / 2 - eps && abs(v) > eps) out.add(v)
                v += step
            }
            return out
        }

        /**
         * The domain for data from [low] to [high]. Each side of zero ends
         * on a nice step at least 10 % past its peak. It grows at once, and
         * shrinks only when the data fills less than 55 % of it, so the
         * labels stay put for hours. [floor], raised to a nice step, is the
         * least a side with data may reach, and the top when no side has
         * data.
         */
        public fun stable(low: Double, high: Double, previous: YDomain? = null, floor: Double = 1.0): YDomain {
            val least = if (floor > 0) nice(floor) else 1.0
            val up = max(0.0, if (high.isFinite()) high else 0.0)
            val down = max(0.0, if (low.isFinite()) -low else 0.0)
            fun side(peak: Double, before: Double?): Double {
                val target = if (peak > 0) max(nice(peak * 1.1), least) else 0.0
                if (before == null) return target
                if (target > before) return target
                if (peak < before * 0.55) return target
                return before
            }
            var top = side(up, previous?.let { max(0.0, it.upper) })
            val bottom = side(down, previous?.let { max(0.0, -it.lower) })
            if (top == 0.0 && bottom == 0.0) top = least
            // 0 − bottom, not −bottom: a side with no data ends on 0, never
            // on −0, which Kotlin's boxed equality tells apart from 0.
            return YDomain(lower = 0.0 - bottom, upper = top)
        }
    }
}

/** Values to screen: y grows down from the top of the plot. */
public data class YMap(val domain: YDomain, val height: Double) {
    public fun y(v: Double): Double = if (domain.span > 0) (1 - (v - domain.lower) / domain.span) * height else height

    /** Where zero sits. */
    public val baseline: Double get() = y(0.0)
}
