package energy.ftw.demo

import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import kotlinx.serialization.json.JsonElement
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// The demo's day over the grid, from the same five-minute buckets its
// history serves, so the grid widget's totals and its chart add up as they
// do on a real box. Priced the way Core prices it: each quarter hour's
// import at that quarter's price, less its export at the spot price.

/** On iPhone it nests in `SimulatedHouse`; see SimulatedHistory.kt for why it does not here. */
internal data class GridDay(
    var importWh: Double = 0.0,
    var exportWh: Double = 0.0,
    var importCostOre: Double = 0.0,
    var exportRevenueOre: Double = 0.0,
    /** From local midnight to now. */
    var expectedMs: Double = 0.0,
)

/**
 * The spot price the demo pays for export: the share of the total
 * price the plan's spot column carries (`mpcActions`).
 */
internal val SimulatedHouse.Companion.spotShare: Double get() = 0.6

/** Local midnight before [ms], on the house's clock. */
internal fun SimulatedHouse.midnight(ms: Double): Double = ms - hourOfDay(ms) * 3_600_000

/**
 * Today so far, bucket by bucket. A bucket still filling holds its
 * energy so far, as the box's ledger does.
 */
internal fun SimulatedHouse.gridDay(nowMs: Double): GridDay {
    val from = midnight(nowMs)
    val day = GridDay(expectedMs = nowMs - from)
    var t = from
    while (t < nowMs) {
        val b = bucket(t, nowMs = nowMs)
        if (b != null) {
            val kwh = b.grid * SimulatedHouse.bucketMs / 3_600_000 / 1000
            val quarter = floor(t / 900_000) * 900_000
            val price = priceAt(quarter + 450_000)
            if (kwh > 0) {
                day.importWh += kwh * 1000
                day.importCostOre += kwh * price
            } else {
                day.exportWh -= kwh * 1000
                day.exportRevenueOre -= kwh * price * SimulatedHouse.spotShare
            }
        }
        t += SimulatedHouse.bucketMs
    }
    return day
}

/**
 * One day of `GET /api/savings/daily`, in Core's fields. Today comes
 * from the buckets; earlier days from the made-up ledger, priced at a
 * flat day's average. The saving holds its share of the day so far,
 * and the no-solar, no-battery cost is what was paid plus what was
 * saved, as the box's own figures add up. The bill it compares covers
 * only the time the box knew the home's use, as Core counts it since
 * srcfl/ftw#2144. The self-consumption baseline is there because a real
 * box sends it; the app never reads it.
 */
internal fun SimulatedBox.savingsRow(dayOffset: Int, nowMs: Double): JsonElement {
    val day = house.localDay(nowMs - dayOffset.toDouble() * 86_400_000)
    val g: GridDay
    if (dayOffset == 0) {
        g = house.gridDay(nowMs = nowMs)
    } else {
        val l = house.ledger(dayOffset = dayOffset, nowMs = nowMs)
        g = GridDay(
            importWh = l.imp, exportWh = l.exp, importCostOre = l.imp / 1000 * 95,
            exportRevenueOre = l.exp / 1000 * 95 * SimulatedHouse.spotShare, expectedMs = 86_400_000.0,
        )
    }
    val l = house.ledger(dayOffset = dayOffset, nowMs = nowMs)
    val expected = g.expectedMs.rounded()
    val actual = (g.importCostOre - g.exportRevenueOre).rounded()
    val known = min(1.0, max(0.0, homeKnownShare))
    val priced = min(pricedShare, known)
    val compared = (actual * known).rounded()
    val saved = ((1_400 + 900 * house.wobble(dayOffset.toDouble() * 1e6, 5.0)) * min(1.0, g.expectedMs / 86_400_000)).rounded()
    return obj(
        "day" to str(day),
        "import_wh" to num(g.importWh.rounded()),
        "export_wh" to num(g.exportWh.rounded()),
        "load_wh" to num(l.load.rounded()),
        "pv_wh" to num(l.pv.rounded()),
        "ev_wh" to num(0),
        "import_cost_ore" to num(g.importCostOre.rounded()),
        "export_revenue_ore" to num(g.exportRevenueOre.rounded()),
        "actual_cost_ore" to num(actual),
        "compared_actual_cost_ore" to num(compared),
        "baseline_cost_ore" to num(compared + saved),
        "saved_ore" to num(saved),
        "self_consumption_cost_ore" to num((compared + saved * 0.2).rounded()),
        "self_consumption_saved_ore" to num((saved * 0.2).rounded()),
        "expected_ms" to num(expected),
        "history_covered_ms" to num((expected * known).rounded()),
        "priced_covered_ms" to num((expected * priced).rounded()),
        "history_coverage_pct" to num(known),
        "priced_coverage_pct" to num(priced),
        "resolution" to str("slot"),
    )
}

/** The whole answer for [days] days, today last, with the box's totals. */
internal fun SimulatedBox.savingsAnswer(days: Int, nowMs: Double): JsonElement {
    val rows = (days - 1 downTo 0).map { savingsRow(dayOffset = it, nowMs = nowMs) }
    fun sum(key: String): JsonElement = num(rows.fold(0.0) { acc, r -> acc + (r[key]?.number ?: 0.0) })
    val expected = rows.fold(0.0) { acc, r -> acc + (r["expected_ms"]?.number ?: 0.0) }
    val priced = rows.fold(0.0) { acc, r -> acc + (r["priced_covered_ms"]?.number ?: 0.0) }
    val known = rows.fold(0.0) { acc, r -> acc + (r["history_covered_ms"]?.number ?: 0.0) }
    val totals = obj(
        "import_wh" to sum("import_wh"), "export_wh" to sum("export_wh"), "load_wh" to sum("load_wh"),
        "actual_cost_ore" to sum("actual_cost_ore"), "compared_actual_cost_ore" to sum("compared_actual_cost_ore"),
        "baseline_cost_ore" to sum("baseline_cost_ore"), "saved_ore" to sum("saved_ore"),
        "self_consumption_cost_ore" to sum("self_consumption_cost_ore"), "self_consumption_saved_ore" to sum("self_consumption_saved_ore"),
        "expected_ms" to num(expected), "history_covered_ms" to num(known), "priced_covered_ms" to num(priced),
        "history_coverage_pct" to num(if (expected > 0) known / expected else 0.0),
        "priced_coverage_pct" to num(if (expected > 0) priced / expected else 0.0),
    )
    return obj(
        "days" to arr(rows), "totals" to totals,
        "tz" to str(house.timeZone.identifier), "value_scope" to str("site_total"),
        "baseline" to str("no_pv_no_battery_vehicle_energy_at_daily_average"),
        "baselines" to arr(listOf(str("no_pv_no_battery"), str("self_consumption"))),
    )
}
