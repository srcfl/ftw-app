package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.HistoryPeriod
import energy.ftw.kit.format.HistorySpan
import energy.ftw.kit.format.MonthKey
import energy.ftw.kit.format.MonthSteps
import energy.ftw.kit.format.PeriodDay
import energy.ftw.kit.format.Savings
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.double
import energy.ftw.kit.support.long
import energy.ftw.kit.support.optDouble
import energy.ftw.kit.support.optObject
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.string
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * One day of the box's ledger, from `GET /api/energy/daily`, as the box
 * gave it. A flow the box missed for any part of the day comes as null:
 * the box keeps such a day unknown rather than a smaller number.
 */
public data class DayEnergy(
    /** "2026-11-21", on the household's clock. */
    val day: String,
    val importWh: Double? = null,
    val exportWh: Double? = null,
    val pvWh: Double? = null,
    val chargedWh: Double? = null,
    val dischargedWh: Double? = null,
    val loadWh: Double? = null,
    /**
     * The time the box recorded, and the day's time so far: all of it for
     * a day that is over. Null from a box that does not send them.
     */
    val coverageMs: Double? = null,
    val periodMs: Double? = null,
    /** The box's word for the day: complete, estimated, incomplete or balance_mismatch. */
    val quality: String? = null,
) {
    /**
     * What one node did that day, into the site and out of it, in the
     * words' order: made, used, charged and discharged, bought and sold.
     * Null when the box has no whole record of it. The car is not here: the
     * box counts it in its energy ledger.
     */
    public fun flow(node: EnergyNode): NodeLive.Energy? = when (node) {
        EnergyNode.SOLAR -> pvWh?.let { NodeLive.Energy(it, 0.0) }
        EnergyNode.HOME -> loadWh?.let { NodeLive.Energy(it, 0.0) }
        EnergyNode.BATTERY -> if (chargedWh != null && dischargedWh != null) NodeLive.Energy(chargedWh, dischargedWh) else null
        EnergyNode.GRID -> if (importWh != null && exportWh != null) NodeLive.Energy(importWh, exportWh) else null
        EnergyNode.CAR -> null
    }

    /** The box recorded less than 95 % of the day's time, or its readings did not add up. */
    public val withGaps: Boolean
        get() {
            if (quality == "balance_mismatch") return true
            val c = coverageMs ?: return false
            val p = periodMs ?: return false
            if (p <= 0) return false
            return c < p * Savings.WHOLE_COVERAGE
        }

    /** The box holds nothing at all for the day. */
    public val empty: Boolean get() = listOf(importWh, exportWh, pvWh, chargedWh, dischargedWh, loadWh).all { it == null }

    internal val json: JsonElement
        get() = buildJsonObject {
            put("day", day)
            importWh?.let { put("importWh", it) }
            exportWh?.let { put("exportWh", it) }
            pvWh?.let { put("pvWh", it) }
            chargedWh?.let { put("chargedWh", it) }
            dischargedWh?.let { put("dischargedWh", it) }
            loadWh?.let { put("loadWh", it) }
            coverageMs?.let { put("coverageMs", it) }
            periodMs?.let { put("periodMs", it) }
            quality?.let { put("quality", it) }
        }

    public companion object {
        /** The box's days, as it named them. A row with no day is not one. */
        public fun rows(wire: JsonElement?): List<DayEnergy> = (wire?.get("days")?.array ?: emptyList()).mapNotNull { row ->
            val day = row["day"]?.string ?: return@mapNotNull null
            if (Savings.dayParts(day) == null) return@mapNotNull null
            fun wh(key: String): Double? = row[key]?.number?.let { max(0.0, it) }
            DayEnergy(
                day = day, importWh = wh("import_wh"), exportWh = wh("export_wh"), pvWh = wh("pv_wh"),
                chargedWh = wh("bat_charged_wh"), dischargedWh = wh("bat_discharged_wh"), loadWh = wh("load_wh"),
                coverageMs = row["coverage_ms"]?.number, periodMs = row["period_ms"]?.number, quality = row["history_quality"]?.string,
            )
        }

        internal fun decode(e: JsonElement): DayEnergy {
            val m = e as? JsonObject ?: throw JsonShape("a day is not an object")
            return DayEnergy(
                day = m.string("day"), importWh = m.optDouble("importWh"), exportWh = m.optDouble("exportWh"), pvWh = m.optDouble("pvWh"),
                chargedWh = m.optDouble("chargedWh"), dischargedWh = m.optDouble("dischargedWh"), loadWh = m.optDouble("loadWh"),
                coverageMs = m.optDouble("coverageMs"), periodMs = m.optDouble("periodMs"), quality = m.optString("quality"),
            )
        }
    }
}

