package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.PlanSlot
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.optDouble
import energy.ftw.shared.PlanSaving
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * What the box means to do over the next hours. The battery and the grid
 * come from the session's own plan (`plan.get`); the sun and the home's use
 * come from the forecast the planner worked from (`GET /api/mpc/plan`),
 * read only while one of those two views is open.
 *
 * A plan is asked for when a view opens, again every quarter of an hour
 * while it stays open, and after a change of mode until the box has
 * replanned. Nothing runs while no plan is on screen. Each read runs in
 * [scope], the owner's.
 */
public class PlanModel(private val site: SiteModel, private val scope: CoroutineScope) {
    /**
     * One slot of the planner's forecast: what it expects the sun to make
     * and the home to use.
     */
    public data class Forecast(
        val startMs: Double,
        val durationMs: Double,
        /** Watts the sun is expected to make, never negative. */
        val pvW: Double,
        val loadW: Double,
        val priceMinor: Double?,
        /** The battery's planned level at the end of the slot, in percent. */
        val levelPct: Double? = null,
    ) {
        val id: Double get() = startMs

        /** As JSONEncoder writes the Swift value: a nil optional left out. */
        internal val json: JsonElement
            get() = buildJsonObject {
                put("startMs", startMs)
                put("durationMs", durationMs)
                put("pvW", pvW)
                put("loadW", loadW)
                priceMinor?.let { put("priceMinor", it) }
                levelPct?.let { put("levelPct", it) }
            }

        internal companion object {
            /** The slot, or [JsonShape] for anything JSONDecoder would refuse. */
            fun decode(e: JsonElement): Forecast {
                val m = e as? JsonObject ?: throw JsonShape("a forecast slot is not an object")
                fun need(key: String): Double = m.optDouble(key) ?: throw JsonShape("$key is missing")
                return Forecast(need("startMs"), need("durationMs"), need("pvW"), need("loadW"), m.optDouble("priceMinor"), m.optDouble("levelPct"))
            }
        }
    }

    /**
     * The plan on screen: the box's latest word, or the plan an earlier
     * launch kept, dated, until the box answers. The same plan again
     * changes nothing.
     */
    public var stamped: Stamped<Plan>? by mutableStateOf(site.kept?.plan?.cached)
        private set
    public var forecastStamp: Stamped<List<Forecast>>? by mutableStateOf(site.kept?.forecast?.cached)
        private set

    /**
     * Whether the box has answered for the forecast in this session. Until
     * then an empty forecast is unknown, not empty.
     */
    public var forecastLoaded: Boolean by mutableStateOf(false)
        private set

    /**
     * Whether the box has answered `plan.get` in this session. Until then
     * no plan is unknown, never "no plan".
     */
    public var loaded: Boolean by mutableStateOf(false)
        private set

    /**
     * When the box last sent its plan: an answer to `plan.get`, which
     * confirms the plan on screen even when it is the same, or a plan it
     * pushed.
     */
    public var receivedAtMs: Double? by mutableStateOf(null)
        private set
    public var problem: String? by mutableStateOf(null)
        private set

    /**
     * The plan before a change of the person's own and when the new one
     * came, so a screen can say what moved. Gone with the next plan.
     */
    public data class Move(val before: Plan, val atMs: Double)

    public var move: Move? by mutableStateOf(null)
        private set

    /**
     * What the planner reckons its plan saves against no battery, from its
     * own document, read with the forecast. Null until then, and when the
     * planner gave no baseline.
     */
    public var saving: PlanSaving? by mutableStateOf(null)
        private set

    private var ask: LiveAsk? = null
    private var forecastAsk: LiveAsk? = null
    private var active = 0
    private var forecastActive = 0
    private var want = 0
    private var following: Cancellable? = null

    /**
     * The plan on screen when the person sent a change, and when, until
     * the box replans.
     */
    private var awaiting: Pair<Plan, Double>? = null

    /** The plan on the session as last taken, so a pushed one is taken once. */
    private var sessionPlan: Plan? = null

    /**
     * Runs each time the box has sent its plan, the same or a new one, so
     * the widget's record is dated by it.
     */
    internal var received: (() -> Unit)? = null

