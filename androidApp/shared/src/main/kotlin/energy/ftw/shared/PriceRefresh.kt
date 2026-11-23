package energy.ftw.shared

import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId

/**
 * When the app asks the system to wake it for tomorrow's prices.
 *
 * The day-ahead market publishes tomorrow around 12:45, and the box asks
 * it once an hour, so the box holds tomorrow some time between then and
 * about 13:45. The app asks to run just after 13:05, and again every half
 * hour until the box has tomorrow. The system decides when, or whether, it
 * runs: this is the earliest, never a promise.
 */
public object PriceRefresh {
    public const val HOUR: Int = 13
    public const val MINUTE: Int = 5

    /** How soon to ask again when the box did not have tomorrow yet. */
    public const val RETRY_MS: Double = 30 * 60_000.0

    /** No retries after this hour; the next try is tomorrow's. */
    public const val LAST_RETRY_HOUR: Int = 20

    /**
     * The earliest the next refresh should run, given when the prices the
     * widgets hold run out. [zone] is the calendar's, the phone's own by
     * default as Swift's `Calendar.current`.
     */
    public fun next(afterMs: Double, pricesEndMs: Double?, zone: ZoneId = ZoneId.systemDefault()): Double {
        val clock = ZoneClock.of(zone)
        val today = clock.zoned(afterMs).toLocalDate()
        fun at(day: Long, h: Int, m: Int): Double = ZoneClock.toMs(today.plusDays(day).atTime(h, m).atZone(zone))
        val publish = at(0, HOUR, MINUTE)
        if (afterMs < publish) return publish
        val endOfTomorrow = at(2, 0, 0)
        if (pricesEndMs != null && pricesEndMs >= endOfTomorrow) return at(1, HOUR, MINUTE)
        val retry = afterMs + RETRY_MS
        return if (retry <= at(0, LAST_RETRY_HOUR, 0)) retry else at(1, HOUR, MINUTE)
    }

    /**
     * How often the widgets would like a fresh plan. The system decides
     * when it actually runs the refresh, if at all; this is only the
     * earliest.
     */
    public const val PLAN_EVERY_MS: Double = 30 * 60_000.0

    /**
     * The earliest the refresh should run for the widgets: for tomorrow's
     * prices, or for the box's newest plan, whichever comes first.
     */
    public fun nextWake(afterMs: Double, pricesEndMs: Double?, zone: ZoneId = ZoneId.systemDefault()): Double =
        minOf(next(afterMs, pricesEndMs, zone), afterMs + PLAN_EVERY_MS)
}
