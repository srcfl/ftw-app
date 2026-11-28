package energy.ftw.kit.state

import energy.ftw.kit.protocol.SessionState
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.CoroutineScope

/**
 * The five places energy goes on Now, each a door to its own view: the
 * sun, the house battery, the home's own use, the grid and the car.
 */
public enum class EnergyNode(
    /** The name the phone keeps it under. */
    public val raw: String,
) {
    SOLAR("solar"),
    BATTERY("battery"),
    HOME("home"),
    GRID("grid"),
    CAR("car"),
    ;

    public val id: String get() = raw

    /**
     * The lane 0 field that carries it, by the site convention: positive
     * into the site. Solar is never positive; the battery is positive while
     * it charges; the grid while the home imports.
     */
    public val fid: Int
        get() = when (this) {
            SOLAR -> Contract.FID.PV_W
            BATTERY -> Contract.FID.BATTERY_W
            HOME -> Contract.FID.LOAD_W
            GRID -> Contract.FID.GRID_W
            CAR -> Contract.FID.EV_W
        }

    /**
     * How a reading reads on screen: solar as what it makes, everything
     * else as the box signs it. The sign becomes a word, never a minus.
     */
    public fun shown(watts: Double): Double = if (this == SOLAR) -watts else watts

    /** The registry's name for the series, which history uses too. */
    public val series: String
        get() = when (this) {
            SOLAR -> "pv_w"
            BATTERY -> "battery_w"
            HOME -> "load_w"
            GRID -> "grid_w"
            CAR -> "ev_w"
        }

    /** Its name, in the phone's language. */
    public val title: String
        get() = when (this) {
            SOLAR -> NodeWords.text("Solar")
            BATTERY -> NodeWords.text("Battery")
            HOME -> NodeWords.text("Usage")
            GRID -> NodeWords.text("Grid")
            CAR -> NodeWords.text("Car")
        }

    /** Its name as the small capitals over a figure. */
    public val caps: String
        get() = when (this) {
            SOLAR -> NodeWords.text("SOLAR")
            BATTERY -> NodeWords.text("BATTERY")
            HOME -> NodeWords.text("USAGE")
            GRID -> NodeWords.text("GRID")
            CAR -> NodeWords.text("CAR")
        }

    /**
     * The least its chart's scale reaches, in watts, so a quiet node's noise
     * stays small. A known rating (the inverter, the panels' peak, the
     * charger's maximum, the main fuse) takes the place of the default.
     */
    public fun scaleFloorW(rating: Double? = null): Double {
        if (rating != null && rating.isFinite() && rating > 0) return rating
        return when (this) {
            HOME -> 2_000.0
            GRID -> 3_000.0
            BATTERY -> 3_000.0
            SOLAR -> 3_000.0
            CAR -> 3_700.0
        }
    }

    /** Which way is up on its curve, for the two whose curve crosses zero. */
    public val directions: Directions?
        get() = when (this) {
            BATTERY -> Directions(NodeWords.text("charging"), NodeWords.text("discharging"))
            GRID -> Directions(NodeWords.text("buying"), NodeWords.text("selling"))
            else -> null
        }

    /** The words for above and below zero. */
    public data class Directions(val up: String, val down: String)
}

/**
 * Whether one node's reading is live, said the way the band says it for
 * the whole home: how frames reach the phone ([carrier]) and whether the
 * device behind this one reading answers ([srcState]). Two facts, never
 * one. A node looks live only while both are.
 */
public data class NodeFreshness(
    val carrier: CarrierKind,
    val srcState: SourceState,
    /** How old the reading is, in ms. Null when the box cannot place it, which happens after a restart. */
    val ageMs: Double?,
    /** The device behind the reading, as the box names it. */
    val sourceName: String?,
) {
    public val live: Boolean
        get() = carrier.connected && srcState == SourceState.LIVE

    public companion object {
        /**
         * From the session as it stands: the field's source in the box's
         * dictionary, that source's state, and how long the stream has been
         * quiet. A field the box computes itself has no source of its own
         * and takes [fallback], the worst of the sources on screen.
         */
        public fun of(
            fid: Int,
            session: SessionState,
            carrier: CarrierKind,
            streamQuietMs: Double,
            shelfMs: Double?,
            fallback: SourceState,
        ): NodeFreshness {
            if (session.fields[fid] == null) {
                return NodeFreshness(carrier, SourceState.NEVER, null, null)
            }
            val srcId = session.dict[fid]?.srcId
            val source = srcId?.let { session.sources[it] }
            var state = if (srcId == null) fallback else source?.state ?: SourceState.NEVER
            var age: Double? = source?.let { s ->
                val a = session.uptimeMs - s.lastOkMs
                if (a < 0) null else a
            }
            // Off the disk, every state is as it was written; the shelf is
            // part of the age.
            if (shelfMs != null) {
                if (state == SourceState.LIVE) state = SourceState.STALE
                age = age?.let { it + shelfMs } ?: shelfMs
            } else if (streamQuietMs > 0) {
                // A stream gone quiet is not live however healthy it looked.
                if (state == SourceState.LIVE) state = SourceState.LAGGING
                age = age?.let { it + streamQuietMs }
            }
            return NodeFreshness(carrier, state, age, source?.name)
        }
    }
}

/** One node's freshness, from the stream as it stands. */
public fun SiteModel.freshness(node: EnergyNode): NodeFreshness = freshness(fid = node.fid)

public fun SiteModel.freshness(fid: Int): NodeFreshness {
    val carrier = carrier
    val cachedAt = cachedAtMs
    val f = NodeFreshness.of(
        fid = fid,
        session = asCached(session),
        carrier = carrier,
        streamQuietMs = sinceLastFrameMs,
        shelfMs = if (carrier == CarrierKind.CACHE && cachedAt != null) maxOf(0.0, nowMs - cachedAt) else null,
        fallback = if (lastFrameAtMs == null) SourceState.STALE else srcState,
    )
    // Through FTW Cloud a reading is no fresher than the cloud's own
    // grade for its field: anchored, and inside the age rules.
    if (carrier != CarrierKind.CLOUD) return f
    val cap = cloudGrade(fid) ?: return f
    if (cap <= f.srcState) return f
    return NodeFreshness(f.carrier, cap, f.ageMs, f.sourceName)
}

/**
 * Everything the nodes' views read, built once per home beside the other
 * models, so a second visit is instant and the live curve has been
 * recording since the home opened. Each model's work runs in [scope], the
 * owner's.
 *
 * Left out, each with the step that brings it: Swift's `cache`, the
 * widgets' records [planShare] opens on: A9.
 */
public class NodeModels(site: SiteModel, loadpoints: LoadpointsModel, prices: PriceModel, scope: CoroutineScope) {
    public val live: LiveTrace = LiveTrace(site)
    public val history: HistoryModel = HistoryModel(site, scope)
    public val carEnergy: CarEnergyModel = CarEnergyModel(site, scope)

    /** History's Week and Month. */
    public val periods: PeriodEnergyModel = PeriodEnergyModel(site, scope)
    public val plan: PlanModel = PlanModel(site, scope)
    public val mode: ModeModel = ModeModel(site, scope)
    public val sources: SourcesModel = SourcesModel(site, scope)

    /** The plan as Now draws it, and as the plan widget will read it. */
    public val planShare: PlanShare = PlanShare(site, plan, loadpoints, prices)

    init {
        // A change the box applied is followed by its new plan.
        mode.applied = { plan.follow() }
        mode.willSend = { plan.expectChange() }
    }
}
