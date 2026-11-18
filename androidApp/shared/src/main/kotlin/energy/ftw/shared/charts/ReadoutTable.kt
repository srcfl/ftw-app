package energy.ftw.shared.charts

import kotlin.math.max
import kotlin.math.min

/**
 * What a chart says under the finger, worked out once per change of data,
 * so a slot change costs a subscript: the readout's two parts per slot,
 * prefix sums of energy for "so far" and for a span, and the slots that
 * earn a firmer haptic.
 */
public data class ReadoutTable(
    /** "14:30–14:45", per slot. */
    val `when`: List<String>,
    /** "0,6 kW · 0,0–1,1", per slot; the gap word where a slot has no data. */
    val what: List<String>,
    /** Watt-hours into the site through the end of each slot: entry `i + 1` holds slots 0 through `i`. */
    val inWh: List<Double> = emptyList(),
    /** Watt-hours out of the site, the same way. */
    val outWh: List<Double> = emptyList(),
    /** Slots that give a light impact under the finger. */
    val landmarks: Set<Int> = emptySet(),
) {
    /** Energy into and out of the site over some slots. */
    public data class Energy(val inWh: Double, val outWh: Double)

    /** Energy from the window's start through slot [i]. */
    public fun soFar(i: Int): Energy = between(0, i)

    /** Energy over slots [a] through [b], both included, in either order. */
    public fun between(a: Int, b: Int): Energy {
        if (inWh.size <= 1) return Energy(0.0, 0.0)
        val lo = min(max(min(a, b), 0), inWh.size - 2)
        val hi = min(max(max(a, b), 0), inWh.size - 2)
        return Energy(inWh[hi + 1] - inWh[lo], outWh[hi + 1] - outWh[lo])
    }
}

/** How a readout words its numbers. The table keeps the strings it made, not these. */
public class ReadoutWords(
    /** "0,6 kW" */
    public val value: (Double) -> String,
    /** "0,0–1,1", the lowest and highest five-minute mean in a slot. */
    public val range: (Double, Double) -> String,
    /** "no data" */
    public val none: String,
)
