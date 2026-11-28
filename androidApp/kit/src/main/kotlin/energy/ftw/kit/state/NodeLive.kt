package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Flow
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.GridGlance
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.SourceState
import energy.ftw.shared.charts.LiveSample
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * What a node's view says around its live trace: the footer that says how
 * the reading reaches the phone, from which device and how often it reads,
 * the line under the chart, and the hero's words and second fact. Plain
 * values, so each can be tested. The twin of NodeLive.swift.
 */
public object NodeLive {
    /** Energy one way and the other, in Wh: Swift's `(inWh:, outWh:)`. */
    public data class Energy(val inWh: Double, val outWh: Double)

    /**
     * The foot of a node's view: how the reading reaches the phone, the
     * device behind it, and how often that device reads, as in "VIA RELAY
     * · SUNGROW · READS EVERY 1 S". The home has no device of its own: the
     * box calculates it. The status line under the title speaks for the
     * whole home; while it gives the home's age ([titleSaysAge]) the footer
     * does not repeat it. Otherwise a node that is not live starts with its
     * own: "○ AS OF 14:05 · VIA RELAY · SUNGROW", a clock time, never a
     * count of seconds. A switch between the relay and FTW Cloud changes the
     * path's word and nothing else.
     */
    public fun footer(node: EnergyNode, f: NodeFreshness, carrier: CarrierKind, periodMs: Double?, titleSaysAge: Boolean, nowMs: Double, zone: ZoneId): String {
        val via = when (carrier) {
            CarrierKind.RELAY -> NodeWords.text("VIA RELAY")
            CarrierKind.TUNNEL -> NodeWords.text("ENCRYPTED VIA FTW CLOUD")
            CarrierKind.WEBRTC -> NodeWords.text("VIA DIRECT LINK")
            CarrierKind.CLOUD -> NodeWords.text("VIA FTW CLOUD")
            CarrierKind.CACHE -> NodeWords.text("SAVED ON THIS PHONE")
            CarrierKind.NONE -> NodeWords.text("NOT CONNECTED")
        }
        val device = if (node == EnergyNode.HOME) NodeWords.text("CALCULATED") else deviceName(f.sourceName)
        val parts = (listOf(via) + listOfNotNull(device)).toMutableList()
        if (!titleSaysAge && !f.live) {
            val age = f.ageMs
            val head = when {
                f.srcState == SourceState.NEVER && age == null -> NodeWords.text("NO READING YET")
                age != null -> NodeWords.format("AS OF %@", AppWords.clock(nowMs - age, zone))
                else -> NodeWords.text("NOT LIVE")
            }
            // A device that is not live reads at no cadence worth naming.
            return (listOf("○ $head") + parts).joinToString(" · ")
        }
        if (periodMs != null && carrier != CarrierKind.CACHE && carrier != CarrierKind.NONE) {
            val seconds = max(1L, swiftRounded(periodMs / 1000))
            parts.add(NodeWords.format("READS EVERY %@ S", seconds.toString()))
        }
        return parts.joinToString(" · ")
    }

    /**
     * The device as the box names it, in the footer's caps: "sungrow_sh10"
     * reads "SUNGROW SH10". Null when the box gives no name.
     */
    public fun deviceName(name: String?): String? {
        val words = (name ?: "").split('_', '-', ' ').filter { it.isNotEmpty() }
        return if (words.isEmpty()) null else words.joinToString(" ").uppercase()
    }

    /**
     * Energy in and out of the site over the runs, up to [untilMs], by
     * joining readings with straight lines. A silence that broke the line
     * counts for nothing.
     */
    public fun energy(runs: List<List<LiveSample>>, untilMs: Double = Double.POSITIVE_INFINITY): Energy {
        var inWh = 0.0
        var outWh = 0.0
        for (run in runs) {
            for ((a, b) in run.zipWithNext()) {
                if (a.t >= untilMs) continue
                val end = min(b.t, untilMs)
                val vb = if (b.t > a.t) a.v + (b.v - a.v) * (end - a.t) / (b.t - a.t) else b.v
                val wh = (a.v + vb) / 2 * (end - a.t) / 3_600_000
                if (wh >= 0) inWh += wh else outWh -= wh
            }
        }
        return Energy(inWh, outWh)
    }

