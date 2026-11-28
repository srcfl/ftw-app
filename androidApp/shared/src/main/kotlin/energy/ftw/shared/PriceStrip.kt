package energy.ftw.shared

import kotlin.math.abs
import kotlin.math.max

/**
 * The price card's reading of a window: the price now, the cheapest two
 * hours ahead, and a tone for every slot still to come. The box's
 * price-summary.js, price-strip.js and price-math.js, on the consumer
 * total the box already computed.
 */
public object PriceStrip {
    /** A price by its level against the hours around it. */
    public enum class Tone { DEAR, CHEAP, FLAT, NEGATIVE }

    public data class Bar(
        val startMs: Double,
        val endMs: Double,
        /** Minor units per kWh, the consumer total. */
        val minor: Double,
        val tone: Tone,
        val current: Boolean,
    ) {
        /** A bar is known by its start, as Swift's `Identifiable` has it. */
        public val id: Double get() = startMs
    }

    public data class Block(val meanMinor: Double, val startMs: Double, val endMs: Double)

    public data class Summary(
        val current: PriceSlot?,
        /** Every slot not yet over, the current one included. */
        val bars: List<Bar>,
        val meanMinor: Double?,
        /**
         * The cheapest two whole hours in a row, not the cheapest single
         * slot: a dishwasher or a car top-up runs in blocks, not troughs.
         */
        val cheapest: Block?,
    )

    public fun summary(prices: Prices, nowMs: Double): Summary {
        val slots = prices.slots.filter { it.totalMinor.isFinite() }.sortedBy { it.startMs }
        val current = slots.firstOrNull { nowMs >= it.startMs && nowMs < it.startMs + it.durationMs }
        val upcoming = slots.filter { it.startMs + it.durationMs > nowMs }
        if (upcoming.size < 2) {
            return Summary(current = current, bars = emptyList(), meanMinor = null, cheapest = bestBlock(upcoming, hours = 2.0, cheapest = true))
        }
        val values = upcoming.map { it.totalMinor }
        val mean = values.sum() / values.size
        val hi = values.maxOrNull() ?: 0.0
        val lo = values.minOrNull() ?: 0.0
        val flat = max(hi - lo, 1.0) * 0.05
        val bars = upcoming.map { s ->
            val tone = when {
                s.totalMinor < 0 -> Tone.NEGATIVE
                abs(s.totalMinor - mean) < flat -> Tone.FLAT
                s.totalMinor > mean -> Tone.DEAR
                else -> Tone.CHEAP
            }
            Bar(startMs = s.startMs, endMs = s.startMs + s.durationMs, minor = s.totalMinor, tone = tone, current = s.startMs == current?.startMs)
        }
        return Summary(current = current, bars = bars, meanMinor = mean, cheapest = bestBlock(upcoming, hours = 2.0, cheapest = true))
    }

    /** The contiguous run of [hours] with the lowest (or highest) mean. */
    public fun bestBlock(slots: List<PriceSlot>, hours: Double, cheapest: Boolean): Block? {
        val need = hours * 3_600_000
        var best: Block? = null
        for (i in slots.indices) {
            var span = 0.0
            var sum = 0.0
            var count = 0.0
            var j = i
            while (j < slots.size && span < need) {
                if (j > i && slots[j].startMs != slots[j - 1].startMs + slots[j - 1].durationMs) break
                span += slots[j].durationMs
                sum += slots[j].totalMinor
                count += 1
                j += 1
            }
            if (!(span >= need && count > 0)) continue
            val mean = sum / count
            val b = best
            if (b == null || (if (cheapest) mean < b.meanMinor else mean > b.meanMinor)) {
                best = Block(meanMinor = mean, startMs = slots[i].startMs, endMs = slots[i].startMs + span)
            }
        }
        return best
    }

    /**
     * Now's figure: whole öre, cents or øre, and the unit's decimals for a
     * currency counted in whole units per kWh.
     */
    public fun whole(minor: Double?, currency: String?): String {
        if (minor == null || !minor.isFinite()) return "—"
        val unit = PriceUnits.unit(currency)
        return PowerFormat.fixed(PriceUnits.display(minor, currency), if (unit.scale < 1) unit.decimals else 0)
    }

    /** The card's figure: no decimals from a hundred up, else the unit's. */
    public fun text(minor: Double?, currency: String?): String {
        if (minor == null || !minor.isFinite()) return "—"
        val shown = PriceUnits.display(minor, currency)
        return PowerFormat.fixed(shown, if (abs(shown) >= 100) 0 else PriceUnits.unit(currency).decimals)
    }
}