/** A value the box gave, and when, by the phone's clock. A day the box answered for after it was over never changes again. */
public data class Held<Value>(val value: Value, val atMs: Double) {
    /**
     * Answered once [day] was over, and the box's last word on it: Core
     * keeps a day open a few minutes past midnight for readings still on
     * their way, so a quarter of an hour is the margin.
     */
    public fun closed(day: PeriodDay): Boolean = atMs >= day.endMs + PeriodEnergyModel.CLOSE_MARGIN_MS
}

/** One node's row under Week or Month: its energy over the period in Today's words and order, and a bar per day. */
public data class PeriodRow(
    val node: EnergyNode,
    val line: String,
    val note: String?,
    /** The box said; false holds the row's shape before it does. */
    val known: Boolean,
    val bars: List<Bar>,
    /** The strip's scale: the most any day moved one way, 1 kWh at least, so a quiet week stays small. */
    val topWh: Double,
) {
    public data class Bar(val inWh: Double, val outWh: Double, val kind: Kind) {
        public enum class Kind {
            /** A day that is over, as the box recorded it. */
            MEASURED,

            /** A day that is over, that the box recorded only in part. */
            GAPS,

            /** Today: what the box has recorded so far, never a whole day. */
            SO_FAR,

            /** The box has no record of this node that day. */
            UNRECORDED,

            /** Asked for and not here yet. */
            WAITING,

            /** A day of this month still to come. */
            AHEAD,
        }
    }
}

public object PeriodRows {
    /**
     * One node's row from the days held. Sums only what the box recorded,
     * today so far included; days it has no record of are said, never
     * counted as nothing.
     */
    public fun make(node: EnergyNode, period: HistoryPeriod, energy: (String) -> DayEnergy?, car: (String) -> Double?, problem: String?): PeriodRow {
        val bars = ArrayList<PeriodRow.Bar>(period.days.size)
        var sumIn = 0.0
        var sumOut = 0.0
        var measured = 0
        var unrecorded = 0
        var gaps = 0
        var waiting = 0
        for ((i, day) in period.days.withIndex()) {
            val t = period.todayIndex
            if (t != null && i > t) {
                bars.add(PeriodRow.Bar(0.0, 0.0, PeriodRow.Bar.Kind.AHEAD))
                continue
            }
            val row = energy(day.key)
            val flow: NodeLive.Energy?
            val held: Boolean
            if (node == EnergyNode.CAR) {
                // A day the box recorded nothing at all, the ledger's
                // silence is no zero for the car either.
                val wh = car(day.key)
                held = wh != null
                flow = if (row?.empty == true) null else wh?.let { NodeLive.Energy(it, 0.0) }
            } else {
                held = row != null
                flow = row?.flow(node)
            }
            if (!held) {
                waiting += 1
                bars.add(PeriodRow.Bar(0.0, 0.0, PeriodRow.Bar.Kind.WAITING))
                continue
            }
            if (flow == null) {
                unrecorded += 1
                bars.add(PeriodRow.Bar(0.0, 0.0, PeriodRow.Bar.Kind.UNRECORDED))
                continue
            }
            measured += 1
            sumIn += flow.inWh
            sumOut += flow.outWh
            // The car's ledger names no gaps of its own.
            val partial = node != EnergyNode.CAR && row?.withGaps == true
            if (partial) gaps += 1
            val kind = if (i == period.todayIndex) PeriodRow.Bar.Kind.SO_FAR else if (partial) PeriodRow.Bar.Kind.GAPS else PeriodRow.Bar.Kind.MEASURED
            bars.add(PeriodRow.Bar(flow.inWh, flow.outWh, kind))
        }
        val shown = setOf(PeriodRow.Bar.Kind.MEASURED, PeriodRow.Bar.Kind.GAPS, PeriodRow.Bar.Kind.SO_FAR)
        val top = max(1_000.0, bars.filter { it.kind in shown }.maxOfOrNull { max(it.inWh, it.outWh) } ?: 0.0)

        // Nothing told yet: the shape, or what happens now.
        if (waiting > 0 && (problem == null || measured + unrecorded == 0)) {
            if (problem != null) return PeriodRow(node, problem, null, known = true, bars = bars, topWh = top)
            return PeriodRow(node, DayWords.shape(node), null, known = false, bars = bars, topWh = top)
        }
        if (measured == 0) return PeriodRow(node, NodeWords.text("Nothing recorded"), null, known = true, bars = bars, topWh = top)
        val line = if (node == EnergyNode.CAR) DayWords.car(wh = sumIn) else DayWords.line(node, EnergyToday(sumIn, sumOut, 0.0))
        val notes = ArrayList<String>()
        if (unrecorded > 0) notes.add(NodeWords.format("%@ not recorded", days(unrecorded)))
        if (gaps > 0) notes.add(NodeWords.format("%@ with gaps", days(gaps)))
        if (waiting > 0) notes.add(NodeWords.format("%@ still to read", days(waiting)))
        return PeriodRow(node, line, if (notes.isEmpty()) null else notes.joinToString(" · "), known = true, bars = bars, topWh = top)
    }

