package energy.ftw.shared

import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartSample
import energy.ftw.shared.charts.ChartSeries
import energy.ftw.shared.charts.ReadoutWords
import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * The grid widget at one moment, worked out from a [GridTodayEntry] alone:
 * today's net energy with its direction and both sides of it, today's cost
 * as the box priced it, and the day as a chart on a fixed 00–24 axis, in
 * the app's grammar: one signed line with its body, buying above zero and
 * selling below, magenta both ways.
 *
 * Net alone is never shown as if it were the bill: the line under it
 * always holds what was bought and what was sold. After local midnight a
 * record from yesterday is not today's, so the widget says today's figures
 * have not come yet rather than showing yesterday as today.
 *
 * Swift takes a `Calendar`; here the household's zone does its work.
 */
public object GridGlance {
    /** The symbol beside the cost on iPhone: the grid's own on Now, so one thing has one look. */
    public const val SYMBOL: String = "bolt.fill"

    /** Below this share of the day priced, the cost is marked partial. */
    public const val FULL_COVERAGE: Double = 0.95

    /**
     * The chart's scale never shrinks below a kilowatt each way it has, so
     * a quiet day's noise stays small.
     */
    public const val FLOOR_W: Double = 1_000.0

    public enum class State {
        /** The app has left nothing: not paired, or signed out. */
        NOTHING,

        /** Today's figures, as of `readAtMs`. */
        TODAY,

        /** The record is from a day before this moment's: past midnight, before the app has read the new day. */
        NEW_DAY,
    }

    /** Which way the day leans, net. */
    public enum class Direction {
        /** The home took more from the grid than it gave: ↓. */
        FROM_GRID,

        /** It gave more than it took: ↑. */
        TO_GRID,

        /** Even, to the tenth of a kWh. */
        EVEN,
    }

    /** A label on an axis, at a value in chart units. */
    public data class Tick(val value: Double, val label: String)

    public data class Moment(
        val atMs: Double,
        val state: State,
        /** When the app read these figures from the box. */
        val readAtMs: Double?,
        val direction: Direction,
        /** "1,8": net, never signed; the word under it says which way. */
        val netText: String?,
        val unit: String,
        /** "köpt netto", "sålt netto": which way the day leans, in words. */
        val netWord: String?,
        /** "in 6,5 · ut 8,3 kWh" */
        val inOutText: String?,
        /** "12,40" or "−4,20". Null when the box had no prices. */
        val costText: String?,
        /** "kr" */
        val costUnit: String,
        /** The day so far earned more than it cost. */
        val earned: Boolean,
        /** The box priced less than [FULL_COVERAGE] of the day. */
        val partial: Boolean,
        /** "delvis", "inga priser", or null. */
        val costNote: String?,
        /** "kl 16:55", or "senast mån 23:55" once the day has turned. */
        val timeText: String?,
        /** Why there is nothing for today. */
        val emptyText: String?,
        /** The fixed axis: local midnight to the next. */
        val dayStartMs: Double,
        val dayEndMs: Double,
        /**
         * The grid's net power each quarter the box has, signed as the
         * site's watts: positive bought, negative sold. Null where the box
         * has no record. Nothing after the read: it has not happened.
         */
        val samples: List<ChartSample>,
        /** 00, 06, 12, 18, 24 on the household's clock. */
        val xTicks: List<Tick>,
        val timeZone: ZoneId,
        /** What a screen reader reads for the whole widget. */
        val spoken: String,
    ) {
        public val isGrey: Boolean get() = state != State.TODAY
        public val hasChart: Boolean get() = samples.any { it.value != null }

        /**
         * The day's geometry on a plot of [size], as the app draws a node's
         * Today: one point per slot of at least 6 pt (60 minutes on the
         * small widget, 30 on the medium), each the exact mean of its
         * quarters, through a Steffen curve that never overshoots, with its
         * body and the band of the quarters it holds. A hole the box has no
         * record for stays a break.
         */
        public fun series(size: CGSize): ChartSeries = ChartSeries.history(
            samples,
            sampleMs = GridTodayEntry.QUARTER_MS,
            fromMs = dayStartMs,
            toMs = dayEndMs,
            nowMs = readAtMs?.let { min(it, dayEndMs) },
            size = size,
            floor = FLOOR_W,
            clock = ZoneClock.of(timeZone),
            words = ReadoutWords(value = { "" }, range = { _, _ -> "" }, none = ""),
        )
    }

