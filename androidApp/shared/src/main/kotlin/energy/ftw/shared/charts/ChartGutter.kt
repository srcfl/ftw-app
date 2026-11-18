package energy.ftw.shared.charts

import energy.ftw.shared.PowerFormat
import kotlin.math.abs

/**
 * The right gutter and the corner words of a chart, worked out from the
 * labels it draws. Every glyph of the mono face has one advance, so a
 * label's width is its length times that, and the plot never reflows to
 * fit one.
 */
public object ChartGutter {
    /** SF Mono's advance as a share of its size, at every weight: 6.18 pt at 10 pt. */
    public const val MONO_ADVANCE: Double = 0.62

    /** Between the plot's right edge and a label. */
    public const val GAP: Double = 4.0

    /** After the label, so its last glyph is never cut. */
    public const val END: Double = 2.0

    /**
     * A label in the mono face at [size]. A label's length is counted in
     * characters as Swift counts them, so "–" and "·" are one each.
     */
    public fun width(text: String, size: Double): Double = text.codePointCount(0, text.length).toDouble() * MONO_ADVANCE * size

    /** The gutter that holds the widest of [labels]. */
    public fun trailing(labels: List<String>, size: Double): Double = GAP + (labels.maxOfOrNull { width(it, size) } ?: 0.0) + END

    /**
     * The labels a power scale draws at its ends and its rungs: "20 kW",
     * "10 kW". Zero is "0", never the widest.
     */
    public fun scaleLabels(domain: YDomain): List<String> =
        (listOf(domain.upper, domain.lower).filter { it != 0.0 } + domain.rungs).map { PowerFormat.scale(abs(it)) }
}

/**
 * One x of a chart's data, with the lowest and highest value it reaches
 * there, so a corner word can tell whether the data runs under it.
 */
public data class ChartReach(val x: Double, val low: Double, val high: Double)

/**
 * The direction words (`↑ STORING` top left, `↓ GIVING POWER` bottom left)
 * are drawn only where no data runs: a line through a word reads as
 * neither.
 */
public object CornerWords {
    /** The word's inset from the plot's corner. */
    public const val INSET: Double = 2.0

    /**
     * Whether [word], in the mono face at [size], has its corner to
     * itself: no point of [data] under it reaches into its band. [top] is
     * the up word's corner. The first point past the word counts too,
     * since the line runs to it from under the word.
     */
    public fun clear(word: String, size: Double, top: Boolean, data: List<ChartReach>, map: YMap): Boolean {
        val right = INSET + ChartGutter.width(word, size) + ChartGutter.GAP
        val band = INSET + size * 1.3 + 2
        var passed = false
        for (p in data.sortedBy { it.x }) {
            if (p.x > right) {
                if (passed) break
                passed = true
            }
            if (if (top) map.y(p.high) <= band else map.y(p.low) >= map.height - band) return false
        }
        return true
    }
}
