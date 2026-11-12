package energy.ftw.kit.protocol

import energy.ftw.kit.format.Loadpoint
import energy.ftw.wire.protocol.Cbor

// The plan as the box sends it: `plan.get` and its `plan`. Shapes from
// ftw-webapp docs/protocol.md and the box's go/protocol/messages.go. History
// is in :wire (`History.kt`).
//
// Every decoder ignores keys it does not know and defaults what an older box
// leaves out.

/** One slot of the plan. */
public data class PlanSlot(
    /** Wall clock: these are future times a person reads. */
    val startMs: Double,
    val durationMs: Double,
    /** Signed watts at the battery, site convention: positive charges. */
    val batteryW: Double,
    /** Expected import at the meter; negative means expected export. */
    val gridW: Double,
    /** Import price in minor units per kWh, null when unknown. */
    val priceMinor: Double?,
    /** A stable code, never prose. The app owns every word. */
    val reason: String,
    /**
     * The battery's planned level at the end of the slot, in thousandths.
     * Null from a box that does not send it.
     */
    val socPermille: Double? = null,
) {
    /** A slot is known by its start, as Swift's `Identifiable` has it. */
    val id: Double get() = startMs

    val endMs: Double get() = startMs + durationMs
}

/**
 * What the box means to do, slot by slot. Intent, not prophecy: the box
 * replans as the day turns out.
 */
public data class Plan(
    val rev: ULong,
    val uptimeMs: Double,
    val slots: List<PlanSlot>,
    /**
     * The planner could not run, or its plan is old, and the box fell back.
     * "Nothing scheduled" and "we do not know what is scheduled" are
     * different sentences.
     */
    val stale: Boolean,
    val ceilingW: Double?,
    /**
     * Each charger's share of the plan. Null from a box that sends none,
     * which also pushes no plan when it replans.
     */
    val chargers: List<PlanCharger>? = null,
) {
    /** The plan as it goes on the wire, for the simulated box. */
    val wire: Cbor
        get() = Cbor.map(
            buildList {
                add("rev" to Cbor.Unsigned(rev))
                add("uptimeMs" to Cbor.ms(uptimeMs))
                add("slots" to Cbor.Array(slots.map { it.cbor }))
                add("stale" to Cbor.Bool(stale))
                add("ceilingW" to (ceilingW?.let { Cbor.ms(it) } ?: Cbor.Null))
                if (chargers != null) add("chargers" to Cbor.Array(chargers.map { it.cbor }))
            },
        )

    public companion object {
        /** `plan` from the wire. A slot without a start is dropped. */
        public fun from(c: Cbor): Plan = Plan(
            rev = maxOf(0L, c["rev"]?.int64 ?: 0L).toULong(),
            uptimeMs = c["uptimeMs"]?.double ?: 0.0,
            slots = (c["slots"]?.array ?: emptyList()).mapNotNull { s ->
                val start = s["startMs"]?.double ?: return@mapNotNull null
                PlanSlot(
                    startMs = start,
                    durationMs = s["durationMs"]?.double ?: 900_000.0,
                    batteryW = s["batteryW"]?.double ?: 0.0,
                    gridW = s["gridW"]?.double ?: 0.0,
                    priceMinor = s["priceMinor"]?.double,
                    reason = s["reason"]?.string ?: "idle",
                    socPermille = s["socPermille"]?.double,
                )
            },
            stale = c["stale"]?.bool ?: false,
            ceilingW = c["ceilingW"]?.double,
            chargers = c["chargers"]?.array?.mapNotNull { PlanCharger.from(it) },
        )
    }
}

private val PlanSlot.cbor: Cbor
    get() = Cbor.map(
        buildList {
            add("startMs" to Cbor.ms(startMs))
            add("durationMs" to Cbor.ms(durationMs))
            add("batteryW" to Cbor.ms(batteryW))
            add("gridW" to Cbor.ms(gridW))
            add("reason" to Cbor.Text(reason))
            add("priceMinor" to (priceMinor?.let { Cbor.ms(it) } ?: Cbor.Null))
            if (socPermille != null) add("socPermille" to Cbor.ms(socPermille))
        },
    )

/**
 * One charger's share of the plan, as `GET /api/loadpoints` gives it, so
 * a plan the box pushes redraws the charger without a read. Keyed by the
 * charger: a car visits chargers.
 */
public data class PlanCharger(
    /** The charger's loadpoint id. */
    val id: String,
    /** The session's car, null while the box does not know which, and from a box that keeps no cars. */
    val carId: String? = null,
    val pluggedIn: Boolean,
    /**
     * A newer plan is being made: the windows are the plan the box goes on
     * acting on until the new one lands. Outdated comes with it, and alone
     * when the plan is not one the box acts on; then there are no windows.
     */
    val pending: Boolean = false,
    val outdated: Boolean = false,
    /** Grid-funded charging waits for prices that reach the deadline. */
    val gridDeferred: Boolean = false,
    /**
     * Moves when the charger's goal, ready time, schedule or solar-only
     * choice changes, wherever that was done. Null from a box without it.
     */
    val goalRev: UInt? = null,
    val windows: List<Loadpoint.Window>,
    val totalWh: Double,
    /**
     * How far short of the goal the plan leaves the car, in battery
     * watt-hours. Null when the plan has no goal for it.
     */
    val shortfallWh: Double? = null,
) {
    internal val cbor: Cbor
        get() = Cbor.map(
            buildList {
                add("id" to Cbor.Text(id))
                add("pluggedIn" to Cbor.Bool(pluggedIn))
                add("pending" to Cbor.Bool(pending))
                add("outdated" to Cbor.Bool(outdated))
                add("gridDeferred" to Cbor.Bool(gridDeferred))
                add(
                    "windows" to Cbor.Array(
                        windows.map { Cbor.map("startMs" to Cbor.ms(it.fromMs), "endMs" to Cbor.ms(it.toMs), "wh" to Cbor.ms(it.energyWh ?: 0.0)) },
                    ),
                )
                add("totalWh" to Cbor.ms(totalWh))
                if (carId != null) add("carId" to Cbor.Text(carId))
                if (goalRev != null) add("goalRev" to Cbor.Unsigned(goalRev.toULong()))
                if (shortfallWh != null) add("shortfallWh" to Cbor.ms(shortfallWh))
            },
        )

    public companion object {
        /** One charger from the wire, or null without an id. A window that ends before it starts, or holds negative energy, is dropped. */
        public fun from(c: Cbor): PlanCharger? {
            val id = c["id"]?.string ?: return null
            return PlanCharger(
                id = id,
                carId = c["carId"]?.string?.takeIf { it.isNotEmpty() },
                pluggedIn = c["pluggedIn"]?.bool ?: false,
                pending = c["pending"]?.bool ?: false,
                outdated = c["outdated"]?.bool ?: false,
                gridDeferred = c["gridDeferred"]?.bool ?: false,
                goalRev = c["goalRev"]?.int64?.takeIf { it in 0..UInt.MAX_VALUE.toLong() }?.toUInt(),
                windows = (c["windows"]?.array ?: emptyList()).mapNotNull { w ->
                    val s = w["startMs"]?.double ?: return@mapNotNull null
                    val e = w["endMs"]?.double ?: return@mapNotNull null
                    val wh = w["wh"]?.double ?: return@mapNotNull null
                    if (e > s && wh >= 0) Loadpoint.Window(fromMs = s, toMs = e, peakW = null, energyWh = wh) else null
                },
                totalWh = c["totalWh"]?.double ?: 0.0,
                shortfallWh = c["shortfallWh"]?.double?.let { maxOf(0.0, it) },
            )
        }
    }
}
