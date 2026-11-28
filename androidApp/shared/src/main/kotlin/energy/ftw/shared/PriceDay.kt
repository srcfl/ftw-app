package energy.ftw.shared

import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.PriceWord
import energy.ftw.shared.charts.ZoneClock
import kotlin.math.abs
import kotlin.math.min

/**
 * One day of prices, as History's price row tells it: what the day
 * averaged, what its cheapest slot cost and when, and the day drawn
 * midnight to midnight beside the nodes' own days.
 *
 * The figure is the total — what the household pays, tariff and tax
 * included — as every other price in the app is. One day's row and the
 * price screen it opens must not disagree about what a price is, and the
 * screen already says what the total holds.
 *
 * Holes are holes. A slot the box has no price for draws nothing, counts
 * for nothing in the average and is said in words, so a day the box never
 * fetched never reads as a day that cost nothing.
 *
 * Figures carry no minus sign here either, as nothing in the app does, so
 * a day that went below zero says so in words beside them.
 */
public data class PriceDay(
    val bars: List<Bar>,
    /**
     * The day's mean, weighted by how long each price held. Null when the
     * box has no price for any of the day.
     */
    val meanMinor: Double?,
    val lowMinor: Double?,
    /** When the cheapest slot starts. */
    val lowAtMs: Double?,
    val highMinor: Double?,
    /** How much of the day the box has a price for, 0 to 1. */
    val covered: Double,
    val currency: String,
    /** "Average 94 öre · lowest 31 at 03:00", or why there is nothing. */
    val line: String,
    /**
     * What the figures cannot say: that the market went below zero, and
     * how much of the day has no price at all.
     */
    val note: String?,
) {
    /**
     * One priced slot, as a share of the day, so a row of any width draws
     * it without knowing the clock.
     */
    public data class Bar(
        /** Where the slot starts in the day, 0 to 1. */
        val at: Double,
        /** How much of the day it covers. */
        val width: Double,
        /** Minor units per kWh, the total. */
        val minor: Double,
        /** Which third of this day's own range, for the ink. */
        val third: PriceChart.Third,
    )

    /** The box said something about this day. */
    public val known: Boolean get() = meanMinor != null

    public companion object {
        private data class Clipped(val startMs: Double, val endMs: Double, val minor: Double)

        /**
         * The day from [fromMs] to [toMs] out of every slot the phone holds.
         * A 23- or 25-hour day is the window it is given.
         */
        public fun make(slots: List<PriceSlot>, fromMs: Double, toMs: Double, currency: String, clock: ZoneClock): PriceDay {
            val length = toMs - fromMs
            if (!(length > 0)) return empty(currency)
            // Each slot clipped to the day, so a slot that straddles
            // midnight weighs only the part inside it.
            val inside = slots
                .filter { it.totalMinor.isFinite() && it.durationMs > 0 && it.startMs < toMs && it.startMs + it.durationMs > fromMs }
                .sortedBy { it.startMs }
                .map { Clipped(maxOf(it.startMs, fromMs), min(it.startMs + it.durationMs, toMs), it.totalMinor) }
            if (inside.isEmpty()) return empty(currency)

            val held = inside.fold(0.0) { acc, s -> acc + (s.endMs - s.startMs) }
            val mean = if (held > 0) inside.fold(0.0) { acc, s -> acc + s.minor * (s.endMs - s.startMs) } / held else null
            val low = inside.minByOrNull { it.minor }
            val high = inside.maxByOrNull { it.minor }
            val lo = low?.minor ?: 0.0
            val hi = high?.minor ?: 0.0
            val third = (hi - lo) / 3
            val bars = inside.map { slot ->
                Bar(
                    at = (slot.startMs - fromMs) / length,
                    width = (slot.endMs - slot.startMs) / length,
                    minor = slot.minor,
                    third = when {
                        hi <= lo -> PriceChart.Third.MIDDLE
                        slot.minor < lo + third -> PriceChart.Third.CHEAP
                        slot.minor >= lo + 2 * third -> PriceChart.Third.DEAR
                        else -> PriceChart.Third.MIDDLE
                    },
                )
            }

            val unit = PriceUnits.unit(currency)
            fun figure(minor: Double): String = Words.decimal(PriceStrip.text(abs(minor), currency))
            val line = mean?.let { PriceWord.DAY_AVERAGE.format(figure(it) + " " + unit.label, figure(lo), clock.label(low?.startMs ?: fromMs)) }
                ?: PriceWord.NO_PRICE_THAT_DAY.text
            val covered = min(1.0, held / length)

            return PriceDay(
                bars = bars,
                meanMinor = mean,
                lowMinor = low?.minor,
                lowAtMs = low?.startMs,
                highMinor = high?.minor,
                covered = covered,
                currency = currency,
                line = line,
                note = note(missingMs = length - held, lowest = low?.minor, mean = mean),
            )
        }

        /**
         * The row's words before the box has said anything, so it holds its
         * shape redacted rather than reading as a day that cost nothing.
         */
        public fun shape(currency: String): String {
            val unit = PriceUnits.unit(currency)
            return PriceWord.DAY_AVERAGE.format("0 " + unit.label, "0", "00:00")
        }

        internal fun empty(currency: String): PriceDay = PriceDay(
            bars = emptyList(), meanMinor = null, lowMinor = null, lowAtMs = null, highMinor = null, covered = 0.0,
            currency = currency, line = PriceWord.NO_PRICE_THAT_DAY.text, note = null,
        )

        /**
         * A day below zero is said in the chart's own words, so "lowest
         * 13,0" is never read as a cost. Missing time is said once a tenth
         * of the day has none; below that a quarter hour either side of a
         * market's own rounding is not news.
         */
        internal fun note(missingMs: Double, lowest: Double?, mean: Double?): String? {
            val parts = ArrayList<String>()
            if ((lowest ?: 0.0) < 0 || (mean ?: 0.0) < 0) parts.add(PriceWord.PAID.text)
            if (missingMs >= 8_640_000) {
                val minutes = (missingMs / 60_000).rounded().toLong()
                parts.add(PriceWord.SOME_MISSING.format(if (minutes < 120) "$minutes min" else "${minutes / 60} h"))
            }
            return if (parts.isEmpty()) null else parts.joinToString(" · ")
        }
    }
}
