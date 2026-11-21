package energy.ftw.shared

import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.ZoneClock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.max

/**
 * What a price widget shows at one moment, read from the cached prices and
 * nothing else.
 *
 * A widget cannot ask the box anything, so its timeline is worked out in
 * advance: one moment now and one at every price boundary the box sent, at
 * whatever resolution the box sent it. Where the prices stop, the last
 * moment says so. It never stretches the last price over hours the market
 * has not priced, and never starts the day over with yesterday's.
 *
 * Swift takes a `Calendar`; here the household's zone does its work.
 */
public object PriceGlance {
    /** How far ahead the medium widget's curve reaches. */
    public const val CURVE_MS: Double = 12 * 3_600_000.0

    /** The block strip's hours, on the small widget and the lock screen. */
    public const val STRIP_HOURS: Int = 12

    /**
     * What the box's total holds besides the market price. The wire has
     * spot and total but not the settings between them, so this is read off
     * the two figures: Core charges (spot + grid fee) × (1 + VAT).
     */
    public enum class Included {
        GRID_FEE_AND_VAT,
        VAT,
        GRID_FEE,

        /** The total is the market price and nothing else. */
        SPOT_ONLY,

        /**
         * Something is added, but the market barely moved, so a fee cannot
         * be told from a percentage.
         */
        SURCHARGES,
    }

    public sealed interface State {
        /** The app has left nothing: not paired, or signed out. */
        public data object Nothing : State

        /** A price covers this moment. */
        public data object Price : State

        /** No price covers this moment, and the next one starts at [nextMs]. */
        public data class Gap(val nextMs: Double) : State

        /** No price covers this moment or anything after it. */
        public data class Ended(val lastMs: Double) : State
    }

    public data class Moment(
        val atMs: Double,
        val state: State,
        /**
         * [CarrierKind.CACHE] whenever there is a record: a file on this
         * phone is not a connection to the box. [CarrierKind.NONE] when
         * there is nothing.
         */
        val carrier: CarrierKind,
        /** As it was when the app fetched the prices. Never better. */
        val srcState: SourceState,
        /** Wall clock on the phone when the app fetched the prices. */
        val readAtMs: Double?,
        val currency: String,
        val current: PriceSlot?,
        val cheapest: PriceStrip.Block?,
        /** Slots from the current one to [CURVE_MS] ahead. */
        val curve: List<PriceStrip.Bar>,
        /** The next twelve hours as the block-glyph scale, from the hour that holds this moment. */
        val hours: List<PriceBlocks.Hour>,
        val meanMinor: Double?,
        val included: Included,
        /** "42.3", the price now. Null when no price covers this moment. */
        val priceText: String?,
        /** "öre/kWh" */
        val unitText: String,
        /** "öre", for one short line. */
        val unitLabel: String,
        /** "incl. grid fee and VAT" */
        val includedText: String,
        /** "Cheapest 02–04" */
        val cheapestText: String?,
        /** "cheapest 02:45": the start alone, for one short line. */
        val cheapestStartText: String?,
        /** Why there is no price: "No prices after 24:00 · open FTW". */
        val emptyText: String?,
        /** "Fetched 13:05" */
        val fetchedText: String?,
        /**
         * "AS OF 13:05": when the app fetched these prices, in the
         * terminal's caps. A widget always says it.
         */
        val asOfText: String?,
        /** The zone the clock in this moment is read in. */
        val timeZone: ZoneId,
        /**
         * The plan while it still says what happens now
         * ([PlanGlance.fresh]), so the bars take its colours as the price
         * view's do. Null without one, or once it is old.
         */
        val plan: PlanEntry? = null,
        /** Per bar of [curve], what that plan does then. Empty without it. */
        val curvePlanned: List<PriceChart.Planned?> = emptyList(),
    ) {
        /** Whether the widget should go grey: no price for this moment. */
        public val isEmpty: Boolean get() = state != State.Price

        /** "▃▃▂▁▁▂▅▇█▆▅▄" */
        public val glyphs: String get() = PriceBlocks.text(hours)

        /**
         * One line for the lock screen's inline slot, which shares its
         * width with the date. Without a price it only sends the reader to
         * the app; the other families say when the prices ended.
         */
        public val inlineText: String
            get() {
                val text = priceText ?: return GlanceWord.NO_PRICES_SHORT.text
                val price = "$text $unitLabel"
                return cheapestStartText?.let { "$price · $it" } ?: price
            }
    }

