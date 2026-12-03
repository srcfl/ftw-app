package energy.ftw.kit.format

import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.Stamped
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.bool
import energy.ftw.kit.support.double
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.optDouble
import energy.ftw.kit.support.optObject
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.string
import energy.ftw.shared.GridGlance
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.charts.SlotGrid
import energy.ftw.shared.charts.YDomain
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What the box says the home saved, from `GET /api/savings/daily`, as the
 * box gave it. A day is the box's row; a week or a month is the box's own
 * totals for that many days. The app adds no money up itself.
 *
 * The comparison is the box's `baseline_cost_ore`: the same use bought
 * from the grid with no solar and no battery. The box also sends a
 * self-consumption baseline, and it is not read: that baseline drains the
 * battery and can read cheaper than what FTW did, so it would call a good
 * day a loss. The twin of Savings.swift; a Swift `Calendar` is a [ZoneId].
 */
public object Savings {
    /** The share of a span's time the box must have priced for its money to stand without "partial". */
    public const val WHOLE_COVERAGE: Double = 0.95

    public enum class Period(public val raw: String) {
        DAY("day"),
        WEEK("week"),
        MONTH("month"),
        ;

        public val label: String
            get() = when (this) {
                DAY -> AppWords.text("Day")
                WEEK -> AppWords.text("Week")
                MONTH -> AppWords.text("Month")
            }
    }

    /** One day's row, or a span's totals, in the box's own figures. */
    public data class Figures(
        /** "2026-10-15"; empty for a span's totals. */
        val day: String,
        /** Whether the box had any price for it. Without one, no money is shown. */
        val priced: Boolean,
        val savedMinor: Double,
        /**
         * The bill over the time the saving compares, the box's
         * `compared_actual_cost_ore` (srcfl/ftw#2144). An older box sends
         * only the whole bill.
         */
        val actualMinor: Double,
        val baselineMinor: Double,
        /** What buying cost and what selling paid. The box gives these per day, not in its totals. */
        val boughtMinor: Double?,
        val soldMinor: Double?,
        val importWh: Double,
        val exportWh: Double,
        /** The share of the time the box knew the home's use and had a price for, 0 to 1: the time the saving compares. */
        val pricedCoverage: Double,
        /** The share of the time the box knew the home's use, 0 to 1. Null from a box that does not say, which counts as the whole time. */
        val historyCoverage: Double? = null,
    ) {
        public val partial: Boolean get() = priced && pricedCoverage < WHOLE_COVERAGE

        internal val json: JsonElement
            get() = buildJsonObject {
                put("day", day)
                put("priced", priced)
                put("savedMinor", savedMinor)
                put("actualMinor", actualMinor)
                put("baselineMinor", baselineMinor)
                boughtMinor?.let { put("boughtMinor", it) }
                soldMinor?.let { put("soldMinor", it) }
                put("importWh", importWh)
                put("exportWh", exportWh)
                put("pricedCoverage", pricedCoverage)
                historyCoverage?.let { put("historyCoverage", it) }
            }

        internal companion object {
            fun decode(e: JsonElement): Figures {
                val m = e as? JsonObject ?: throw JsonShape("a day is not an object")
                return Figures(
                    day = m.string("day"),
                    priced = m.bool("priced"),
                    savedMinor = m.double("savedMinor"),
                    actualMinor = m.double("actualMinor"),
                    baselineMinor = m.double("baselineMinor"),
                    boughtMinor = m.optDouble("boughtMinor"),
                    soldMinor = m.optDouble("soldMinor"),
                    importWh = m.double("importWh"),
                    exportWh = m.double("exportWh"),
                    pricedCoverage = m.double("pricedCoverage"),
                    historyCoverage = m.optDouble("historyCoverage"),
                )
            }
        }
    }

    /** One answer: the days oldest first, and the box's totals for them. */
    public data class Answer(
        val days: List<Figures>,
        val totals: Figures?,
        /** The box's zone, which names its days. */
        val tz: String?,
    ) {
        internal val json: JsonElement
            get() = buildJsonObject {
                put("days", JsonArray(days.map { it.json }))
                totals?.let { put("totals", it.json) }
                tz?.let { put("tz", it) }
            }

        internal companion object {
            fun decode(e: JsonElement): Answer {
                val m = e as? JsonObject ?: throw JsonShape("an answer is not an object")
                return Answer(
                    days = (m.optArray("days") ?: throw JsonShape("days is missing")).map(Figures::decode),
                    totals = m.optObject("totals")?.let(Figures::decode),
                    tz = m.optString("tz"),
                )
            }
        }
    }

