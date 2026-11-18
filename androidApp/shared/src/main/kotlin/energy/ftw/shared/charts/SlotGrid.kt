package energy.ftw.shared.charts

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The slots of a chart and where they sit across the plot. A finger's x
 * maps to a slot by arithmetic, clamped to the first and last slot, so a
 * finger past either edge or over a gap still has a slot under it and the
 * marker never vanishes. A gap is a slot with no value: the rule stays on
 * it and the readout says so.
 */
public data class SlotGrid(
    /** Where slot 0 starts. It may start before [fromMs] when the window cuts the first slot. */
    val firstMs: Double,
    val stepMs: Double,
    val count: Int,
    /** The window the plot's width shows. */
    val fromMs: Double,
    val toMs: Double,
) {
    public fun startMs(i: Int): Double = firstMs + i.toDouble() * stepMs

    public fun endMs(i: Int): Double = firstMs + (i + 1).toDouble() * stepMs

    /** The slot that holds [ms], clamped to the first and last. Null only when there are no slots. */
    public fun index(atMs: Double): Int? {
        if (!(count > 0 && stepMs > 0)) return null
        val raw = floor((atMs - firstMs) / stepMs)
        if (!raw.isFinite()) return if (raw > 0) count - 1 else 0
        return min(max(raw, 0.0), (count - 1).toDouble()).toInt()
    }

    /** The slot under a finger at [x] on a plot [width] wide, clamped. */
    public fun index(atX: Double, width: Double): Int? {
        if (!(width > 0)) return null
        return index(atMs = ms(atX = atX, width = width))
    }

    /** The moment at [atX], kept inside the window. */
    public fun ms(atX: Double, width: Double): Double {
        if (!(width > 0)) return fromMs
        return fromMs + (min(max(atX, 0.0), width) / width) * (toMs - fromMs)
    }

    public fun x(atMs: Double, width: Double): Double = if (toMs > fromMs) ((atMs - fromMs) / (toMs - fromMs)) * width else 0.0

    /** The middle of the part of a slot the window shows. */
    public fun midX(i: Int, width: Double): Double = x(atMs = (max(startMs(i), fromMs) + min(endMs(i), toMs)) / 2, width = width)

    public companion object {
        /**
         * The live curve is 1 Hz with jitter, not a grid: the sample
         * nearest [t] by one binary search over sorted times, clamped to
         * the first and last. Null only when there are none. Whether the
         * nearest is too far to count (a gap) is the caller's rule.
         */
        public fun nearest(times: List<Double>, t: Double): Int? {
            if (times.isEmpty()) return null
            var lo = 0
            var hi = times.size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (times[mid] < t) lo = mid + 1 else hi = mid
            }
            if (lo == 0) return 0
            if (lo == times.size) return times.size - 1
            return if (t - times[lo - 1] <= times[lo] - t) lo - 1 else lo
        }
    }
}
