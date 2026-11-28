package energy.ftw.demo

import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.PlanSlot
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.HistQuery
import energy.ftw.wire.protocol.HistoryGeometry
import energy.ftw.wire.protocol.MISSING_SAMPLE
import energy.ftw.wire.protocol.Resolution
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// The demo house's past and its plan: made up from the same sun, load and
// prices it runs on now, so the history leads into the live reading and
// the plan follows on from it. Deterministic, so two runs of a test agree.
//
// On iPhone `Bucket` and `Step` nest in `SimulatedHouse`, declared in an
// extension in this file; Kotlin cannot add a nested type from another
// file, so they live here at the top.

/** Mean watts over one five-minute bucket, site-signed. */
internal data class Bucket(
    val grid: Double = 0.0,
    val pv: Double = 0.0,
    val battery: Double = 0.0,
    val load: Double = 0.0,
    val ev: Double = 0.0,
) {
    operator fun plus(b: Bucket): Bucket = Bucket(grid + b.grid, pv + b.pv, battery + b.battery, load + b.load, ev + b.ev)

    fun scaled(k: Double): Bucket = Bucket(grid * k, pv * k, battery * k, load * k, ev * k)

    fun value(series: String): Double? = when (series) {
        "grid_w" -> grid
        "pv_w" -> pv
        "battery_w" -> battery
        "load_w" -> load
        else -> null
    }
}

internal val SimulatedHouse.Companion.bucketMs: Double get() = 300_000.0

/** How far back the made-up past reaches: 48 hours and a tile's slack. */
internal val SimulatedHouse.Companion.pastMs: Double get() = 62 * 3_600_000.0
internal val SimulatedHouse.Companion.minSoc: Double get() = 0.1

internal fun SimulatedHouse.recordLive(nowMs: Double, dtMs: Double) {
    if (liveSinceMs == null) liveSinceMs = nowMs
    val start = floor(nowMs / SimulatedHouse.bucketMs) * SimulatedHouse.bucketMs
    val b = Bucket(grid = gridW, pv = pvW, battery = batteryW, load = baseLoadW, ev = evW)
    val e = liveBuckets[start] ?: (Bucket() to 0.0)
    liveBuckets[start] = (e.first + b.scaled(dtMs)) to (e.second + dtMs)
}

/**
 * One bucket as the box's ledger would answer it: what the house did
 * live when it was running, the made-up past before that, and nothing
 * for a bucket that has not begun.
 */
internal fun SimulatedHouse.bucket(startMs: Double, nowMs: Double): Bucket? {
    if (startMs > nowMs) return null
    val live = liveBuckets[startMs]
    if (live != null && live.second > 0) {
        // The ledger's bucket is still filling: energy so far over the
        // whole bucket's length, as the box's mean power is.
        val full = startMs + SimulatedHouse.bucketMs <= nowMs
        return live.first.scaled(1 / (if (full) live.second else SimulatedHouse.bucketMs))
    }
    ensurePast(nowMs)
    return pastBuckets[startMs]
}

private fun SimulatedHouse.ensurePast(nowMs: Double) {
    if (pastBuckets.isNotEmpty()) return
    val end = floor((liveSinceMs ?: nowMs) / SimulatedHouse.bucketMs) * SimulatedHouse.bucketMs
    var t = end - SimulatedHouse.pastMs
    var soc = 0.45
    while (t < end) {
        val mid = t + SimulatedHouse.bucketMs / 2
        // A bucket is a mean over five minutes, so the made-up past is
        // too.
        val pv = (0 until 5).map { pvAt(t + it * 60_000.0 + 30_000) }.sum() / 5
        val base = (0 until 5).map { baseLoadAt(t + it * 60_000.0 + 30_000) }.sum() / 5
        val ev = pastCarW(mid)
        val price = priceAt(mid)
        var b = decide(price = price, mean = 90.0, pv = pv, base = base, ev = ev, soc = soc, mode = "planner_passive_arbitrage")
        if (b > 0 && soc >= 0.98) b = 0.0
        if (b < 0 && soc <= SimulatedHouse.minSoc) b = 0.0
        soc = max(0.0, min(1.0, soc + b * SimulatedHouse.bucketMs / 3_600_000 * (if (b > 0) 0.95 else 1 / 0.95) / batteryCapacityWh))
        // Load is the house without the car, as Core's consumer use is.
        pastBuckets[t] = Bucket(grid = (base + ev + b + pv).rounded(), pv = pv, battery = b.rounded(), load = base, ev = ev)
        t += SimulatedHouse.bucketMs
    }
}

