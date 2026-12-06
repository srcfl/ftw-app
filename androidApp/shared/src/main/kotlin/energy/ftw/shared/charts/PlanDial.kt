package energy.ftw.shared.charts

import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.PriceEntry
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.PriceStrip
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.Words
import energy.ftw.shared.householdZone
import energy.ftw.shared.watch.WatchWord
import java.time.ZoneId
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The plan dial, as the phone, its widget and the watch all draw it: a
 * clock. One turn is twelve hours, 12 at the top and 6 at the bottom, so
 * 18:00 sits straight down as on any clock (Erik and Fredrik, 1 Nov 2026:
 * the 24-hour face made people read the figures at the edge and think).
 * The face opens on the twelve hours from now. A finger or the Crown that
 * runs on past their end turns the face to the next twelve, drawn whole at
 * once as far as the plan reaches, and back across the seam to these
 * (Fredrik, 4 Nov 2026: a face that stopped at noon and a sideways swipe
 * both felt wrong, and a face wound on a quarter at a time left the rest of
 * the turn behind). Each quarter hour is one tick. Its length is the
 * battery's planned power, its colour what the battery does then, and a
 * dotted arc inside marks the car's charging. The price has its own chart
 * under the dial. The sun is an area in from the rim, from the box's own
 * forecast, never from astronomy.
 *
 * Each quarter still carries its price, in eight steps from zero
 * ([PriceScale]), for the watch's strip and a finger's readout.
 *
 * Built on the chart engine ([SlotGrid], [ZoneClock]) and worked out once
 * per plan and minute, so a finger or the Crown only reads a table.
 */