    /** The box's answer. A box with no price area answers no days at all. */
    public fun answer(wire: JsonElement?): Answer {
        val days = (wire?.get("days")?.array ?: emptyList()).mapNotNull { row ->
            val day = row["day"]?.string ?: return@mapNotNull null
            if (dayParts(day) == null) return@mapNotNull null
            figures(row, day = day, priced = row["resolution"]?.string != "no_prices")
        }.sortedBy { it.day }
        val totals = wire?.get("totals")?.let { t -> if (t.obj == null) null else figures(t, day = "", priced = days.any { it.priced }) }
        return Answer(days, if (days.isEmpty()) null else totals, wire?.get("tz")?.string)
    }

    internal fun figures(row: JsonElement, day: String, priced: Boolean): Figures {
        fun n(key: String): Double = row[key]?.number ?: 0.0
        fun maybe(key: String): Double? = row[key]?.number
        return Figures(
            day = day,
            priced = priced,
            savedMinor = n("saved_ore"),
            actualMinor = maybe("compared_actual_cost_ore") ?: n("actual_cost_ore"),
            baselineMinor = n("baseline_cost_ore"),
            boughtMinor = maybe("import_cost_ore"),
            soldMinor = maybe("export_revenue_ore"),
            importWh = max(0.0, n("import_wh")),
            exportWh = max(0.0, n("export_wh")),
            pricedCoverage = min(1.0, max(0.0, n("priced_coverage_pct"))),
            historyCoverage = maybe("history_coverage_pct")?.let { min(1.0, max(0.0, it)) },
        )
    }

    /** "2026-10-15" as year, month and day, as Swift's `DateComponents`. */
    public data class DayParts(val year: Int, val month: Int, val dayOfMonth: Int) {
        /** The date, rolled on past a month's end as a Swift `Calendar` makes it. */
        public val date: LocalDate get() = LocalDate.of(year, month, 1).plusDays((dayOfMonth - 1).toLong())
    }

    /** "2026-10-15" as year, month and day. */
    public fun dayParts(day: String): DayParts? {
        val p = day.split('-')
        if (day.length != 10 || p.size != 3) return null
        val y = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        val d = p[2].toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        return DayParts(y, m, d)
    }

    /** The day [ms] falls on, on [zone]: "2026-10-15". */
    public fun dayName(ms: Double, zone: ZoneId): String {
        val d = Instant.ofEpochMilli(floor(ms).toLong()).atZone(zone)
        return "%04d-%02d-%02d".format(d.year, d.monthValue, d.dayOfMonth)
    }

    /** How many days the month so far holds on [zone], today included. */
    public fun monthDays(ms: Double, zone: ZoneId): Int = Instant.ofEpochMilli(floor(ms).toLong()).atZone(zone).dayOfMonth
}

/**
 * The savings screen as values: the hero, two reserved lines under the
 * chart, the bars and the footer, for one period. Built once per change
 * of answer, period or minute. Every figure is the box's.
 */
