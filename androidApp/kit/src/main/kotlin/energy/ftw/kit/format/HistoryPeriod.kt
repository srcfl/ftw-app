package energy.ftw.kit.format

import energy.ftw.kit.state.NodeWords
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import kotlin.math.floor

/**
 * History's header: what the rows tell. Today is the day the tiles draw,
 * as before; a week is the last seven days on the household's clock,
 * today last; a month is a calendar month, this one unless the viewer
 * stepped back (HannesB, 21 Nov 2026; Fredrik chose these three first).
 * The twin of HistoryPeriod.swift; a Swift `Calendar` is a [ZoneId] here.
 */
public enum class HistorySpan(public val raw: String) {
    TODAY("today"),
    WEEK("week"),
    MONTH("month"),
    ;

    public val label: String
        get() = when (this) {
            TODAY -> NodeWords.text("Today")
            WEEK -> NodeWords.text("Week")
            MONTH -> NodeWords.text("Month")
        }

    public companion object {
        public fun of(raw: String?): HistorySpan? = entries.firstOrNull { it.raw == raw }
    }
}

/** A calendar month, "2026-11", as the box names it in `?month=`. */
public class MonthKey(year: Int, month: Int) : Comparable<MonthKey> {
    public val year: Int

    /** 1 to 12. */
    public val month: Int

    init {
        val index = year * 12 + (month - 1)
        this.year = floor(index.toDouble() / 12).toInt()
        this.month = index - this.year * 12 + 1
    }

    override fun toString(): String = "%04d-%02d".format(year, month)

    public fun adding(months: Int): MonthKey = MonthKey(year, month + months)

    override fun compareTo(other: MonthKey): Int = compareValuesBy(this, other, { it.year }, { it.month })

    override fun equals(other: Any?): Boolean = other is MonthKey && year == other.year && month == other.month

    override fun hashCode(): Int = year * 12 + month

    /** "November", or "November 2025" in another year than [now]'s. */
    public fun title(now: MonthKey): String {
        val name = NodeWords.text(NAMES[month - 1])
        return if (year == now.year) name else "$name $year"
    }

    public companion object {
        /** "2026-11"; null for anything else. */
        public fun of(name: String): MonthKey? {
            val p = name.split('-')
            if (name.length != 7 || p.size != 2) return null
            val y = p[0].toIntOrNull() ?: return null
            val m = p[1].toIntOrNull() ?: return null
            if (m !in 1..12) return null
            return MonthKey(y, m)
        }

        /** The month [ms] falls in on [zone]. */
        public fun of(ms: Double, zone: ZoneId): MonthKey {
            val d = Instant.ofEpochMilli(floor(ms).toLong()).atZone(zone)
            return MonthKey(d.year, d.monthValue)
        }

        internal val NAMES: List<String> = listOf(
            "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
        )
    }
}

/**
 * One day on the household's clock: midnight to the next midnight, so 23
 * or 25 hours on the days the clocks change.
 */
public data class PeriodDay(
    /** "2026-11-21", as the box names its days. */
    val key: String,
    val startMs: Double,
    val endMs: Double,
) {
    public val lengthMs: Double get() = endMs - startMs
}

/**
 * A week or a month of days, oldest first, on the household's clock. The
 * days after today in the current month are in it, not begun, so a month
 * always spans its whole width.
 */
public data class HistoryPeriod(
    val kind: Kind,
    val days: List<PeriodDay>,
    /** Today's place among [days], or null for a month that is over. */
    val todayIndex: Int?,
) {
    public sealed interface Kind {
        public data object Week : Kind

        public data class Month(val month: MonthKey) : Kind
    }

    /** The days begun by now: up to today, or all of a month that is over. */
    public val begun: List<PeriodDay> get() = days.take(todayIndex?.let { it + 1 } ?: days.size)

    /** The period is still running: today is in it. */
    public val isOpen: Boolean get() = todayIndex != null

    /** A name that holds for as long as the period is the same days. */
    public val id: String
        get() = when (kind) {
            Kind.Week -> "week ${days.lastOrNull()?.key ?: ""}"
            is Kind.Month -> "month ${kind.month}"
        }

    /** Over the rows: "15–21 NOV · SO FAR", "NOVEMBER · SO FAR", "OCTOBER". */
    public fun title(nowMs: Double, zone: ZoneId): String {
        val name = when (kind) {
            Kind.Week -> SavingsGlance.range(days.firstOrNull()?.key ?: "", days.lastOrNull()?.key ?: "", zone).text
            is Kind.Month -> kind.month.title(now = MonthKey.of(nowMs, zone))
        }
        return (if (isOpen) name + " · " + NodeWords.text("so far") else name).uppercase()
    }

    /**
     * The labels under the strips, at their days: each weekday for a week,
     * the first of each week of a month, and today.
     */
    public fun axis(zone: ZoneId): List<AxisLabel> = days.mapIndexedNotNull { i, d ->
        if (i == todayIndex && kind == Kind.Week) return@mapIndexedNotNull AxisLabel(i, AppWords.text("TODAY"))
        val parts = Savings.dayParts(d.key) ?: return@mapIndexedNotNull null
        when (kind) {
            Kind.Week -> {
                val weekday = Instant.ofEpochMilli(floor(d.startMs).toLong()).atZone(zone).dayOfWeek.value
                AxisLabel(i, AppWords.text(EVText.dayLabels[weekday - 1]).uppercase())
            }
            is Kind.Month -> if ((parts.dayOfMonth - 1) % 7 == 0) AxisLabel(i, parts.dayOfMonth.toString()) else null
        }
    }

    public data class AxisLabel(val index: Int, val text: String)

    public companion object {
        /** The seven days ending today. */
        public fun week(nowMs: Double, zone: ZoneId): HistoryPeriod {
            val today = Instant.ofEpochMilli(floor(nowMs).toLong()).atZone(zone).toLocalDate()
            val days = days(today.minusDays(6), count = 7, zone = zone)
            return HistoryPeriod(Kind.Week, days, todayIndex = days.size - 1)
        }

        /** Every day of [month], or null for a month that has not begun. */
        public fun month(month: MonthKey, nowMs: Double, zone: ZoneId): HistoryPeriod? {
            if (month > MonthKey.of(nowMs, zone)) return null
            val ym = YearMonth.of(month.year, month.month)
            val days = days(ym.atDay(1), count = ym.lengthOfMonth(), zone = zone)
            val today = Savings.dayName(nowMs, zone)
            return HistoryPeriod(Kind.Month(month), days, todayIndex = days.indexOfFirst { it.key == today }.takeIf { it >= 0 })
        }

        /**
         * [count] days from [first], each from its own midnight: a calendar
         * step, never 24 hours, so a day the clocks change keeps its length.
         */
        internal fun days(first: LocalDate, count: Int, zone: ZoneId): List<PeriodDay> {
            val out = ArrayList<PeriodDay>(count)
            var day = first
            for (i in 0 until count) {
                val startMs = day.atStartOfDay(zone).toInstant().toEpochMilli().toDouble()
                val next = day.plusDays(1)
                out.add(PeriodDay(Savings.dayName(startMs, zone), startMs, next.atStartOfDay(zone).toInstant().toEpochMilli().toDouble()))
                day = next
            }
            return out
        }
    }
}

/**
 * How far the month can step: never past this month, and never before the
 * earliest month the box can serve.
 */
public data class MonthSteps(val back: Boolean, val forward: Boolean) {
    public companion object {
        public fun of(month: MonthKey, current: MonthKey, earliest: MonthKey?): MonthSteps =
            MonthSteps(back = earliest?.let { month > it } ?: true, forward = month < current)
    }
}