public class PlanDial private constructor(
    public val grid: SlotGrid,
    /** From the quarter holding now: twelve hours, or to `untilMs`. */
    public val quarters: List<Quarter>,
    /**
     * The first quarter on the face: 0 for the twelve hours from now, 48
     * for the twelve after, once a finger or the Crown has turned it on
     * ([wound]).
     */
    public val offset: Int,
    /**
     * The power a full-length tick stands for: the most the battery moves
     * in all the quarters, so a tick keeps its length from one turn to the
     * next, and at least [LEAST_FULL_W].
     */
    public val fullW: Double,
    /**
     * The sun at the area's full depth: the most the forecast expects in
     * all it covers, so a dull morning stands lower than a bright noon, and
     * at least [LEAST_FULL_W].
     */
    public val sunFullW: Double,
    /** Each whole hour on the face, by the household's clock, except the ones too close to the hand or the seam to read. */
    public val hours: List<Hour>,
    public val nowMs: Double,
    public val currency: String,
    public val zone: ZoneId,
    /** The cheapest two hours ahead, as quarter indices, when they stand out from the rest. */
    public val cheapest: IntRange?,
    /** "CHEAPEST 00:00–02:00 · 28,5 ÖRE", when [cheapest] is set. */
    public val cheapestText: String?,
    /** Where a finger or the Crown gives a light tap: now, the cheapest window's edges and each car goal. */
    public val landmarks: Set<Int>,
    /** The box sent a battery plan. */
    public val hasPlan: Boolean,
    /**
     * Where the box's forecast expects the sun from now on, sunrise to
     * sunset. Empty without a forecast: no sky is drawn rather than one
     * worked out from the calendar.
     */
    public val sun: List<ClosedFloatingPointRange<Double>>,
    /**
     * Per quarter, read by a finger: "14:30", "98 ÖRE", "CHARGES · 3,0
     * KW · CAR". Made once, so a drag costs a subscript.
     */
    public val times: List<String>,
    /**
     * The first quarter on the next day by the household's clock, where the
     * middle names the day over the time; the quarters' count when there is
     * none.
     */
    public val tomorrowFrom: Int,
    public val prices: List<String>,
    public val doing: List<String>,
) {
    public enum class Battery { STORES, GIVES, WAITS }

    public data class Quarter(
        val startMs: Double,
        /**
         * Minor units per kWh, the consumer total. Null before the market
         * has priced it: the dial draws a stub, never a level.
         */
        val minor: Double?,
        /** 0 to 7, from zero to the round top over the plan's prices. */
        val level: Int?,
        val battery: Battery,
        /** The battery's planned power, site sign. Null without a plan. */
        val batteryW: Double?,
        val car: Boolean,
        /**
         * The goal, on the last quarter of the car's last window: the one
         * that ends at it. Said once, not at every window on the way.
         */
        val carGoalPct: Double?,
        /** Where the plan leaves the battery by the quarter's end, in percent. Null when the box did not say. */
        val levelPct: Double?,
        /** The sun the box's forecast expects in the quarter, in watts. Null where it expects none. */
        val sunW: Double? = null,
        /** What of the battery's discharge the plan expects the home to sell, in watts (`PlanEntry.Slot.soldW`). Zero otherwise. */
        val soldW: Double = 0.0,
    )

    /** A whole hour on the face: where it sits and its label, "18". */
    public data class Hour(val angle: Double, val label: String)

    // Turning on

    /** The face turned on to begin at quarter [o], held to the turns the plan reaches. */
    public fun wound(o: Int): PlanDial {
        val to = min(max(0, o), maxOffset)
        if (to == offset) return this
        return copy(offset = to, hours = faceHours(to))
    }

    /**
     * Where the face begins with quarter [i] under a finger or the Crown:
     * the start of the turn of twelve hours that holds it, so the face
     * shows the whole of that turn at once.
     */
    public fun offset(keeping: Int): Int = min(max(0, keeping / COUNT * COUNT), maxOffset)

    /** The furthest the face turns on: to the turn that holds the plan's last quarter. */
    public val maxOffset: Int get() = max(0, (quarters.size - 1) / COUNT * COUNT)

    /** The quarters on the face: a whole turn, or what the plan has of the last. */
    public val window: IntRange get() = offset until min(quarters.size, offset + COUNT)

    /** The whole hours on the face, none on the hand at now or the seam. */
    private fun faceHours(offset: Int): List<Hour> = faceHours(offset, grid, nowMs, zone)

    /**
     * The quarters whose battery or car a new plan changed, on the same
     * turn. A dial that moved on by a quarter compares nothing.
     */
    public fun moved(old: PlanDial): List<Int> {
        if (old.grid != grid || old.quarters.size != quarters.size) return emptyList()
        return quarters.indices.filter { old.quarters[it].battery != quarters[it].battery || old.quarters[it].car != quarters[it].car }
    }

    // Where things sit

    /**
     * Radians clockwise from the top for a moment on the household clock,
     * as on a clock's face: 12 and 00 at the top, 15 and 03 on the right,
     * 18 and 06 at the bottom, 21 and 09 on the left.
     */
    public fun angle(ms: Double): Double = clockAngle(ms, ZoneClock.of(zone))

    /**
     * How long quarter [i]'s tick is, 0 to 1 of the ring: the battery's
     * planned power against [fullW]. Null while it waits or with no plan.
     */
    public fun reach(i: Int): Double? {
        val q = quarters[i]
        val w = q.batteryW
        if (q.battery == Battery.WAITS || w == null) return null
        return min(1.0, abs(w) / fullW)
    }

    /**
     * The share of quarter [i]'s tick the home sells, 0 to 1: its outer end,
     * in the grid's colour, as far as the power that leaves the home.
     */
    public fun soldShare(i: Int): Double {
        val q = quarters[i]
        val w = q.batteryW
        if (q.battery != Battery.GIVES || w == null || !(w < 0)) return 0.0
        return min(1.0, q.soldW / -w)
    }

    /**
     * How deep the sun's area is in quarter [i], 0 to 1: the forecast's
     * watts against [sunFullW]. Null where it expects no sun.
     */
    public fun sunReach(i: Int): Double? = quarters[i].sunW?.let { min(1.0, it / sunFullW) }

    /** Where the middle of quarter [i] sits. */
    public fun angle(quarter: Int): Double = angle(grid.startMs(quarter) + QUARTER_MS / 2)

    /** Where the face begins and ends: at now, and on a turn after at the same place on the ring. */
    public val seam: Double get() = angle(grid.startMs(offset))

    /**
     * Where the rim says "tomorrow": the half hour nearest the middle of the
     * first run of sun on the face that the next day holds, so the word sits
     * between two hours and clear of the hand. Null with no such sun, as on
     * a face wound past tomorrow, and for the sun of a morning already
     * begun.
     */
    public val sunTomorrowAngle: Double?
        get() {
            val lastTomorrow = tomorrowFrom + 96
            val first = window.firstOrNull { it >= tomorrowFrom && it < lastTomorrow && sunReach(it) != null } ?: return null
            var last = first
            while (last + 1 < window.last + 1 && sunReach(last + 1) != null) last += 1
            val middle = (grid.startMs(first) + grid.endMs(last)) / 2
            val clock = ZoneClock.of(zone)
            val halfHour = 1_800_000.0
            // Half past, never on the hour, where a figure stands.
            var at = clock.alignDown(middle, 2 * halfHour) + halfHour
            val end = grid.startMs(offset) + COUNT * QUARTER_MS
            if (end - at < 2 * halfHour) at -= 2 * halfHour
            if (!(at >= grid.startMs(offset))) return null
            return angle(at)
        }

    public val tomorrowWord: String get() = PriceWord.TOMORROW.text

    /**
     * The sun's spans on the face as distances round the turn from the
     * seam, 0 to 2π. A span under way at the seam starts at 0, never a
     * whole turn on, and one that runs to the end of the face ends at 2π.
     * Like the ticks, the ends follow the household's clock.
     */
    public val sunAlong: List<ClosedFloatingPointRange<Double>>
        get() {
            val from = if (offset == 0) nowMs else grid.startMs(offset)
            val to = grid.startMs(offset) + COUNT * QUARTER_MS
            return sun.mapNotNull { span ->
                val lo = max(span.start, from)
                val hi = min(span.endInclusive, to)
                if (!(lo < hi)) return@mapNotNull null
                val a = along(lo)
                var b = along(hi)
                if (b <= a) b += 2 * PI
                a..b
            }
        }

    /** How far round the turn from the seam [ms] sits, 0 up to 2π. */
    public fun along(ms: Double): Double {
        val a = (angle(ms) - seam).rem(2 * PI)
        return if (a < 0) a + 2 * PI else a
    }

    /** Where the hand points: now, or the start of the quarter chosen. */
    public fun handAngle(selected: Int?): Double {
        if (selected == null || selected <= 0) return angle(nowMs)
        return angle(grid.startMs(selected))
    }

    /**
     * The quarter under a finger [x] right of and [y] below the dial's
     * centre, counted from now. One turn holds each quarter of the face
     * once, so the angle finds it; the quarter before tells which turn. A
     * finger that runs on past the face's end reads on into the quarters
     * after it, and the face turns to the twelve hours that hold them
     * ([offset]). Back past now it stays on now.
     */
    public fun index(x: Double, y: Double, previous: Int?): Int {
        var a = atan2(x, -y)
        if (a < 0) a += 2 * PI
        var along = a - seam
        if (along < 0) along += 2 * PI
        var i = offset + min(COUNT - 1, (along / (2 * PI) * COUNT).toInt())
        if (previous != null) {
            if (i - previous > COUNT / 2) i -= COUNT
            if (previous - i > COUNT / 2) i += COUNT
        }
        return min(max(0, i), quarters.size - 1)
    }

    // What a finger or the Crown reads

    /** "14:30" */
    public fun time(i: Int): String = times[i]

    /** "TOMORROW" over a time on the next day, else null. */
    public fun day(i: Int): String? = if (i >= tomorrowFrom) PriceWord.TOMORROW.text else null

    /** "TOMORROW 04:30", or "14:30": the day and the time in one, for a screen reader. */
    public fun `when`(i: Int): String = day(i)?.let { it + " " + times[i] } ?: times[i]

    /** "98", or "–" before the price is known: the widget's middle. */
    public fun figure(i: Int): String = quarters[i].minor?.let { Words.decimal(PriceStrip.text(it, currency)) } ?: "–"

    /** "98 öre", or "—" before the price is known. */
    public fun price(i: Int): String {
        val minor = quarters[i].minor ?: return "—"
        return "${Words.decimal(PriceStrip.text(minor, currency))} ${PriceUnits.unit(currency).label}"
    }

    /**
     * What the plan does in quarter [i]: "Battery stores 3.0 kW · car
     * charges", "Battery waits · cheapest".
     */
    public fun what(i: Int): String {
        val q = quarters[i]
        val parts = ArrayList<String>()
        val w = q.batteryW
        when {
            w == null -> parts.add(WatchWord.NO_PLAN.text)
            q.battery == Battery.STORES -> parts.add("${WatchWord.BATTERY_STORES.text} ${Words.decimal(PowerFormat.text(w))}")
            q.battery == Battery.GIVES && q.soldW > 0 ->
                parts.add("${WatchWord.BATTERY_GIVES.text} ${Words.decimal(PowerFormat.text(w))}, ${WatchWord.SELLING.text} ${Words.decimal(PowerFormat.text(q.soldW))}")
            q.battery == Battery.GIVES -> parts.add("${WatchWord.BATTERY_GIVES.text} ${Words.decimal(PowerFormat.text(w))}")
            else -> parts.add(WatchWord.BATTERY_WAITS.text)
        }
        q.levelPct?.let { parts.add(PlanGlance.percent(it)) }
        val goal = q.carGoalPct
        if (goal != null) {
            parts.add(WatchWord.CAR_GOAL.format(PlanGlance.percent(goal)))
        } else if (q.car) {
            parts.add(WatchWord.CAR_CHARGES.text)
        }
        if (cheapest?.contains(i) == true) parts.add(WatchWord.CHEAPEST_MARK.text)
        if (q.minor == null) parts.add(WatchWord.NO_PRICE_YET.text.lowercase(Locale.ROOT))
        return parts.joinToString(" · ")
    }

    private fun copy(offset: Int, hours: List<Hour>): PlanDial = PlanDial(
        grid, quarters, offset, fullW, sunFullW, hours, nowMs, currency, zone, cheapest, cheapestText, landmarks, hasPlan, sun, times, tomorrowFrom, prices, doing,
    )

    override fun equals(other: Any?): Boolean = other is PlanDial && grid == other.grid && quarters == other.quarters && offset == other.offset &&
        fullW == other.fullW && sunFullW == other.sunFullW && hours == other.hours && nowMs == other.nowMs && currency == other.currency &&
        zone == other.zone && cheapest == other.cheapest && cheapestText == other.cheapestText && landmarks == other.landmarks &&
        hasPlan == other.hasPlan && sun == other.sun && times == other.times && tomorrowFrom == other.tomorrowFrom && prices == other.prices && doing == other.doing

    override fun hashCode(): Int = 31 * (31 * grid.hashCode() + quarters.hashCode()) + offset

    override fun toString(): String = "PlanDial(from=${grid.firstMs}, quarters=${quarters.size}, offset=$offset)"

    public companion object {
        public const val QUARTER_MS: Double = 15 * 60_000.0

        /** One turn: 12 hours of quarters, as on a clock. */
        public const val COUNT: Int = 48

        /** A tick at full length stands for at least this much power, so a trickle never looks like the battery's most. */
        internal const val LEAST_FULL_W: Double = 1_000.0

        /** The block-glyph scale: ▁▂▃▄▅▆▇█. */
        public const val LEVELS: Int = 8

        /** The box's forecast counts as sun from this many watts up. */
        internal const val SUN_W: Double = 10.0

        /**
         * An hour this close to now or to the turn's ends is left off:
         * closer, its figure would sit on the hand or the seam. A quarter of
         * an hour is 7.5° of the turn, which clears two mono digits on the
         * phone and the watch.
         */
        internal const val HOUR_CLEAR_MS: Double = 15 * 60_000.0

        /** How much of the turn, up to the seam, fades: three hours. */
        public const val TURN_FADE_SHARE: Double = 0.25

        /** The strength left of a mark at the very end of the turn. */
        public const val TURN_FADE_FLOOR: Double = 0.25

        /** "Plan dial", for the widget gallery and a screen reader. */
        public val title: String get() = DialWord.TITLE.text
        public val summary: String get() = DialWord.SUMMARY.text

        /** "PLANNED 16:51", or once old, "PLAN FROM 14:05 · OLD". */
        public fun planned(atMs: Double, old: Boolean, zone: ZoneId): String =
            (if (old) DialWord.PLANNED_OLD else DialWord.PLANNED).format(ZoneClock.of(zone).label(atMs))

        /**
         * The dial at [nowMs]. Prices come from the price record where it
         * has them, else from the plan's own. [untilMs] runs the quarters on
         * past twelve hours to that time, so a finger can turn the face on
         * into the rest of the plan; the face itself is always twelve hours.
         */
        public operator fun invoke(plan: PlanEntry?, prices: PriceEntry?, nowMs: Double, untilMs: Double? = null): PlanDial {
            val zone = householdZone(plan?.timeZone ?: prices?.timeZone)
            val clock = ZoneClock.of(zone)
            val first = clock.alignDown(nowMs, QUARTER_MS)
            val count = untilMs?.let { max(COUNT, ceil((it - first) / QUARTER_MS).toInt()) } ?: COUNT
            val grid = SlotGrid(firstMs = first, stepMs = QUARTER_MS, count = count, fromMs = first, toMs = first + count * QUARTER_MS)

            val slots = (if (prices != null && prices.prices.slots.isNotEmpty()) prices.prices.slots else plan?.prices ?: emptyList())
                .filter { it.totalMinor.isFinite() }
                .sortedBy { it.startMs }
            val battery = (plan?.battery ?: emptyList()).sortedBy { it.startMs }
            val charges = plan?.charges ?: emptyList()
            val currency = prices?.prices?.currency ?: plan?.currency ?: "SEK"

            // What holds in the part of quarter `q` still to come: the box
            // starts its plan the moment it makes it, so the first slot often
            // begins inside the quarter running now.
            fun <T> holding(items: List<T>, q: Int, start: (T) -> Double, length: (T) -> Double): T? {
                val a = max(grid.startMs(q), nowMs)
                val b = grid.endMs(q)
                val i = last(items, a, start)
                if (i != null && a < start(items[i]) + length(items[i])) return items[i]
                val next = (i ?: -1) + 1
                return if (next < items.size && start(items[next]) < b) items[next] else null
            }
            fun price(q: Int): Double? = holding(slots, q, { it.startMs }, { it.durationMs })?.totalMinor
            val power = (plan?.daylight?.power ?: emptyList()).sortedBy { it.fromMs }
            // The forecast's watts at the middle of the part of quarter `q`
            // to come.
            fun sunW(q: Int): Double? {
                val mid = (max(grid.startMs(q), nowMs) + grid.endMs(q)) / 2
                val k = last(power, mid) { it.fromMs } ?: return null
                return if (mid < power[k].toMs) power[k].w else null
            }
            fun planned(q: Int): PlanEntry.Slot? = holding(battery, q, { it.startMs }, { it.durationMs })

            val minors = (0 until count).map { price(it) }
            val scale = PriceScale(minors.filterNotNull(), currency = currency)

            val goals = LinkedHashMap<Int, Double>()
            for (c in charges) {
                if (!(c.toMs > first && c.fromMs < grid.toMs) || plan?.chargesAgain(c) == true) continue
                val pct = c.targetPct ?: continue
                val i = grid.index(atMs = c.toMs - 1) ?: continue
                goals[i] = pct
            }

            val quarters = (0 until count).map { i ->
                val start = grid.startMs(i)
                val end = grid.endMs(i)
                val slot = planned(i)
                val w = slot?.batteryW
                val action = w?.let { if (it > PlanGlance.IDLE_W) Battery.STORES else if (it < -PlanGlance.IDLE_W) Battery.GIVES else Battery.WAITS } ?: Battery.WAITS
                Quarter(
                    startMs = start,
                    minor = minors[i],
                    level = minors[i]?.let { scale.step(it) - 1 },
                    battery = action,
                    batteryW = w,
                    car = charges.any { it.fromMs < end && it.toMs > start },
                    carGoalPct = goals[i],
                    levelPct = slot?.levelPct,
                    sunW = sunW(i),
                    soldW = slot?.soldW ?: 0.0,
                )
            }

            val unit = PriceUnits.unit(currency)
            fun figure(minor: Double): String = Words.decimal(PriceStrip.text(abs(minor), currency))

            // The cheapest two hours of all the quarters ahead: with the
            // whole plan, the ones Now's and the lanes' sentence name.
            var cheapest: IntRange? = null
            var cheapestText: String? = null
            val ahead = slots.filter { it.startMs + it.durationMs > nowMs && it.startMs < grid.toMs }
            val block = if (ahead.size >= 2) PriceStrip.bestBlock(ahead, hours = 2.0, cheapest = true) else null
            if (block != null) {
                val mean = ahead.map { it.totalMinor }.sum() / ahead.size
                if (block.meanMinor < mean * PlanGlance.CHEAP_SHARE || block.meanMinor < 0) {
                    val a = grid.index(atMs = max(block.startMs, nowMs))
                    val b = grid.index(atMs = min(block.endMs, grid.toMs) - 1)
                    if (a != null && b != null && a <= b) {
                        cheapest = a..b
                        cheapestText = PriceWord.CHEAPEST.format(clock.label(block.startMs) + "–" + clock.label(block.endMs), figure(block.meanMinor) + " " + unit.label.uppercase(Locale.ROOT))
                    }
                }
            }

            val marks = linkedSetOf(0)
            if (cheapest != null) {
                marks.add(cheapest.first)
                marks.add(cheapest.last)
            }
            marks.addAll(goals.keys)

            // "186 ÖRE", as the drawing's middle says it.
            val unitWord = unit.label.uppercase(Locale.ROOT)
            // The forecast from now on: a guess at the sun gone by says nothing.
            val sun = (plan?.daylight?.sun ?: emptyList()).mapNotNull { s ->
                val from = max(s.fromMs, nowMs)
                val to = min(s.toMs, grid.toMs)
                if (from < to) from..to else null
            }
            // A time from the next midnight on is tomorrow's, named apart
            // from the time so neither is cut to fit.
            val midnight = nowMs + (1440 - clock.minuteOfDay(nowMs)) * 60_000.0
            val times = (0 until count).map { i -> clock.label(if (i == 0) nowMs else grid.startMs(i)) }
            val tomorrowFrom = (0 until count).firstOrNull { grid.startMs(it) >= midnight } ?: count
            val priceTexts = minors.map { m -> m?.let { figure(it) + " " + unitWord } ?: DialWord.NO_PRICE.text }
            val doing = quarters.map { q ->
                val parts = ArrayList<String>()
                val w = q.batteryW
                when {
                    w == null -> parts.add(DialWord.NO_PLAN.text)
                    q.battery == Battery.STORES -> parts.add(DialWord.STORES.format(Words.decimal(PowerFormat.text(w)).uppercase(Locale.ROOT)))
                    q.battery == Battery.GIVES && q.soldW > 0 -> parts.add(DialWord.GIVES_SELLS.format(Words.decimal(PowerFormat.text(q.soldW)).uppercase(Locale.ROOT)))
                    q.battery == Battery.GIVES -> parts.add(DialWord.GIVES.format(Words.decimal(PowerFormat.text(w)).uppercase(Locale.ROOT)))
                    else -> parts.add(DialWord.WAITS.text)
                }
                q.levelPct?.let { parts.add(PlanGlance.percent(it)) }
                val goal = q.carGoalPct
                if (goal != null) {
                    // The iPhone's face says "CAR" and "TO 80 %" apart; this
                    // face keeps them on one line until it takes face G.
                    parts.add(DialWord.CAR.text + " " + DialWord.TO.format(PlanGlance.percent(goal)))
                } else if (q.car) {
                    parts.add(DialWord.CAR.text)
                }
                parts.joinToString(" · ")
            }
            return PlanDial(
                grid = grid,
                quarters = quarters,
                offset = 0,
                fullW = max(LEAST_FULL_W, quarters.mapNotNull { q -> q.batteryW?.let { abs(it) } }.maxOrNull() ?: 0.0),
                sunFullW = max(LEAST_FULL_W, power.maxOfOrNull { it.w } ?: 0.0),
                hours = faceHours(0, grid, nowMs, zone),
                nowMs = nowMs,
                currency = currency,
                zone = zone,
                cheapest = cheapest,
                cheapestText = cheapestText,
                landmarks = marks,
                hasPlan = battery.isNotEmpty(),
                sun = sun,
                times = times,
                tomorrowFrom = tomorrowFrom,
                prices = priceTexts,
                doing = doing,
            )
        }

        private fun faceHours(offset: Int, grid: SlotGrid, nowMs: Double, zone: ZoneId): List<Hour> {
            val clock = ZoneClock.of(zone)
            val hourMs = 3_600_000.0
            val start = if (offset == 0) nowMs else grid.startMs(offset)
            val end = grid.startMs(offset) + COUNT * QUARTER_MS
            val out = ArrayList<Hour>()
            var t = clock.alignDown(start, hourMs) + hourMs
            while (t < end) {
                if (t - start >= HOUR_CLEAR_MS && end - t >= HOUR_CLEAR_MS && clock.minuteOfDay(t) % 60 == 0) {
                    out.add(Hour(angle = clockAngle(t, clock), label = clock.label(t).take(2)))
                }
                t += hourMs
            }
            return out
        }

        /** The index of the last element starting at or before [t], by one binary search over sorted starts. */
        internal fun <T> last(items: List<T>, t: Double, start: (T) -> Double): Int? {
            var lo = 0
            var hi = items.size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (start(items[mid]) <= t) lo = mid + 1 else hi = mid
            }
            return if (lo == 0) null else lo - 1
        }

        internal fun clockAngle(ms: Double, clock: ZoneClock): Double {
            val half = 43_200_000.0
            var local = (ms + clock.offsetMs(ms)).rem(half)
            if (local < 0) local += half
            return local / half * 2 * PI
        }
    }
}

