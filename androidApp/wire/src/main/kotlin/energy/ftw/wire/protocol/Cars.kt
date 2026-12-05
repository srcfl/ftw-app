package energy.ftw.wire.protocol

import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.hex
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import energy.ftw.wire.support.randomBytes
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.truncate

// Cars (docs/cars.md in srcfl/ftw). A car belongs to its owner, not to the
// home, and visits chargers. A box that lists `der.car` keeps each car's
// level, goal and sources apart from the charger, and each charger names
// the car on it. A box without it treats each charger as its car, and the
// app draws the charger as before.

/**
 * A car's names on the wire, from the registry's `car_fields`. A name with
 * a dot is a field of the object before the dot. `ContractTests` holds this
 * list to the registry's.
 */
public enum class CarField(
    /** The registry's name. */
    public val raw: String,
) {
    ID("id"),
    BOX_MINTED("boxMinted"),
    OWNER_ID("ownerId"),
    NAME("name"),
    MAKE("make"),
    VIN("vin"),
    CAPACITY_WH("capacityWh"),
    MAX_W("maxW"),
    PHASES("phases"),
    SOC_PERMILLE("socPermille"),
    SOC_SOURCE("socSource"),
    SOC_AGE_S("socAgeS"),
    ENERGY_SINCE_WH("energySinceWh"),
    SOC_ESTIMATE("socEstimate"),
    CHARGE_LIMIT_PERMILLE("chargeLimitPermille"),
    GOAL("goal"),
    GOAL_TARGET_PERMILLE("goal.targetPermille"),
    GOAL_READY_BY_MIN("goal.readyByMin"),
    GOAL_DAYS("goal.days"),
    GOAL_FINISH_AT_LIMIT("goal.finishAtLimit"),
    GOALS("goals"),
    SURPLUS_ONLY("surplusOnly"),
    IDENTIFIERS("identifiers"),
    SOURCES("sources"),
    ;

    /** The name on the session: the part after the dot. */
    public val wire: String get() = raw.substringAfterLast('.')

    /** The name on the box's HTTP routes, which spell every registry name in snake_case. */
    public val http: String get() = snakeCase(wire)
}

/** What a charger carries about the car on it, from the registry's `charger_car_fields`. */
public enum class ChargerCarField(
    /** The registry's name. */
    public val raw: String,
) {
    SESSION("session"),
    CAR_ID("carId"),
    CAR_IDENTIFIED_BY("carIdentifiedBy"),
    CAR_CORRECTED("carCorrected"),
    CAR_CORRECTED_FROM("carCorrectedFrom"),
    CHOOSE("choose"),
    ;

    /** The name on the box's HTTP routes. */
    public val http: String get() = snakeCase(raw)
}

/** Where a car's level comes from, from the registry's `car_soc_sources`. */
public enum class CarSocSource(
    /** The registry's name. */
    public val raw: String,
) {
    /** A reading from the car itself. */
    VEHICLE("vehicle"),

    /** A level someone set. */
    MANUAL("manual"),

    /** A known car's plug-in default. Always an estimate. */
    ASSUMED("assumed"),
    ;

    public companion object {
        /** The source named [raw], or null. */
        public fun of(raw: String): CarSocSource? = entries.firstOrNull { it.raw == raw }
    }
}

/** How the box knows which car is on a charger, from the registry's `car_identified_by`. */
public enum class CarIdentifiedBy(
    /** The registry's name. */
    public val raw: String,
) {
    CHARGER("charger"),
    CAR("car"),
    ONLY("only"),
    TAP("tap"),

    /** The box raised `car.which` and waits for a tap. */
    ASKING("asking"),

    /** A visitor: a car the box cannot name. */
    NONE("none"),
    ;

    public companion object {
        /** The rule named [raw], or null. */
        public fun of(raw: String): CarIdentifiedBy? = entries.firstOrNull { it.raw == raw }
    }
}

/** "socPermille" to "soc_permille", as the box spells a registry name on its HTTP routes. */
internal fun snakeCase(camel: String): String = buildString {
    for (c in camel) {
        if (c.isUpperCase()) append('_').append(c.lowercase()) else append(c)
    }
}

/**
 * One car as the box keeps it, read tolerantly from `GET /api/cars` or
 * from a `cmd.result`. A field the box leaves out (a viewer sees no VIN)
 * reads as empty.
 */