    /**
     * The timeline: one moment now and one at every boundary ahead, the
     * last where the prices end, in the price the phone shows, its bars
     * in the colours of [plan] until that plan is old.
     */
    public fun moments(read: CacheRead<PriceEntry>?, shown: PriceShown = PriceShown(), plan: CacheRead<PlanEntry>? = null, nowMs: Double, zone: ZoneId? = null): List<Moment> {
        val tz = zone ?: householdZone(read?.value?.timeZone)
        if (read == null) return listOf(moment(null, atMs = nowMs, zone = tz))
        val chosen = shown.apply(read)
        // Sorted and read once, not once per moment.
        val slots = usable(chosen.value.prices)
        val included = included(slots, shown, chosen.value.prices.vatPermille)
        val edges = HashSet<Double>()
        for (s in slots) {
            edges.add(s.startMs)
            edges.add(s.startMs + s.durationMs)
        }
        // The colours go when the plan turns old.
        if (plan != null) edges.add(plan.record.readAtMs + PlanGlance.STALE_AFTER_MS)
        val ahead = edges.filter { it > nowMs }.sorted()
        return (listOf(nowMs) + ahead).map { moment(chosen, slots, included, PlanGlance.fresh(plan, atMs = it), it, tz) }
    }

    /** The widget at one moment. */
    public fun moment(read: CacheRead<PriceEntry>?, shown: PriceShown = PriceShown(), plan: CacheRead<PlanEntry>? = null, atMs: Double, zone: ZoneId? = null): Moment {
        val tz = zone ?: householdZone(read?.value?.timeZone)
        if (read == null) {
            return Moment(
                atMs = atMs, state = State.Nothing, carrier = CarrierKind.NONE, srcState = SourceState.NEVER, readAtMs = null,
                currency = "", current = null, cheapest = null, curve = emptyList(), hours = emptyList(), meanMinor = null, included = Included.SPOT_ONLY,
                priceText = null, unitText = "", unitLabel = "", includedText = "", cheapestText = null, cheapestStartText = null,
                emptyText = GlanceWord.OPEN_TO_SEE.text, fetchedText = null, asOfText = null, timeZone = tz,
            )
        }
        val chosen = shown.apply(read)
        val slots = usable(chosen.value.prices)
        return moment(chosen, slots, included(slots, shown, chosen.value.prices.vatPermille), PlanGlance.fresh(plan, atMs = atMs), atMs, tz)
    }

    /**
     * What the shown price holds, in the words the app uses for it. A box
     * that sends its VAT rate says what its total holds; from one that does
     * not, the total is read off its figures. That reading fails on a grid
     * fee that changes by the hour: the demo's total read as VAT alone.
     */
    internal fun included(slots: List<PriceSlot>, shown: PriceShown, vatPermille: Int?): Included = when (shown.kind(vatPermille)) {
        PriceShown.Kind.SPOT_WITHOUT_VAT -> Included.SPOT_ONLY
        PriceShown.Kind.SPOT_WITH_VAT -> Included.VAT
        PriceShown.Kind.TOTAL_WITHOUT_VAT -> Included.GRID_FEE
        PriceShown.Kind.TOTAL_WITH_VAT -> if (vatPermille == null) included(slots) else Included.GRID_FEE_AND_VAT
    }