/**
 * The dial's mono words, on the phone and the watch. The English is the
 * key; the Swedish is `Resources/sv.lproj/Dial.strings` on iPhone, and
 * `WordTablesTest` holds the two equal.
 */
internal enum class DialWord(val raw: String) {
    STORES("CHARGES · %@"),
    GIVES("DISCHARGES · %@"),
    GIVES_SELLS("DISCHARGES · SELLS %@"),
    CHARGES("CHARGES"),
    DISCHARGES("DISCHARGES"),
    DISCHARGES_SELLS("DISCHARGES · SELLS"),
    WAITS("WAITS"),
    NO_PLAN("NO PLAN"),
    CAR("CAR"),
    TO("TO %@"),
    NOW("NOW"),
    NEXT("NEXT"),
    PLAN("PLAN"),
    SUN("SUN"),
    HEAT("HEAT"),
    FROM("FROM %@"),
    HOURS_ON("+%@ H"),
    NO_PRICE("NO PRICE YET"),
    PLANNED("PLANNED %@"),
    PLANNED_OLD("PLAN FROM %@ · OLD"),
    SAVING("ABOUT %@ LESS THAN NO BATTERY · TO %@"),
    TITLE("Plan dial"),
    SUMMARY("The next twelve hours as a clock: what the battery does and when the car charges."),
    ;