/** The car charged in the small hours of the last two nights. */
internal fun SimulatedHouse.pastCarW(ms: Double): Double {
    val h = hourOfDay(ms)
    val day = floor(ms / 86_400_000)
    val hours = if (day % 2 == 0.0) 3.0 else 1.5
    return if (h >= 1 && h < 1 + hours) SimulatedHouse.CHARGER_W else 0.0
}

/**
 * What the battery does for one slot, in the plan's way: cheap hours
 * fill it, spare sun goes in, dear hours cover the home. The margin the
 * household chose keeps more in it: a careful plan buys in more hours
 * and gives power in fewer, so a change of style moves quarters.
 */
internal fun SimulatedHouse.decide(price: Double, mean: Double, pv: Double, base: Double, ev: Double, soc: Double, mode: String): Double {
    val net = base + ev + pv
    val margin = min(1.0, safetyK)
    val keep = 0.2 + 0.25 * margin
    return when (mode) {
        "idle" -> 0.0
        "charge" -> if (soc < 0.995) batteryMaxW else 0.0
        "self_consumption" -> max(-batteryMaxW, min(batteryMaxW, -net))
        "peak_shaving" -> if (net > 6_000) -(net - 6_000) else (if (pv < -500) min(batteryMaxW, -net) else 0.0)
        else -> when {
            net < -200 -> min(batteryMaxW, -net)
            price < mean * (0.6 + 0.2 * margin) && soc < 0.9 -> 3_000.0
            mode == "planner_arbitrage" && price > mean * 1.35 && soc > keep + 0.15 -> -batteryMaxW
            price > mean * (1.02 + 0.3 * margin) && soc > keep -> -min(batteryMaxW, max(0.0, net))
            else -> 0.0
        }
    }
}

/** One slot of the demo's plan. */
internal data class Step(
    val startMs: Double,
    val durationMs: Double,
    val batteryW: Double,
    val gridW: Double,
    val pvW: Double,
    val loadW: Double,
    val evW: Double,
    val priceMinor: Double,
    val soc: Double,
    val reason: String,
)

/**
 * The next 24 hours in quarter hours, the one running now first and
 * starting now.
 */
internal fun SimulatedHouse.plan(nowMs: Double, hours: Double = 24.0): List<Step> {
    val slotMs = 900_000.0
    var t = floor(nowMs / slotMs) * slotMs
    val end = t + hours * 3_600_000
    val prices = mutableListOf<Double>()
    var probe = t
    while (probe < end) {
        prices += priceAt(probe + slotMs / 2)
        probe += slotMs
    }
    val mean = prices.sum() / max(1, prices.size).toDouble()
    val car = carWindows(nowMs)
    var soc = socFraction
    // The demo leaves the battery near where it found it by the end of
    // its day, so what its plan is worth compares honestly.
    val endFloor = socFraction - 0.02
    val out = mutableListOf<Step>()
    while (t < end) {
        val start = max(t, nowMs)
        val len = t + slotMs - start
        val mid = t + slotMs / 2
        val pv = pvAt(mid)
        val base = baseLoadAt(mid)
        val ev = if (car.any { mid >= it.startMs && mid < it.endMs }) SimulatedHouse.CHARGER_W else 0.0
        val price = priceAt(mid)
        var b = decide(price = price, mean = mean, pv = pv, base = base, ev = ev, soc = soc, mode = modeKey)
        if (b > 0 && soc >= 0.98) b = 0.0
        if (b < 0 && soc <= SimulatedHouse.minSoc) b = 0.0
        if (b < 0 && t >= end - 8 * 3_600_000 && soc <= endFloor) b = 0.0
        b = b.rounded()
        soc = max(0.0, min(1.0, soc + b * len / 3_600_000 * (if (b > 0) 0.95 else 1 / 0.95) / batteryCapacityWh))
        val grid = (base + ev + b + pv).rounded()
        out += Step(
            startMs = start, durationMs = len, batteryW = b, gridW = grid, pvW = pv, loadW = base, evW = ev, priceMinor = price, soc = soc,
            reason = reason(b = b, grid = grid, pv = pv, price = price, mean = mean, soc = soc),
        )
        t += slotMs
    }
    return out
}

