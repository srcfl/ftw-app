package energy.ftw.shared

import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.PriceScale
import energy.ftw.shared.charts.ZoneClock
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The block-glyph scale, ▁▂▃▄▅▆▇█: a price as one of eight steps from zero
 * to a round top ([PriceScale]), and its ink by thirds of the range in
 * view. The small price widget draws it as bars and the lock screen writes
 * it in the mono face, from the same hours, so the two always agree.
 */
public object PriceBlocks {
    public val glyphs: List<String> = "▁▂▃▄▅▆▇█".map { it.toString() }
    public const val HOUR_MS: Double = 3_600_000.0

    /** One hour of the strip: its mean price, its level and its third. */
    public data class Hour(
        val startMs: Double,
        /** The mean of the slots that fall in this hour, minor units per kWh. */
        val minor: Double,
        /** 1 to 8. */
        val level: Int,
        val third: PriceChart.Third,
        /** The hour that holds now. */
        val current: Boolean,
        /**
         * What the plan does in the hour, for its bar's colour, as the
         * price view has it ([PriceChart.PlanKinds]). Null without a plan.
         */
        val planned: PriceChart.Planned? = null,
    )

    /**
     * The next [count] hours on the household's clock, from the one that
     * holds [nowMs], each the mean of the slots in it. An hour with no slot
     * ends the strip: nothing is drawn where the market has not priced.
     */
    public fun hours(bars: List<PriceStrip.Bar>, nowMs: Double, count: Int, clock: ZoneClock): List<Hour> {
        val first = clock.alignDown(nowMs, stepMs = HOUR_MS)
        val sums = DoubleArray(count)
        val held = IntArray(count)
        for (b in bars) {
            if (!(b.endMs > nowMs)) continue
            val k = floor((max(b.startMs, first) - first) / HOUR_MS).toInt()
            if (k < 0 || k >= count) continue
            sums[k] += b.minor
            held[k] += 1
        }
        val n = held.indexOfFirst { it == 0 }.let { if (it < 0) count else it }
        val means = (0 until n).map { sums[it] / held[it] }
        val levels = levels(means)
        val thirds = thirds(means)
        return (0 until n).map { Hour(startMs = first + it * HOUR_MS, minor = means[it], level = levels[it], third = thirds[it], current = it == 0) }
    }

    /**
     * 1 to 8 from zero to the round top over the dearest value, so the
     * glyphs keep the prices' proportions.
     */
    public fun levels(values: List<Double>): List<Int> {
        val scale = PriceScale(values)
        return values.map { scale.step(it) }
    }

    /** The cheap, middle or dear third of the range; middle when flat. */
    public fun thirds(values: List<Double>): List<PriceChart.Third> {
        val lo = values.minOrNull() ?: 0.0
        val hi = values.maxOrNull() ?: 0.0
        val third = (hi - lo) / 3
        return values.map { v ->
            if (hi > lo) {
                if (v < lo + third) PriceChart.Third.CHEAP else if (v >= lo + 2 * third) PriceChart.Third.DEAR else PriceChart.Third.MIDDLE
            } else {
                PriceChart.Third.MIDDLE
            }
        }
    }

    /** "▃▃▂▁▁▂▅▇█▆▅▄": one glyph per hour. */
    public fun text(hours: List<Hour>): String = hours.joinToString("") { glyphs[max(0, min(glyphs.size - 1, it.level - 1))] }
}
