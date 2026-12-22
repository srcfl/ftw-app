package energy.ftw.demo

import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.CarField
import energy.ftw.wire.protocol.CarSocSource
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.ChargerCarField
import energy.ftw.wire.protocol.Contract
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.math.max
import kotlin.math.min

/**
 * A car the demo box keeps, as a Core with `der.car` keeps it
 * (docs/cars.md in srcfl/ftw). The car on the garage charger takes its
 * level and goal from the house, which charges it; a car that is away
 * keeps the level it had when it left.
 */
public data class SimulatedCar(
    val id: String,
    val name: String,
    val make: String = "",
    val capacityWh: Double = 64_000.0,
    /** The most its own charger takes, and on how many phases. 0 until the owner says. */
    val maxW: Double = 0.0,
    val phases: Int = 0,
    val socFraction: Double? = null,
    /** vehicle, manual or assumed. */
    val socSource: String = "",
    /** When the car reported the level or someone set it. */
    val readAtMs: Double? = null,
    val energySinceWh: Double = 0.0,
    val chargeLimit: Double? = null,
    val goal: Car.Goal? = null,
    val surplusOnly: Boolean = false,
    val sources: List<String> = emptyList(),
)

/** The garage charger's plug-in, as a Core with cars keeps it. */
public data class SimulatedSession(
    val id: String,
    /** Empty while the box does not know which car this is. */
    val carID: String,
    /** One of the registry's `car_identified_by`. */
    val by: String,
    val choose: List<String>,
)

/**
 * The car situations the demo opens in for a box that keeps cars, so each
 * screen of the car view can be shown without a box: `cars = "two"` in
 * [DemoOptions].
 */
public enum class DemoCars(
    /** The launch argument's value. */
    public val raw: String,
) {
    /** A box from before cars: the charger is the car. */
    OLD("old"),

    /** One car, on the charger. The demo's default. */
    ONE("one"),

    /**
     * One car, away: its last level from the car an hour ago, as on
     * Fredrik's box with the cable out.
     */
    AWAY("away"),

    /** Two cars: one on the charger, which said so itself, one away. */
    TWO("two"),

    /** Two cars, and the charger asks which one is plugged in. */
    ASKING("asking"),

    /**
     * One car no source reads, on the charger: only a person can say how
     * full it is.
     */
    SILENT("silent"),
    ;

    public fun apply(box: SimulatedBox, nowMs: Double) {
        val tesla = SimulatedCar(
            id = MODEL_Y, name = "Model Y", make = "Tesla", capacityWh = 76_000.0, maxW = 11_040.0, phases = 3, chargeLimit = 0.8,
            goal = Car.Goal(targetPermille = 800, readyByMin = 7 * 60, days = Car.Goal.EVERY_DAY, finishAtLimit = false), sources = listOf("tesla-ha"),
        )
        val zoe = SimulatedCar(
            id = ZOE, name = "Zoe", make = "Renault", capacityWh = 52_000.0, maxW = 22_080.0, phases = 3,
            socFraction = 0.45, socSource = "manual", readAtMs = nowMs - 3 * 3_600_000,
        )
        when (this) {
            OLD -> box.cars = null
            ONE -> box.keepCars(listOf(tesla), on = MODEL_Y, by = "only")
            AWAY -> {
                val away = tesla.copy(socFraction = 0.72, socSource = "vehicle", readAtMs = nowMs - 67 * 60_000)
                box.house.unplug()
                box.keepCars(listOf(away), on = null, by = "")
            }
            TWO -> box.keepCars(listOf(tesla, zoe), on = MODEL_Y, by = "car")
            ASKING -> box.keepCars(listOf(tesla, zoe), on = null, by = "asking")
            SILENT -> {
                val silent = tesla.copy(id = ZOE, name = "Zoe", make = "Renault", capacityWh = 52_000.0, chargeLimit = null, sources = emptyList())
                box.keepCars(listOf(silent), on = ZOE, by = "only")
            }
        }
    }

    public companion object {
        public const val MODEL_Y: String = "6f1d2a3b4c5d6e7f8091a2b3c4d5e6f7"
        public const val ZOE: String = "0a1b2c3d4e5f60718293a4b5c6d7e8f9"

        /** The situation named [raw], or null. */
        public fun of(raw: String): DemoCars? = entries.firstOrNull { it.raw == raw }
    }
}

/**
 * Keep cars as a Core with `der.car` does, with [on] plugged into the
 * garage when the house's car is plugged in.
 */