public data class Car(
    /** 128 bits as 32 lowercase hex digits. */
    val id: String,
    val name: String,
    /** The box made the car from its old settings. */
    val boxMinted: Boolean = false,
    val make: String = "",
    val vin: String = "",
    val capacityWh: Double = 0.0,
    /** The most the car's own charger takes; 0 when unknown. */
    val maxW: Double = 0.0,
    val phases: Int = 0,
    /** The level. The car's own number, or the person's, while [socEstimate] is false. Null when the box has none. */
    val socPermille: Int? = null,
    /** One of [CarSocSource], as the box said it. */
    val socSource: String = "",
    /** Seconds since the car reported the level or someone set it, counted when the box answered. */
    val socAgeS: Double? = null,
    /** Energy delivered to the car since that reading. */
    val energySinceWh: Double = 0.0,
    val socEstimate: Boolean = false,
    /** The charge limit the car reported with its level. */
    val chargeLimitPermille: Int? = null,
    val goal: Goal? = null,
    val surplusOnly: Boolean = false,
    val identifiers: List<String> = emptyList(),
    /** The vehicle drivers on this box that report the car's level. */
    val sources: List<String> = emptyList(),
) {
    /** What the car should reach and when. One goal per car, used wherever it is plugged in. */
    public data class Goal(
        val targetPermille: Int,
        /** Minutes after midnight in the box's time zone. */
        val readyByMin: Int,
        /** ISO weekday mask, Monday in bit 0. 0 is once, 127 every day. */
        val days: Int,
        /** Charge on to the car's own limit rather than to the target. */
        val finishAtLimit: Boolean,
    ) {
        public companion object {
            /** Every day, as a goal's days say it. */
            public const val EVERY_DAY: Int = 0x7F
        }
    }

    /** Where the level comes from, or null for a source this build does not know. */
    val source: CarSocSource? get() = CarSocSource.of(socSource)

    public companion object {
        /** From the box's HTTP route, in snake_case. Null without an id. */
        public fun fromJson(w: JsonElement): Car? = read(
            CarRead(
                num = { f -> w[f.http]?.number },
                text = { f -> w[f.http]?.string },
                flag = { f -> w[f.http]?.bool },
                list = { f -> w[f.http]?.array?.mapNotNull { it.string } },
                goal = {
                    w[CarField.GOAL.http]?.takeIf { it.obj != null }?.let { g ->
                        CarRead(num = { f -> g[f.http]?.number }, text = { null }, flag = { f -> g[f.http]?.bool }, list = { null }, goal = { null })
                    }
                },
            ),
        )

        /** From the session, in the registry's own spelling: a `cmd.result`. Null without an id. */
        public fun fromCbor(c: Cbor): Car? {
            if (c.entries == null) return null
            return read(
                CarRead(
                    num = { f -> c[f.wire]?.double },
                    text = { f -> c[f.wire]?.string },
                    flag = { f -> c[f.wire]?.bool },
                    list = { f -> c[f.wire]?.array?.mapNotNull { it.string } },
                    goal = {
                        c[CarField.GOAL.wire]?.takeIf { it.entries != null }?.let { g ->
                            CarRead(num = { f -> g[f.wire]?.double }, text = { null }, flag = { f -> g[f.wire]?.bool }, list = { null }, goal = { null })
                        }
                    },
                ),
            )
        }

        private fun read(r: CarRead): Car? {
            val id = r.text(CarField.ID)?.takeIf { it.isNotEmpty() } ?: return null
            val g = r.goal()
            val target = whole(g?.num(CarField.GOAL_TARGET_PERMILLE))
            val ready = whole(g?.num(CarField.GOAL_READY_BY_MIN))
            return Car(
                id = id,
                boxMinted = r.flag(CarField.BOX_MINTED) ?: false,
                name = r.text(CarField.NAME) ?: "",
                make = r.text(CarField.MAKE) ?: "",
                vin = r.text(CarField.VIN) ?: "",
                capacityWh = maxOf(0.0, r.num(CarField.CAPACITY_WH) ?: 0.0),
                maxW = maxOf(0.0, r.num(CarField.MAX_W) ?: 0.0),
                phases = whole(r.num(CarField.PHASES)) ?: 0,
                socPermille = r.num(CarField.SOC_PERMILLE)?.let { if (it in 0.0..1000.0) roundedAway(it).toInt() else null },
                socSource = r.text(CarField.SOC_SOURCE) ?: "",
                socAgeS = r.num(CarField.SOC_AGE_S)?.takeIf { it >= 0 },
                energySinceWh = r.num(CarField.ENERGY_SINCE_WH) ?: 0.0,
                socEstimate = r.flag(CarField.SOC_ESTIMATE) ?: false,
                chargeLimitPermille = r.num(CarField.CHARGE_LIMIT_PERMILLE)?.let { if (it in 1.0..1000.0) roundedAway(it).toInt() else null },
                goal = if (g != null && target != null && ready != null) {
                    Goal(
                        targetPermille = target,
                        readyByMin = ready,
                        days = (whole(g.num(CarField.GOAL_DAYS)) ?: 0) and 0x7F,
                        finishAtLimit = g.flag(CarField.GOAL_FINISH_AT_LIMIT) ?: false,
                    )
                } else {
                    null
                },
                surplusOnly = r.flag(CarField.SURPLUS_ONLY) ?: false,
                identifiers = r.list(CarField.IDENTIFIERS) ?: emptyList(),
                sources = r.list(CarField.SOURCES) ?: emptyList(),
            )
        }

        /**
         * A new car's id, minted on the phone: 128 random bits as 32
         * lowercase hex digits, the same on every box its owner has.
         */
        public fun mintId(): String = randomBytes(16).hex

        /** Whether an id is one a car can have: 32 lowercase hex digits. */
        public fun isId(id: String): Boolean = id.length == 32 && id.all { it in '0'..'9' || it in 'a'..'f' }
    }
}