    /** "↑ BUYING" over zero and "↓ SELLING" under it, where the chart has room on that side. */
    public fun upWord(language: GridLanguage = GridLanguage.current): String = "↑ " + language.text(GridWord.BUYING)
    public fun downWord(language: GridLanguage = GridLanguage.current): String = "↓ " + language.text(GridWord.SELLING)

    // The timeline

    /**
     * One moment now and one at the next local midnight, where today's
     * figures turn into yesterday's. The app reloads the timeline when it
     * writes, so nothing here asks to be woken.
     */
    public fun moments(read: CacheRead<GridTodayEntry>?, nowMs: Double, zone: ZoneId? = null, language: GridLanguage = GridLanguage.current): List<Moment> {
        val tz = zone ?: householdZone(read?.value?.timeZone)
        val now = moment(read, atMs = nowMs, zone = tz, language = language)
        if (read == null || now.state != State.TODAY) return listOf(now)
        val clock = ZoneClock.of(tz)
        val midnight = clock.plusDaysMs(clock.startOfDayMs(nowMs), 1)
        return listOf(now, moment(read, atMs = midnight, zone = tz, language = language))
    }

    public fun moment(read: CacheRead<GridTodayEntry>?, atMs: Double, zone: ZoneId? = null, language: GridLanguage = GridLanguage.current): Moment {
        val t = atMs
        val tz = zone ?: householdZone(read?.value?.timeZone)
        if (read == null) {
            return empty(t, State.NOTHING, readAtMs = null, text = language.text(GridWord.OPEN_TO_SEE), time = null, day = dayBounds(t, tz), zone = tz)
        }
        val e = read.value
        if (e.day < GridTodayEntry.dayName(t, tz)) {
            return empty(
                t, State.NEW_DAY, readAtMs = read.record.readAtMs, text = language.text(GridWord.NEW_DAY),
                time = language.format(GridWord.LAST, clockText(read.record.readAtMs, t, tz, language)), day = dayBounds(t, tz), zone = tz,
            )
        }

        val format = Format(language)
        val netWh = e.importWh - e.exportWh
        val netText = format.kwh(abs(netWh))
        val direction = if (netText == format.kwh(0.0)) Direction.EVEN else if (netWh > 0) Direction.FROM_GRID else Direction.TO_GRID
        val inOut = language.format(GridWord.IN_OUT, format.kwh(e.importWh), format.kwh(e.exportWh))

        val cost = e.costMinor?.let { format.money(it) }
        val partial = e.costMinor != null && e.pricedCoverage < FULL_COVERAGE
        val note = if (e.costMinor == null) language.text(GridWord.NO_PRICES) else if (partial) language.text(GridWord.PARTIAL) else null
        val unit = currencyUnit(e.currency)

        val time = language.format(GridWord.AT, clockText(read.record.readAtMs, t, tz, language))

        val spoken = ArrayList<String>()
        spoken.add(
            when (direction) {
                Direction.FROM_GRID -> language.format(GridWord.SPOKEN_FROM, netText)
                Direction.TO_GRID -> language.format(GridWord.SPOKEN_TO, netText)
                Direction.EVEN -> language.format(GridWord.SPOKEN_EVEN, netText)
            },
        )
        spoken.add(inOut)
        if (cost != null) spoken.add(language.format(if (cost.isNegative) GridWord.SPOKEN_EARNED else GridWord.SPOKEN_COST, "${cost.magnitude} $unit"))
        if (note != null) spoken.add(note)
        spoken.add(time)

        val word = when (direction) {
            Direction.FROM_GRID -> GridWord.BOUGHT_NET
            Direction.TO_GRID -> GridWord.SOLD_NET
            Direction.EVEN -> GridWord.EVEN_NET
        }

        return Moment(
            atMs = t, state = State.TODAY, readAtMs = read.record.readAtMs,
            direction = direction, netText = netText, unit = "kWh", netWord = language.text(word), inOutText = inOut,
            costText = cost?.shown, costUnit = unit, earned = cost?.isNegative ?: false,
            partial = partial, costNote = note, timeText = time, emptyText = null,
            dayStartMs = e.dayStartMs, dayEndMs = e.dayEndMs,
            samples = samples(e.quarters, e.dayStartMs, e.dayEndMs),
            xTicks = xTicks(e.dayStartMs, e.dayEndMs, tz),
            timeZone = tz, spoken = spoken.joinToString(". "),
        )
    }