    public val text: String get() = Words.text(raw, sv)

    fun format(vararg args: String): String = Words.fill(text, args)

    companion object {
        /** `Dial.strings`, keyed by the English. */
        val sv: Map<String, String> = mapOf(
            "CHARGES · %@" to "LADDAR · %@",
            "DISCHARGES · %@" to "LADDAR UR · %@",
            "DISCHARGES · SELLS %@" to "LADDAR UR · SÄLJER %@",
            "CHARGES" to "LADDAR",
            "DISCHARGES" to "LADDAR UR",
            "DISCHARGES · SELLS" to "LADDAR UR · SÄLJER",
            "WAITS" to "VILAR",
            "NO PLAN" to "INGEN PLAN",
            "CAR" to "BIL",
            "TO %@" to "TILL %@",
            "NOW" to "NU",
            "NEXT" to "NÄSTA",
            "PLAN" to "PLAN",
            "SUN" to "SOL",
            "HEAT" to "VÄRME",
            "FROM %@" to "FRÅN %@",
            "+%@ H" to "+%@ H",
            "NO PRICE YET" to "INGET PRIS ÄN",
            "PLANNED %@" to "PLANERAD %@",
            "PLAN FROM %@ · OLD" to "PLAN FRÅN %@ · GAMMAL",
            "Plan dial" to "Plantavla",
            "The next twelve hours as a clock: what the battery does and when the car charges." to "De kommande tolv timmarna som en klocka: vad batteriet gör och när bilen laddar.",
            "ABOUT %@ LESS THAN NO BATTERY · TO %@" to "CIRKA %@ BILLIGARE ÄN UTAN BATTERI · TILL %@",
        )
    }
}