/** A whole number from the wire, or null: a NaN or a huge value never reaches `Int`. */
private fun whole(v: Double?): Int? {
    if (v == null || !v.isFinite() || abs(v) >= 1e9) return null
    return roundedAway(v).toInt()
}

/** Half away from zero, as Swift's `rounded()`. */
private fun roundedAway(v: Double): Double {
    val w = truncate(v)
    return if (abs(v - w) >= 0.5) w + sign(v) else w
}

/** Reads a car's fields by their registry names, from JSON or CBOR. */
private class CarRead(
    val num: (CarField) -> Double?,
    val text: (CarField) -> String?,
    val flag: (CarField) -> Boolean?,
    val list: (CarField) -> List<String>?,
    val goal: () -> CarRead?,
)

/**
 * What a charger says about the car on it. Empty while nothing is plugged
 * in, and from a box that keeps no cars.
 */
public data class ChargerCar(
    /** This plug-in's id. A tap names it, and the box refuses a tap for a plug-in that has ended. */
    val session: String = "",
    /** The session's car; empty while the box does not know which. */
    val carId: String = "",
    /** One of [CarIdentifiedBy], as the box said it. */
    val identifiedBy: String = "",
    /** A better rule replaced the car the box named first, which was [correctedFrom]. */
    val corrected: Boolean = false,
    val correctedFrom: String = "",
    /** While the box asks: the cars a tap may pick, at most four. */
    val choose: List<String> = emptyList(),
) {
    /** How the box knows the car, or null for a rule this build does not know. */
    val by: CarIdentifiedBy? get() = CarIdentifiedBy.of(identifiedBy)

    /** The box waits for someone to say which car this is. */
    val asking: Boolean get() = by == CarIdentifiedBy.ASKING

    public companion object {
        /** From `GET /api/loadpoints`; null when the charger carries none. */
        public fun fromJson(w: JsonElement): ChargerCar? {
            fun f(k: ChargerCarField): JsonElement? = w[k.http]
            val session = f(ChargerCarField.SESSION)?.string ?: ""
            val car = f(ChargerCarField.CAR_ID)?.string ?: ""
            val by = f(ChargerCarField.CAR_IDENTIFIED_BY)?.string ?: ""
            if (session.isEmpty() && car.isEmpty() && by.isEmpty()) return null
            return ChargerCar(
                session = session,
                carId = car,
                identifiedBy = by,
                corrected = f(ChargerCarField.CAR_CORRECTED)?.bool ?: false,
                correctedFrom = f(ChargerCarField.CAR_CORRECTED_FROM)?.string ?: "",
                choose = f(ChargerCarField.CHOOSE)?.array?.mapNotNull { it.string } ?: emptyList(),
            )
        }

        /** From a `cmd.result` after `session.car.set`. Null when [c] is not a map. */
        public fun fromCbor(c: Cbor): ChargerCar? {
            if (c.entries == null) return null
            fun f(k: ChargerCarField): Cbor? = c[k.raw]
            return ChargerCar(
                session = f(ChargerCarField.SESSION)?.string ?: "",
                carId = f(ChargerCarField.CAR_ID)?.string ?: "",
                identifiedBy = f(ChargerCarField.CAR_IDENTIFIED_BY)?.string ?: "",
                corrected = f(ChargerCarField.CAR_CORRECTED)?.bool ?: false,
                correctedFrom = f(ChargerCarField.CAR_CORRECTED_FROM)?.string ?: "",
                choose = f(ChargerCarField.CHOOSE)?.array?.mapNotNull { it.string } ?: emptyList(),
            )
        }
    }
}