    /**
     * Five minutes hold little energy: "42 Wh" under a kilowatt hour, so
     * the line never says 0.0 while the battery works.
     */
    public fun energy(wh: Double): String {
        val a = max(0.0, wh)
        return if (a < 1_000) "${swiftRounded(a)} Wh" else AppWords.energy(a)
    }

    /**
     * "5 min: charged 120 Wh · discharged 50 Wh", in the node's own words.
     * Watts as the node shows them: solar as what it makes.
     */
    public fun range(node: EnergyNode, e: Energy): String {
        val a = energy(e.inWh)
        val b = energy(e.outWh)
        return when (node) {
            EnergyNode.SOLAR -> NodeWords.format("5 min: made %@", a)
            EnergyNode.BATTERY -> NodeWords.format("5 min: charged %@ · discharged %@", a, b)
            EnergyNode.HOME -> NodeWords.format("5 min: used %@", a)
            EnergyNode.GRID -> NodeWords.format("5 min: bought %@ · sold %@", a, b)
            EnergyNode.CAR -> NodeWords.format("5 min: charged %@", a)
        }
    }

    /** The same up to the finger: "so far". */
    public fun soFar(node: EnergyNode, e: Energy): String =
        if (node.directions != null) {
            NodeWords.format("↑ %@ ↓ %@ so far", energy(e.inWh), energy(e.outWh))
        } else {
            NodeWords.format("%@ so far", energy(e.inWh))
        }

    /** Between two fingers: "↑ 80 Wh ↓ 0 Wh". */
    public fun between(node: EnergyNode, e: Energy): String =
        if (node.directions != null) NodeWords.format("↑ %@ ↓ %@", energy(e.inWh), energy(e.outWh)) else energy(e.inWh)

    /**
     * The grid's cost per hour at this moment's price: "≈ 2.94 kr/h", or
     * what selling earns. An estimate, and it says so.
     */
    public fun gridCost(watts: Double, priceMinor: Double?, currency: String): String? {
        if (priceMinor == null || abs(watts) <= Flow.IDLE_W) return null
        val perHour = abs(priceMinor * watts / 1000 / 100)
        val figure = AppWords.decimal(PowerFormat.fixed(perHour, if (perHour >= 100) 0 else 2)) + " " + GridGlance.currencyUnit(currency) + "/h"
        return if (watts > 0) "≈ $figure" else NodeWords.format("earns ≈ %@", figure)
    }

    /** "82 % of forecast", for the sun in this hour. Null when the forecast says too little to compare. */
    public fun solarShare(madeW: Double, forecastW: Double?): String? {
        if (forecastW == null || forecastW <= 100 || madeW < 0) return null
        return NodeWords.format("%@ of forecast", AppWords.percent(swiftRounded(madeW / forecastW * 100).toDouble()))
    }