public fun SimulatedBox.keepCars(list: List<SimulatedCar>, on: String?, by: String) {
    cars = list
    garage = if (house.carPluggedIn) {
        SimulatedSession(id = newSessionID(), carID = on ?: "", by = by, choose = if (by == "asking") list.take(4).map { it.id } else emptyList())
    } else {
        null
    }
    list.firstOrNull { it.id == on }?.let { house.carCapacityWh = it.capacityWh }
}

/**
 * FTW Cloud's session information as hello carries it: the box's key,
 * its boot, and each car under an opaque id. The key is a fixed point,
 * which the demo never signs with.
 */
internal fun SimulatedBox.cloudSession(): Cbor {
    val pk = cloudKey ?: (byteArrayOf(0x04) + ByteArray(64) { 0x2a })
    val table = (cars ?: emptyList()).map { SimulatedBox.opaque(it.id) to Cbor.Text(it.id) }
    // A demo FTW Cloud holds a copy, so the box names its meter.
    val sources: List<Pair<String, Cbor>> = if (cloudKey == null) emptyList() else listOf("o-sdm630" to Cbor.Text("sdm630"))
    return Cbor.map(
        "pk" to Cbor.Bytes(pk), "boot" to Cbor.Bytes(ByteArray(16) { 0x0b }), "sources" to Cbor.map(sources),
        "loadpoints" to Cbor.map("o-garage" to Cbor.Text("garage")), "cars" to Cbor.map(table),
    )
}

/** The demo's stand-in for HMAC(grantKey, "car\0" ‖ id). */
public fun SimulatedBox.Companion.opaque(id: String): String = "o-" + id.take(8)

internal fun SimulatedBox.newSessionID(): String {
    sessions += 1
    return "s$sessions"
}

/** The car on the garage charger, when the box knows which. */
internal val SimulatedBox.pluggedCarID: String?
    get() {
        if (!house.carPluggedIn) return null
        val id = garage?.carID
        return if (id.isNullOrEmpty()) null else id
    }

/** A car as the box holds it now: the plugged-in car from the house. */
internal fun SimulatedBox.car(c: SimulatedCar): Car {
    var out = Car(
        id = c.id, name = c.name, make = c.make, capacityWh = c.capacityWh, maxW = c.maxW, phases = c.phases,
        chargeLimitPermille = c.chargeLimit?.let { (it * 1000).rounded().toInt() },
        goal = c.goal, surplusOnly = c.surplusOnly, sources = c.sources,
    )
    val now = scheduler.nowMs
    val f = c.socFraction
    if (c.id == pluggedCarID) {
        val h = house
        out = out.copy(socPermille = (h.carSocFraction * 1000).rounded().toInt())
        out = when (h.carSocSource) {
            "vehicle" -> out.copy(
                socSource = CarSocSource.VEHICLE.raw,
                socAgeS = h.carReportedAtMs?.let { max(0.0, (now - it) / 1000).rounded() },
            )
            "assumed" -> out.copy(socSource = CarSocSource.ASSUMED.raw, socEstimate = true)
            else -> {
                val energy = max(0.0, h.sessionWh - levelMarkWh).rounded()
                out.copy(
                    socSource = CarSocSource.MANUAL.raw,
                    socAgeS = levelSetAtMs?.let { max(0.0, (now - it) / 1000).rounded() },
                    energySinceWh = energy,
                    socEstimate = energy > 1_000,
                )
            }
        }
        out = out.copy(
            goal = h.schedule?.let { s ->
                Car.Goal(
                    targetPermille = (s.socFraction * 1000).rounded().toInt(), readyByMin = s.clockMin,
                    days = if (s.recurring) (if (s.days and 0x7F == 0) Car.Goal.EVERY_DAY else s.days) else 0,
                    finishAtLimit = c.goal?.finishAtLimit ?: false,
                )
            },
            surplusOnly = h.surplusOnly,
            capacityWh = h.carCapacityWh,
        )
    } else if (f != null) {
        out = out.copy(
            socPermille = (f * 1000).rounded().toInt(),
            socSource = c.socSource,
            socAgeS = c.readAtMs?.let { max(0.0, (now - it) / 1000).rounded() },
            energySinceWh = c.energySinceWh,
            socEstimate = c.socSource == "assumed" || c.energySinceWh > 1_000,
        )
    }
    return out
}

