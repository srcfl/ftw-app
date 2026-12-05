package energy.ftw.shared.charts

import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.PriceStrip
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.SlotLookup
import energy.ftw.shared.Words
import energy.ftw.shared.rounded
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The price chart, worked out once per change of prices, plan or minute,
 * for the app and the widget alike. A price holds across its slot, so each
 * slot is a bar on a uniform grid that starts at the current slot. Bars
 * are ink by thirds of the window's range, or, where a plan is given, the
 * colour of what it does then, as on Now's strip (Erik and xorath, 21 Nov
 * 2026: the chart Now's price opens was grey where the strip showed the
 * plan). It carries the window's dearest and cheapest slot, the average, the
 * cheapest two hours, now, tomorrow's slots still to come, and what a
 * finger reads on every slot, so a touch costs a subscript. A view only
 * maps it to its size.
 */
public data class PriceChart(
    val grid: SlotGrid,
    /** Minor units per kWh, per slot; null where no price is published yet. */
    val minor: List<Double?>,
    /** The same in the unit the chart draws (öre, cent). */
    val shown: List<Double?>,
    val thirds: List<Third?>,
    /**
     * Per slot, what the plan does: the battery stores, gives or sells,
     * else the car charges. Null where it does neither, where no plan was
     * given, and for a slot gone by.
     */
    val planned: List<Planned?>,
    /**
     * The dearest and the cheapest priced slot in the window, the first of
     * equals, each marked with its figure (xorath, 21 Nov 2026: the day's
     * high and low, as elklocka marks them). Null when the window's prices
     * are all one.
     */
    val high: Int?,
    val low: Int?,
    /**
     * Zero at the foot and the round top of [PriceScale] over the dearest,
     * as every price in the app stands (Erik, 1 Nov 2026).
     */
    val domain: YDomain,
    /** The y axis: three to five round prices with their figures. */
    val lines: List<Line>,
    /** Each local midnight inside the window, where one day gives way to the next. */
    val midnights: List<Double>,
    /** The window's average, in the unit drawn, and as a figure: "101". */
    val meanShown: Double?,
    val meanText: String,
    /** The cheapest two whole hours in a row inside the window. */
    val cheapest: IntRange?,
    /** "CHEAPEST 00:00–02:00 · 28,5 ÖRE" */
    val cheapestText: String,
    val nowMs: Double,
    val nowIndex: Int?,
    /** The slots at the end of the window that have no price yet. */
    val pending: IntRange?,
    /** "TOMORROW ~13:00", over the pending slots. */
    val pendingText: String,
    val hours: List<Tick>,
    /** "öre/kWh" */
    val unit: String,
    /** Per slot: "02:15–02:30". */
    val `when`: List<String>,
    /** Per slot: "31,0", never with a minus sign. */
    val figure: List<String>,
    /** Per slot, for the tag on the rule: "02:15  31,0 öre". */
    val tag: List<String>,
    /** Per slot: a negative price in words, and what the plan does then. */
    val doing: List<String>,
    /**
     * What the plan does at these prices, in one line for TalkBack: the
     * first time in the window the battery charges and the first it
     * discharges, each with the prices it meets, `CHARGES 09:15–15:30 AT
     * 58–90 · DISCHARGES 17–20 AT 150–176 ÖRE`. Empty with no plan, or none
     * for the battery. The page shows [planParts], a line each.
     */
    val planLine: String,
    /** The line's parts in order, each with its kind, so the words can take the colour of the bars they name. */
    val planParts: List<PlanPart>,
    val currency: String,
    /** The clock at each slot's edge: entry `i` starts slot `i`, the last ends the window. */
    val edges: List<String>,
    /**
     * Prefix sums of the known prices and of how many there are, so two
     * fingers' mean costs a subtraction.
     */
    val sums: List<Double>,
    val counts: List<Int>,
    /**
     * Slots that give a light impact under a finger: now, the cheapest
     * window's edges, both ends, and each whole hour when the slots are
     * shorter than an hour.
     */
    val landmarks: Set<Int>,
) {
    /** Which third of the window's range a price falls in: the dearer, the stronger the ink. No red and no green. */
    public enum class Third { CHEAP, MIDDLE, DEAR }

    /** What the plan does in a slot, for its bar's colour: the battery's run, else the car charging. */
    public enum class Planned { STORES, GIVES, SELLS, CAR }

    /** One part of the plan's line, with what it says the battery does. */
    public data class PlanPart(val kind: Planned, val text: String)

    /**
     * What a plan does in a stretch of time, by the strip's rules: the
     * battery before the car. The chart's bars, the price widget's and the
     * watch's all take their colour from it, so they never differ.
     */
    public class PlanKinds(plan: PlanEntry) {
        internal val battery: List<PlanEntry.Slot> = plan.battery.orEmpty().sortedBy { it.startMs }
        internal val charges: List<PlanEntry.Charge> = plan.charges

        /**
         * What the plan does in `from..<to`: the battery stores, gives or
         * sells, else the car charges. Null where it does neither.
         */
        public fun kind(from: Double, to: Double): Planned? {
            val a = from
            val b = to
            if (!(b > a)) return null
            val s = PriceChart.covering(battery, a, b)
            return when {
                s != null && s.batteryW > PlanGlance.IDLE_W -> Planned.STORES
                s != null && s.batteryW < -PlanGlance.IDLE_W -> if (s.sells) Planned.SELLS else Planned.GIVES
                charges.any { it.fromMs < b && it.toMs > a } -> Planned.CAR
                else -> null
            }
        }
    }

    /** An hour label on the time axis. */
    public data class Tick(val ms: Double, val label: String)

    /** A grid line across the plot, in the unit drawn, with its figure. */
    public data class Line(val value: Double, val label: String)

    /** Whether any slot has a price. */
    public val isEmpty: Boolean get() = minor.none { it != null }

    /** The mean of the known prices between two fingers, in minor units. */
    public fun mean(r: IntRange): Double? {
        val lo = max(0, r.first)
        val hi = min(minor.size - 1, r.last)
        if (!(hi >= lo && counts[hi + 1] > counts[lo])) return null
        return (sums[hi + 1] - sums[lo]) / (counts[hi + 1] - counts[lo])
    }

    /** "02:00–04:00", for two fingers. */
    public fun `when`(r: IntRange): String = edges[max(0, r.first)] + "–" + edges[min(edges.size - 1, r.last + 1)]

    /** "51,9", never with a minus sign. */
    public fun figure(minor: Double): String = Words.decimal(PriceStrip.text(abs(minor), currency))

    public companion object {
        /** "AVG", over the average's figure in the right gutter. */
        public val averageWord: String get() = PriceWord.AVERAGE.text

        /** "NOW", under the now rule. */
        public val nowWord: String get() = PriceWord.NOW.text

        /** A negative price, in words. */
        public val paidWord: String get() = PriceWord.PAID.text

        /**
         * The chart of [slots] across one window [spanMs] long: from
         * [fromMs] where one is given, else from the slot now is in. A
         * window behind now draws the same way, with no now rule and
         * nothing pending. [everyHours] spaces the hour labels.
         */
        public fun build(
            slots: List<PriceSlot>,
            currency: String,
            nowMs: Double,
            fromMs: Double? = null,
            spanMs: Double = 24 * 3_600_000.0,
            everyHours: Int = 6,
            plan: PlanEntry? = null,
            clock: ZoneClock,
        ): PriceChart {
            val windowFromMs = fromMs
            val valid = slots.filter { it.totalMinor.isFinite() && it.durationMs > 0 }.sortedBy { it.startMs }
            val anchorMs = windowFromMs ?: nowMs
            val inWindow = valid.filter { it.startMs + it.durationMs > anchorMs && it.startMs < anchorMs + spanMs }
            // One grid step for the window: the shortest slot in it, so an
            // hour of quarters and an hour slot sit on the same grid.
            val stepMs = max(60_000.0, inWindow.minOfOrNull { it.durationMs } ?: 900_000.0)
            val current = inWindow.firstOrNull { it.startMs <= anchorMs }
            val from = windowFromMs?.let { clock.alignDown(it, stepMs) } ?: current?.startMs ?: clock.alignDown(nowMs, stepMs)
            val count = max(1, ceil(spanMs / stepMs).toInt())
            val toMs = from + count * stepMs
            val grid = SlotGrid(firstMs = from, stepMs = stepMs, count = count, fromMs = from, toMs = toMs)

            val minor = arrayOfNulls<Double>(count).toMutableList()
            for (i in 0 until count) {
                val ms = grid.startMs(i)
                val k = SlotLookup.clamped(valid, ms) { it.startMs } ?: break
                val s = valid[k]
                if (s.startMs <= ms && ms < s.startMs + s.durationMs) minor[i] = s.totalMinor
            }
            val shown = minor.map { m -> m?.let { PriceUnits.display(it, currency) } }
            val known = minor.filterNotNull()
            val lo = known.minOrNull() ?: 0.0
            val hi = known.maxOrNull() ?: 0.0
            val third = (hi - lo) / 3
            val thirds = minor.map { v ->
                when {
                    v == null -> null
                    !(hi > lo) -> Third.MIDDLE
                    v < lo + third -> Third.CHEAP
                    v >= lo + 2 * third -> Third.DEAR
                    else -> Third.MIDDLE
                }
            }
            // What the plan does in each slot still to come, by the strip's
            // rules: the part of the slot from now on, the battery before
            // the car.
            val planned = arrayOfNulls<Planned>(count).toMutableList()
            if (plan != null) {
                val kinds = PlanKinds(plan)
                for (i in 0 until count) {
                    if (!(grid.endMs(i) > nowMs)) continue
                    planned[i] = kinds.kind(from = max(grid.startMs(i), nowMs), to = grid.endMs(i))
                }
            }
            val high = if (hi > lo) minor.indexOfFirst { it == hi } else null
            val low = if (hi > lo) minor.indexOfFirst { it == lo } else null

            val scale = PriceScale(known, currency = currency)
            val domain = YDomain(lower = PriceUnits.display(scale.bottom, currency), upper = PriceUnits.display(scale.top, currency))
            val lines = scale.ticks.map { Line(value = PriceUnits.display(it, currency), label = scale.label(it)) }
            val meanMinor = if (known.isEmpty()) null else known.sum() / known.size

            val unit = PriceUnits.unit(currency)
            fun figure(m: Double): String = Words.decimal(PriceStrip.text(abs(m), currency))
            fun span(a: Double, b: Double): String = clock.label(a) + "–" + clock.label(b)

            var cheapest: IntRange? = null
            var cheapestText = ""
            val inside = valid.filter { it.startMs + it.durationMs > from && it.startMs < toMs }
            val block = PriceStrip.bestBlock(inside, hours = 2.0, cheapest = true)
            if (block != null) {
                val a = grid.index(atMs = max(block.startMs, from))
                val b = grid.index(atMs = min(block.endMs, toMs) - 1)
                if (a != null && b != null) {
                    cheapest = a..b
                    cheapestText = PriceWord.CHEAPEST.format(span(block.startMs, block.endMs), figure(block.meanMinor) + " " + unit.label.uppercase(Locale.ROOT))
                }
            }

            val nowIndex = if (nowMs >= from && nowMs < toMs) grid.index(atMs = nowMs) else null

            var pending: IntRange? = null
            var pendingText = ""
            // Only a window that reaches past now can be waiting for rates. A
            // day behind with no price at its end is a hole, not a market yet
            // to speak.
            val lastKnown = minor.indexOfLast { it != null }
            if (toMs > nowMs && minor.isNotEmpty() && minor.last() == null && lastKnown >= 0) {
                pending = (lastKnown + 1)..(count - 1)
                if (clock.minuteOfDay(grid.startMs(lastKnown + 1)) == 0) {
                    pendingText = if (clock.minuteOfDay(nowMs) < 14 * 60) PriceWord.TOMORROW_AROUND.text else PriceWord.TOMORROW.text
                }
            }

            // Whole local hours a few apart, clear of now's label and at
            // least an hour from the right edge. A window with no now in it
            // has no label to keep clear of.
            val hours = ArrayList<Tick>()
            val hour = 3_600_000.0
            var t = clock.alignDown(from, hour) + hour
            while (t <= toMs - hour) {
                val minute = clock.minuteOfDay(t)
                if (minute % 60 == 0 && (minute / 60) % max(1, everyHours) == 0 && (nowIndex == null || t - nowMs >= 1.5 * hour)) {
                    hours.add(Tick(ms = t, label = clock.label(t).take(2)))
                }
                t += hour
            }

            val midnights = ArrayList<Double>()
            var m = clock.alignDown(from, hour) + hour
            while (m < toMs) {
                if (clock.minuteOfDay(m) == 0) midnights.add(m)
                m += hour
            }

            val whenList = ArrayList<String>(count)
            val figures = ArrayList<String>(count)
            val tags = ArrayList<String>(count)
            val doing = ArrayList<String>(count)
            val landmarks = linkedSetOf(0, count - 1)
            if (nowIndex != null) landmarks.add(nowIndex)
            if (cheapest != null) {
                landmarks.add(cheapest.first)
                landmarks.add(cheapest.last)
            }
            if (high != null) landmarks.add(high)
            if (low != null) landmarks.add(low)
            // One label per edge: each slot ends where the next starts.
            val edges = (0..count).map { clock.label(grid.startMs(it)) }
            for (i in 0 until count) {
                val start = grid.startMs(i)
                // A firmer bump on the hour, when a slot is shorter than one.
                if (stepMs < 3_600_000 && clock.minuteOfDay(start) % 60 == 0) landmarks.add(i)
                whenList.add(edges[i] + "–" + edges[i + 1])
                val v = minor[i]
                if (v == null) {
                    figures.add("—")
                    tags.add(edges[i] + "  —")
                    doing.add(PriceWord.NO_PRICE_YET.text)
                    continue
                }
                val f = figure(v)
                figures.add(f)
                tags.add(edges[i] + "  " + f + " " + unit.label)
                val parts = if (v < 0) mutableListOf(PriceWord.PAID.text) else mutableListOf()
                if (plan != null) {
                    parts += PlanGlance.events(plan, fromMs = start, toMs = start + stepMs).filter { it.kind != PlanGlance.Kind.CHEAP }.take(2).map { PlanGlance.what(it) }
                }
                doing.add(parts.joinToString(" · "))
            }

            val planParts = plan?.let { planParts(it, grid = grid, minor = minor, currency = currency, clock = clock) } ?: emptyList()
            val unitWord = " " + PriceUnits.unit(currency).label.uppercase(Locale.ROOT)
            val planLine = if (planParts.isEmpty()) "" else planParts.joinToString(" · ") { it.text } + unitWord

            val sums = ArrayList<Double>(count + 1).apply { add(0.0) }
            val counts = ArrayList<Int>(count + 1).apply { add(0) }
            for (v in minor) {
                sums.add(sums[sums.size - 1] + (v ?: 0.0))
                counts.add(counts[counts.size - 1] + (if (v == null) 0 else 1))
            }

            return PriceChart(
                grid = grid,
                minor = minor.toList(),
                shown = shown,
                thirds = thirds,
                planned = planned.toList(),
                high = high,
                low = low,
                domain = domain,
                lines = lines,
                midnights = midnights,
                meanShown = meanMinor?.let { PriceUnits.display(it, currency) },
                meanText = meanMinor?.let { figure(it) } ?: "",
                cheapest = cheapest,
                cheapestText = cheapestText,
                nowMs = nowMs,
                nowIndex = nowIndex,
                pending = pending,
                pendingText = pendingText,
                hours = hours,
                unit = unit.perKwh,
                `when` = whenList,
                figure = figures,
                tag = tags,
                doing = doing,
                planLine = planLine,
                planParts = planParts,
                currency = currency,
                edges = edges,
                sums = sums,
                counts = counts,
                landmarks = landmarks,
            )
        }

        /**
         * The plan's first run of storing and of giving power inside the
         * grid's window, in the order they come, each with the range of the
         * prices under it in whole units.
         */
        internal fun planParts(plan: PlanEntry, grid: SlotGrid, minor: List<Double?>, currency: String, clock: ZoneClock): List<PlanPart> {
            val runs = PlanGlance.events(plan, fromMs = grid.fromMs, toMs = grid.toMs).filter { it.kind == PlanGlance.Kind.CHARGE || it.kind == PlanGlance.Kind.DISCHARGE }
            val parts = ArrayList<Pair<Double, PlanPart>>()
            for (kind in listOf(PlanGlance.Kind.CHARGE, PlanGlance.Kind.DISCHARGE)) {
                val e = runs.firstOrNull { it.kind == kind } ?: continue
                val a = max(e.startMs, grid.fromMs)
                val b = min(e.endMs, grid.toMs)
                if (!(b > a)) continue
                val prices = (0 until grid.count).filter { grid.startMs(it) < b && grid.endMs(it) > a }.mapNotNull { minor[it] }
                val lo = prices.minOrNull() ?: continue
                val hi = prices.maxOrNull() ?: continue
                fun whole(m: Double): String = PriceUnits.display(max(0.0, m), currency).rounded().toLong().toString()
                val range = if (whole(lo) == whole(hi)) whole(lo) else whole(lo) + "–" + whole(hi)
                val onHours = clock.minuteOfDay(a) % 60 == 0 && clock.minuteOfDay(b) % 60 == 0
                val span = if (onHours) clock.label(a).take(2) + "–" + clock.label(b).take(2) else clock.label(a) + "–" + clock.label(b)
                val word = if (kind == PlanGlance.Kind.CHARGE) PriceWord.STORES else PriceWord.GIVES
                parts.add(a to PlanPart(if (kind == PlanGlance.Kind.CHARGE) Planned.STORES else Planned.GIVES, word.format(span, range)))
            }
            return parts.sortedBy { it.first }.map { it.second }
        }

        /**
         * The battery slot that holds in `a..<b`: the one running at [a],
         * else the first to start before [b]. The box starts its plan the
         * moment it makes it, so the first slot often begins inside the one
         * running now.
         */
        internal fun covering(slots: List<PlanEntry.Slot>, a: Double, b: Double): PlanEntry.Slot? {
            val i = SlotLookup.clamped(slots, a) { it.startMs } ?: return null
            val s = slots[i]
            if (s.startMs <= a && a < s.startMs + s.durationMs) return s
            val next = if (s.startMs > a) i else i + 1
            return if (next < slots.size && slots[next].startMs < b) slots[next] else null
        }

        /** The same from the bars a summary or a widget moment already holds. */
        public fun build(
            bars: List<PriceStrip.Bar>,
            currency: String,
            nowMs: Double,
            spanMs: Double = 24 * 3_600_000.0,
            everyHours: Int = 6,
            plan: PlanEntry? = null,
            clock: ZoneClock,
        ): PriceChart = build(
            bars.map { PriceSlot(startMs = it.startMs, durationMs = it.endMs - it.startMs, spotMinor = it.minor, totalMinor = it.minor) },
            currency = currency, nowMs = nowMs, spanMs = spanMs, everyHours = everyHours, plan = plan, clock = clock,
        )
    }
}

