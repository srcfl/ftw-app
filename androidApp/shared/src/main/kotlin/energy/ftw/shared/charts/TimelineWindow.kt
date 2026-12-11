package energy.ftw.shared.charts

import energy.ftw.shared.Haptic

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * An elapsed-time window, independent of the data that arrives in it. A
 * node opens on today, midnight to midnight on the household's clock,
 * which rolls to the next day at midnight. After a pan or a pinch the
 * window follows now while now is in it, so a view pinched in on the last
 * minutes is live, and holds still once now has left it, so yesterday
 * stays yesterday. A finger keeps its time through a pan or a zoom,
 * including across a daylight-saving turn.
 *
 * A value: [follow] and [returnToToday] give the window they lead to,
 * where Swift mutates it in place.
 */
@ConsistentCopyVisibility
@MustUseReturnValues
public data class TimelineWindow private constructor(
    val fromMs: Double,
    val toMs: Double,
    /** Today's window, as a view opens: it rolls at midnight. */
    val isToday: Boolean,
    /** Where now sits while the window follows it; null once now has left. */
    val nowFraction: Double?,
) {
    public val spanMs: Double get() = toMs - fromMs

    /** Moves on its own: today at midnight, or with now. */
    public val followsNow: Boolean get() = isToday || nowFraction != null

    /** An end of the zoom: the closest a pinch goes, or the whole reach. */
    public enum class ZoomEnd { CLOSEST, WIDEST }

    /** The end of the zoom this window sits at, if any. */
    public val zoomEnd: ZoomEnd?
        get() = when {
            spanMs <= MINIMUM_SPAN_MS + 1 -> ZoomEnd.CLOSEST
            spanMs >= MAXIMUM_SPAN_MS - 1 -> ZoomEnd.WIDEST
            else -> null
        }

    /**
     * A reading or a minute moves the window only as it follows: today
     * rolls at midnight, a window with now in it keeps now where it was.
     */
    public fun follow(nowMs: Double, clock: ZoneClock): TimelineWindow {
        if (isToday) {
            val next = today(nowMs, clock)
            return if (next.fromMs != fromMs) next else this
        }
        val f = nowFraction ?: return this
        val span = spanMs
        val from = nowMs - f * span
        return copy(fromMs = from, toMs = from + span)
    }

    /**
     * The window carried along with now, as [follow] would leave it: a view
     * draws this between gestures.
     */
    public fun following(nowMs: Double, clock: ZoneClock): TimelineWindow = follow(nowMs, clock)

    /** Back to today, as the view opened. */
    public fun returnToToday(nowMs: Double, clock: ZoneClock): TimelineWindow = today(nowMs, clock)

    public fun time(fraction: Double): Double = fromMs + min(max(fraction, 0.0), 1.0) * spanMs

    /**
     * Transform the window saved when the gesture started. [anchor] is the
     * first finger/centroid's fraction, [destination] its new one. This is
     * absolute from that saved window, never an accumulated delta.
     */
    public fun transformed(anchor: Double, destination: Double, magnification: Double, nowMs: Double): TimelineWindow {
        if (!(anchor.isFinite() && destination.isFinite() && magnification.isFinite() && magnification > 0)) return this
        val span = min(max(spanMs / magnification, MINIMUM_SPAN_MS), MAXIMUM_SPAN_MS)
        val wanted = fromMs + anchor * spanMs - destination * span
        val lower = nowMs - HISTORY_MS
        val upper = nowMs + AHEAD_MS - span
        val start = min(max(wanted, lower), upper)
        // A gesture that leaves the window where it was keeps it today's.
        val today = isToday && abs(start - fromMs) < 1 && abs(span - spanMs) < 1
        val f = (nowMs - start) / span
        return TimelineWindow(fromMs = start, toMs = start + span, isToday = today, nowFraction = if (today || f < 0 || f > 1) null else f)
    }

    override fun equals(other: Any?): Boolean =
        other is TimelineWindow && fromMs == other.fromMs && toMs == other.toMs && isToday == other.isToday && nowFraction == other.nowFraction

    override fun hashCode(): Int = 31 * (31 * (fromMs + 0.0).hashCode() + (toMs + 0.0).hashCode()) + isToday.hashCode()

    public companion object {
        public const val HISTORY_MS: Double = 48 * 3_600_000.0

        /**
         * A day and a little: today's end on the 25-hour day the clock
         * turns back stays in reach from its first hour, and so does the
         * plan's night.
         */
        public const val AHEAD_MS: Double = 30 * 3_600_000.0
        public const val MINIMUM_SPAN_MS: Double = 5 * 60_000.0

        /** A pinch that reaches an end of the zoom snaps, once per arrival. */
        public fun zoomHaptic(from: ZoomEnd?, to: ZoomEnd?): Haptic? = if (to == null || to == from) null else Haptic.SNAP

        /** The whole reach, two days back and the day ahead, at once. */
        public const val MAXIMUM_SPAN_MS: Double = HISTORY_MS + AHEAD_MS

        /** Where now sits in a window made around it. */
        public const val NOW_POSITION: Double = 0.85

        /**
         * A window of [spanMs] around now, now at [nowAt] of it, following
         * it: the car's view opens on the night ahead this way.
         */
        public fun around(nowMs: Double, spanMs: Double = 3_600_000.0, nowAt: Double = NOW_POSITION): TimelineWindow {
            val span = min(max(spanMs, MINIMUM_SPAN_MS), MAXIMUM_SPAN_MS)
            val at = min(max(nowAt, 0.0), 1.0)
            val from = nowMs - span * at
            return TimelineWindow(fromMs = from, toMs = from + span, isToday = false, nowFraction = at)
        }

        /**
         * The window a chart already draws, as one that can be moved: it
         * follows now while now is inside it, so a finger that lands on the
         * price chart takes it from exactly where it was drawn.
         */
        public fun drawn(fromMs: Double, toMs: Double, nowMs: Double): TimelineWindow {
            val span = min(max(toMs - fromMs, MINIMUM_SPAN_MS), MAXIMUM_SPAN_MS)
            val f = (nowMs - fromMs) / span
            return TimelineWindow(fromMs = fromMs, toMs = fromMs + span, isToday = false, nowFraction = if (f < 0 || f > 1) null else f)
        }

        /** Today on [clock]: from its midnight to the next one, 23 or 25 hours on a day the clock turns. */
        public fun today(nowMs: Double, clock: ZoneClock): TimelineWindow = day(nowMs, nowMs, clock)

        /**
         * The whole day [ofMs] falls in, midnight to midnight on [clock]. It
         * is today's window when that day holds now, so it rolls at
         * midnight as a node's does; a day behind stays where it is.
         * History's rows open the price on their own day this way.
         */
        public fun day(ofMs: Double, nowMs: Double, clock: ZoneClock): TimelineWindow {
            val start = clock.startOfDayMs(ofMs)
            val end = clock.plusDaysMs(start, 1)
            return TimelineWindow(fromMs = start, toMs = end, isToday = start <= nowMs && nowMs < end, nowFraction = null)
        }
    }
}