public data class SavingsGlance(
    val period: Savings.Period,
    val reading: Reading,
    val chart: SavingsChart,
    /** "AS OF 14:32", mono. */
    val footer: String,
    /** Nothing from the box yet: the shape of the screen, redacted. */
    val placeholder: Boolean,
) {
    /** What the hero and the two lines say, for the period or for one day under a finger. */
    public data class Reading(
        /** "18,40", or "—" when the box has no money to say. */
        val figure: String,
        val unit: String,
        /** "Saved today so far", "Cost more 9–15 Oct" */
        val word: String,
        /** "PARTIAL" when the box had prices for less than 95 % of the time. */
        val kicker: String?,
        /** The figure is the box's money, not a dash. */
        val known: Boolean,
        /** Two lines at most. */
        val lines: List<String>,
    )

    /** A day or a span, in words for the hero. */
    internal data class Phrase(val text: String, val isToday: Boolean = false)

    public companion object {
        /**
         * The period from the answer that holds it: the day and the week from
         * the last seven days, the month from the month so far.
         */
        public fun make(period: Savings.Period, answer: Stamped<Savings.Answer>?, problem: String? = null, nowMs: Double, currency: String): SavingsGlance {
            if (answer == null) return waiting(period, problem, currency)
            val a = answer.value
            val zone = EVText.householdZone(boxTZ = a.tz)
            val money = SavingsMoney(currency)
            val today = Savings.dayName(nowMs, zone)
            val footer = footer(answer, nowMs, zone)
            val last = a.days.lastOrNull()
            if (last == null) {
                val reading = Reading(
                    figure = "—", unit = money.unit, word = AppWords.text("Savings"), kicker = null, known = false,
                    lines = listOf(AppWords.text("Your box counts savings once it knows your price area.")),
                )
                return SavingsGlance(period, reading, SavingsChart.EMPTY, footer, placeholder = false)
            }
            // A day's saving is said once the day is over. Mid-day it is not
            // known: a battery charged in the morning for the evening reads as
            // a loss until the evening comes (xorath and Fredrik, 10 Nov 2026).
            val closed = a.days.indexOfLast { it.day != today }.takeIf { it >= 0 }
            val chart = SavingsChart.make(a.days, focus = if (period == Savings.Period.DAY) closed else null, today = today, zone = zone, money = money)
            val reading = when (period) {
                Savings.Period.DAY -> if (closed != null) {
                    val d = a.days[closed]
                    reading(d, `when`(d.day, today, zone), money)
                } else {
                    counting(money)
                }
                Savings.Period.WEEK, Savings.Period.MONTH -> {
                    val first = a.days.firstOrNull()?.day ?: last.day
                    val span = if (first == last.day) `when`(last.day, today, zone) else range(first, last.day, zone)
                    val totals = a.totals
                    if (totals != null) {
                        reading(totals, span, money)
                    } else {
                        val word = if (span.isToday) AppWords.text("Saved today so far") else AppWords.format("Saved %@", span.text)
                        Reading("—", money.unit, word, null, known = false, lines = emptyList())
                    }
                }
            }
            return SavingsGlance(period, reading, chart, footer, placeholder = false)
        }

        /** What the hero and the lines say for one row or one span's totals. */
        internal fun reading(f: Savings.Figures, `when`: Phrase, money: SavingsMoney): Reading {
            if (!f.priced) {
                val word = if (`when`.isToday) AppWords.text("Saved today so far") else AppWords.format("Saved %@", `when`.text)
                return Reading(
                    "—", money.unit, word, null, known = false,
                    lines = listOf(AppWords.text("The box had no prices then, so it counts no money.")),
                )
            }
            val more = f.savedMinor < 0 && money.figure(f.savedMinor) != money.figure(0.0)
            val word = when {
                !more && `when`.isToday -> AppWords.text("Saved today so far")
                more && `when`.isToday -> AppWords.text("Cost more today so far")
                !more -> AppWords.format("Saved %@", `when`.text)
                else -> AppWords.format("Cost more %@", `when`.text)
            }
            val cost = if (f.actualMinor < 0 && money.figure(f.actualMinor) != money.figure(0.0)) {
                AppWords.format("Earned %@", money.text(f.actualMinor))
            } else {
                AppWords.format("Cost %@", money.text(f.actualMinor))
            }
            val lines = mutableListOf(cost + " · " + AppWords.format("with no solar or battery %@", money.text(f.baselineMinor)))
            val bought = f.boughtMinor
            val sold = f.soldMinor
            if (f.partial) {
                lines.add(partialLine(f))
            } else if (bought != null && sold != null) {
                lines.add(AppWords.format("Bought for %@, sold for %@", money.text(bought), money.text(sold)))
            } else {
                lines.add(AppWords.format("Bought %@, sold %@", AppWords.energy(f.importWh), AppWords.energy(f.exportWh)))
            }
            return Reading(
                money.figure(f.savedMinor), money.unit, word,
                kicker = if (f.partial) AppWords.text("PARTIAL") else null, known = true, lines = lines,
            )
        }

        /**
         * Why a partial span is partial (srcfl/ftw#2144): the box did not know
         * the home's use (a device that reported no power, or no record), it
         * had no prices, or both. About 1 % of a day goes unpriced where an
         * interval straddles a price slot, so a price gap must reach 5 % to be
         * named.
         */
        internal fun partialLine(f: Savings.Figures): String {
            val known = f.historyCoverage ?: 1.0
            val home = known < Savings.WHOLE_COVERAGE
            val prices = !home || known - f.pricedCoverage >= 1 - Savings.WHOLE_COVERAGE
            if (home && prices) {
                return AppWords.format("Home use and prices known %@ of the time.", AppWords.percent(f.pricedCoverage * 100))
            }
            if (home) return AppWords.format("The box knew home use for %@ of the time.", AppWords.percent(known * 100))
            return AppWords.format("The box had prices for %@ of the time.", AppWords.percent(f.pricedCoverage * 100))
        }

        /** "today so far" for today, "yesterday", else "Tue 14 Oct". */
        internal fun `when`(day: String, today: String, zone: ZoneId): Phrase {
            if (day == today) return Phrase("", isToday = true)
            if (day == yesterday(today)) return Phrase(AppWords.text("yesterday"))
            return Phrase(dayText(day))
        }

        /** The day before [today], by name. */
        internal fun yesterday(today: String): String? {
            val parts = Savings.dayParts(today) ?: return null
            val before = parts.date.minusDays(1)
            return "%04d-%02d-%02d".format(before.year, before.monthValue, before.dayOfMonth)
        }

        /** Today, before it is over: no figure and no verdict. */
        internal fun counting(money: SavingsMoney): Reading = Reading(
            "—", money.unit, AppWords.text("Today"), null, known = false,
            lines = listOf(AppWords.text("Your box counts the day's saving once the day is over.")),
        )

        /** "Tue 14 Oct" / "tis 14 okt". */
        internal fun dayText(day: String): String {
            val parts = Savings.dayParts(day) ?: return day
            val weekday = EVText.dayLabels[parts.date.dayOfWeek.value - 1]
            return "${AppWords.text(weekday)} ${parts.dayOfMonth} ${AppWords.text(AppWords.monthLabels[parts.month - 1])}"
        }

        /** "9–15 Oct", or "28 Sep–4 Oct" across a month's end. */
        internal fun range(first: String, last: String, @Suppress("UNUSED_PARAMETER") zone: ZoneId): Phrase {
            val a = Savings.dayParts(first)
            val b = Savings.dayParts(last)
            if (a == null || b == null) return Phrase("$first–$last")
            fun month(p: Savings.DayParts) = AppWords.text(AppWords.monthLabels[p.month - 1])
            if (a.month == b.month && a.year == b.year) return Phrase("${a.dayOfMonth}–${b.dayOfMonth} ${month(b)}")
            return Phrase("${a.dayOfMonth} ${month(a)}–${b.dayOfMonth} ${month(b)}")
        }

        /**
         * "AS OF 14:32", or "SAVED ON THIS PHONE · AS OF TUE 23:10" from the
         * cache. The day joins the clock when it is not today.
         */
        internal fun footer(answer: Stamped<Savings.Answer>, nowMs: Double, zone: ZoneId): String {
            var clock = AppWords.clock(answer.asOfMs, zone)
            if (Savings.dayName(answer.asOfMs, zone) != Savings.dayName(nowMs, zone)) {
                val weekday = Instant.ofEpochMilli(floor(answer.asOfMs).toLong()).atZone(zone).dayOfWeek.value
                clock = AppWords.text(EVText.dayLabels[weekday - 1]) + " " + clock
            }
            val asOf = NodeWords.format("AS OF %@", clock)
            return (if (answer.fromCache) NodeWords.text("SAVED ON THIS PHONE") + " · " + asOf else asOf).uppercase()
        }

        /**
         * The shape of the screen before the box has said anything: the hero
         * and the lines redacted, the plot empty. Never a bar the box did not
         * give. A failure says what happens now in their place.
         */
        internal fun waiting(period: Savings.Period, problem: String?, currency: String): SavingsGlance {
            val money = SavingsMoney(currency)
            if (problem != null) {
                val reading = Reading("—", money.unit, AppWords.text("Savings"), null, known = false, lines = listOf(problem))
                return SavingsGlance(period, reading, SavingsChart.EMPTY, " ", placeholder = false)
            }
            val reading = Reading(
                money.figure(1_840.0), money.unit, AppWords.format("Saved %@", AppWords.text("yesterday")), null, known = false,
                lines = listOf(AppWords.text("Reading the savings from your box…")),
            )
            return SavingsGlance(period, reading, SavingsChart.EMPTY, " ", placeholder = true)
        }

        /**
         * History under Month for a month that is over: the box sums savings
         * for the days up to today alone, and the app adds no money up, so the
         * hero says what it shows and why there is no figure.
         */
        public fun pastMonth(month: MonthKey, now: MonthKey, currency: String): SavingsGlance {
            val money = SavingsMoney(currency)
            val reading = Reading("—", money.unit, NodeWords.format("Saved in %@", month.title(now)), null, known = false, lines = emptyList())
            return SavingsGlance(Savings.Period.MONTH, reading, SavingsChart.EMPTY, NodeWords.text("THE BOX COUNTS THIS MONTH ONLY"), placeholder = false)
        }

        /**
         * History's savings line for the span shown: yesterday under Today,
         * the last seven days under Week, the month so far under Month.
         */
        public fun history(
            span: HistorySpan,
            month: MonthKey,
            current: MonthKey,
            week: Stamped<Savings.Answer>?,
            monthSoFar: Stamped<Savings.Answer>?,
            problem: String?,
            nowMs: Double,
            currency: String,
        ): SavingsGlance = when (span) {
            HistorySpan.TODAY -> make(Savings.Period.DAY, week, problem, nowMs, currency)
            HistorySpan.WEEK -> make(Savings.Period.WEEK, week, problem, nowMs, currency)
            HistorySpan.MONTH -> if (month != current) pastMonth(month, current, currency) else make(Savings.Period.MONTH, monthSoFar, problem, nowMs, currency)
        }

        /**
         * The home node's row: "18,40 kr yesterday", or null when the box has
         * no priced row for yesterday. Today is said once it is over.
         */
        public fun row(answer: Stamped<Savings.Answer>?, nowMs: Double, currency: String): String? {
            val a = answer?.value ?: return null
            val zone = EVText.householdZone(boxTZ = a.tz)
            val wanted = yesterday(Savings.dayName(nowMs, zone))
            val day = a.days.lastOrNull { it.day == wanted } ?: return null
            if (!day.priced) return null
            val money = SavingsMoney(currency)
            val more = day.savedMinor < 0 && money.figure(day.savedMinor) != money.figure(0.0)
            return AppWords.format(if (more) "cost %@ more yesterday" else "%@ yesterday", money.text(day.savedMinor))
        }
    }
}

