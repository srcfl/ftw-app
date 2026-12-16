package energy.ftw.kit.state

import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.PlanSlot
import energy.ftw.shared.Freshness
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.Prices

/** One stretch of the planner's own levels: where a slot ends, the level it leaves. */
public data class PlanLevel(val startMs: Double, val endMs: Double, val pct: Double)

/**
 * The plan as the app holds it right now: the box's battery plan, each
 * car's charging windows with the level it charges toward and the
 * deadline the box plans for, and the prices under them. Prices come from
 * the price model, or else from the plan's own slots. [levels] stands in
 * for a box that sends no level on its plan: the planner's own document's
 * levels, by the slot they end.
 */
public fun PlanEntry.Companion.live(
    plan: Plan?,
    points: List<Loadpoint>,
    windows: Map<String, List<Loadpoint.Window>>,
    prices: Prices?,
    timeZone: String? = null,
    daylight: PlanEntry.Daylight? = null,
    levels: List<PlanLevel> = emptyList(),
    newHome: Boolean = false,
): PlanEntry {
    // A box that has never planned says its plan is stale and sends none. In
    // a home some hours old that is the first plan on its way, not a fault;
    // in an older one, and whenever there is a plan and it is too old, it
    // stays what the box says it is.
    val first = newHome && plan != null && plan.stale && plan.slots.isEmpty()
    fun level(s: PlanSlot): Double? {
        val pm = s.socPermille
        if (pm != null && pm.isFinite() && pm >= 0 && pm <= 1000) return pm / 10
        val end = s.startMs + s.durationMs
        return levels.firstOrNull { it.startMs < end && end <= it.endMs + 1 }?.pct
    }
    val battery = plan?.takeUnless { first }?.slots?.map { PlanEntry.Slot(startMs = it.startMs, durationMs = it.durationMs, batteryW = it.batteryW, reason = it.reason, levelPct = level(it), gridW = it.gridW) }
    val charges = ArrayList<PlanEntry.Charge>()
    for (lp in points) {
        for (w in windows[lp.id] ?: lp.planWindows) {
            charges.add(PlanEntry.Charge(loadpointID = lp.id, fromMs = w.fromMs, toMs = w.toMs, energyWh = w.energyWh, targetPct = lp.targetSocPct ?: lp.schedule?.socPct, goalMs = lp.targetTimeMs))
        }
    }
    var slots: List<PriceSlot> = prices?.slots ?: emptyList()
    if (slots.isEmpty() && plan != null) {
        slots = plan.slots.mapNotNull { s -> s.priceMinor?.let { PriceSlot(startMs = s.startMs, durationMs = s.durationMs, spotMinor = it, totalMinor = it) } }
    }
    return PlanEntry(battery = battery, charges = charges, prices = slots, currency = prices?.currency ?: "SEK", boxStale = !first && plan?.stale ?: false, timeZone = timeZone, daylight = daylight)
}

/**
 * The plan as Now and the plan dial draw it, from the plan, the chargers
 * and the prices. On iPhone it also leaves the plan for the plan widget
 * whenever it changes; that record, the plan the widget kept from an
 * earlier launch (`kept`, from Swift's `CacheReader`) and the trimmed
 * entry it writes (`PlanEntry.trimmed`, `key`, `site.sharePlan`) come with
 * the widgets (A9). Until then a launch without the sealed home file opens
 * on the card's shape, as the iPhone does with no widget record.
 */
