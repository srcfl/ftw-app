package energy.ftw.shared.charts

import energy.ftw.shared.EnergyFormat
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PlanWord
import energy.ftw.shared.PriceStrip
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.Words
import energy.ftw.shared.rounded
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One pass of the plan on a strip of quarters: a run of the battery giving
 * power or storing, or a window in which a car charges. A tap on Now's
 * strip, or on the plan, chooses one; the row of three figures under the
 * price then says when it runs, what it does to the level, and the price
 * it meets (Now, proposal 5 on the design canvas, picked by Fredrik on
 * 1 Nov 2026). The first says what it does and until when, "Laddar ur ·
 * till 09:45", or when a later one runs, "Laddar · 22:00–23:30" (Hannes,
 * 4 Nov 2026: clearer than "Nu"). Worked out with the strip, so a tap is a
 * lookup.
 */
public data class PlanPass(
    val kind: Kind,
    val startMs: Double,
    val endMs: Double,
    /** The quarters of the strip it covers, cut to the strip. */
    val first: Int,
    val last: Int,
    /** When it runs, what it does to the level, and the price it meets. */
    val figures: List<Figure>,
    /** The pass in one line, for a screen reader. */
    val spoken: String,
    /**
     * For a battery run under way, the level the plan leads it to. The plan
     * holds no level for now, so the level figure takes its start from the
     * battery's reading ([figures] with `levelNow`).
     */
    internal val underWayToPct: Double?,
) {
    public enum class Kind(public val raw: String) { GIVES("gives"), STORES("stores"), CAR("car") }

    /** One of the three figures: a mono title, a figure and a line under it. */
    public data class Figure(
        val title: String,
        val tint: Tint,
        val value: String,
        val sub: String,
    ) {
        /** The title's ink: the pass's colour for the first, ink2 after. */
        public enum class Tint { GIVES, STORES, CAR, INK }
    }

    public val id: String get() = "${kind.raw}-${startMs.toLong()}"

    public val isBattery: Boolean get() = kind != Kind.CAR

    /**
     * The figures, with a run under way starting from the battery's level
     * now: "58 → 10 %" where the plan alone says "→ 10 %".
     */
    public fun figures(levelNow: Double?): List<Figure> {
        val to = underWayToPct
        if (to == null || levelNow == null || !levelNow.isFinite() || figures.size <= 1) return figures
        val out = figures.toMutableList()
        out[1] = Figure(title = out[1].title, tint = out[1].tint, value = level(levelNow, to), sub = out[1].sub)
        return out
    }

    public companion object {
        /** "58 → 10 %". */
        internal fun level(a: Double, b: Double): String = "${a.rounded().toLong()} → " + PlanGlance.percent(b)

        /**
         * The passes in a strip's window, in order: each battery run and each
         * car window that ends after [nowMs] and starts before the strip
         * ends. [minor] is the strip's price per quarter, so a pass's prices
         * are the ones its bars draw.
         */
        public fun passes(entry: PlanEntry?, grid: SlotGrid, nowMs: Double, minor: List<Double?>, clock: ZoneClock): List<PlanPass> {
            if (entry == null) return emptyList()
            val currency = entry.currency
            val unit = PriceUnits.unit(currency).label
            val slots = (entry.battery ?: emptyList()).sortedBy { it.startMs }
            fun price(m: Double): String = PriceStrip.whole(m, currency) + " " + unit
            fun energy(wh: Double): String = Words.decimal(EnergyFormat.label(wh))

            return PlanGlance.events(entry, fromMs = nowMs, toMs = grid.toMs).mapNotNull { e ->
                val kind = when (e.kind) {
                    PlanGlance.Kind.DISCHARGE -> Kind.GIVES
                    PlanGlance.Kind.CHARGE -> Kind.STORES
                    PlanGlance.Kind.CAR -> Kind.CAR
                    PlanGlance.Kind.CHEAP -> return@mapNotNull null
                }
                // Only what overlaps the window: the grid clamps an index, so
                // an event outside it would land on its first or last quarter.
                if (!(e.endMs > grid.firstMs && e.startMs < grid.toMs)) return@mapNotNull null
                val first = grid.index(atMs = max(e.startMs, grid.firstMs)) ?: return@mapNotNull null
                val last = grid.index(atMs = min(e.endMs, grid.toMs) - 1) ?: return@mapNotNull null
                if (last < first) return@mapNotNull null
                val prices = (first..last).mapNotNull { minor[it] }
                val underWay = e.startMs <= nowMs + PlanGlance.GRACE_MS
                val start = if (underWay) PlanWord.NOW.text else clock.label(e.startMs)
                val until = PlanWord.UNTIL.format(clock.label(e.endMs))
                // When it runs, under the word for what it does: until its
                // end while it is under way, its start and end after.
                val whenText = if (underWay) until else clock.label(e.startMs) + "–" + clock.label(e.endMs)
                val top = prices.maxOrNull()?.let { price(it) } ?: "—"
                val mean = if (prices.isEmpty()) "—" else price(prices.sum() / prices.size)

                val figures: List<Figure>
                val what: String
                when (kind) {
                    Kind.GIVES, Kind.STORES -> {
                        // The energy the run moves from now on, and the level
                        // it starts at where the plan says one: the slot that
                        // ends as it starts.
                        var wh = 0.0
                        for (s in slots) {
                            if (!(s.startMs < e.endMs && s.startMs + s.durationMs > max(e.startMs, nowMs))) continue
                            val overlap = min(e.endMs, s.startMs + s.durationMs) - max(max(s.startMs, e.startMs), nowMs)
                            wh += abs(s.batteryW) * max(0.0, overlap) / 3_600_000
                        }
                        val before = if (underWay) null else slots.lastOrNull { abs(it.startMs + it.durationMs - e.startMs) < 1 }?.levelPct
                        val end = e.endLevelPct
                        val level = when {
                            before != null && end != null -> level(before, end)
                            before == null && end != null -> "→ " + PlanGlance.percent(end)
                            else -> "—"
                        }
                        val gives = kind == Kind.GIVES
                        val third = when {
                            gives -> Figure(title = PlanWord.PASS_TOP_PRICE.text, tint = Figure.Tint.INK, value = top, sub = PlanWord.PASS_DURING.text)
                            e.reason == "solar_surplus" -> Figure(title = PlanWord.PASS_SOURCE.text, tint = Figure.Tint.INK, value = PlanWord.PASS_SUN.text, sub = PlanWord.PASS_NO_PURCHASE.text)
                            else -> Figure(title = PlanWord.PASS_MEAN_PRICE.text, tint = Figure.Tint.INK, value = mean, sub = PlanWord.PASS_FROM_GRID.text)
                        }
                        figures = listOf(
                            Figure(
                                title = PlanWord.PASS_BATTERY.text, tint = if (gives) Figure.Tint.GIVES else Figure.Tint.STORES,
                                value = (if (gives) PlanWord.PASS_DISCHARGES else PlanWord.PASS_CHARGES).text, sub = whenText,
                            ),
                            Figure(title = PlanWord.PASS_LEVEL.text, tint = Figure.Tint.INK, value = level, sub = PlanWord.PASS_IN_ALL.format(energy(wh))),
                            third,
                        )
                        what = (if (gives) PlanWord.BATTERY_GIVING else PlanWord.BATTERY_CHARGING).text +
                            ", " + start.lowercase(Locale.ROOT) + " " + until + ", " + third.title.lowercase(Locale.ROOT) + " " + third.value
                    }
                    Kind.CAR -> {
                        val pct = e.targetPct
                        val goal = if (pct != null) {
                            val by = e.goalMs?.let { PlanWord.PASS_READY_BY.format(clock.label(it)) } ?: (if (e.chargesAgain) PlanWord.PASS_AGAIN_LATER.text else "")
                            Figure(
                                title = PlanWord.PASS_GOAL.text, tint = Figure.Tint.INK,
                                value = if (e.chargesAgain) PlanWord.PASS_TOWARD.format(PlanGlance.percent(pct)) else PlanGlance.percent(pct), sub = by,
                            )
                        } else {
                            Figure(title = PlanWord.PASS_GOAL.text, tint = Figure.Tint.INK, value = "—", sub = "")
                        }
                        figures = listOf(
                            Figure(title = PlanWord.PASS_CAR.text, tint = Figure.Tint.CAR, value = PlanWord.PASS_CHARGES.text, sub = whenText),
                            goal,
                            Figure(title = PlanWord.PASS_MEAN_PRICE.text, tint = Figure.Tint.INK, value = mean, sub = e.energyWh?.let { energy(it) } ?: ""),
                        )
                        what = PlanWord.CAR.text + ", " + start.lowercase(Locale.ROOT) + " " + until + ", " + goal.title.lowercase(Locale.ROOT) + " " + goal.value
                    }
                }
                PlanPass(
                    kind = kind, startMs = e.startMs, endMs = e.endMs, first = first, last = last, figures = figures, spoken = what,
                    underWayToPct = if (kind != Kind.CAR && underWay) e.endLevelPct else null,
                )
            }
        }

        /** The pass a strip opens on: the battery's run under way or next, else the first car window. */
        public fun opening(passes: List<PlanPass>): PlanPass? = passes.firstOrNull { it.isBattery } ?: passes.firstOrNull()
    }
}