/**
 * Minor units as the hero and the lines write them: two decimals under a
 * hundred, none from there, in the language's way, and never a sign. The
 * words say which side of zero.
 */
public class SavingsMoney(currency: String) {
    public val unit: String = GridGlance.currencyUnit(currency)

    override fun equals(other: Any?): Boolean = other is SavingsMoney && unit == other.unit

    override fun hashCode(): Int = unit.hashCode()

    /** "18,40", "126" */
    public fun figure(minor: Double): String {
        val a = abs(minor) / 100
        return AppWords.decimal(PowerFormat.fixed(a, if (a >= 100) 0 else 2))
    }

    /** "18,40 kr" */
    public fun text(minor: Double): String = figure(minor) + " " + unit

    /** The axis: "20 kr", "0,50 kr". */
    public fun axis(minor: Double): String {
        val a = abs(minor) / 100
        val digits = if (a >= 1 || a == 0.0) 0 else 2
        return AppWords.decimal(PowerFormat.fixed(a, digits)) + " " + unit
    }
}

/**
 * A bar per day, as values: the box's saving per day in minor units, the
 * day still filling, the days the box priced only in part, the tag and
 * the hero's reading under a finger, and the labels under the plot.
 */
public data class SavingsChart(
    /** Saved per day, minor units; null when the box had no price that day. */
    val values: List<Double?>,
    /** Today, still counting: no bar until the day is over. */
    val today: Int?,
    val partial: Set<Int>,
    /** The Day view's day, in full ink among the week. */
    val focus: Int?,
    val domain: YDomain,
    /** "TUE 14 OCT  18,40 KR" */
    val tags: List<String>,
    val labels: List<Label>,
    val landmarks: Set<Int>,
    /** The top of the scale, "20 kr", and the bottom when a day cost more. */
    val top: String,
    val bottom: String?,
    /** The hero and the lines for each day under a finger. */
    val readings: List<SavingsGlance.Reading>,
) {
    public data class Label(
        val index: Int,
        val text: String,
        /** Placed first, before the rest that have room. */
        val first: Boolean,
    )

    public val count: Int get() = values.size
    public val isEmpty: Boolean get() = values.isEmpty()

    /** One slot per day, as wide as the plot over the count. */
    public val grid: SlotGrid
        get() = SlotGrid(firstMs = 0.0, stepMs = 1.0, count = values.size, fromMs = 0.0, toMs = max(values.size, 1).toDouble())

    public companion object {
        internal val EMPTY: SavingsChart = SavingsChart(
            values = emptyList(), today = null, partial = emptySet(), focus = null, domain = YDomain(0.0, 100.0),
            tags = emptyList(), labels = emptyList(), landmarks = emptySet(), top = "", bottom = null, readings = emptyList(),
        )

        internal fun make(days: List<Savings.Figures>, focus: Int?, today: String, zone: ZoneId, money: SavingsMoney): SavingsChart {
            val values: List<Double?> = days.map { if (it.priced && it.day != today) it.savedMinor else null }
            val known = values.filterNotNull()
            val domain = YDomain.stable(low = known.minOrNull() ?: 0.0, high = known.maxOrNull() ?: 0.0, floor = 100.0)
            val todayIndex = days.indexOfLast { it.day == today }.takeIf { it >= 0 }
            val landmarks = LinkedHashSet<Int>()
            if (todayIndex != null) landmarks.add(todayIndex)
            val hi = known.maxOrNull()
            if (hi != null && hi > 0) values.indexOfFirst { it == hi }.takeIf { it >= 0 }?.let(landmarks::add)
            val lo = known.minOrNull()
            if (lo != null && lo < 0) values.indexOfFirst { it == lo }.takeIf { it >= 0 }?.let(landmarks::add)

            val tags = days.map { d ->
                val name = if (d.day == today) AppWords.text("TODAY") else SavingsGlance.dayText(d.day)
                when {
                    d.day == today -> name.uppercase()
                    !d.priced -> (name + "  " + AppWords.text("NO PRICES")).uppercase()
                    else -> (name + "  " + money.text(d.savedMinor) + (if (d.partial) " · " + AppWords.text("PARTIAL") else "")).uppercase()
                }
            }
            val readings = days.map { d ->
                if (d.day == today) SavingsGlance.counting(money) else SavingsGlance.reading(d, SavingsGlance.`when`(d.day, today, zone), money)
            }

            // A week names each day; a month names the first of each week.
            val labels = ArrayList<Label>()
            for ((i, d) in days.withIndex()) {
                val parts = Savings.dayParts(d.day) ?: continue
                if (d.day == today) {
                    labels.add(Label(i, AppWords.text("TODAY"), first = true))
                } else if (days.size <= 7) {
                    labels.add(Label(i, AppWords.text(EVText.dayLabels[parts.date.dayOfWeek.value - 1]).uppercase(), first = false))
                } else if ((parts.dayOfMonth - 1) % 7 == 0) {
                    labels.add(Label(i, parts.dayOfMonth.toString(), first = false))
                }
            }
            return SavingsChart(
                values = values,
                today = todayIndex,
                partial = days.indices.filter { days[it].partial }.toSet(),
                focus = focus,
                domain = domain,
                tags = tags,
                labels = labels,
                landmarks = landmarks,
                top = money.axis(domain.upper),
                bottom = if (domain.lower < 0) money.axis(domain.lower) else null,
                readings = readings,
            )
        }
    }
}