/** The box's reason codes, read off the numbers as Core reads them. */
@Suppress("UNUSED_PARAMETER")
private fun reason(b: Double, grid: Double, pv: Double, price: Double, mean: Double, soc: Double): String {
    if (abs(b) <= 100) return if (soc <= SimulatedHouse.minSoc + 0.005) "reserve_held" else "idle"
    if (b > 0) return if (grid > 100 && price < mean) "cheap_import" else "solar_surplus"
    if (grid < -100) return "export_paid"
    return if (price > mean * 1.1) "expensive_import" else "idle"
}

/**
 * The tiles a query asks for, packed as the box packs them: the mean
 * of the buckets under each point, a hole where there are none, and the
 * tile still filling marked partial.
 */
internal fun SimulatedBox.historyTiles(q: HistQuery): List<HistChunk> {
    val now = scheduler.nowMs
    val plan = HistoryGeometry.plan(q.res, fromMs = q.fromMs, toMs = min(q.toMs, now), maxPoints = q.maxPoints ?: 2000)
    val stepMs = HistoryGeometry.spec(plan.res).stepMs
    val span = HistoryGeometry.spec(plan.res).tileSpanMs
    val held = LinkedHashMap<String, String>()
    for (h in q.have) if (h.tileId !in held) held[h.tileId] = h.etag
    val out = mutableListOf<HistChunk>()
    for (tile in plan.tiles) {
        val columns = mutableListOf<List<Int>>()
        for (series in q.series) {
            val column = mutableListOf<Int>()
            for (p in 0 until tile.points) {
                var sum = 0.0
                var n = 0.0
                for (k in 0 until plan.stride) {
                    val at = tile.startMs + (p * plan.stride + k).toDouble() * stepMs
                    if (q.res != Resolution.FIVE_MINUTES) {
                        // The hourly store is the mean of its buckets.
                        var hs = 0.0
                        var hn = 0.0
                        for (m in 0 until 12) {
                            val v = house.bucket(at + m * SimulatedHouse.bucketMs, nowMs = now)?.value(series)
                            if (v != null) {
                                hs += v
                                hn += 1
                            }
                        }
                        if (hn > 0) {
                            sum += hs / hn
                            n += 1
                        }
                        continue
                    }
                    val v = house.bucket(at, nowMs = now)?.value(series)
                    if (v != null) {
                        sum += v
                        n += 1
                    }
                }
                column += if (!historyOnlyMissing && n > 0) {
                    max(Int.MIN_VALUE.toDouble() + 1, min(Int.MAX_VALUE.toDouble(), (sum / n).rounded())).toInt()
                } else {
                    MISSING_SAMPLE
                }
            }
            columns += column
        }
        val data = HistoryGeometry.pack(columns)
        val etag = HistoryGeometry.etag(data)
        val partial = tile.startMs + span > now
        if (!partial && held[tile.tileId] == etag) continue
        out += HistChunk(tile.tileId, etag, plan.res, tile.startMs, plan.stepMs, q.series, data, partial)
    }
    return out
}

/**
 * The plan as `plan.get` answers it.
 * The plan as Core sends it: made once a quarter, or when the mode
 * or the preferences change, and the same plan until then.
 */