    private fun empty(t: Double, state: State, readAtMs: Double?, text: String, time: String?, day: Pair<Double, Double>, zone: ZoneId): Moment = Moment(
        atMs = t, state = state, readAtMs = readAtMs, direction = Direction.EVEN, netText = null, unit = "kWh", netWord = null, inOutText = null,
        costText = null, costUnit = "", earned = false, partial = false, costNote = null, timeText = time, emptyText = text,
        dayStartMs = day.first, dayEndMs = day.second, samples = emptyList(),
        xTicks = xTicks(day.first, day.second, zone), timeZone = zone,
        spoken = listOfNotNull(text, time).joinToString(". "),
    )

    internal fun dayBounds(t: Double, zone: ZoneId): Pair<Double, Double> {
        val clock = ZoneClock.of(zone)
        val start = clock.startOfDayMs(t)
        return start to clock.plusDaysMs(start, 1)
    }

    // The chart

    /**
     * Each quarter's net power, site-signed: what it bought less what it
     * sold, both means over the part of the quarter the box recorded. A
     * quarter without a record stays empty, so the line breaks there.
     */
    internal fun samples(quarters: List<GridTodayEntry.Quarter>, dayStartMs: Double, dayEndMs: Double): List<ChartSample> =
        quarters.filter { it.startMs >= dayStartMs && it.startMs < dayEndMs }.map { q ->
            ChartSample(startMs = q.startMs, value = if (q.measured) (q.importW ?: 0.0) - (q.exportW ?: 0.0) else null)
        }

    /**
     * 00, 06, 12, 18 and 24, on the household's clock, so a day that
     * changes to or from summer time still puts noon at 12.
     */
    internal fun xTicks(dayStartMs: Double, dayEndMs: Double, zone: ZoneId): List<Tick> {
        val day = ZoneClock.of(zone).zoned(dayStartMs).toLocalDate()
        val out = listOf(0, 6, 12, 18).map { h -> Tick(value = ZoneClock.toMs(day.atTime(h, 0).atZone(zone)), label = Clock.two(h)) }.toMutableList()
        out.add(Tick(value = dayEndMs, label = "24"))
        return out
    }

    /**
     * "16:55" on the household's clock, or "mån 23:55" when that is not the
     * moment's day: a widget can sit unread past midnight.
     */
    internal fun clockText(ms: Double, t: Double, zone: ZoneId, language: GridLanguage): String {
        val clock = ZoneClock.of(zone)
        val at = clock.zoned(ms)
        val hm = Clock.two(at.hour) + ":" + Clock.two(at.minute)
        if (at.toLocalDate() == clock.zoned(t).toLocalDate()) return hm
        return Clock.weekday(at.toLocalDate(), language.locale) + " " + hm
    }

    // Figures

    internal data class Money(
        /** "−4,20", "12,40" */
        val shown: String,
        /** "4,20", for a sentence that names the direction in words. */
        val magnitude: String,
        val isNegative: Boolean,
    )

    internal class Format(val language: GridLanguage) {
        /** One decimal, always, with the language's mark: "6,5", "12,0". */
        fun kwh(wh: Double): String = language.decimal(PowerFormat.fixed(maxOf(0.0, wh) / 1000, 1))

        /**
         * Major units from minor: two decimals under a hundred, none from
         * there. A minus sign, not a hyphen, and none on a zero.
         */
        fun money(minor: Double): Money {
            val a = abs(minor / 100)
            val digits = if (a >= 100) 0 else 2
            val figure = PowerFormat.fixed(a, digits)
            val body = language.decimal(figure)
            val negative = minor < 0 && figure != PowerFormat.fixed(0.0, digits)
            return Money(shown = (if (negative) "−" else "") + body, magnitude = body, isNegative = negative)
        }
    }