    /**
     * The sun's outlook from the forecast the box already sent: "11 kWh
     * expected" for the rest of today while it shines, and "sun from about
     * 07:45" while it is down or nearly gone. Null with no forecast, so the
     * view invents nothing.
     */
    public fun solarOutlook(forecast: List<PlanModel.Forecast>, nowMs: Double, zone: ZoneId): String? {
        val ahead = forecast.filter { it.startMs + it.durationMs > nowMs }.sortedBy { it.startMs }
        // A plan made this minute may start a few seconds from now; one
        // that starts more than a slot away says nothing of the sun now.
        val current = ahead.firstOrNull() ?: return null
        if (current.startMs - nowMs >= max(current.durationMs, 60_000.0)) return null
        val midnightMs = java.time.Instant.ofEpochMilli(kotlin.math.floor(nowMs).toLong()).atZone(zone).toLocalDate().plusDays(1)
            .atStartOfDay(zone).toInstant().toEpochMilli().toDouble()
        val restWh = ahead.fold(0.0) { sum, slot ->
            val from = max(slot.startMs, nowMs)
            val to = min(slot.startMs + slot.durationMs, midnightMs)
            if (to > from) sum + slot.pvW * (to - from) / 3_600_000 else sum
        }
        if (current.pvW > Flow.IDLE_W && restWh >= 100) return NodeWords.format("%@ expected", AppWords.energy(restWh))
        // The next rise: the first slot with sun after the dark one now or
        // the next one to come.
        val dark = if (current.pvW > Flow.IDLE_W) ahead.indexOfFirst { it.pvW <= Flow.IDLE_W }.takeIf { it >= 0 } ?: return null else 0
        val rise = ahead.drop(dark).firstOrNull { it.pvW > Flow.IDLE_W } ?: return null
        return NodeWords.format("sun from about %@", AppWords.clock(rise.startMs, zone))
    }

    /**
     * The hero's words over two fingers on the live trace, short enough to
     * keep one size on one line: "05:44–05:47 · avg 437 W", or "05:44 · avg
     * 437 W" inside one minute. The tag on the chart keeps the seconds.
     */
    public fun spanWords(fromMs: Double, toMs: Double, meanW: Double, zone: ZoneId): String {
        val a = AppWords.clock(fromMs, zone)
        val b = AppWords.clock(toMs, zone)
        return (if (a == b) a else "$a–$b") + " · " + NodeWords.format("avg %@", AppWords.power(abs(meanW)))
    }

    /** Where the home's power comes from this second, as shares of one. */
    public data class Shares(val sun: Double, val battery: Double, val grid: Double)

    /**
     * Where the home's power comes from this second, as shares of one:
     * the sun, the battery and the grid. Signs as the box gives them.
     */
    public fun homeShares(pvW: Double, batteryW: Double, gridW: Double): Shares? {
        val sun = max(0.0, -pvW)
        val battery = max(0.0, -batteryW)
        val grid = max(0.0, gridW)
        val total = sun + battery + grid
        if (total <= Flow.IDLE_W) return null
        return Shares(sun / total, battery / total, grid / total)
    }

    /** The hero's word under a finger: "14:31:42 · discharging". */
    public fun `when`(ms: Double, word: String): String = Readouts.seconds(ms) + " · " + word

    /** The tag on the rule: "14:31:42  2 412 W". */
    public fun tag(ms: Double, watts: Double): String = Readouts.seconds(ms) + "  " + AppWords.power(abs(watts))

    /** Swift's `rounded()`: half away from zero. */
    private fun swiftRounded(v: Double): Long = if (v >= 0) kotlin.math.floor(v + 0.5).toLong() else -kotlin.math.floor(-v + 0.5).toLong()
}

/**
 * Which series a node's history shows: its own first, the others in Now's
 * order, and never none.
 */
public object SeriesPick {
    public fun ordered(series: List<EnergyNode>, own: EnergyNode): List<EnergyNode> {
        val rest = EnergyNode.entries.filter { it != own && it in series }
        return (if (own in series) listOf(own) else emptyList()) + rest
    }

    /** A tap on a chip: in or out, but the last one stays. */
    public fun toggled(series: List<EnergyNode>, tapped: EnergyNode, own: EnergyNode): List<EnergyNode> {
        if (tapped in series) {
            if (series.size <= 1) return series
            return ordered(series.filter { it != tapped }, own)
        }
        return ordered(series + tapped, own)
    }

    /** What was kept, read back: unknown names dropped, the node's own series when nothing is left. */
    public fun read(stored: String?, own: EnergyNode): List<EnergyNode> {
        val kept = (stored ?: "").split(',').filter { it.isNotEmpty() }.mapNotNull { raw -> EnergyNode.entries.firstOrNull { it.raw == raw } }
        return ordered(kept.ifEmpty { listOf(own) }, own)
    }
}