internal fun SimulatedBox.sessionPlan(): Plan {
    val quarter = floor(scheduler.nowMs / 900_000)
    val made = madePlan
    var plan = if (made != null && made.quarter == quarter && made.rev == house.planRev) {
        made.plan
    } else {
        val steps = house.plan(nowMs = scheduler.nowMs)
        val fresh = Plan(
            rev = house.planRev,
            uptimeMs = uptimeMs,
            slots = steps.map {
                PlanSlot(
                    startMs = it.startMs.rounded(), durationMs = it.durationMs.rounded(), batteryW = it.batteryW, gridW = it.gridW,
                    priceMinor = it.priceMinor, reason = it.reason, socPermille = (it.soc * 1000).rounded(),
                )
            },
            stale = false,
            ceilingW = null,
        )
        madePlan = SimulatedBox.MadePlan(quarter, house.planRev, fresh)
        fresh
    }
    // The charger's share as it stands, pending or not, as Core reads it
    // each time it sends.
    plan = plan.copy(chargers = if (pushesPlan) listOf(planCharger(nowMs = scheduler.nowMs)) else null)
    return plan
}

/**
 * The planner's own document's actions, as GET /api/mpc/plan carries
 * them.
 */
internal fun SimulatedBox.mpcActions(): List<JsonElement> = house.plan(nowMs = scheduler.nowMs).map { s ->
    val slotStart = floor(s.startMs / 900_000) * 900_000
    var a: JsonElement = obj(
        "execution_start_ms" to num(s.startMs.rounded()),
        "slot_start_ms" to num(slotStart),
        "slot_len_min" to num(15),
        "price_ore" to num(s.priceMinor),
        "spot_ore" to num((s.priceMinor * 0.6).rounded()),
        "pv_w" to num(s.pvW),
        "forecast_pv_w" to num(s.pvW),
        "forecast_load_w" to num(s.loadW),
        "load_w" to num(s.loadW),
        "battery_w" to num(s.batteryW),
        "grid_w" to num(s.gridW),
        "soc" to num(s.soc),
        "reason" to str(s.reason),
    )
    if (s.evW > 0) a = a.setting("loadpoint_power_w", obj("garage" to num(s.evW)))
    a
}

/** The ledger's rows for the car, an hour at a time. */
internal fun SimulatedBox.carEnergyRows(sinceMs: Double, untilMs: Double, bucketMs: Double = 3_600_000.0): List<JsonElement> {
    val byStart = sortedMapOf<Double, Double>()
    var t = floor(sinceMs / 3_600_000) * 3_600_000
    val now = scheduler.nowMs
    while (t < untilMs) {
        var wh = 0.0
        if (house.bucket(t, nowMs = now) == null && t <= now) {
            // Before the made-up past: the nights the car charged, as far
            // back as the box has kept.
            if (now - t <= RECORDED_DAYS * 86_400_000.0) wh = house.pastCarW(t + 1_800_000)
        } else {
            for (m in 0 until 12) {
                val b = house.bucket(t + m * SimulatedHouse.bucketMs, nowMs = now)
                if (b != null) wh += b.ev * SimulatedHouse.bucketMs / 3_600_000
            }
        }
        // Core's grid: buckets of the asked length from `since`.
        val start = if (bucketMs <= 3_600_000) t else sinceMs + floor((t - sinceMs) / bucketMs) * bucketMs
        if (wh > 0) byStart[start] = (byStart[start] ?: 0.0) + wh
        t += 3_600_000
    }
    return byStart.map { (start, wh) ->
        obj(
            "schema_version" to num(1), "asset_id" to str("system"), "flow" to str("vehicle_charge"),
            "bucket_start_ms" to num(start), "bucket_len_ms" to num(max(bucketMs, 3_600_000.0)), "energy_wh" to num(wh.rounded()),
            "source" to str("meter"), "quality" to str("measured"), "provenance" to str("driver"), "sample_count" to num(12),
        )
    }
}