/**
 * The price chart's words. The English is the key; the Swedish is
 * `Resources/sv.lproj/Price.strings` on iPhone, and `WordTablesTest` holds
 * the two equal.
 */
internal enum class PriceWord(val raw: String) {
    CHEAPEST("CHEAPEST %@ · %@"),
    AVERAGE("AVG"),
    NOW("NOW"),
    TOMORROW_AROUND("TOMORROW ~13:00"),
    TOMORROW("TOMORROW"),
    NO_PRICE_YET("No price yet"),
    PAID("Below zero: you are paid to use power"),
    STORES("CHARGES %@ AT %@"),
    GIVES("DISCHARGES %@ AT %@"),

    /** Which price a chart shows, as this phone chose it. */
    TOTAL_WITH_VAT("TOTAL INCL. VAT"),
    TOTAL_WITHOUT_VAT("TOTAL EXCL. VAT"),
    SPOT_WITH_VAT("SPOT INCL. VAT"),
    SPOT_WITHOUT_VAT("SPOT EXCL. VAT"),

    /** The price view's rings and history (HannesB's design); the iPhone draws them, Android does not yet. */
    LOWEST("LOWEST"),
    HIGHEST("HIGHEST"),
    NO_CHANGE("±0 %"),
    WAS("was %@"),
    NO_PRICES("No prices"),
    PART("Prices for part of it"),
    DAILY_MEANS("CURVE SHOWS DAILY MEANS"),
    MONTHLY_MEANS("CURVE SHOWS MONTHLY MEANS"),
    ;

