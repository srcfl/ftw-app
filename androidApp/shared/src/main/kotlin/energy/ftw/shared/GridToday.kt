package energy.ftw.shared

import energy.ftw.shared.charts.ZoneClock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Today over the grid, as the app leaves it for the grid widget: what the
 * home bought and sold since midnight and what that cost, as the box
 * counted and priced it, and the grid's power a quarter hour at a time.
 *
 * Every number here is the box's. The app computes no cost: the totals are
 * `GET /api/savings/daily` as the box answered it, and the quarters are the
 * box's own five-minute history of `grid_w`, the series the grid's node
 * view draws. The record's JSON comes with the widgets (A9).
 */
public data class GridTodayEntry(
    /** The box's own name for the day, "2026-10-13", on its clock. */
    val day: String,
    /** Local midnight the day starts at, and the next one. */
    val dayStartMs: Double,
    val dayEndMs: Double,
    val importWh: Double,
    val exportWh: Double,
    /**
     * Import cost less export revenue, in minor units (öre, cents), as the
     * box priced it quarter by quarter. Null when the box had no prices.
     */
    val costMinor: Double?,
    /** The share of the day so far the box had a price for, 0 to 1. */
    val pricedCoverage: Double,
    val currency: String,
    /** The household's time zone, as the box names it. */
    val timeZone: String?,
    /**
     * From midnight to the moment of the read, in order. Quarters after it
     * are not here: the rest of the day has not happened.
     */
    val quarters: List<Quarter>,
) : CacheValue {
    override val cacheVersion: Int get() = VERSION

    /**
     * One quarter hour of the grid. Both are magnitudes in watts, each the
     * mean over the part of the quarter the box has a record for, so a
     * quarter can hold some of each. Both null: the box has no record.
     */
    public data class Quarter(
        val startMs: Double,
        /** Mean power bought, never negative. */
        val importW: Double?,
        /** Mean power sold, never negative. */
        val exportW: Double?,
    ) {
        public val measured: Boolean get() = importW != null || exportW != null
    }

    /** One history step: its start, its length and its site-signed watts, or none. */
    public data class Step(val startMs: Double, val stepMs: Double, val watts: Double?)

    public companion object {
        public const val NAME: String = "grid-today"
        public const val VERSION: Int = 1

        /** The chart's step. */
        public const val QUARTER_MS: Double = 900_000.0

        /**
         * Quarter hours from history steps of any length, weighted by how
         * much of each step falls in each quarter. A step without a value is
         * a hole and adds nothing, so a quarter the box has no record for
         * stays empty; nothing is bridged. Watts are site-signed: positive
         * is bought.
         */
        public fun quarters(steps: List<Step>, dayStartMs: Double, untilMs: Double): List<Quarter> {
            val count = max(0, ceil((untilMs - dayStartMs) / QUARTER_MS).toInt())
            if (count <= 0) return emptyList()
            val bought = DoubleArray(count)
            val sold = DoubleArray(count)
            val covered = DoubleArray(count)
            for (s in steps) {
                val w = s.watts
                if (w == null || !w.isFinite() || !(s.stepMs > 0)) continue
                val a = max(s.startMs, dayStartMs)
                val b = min(s.startMs + s.stepMs, untilMs)
                if (!(b > a)) continue
                var q = floor((a - dayStartMs) / QUARTER_MS).toInt()
                while (q < count) {
                    val qa = dayStartMs + q * QUARTER_MS
                    val overlap = min(b, qa + QUARTER_MS) - max(a, qa)
                    if (overlap <= 0) break
                    bought[q] += max(0.0, w) * overlap
                    sold[q] += max(0.0, -w) * overlap
                    covered[q] += overlap
                    q += 1
                }
            }
            return (0 until count).map { q ->
                val start = dayStartMs + q * QUARTER_MS
                if (!(covered[q] > 0)) {
                    Quarter(startMs = start, importW = null, exportW = null)
                } else {
                    Quarter(startMs = start, importW = (bought[q] / covered[q]).rounded(), exportW = (sold[q] / covered[q]).rounded())
                }
            }
        }

        /**
         * The box's "2026-10-13" as local midnight and the next one, on the
         * household's calendar. Null for a day that does not parse.
         */
        public fun bounds(day: String, zone: ZoneId): Pair<Double, Double>? {
            val parts = day.split("-").mapNotNull { it.toLongOrNull() }
            if (parts.size != 3) return null
            // A year java.time cannot hold is refused, never wrapped into one
            // it can.
            val year = parts[0]
            if (year < Year.MIN_VALUE || year > Year.MAX_VALUE) return null
            val date = try {
                // Foundation's calendar takes a month or a day past its end
                // and carries it; java.time does so through plus.
                LocalDate.of(year.toInt(), 1, 1).plusMonths(parts[1] - 1).plusDays(parts[2] - 1)
            } catch (_: DateTimeException) {
                return null
            } catch (_: ArithmeticException) {
                return null
            }
            val start = date.atStartOfDay(zone)
            val end = start.plusDays(1)
            return ZoneClock.toMs(start) to ZoneClock.toMs(end)
        }

        /** "2026-10-13" for the day [ms] falls on, on the household's calendar. */
        public fun dayName(ms: Double, zone: ZoneId): String {
            val d = ZoneClock.of(zone).zoned(ms).toLocalDate()
            return String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", d.year, d.monthValue, d.dayOfMonth)
        }
    }
}