internal fun SimulatedBox.carsJSON(): JsonElement = obj(
    "cars" to arr((cars ?: emptyList()).map { SimulatedBox.json(car(it)) }),
    "removed" to arr(removed.map { obj("id" to str(it)) }),
)

/** A car in the box's HTTP spelling. */
internal fun SimulatedBox.Companion.json(c: Car): JsonElement {
    var w: JsonElement = obj(
        CarField.ID.http to str(c.id), CarField.NAME.http to str(c.name), CarField.CAPACITY_WH.http to num(c.capacityWh),
        CarField.ENERGY_SINCE_WH.http to num(c.energySinceWh), CarField.SOC_ESTIMATE.http to flag(c.socEstimate), CarField.SURPLUS_ONLY.http to flag(c.surplusOnly),
    )
    if (c.make.isNotEmpty()) w = w.setting(CarField.MAKE.http, str(c.make))
    if (c.maxW > 0) w = w.setting(CarField.MAX_W.http, num(c.maxW))
    if (c.phases > 0) w = w.setting(CarField.PHASES.http, num(c.phases))
    c.socPermille?.let { w = w.setting(CarField.SOC_PERMILLE.http, num(it)) }
    if (c.socSource.isNotEmpty()) w = w.setting(CarField.SOC_SOURCE.http, str(c.socSource))
    c.socAgeS?.let { w = w.setting(CarField.SOC_AGE_S.http, num(it)) }
    c.chargeLimitPermille?.let { w = w.setting(CarField.CHARGE_LIMIT_PERMILLE.http, num(it)) }
    c.goal?.let { g ->
        w = w.setting(
            CarField.GOAL.http,
            obj(
                CarField.GOAL_TARGET_PERMILLE.http to num(g.targetPermille), CarField.GOAL_READY_BY_MIN.http to num(g.readyByMin),
                CarField.GOAL_DAYS.http to num(g.days), CarField.GOAL_FINISH_AT_LIMIT.http to flag(g.finishAtLimit),
            ),
        )
    }
    if (c.sources.isNotEmpty()) w = w.setting(CarField.SOURCES.http, arr(c.sources.map { str(it) }))
    return w
}

/** A car in brief, as a `cmd.result` carries it. */
internal fun SimulatedBox.Companion.cbor(c: Car): Cbor {
    val pairs = mutableListOf(
        CarField.ID.wire to Cbor.Text(c.id), CarField.ENERGY_SINCE_WH.wire to Cbor.number(c.energySinceWh),
        CarField.SOC_ESTIMATE.wire to Cbor.Bool(c.socEstimate), CarField.SURPLUS_ONLY.wire to Cbor.Bool(c.surplusOnly),
    )
    c.socPermille?.let { pairs += CarField.SOC_PERMILLE.wire to Cbor.int(it) }
    if (c.socSource.isNotEmpty()) pairs += CarField.SOC_SOURCE.wire to Cbor.Text(c.socSource)
    c.socAgeS?.let { pairs += CarField.SOC_AGE_S.wire to Cbor.number(it) }
    c.chargeLimitPermille?.let { pairs += CarField.CHARGE_LIMIT_PERMILLE.wire to Cbor.int(it) }
    c.goal?.let { g ->
        pairs += CarField.GOAL.wire to Cbor.map(
            "targetPermille" to Cbor.int(g.targetPermille), "readyByMin" to Cbor.int(g.readyByMin),
            "days" to Cbor.int(g.days), "finishAtLimit" to Cbor.Bool(g.finishAtLimit),
        )
    }
    return Cbor.map(pairs)
}

/**
 * The garage's car fields on `GET /api/loadpoints`, and the level the
 * one-release overlap shows there: a visitor's or an unnamed car's is
 * unknown, with no number.
 */
internal fun SimulatedBox.chargerCarJSON(lp: JsonElement): JsonElement {
    if (cars == null || !house.carPluggedIn) return lp
    val g = garage ?: return lp
    var out = lp.setting(ChargerCarField.SESSION.http, str(g.id))
    if (g.carID.isNotEmpty()) out = out.setting(ChargerCarField.CAR_ID.http, str(g.carID))
    if (g.by.isNotEmpty()) out = out.setting(ChargerCarField.CAR_IDENTIFIED_BY.http, str(g.by))
    if (g.choose.isNotEmpty()) out = out.setting(ChargerCarField.CHOOSE.http, arr(g.choose.map { str(it) }))
    if (g.carID.isEmpty()) {
        out = out.setting("soc_source", str("unknown")).setting("current_soc", JsonNull)
        out = out.setting("vehicle_soc", JsonNull).setting("vehicle_driver", str(""))
    }
    return out
}