    /** "kr" for the Nordic crowns, "€" for the euro, else the code. */
    public fun currencyUnit(code: String): String = when (val c = code.uppercase(Locale.ROOT)) {
        "SEK", "NOK", "DKK", "" -> "kr"
        "EUR" -> "€"
        else -> c
    }

    public fun title(language: GridLanguage = GridLanguage.current): String = language.text(GridWord.TITLE)
    public fun summary(language: GridLanguage = GridLanguage.current): String = language.text(GridWord.SUMMARY)
}

/**
 * The language the grid widget speaks: Swedish or English, from the app's
 * own choice, or named outright so a test can read both.
 */
public class GridLanguage(code: String) {
    public val code: String = if (code.lowercase(Locale.ROOT).startsWith("sv")) "sv" else "en"

    internal val locale: Locale get() = Locale.forLanguageTag(code)

    /** "6,5" in Swedish, "6.5" in English. */
    internal fun decimal(text: String): String = if (code == "sv") text.replace('.', ',') else text

    internal fun text(word: GridWord): String = if (code == "sv") GridWord.sv[word.raw] ?: word.raw else word.raw

    internal fun format(word: GridWord, vararg args: String): String = Words.fill(text(word), args)

    override fun equals(other: Any?): Boolean = other is GridLanguage && other.code == code

    override fun hashCode(): Int = code.hashCode()

    override fun toString(): String = "GridLanguage($code)"

    public companion object {
        public val current: GridLanguage get() = GridLanguage(Words.locale.language)
        public val sv: GridLanguage = GridLanguage("sv")
        public val en: GridLanguage = GridLanguage("en")
    }
}

/**
 * Every sentence the grid widget shows. The English is the key; the
 * Swedish is `Resources/sv.lproj/Grid.strings` on iPhone, and
 * `WordTablesTest` holds the two equal.
 */
internal enum class GridWord(val raw: String) {
    TITLE("Grid today"),
    SUMMARY("Today's energy from the grid and what it cost, as your box counted it."),
    IN_OUT("in %@ · out %@ kWh"),
    AT("at %@"),
    LAST("last %@"),
    PARTIAL("partial"),
    NO_PRICES("no prices"),
    OPEN_TO_SEE("Open FTW to see today's grid"),
    NEW_DAY("Today's figures aren't here yet · open FTW"),
    BOUGHT_NET("bought, net"),
    SOLD_NET("sold, net"),
    EVEN_NET("even, net"),
    BUYING("BUYING"),
    SELLING("SELLING"),
    SPOKEN_FROM("%@ kWh net from the grid today"),
    SPOKEN_TO("%@ kWh net to the grid today"),
    SPOKEN_EVEN("%@ kWh net with the grid today"),
    SPOKEN_COST("cost %@"),
    SPOKEN_EARNED("earned %@"),
    ;

    companion object {
        /** `Grid.strings`, keyed by the English. */
        val sv: Map<String, String> = mapOf(
            "Grid today" to "Nätet i dag",
            "Today's energy from the grid and what it cost, as your box counted it." to "Dagens el från nätet och vad den kostade, som din box räknade.",
            "in %@ · out %@ kWh" to "in %@ · ut %@ kWh",
            "at %@" to "kl %@",
            "last %@" to "senast %@",
            "partial" to "delvis",
            "no prices" to "inga priser",
            "Open FTW to see today's grid" to "Öppna FTW för att se nätet i dag",
            "Today's figures aren't here yet · open FTW" to "Dagens siffror har inte kommit än · öppna FTW",
            "%@ kWh net from the grid today" to "%@ kWh netto från nätet i dag",
            "%@ kWh net to the grid today" to "%@ kWh netto till nätet i dag",
            "%@ kWh net with the grid today" to "%@ kWh netto mot nätet i dag",
            "cost %@" to "kostnad %@",
            "earned %@" to "tjänat %@",
            "bought, net" to "köpt netto",
            "sold, net" to "sålt netto",
            "even, net" to "jämnt netto",
            "BUYING" to "KÖPER",
            "SELLING" to "SÄLJER",
        )
    }
}