/**
 * A stored interval mean and a source observation remain different kinds
 * of evidence even when they share one chart. A history mean is never
 * resampled into seconds or added to live energy a second time.
 */
public sealed interface TimelineReading {
    public data class Mean(val startMs: Double, val endMs: Double, override val watts: Double) : TimelineReading

    public data class Observation(val atMs: Double, override val watts: Double, val seen: Boolean) : TimelineReading

    public data object Fetching : TimelineReading {
        override val watts: Double? get() = null
    }

    public data object Missing : TimelineReading {
        override val watts: Double? get() = null
    }

    public data class Forecast(val startMs: Double, val endMs: Double, override val watts: Double) : TimelineReading

    public data class Plan(val startMs: Double, val endMs: Double, override val watts: Double) : TimelineReading

    public val watts: Double?

    /** What the box plans or forecasts after now, and of which kind. */
    public data class Ahead(val kind: AheadPicture.Kind, val slots: List<AheadPicture.Mark>)

    public companion object {
        /**
         * A nearby observation wins over an overlapping interval mean.
         * Across a source silence the stored mean can still be read as a
         * mean, but never as a fresh observation. A confirmed history hole
         * stays empty.
         */
        public fun at(
            ms: Double,
            history: List<ChartSample>,
            sampleMs: Double = 300_000.0,
            observations: List<LiveSample>,
            gapMs: Double,
            nowMs: Double,
            ahead: Ahead? = null,
        ): TimelineReading {
            if (ms > nowMs) {
                val mark = ahead?.slots?.firstOrNull { it.startMs <= ms && ms < it.endMs } ?: return Missing
                return if (ahead.kind == AheadPicture.Kind.PLAN) {
                    Plan(startMs = max(nowMs, mark.startMs), endMs = mark.endMs, watts = mark.watts)
                } else {
                    Forecast(startMs = max(nowMs, mark.startMs), endMs = mark.endMs, watts = mark.watts)
                }
            }
            val seen = observations.filter { it.t <= nowMs && it.v.isFinite() }
            val i = SlotGrid.nearest(seen.map { it.t }, ms)
            if (i != null && abs(seen[i].t - ms) <= gapMs / 2) {
                val point = seen[i]
                return Observation(atMs = point.t, watts = point.v, seen = point.seen)
            }
            val sample = history.firstOrNull { it.startMs <= ms && ms < it.startMs + sampleMs } ?: return Missing
            // An open bucket is energy so far divided by its whole length,
            // not the mean power over the seconds that have elapsed.
            if (!(sample.startMs + sampleMs <= nowMs)) return Fetching
            val watts = sample.value
            if (watts == null || !watts.isFinite()) return if (sample.fetching) Fetching else Missing
            return Mean(startMs = sample.startMs, endMs = sample.startMs + sampleMs, watts = watts)
        }
    }
}

