package energy.ftw.kit.protocol

import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.bool
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.optDouble
import energy.ftw.kit.support.optLong
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.present
import energy.ftw.kit.support.string
import energy.ftw.kit.support.uLong
import energy.ftw.wire.protocol.Cbor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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

    /** As JSONEncoder writes the Swift value, for the home's file: a nil optional left out. */
    internal val json: JsonElement
        get() = buildJsonObject {
            put("startMs", startMs)
            put("durationMs", durationMs)
            put("batteryW", batteryW)
            put("gridW", gridW)
            priceMinor?.let { put("priceMinor", it) }
            put("reason", reason)
            socPermille?.let { put("socPermille", it) }
        }

    internal companion object {
        /** The slot, or [JsonShape] for anything JSONDecoder would refuse. */
        fun decode(e: JsonElement): PlanSlot {
            val m = e as? JsonObject ?: throw JsonShape("a slot is not an object")
            return PlanSlot(
                startMs = m.need("startMs"),
                durationMs = m.need("durationMs"),
                batteryW = m.need("batteryW"),
                gridW = m.need("gridW"),
                priceMinor = m.optDouble("priceMinor"),
                reason = m.string("reason"),
                socPermille = m.optDouble("socPermille"),
            )
        }
    }
}

private fun JsonObject.need(key: String): Double = optDouble(key) ?: throw JsonShape("$key is missing")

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

    /** As JSONEncoder writes the Swift value, for the home's file: a nil optional left out. */
    internal val json: JsonElement
        get() = buildJsonObject {
            put("rev", rev.toLong())
            put("uptimeMs", uptimeMs)
            put("slots", JsonArray(slots.map { it.json }))
            put("stale", stale)
            ceilingW?.let { put("ceilingW", it) }
            chargers?.let { c -> put("chargers", JsonArray(c.map { it.json })) }
        }

    public companion object {
        /** The plan from the home's file, or [JsonShape] for anything JSONDecoder would refuse. */
        internal fun decode(e: JsonElement): Plan {
            val m = e as? JsonObject ?: throw JsonShape("the plan is not an object")
            return Plan(
                rev = m.uLong("rev"),
                uptimeMs = m.need("uptimeMs"),
                slots = (m.optArray("slots") ?: throw JsonShape("slots is missing")).map(PlanSlot::decode),
                stale = m.bool("stale"),
                ceilingW = m.optDouble("ceilingW"),
                chargers = m.optArray("chargers")?.map(PlanCharger::decode),
            )
        }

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

    /** As JSONEncoder writes the Swift value, for the home's file: a nil optional left out. */
    internal val json: JsonElement
        get() = buildJsonObject {
            put("id", id)
            carId?.let { put("carId", it) }
            put("pluggedIn", pluggedIn)
            put("pending", pending)
            put("outdated", outdated)
            put("gridDeferred", gridDeferred)
            goalRev?.let { put("goalRev", it.toLong()) }
            put("windows", JsonArray(windows.map { it.json }))
            put("totalWh", totalWh)
            shortfallWh?.let { put("shortfallWh", it) }
        }

    public companion object {
        /** A charger from the home's file, or [JsonShape] for anything JSONDecoder would refuse. */
        internal fun decode(e: JsonElement): PlanCharger {
            val m = e as? JsonObject ?: throw JsonShape("a charger's plan is not an object")
            val rev = m.present("goalRev")?.let { m.optLong("goalRev") ?: throw JsonShape("goalRev is not a whole number") }
            if (rev != null && rev !in 0..UInt.MAX_VALUE.toLong()) throw JsonShape("goalRev is past a UInt32")
            return PlanCharger(
                id = m.string("id"),
                carId = m.optString("carId"),
                pluggedIn = m.bool("pluggedIn"),
                pending = m.bool("pending"),
                outdated = m.bool("outdated"),
                gridDeferred = m.bool("gridDeferred"),
                goalRev = rev?.toUInt(),
                windows = (m.optArray("windows") ?: throw JsonShape("windows is missing")).map(Loadpoint.Window::decode),
                totalWh = m.need("totalWh"),
                shortfallWh = m.optDouble("shortfallWh"),
            )
        }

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