/** The charger brief a `session.car.set` result carries. */
internal fun SimulatedBox.chargerCBOR(): Cbor {
    val g = garage
    val pairs = mutableListOf<Pair<String, Cbor>>(ChargerCarField.SESSION.raw to Cbor.Text(g?.id ?: ""))
    val id = g?.carID
    if (!id.isNullOrEmpty()) pairs += ChargerCarField.CAR_ID.raw to Cbor.Text(id)
    val by = g?.by
    if (!by.isNullOrEmpty()) pairs += ChargerCarField.CAR_IDENTIFIED_BY.raw to Cbor.Text(by)
    return Cbor.map(pairs)
}

/**
 * The cable moved on a box that keeps cars: the car that left keeps
 * its level; a new plug-in is named by the only car, or asked about.
 */
internal fun SimulatedBox.carCable(pluggedIn: Boolean) {
    val list = (cars ?: return).toMutableList()
    if (!pluggedIn) {
        val id = garage?.carID
        val i = if (id == null) -1 else list.indexOfFirst { it.id == id }
        if (i >= 0) {
            val held = car(list[i])
            list[i] = list[i].copy(
                socFraction = held.socPermille?.let { it.toDouble() / 1000 },
                socSource = held.socSource,
                readAtMs = held.socAgeS?.let { scheduler.nowMs - it * 1000 } ?: scheduler.nowMs,
                energySinceWh = held.energySinceWh,
                goal = held.goal,
            )
        }
        cars = list
        garage = null
        return
    }
    val only = if (list.size == 1) list[0].id else ""
    garage = SimulatedSession(
        id = newSessionID(), carID = only, by = if (list.size == 1) "only" else (if (list.isEmpty()) "none" else "asking"),
        choose = if (list.size > 1) list.take(4).map { it.id } else emptyList(),
    )
    list.firstOrNull { it.id == only }?.let { house.carCapacityWh = it.capacityWh }
    levelMarkWh = 0.0
    levelSetAtMs = null
}