    init {
        // Swift's closures hold the model weakly; here the site holds them
        // for as long as the site lives, which is as long as the model does.
        site.keep { it.copy(plan = stamped, forecast = forecastStamp) }
        // A plan also arrives unasked, right after a command.
        site.observe { sync() }
    }

    public val plan: Plan? get() = stamped?.value
    public val forecast: List<Forecast> get() = forecastStamp?.value ?: emptyList()

    /** Take the session's plan when the box sent a new one. */
    internal fun sync() {
        val p = site.session.plan ?: return
        if (p == sessionPlan) return
        sessionPlan = p
        receivedAtMs = site.nowMs
        take(p)
        received?.invoke()
    }

    private fun take(p: Plan) {
        val previous = plan
        Stamped.taking(Stamped(p, site.nowMs, StampOrigin.RELAY), stamped)?.let { stamped = it }
        if (previous == null || p.rev == previous.rev) return
        // The plan a change of the person's own brought is set beside the
        // one before it. Plans that follow within a couple of minutes are
        // the same change settling; a later one is the box's own replan.
        val before = awaiting
        if (before != null) {
            awaiting = null
            if (site.nowMs - before.second < MOVE_HOLD_MS) {
                move = Move(before.first, site.nowMs)
                return
            }
        }
        val m = move
        if (m != null && site.nowMs - m.atMs >= MOVE_HOLD_MS) move = null
    }

    public fun activate(forecast: Boolean = false) {
        active += 1
        if (ask == null) {
            ask = LiveAsk(
                site,
                scope,
                ReadOrder.PLAN,
                want = {
                    if (active > 0 && site.documentVisible) "plan $want ${floor(site.nowMs / REASK_MS).toLong()}" else null
                },
                ask = { load() },
            )
        }
        ask?.evaluate()
        if (!forecast) return
        forecastActive += 1
        if (forecastAsk == null) {
            forecastAsk = LiveAsk(
                site,
                scope,
                ReadOrder.PLAN,
                want = {
                    if (forecastActive > 0 && site.documentVisible && site.hasPassthrough) "forecast $want ${floor(site.nowMs / REASK_MS).toLong()}" else null
                },
                ask = { loadForecast() },
            )
        }
        forecastAsk?.evaluate()
    }

    public fun deactivate(forecast: Boolean = false) {
        active = max(0, active - 1)
        if (forecast) forecastActive = max(0, forecastActive - 1)
        ask?.evaluate()
        forecastAsk?.evaluate()
    }

    internal suspend fun load() {
        try {
            val p = site.core.plan()
            sessionPlan = p
            receivedAtMs = site.nowMs
            take(p)
            received?.invoke()
            if (!loaded) loaded = true
            if (problem != null) problem = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // The plan on screen stays; what happens now is that the app
            // asks again on its own, so that is what it says.
            problem = NodeWords.text("Couldn't get the plan from your box. Still trying.")
            throw e
        }
    }