/**
 * Recorded energy inside the visible past only. Source observations and
 * projections are deliberately not inputs, so neither can count twice.
 */
public data class TimelineEnergy(
    val inWh: Double = 0.0,
    val outWh: Double = 0.0,
    val knownMs: Double = 0.0,
    val fetchingMs: Double = 0.0,
    val missingMs: Double = 0.0,
    /**
     * A boundary cuts a stored interval: its share uses that interval's
     * mean, so the UI marks the energy as an estimate.
     */
    val prorated: Boolean = false,
) {
    public companion object {
        public fun recorded(samples: List<ChartSample>, sampleMs: Double = 300_000.0, fromMs: Double, toMs: Double, nowMs: Double): TimelineEnergy {
            val pastEnd = min(toMs, nowMs)
            if (!(pastEnd > fromMs)) return TimelineEnergy()
            val closedUntil = floor(nowMs / sampleMs) * sampleMs
            val until = min(pastEnd, closedUntil)
            var inWh = 0.0
            var outWh = 0.0
            var knownMs = 0.0
            var fetchingMs = max(0.0, pastEnd - max(fromMs, closedUntil))
            var prorated = false
            for (sample in samples) {
                if (!(sample.startMs + sampleMs <= nowMs)) continue
                val duration = max(0.0, min(sample.startMs + sampleMs, until) - max(sample.startMs, fromMs))
                if (!(duration > 0)) continue
                val watts = sample.value
                if (watts != null && watts.isFinite()) {
                    if (duration < sampleMs) prorated = true
                    knownMs += duration
                    if (watts >= 0) inWh += watts * duration / 3_600_000 else outWh -= watts * duration / 3_600_000
                } else if (sample.fetching) {
                    fetchingMs += duration
                }
            }
            val missingMs = max(0.0, pastEnd - fromMs - knownMs - fetchingMs)
            return TimelineEnergy(inWh = inWh, outWh = outWh, knownMs = knownMs, fetchingMs = fetchingMs, missingMs = missingMs, prorated = prorated)
        }
    }
}