/** The car ops, as Core answers them on a box that keeps cars. */
internal fun SimulatedBox.actCar(cmdId: String, op: String, args: Cbor) {
    val list = cars?.toMutableList() ?: run {
        result(cmdId, "rejected", error = "E_UNKNOWN_OP" to listOf("op" to Cbor.Text(op)))
        return
    }
    val id = args["id"]?.string ?: ""
    fun refuse(code: String, reason: String) {
        result(cmdId, "rejected", error = code to listOf("op" to Cbor.Text(op), "reason" to Cbor.Text(reason)))
    }
    fun scheduleOf(goal: Car.Goal): SimulatedHouse.Schedule = SimulatedHouse.Schedule(
        goal.targetPermille.toDouble() / 1000, goal.readyByMin, goal.days != 0, if (goal.days == Car.Goal.EVERY_DAY) 0 else goal.days,
        house.schedule?.surplusUnlock ?: 0.0,
    )
    when (op) {
        Contract.OP_SESSION_CAR_SET -> {
            if (id != "garage") return refuse("E_NOT_FOUND", "charger")
            val g = garage
            if (!house.carPluggedIn || g == null || args["session"]?.string != g.id) return refuse("E_PRECONDITION", "session")
            val want = args["car_id"]?.string ?: ""
            if (!(want.isEmpty() || list.any { it.id == want })) return refuse("E_NOT_FOUND", "car")
            garage = g.copy(carID = want, by = if (want.isEmpty()) "none" else "tap", choose = emptyList())
            list.firstOrNull { it.id == want }?.let { car ->
                house.carCapacityWh = car.capacityWh
                car.goal?.let { house.schedule = scheduleOf(it) }
            }
            result(cmdId, "applied", extra = listOf("charger" to chargerCBOR()))
            replan()
        }
        Contract.OP_CAR_SOC_SET -> {
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) return refuse("E_NOT_FOUND", "car")
            val soc = max(0.0, min(1.0, args["soc"]?.double ?: 0.0))
            if (id == pluggedCarID) {
                house.carSocFraction = soc
                house.carSocSource = "inferred"
                house.carReportedAtMs = house.carReportedAtMs?.let { min(it, scheduler.nowMs - 1) }
                levelMarkWh = house.sessionWh
                levelSetAtMs = scheduler.nowMs
                replan()
            } else {
                list[i] = list[i].copy(socFraction = soc, socSource = CarSocSource.MANUAL.raw, readAtMs = scheduler.nowMs, energySinceWh = 0.0)
                cars = list
            }
            result(cmdId, "applied", observed = soc, extra = listOf("car" to SimulatedBox.cbor(car(list[i]))))
        }
        Contract.OP_CAR_GOAL_SET -> {
            if (id.isEmpty() && args["charger_id"] != null) {
                // A session whose car the box does not know: its own choice,
                // until unplug, never a car's.
                if (args["charger_id"]?.string != "garage") return refuse("E_NOT_FOUND", "charger")
                if (!house.carPluggedIn || pluggedCarID != null) return refuse("E_PRECONDITION", "session")
                args["surplus_only"]?.bool?.let { house.surplusOnly = it }
                result(cmdId, "applied", extra = listOf("charger" to chargerCBOR()))
                replan()
                return
            }
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) return refuse("E_NOT_FOUND", "car")
            // As Core: the goal moves only when one is given or cleared, so
            // `surplus_only` alone leaves it as it is.
            var goal = list[i].goal
            var setsGoal = false
            if (args["clear"]?.bool == true) {
                goal = null
                setsGoal = true
            }
            val target = args["target"]?.double
            val ready = args["ready_by_min"]?.int64
            if (target != null && ready != null) {
                goal = Car.Goal(
                    targetPermille = (target * 1000).rounded().toInt(), readyByMin = ready.toInt(),
                    days = args["days"]?.int64?.toInt() ?: 0, finishAtLimit = args["finish_at_limit"]?.bool ?: false,
                )
                setsGoal = true
            }
            val surplus = args["surplus_only"]?.bool
            if (surplus != null) list[i] = list[i].copy(surplusOnly = surplus)
            if (setsGoal) list[i] = list[i].copy(goal = goal)
            cars = list
            if (id == pluggedCarID) {
                if (setsGoal) house.schedule = goal?.let { scheduleOf(it) }
                if (surplus != null) house.surplusOnly = surplus
                replan()
            }
            result(cmdId, "applied", extra = listOf("car" to SimulatedBox.cbor(car(list[i]))))
        }
        Contract.OP_CAR_ADD -> {
            if (!Car.isId(id)) return refuse("E_PRECONDITION", "invalid")
            if (list.size >= 32) return result(cmdId, "rejected", error = "E_CAP_EXCEEDED" to listOf("op" to Cbor.Text(op), "reason" to Cbor.Text("cars")))
            val c = SimulatedCar(
                id = id, name = args["name"]?.string ?: "", capacityWh = args["capacity_wh"]?.double ?: 60_000.0,
                maxW = args["max_w"]?.double ?: 0.0, phases = args["phases"]?.double?.toInt() ?: 0,
            )
            val i = list.indexOfFirst { it.id == id }
            if (i >= 0) list[i] = list[i].copy(name = c.name) else list += c
            removed = removed.filter { it != id }
            cars = list
            result(cmdId, "applied", extra = listOf("car" to SimulatedBox.cbor(car(c))))
        }
        Contract.OP_CAR_UPDATE -> {
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) return refuse("E_NOT_FOUND", "car")
            args["name"]?.string?.let { list[i] = list[i].copy(name = it) }
            args["capacity_wh"]?.double?.let { wh ->
                list[i] = list[i].copy(capacityWh = wh)
                if (id == pluggedCarID) house.carCapacityWh = wh
            }
            args["max_w"]?.double?.let { list[i] = list[i].copy(maxW = it) }
            args["phases"]?.double?.let { list[i] = list[i].copy(phases = it.toInt()) }
            args["sources"]?.array?.let { sources -> list[i] = list[i].copy(sources = sources.mapNotNull { it.string }) }
            cars = list
            result(cmdId, "applied", extra = listOf("car" to SimulatedBox.cbor(car(list[i]))))
        }
        Contract.OP_CAR_REMOVE -> {
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) return refuse("E_NOT_FOUND", "car")
            list.removeAt(i)
            removed = removed + id
            cars = list
            garage?.let { if (it.carID == id) garage = it.copy(carID = "", by = "none") }
            result(cmdId, "applied")
            replan()
        }
        else -> result(cmdId, "rejected", error = "E_UNKNOWN_OP" to emptyList())
    }
}
