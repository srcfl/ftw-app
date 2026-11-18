package energy.ftw.shared.charts

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The hours ahead on one chart: what the box plans for each slot, or what
 * it forecasts, with the price under the same slots. A plan quarter is a
 * command that holds across its slot, so it is a ghost bar; a forecast is
 * an estimate, so it is a dashed line. Both start at the slot running now.
 */
public data class AheadPicture(
    val kind: Kind,
    val grid: SlotGrid,
    val domain: YDomain,
    val size: CGSize,
    /** Watts per slot, signed as the node shows them; null where the box says nothing. */
    val values: List<Double?>,
    /** A forecast's own slots, which may be longer than the grid's: its line runs through their middles. */
    val marks: List<Mark>,
    /** A forecast's dashed line through its own slots' middles, one subpath per run; empty for a plan. */
    val line: ChartPath,
    /**
     * The price per slot by third of the window's range, and its height in
     * eighths of the window's range: the block bars of the strip.
     */
    val priceThirds: List<PriceChart.Third?>,
    val priceLevels: List<Int?>,
    val nowMs: Double,
    val ticks: List<Tick>,
) {
    public enum class Kind { PLAN, FORECAST }

    public data class Tick(val ms: Double, val label: String)

    /** One slot as the box gave it. */
    public data class Mark(val startMs: Double, val endMs: Double, val watts: Double)

    /** One slot the box plans or forecasts; null watts where it says nothing. */
    public data class Slot(val startMs: Double, val endMs: Double, val watts: Double?)

    /** One price under the slots. */
    public data class Price(val startMs: Double, val endMs: Double, val minor: Double)

    /** The values and the line of a blend. */
    public data class Blend(val values: List<Double?>, val line: ChartPath)

    /**
     * A new plan or forecast for the same slots, on its way from [old]: each
     * slot moves from its old value to its new one as [progress] runs from
     * 0 to 1, drawn on this picture's scale. A slot new to the picture
     * starts at zero; one gone is not drawn. Null when the slots differ (a
     * new window draws at once) or the move is over.
     */
    public fun blended(old: AheadPicture, progress: Double): Blend? {
        if (!(progress < 1 && old.kind == kind && old.grid == grid && old.size == size && (old.values != values || old.marks != marks))) return null
        val k = max(0.0, progress)
        val mixed = old.values.zip(values) { a, b -> b?.let { (a ?: 0.0) + (it - (a ?: 0.0)) * k } }
        if (kind != Kind.FORECAST) return Blend(mixed, ChartPath())
        val before = HashMap<Double, Double>(old.marks.size * 2)
        for (m in old.marks) before[m.startMs + 0.0] = m.watts
        val moving = marks.map { m ->
            val was = before[m.startMs + 0.0] ?: 0.0
            Mark(startMs = m.startMs, endMs = m.endMs, watts = was + (m.watts - was) * k)
        }
        return Blend(mixed, forecastLine(moving, fromMs = grid.fromMs, toMs = grid.toMs, domain = domain, size = size))
    }

    public companion object {
        /**
         * [slots] and [prices] as they come; the window runs [spanMs] from
         * the slot that holds [nowMs]. [top], when known, fixes the scale's
         * top (the car's charger at its most), so the scale never flips with
         * what the plan holds.
         */
        public fun build(
            kind: Kind,
            slots: List<Slot>,
            prices: List<Price>,
            nowMs: Double,
            spanMs: Double = 12 * 3_600_000.0,
            size: CGSize,
            previous: YDomain? = null,
            floor: Double = 1.0,
            top: Double? = null,
            clock: ZoneClock,
            everyHours: Int = 3,
        ): AheadPicture {
            val ahead = slots.filter { it.endMs > nowMs }
            val stepMs = max(
                60_000.0,
                (ahead.map { it.endMs - it.startMs } + prices.filter { it.startMs + (it.endMs - it.startMs) > nowMs }.map { it.endMs - it.startMs }).minOrNull() ?: 900_000.0,
            )
            val fromMs = ahead.firstOrNull { it.startMs <= nowMs }?.startMs ?: clock.alignDown(nowMs, stepMs)
            val count = max(1, ceil(spanMs / stepMs).toInt())
            val grid = SlotGrid(firstMs = fromMs, stepMs = stepMs, count = count, fromMs = fromMs, toMs = fromMs + count * stepMs)

            val values = arrayOfNulls<Double>(count)
            val minor = arrayOfNulls<Double>(count)
            for (i in 0 until count) {
                val ms = grid.startMs(i) + stepMs / 2
                values[i] = ahead.firstOrNull { it.startMs <= ms && ms < it.endMs }?.watts
                minor[i] = prices.firstOrNull { it.startMs <= ms && ms < it.endMs }?.minor
            }
            val known = values.filterNotNull()
            val dom = domain(low = min(0.0, known.minOrNull() ?: 0.0), high = max(0.0, known.maxOrNull() ?: 0.0), previous = previous, floor = floor, top = top)

            val marks = if (kind == Kind.FORECAST) ahead.mapNotNull { s -> s.watts?.let { Mark(s.startMs, s.endMs, it) } } else emptyList()
            val line = forecastLine(marks, fromMs = grid.fromMs, toMs = grid.toMs, domain = dom, size = size)

            val priced = minor.filterNotNull()
            val lo = priced.minOrNull() ?: 0.0
            val hi = priced.maxOrNull() ?: 0.0
            val thirds = minor.map { m ->
                when {
                    m == null -> null
                    !(hi > lo) -> PriceChart.Third.MIDDLE
                    m < lo + (hi - lo) / 3 -> PriceChart.Third.CHEAP
                    m >= lo + 2 * (hi - lo) / 3 -> PriceChart.Third.DEAR
                    else -> PriceChart.Third.MIDDLE
                }
            }
            val levels = minor.map { m ->
                when {
                    m == null -> null
                    !(hi > lo) -> 4
                    else -> 1 + min(7, floor((m - lo) / (hi - lo) * 8).toInt())
                }
            }

            val ticks = ArrayList<Tick>()
            val hour = 3_600_000.0
            var t = clock.alignDown(fromMs, hour) + hour
            while (t <= grid.toMs - hour) {
                val minute = clock.minuteOfDay(t)
                if (minute % 60 == 0 && (minute / 60) % max(1, everyHours) == 0 && t - nowMs >= 1.5 * hour) {
                    ticks.add(Tick(ms = t, label = clock.label(t).take(2)))
                }
                t += hour
            }

            return AheadPicture(
                kind = kind, grid = grid, domain = dom, size = size, values = values.toList(), marks = marks, line = line,
                priceThirds = thirds, priceLevels = levels, nowMs = nowMs, ticks = ticks,
            )
        }

        /** The scale for values from [low] to [high]: as [YDomain.stable], or with its top fixed at [top] unless a value goes past it. */
        public fun domain(low: Double, high: Double, previous: YDomain?, floor: Double, top: Double?): YDomain {
            val stable = YDomain.stable(low = low, high = high, previous = previous, floor = floor)
            if (top == null || !top.isFinite() || !(top > 0)) return stable
            return YDomain(lower = stable.lower, upper = if (high > top) YDomain.nice(high * 1.1) else top)
        }

        /**
         * A forecast's line, Steffen through the middle of each of its own
         * slots across a window from [fromMs] to [toMs], so an hourly
         * forecast on a grid of quarters bends instead of stepping. A slot
         * that holds the window's start also gives it a point there, so the
         * line starts at the left edge. One subpath per run: where the slots
         * stop touching, the line breaks.
         */
        public fun forecastLine(
            marks: List<Mark>,
            fromMs: Double,
            toMs: Double,
            domain: YDomain,
            size: CGSize,
            intervalMeans: Boolean = false,
            notBeforeMs: Double? = null,
        ): ChartPath {
            if (!(toMs > fromMs)) return ChartPath()
            val map = YMap(domain, size.height)
            fun x(ms: Double): Double = ((ms - fromMs) / (toMs - fromMs)) * size.width
            val line = ChartPath.Builder()
            if (intervalMeans) {
                // A zoomed window can fit inside a single forecast interval.
                // Draw that interval's own value, clipped at now, rather than
                // losing it because its midpoint lies outside the viewport.
                // Intervals that meet join in one stepped line, so an hourly
                // forecast that moves hour to hour reads as one shape, not
                // as dashes adrift; a gap in the forecast stays a gap.
                var end: Double? = null
                for (m in marks.sortedBy { it.startMs }) {
                    val a = max(max(m.startMs, fromMs), notBeforeMs ?: fromMs)
                    val b = min(m.endMs, toMs)
                    if (!(b > a) || !m.watts.isFinite()) continue
                    val start = CGPoint(x(a), map.y(m.watts))
                    val joins = end?.let { kotlin.math.abs(it - a) <= 1 } == true
                    line.add(if (joins) ChartPath.Element.Line(start) else ChartPath.Element.Move(start))
                    line.add(ChartPath.Element.Line(CGPoint(x(b), map.y(m.watts))))
                    end = b
                }
                return line.build()
            }
            var run = ArrayList<CGPoint>()
            var end = Double.NEGATIVE_INFINITY
            for (m in marks.sortedBy { it.startMs }) {
                if (!(m.endMs > fromMs && m.startMs < toMs)) continue
                if (m.startMs > end + 1) {
                    line.addMonotone(run)
                    run = ArrayList()
                }
                val mid = (m.startMs + m.endMs) / 2
                if (run.isEmpty() && m.startMs <= fromMs && mid > fromMs) run.add(CGPoint(0.0, map.y(m.watts)))
                run.add(CGPoint(x(mid), map.y(m.watts)))
                end = m.endMs
            }
            line.addMonotone(run)
            return line.build()
        }
    }
}
