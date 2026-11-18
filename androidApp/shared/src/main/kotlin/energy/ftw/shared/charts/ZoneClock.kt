package energy.ftw.shared.charts

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

/**
 * The clock of one time zone: made once and kept, and "07:00" labels from
 * minute-of-day arithmetic over a table. Nothing that runs per touch or
 * per slot builds a formatter.
 *
 * Swift keeps a `Calendar` beside the zone for what arithmetic cannot do;
 * here java.time does that work, in [startOfDayMs] and [plusDaysMs].
 */
public class ZoneClock private constructor(public val zone: ZoneId) {
    /** How far the zone's clock is ahead of UTC at a moment. */
    public fun offsetMs(ms: Double): Double = zone.rules.getOffset(instant(ms)).totalSeconds * 1000.0

    /** The local minute of the day, 0 to 1439. */
    public fun minuteOfDay(ms: Double): Int = wrap(floor((ms + offsetMs(ms)) / 60_000).toLong(), 1440)

    /** "07:00". */
    public fun label(ms: Double): String = label(minute = minuteOfDay(ms))

    /** "07:00:42", for the live curve's seconds. */
    public fun seconds(ms: Double): String {
        val local = ms + offsetMs(ms)
        val s = wrap(floor(local / 1000).toLong(), 60)
        return label(minute = wrap(floor(local / 60_000).toLong(), 1440)) + ":" + twoDigits[s]
    }

    /**
     * The start of the local slot [stepMs] long that holds [ms], so a half
     * hour starts at :00 or :30 on the wall clock in every zone.
     */
    public fun alignDown(ms: Double, stepMs: Double): Double {
        val off = offsetMs(ms)
        return floor((ms + off) / stepMs) * stepMs - off
    }

    /** The first moment of the local day that holds [ms], as `Calendar.startOfDay`. */
    public fun startOfDayMs(ms: Double): Double = toMs(zoned(ms).toLocalDate().atStartOfDay(zone))

    /**
     * [days] days on from [ms] at the same wall time, as
     * `Calendar.date(byAdding: .day)`: a day the clock turns is 23 or 25
     * hours long.
     */
    public fun plusDaysMs(ms: Double, days: Long): Double = toMs(zoned(ms).plusDays(days))

    /** [ms] on the zone's wall clock. */
    public fun zoned(ms: Double): ZonedDateTime = ZonedDateTime.ofInstant(instant(ms), zone)

    override fun equals(other: Any?): Boolean = other is ZoneClock && other.zone == zone

    override fun hashCode(): Int = zone.hashCode()

    override fun toString(): String = "ZoneClock(${zone.id})"

    public companion object {
        private val clocks = ConcurrentHashMap<String, ZoneClock>()

        /** The clock of a zone, made the first time anyone asks for it. */
        public fun of(zone: ZoneId): ZoneClock = clocks.getOrPut(zone.id) { ZoneClock(zone) }

        /** "07:00" for a minute of the day, wrapping past midnight. */
        public fun label(minute: Int): String = labels[wrap(minute.toLong(), 1440)]

        private fun wrap(v: Long, n: Int): Int {
            val r = (v % n).toInt()
            return if (r < 0) r + n else r
        }

        private val twoDigits: List<String> = (0 until 60).map { if (it < 10) "0$it" else "$it" }
        private val labels: List<String> = (0 until 1440).map { twoDigits[it / 60] + ":" + twoDigits[it % 60] }

        /**
         * A moment in ms as an Instant, held inside the range java.time can
         * hold. Fractions of a millisecond are kept, as `Date` keeps them.
         */
        internal fun instant(ms: Double): Instant {
            if (ms.isNaN()) return Instant.EPOCH
            val s = floor(ms / 1000)
            if (s >= Instant.MAX.epochSecond.toDouble()) return Instant.MAX
            if (s <= Instant.MIN.epochSecond.toDouble()) return Instant.MIN
            val nanos = ((ms / 1000 - s) * 1e9).toLong().coerceIn(0, 999_999_999)
            return Instant.ofEpochSecond(s.toLong(), nanos)
        }

        internal fun toMs(t: ZonedDateTime): Double = t.toEpochSecond() * 1000.0 + t.nano / 1e6
    }
}
