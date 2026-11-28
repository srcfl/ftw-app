package energy.ftw.shared.charts

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One of the box's five-minute means, or none where it has no record. */
public data class ChartSample(
    val startMs: Double,
    val value: Double?,
    /** A hole whose tile is on its way, not one the box has no record for. */
    val fetching: Boolean = false,
)

/**
 * A display bucket: the five-minute means that fall in one slot of the
 * chart, and what they add up to. Nothing in it is invented.
 */
public data class ChartBucket(
    val startMs: Double,
    val endMs: Double,
    /** The exact mean of the five-minute means it holds; null when it holds none. */
    val mean: Double?,
    /** The lowest and the highest of those means. */
    val low: Double?,
    val high: Double?,
    /** How many five-minute means it holds. */
    val count: Int,
    /**
     * Where its point sits: the middle of the means it holds, so a bucket
     * still filling draws its mean so far where that data is.
     */
    val atMs: Double,
    /** Energy into and out of the site over its means, in watt-hours. */
    val inWh: Double,
    val outWh: Double,
    /** It holds no mean, and one of its holes is on its way. */
    val fetching: Boolean = false,
)

/**
 * The smallest bucket of 5, 15, 30 or 60 minutes that leaves each point at
 * least 6 pt of width: Today on a phone is 30 minutes and 48 hours 60,
 * about 48 slots of 7 pt each, the thumb rule of the plan strip. A line
 * with a point every 1 pt draws every step between neighbours as a tooth.
 */
public object DisplayBucket {
    public val stepsMs: List<Double> = listOf(300_000.0, 900_000.0, 1_800_000.0, 3_600_000.0)
    public const val MIN_WIDTH: Double = 6.0

    /** The lowest and highest five-minute mean over some buckets, with zero. */
    public data class Extent(val low: Double, val high: Double)

    public fun stepMs(spanMs: Double, width: Double): Double {
        if (!(spanMs > 0 && width > 0)) return stepsMs[0]
        return stepsMs.firstOrNull { (it / spanMs) * width >= MIN_WIDTH } ?: stepsMs[stepsMs.size - 1]
    }

    /**
     * Five-minute means gathered into buckets [stepMs] long on the local
     * clock, from the one that holds [fromMs] to the one that holds the
     * moment before [toMs]. A mean outside the window counts nowhere.
     */
    public fun buckets(samples: List<ChartSample>, sampleMs: Double = 300_000.0, stepMs: Double, fromMs: Double, toMs: Double, clock: ZoneClock): List<ChartBucket> {
        if (!(toMs > fromMs && stepMs > 0)) return emptyList()
        val origin = clock.alignDown(fromMs, stepMs)
        val count = ceil((toMs - origin) / stepMs).toInt()
        val sum = DoubleArray(count)
        val at = DoubleArray(count)
        val inWh = DoubleArray(count)
        val outWh = DoubleArray(count)
        val low = DoubleArray(count) { Double.POSITIVE_INFINITY }
        val high = DoubleArray(count) { Double.NEGATIVE_INFINITY }
        val held = IntArray(count)
        val coming = BooleanArray(count)
        val whPerW = sampleMs / 3_600_000
        for (s in samples) {
            if (!(s.startMs >= fromMs && s.startMs < toMs)) continue
            val k = min(max(floor((s.startMs - origin) / stepMs).toInt(), 0), count - 1)
            val v = s.value
            if (v == null) {
                if (s.fetching) coming[k] = true
                continue
            }
            sum[k] += v
            held[k] += 1
            low[k] = min(low[k], v)
            high[k] = max(high[k], v)
            at[k] += s.startMs + sampleMs / 2
            if (v >= 0) inWh[k] += v * whPerW else outWh[k] -= v * whPerW
        }
        val out = ArrayList<ChartBucket>(count)
        for (k in 0 until count) {
            val start = origin + k * stepMs
            val n = held[k]
            out.add(
                ChartBucket(
                    startMs = start,
                    endMs = start + stepMs,
                    mean = if (n > 0) sum[k] / n else null,
                    low = if (n > 0) low[k] else null,
                    high = if (n > 0) high[k] else null,
                    count = n,
                    atMs = if (n > 0) at[k] / n else (max(start, fromMs) + min(start + stepMs, toMs)) / 2,
                    inWh = inWh[k],
                    outWh = outWh[k],
                    fetching = n == 0 && coming[k],
                ),
            )
        }
        return out
    }

    /** The lowest and highest five-minute mean over the buckets, with zero. */
    public fun extent(buckets: List<ChartBucket>): Extent {
        var low = 0.0
        var high = 0.0
        for (b in buckets) {
            val lo = b.low
            val hi = b.high
            if (lo != null && hi != null) {
                low = min(low, lo)
                high = max(high, hi)
            }
        }
        return Extent(low, high)
    }
}

/**
 * A history chart's geometry, built once per change of data off the main
 * thread: its slots, its stable domain, the line, band and body in screen
 * points, where each slot's value sits, and its readout table. A view only
 * reads it.
 */