    public val text: String get() = Words.text(raw, sv)

    fun format(vararg args: String): String = Words.fill(text, args)

    companion object {
        /** `Price.strings`, keyed by the English. */
        val sv: Map<String, String> = mapOf(
            "CHEAPEST %@ · %@" to "BILLIGAST %@ · %@",
            "AVG" to "SNITT",
            "NOW" to "NU",
            "TOMORROW ~13:00" to "I MORGON ~13:00",
            "TOMORROW" to "I MORGON",
            "No price yet" to "Inget pris än",
            "Below zero: you are paid to use power" to "Under noll: du får betalt för att använda el",
            "CHARGES %@ AT %@" to "LADDAR %@ VID %@",
            "DISCHARGES %@ AT %@" to "LADDAR UR %@ VID %@",
            // Which price a chart shows, as this phone chose it.
            "TOTAL INCL. VAT" to "TOTALPRIS INKL. MOMS",
            "TOTAL EXCL. VAT" to "TOTALPRIS EXKL. MOMS",
            "SPOT INCL. VAT" to "ELPRIS INKL. MOMS",
            "SPOT EXCL. VAT" to "ELPRIS EXKL. MOMS",
            // The price view's rings and history.
            "LOWEST" to "LÄGSTA",
            "HIGHEST" to "HÖGSTA",
            "±0 %" to "±0 %",
            "was %@" to "var %@",
            "No prices" to "Inga priser",
            "Prices for part of it" to "Priser för en del av den",
            "CURVE SHOWS DAILY MEANS" to "KURVAN VISAR DYGNSSNITT",
            "CURVE SHOWS MONTHLY MEANS" to "KURVAN VISAR MÅNADSSNITT",
        )
    }
}