    /** "1 day", "3 days". */
    internal fun days(n: Int): String = if (n == 1) NodeWords.text("1 day") else NodeWords.format("%@ days", n.toString())
}

/**
 * Week and Month under History: the box's energy per day, from
 * `GET /api/energy/daily`, and the car's from its energy ledger.
 *
 * A day the box answered for once it was over never changes, so it is
 * kept in `periods-<site>` and never asked for again: a week asks for
 * today alone, a month that is over nothing at all. The open day is asked
 * for by the data's age, at most once a quarter hour while someone looks,
 * as the savings are. First frame from the file; no timer runs. The twin
 * of PeriodEnergy.swift; each ask runs in [scope], the owner's.
 */
public class PeriodEnergyModel(private val site: SiteModel, private val scope: CoroutineScope) {
    /** What the header shows. Leaving Month goes back to this month. */
    public var span: HistorySpan
        get() = spanState
        set(value) {
            if (value == spanState) return
            spanState = value
            if (value != HistorySpan.MONTH) month = null
            ask?.evaluate()
        }
    private var spanState by mutableStateOf(HistorySpan.TODAY)

    /** The month Month shows; null is this month. */
    public var month: MonthKey? by mutableStateOf(null)
        private set

    /** The box's days, by name, and when it gave each. */
    public var energy: Map<String, Held<DayEnergy>> by mutableStateOf(emptyMap())
        private set

    /** What the car took each day, in Wh, from the box's ledger. */
    public var car: Map<String, Held<Double>> by mutableStateOf(emptyMap())
        private set

    /**
     * The newest month the box answered with nothing in it: there is
     * nothing before it to step to. Kept in the file.
     */
    public var emptyMonth: MonthKey? by mutableStateOf(null)
        private set

    /**
     * On a box that answered a month by name with other days, the oldest
     * month `?days=` reaches. Each month's answer is judged on its own, so
     * this holds only until a month comes back by name; never kept.
     */
    public var reachFloor: MonthKey? by mutableStateOf(null)
        private set

    /** The oldest month the box can serve, as far as its answers have said. */
    public val earliest: MonthKey? get() = listOfNotNull(emptyMonth, reachFloor).maxOrNull()

    /** The box answered since launch: what is shown is not only the file. */
    public var answered: Boolean by mutableStateOf(false)
        private set

    /** The home has a charger, so the car's row is asked for. */
    public var withCar: Boolean
        get() = withCarState
        set(value) {
            if (value == withCarState) return
            withCarState = value
            ask?.evaluate()
        }
    private var withCarState by mutableStateOf(false)

    private var ask: LiveAsk? = null
    private var active = 0

    /** What the last ask could not do, for the period it was for. */
    private var failure: Pair<String, String>? by mutableStateOf(null)