    private fun moment(read: CacheRead<PriceEntry>, slots: List<PriceSlot>, included: Included, plan: PlanEntry?, t: Double, zone: ZoneId): Moment {
        val prices = read.value.prices
        val unit = PriceUnits.unit(prices.currency)
        val current = slots.firstOrNull { t >= it.startMs && t < it.startMs + it.durationMs }

        val next = slots.firstOrNull { it.startMs > t }
        val state: State = when {
            current != null -> State.Price
            next != null -> State.Gap(nextMs = next.startMs)
            else -> State.Ended(lastMs = slots.lastOrNull()?.let { it.startMs + it.durationMs } ?: read.value.fromMs)
        }

        var cheapest: PriceStrip.Block? = null
        var curve: List<PriceStrip.Bar> = emptyList()
        var mean: Double? = null
        if (current != null) {
            val summary = PriceStrip.summary(Prices(zone = prices.zone, currency = prices.currency, slots = slots, stale = prices.stale), nowMs = t)
            cheapest = summary.cheapest
            curve = summary.bars.filter { it.startMs < t + CURVE_MS }
            mean = summary.meanMinor
        }

        val clock = Clock(zone)
        val emptyText: String? = when (state) {
            State.Nothing, State.Price -> null
            is State.Gap -> GlanceWord.NO_PRICE_UNTIL.format(clock.at(state.nextMs, asEnd = false, from = t))
            // A box that sent no slots at all has no last hour to name.
            is State.Ended -> if (slots.isEmpty()) GlanceWord.OPEN_TO_SEE.text else GlanceWord.NO_PRICES_AFTER.format(clock.at(state.lastMs, asEnd = true, from = t))
        }

        // What the plan does under each bar from now on, by the price
        // view's rule.
        val kinds = plan?.let { PriceChart.PlanKinds(it) }
        val curvePlanned = kinds?.let { k -> curve.map { k.kind(from = max(it.startMs, t), to = it.endMs) } } ?: emptyList()
        var hours = PriceBlocks.hours(curve, nowMs = t, count = STRIP_HOURS, clock = ZoneClock.of(zone))
        if (kinds != null) {
            hours = hours.map { it.copy(planned = kinds.kind(from = max(it.startMs, t), to = it.startMs + PriceBlocks.HOUR_MS)) }
        }

        return Moment(
            atMs = t,
            state = state,
            carrier = read.carrier,
            srcState = read.srcState,
            readAtMs = read.record.readAtMs,
            currency = prices.currency,
            current = current,
            cheapest = cheapest,
            curve = curve,
            hours = hours,
            meanMinor = mean,
            included = included,
            priceText = current?.let { Words.decimal(PriceStrip.text(it.totalMinor, prices.currency)) },
            unitText = unit.perKwh,
            unitLabel = unit.label,
            includedText = text(included),
            cheapestText = cheapest?.let { clock.cheapest(it, from = t) },
            cheapestStartText = cheapest?.let { clock.cheapestStart(it, from = t) },
            emptyText = emptyText,
            fetchedText = GlanceWord.FETCHED.format(clock.at(read.record.readAtMs, asEnd = false, from = t)),
            asOfText = GlanceWord.AS_OF.format(clock.at(read.record.readAtMs, asEnd = false, from = t).uppercase(Locale.ROOT)),
            timeZone = zone,
            plan = plan,
            curvePlanned = curvePlanned,
        )
    }

    /**
     * What the total holds, from a straight line through (spot, total).
     * Rounding to whole minor units blurs each point by half a unit, so the
     * line needs some spread in spot before its slope means anything.
     */
    public fun included(slots: List<PriceSlot>): Included {
        if (slots.isEmpty() || slots.none { kotlin.math.abs(it.totalMinor - it.spotMinor) >= 1 }) return Included.SPOT_ONLY
        val spots = slots.map { it.spotMinor }
        val lo = spots.minOrNull()
        val hi = spots.maxOrNull()
        if (lo == null || hi == null || !(hi - lo >= 4)) return Included.SURCHARGES
        val n = slots.size.toDouble()
        val mx = spots.sum() / n
        val my = slots.map { it.totalMinor }.sum() / n
        var sxx = 0.0
        var sxy = 0.0
        for (s in slots) {
            sxx += (s.spotMinor - mx) * (s.spotMinor - mx)
            sxy += (s.spotMinor - mx) * (s.totalMinor - my)
        }
        val slope = sxy / sxx
        if (!(slope.isFinite() && slope > 0)) return Included.SURCHARGES
        val fee = (my - slope * mx) / slope
        val withFee = fee >= 1
        val withVat = slope > 1.03
        return when {
            withFee && withVat -> Included.GRID_FEE_AND_VAT
            withVat -> Included.VAT
            withFee -> Included.GRID_FEE
            else -> Included.SURCHARGES
        }
    }

    public fun text(included: Included): String = when (included) {
        Included.GRID_FEE_AND_VAT -> GlanceWord.INCL_GRID_FEE_AND_VAT.text
        Included.VAT -> GlanceWord.INCL_VAT.text
        Included.GRID_FEE -> GlanceWord.INCL_GRID_FEE.text
        Included.SPOT_ONLY -> GlanceWord.SPOT_ONLY.text
        Included.SURCHARGES -> GlanceWord.INCL_SURCHARGES.text
    }

    /** The price widget's kind, which the app reloads when the choice moves. */
    public const val KIND: String = "energy.ftw.prices"

    /** The widget's name and line in the gallery. */
    public val title: String get() = GlanceWord.TITLE.text
    public val summary: String get() = GlanceWord.SUMMARY.text
    public val priceNow: String get() = GlanceWord.PRICE_NOW.text

    internal fun usable(prices: Prices): List<PriceSlot> = prices.slots.filter { it.totalMinor.isFinite() && it.durationMs > 0 }.sortedBy { it.startMs }
}

