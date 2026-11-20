package energy.ftw.shared.charts

import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PlanWord
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.PriceStrip
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.SlotLookup
import energy.ftw.shared.Words
import kotlin.math.abs
import kotlin.math.max

/**
 * Now's plan strip: the next twelve hours as 48 quarters from the one
 * running now. Per quarter, what the battery does, whether the car charges
 * and the price on a scale from zero; the runs the lanes and bars draw, the
 * hour labels, the quarters a finger bumps on and the line it reads.
 * Worked out once per minute or per plan, so a finger costs a subscript.
 * A view only maps it to its size.
 */
public data class PlanStrip(
    val grid: SlotGrid,
    val nowMs: Double,
    /**
     * What the battery does per quarter; null while it waits or without a
     * plan. A quarter sells when the box expects most of the battery's
     * power to leave the home.
     */
    val battery: List<Battery?>,
    val car: List<Boolean>,
    /** The quarter in which a car's charge ends, and the level it charges toward. */
    val goals: Map<Int, Double>,
    /** The price per quarter in minor units; null before the market has priced it. */
    val minor: List<Double?>,
    /** Its ink, by thirds of the window's range: the dearer, the stronger. */
    val thirds: List<PriceChart.Third?>,
    /** The bars stand on zero and reach a round top, so a bar's height is its price. */
    val scale: PriceScale,
    /** The price of the quarter running now, for the dashed line that carries it across the hours to come. */
    val nowMinor: Double?,
    /** Where the plan leaves the battery by each quarter's end, in percent; null where the box did not say. */
    val levelPct: List<Double?>,
    val batteryRuns: List<Run<Battery>>,
    val carRuns: List<Run<Boolean>>,
    /** Stretches of equal price, drawn as one bar. */
    val priceRuns: List<Run<Double>>,
    /** The battery's runs and the car's windows in the window, each with the figures a tap on it shows. */
    val passes: List<PlanPass>,
    /** Stretches the market has not priced yet: drawn as hatched stubs, never as a level. */
    val pending: List<Run<Boolean>>,
    /** Local three-hour marks: "18", "21", "00". */
    val hours: List<Tick>,
    /** Quarters that give a light impact under a finger: now, either end, the cheapest two hours' edges and each car goal. */
    val landmarks: Set<Int>,
    /** What a finger reads per quarter: "02:15 · 31 öre · stores · 58 % · car charges". */
    val readouts: List<String>,
    /**
     * The quarter's start, price and what the plan does, for the strip's
     * header under a finger: "02:15", "31", in whole öre as the readout,
     * and "stores · 58 % · car charges".
     */
    val quarters: List<Quarter>,
    /** "NEXT 12 H", "PLANNED 14:05" from the cache, "OLD PLAN · 14:05". */
    val kicker: String,
    /** The plan is old, the box could not plan, or it has not answered: every mark in ink3. */
    val grey: Boolean,
    /** The home has a charger, so the car's lane keeps its idle line. */
    val hasCar: Boolean,
) {
    public enum class Battery {
        STORES,
        GIVES,

        /** It discharges, and most of what it gives leaves the home through the meter (Anders, 4 Nov 2026). */
        SELLS,
    }

    /** Equal neighbours, drawn as one shape so a flat stretch has no seams. */
    public data class Run<V>(val first: Int, val count: Int, val value: V) {
        public val last: Int get() = first + count - 1
    }

    public data class Tick(val ms: Double, val label: String)

    /** The [quarters] names: null price before the market has priced it. */
    public data class Quarter(
        val time: String,
        val price: String?,
        /** Empty where the plan says nothing. */
        val doing: String = "",
    )

    /**
     * The quarters whose battery or car a new plan changed, on the same
     * quarters. A strip that moved on by a quarter compares nothing: that
     * is the clock, not a new plan.
     */
    public fun moved(old: PlanStrip): List<Int> {
        if (old.grid != grid) return emptyList()
        return (0 until minOf(count, COUNT)).filter { old.battery[it] != battery[it] || old.car[it] != car[it] }
    }

    private val count: Int get() = battery.size

    public companion object {
        public const val QUARTER_MS: Double = 15 * 60_000.0
        public const val COUNT: Int = 48

        /**
         * The price row's height at its least, and the most it grows to
         * when Now has room. Now's layout and the strip's drawing read the
         * same two.
         */
        public const val LEAST_PRICE: Double = 20.0
        public const val MOST_PRICE: Double = 140.0

        /**
         * The strip at the moment's minute, from the plan the moment was
         * read from: the next twelve hours, or for the plan's lanes
         * [quarters] (the whole plan), with the hours every six once it runs
         * past a day's half.
         */
        public fun build(entry: PlanEntry?, moment: PlanGlance.Moment, hasCar: Boolean, quarters: Int = COUNT, prices: List<PriceSlot>? = null): PlanStrip {
            val clock = ZoneClock.of(moment.timeZone)
            val nowMs = moment.atMs
            val first = clock.alignDown(nowMs, QUARTER_MS)
            val count = max(COUNT, quarters)
            val grid = SlotGrid(firstMs = first, stepMs = QUARTER_MS, count = count, fromMs = first, toMs = first + count * QUARTER_MS)

            // The prices this phone chose to show, where the price record
            // has them, else the ones under the plan.
            val shown = (prices ?: entry?.prices ?: emptyList()).filter { it.totalMinor.isFinite() && it.durationMs > 0 }.sortedBy { it.startMs }
            val slots = (entry?.battery ?: emptyList()).sortedBy { it.startMs }
            val charges = entry?.charges ?: emptyList()
            val currency = entry?.currency ?: "SEK"

            // What holds in the part of a quarter still to come: the box
            // starts its plan the moment it makes it, so the first slot often
            // begins inside the quarter running now.
            fun <T> covering(items: List<T>, a: Double, b: Double, start: (T) -> Double, length: (T) -> Double): T? {
                val i = SlotLookup.clamped(items, a, start) ?: return null
                val item = items[i]
                if (start(item) <= a && a < start(item) + length(item)) return item
                val next = if (start(item) > a) i else i + 1
                return if (next < items.size && start(items[next]) < b) items[next] else null
            }

            val minor = arrayOfNulls<Double>(count)
            val planned = arrayOfNulls<PlanEntry.Slot>(count)
            val battery = arrayOfNulls<Battery>(count)
            val car = BooleanArray(count)
            for (i in 0 until count) {
                val start = grid.startMs(i)
                val end = grid.endMs(i)
                val from = max(start, nowMs)
                minor[i] = covering(shown, from, end, { it.startMs }, { it.durationMs })?.totalMinor
                val slot = covering(slots, from, end, { it.startMs }, { it.durationMs })
                planned[i] = slot
                battery[i] = slot?.let {
                    when {
                        it.batteryW > PlanGlance.IDLE_W -> Battery.STORES
                        it.batteryW < -PlanGlance.IDLE_W -> if (it.sells) Battery.SELLS else Battery.GIVES
                        else -> null
                    }
                }
                car[i] = charges.any { it.fromMs < end && it.toMs > start }
            }

            val goals = LinkedHashMap<Int, Double>()
            // Once per car, where its last window ends at the goal.
            for (c in charges) {
                if (!(c.toMs > first && c.toMs <= grid.toMs) || entry?.chargesAgain(c) == true) continue
                val pct = c.targetPct ?: continue
                val i = grid.index(atMs = c.toMs - 1) ?: continue
                goals[i] = pct
            }

            val known = minor.filterNotNull()
            val lo = known.minOrNull() ?: 0.0
            val hi = known.maxOrNull() ?: 0.0
            val thirds = minor.map { m -> m?.let { third(it, lo, hi) } }

            val landmarks = linkedSetOf(0, count - 1)
            val inside = shown.filter { it.startMs + it.durationMs > nowMs && it.startMs < grid.toMs }
            if (inside.size >= 2) {
                val block = PriceStrip.bestBlock(inside, hours = 2.0, cheapest = true)
                if (block != null) {
                    val mean = inside.map { it.totalMinor }.sum() / inside.size
                    if (block.meanMinor < mean * PlanGlance.CHEAP_SHARE || block.meanMinor < 0) {
                        val a = grid.index(atMs = max(block.startMs, nowMs))
                        val b = grid.index(atMs = minOf(block.endMs, grid.toMs) - 1)
                        if (a != null && b != null) {
                            landmarks.add(a)
                            landmarks.add(b)
                        }
                    }
                }
            }
            landmarks.addAll(goals.keys)

            // Whole local hours every three, or six on a long strip, by the
            // wall clock, so a day that changes its clock still reads 00, 03,
            // 06.
            val hours = ArrayList<Tick>()
            val every = if (count > 64) 360 else 180
            var t = clock.alignDown(first, 3_600_000.0) + 3_600_000
            while (t < grid.toMs - QUARTER_MS) {
                if (clock.minuteOfDay(t) % every == 0) hours.add(Tick(ms = t, label = clock.label(t).take(2)))
                t += 3_600_000
            }

            val unit = PriceUnits.unit(currency).label
            // What the plan does in each quarter, after its time and price.
            val doing = (0 until count).map { i ->
                val parts = ArrayList<String>()
                val slot = planned[i]
                if (slot != null) {
                    parts.add(
                        when (battery[i]) {
                            Battery.STORES -> PlanWord.STORES.text
                            Battery.GIVES -> PlanWord.GIVES.text
                            Battery.SELLS -> PlanWord.GIVES_SELLS.text
                            null -> PlanWord.WAITS.text
                        },
                    )
                    // Where the plan leaves the battery by the quarter's end.
                    slot.levelPct?.let { parts.add(PlanGlance.percent(it)) }
                }
                val goal = goals[i]
                if (goal != null) {
                    parts.add(PlanWord.CAR_GOAL.format(PlanGlance.percent(goal)))
                } else if (car[i]) {
                    parts.add(PlanWord.CAR_CHARGES_WORD.text)
                }
                parts.joinToString(" · ")
            }
            val readouts = (0 until count).map { i ->
                val parts = mutableListOf(clock.label(grid.startMs(i)))
                val m = minor[i]
                if (m != null) {
                    val figure = Words.decimal(PriceStrip.whole(abs(m), currency)) + " " + unit
                    parts.add(if (m < 0) figure + " " + PlanWord.BELOW_ZERO.text else figure)
                } else {
                    parts.add(PlanWord.NO_PRICE.text)
                }
                if (doing[i].isNotEmpty()) parts.add(doing[i])
                parts.joinToString(" · ")
            }

            // A plan kept from an earlier launch says when the box made it.
            val at = moment.readAtMs
            val kicker = when {
                moment.state == PlanGlance.State.PLAN && at != null -> PlanWord.PLANNED_AT.format(clock.label(at))
                moment.state == PlanGlance.State.OLD && at != null -> PlanWord.OLD_PLAN.format(clock.label(at))
                else -> if (count > COUNT) PlanWord.WHOLE_PLAN.text else PlanWord.NEXT_12H.text
            }

            val minorList = minor.toList()
            return PlanStrip(
                grid = grid,
                nowMs = nowMs,
                battery = battery.toList(),
                car = car.toList(),
                goals = goals,
                minor = minorList,
                thirds = thirds,
                scale = PriceScale(known, currency = currency),
                nowMinor = minorList.firstOrNull(),
                levelPct = planned.map { it?.levelPct },
                batteryRuns = runs(battery.toList()),
                carRuns = runs(car.map { if (it) true else null }),
                priceRuns = runs(minorList),
                passes = PlanPass.passes(entry, grid = grid, nowMs = nowMs, minor = minorList, clock = clock),
                pending = runs(minorList.map { if (it == null) true else null }),
                hours = hours,
                landmarks = landmarks,
                readouts = readouts,
                quarters = (0 until count).map { i ->
                    Quarter(time = clock.label(grid.startMs(i)), price = minor[i]?.let { Words.decimal(PriceStrip.whole(it, currency)) }, doing = doing[i])
                },
                kicker = kicker,
                grey = moment.isGrey,
                hasCar = hasCar || charges.isNotEmpty(),
            )
        }

        /** Which third of the window's range a price falls in. A flat window is the middle, not the cheap end. */
        internal fun third(v: Double, lo: Double, hi: Double): PriceChart.Third {
            if (!(hi - lo >= 0.5)) return PriceChart.Third.MIDDLE
            val third = (hi - lo) / 3
            return if (v < lo + third) PriceChart.Third.CHEAP else if (v >= lo + 2 * third) PriceChart.Third.DEAR else PriceChart.Third.MIDDLE
        }

        /** Stretches of equal values; null ends a stretch and starts none. */
        internal fun <V : Any> runs(values: List<V?>): List<Run<V>> {
            val out = ArrayList<Run<V>>()
            var i = 0
            while (i < values.size) {
                val v = values[i]
                if (v == null) {
                    i += 1
                    continue
                }
                var j = i + 1
                while (j < values.size && same(values[j], v)) j += 1
                out.add(Run(first = i, count = j - i, value = v))
                i = j
            }
            return out
        }

        /** Swift's `==`: prices compare as numbers, so 0 and −0 are one run. */
        private fun same(a: Any?, b: Any): Boolean = if (a is Double && b is Double) a == b else a == b
    }
}