    internal data class File(
        val version: Int = VERSION,
        val energy: Map<String, Held<DayEnergy>>,
        val car: Map<String, Held<Double>>,
        /** [emptyMonth]. */
        val earliest: String?,
    ) {
        val json: JsonElement
            get() = buildJsonObject {
                put("version", version)
                put("energy", buildJsonObject { for ((k, h) in energy) put(k, buildJsonObject { put("value", h.value.json); put("atMs", h.atMs) }) })
                put("car", buildJsonObject { for ((k, h) in car) put(k, buildJsonObject { put("value", h.value); put("atMs", h.atMs) }) })
                earliest?.let { put("earliest", it) }
            }

        companion object {
            const val VERSION: Int = 1

            /** The file, or null for anything JSONDecoder would refuse. */
            fun decode(e: JsonElement): File? = try {
                val m = e as? JsonObject ?: throw JsonShape("the file is not an object")
                val version = m.long("version")
                if (version !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("version is past an Int")
                fun <V> held(key: String, value: (JsonElement) -> V): Map<String, Held<V>> =
                    (m.optObject(key) ?: throw JsonShape("$key is missing")).mapValues { (_, v) ->
                        val h = v as? JsonObject ?: throw JsonShape("a held day is not an object")
                        Held(value(h["value"] ?: throw JsonShape("value is missing")), h.double("atMs"))
                    }
                File(
                    version = version.toInt(),
                    energy = held("energy", DayEnergy::decode),
                    car = held("car") { it.number ?: throw JsonShape("a car day is not a number") },
                    earliest = m.optString("earliest"),
                )
            } catch (_: JsonShape) {
                null
            }
        }
    }

    init {
        val kept = site.keptFile(FILE)?.let(File::decode)
        if (kept != null && kept.version == File.VERSION) {
            energy = kept.energy
            car = kept.car
            emptyMonth = kept.earliest?.let(MonthKey::of)
        }
        site.keepFile(FILE) {
            if (energy.isEmpty() && car.isEmpty()) null else File(energy = energy, car = car, earliest = emptyMonth?.toString()).json
        }
        ask = LiveAsk(site, scope, want = { wanted() }, ask = { load() })
    }

    public fun activate() {
        active += 1
        ask?.evaluate()
    }

    public fun deactivate() {
        active = max(0, active - 1)
        ask?.evaluate()
    }

    /** The household's clock: the box's zone once it has named one. */
    public val zone: ZoneId get() = EVText.householdZone(boxTZ = site.session.box?.tz)

    public val currentMonth: MonthKey get() = MonthKey.of(site.nowMs, zone)
    public val shownMonth: MonthKey get() = month ?: currentMonth

    /** What the header's arrows may do for the month shown. */
    public val steps: MonthSteps get() = MonthSteps.of(shownMonth, current = currentMonth, earliest = earliest)

    /** One month back or on, within what the box can serve. */
    public fun step(by: Int) {
        val next = shownMonth.adding(by)
        if (!(if (by < 0) steps.back else steps.forward)) return
        month = if (next == currentMonth) null else next
        ask?.evaluate()
    }

    /** The days shown; null under Today, which the tiles tell. */
    public fun period(nowMs: Double): HistoryPeriod? = when (span) {
        HistorySpan.TODAY -> null
        HistorySpan.WEEK -> HistoryPeriod.week(nowMs, zone)
        HistorySpan.MONTH -> HistoryPeriod.month(month ?: MonthKey.of(nowMs, zone), nowMs, zone)
    }

    /** What happens now, for the period shown, while it lacks something. */
    public fun problem(nowMs: Double): String? {
        if (site.heardFromBox && !site.hasPassthrough) return NodeWords.text("Update FTW on your box to see weeks and months.")
        val f = failure ?: return null
        return if (f.first == period(nowMs)?.id) f.second else null
    }

    /** One node's row for [period]. */
    public fun row(node: EnergyNode, period: HistoryPeriod, nowMs: Double): PeriodRow =
        PeriodRows.make(node, period, energy = { energy[it]?.value }, car = { car[it]?.value }, problem = problem(nowMs))

    /**
     * "AS OF 14:35" for the open day's figures; nothing for a period that
     * is over, whose days never change.
     */
    public fun asOf(period: HistoryPeriod, nowMs: Double): String? {
        val t = period.todayIndex ?: return null
        val at = energy[period.days[t].key]?.atMs ?: return null
        val clock = if (Savings.dayName(at, zone) == period.days[t].key) AppWords.clock(at, zone) else AppWords.day(at, nowMs, zone)
        val text = NodeWords.format("AS OF %@", clock)
        return (if (answered) text else NodeWords.text("SAVED ON THIS PHONE") + " · " + text).uppercase()
    }

    // Asking

    /**
     * The period and, while it runs, the quarter hour: a new quarter makes
     * today's figures old. A period whose days are all held closed asks
     * nothing.
     */
    private fun wanted(): String? {
        if (active <= 0 || !site.documentVisible || !site.hasPassthrough) return null
        val p = period(site.nowMs) ?: return null
        if (p.isOpen) return "period ${p.id} $withCar ${(site.nowMs / 900_000).toLong()}"
        return if (unheld(p, energy) == null && (!withCar || unheld(p, car) == null)) null else "period ${p.id} $withCar"
    }

    /** The first begun day of [p] not held closed. */
    private fun <V> unheld(p: HistoryPeriod, held: Map<String, Held<V>>): Int? =
        p.begun.indexOfFirst { day -> !(held[day.key]?.closed(day) ?: false) }.takeIf { it >= 0 }

    internal suspend fun load() {
        val p = period(site.nowMs) ?: return
        try {
            unheld(p, energy)?.let { loadEnergy(p, from = it) }
            if (withCar) unheld(p, car)?.let { loadCar(p, from = it) }
            answered = true
            if (failure?.first == p.id) failure = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (failure?.first != p.id || p.begun.none { energy[it.key] != null }) {
                failure = p.id to ((e as? HelpfulError)?.help ?: HistoryModel.failure(e, hadSome = false))
            }
            throw e
        }
    }

    /**
     * From the first day not held closed: the days since it for a period
     * that runs, which every box serves, or the month by name.
     */
    private suspend fun loadEnergy(p: HistoryPeriod, from: Int) {
        val now = site.nowMs
        var rows: List<DayEnergy>
        if (p.isOpen) {
            rows = daily(mapOf("days" to (p.begun.size - from).toString()))
        } else {
            val m = (p.kind as? HistoryPeriod.Kind.Month)?.month ?: return
            rows = daily(mapOf("month" to m.toString()))
            if (isMonth(rows, m)) {
                reachFloor = null
            } else {
                // A box from before Core 0.164 reads no month and answers
                // its last seven days, which early in a month hold days of
                // the month before. Only an answer wholly inside the month
                // is the month; anything else asks by days, as far back as
                // they reach.
                val reach = reachable(now)
                reachFloor = maxOf(reachFloor ?: reach, reach)
                if (m < reach) {
                    throw BoxApiError("E_MONTH", NodeWords.text("Update FTW on your box to see months this far back."), null)
                }
                val today = Instant.ofEpochMilli(floor(now).toLong()).atZone(zone).toLocalDate()
                val first = Instant.ofEpochMilli(floor(p.days[0].startMs).toLong()).atZone(zone).toLocalDate()
                val n = ChronoUnit.DAYS.between(first, today) + 1
                rows = daily(mapOf("days" to n.toString()))
            }
        }
        val next = energy.toMutableMap()
        for (r in rows) next[r.day] = Held(r, now)
        if (rows.isNotEmpty()) answered = true
        // A month the box holds nothing for: nothing before it to step to.
        val month = (p.kind as? HistoryPeriod.Kind.Month)?.month
        if (month != null && p.begun.all { next[it.key]?.value?.empty ?: false }) {
            emptyMonth = maxOf(emptyMonth ?: month, month)
        }
        energy = pruned(next, keeping = p.days.map { it.key }.toSet())
    }

    private suspend fun daily(query: Map<String, String>): List<DayEnergy> =
        DayEnergy.rows(site.callBox(ApiMethod.GET, "/api/energy/daily", query = query))

    /** The oldest month whose first day `?days=` still reaches. */
    internal fun reachable(nowMs: Double): MonthKey {
        val today = Instant.ofEpochMilli(floor(nowMs).toLong()).atZone(zone).toLocalDate()
        val edge = today.minusDays((DAYS_REACH - 1).toLong())
        val m = MonthKey(edge.year, edge.monthValue)
        return if (edge.dayOfMonth == 1) m else m.adding(1)
    }

    /**
     * The car per day from the box's ledger: one bucket per day, a read
     * for each run of days of one length, so a day the clocks change keeps
     * its own 23 or 25 hours.
     */
    private suspend fun loadCar(p: HistoryPeriod, from: Int) {
        val asked = p.begun.drop(from)
        val now = floor(site.nowMs)
        val wh = HashMap<String, Double>()
        for (run in runs(asked)) {
            val first = run.firstOrNull() ?: continue
            val last = run.last()
            val until = minOf(last.endMs, now)
            if (until <= first.startMs) continue
            val wire = site.callBox(
                ApiMethod.GET, "/api/energy/history",
                query = mapOf(
                    "since" to first.startMs.toLong().toString(), "until" to until.toLong().toString(),
                    "bucket" to "${swiftRounded(first.lengthMs / 60_000)}m", "scope" to "system",
                ),
            )
            wh.putAll(carDays(wire?.get("points")?.array ?: emptyList(), run))
        }
        // A day the ledger has no row for, the car took nothing.
        val next = car.toMutableMap()
        for (d in asked) next[d.key] = Held(wh[d.key] ?: 0.0, site.nowMs)
        car = pruned(next, keeping = p.days.map { it.key }.toSet())
    }

    public companion object {
        /** How long past midnight the box may still change a day. */
        public const val CLOSE_MARGIN_MS: Double = 15 * 60_000.0

        /** How far `?days=` reaches back, today included. */
        internal const val DAYS_REACH: Int = 90

        /** Days the file keeps, newest first: a year and a month of stepping. */
        internal const val KEPT_DAYS: Int = 400

        /** The ledger's name for energy into a car. */
        internal const val CAR_FLOW: String = "vehicle_charge"

        internal const val FILE: String = "periods"

        /** Days in a row of the same length, in order. */
        internal fun runs(days: List<PeriodDay>): List<List<PeriodDay>> {
            val out = ArrayList<MutableList<PeriodDay>>()
            for (d in days) {
                val last = out.lastOrNull()?.lastOrNull()
                if (last != null && last.lengthMs == d.lengthMs && last.endMs == d.startMs) out.last().add(d) else out.add(mutableListOf(d))
            }
            return out
        }

        /** The ledger's rows for the car, summed into the day each starts in. A row the box marks invalid is not the car's energy. */
        internal fun carDays(points: List<JsonElement>, days: List<PeriodDay>): Map<String, Double> {
            val out = HashMap<String, Double>()
            for (p in points) {
                if (p["flow"]?.string != CAR_FLOW || p["quality"]?.string == "invalid") continue
                val start = p["bucket_start_ms"]?.number ?: continue
                val wh = p["energy_wh"]?.number ?: continue
                val day = days.firstOrNull { it.startMs <= start && start < it.endMs } ?: continue
                out[day.key] = (out[day.key] ?: 0.0) + max(0.0, wh)
            }
            return out
        }

        /**
         * The newest days only, so the file stays small however far back the
         * viewer steps, and the days on screen whatever their age: an older
         * month just opened must not lose the days it was asked for.
         */
        internal fun <V> pruned(held: Map<String, Held<V>>, keeping: Set<String> = emptySet()): Map<String, Held<V>> {
            if (held.size <= KEPT_DAYS) return held
            val keep = held.keys.sortedDescending().take(KEPT_DAYS).toSet() + keeping
            return held.filterKeys { it in keep }
        }

        /** An answer that is the month asked for: every day inside it. */
        internal fun isMonth(rows: List<DayEnergy>, month: MonthKey): Boolean {
            val prefix = "$month-"
            return rows.isNotEmpty() && rows.all { it.day.startsWith(prefix) }
        }

        /** Swift's `rounded()`: half away from zero. */
        private fun swiftRounded(v: Double): Long = if (v >= 0) floor(v + 0.5).toLong() else -floor(-v + 0.5).toLong()
    }
}