/**
 * Every sentence a price widget shows. The English is the key, and the
 * Swedish is in [Words]' own table, as on iPhone.
 */
internal enum class GlanceWord(val raw: String) {
    TITLE("Electricity price"),
    SUMMARY("The price now and when it is cheapest next, from what FTW last fetched."),
    PRICE_NOW("Price now"),
    CHEAPEST("Cheapest %@"),
    CHEAPEST_NOW("Cheapest now until %@"),
    TOMORROW("tomorrow %@"),
    CHEAPEST_START("cheapest %@"),
    CHEAPEST_START_NOW("cheapest now"),
    NO_PRICES_AFTER("No prices after %@ · open FTW"),
    NO_PRICE_UNTIL("No price until %@ · open FTW"),
    OPEN_TO_SEE("Open FTW to see prices"),
    NO_PRICES_SHORT("No prices · open FTW"),
    FETCHED("Fetched %@"),
    AS_OF("AS OF %@"),
    INCL_GRID_FEE_AND_VAT("incl. grid fee and VAT"),
    INCL_VAT("incl. VAT"),
    INCL_GRID_FEE("incl. grid fee"),
    SPOT_ONLY("spot price only"),
    INCL_SURCHARGES("incl. surcharges"),
    ;

    public val text: String get() = Words.text(raw)

    fun format(arg: String): String = Words.fill(text, arrayOf(arg))
}

/**
 * Times on the household's clock, 24-hour, as the box's own page writes
 * them. An end at midnight reads 24:00 of the day it ends, not 00:00 of the
 * next. A time on another day than the moment names that day, because a
 * widget can sit unread for days.
 */
internal class Clock(val zone: ZoneId) {
    data class Wall(val day: LocalDate, val hour: Int, val minute: Int) {
        public val hm: String get() = two(hour) + ":" + two(minute)
    }

    fun wall(ms: Double, asEnd: Boolean): Wall {
        val at = ZoneClock.of(zone).zoned(ms)
        val day = at.toLocalDate()
        if (asEnd && at.hour == 0 && at.minute == 0) return Wall(day.minusDays(1), 24, 0)
        return Wall(day, at.hour, at.minute)
    }

    fun day(ms: Double): LocalDate = ZoneClock.of(zone).zoned(ms).toLocalDate()

    /** "13:05", or "Tue 24:00" when that is not the moment's day. */
    fun at(ms: Double, asEnd: Boolean, from: Double): String {
        val w = wall(ms, asEnd)
        if (w.day == day(from)) return w.hm
        return weekday(w.day, Words.locale) + " " + w.hm
    }

    /**
     * "Cheapest 02–04", "Cheapest now until 04", "Cheapest tomorrow 15–17".
     *
     * Tomorrow is named only when the clock alone would read as today: at
     * 20:00, "02–04" can only be tonight, but at 14:00 "15–17" looks like
     * this afternoon.
     */
    fun cheapest(block: PriceStrip.Block, from: Double): String {
        val a = wall(block.startMs, asEnd = false)
        val b = wall(block.endMs, asEnd = true)
        val whole = a.minute == 0 && b.minute == 0
        fun short(w: Wall): String = if (whole) two(w.hour) else w.hm
        if (block.startMs <= from) return GlanceWord.CHEAPEST_NOW.format(short(b))
        val range = "${short(a)}–${short(b)}"
        return GlanceWord.CHEAPEST.format(if (misleads(a, from)) GlanceWord.TOMORROW.format(range) else range)
    }

    /** "cheapest 02:45", "cheapest now", "cheapest tomorrow 15:00". */
    fun cheapestStart(block: PriceStrip.Block, from: Double): String {
        if (block.startMs <= from) return GlanceWord.CHEAPEST_START_NOW.text
        val a = wall(block.startMs, asEnd = false)
        return GlanceWord.CHEAPEST_START.format(if (misleads(a, from)) GlanceWord.TOMORROW.format(a.hm) else a.hm)
    }

    /** A time tomorrow that the clock alone would read as later today. */
    private fun misleads(a: Wall, from: Double): Boolean {
        val now = wall(from, asEnd = false)
        return a.day > now.day && (a.hour > now.hour || (a.hour == now.hour && a.minute >= now.minute))
    }

    companion object {
        fun two(v: Int): String = if (v in 0..9) "0$v" else v.toString()

        /** The day's short name in [locale], as Foundation's `shortWeekdaySymbols`: "Tue", "tis". */
        fun weekday(day: LocalDate, locale: Locale): String = day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
    }
}
