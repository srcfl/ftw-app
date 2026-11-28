package energy.ftw.shared.charts

import energy.ftw.shared.PowerFormat
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.Words
import energy.ftw.shared.rounded
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * A price axis that stands on zero: every bar starts at 0 and the top is a
 * round figure just over the dearest price, so 440 against 550 öre looks a
 * fifth dearer, not five times. Erik read the old strip, which put the
 * window's cheapest at the floor, as "five times dearer tonight" (1 Nov
 * 2026). A price below zero hangs under the zero line, on a round figure
 * of its own.
 *
 * Now's strip, the plan's price chart, the watch and the widgets all scale
 * their bars with this, so the same price always has the same height on
 * one screen.
 */
public class PriceScale(values: List<Double>, public val currency: String = "") {
    /** The round price the top of the plot stands for, in minor units. */
    public val top: Double

    /** Zero, or a round price under it when the window holds one below zero. */
    public val bottom: Double

    /** The prices the grid lines mark: half the top and the top. */
    public val lines: List<Double>

    init {
        val finite = values.filter { it.isFinite() }
        val unit = PriceUnits.unit(currency).scale
        // Round in the unit drawn (öre, cent, Kč), then back to minor.
        val hi = max(finite.maxOrNull() ?: 0.0, 0.0) * unit
        val lo = min(finite.minOrNull() ?: 0.0, 0.0) * unit
        top = round(max(hi, unit)) / unit
        bottom = if (lo < 0) -round(-lo) / unit else 0.0
        lines = listOf(top / 2, top)
    }

    /**
     * Three to five round prices from zero to the top, for a chart with
     * room for a y axis: 25, 50, 75, 100 under a top of 100; 50, 100, 150
     * under 150. Steps of 1, 2, 2.5 or 5 times a power of ten in the unit
     * drawn, four when they can be (xorath, 11 Nov 2026: the price view
     * had no axis to read a price off).
     */
    public val ticks: List<Double>
        get() {
            val unit = PriceUnits.unit(currency).scale
            val t = top * unit
            if (!(t > 0 && t.isFinite())) return emptyList()
            val decade = 10.0.pow(floor(log10(t)))
            var best: Double? = null
            for (k in listOf(-2.0, -1.0, 0.0)) {
                for (m in listOf(1.0, 2.0, 2.5, 5.0)) {
                    val step = m * decade * 10.0.pow(k)
                    val n = t / step
                    if (!(abs(n - n.rounded()) < 1e-6 && n.rounded().toInt() in 3..5)) continue
                    val b = best
                    if (b != null && abs(t / b - 4) <= abs(n - 4)) continue
                    best = step
                }
            }
            val step = best ?: (t / 2)
            // Swift's stride(from:through:by:): each value is start + i·step.
            val out = ArrayList<Double>()
            val end = t * (1 + 1e-9)
            var i = 0
            while (true) {
                val v = step + i * step
                if (v > end) break
                out.add(v / unit)
                i += 1
            }
            return out
        }

    /** Where [minor] sits: 0 at the bottom, 1 at the top. */
    public fun fraction(minor: Double): Double {
        if (!(top > bottom)) return 0.0
        return min(1.0, max(0.0, (minor - bottom) / (top - bottom)))
    }

    /** Where zero sits: 0 unless a price falls below it. */
    public val zero: Double get() = fraction(0.0)

    /**
     * The block-glyph step, 1 to 8 (▁ to █), from zero to the top. Zero
     * and anything under it is the lowest step.
     */
    public fun step(minor: Double): Int {
        if (!(top > 0 && minor.isFinite())) return 1
        return max(1, min(8, ceil(max(0.0, minor) / top * 8 - 1e-9).toInt()))
    }

    /** A grid line's label in the unit drawn, with no trailing zero: "300", "2,5". */
    public fun label(minor: Double): String {
        val shown = PriceUnits.display(minor, currency)
        val decimals = (0..2).firstOrNull { abs(shown * 10.0.pow(it) - (shown * 10.0.pow(it)).rounded()) < 1e-6 } ?: 2
        return Words.decimal(PowerFormat.fixed(shown, decimals))
    }

    override fun equals(other: Any?): Boolean =
        other is PriceScale && top == other.top && bottom == other.bottom && lines == other.lines && currency == other.currency

    override fun hashCode(): Int = 31 * (31 * (top + 0.0).hashCode() + (bottom + 0.0).hashCode()) + currency.hashCode()

    override fun toString(): String = "PriceScale(top=$top, bottom=$bottom, currency=$currency)"

    public companion object {
        /**
         * The first of 1, 1.5, 2, 2.5, 3, 4, 5, 6 or 8 times a power of ten
         * at or over [v]: 556 gives 600, 182 gives 200, 142 gives 150.
         */
        internal fun round(v: Double): Double {
            if (!(v.isFinite() && v > 0)) return 1.0
            val decade = 10.0.pow(floor(log10(v)))
            for (m in listOf(1.0, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0)) {
                if (m * decade >= v * (1 - 1e-9)) return m * decade
            }
            return 10 * decade
        }
    }
}