    /**
     * One read of the plan, for the widgets while the app is in the
     * background. False when the box did not answer.
     */
    public suspend fun loadOnce(): Boolean = try {
        load()
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    internal suspend fun loadForecast() {
        val wire = site.callBox(ApiMethod.GET, "/api/mpc/plan")
        val next = Stamped(forecast(wire?.get("plan")?.get("actions")?.array ?: emptyList()), site.nowMs, StampOrigin.RELAY)
        val worth = saving(wire?.get("plan"))
        if (worth != saving) saving = worth
        Stamped.taking(next, forecastStamp)?.let { forecastStamp = it }
        if (!forecastLoaded) forecastLoaded = true
    }

    /**
     * The person sent a change that moves the plan: the plan now on screen
     * is the one to compare the next with. Its plan may come before the
     * box's receipt does.
     */
    public fun expectChange() {
        plan?.let { awaiting = it to site.nowMs }
    }

    /**
     * The box acknowledges a change before its planner has replanned, so
     * the plan is asked for again a few times, three seconds apart, until
     * its revision moves.
     */
    public fun follow() {
        following?.cancel()
        val before = plan?.rev
        var tries = 0
        fun step() {
            if (tries >= FOLLOW_TRIES || plan?.rev != before) return
            tries += 1
            want += 1
            ask?.evaluate()
            forecastAsk?.evaluate()
            following = site.scheduler.after(FOLLOW_MS) { step() }
        }
        step()
    }

    /** Slots from now to [AHEAD_MS] on, the one running now first. */
    public fun ahead(nowMs: Double): List<PlanSlot> = (plan?.slots ?: emptyList()).filter { it.endMs > nowMs && it.startMs < nowMs + AHEAD_MS }

    public fun forecastAhead(nowMs: Double): List<Forecast> = forecast.filter { it.startMs + it.durationMs > nowMs && it.startMs < nowMs + AHEAD_MS }

    public companion object {
        public const val AHEAD_MS: Double = 12 * 3_600_000.0
        internal const val REASK_MS: Double = 15 * 60_000.0
        internal const val FOLLOW_MS: Double = 3_000.0
        internal const val FOLLOW_TRIES: Int = 6

        /** How long plans after a change still count as that change. */
        internal const val MOVE_HOLD_MS: Double = 2 * 60_000.0

        /**
         * The plan's cost, the same hours with no battery, and the levels at
         * either end, from the planner's document.
         */
        internal fun saving(plan: JsonElement?): PlanSaving? {
            if (plan == null) return null
            val cost = plan["total_cost_ore"]?.number ?: return null
            val none = plan["baselines"]?.get("no_battery_ore")?.number ?: return null
            val start = plan["initial_soc"]?.number ?: return null
            val last = plan["actions"]?.array?.lastOrNull() ?: return null
            val end = last["soc"]?.number ?: return null
            val slotStart = last["slot_start_ms"]?.number ?: return null
            val len = last["slot_len_min"]?.number ?: return null
            return PlanSaving(costMinor = cost, noBatteryMinor = none, startLevel = start, endLevel = end, endMs = slotStart + len * 60_000)
        }

        internal fun forecast(actions: List<JsonElement>): List<Forecast> = actions.mapNotNull { a ->
            val start = a["execution_start_ms"]?.number ?: a["slot_start_ms"]?.number ?: return@mapNotNull null
            val slotStart = a["slot_start_ms"]?.number ?: return@mapNotNull null
            val len = a["slot_len_min"]?.number ?: return@mapNotNull null
            val end = slotStart + len * 60_000
            val pv = a["forecast_pv_w"]?.number ?: a["pv_w"]?.number ?: 0.0
            val load = a["forecast_load_w"]?.number ?: a["load_w"]?.number ?: 0.0
            val soc = a["soc"]?.number?.let { if (it.isFinite() && it >= 0 && it <= 1) it * 100 else null }
            Forecast(startMs = start, durationMs = max(0.0, end - start), pvW = abs(pv), loadW = max(0.0, load), priceMinor = a["price_ore"]?.number, levelPct = soc)
        }
    }
}

/**
 * A plan in sentences. The box sends reason codes; every word is decided
 * here. A plan is intent, not prophecy, so the words say what the box means
 * to do and never promise it.
 */
public object PlanText {
    public enum class Action { CHARGE, DISCHARGE, REST }

    /**
     * The box page's idle line for a battery that is neither charging nor
     * giving power.
     */
    internal const val IDLE_W: Double = 100.0

    /**
     * The box's reason codes in words. A price reason is relative: the box
     * gives power at noon because noon costs more than the night it
     * charged in, not because noon is expensive. "Power is dear" claimed
     * the second, and read wrong to a tester on a cheap day (26 October
     * 2026), so the words now say more and less.
     */
    public val reasons: Map<String, String> = mapOf(
        "cheap_import" to "power costs less",
        "expensive_import" to "power costs more",
        "solar_surplus" to "spare solar",
        "peak_shaving" to "holding the grid limit",
        "reserve_held" to "keeping a reserve",
        "export_paid" to "selling pays",
        "idle" to "nothing to gain",
    )

    /** A reason this app has not heard of is still the box's reason. */
    public fun reason(code: String): String = reasons[code]?.let(NodeWords::text) ?: code.replace("_", " ")

    public fun action(slot: PlanSlot): Action = when {
        slot.batteryW > IDLE_W -> Action.CHARGE
        slot.batteryW < -IDLE_W -> Action.DISCHARGE
        else -> Action.REST
    }