public class PlanShare(
    private val site: SiteModel,
    private val plan: PlanModel,
    private val loadpoints: LoadpointsModel,
    private val prices: PriceModel,
) {
    init {
        site.observe { check() }
        plan.received = { check() }
    }

    /**
     * The plan as Now and the plan dial draw it, with the sun the box
     * forecasts once the app has read the forecast.
     */
    public val entry: PlanEntry
        get() = PlanEntry.live(
            plan = plan.plan,
            points = loadpoints.points,
            windows = loadpoints.windows,
            prices = prices.prices,
            timeZone = loadpoints.zone.id,
            daylight = daylight,
            levels = plan.forecast.mapNotNull { f -> f.levelPct?.let { PlanLevel(f.startMs, f.startMs + f.durationMs, it) } },
            newHome = site.isNew,
        )

    /**
     * The box's solar forecast as the dial's sky, from the box's latest
     * word or the one this phone kept. A forecast that has run out leaves
     * no sun inside the turn, so an old one draws no sky rather than a
     * false one.
     */
    internal val daylight: PlanEntry.Daylight?
        get() {
            if (plan.forecastStamp == null) return null
            return PlanEntry.Daylight.of(plan.forecast.map { PlanEntry.Daylight.Forecast(it.startMs, it.durationMs, it.pvW) })
        }

    /**
     * The plan at [nowMs] as Now and the plan view show it: the box's own
     * once it has answered; else the plan kept from an earlier launch,
     * dated; else the card's shape until the box answers. "No plan" is
     * said only after the box has answered without one. [whole] looks over
     * the whole plan, for the plan view's lanes, rather than Now's hours.
     */
    public fun moment(nowMs: Double, whole: Boolean = false): PlanGlance.Moment = shown(nowMs, whole).moment

    /** The moment, and the plan it was read from. */
    public data class Shown(val entry: PlanEntry, val moment: PlanGlance.Moment)

    /**
     * The moment, and the plan it was read from, for a drawing that needs
     * every quarter and not only the events.
     */
    public fun shown(nowMs: Double, whole: Boolean = false): Shown {
        val entry = this.entry
        // A box this phone cannot reach may have planned again since: what
        // is on screen is the last plan known, dated and grey.
        val away = site.freshness(noCarrier = false).tone == Freshness.Tone.LOST
        val s = plan.stamped
        if (s != null) {
            // Dated by when the plan came, as Plan, the widget and the watch
            // date it: a plan sent again keeps its first stamp.
            val came = if (s.fromCache) s.asOfMs else (plan.receivedAtMs ?: s.asOfMs)
            val moment = if (s.fromCache || away) {
                PlanGlance.kept(entry, readAtMs = came, nowMs = nowMs, unreachable = away, whole = whole)
            } else {
                PlanGlance.live(entry, nowMs = nowMs, whole = whole)
            }
            return Shown(entry, moment)
        }
        return Shown(entry, PlanGlance.waiting(entry, nowMs = nowMs, note = plan.problem, whole = whole))
    }

    /** The plan before a change, as drawn, when its successor came, and whether that was moments ago. */
    public data class Before(val entry: PlanEntry, val atMs: Double, val fresh: Boolean)

    /**
     * The plan as it stood before the person's own change, drawn as the
     * plan is, and when the change's plan came. `fresh` while that was
     * moments ago, so a view drawing it now draws its arrival. Null once
     * the box replans of its own accord.
     */
    public val before: Before?
        get() {
            val move = plan.move ?: return null
            val entry = PlanEntry.live(plan = move.before, points = loadpoints.points, windows = loadpoints.windows, prices = prices.prices, timeZone = loadpoints.zone.id, daylight = daylight)
            return Before(entry, move.atMs, site.scheduler.nowMs - move.atMs < ARRIVAL_MS)
        }

    /**
     * "New plan 16:53: stores 22:45 instead of 03:45.", after a change of
     * the person's own, until the next plan.
     */
    public val moved: String?
        get() {
            val before = before ?: return null
            return PlanGlance.moved(before.entry, entry, atMs = before.atMs)
        }

    internal fun check() {
        // A pushed plan moves the battery and each car's windows in one go.
        plan.sync()
        loadpoints.takePlan()
    }

    public companion object {
        /** How long a new plan counts as arriving. */
        internal const val ARRIVAL_MS: Double = 1_500.0
    }
}