public data class ChartSeries(
    val grid: SlotGrid,
    val buckets: List<ChartBucket>,
    val domain: YDomain,
    val size: CGSize,
    /** The line, one subpath per run of data: a gap stays a break. */
    val line: ChartPath,
    /** The same curves closed on zero. */
    val body: ChartPath,
    /**
     * How far the five-minute means swung inside each slot: one shape per
     * run, from the slot highs' curve over to the slot lows' curve. A
     * steady load hides it under the line; an on/off load shows it.
     */
    val band: ChartPath,
    /** Where each slot's value sits on the line; null in a gap. */
    val points: List<CGPoint?>,
    /** Where each slot's highest and lowest five-minute mean sit. */
    val highs: List<CGPoint?>,
    val lows: List<CGPoint?>,
    /**
     * Holes on their way, and holes the box has no record for, as slots. A
     * slot after now is neither: it has not happened.
     */
    val fetching: List<IntRange>,
    val missing: List<IntRange>,
    /**
     * A dashed straight line across each hole on its way, from the measured
     * slot before it to the one after: an estimate, never a value.
     */
    val estimate: ChartPath,
    /** The last slot with data. */
    val lastData: Int?,
    val readouts: ReadoutTable,
) {
    /** The line, the body and the band, made together. */
    public data class Paths(val line: ChartPath, val body: ChartPath, val band: ChartPath)

    /**
     * Part way from [old] to this series, [progress] from 0 to 1: each slot
     * both have moves from its old mean and swing to its new one, matched
     * by slot; a slot only this one has is drawn as it is. Null when the
     * two do not share their slots and scale: then nothing morphs.
     */
    public fun blended(old: ChartSeries, progress: Double): Paths? {
        if (!(progress < 1 && old.grid == grid && old.domain == domain && old.points.size == points.size)) return null
        val k = min(max(progress, 0.0), 1.0)
        fun mix(a: List<CGPoint?>, b: List<CGPoint?>): List<CGPoint?> = a.zip(b) { o, n ->
            when {
                n == null -> null
                o == null -> n
                else -> CGPoint(o.x + (n.x - o.x) * k, o.y + (n.y - o.y) * k)
            }
        }
        return paths(points = mix(old.points, points), highs = mix(old.highs, highs), lows = mix(old.lows, lows), baseline = YMap(domain, size.height).baseline)
    }

    public companion object {
        /**
         * The history of one node between [fromMs] and [toMs] on a plot of
         * [size]. [previous] is the domain on screen (or the cached day's),
         * so the axis holds still. [nowMs] and [landmarksMs] mark slots that
         * earn a light impact, besides the slots with the highest and lowest
         * five-minute mean.
         */
        public fun history(
            samples: List<ChartSample>,
            sampleMs: Double = 300_000.0,
            fromMs: Double,
            toMs: Double,
            nowMs: Double? = null,
            size: CGSize,
            previous: YDomain? = null,
            floor: Double = 1.0,
            clock: ZoneClock,
            landmarksMs: List<Double> = emptyList(),
            domain: YDomain? = null,
            displayStepMs: Double? = null,
            words: ReadoutWords,
        ): ChartSeries {
            val stepMs = displayStepMs ?: max(sampleMs, DisplayBucket.stepMs(spanMs = toMs - fromMs, width = size.width))
            val buckets = DisplayBucket.buckets(samples, sampleMs = sampleMs, stepMs = stepMs, fromMs = fromMs, toMs = toMs, clock = clock)
            val grid = SlotGrid(firstMs = buckets.firstOrNull()?.startMs ?: fromMs, stepMs = stepMs, count = buckets.size, fromMs = fromMs, toMs = toMs)

            // The domain holds the band, not just the means, so the highest
            // five-minute mean always fits. Several series on one chart
            // share one, given.
            val extent = DisplayBucket.extent(buckets)
            val dom = domain ?: YDomain.stable(low = extent.low, high = extent.high, previous = previous, floor = floor)
            val map = YMap(dom, size.height)

            val points = arrayOfNulls<CGPoint>(buckets.size)
            val highPoints = arrayOfNulls<CGPoint>(buckets.size)
            val lowPoints = arrayOfNulls<CGPoint>(buckets.size)
            for ((i, b) in buckets.withIndex()) {
                val m = b.mean ?: continue
                val lo = b.low ?: continue
                val hi = b.high ?: continue
                val x = grid.x(atMs = b.atMs, width = size.width)
                points[i] = CGPoint(x, map.y(m))
                highPoints[i] = CGPoint(x, map.y(hi))
                lowPoints[i] = CGPoint(x, map.y(lo))
            }
            val drawn = paths(points = points.toList(), highs = highPoints.toList(), lows = lowPoints.toList(), baseline = map.baseline)

            // Holes: on their way, or none on record, but only before now.
            val until = nowMs ?: toMs
            val fetching = ArrayList<IntRange>()
            val missing = ArrayList<IntRange>()
            val estimate = ChartPath.Builder()
            var i = 0
            while (i < buckets.size) {
                if (!(buckets[i].mean == null && buckets[i].startMs < until)) {
                    i += 1
                    continue
                }
                val coming = buckets[i].fetching
                var j = i
                while (j + 1 < buckets.size && buckets[j + 1].mean == null && buckets[j + 1].startMs < until && buckets[j + 1].fetching == coming) j += 1
                if (coming) {
                    fetching.add(i..j)
                    if (i > 0 && j + 1 < buckets.size) {
                        val a = points[i - 1]
                        val b = points[j + 1]
                        if (a != null && b != null) {
                            estimate.add(ChartPath.Element.Move(a))
                            estimate.add(ChartPath.Element.Line(b))
                        }
                    }
                } else {
                    missing.add(i..j)
                }
                i = j + 1
            }
            val lastData = buckets.indexOfLast { it.mean != null }.takeIf { it >= 0 }

            val whenList = ArrayList<String>(buckets.size)
            val what = ArrayList<String>(buckets.size)
            val inWh = ArrayList<Double>(buckets.size + 1).apply { add(0.0) }
            val outWh = ArrayList<Double>(buckets.size + 1).apply { add(0.0) }
            var highest: Pair<Int, Double>? = null
            var lowest: Pair<Int, Double>? = null
            // Each slot ends where the next starts: one clock label per edge.
            val edges = buckets.map { clock.label(max(it.startMs, fromMs)) }.toMutableList()
            buckets.lastOrNull()?.let { edges.add(clock.label(min(it.endMs, toMs))) }
            for ((k, b) in buckets.withIndex()) {
                whenList.add(edges[k] + "–" + edges[k + 1])
                val m = b.mean
                val lo = b.low
                val hi = b.high
                if (m != null && lo != null && hi != null) {
                    what.add(if (lo == hi) words.value(m) else words.value(m) + " · " + words.range(lo, hi))
                    if (hi > 0 && hi > (highest?.second ?: 0.0)) highest = k to hi
                    if (lo < 0 && lo < (lowest?.second ?: 0.0)) lowest = k to lo
                } else {
                    what.add(words.none)
                }
                inWh.add(inWh[k] + b.inWh)
                outWh.add(outWh[k] + b.outWh)
            }

            // As on the live trace: the high, the low, and the slots at each
            // end of a run of data, where a hole begins or ends.
            val landmarks = LinkedHashSet<Int>()
            highest?.let { landmarks.add(it.first) }
            lowest?.let { landmarks.add(it.first) }
            for ((k, b) in buckets.withIndex()) {
                if (b.mean == null) continue
                val before = k == 0 || buckets[k - 1].mean == null
                val after = k == buckets.size - 1 || buckets[k + 1].mean == null
                if (before || after) landmarks.add(k)
            }
            for (ms in listOfNotNull(nowMs) + landmarksMs) {
                if (!(ms >= fromMs && ms < toMs)) continue
                grid.index(atMs = ms)?.let { landmarks.add(it) }
            }

            return ChartSeries(
                grid = grid,
                buckets = buckets,
                domain = dom,
                size = size,
                line = drawn.line,
                body = drawn.body,
                band = drawn.band,
                points = points.toList(),
                highs = highPoints.toList(),
                lows = lowPoints.toList(),
                fetching = fetching,
                missing = missing,
                estimate = estimate.build(),
                lastData = lastData,
                readouts = ReadoutTable(`when` = whenList, what = what, inWh = inWh, outWh = outWh, landmarks = landmarks),
            )
        }

        /**
         * The line, body and band through slot points: one run per stretch
         * of slots with data, so a hole stays a break. The body is the
         * line's own curve closed on zero; the band runs from the highs'
         * curve back along the lows'.
         */
        public fun paths(points: List<CGPoint?>, highs: List<CGPoint?>, lows: List<CGPoint?>, baseline: Double): Paths {
            val line = ChartPath.Builder()
            val body = ChartPath.Builder()
            val band = ChartPath.Builder()
            val run = ArrayList<CGPoint>()
            val hi = ArrayList<CGPoint>()
            val lo = ArrayList<CGPoint>()
            fun endRun() {
                val start = line.count
                line.addMonotone(run)
                if (run.size > 1) {
                    body.addAll(line.elements.subList(start, line.count))
                    body.add(ChartPath.Element.Line(CGPoint(run[run.size - 1].x, baseline)))
                    body.add(ChartPath.Element.Line(CGPoint(run[0].x, baseline)))
                    body.add(ChartPath.Element.Close)
                    band.addBand(highs = hi, lows = lo)
                }
                run.clear()
                hi.clear()
                lo.clear()
            }
            for (k in points.indices) {
                val p = points[k]
                val h = highs[k]
                val l = lows[k]
                if (p == null || h == null || l == null) {
                    endRun()
                    continue
                }
                run.add(p)
                hi.add(h)
                lo.add(l)
            }
            endRun()
            return Paths(line.build(), body.build(), band.build())
        }
    }
}