    /**
     * One sentence about the battery's next change, which is what a plan
     * is for: "Charges at 2.5 kW until 06:00, power costs less."
     */
    @Suppress("UNUSED_PARAMETER")
    public fun battery(slots: List<PlanSlot>, stale: Boolean, nowMs: Double, zone: ZoneId): String {
        if (stale) return NodeWords.text("Your box couldn't plan ahead just now, so it runs on safe defaults.")
        val first = slots.firstOrNull() ?: return NodeWords.text("No plan for the hours ahead yet.")
        val now = action(first)
        var end = 0
        while (end + 1 < slots.size && action(slots[end + 1]) == now) end += 1
        val until = AppWords.clock(slots[end].endMs, zone)
        val why = reason(first.reason)
        val peak = slots.subList(0, end + 1).maxOfOrNull { abs(it.batteryW) } ?: 0.0
        val lead = when (now) {
            Action.CHARGE -> NodeWords.format("Charges at up to %@ until %@, %@.", AppWords.power(peak), until, why)
            Action.DISCHARGE -> NodeWords.format("Gives the home up to %@ until %@, %@.", AppWords.power(peak), until, why)
            Action.REST -> NodeWords.format("Rests until %@, %@.", until, why)
        }
        if (end + 1 >= slots.size) return lead
        val next = slots[end + 1]
        return when (action(next)) {
            Action.CHARGE -> lead + " " + NodeWords.format("Then charges, %@.", reason(next.reason))
            Action.DISCHARGE -> lead + " " + NodeWords.format("Then discharges, %@.", reason(next.reason))
            Action.REST -> lead + " " + NodeWords.text("Then rests.")
        }
    }

    /**
     * What the grid is expected to do: how much the home buys and sells
     * over the hours ahead.
     */
    public fun grid(slots: List<PlanSlot>, stale: Boolean): String {
        if (stale) return NodeWords.text("Your box couldn't plan ahead just now, so it runs on safe defaults.")
        if (slots.isEmpty()) return NodeWords.text("No plan for the hours ahead yet.")
        var buy = 0.0
        var sell = 0.0
        for (s in slots) {
            val wh = abs(s.gridW) * s.durationMs / 3_600_000
            if (s.gridW >= 0) buy += wh else sell += wh
        }
        if (sell >= 100) {
            return NodeWords.format("Expects to buy %@ and sell %@ over the next 12 hours.", AppWords.energy(buy), AppWords.energy(sell))
        }
        return NodeWords.format("Expects to buy %@ over the next 12 hours.", AppWords.energy(buy))
    }

    /** When the car charges in the hours ahead, and how much in all. */
    public fun car(windows: List<Loadpoint.Window>, nowMs: Double, zone: ZoneId): String {
        val ahead = windows.filter { it.toMs > nowMs && it.fromMs < nowMs + PlanModel.AHEAD_MS }.sortedBy { it.fromMs }
        val first = ahead.firstOrNull() ?: return NodeWords.text("No charging planned in the next 12 hours.")
        val last = ahead.last()
        val wh = ahead.fold(0.0) { sum, w -> sum + (w.energyWh ?: ((w.peakW ?: 0.0) * (w.toMs - w.fromMs) / 3_600_000)) }
        return NodeWords.format("Charges %@–%@, %@ in all.", AppWords.clock(max(nowMs, first.fromMs), zone), AppWords.clock(last.toMs, zone), AppWords.energy(wh))
    }

    public fun solar(slots: List<PlanModel.Forecast>): String {
        if (slots.isEmpty()) return NodeWords.text("No forecast for the hours ahead yet.")
        val wh = slots.fold(0.0) { sum, s -> sum + s.pvW * s.durationMs / 3_600_000 }
        if (wh < 50) return NodeWords.text("No sun expected in the next 12 hours.")
        return NodeWords.format("Expects the sun to make %@ in the next 12 hours.", AppWords.energy(wh))
    }

    public fun home(slots: List<PlanModel.Forecast>): String {
        if (slots.isEmpty()) return NodeWords.text("No forecast for the hours ahead yet.")
        val wh = slots.fold(0.0) { sum, s -> sum + s.loadW * s.durationMs / 3_600_000 }
        return NodeWords.format("Expects the home to use %@ in the next 12 hours.", AppWords.energy(wh))
    }
}
