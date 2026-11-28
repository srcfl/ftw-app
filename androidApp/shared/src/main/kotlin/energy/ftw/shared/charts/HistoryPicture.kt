package energy.ftw.shared.charts

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Today or the last two days for one or more series on one chart, built
 * once per change of data off the main thread. Every series has its own
 * line, band, body and holes; they share the slots and one stable scale
 * that holds every band, so adding a series re-fits the scale by the same
 * rules and taking one away never changes what the others say.
 *
 * Today sits on a fixed day from midnight to midnight: the line grows to
 * the right through the day and the hours ahead stay empty, so neither the
 * scale nor the slots move as the day goes on.
 */
public data class HistoryPicture(
    /** In the order given; the first is the chart's own series. */
    val layers: List<Layer>,
    val grid: SlotGrid,
    val domain: YDomain,
    val size: CGSize,
    val nowMs: Double?,
    /** The last slot with data in any series: a finger stops there, since the slots after it have not happened. */
    val limit: Int?,
    /** When the newest data is more than a slot old: where it ends. */
    val asOfMs: Double?,
    val ticks: List<Tick>,
) {
    /** One series on the chart, by the key its caller gave it. */
    public data class Layer(
        val key: String,
        val series: ChartSeries,
        /** What the box plans or forecasts for the rest of the window, drawn as Ahead draws it, from now on. */
        val ghost: Ghost?,
    )

    /**
     * The hours after now as the ghost of the plan or the forecast: a
     * plan's slots as faint bars, a forecast as a dashed line through its
     * own slots' middles. On the window's own x, so it meets the measured
     * line at now.
     */
    public data class Ghost(
        val kind: AheadPicture.Kind,
        /** The plan's slots across the window: `fromMs` and `toMs` are the window's, so a slot's x is the chart's. */
        val grid: SlotGrid,
        val values: List<Double?>,
        /** A forecast's line on the picture's scale; empty for a plan. */
        val line: ChartPath,
    ) {
        public companion object {
            /**
             * The ghost of [slots] in a window from [fromMs] to [toMs], from
             * the slot that holds [nowMs]: one grid step, the shortest slot.
             */
            internal fun build(kind: AheadPicture.Kind, slots: List<AheadPicture.Mark>, fromMs: Double, toMs: Double, nowMs: Double, domain: YDomain, size: CGSize): Ghost? {
                val after = slots.filter { it.endMs > nowMs && it.startMs < toMs && it.endMs > it.startMs }.sortedBy { it.startMs }
                val first = after.firstOrNull() ?: return null
                val stepMs = max(60_000.0, after.minOfOrNull { it.endMs - it.startMs } ?: 900_000.0)
                val count = max(1, ceil((min(toMs, after.maxOfOrNull { it.endMs } ?: toMs) - first.startMs) / stepMs).toInt())
                val grid = SlotGrid(firstMs = first.startMs, stepMs = stepMs, count = count, fromMs = fromMs, toMs = toMs)
                val values = (0 until count).map { i ->
                    val ms = grid.startMs(i) + stepMs / 2
                    after.firstOrNull { it.startMs <= ms && ms < it.endMs }?.watts
                }
                val line = if (kind == AheadPicture.Kind.FORECAST) AheadPicture.forecastLine(after, fromMs = fromMs, toMs = toMs, domain = domain, size = size) else ChartPath()
                return Ghost(kind = kind, grid = grid, values = values, line = line)
            }
        }
    }

    /** A time label: "06", or a weekday at midnight on two days. */
    public data class Tick(val ms: Double, val label: String)

    /** One series as its caller hands it over. */
    public data class Input(val key: String, val samples: List<ChartSample>)

    public val stepMs: Double get() = grid.stepMs

    /**
     * Where the data reaches across a plot [width] wide, for the corner
     * words: each slot's band of every series, and each ghost's slots.
     */
    public fun reach(width: Double): List<ChartReach> {
        val out = ArrayList<ChartReach>()
        for (layer in layers) {
            for (b in layer.series.buckets) {
                val lo = b.low ?: continue
                val hi = b.high ?: continue
                out.add(ChartReach(x = grid.x(atMs = b.atMs, width = width), low = lo, high = hi))
            }
            val ghost = layer.ghost ?: continue
            for (i in ghost.values.indices) {
                val v = ghost.values[i] ?: continue
                out.add(ChartReach(x = ghost.grid.x(atMs = ghost.grid.startMs(i), width = width), low = v, high = v))
            }
        }
        return out
    }

    public companion object {
        /**
         * [inputs] in drawing order, the chart's own series first.
         * [everyHours] spaces the time labels; [weekday] names a midnight on
         * two days. [ahead], per key, is the plan or the forecast for the
         * slots after now: its ghost fills the rest of the window, and the
         * scale holds it too, so the whole day reads as one picture.
         */
        public fun build(
            inputs: List<Input>,
            ahead: Map<String, TimelineReading.Ahead> = emptyMap(),
            fromMs: Double,
            toMs: Double,
            nowMs: Double?,
            size: CGSize,
            previous: YDomain? = null,
            floor: Double = 1.0,
            clock: ZoneClock,
            everyHours: Int = 6,
            weekday: ((Double) -> String)? = null,
            observationExtent: ClosedFloatingPointRange<Double>? = null,
            sampleSteps: Map<String, Double> = emptyMap(),
            words: ReadoutWords,
        ): HistoryPicture {
            // One scale for every series: the union of their bands.
            val stepMs = max(sampleSteps.values.maxOrNull() ?: 300_000.0, DisplayBucket.stepMs(spanMs = toMs - fromMs, width = size.width))
            var low = 0.0
            var high = 0.0
            for (input in inputs) {
                val e = DisplayBucket.extent(DisplayBucket.buckets(input.samples, sampleMs = sampleSteps[input.key] ?: 300_000.0, stepMs = stepMs, fromMs = fromMs, toMs = toMs, clock = clock))
                low = min(low, e.low)
                high = max(high, e.high)
                val plan = ahead[input.key]
                if (nowMs != null && plan != null) {
                    for (m in plan.slots) {
                        if (!(m.endMs > max(nowMs, fromMs) && m.startMs < toMs)) continue
                        low = min(low, m.watts)
                        high = max(high, m.watts)
                    }
                }
            }
            if (observationExtent != null) {
                low = min(low, observationExtent.start)
                high = max(high, observationExtent.endInclusive)
            }
            val domain = YDomain.stable(low = low, high = high, previous = previous, floor = floor)
            val layers = inputs.map { input ->
                Layer(
                    key = input.key,
                    series = ChartSeries.history(
                        input.samples, sampleMs = sampleSteps[input.key] ?: 300_000.0, fromMs = fromMs, toMs = toMs, nowMs = nowMs, size = size,
                        clock = clock, domain = domain, displayStepMs = stepMs, words = words,
                    ),
                    ghost = nowMs?.let { now -> ahead[input.key]?.let { Ghost.build(it.kind, it.slots, fromMs, toMs, now, domain, size) } },
                )
            }
            val grid = layers.firstOrNull()?.series?.grid ?: SlotGrid(firstMs = fromMs, stepMs = stepMs, count = 0, fromMs = fromMs, toMs = toMs)
            val limit = layers.mapNotNull { it.series.lastData }.maxOrNull()

            // The newest data, and whether it is more than a slot behind now.
            var asOf: Double? = null
            if (nowMs != null && limit != null) {
                // A slot still filling ends where its five-minute means end.
                val newest = layers.mapNotNull { layer ->
                    val i = layer.series.lastData ?: return@mapNotNull null
                    val b = layer.series.buckets[i]
                    min(b.endMs, b.startMs + b.count * (sampleSteps[layer.key] ?: 300_000.0))
                }.maxOrNull() ?: grid.endMs(limit)
                if (nowMs - newest > stepMs) asOf = newest
            }

            // Whole local hours a few apart, a weekday at midnight when
            // asked, and none within an hour of the right edge.
            val ticks = ArrayList<Tick>()
            val hour = 3_600_000.0
            var t = clock.alignDown(fromMs, hour)
            if (t < fromMs) t += hour
            while (t <= toMs - hour) {
                val minute = clock.minuteOfDay(t)
                if (minute % 60 == 0 && (minute / 60) % max(1, everyHours) == 0) {
                    val label = if (minute == 0 && weekday != null) weekday(t) else clock.label(t).take(2)
                    ticks.add(Tick(ms = t, label = label))
                }
                t += hour
            }

            return HistoryPicture(layers = layers, grid = grid, domain = domain, size = size, nowMs = nowMs, limit = limit, asOfMs = asOf, ticks = ticks)
        }

        /** Local midnight before [ms] and the next one, through any turn of the clocks: Today's fixed window. */
        public fun day(ms: Double, clock: ZoneClock): Pair<Double, Double> {
            val start = clock.startOfDayMs(ms)
            return start to clock.plusDaysMs(start, 1)
        }

        /** The last two days to now, on the five-minute step, so the window changes once per tile and not every second. */
        public fun twoDays(nowMs: Double): Pair<Double, Double> {
            val to = ceil(nowMs / 300_000) * 300_000
            return (to - 48 * 3_600_000) to to
        }
    }
}
