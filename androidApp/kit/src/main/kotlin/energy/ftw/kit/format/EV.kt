package energy.ftw.kit.format

import energy.ftw.kit.protocol.CommandError
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.rounded
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.optBool
import energy.ftw.kit.support.optDouble
import energy.ftw.kit.support.optLong
import energy.ftw.kit.support.optObject
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.texts
import energy.ftw.shared.Haptic
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.ReceiptLog
import energy.ftw.wire.protocol.ChargerCar
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * One charger as `/api/loadpoints` serves it, read tolerantly, and the
 * sentences that describe it. No sentence claims what the box has not
 * said: a charger that does not know the car's charge is described by what
 * it does know, never by an invented percentage.
 *
 * [from] reads the box's answer. Each default here is what that reading
 * gives for a field the box leaves out.
 */
public data class Loadpoint(
    val id: String = "",
    val pluggedIn: Boolean = false,
    val powerW: Double = 0.0,
    val socPct: Double? = null,
    val socSource: String = "",
    /** How old the car's own report of its level was when the box answered. */
    val vehicleSocAgeS: Double? = null,
    /** The car's own report, kept apart from the box's estimate. */
    val vehicleSocPct: Double? = null,
    val vehicleDriver: String = "",
    val vehicleStale: Boolean = false,
    val vehicleCapacityWh: Double? = null,
    val capacitySource: String = "",
    val socRetention: String = "",
    val chargingDeclined: Boolean = false,
    val targetSocPct: Double? = null,
    /** The deadline the box plans for, on the phone's clock. */
    val targetTimeMs: Double? = null,
    val goalComplete: Boolean = false,
    val sessionWh: Double = 0.0,
    val minChargeW: Double? = null,
    val maxChargeW: Double? = null,
    val phases: Double? = null,
    val voltageV: Double? = null,
    val manualSaveError: Boolean = false,
    val manualRestoreUnconfirmed: Boolean = false,
    val manualActive: Boolean = false,
    val manual: Manual? = null,
    val charger: Charger? = null,
    val commandedW: Double? = null,
    val commandedReason: String = "",
    val commandedKnown: Boolean = false,
    val updatedAtMs: Double? = null,
    val gridDeferred: Boolean = false,
    val planStartMs: Double? = null,
    val planEndMs: Double? = null,
    val planTotalWh: Double? = null,
    val planPending: Boolean = false,
    val planOutdated: Boolean = false,
    /** Whether this box reports its plan with the charger, in one read. */
    val inlinePlan: Boolean = false,
    val planWindows: List<Window> = emptyList(),
    val manualChargeW: Double? = null,
    /**
     * The longest time this box keeps Charge now for, in seconds. Null from
     * a box that cannot say: it ends a timed one within half an hour and
     * forgets it at a restart, so the app offers no time there.
     */
    val manualMaxHoldS: Int? = null,
    val surplusOnly: Boolean = false,
    val boostActive: Boolean = false,
    val boostExpiresAtMs: Double? = null,
    val boostReservePct: Double? = null,
    val boostStopReason: String? = null,
    val schedule: Schedule? = null,
    /**
     * The charger's driver, as the box names it: what the car view calls
     * the charger. Null in a record from before the app kept it.
     */
    val driverName: String? = null,
    /**
     * The car on this charger, from a box that keeps cars. Null while
     * nothing is plugged in and from a box without cars.
     */
    val chargerCar: ChargerCar? = null,
) {
    public data class Schedule(
        val socPct: Double,
        /**
         * The ready time as the box sends it: the UTC minute of day of that
         * time on today's date.
         */
        val timeOfDayMinUTC: Int,
        /** The ready time on the household clock, from a box that sends it. */
        val clockMin: Int?,
        val surplusUnlockPct: Double,
        val recurring: Boolean,
        /** 7-bit weekday mask, bit 0 = Monday. Zero means every day. */
        val days: Int,
        /** The goal is the car's own limit rather than a percentage. */
        val finishAtVehicleLimit: Boolean,
    )

    public data class Manual(
        val state: String? = null,
        val requestedA: Double? = null,
        val requestedW: Double? = null,
        val commandedA: Double? = null,
        val chargerReason: String? = null,
        val limitReason: String? = null,
        val chargerUpdatedAtMs: Double? = null,
        /** When a Charge now with a time ends; null for one without. */
        val expiresAtMs: Double? = null,
    )

    public data class Charger(
        val known: Boolean,
        val available: Boolean? = null,
        val updatedAtMs: Double? = null,
        val reason: String? = null,
    )

    /** One window the plan charges in. */
    public data class Window(
        val fromMs: Double,
        val toMs: Double,
        val peakW: Double?,
        val energyWh: Double?,
    ) {
        /** A window is known by its start, as Swift's `Identifiable` has it. */
        val id: Double get() = fromMs

        /** As JSONEncoder writes the Swift value: a nil optional left out. */
        internal val json: JsonElement
            get() = buildJsonObject {
                put("fromMs", fromMs)
                put("toMs", toMs)
                peakW?.let { put("peakW", it) }
                energyWh?.let { put("energyWh", it) }
            }

        internal companion object {
            /** The window, or [JsonShape] for anything JSONDecoder would refuse. */
            fun decode(e: JsonElement): Window {
                val m = e as? JsonObject ?: throw JsonShape("a window is not an object")
                return Window(m.real("fromMs"), m.real("toMs"), m.optDouble("peakW"), m.optDouble("energyWh"))
            }
        }
    }

    /**
     * When the level was read, on the phone's clock. A level from the car
     * is as old as the car's last report; any other level is the box's
     * account as of its answer. The box's own wall clock is never used: a
     * box without a clock source reads 1970.
     */
    public fun socReadAtMs(answeredAtMs: Double): Double? {
        if (socPct == null) return null
        val age = vehicleSocAgeS
        if (socSource == "vehicle" && age != null && age.isFinite() && age >= 0) return answeredAtMs - age * 1000
        return answeredAtMs
    }

    /**
     * As JSONEncoder writes the Swift value, for the home file: every
     * stored property under its own name, a nil optional left out.
     */
    internal val json: JsonElement
        get() = buildJsonObject {
            put("id", id)
            put("pluggedIn", pluggedIn)
            put("powerW", powerW)
            socPct?.let { put("socPct", it) }
            put("socSource", socSource)
            vehicleSocAgeS?.let { put("vehicleSocAgeS", it) }
            vehicleSocPct?.let { put("vehicleSocPct", it) }
            put("vehicleDriver", vehicleDriver)
            put("vehicleStale", vehicleStale)
            vehicleCapacityWh?.let { put("vehicleCapacityWh", it) }
            put("capacitySource", capacitySource)
            put("socRetention", socRetention)
            put("chargingDeclined", chargingDeclined)
            targetSocPct?.let { put("targetSocPct", it) }
            targetTimeMs?.let { put("targetTimeMs", it) }
            put("goalComplete", goalComplete)
            put("sessionWh", sessionWh)
            minChargeW?.let { put("minChargeW", it) }
            maxChargeW?.let { put("maxChargeW", it) }
            phases?.let { put("phases", it) }
            voltageV?.let { put("voltageV", it) }
            put("manualSaveError", manualSaveError)
            put("manualRestoreUnconfirmed", manualRestoreUnconfirmed)
            put("manualActive", manualActive)
            manual?.let { m ->
                put(
                    "manual",
                    buildJsonObject {
                        m.state?.let { put("state", it) }
                        m.requestedA?.let { put("requestedA", it) }
                        m.requestedW?.let { put("requestedW", it) }
                        m.commandedA?.let { put("commandedA", it) }
                        m.chargerReason?.let { put("chargerReason", it) }
                        m.limitReason?.let { put("limitReason", it) }
                        m.chargerUpdatedAtMs?.let { put("chargerUpdatedAtMs", it) }
                        m.expiresAtMs?.let { put("expiresAtMs", it) }
                    },
                )
            }
            charger?.let { c ->
                put(
                    "charger",
                    buildJsonObject {
                        put("known", c.known)
                        c.available?.let { put("available", it) }
                        c.updatedAtMs?.let { put("updatedAtMs", it) }
                        c.reason?.let { put("reason", it) }
                    },
                )
            }
            commandedW?.let { put("commandedW", it) }
            put("commandedReason", commandedReason)
            put("commandedKnown", commandedKnown)
            updatedAtMs?.let { put("updatedAtMs", it) }
            put("gridDeferred", gridDeferred)
            planStartMs?.let { put("planStartMs", it) }
            planEndMs?.let { put("planEndMs", it) }
            planTotalWh?.let { put("planTotalWh", it) }
            put("planPending", planPending)
            put("planOutdated", planOutdated)
            put("inlinePlan", inlinePlan)
            put("planWindows", JsonArray(planWindows.map { it.json }))
            manualChargeW?.let { put("manualChargeW", it) }
            manualMaxHoldS?.let { put("manualMaxHoldS", it) }
            put("surplusOnly", surplusOnly)
            put("boostActive", boostActive)
            boostExpiresAtMs?.let { put("boostExpiresAtMs", it) }
            boostReservePct?.let { put("boostReservePct", it) }
            boostStopReason?.let { put("boostStopReason", it) }
            schedule?.let { s ->
                put(
                    "schedule",
                    buildJsonObject {
                        put("socPct", s.socPct)
                        put("timeOfDayMinUTC", s.timeOfDayMinUTC)
                        s.clockMin?.let { put("clockMin", it) }
                        put("surplusUnlockPct", s.surplusUnlockPct)
                        put("recurring", s.recurring)
                        put("days", s.days)
                        put("finishAtVehicleLimit", s.finishAtVehicleLimit)
                    },
                )
            }
            driverName?.let { put("driverName", it) }
            chargerCar?.let { c ->
                put(
                    "chargerCar",
                    buildJsonObject {
                        put("session", c.session)
                        put("carID", c.carId)
                        put("identifiedBy", c.identifiedBy)
                        put("corrected", c.corrected)
                        put("correctedFrom", c.correctedFrom)
                        put("choose", JsonArray(c.choose.map { JsonPrimitive(it) }))
                    },
                )
            }
        }

    public companion object {
        /**
         * A charger as the home file keeps it, or [JsonShape] for anything
         * JSONDecoder would refuse: a stored property missing or of
         * another type.
         */
        internal fun decode(e: JsonElement): Loadpoint {
            val m = e as? JsonObject ?: throw JsonShape("a charger is not an object")
            return Loadpoint(
                id = m.text("id"),
                pluggedIn = m.flag("pluggedIn"),
                powerW = m.real("powerW"),
                socPct = m.optDouble("socPct"),
                socSource = m.text("socSource"),
                vehicleSocAgeS = m.optDouble("vehicleSocAgeS"),
                vehicleSocPct = m.optDouble("vehicleSocPct"),
                vehicleDriver = m.text("vehicleDriver"),
                vehicleStale = m.flag("vehicleStale"),
                vehicleCapacityWh = m.optDouble("vehicleCapacityWh"),
                capacitySource = m.text("capacitySource"),
                socRetention = m.text("socRetention"),
                chargingDeclined = m.flag("chargingDeclined"),
                targetSocPct = m.optDouble("targetSocPct"),
                targetTimeMs = m.optDouble("targetTimeMs"),
                goalComplete = m.flag("goalComplete"),
                sessionWh = m.real("sessionWh"),
                minChargeW = m.optDouble("minChargeW"),
                maxChargeW = m.optDouble("maxChargeW"),
                phases = m.optDouble("phases"),
                voltageV = m.optDouble("voltageV"),
                manualSaveError = m.flag("manualSaveError"),
                manualRestoreUnconfirmed = m.flag("manualRestoreUnconfirmed"),
                manualActive = m.flag("manualActive"),
                manual = m.optObject("manual")?.let { o ->
                    Manual(
                        state = o.optString("state"),
                        requestedA = o.optDouble("requestedA"),
                        requestedW = o.optDouble("requestedW"),
                        commandedA = o.optDouble("commandedA"),
                        chargerReason = o.optString("chargerReason"),
                        limitReason = o.optString("limitReason"),
                        chargerUpdatedAtMs = o.optDouble("chargerUpdatedAtMs"),
                        expiresAtMs = o.optDouble("expiresAtMs"),
                    )
                },
                charger = m.optObject("charger")?.let { o ->
                    Charger(known = o.flag("known"), available = o.optBool("available"), updatedAtMs = o.optDouble("updatedAtMs"), reason = o.optString("reason"))
                },
                commandedW = m.optDouble("commandedW"),
                commandedReason = m.text("commandedReason"),
                commandedKnown = m.flag("commandedKnown"),
                updatedAtMs = m.optDouble("updatedAtMs"),
                gridDeferred = m.flag("gridDeferred"),
                planStartMs = m.optDouble("planStartMs"),
                planEndMs = m.optDouble("planEndMs"),
                planTotalWh = m.optDouble("planTotalWh"),
                planPending = m.flag("planPending"),
                planOutdated = m.flag("planOutdated"),
                inlinePlan = m.flag("inlinePlan"),
                planWindows = (m.optArray("planWindows") ?: throw JsonShape("planWindows is missing")).map(Window::decode),
                manualChargeW = m.optDouble("manualChargeW"),
                manualMaxHoldS = m.optDouble("manualMaxHoldS")?.toInt(),
                surplusOnly = m.flag("surplusOnly"),
                boostActive = m.flag("boostActive"),
                boostExpiresAtMs = m.optDouble("boostExpiresAtMs"),
                boostReservePct = m.optDouble("boostReservePct"),
                boostStopReason = m.optString("boostStopReason"),
                schedule = m.optObject("schedule")?.let { o ->
                    Schedule(
                        socPct = o.real("socPct"),
                        timeOfDayMinUTC = o.whole("timeOfDayMinUTC"),
                        clockMin = o.optLong("clockMin")?.let { o.whole("clockMin") },
                        surplusUnlockPct = o.real("surplusUnlockPct"),
                        recurring = o.flag("recurring"),
                        days = o.whole("days"),
                        finishAtVehicleLimit = o.flag("finishAtVehicleLimit"),
                    )
                },
                driverName = m.optString("driverName"),
                chargerCar = m.optObject("chargerCar")?.let { o ->
                    ChargerCar(
                        session = o.text("session"),
                        carId = o.text("carID"),
                        identifiedBy = o.text("identifiedBy"),
                        corrected = o.flag("corrected"),
                        correctedFrom = o.text("correctedFrom"),
                        choose = (o.optArray("choose") ?: throw JsonShape("choose is missing")).texts("choose"),
                    )
                },
            )
        }

        /**
         * A state of charge off the wire, whole percent. The box stores
         * fractions and still reads a legacy percent; zero means unset.
         */
        internal fun pct(v: JsonElement?): Double? {
            val f = v?.number ?: return null
            if (!(f > 0)) return null
            return (if (f > 1) f else f * 100).rounded()
        }

        /** An RFC 3339 time from Go. Its zero time means none. */
        internal fun ms(v: JsonElement?): Double? {
            val s = v?.string ?: return null
            if (s.isEmpty()) return null
            val ms = try {
                OffsetDateTime.parse(s).toInstant().toEpochMilli()
            } catch (_: DateTimeException) {
                return null
            } catch (_: ArithmeticException) {
                return null
            }
            if (ms <= 946_684_800_000L) return null
            return ms.toDouble()
        }

        /** One charger from `/api/loadpoints`. */
        public fun from(w: JsonElement): Loadpoint {
            fun num(k: String): Double? = w[k]?.number
            val pluggedIn = w["plugged_in"]?.bool == true
            val fraction = num("current_soc")
            val socPct = when {
                w["plugged_in"]?.bool == false -> null
                fraction != null && fraction >= 0 && fraction <= 1 -> (fraction * 100).rounded()
                else -> num("current_soc_pct")
            }
            val vehicleDriver = w["vehicle_driver"]?.string ?: ""
            val vehicle = num("vehicle_soc")
            val manualActive = w["manual_active"]?.bool == true
            val manual = w["manual"]?.takeIf { it.obj != null }?.let { m ->
                Manual(
                    state = m["state"]?.string,
                    requestedA = m["requested_a"]?.number,
                    requestedW = m["requested_w"]?.number,
                    commandedA = m["commanded_a"]?.number,
                    chargerReason = m["charger_reason"]?.string,
                    limitReason = m["limit_reason"]?.string,
                    chargerUpdatedAtMs = m["charger_updated_at_ms"]?.number,
                    expiresAtMs = m["expires_at_ms"]?.number,
                )
            }
            val charger = w["charger"]?.takeIf { it.obj != null }?.let { c ->
                Charger(known = c["known"]?.bool == true, available = c["available"]?.bool, updatedAtMs = c["updated_at_ms"]?.number, reason = c["reason"]?.string)
            }
            val planPending = w["plan_pending"]?.bool == true
            val planOutdated = w["plan_outdated"]?.bool == true
            val planWindows = if (planPending || planOutdated) {
                emptyList()
            } else {
                (w["plan_windows"]?.array ?: emptyList()).mapNotNull { x ->
                    val s = x["start_ms"]?.number ?: return@mapNotNull null
                    val e = x["end_ms"]?.number ?: return@mapNotNull null
                    if (!(e > s)) return@mapNotNull null
                    val wh = x["wh"]?.number ?: return@mapNotNull null
                    if (!(wh >= 0)) return@mapNotNull null
                    Window(fromMs = s, toMs = e, peakW = null, energyWh = wh)
                }
            }
            val boost = w["battery_boost"]
            val boostActive = boost?.get("active")?.bool == true
            return Loadpoint(
                id = w["id"]?.string ?: "",
                driverName = w["driver_name"]?.string,
                pluggedIn = pluggedIn,
                chargerCar = if (pluggedIn) ChargerCar.fromJson(w) else null,
                powerW = num("current_power_w") ?: 0.0,
                socPct = socPct,
                socSource = w["soc_source"]?.string ?: "",
                vehicleSocAgeS = num("vehicle_soc_age_s"),
                vehicleDriver = vehicleDriver,
                vehicleStale = w["vehicle_stale"]?.bool == true,
                vehicleSocPct = if (vehicle != null && vehicle >= 0 && vehicle <= 1 && vehicleDriver.isNotEmpty()) (vehicle * 100).rounded() else null,
                vehicleCapacityWh = num("vehicle_capacity_wh"),
                capacitySource = w["capacity_source"]?.string ?: "",
                socRetention = w["soc_retention"]?.string ?: "",
                chargingDeclined = w["charging_declined"]?.bool == true,
                targetSocPct = pct(w["target_soc"]) ?: num("target_soc_pct"),
                targetTimeMs = ms(w["target_time"]),
                goalComplete = w["goal_complete"]?.bool == true,
                sessionWh = max(0.0, (num("delivered_wh_session") ?: 0.0).rounded()),
                minChargeW = num("min_charge_w"),
                maxChargeW = num("max_charge_w"),
                phases = num("phases"),
                voltageV = num("voltage_v"),
                manualActive = manualActive,
                manualRestoreUnconfirmed = w["manual_restore_unconfirmed"]?.bool == true,
                manualSaveError = w["manual_save_error"]?.bool == true,
                manual = manual,
                charger = charger,
                commandedW = num("commanded_w"),
                commandedReason = w["commanded_reason"]?.string ?: "",
                commandedKnown = w["commanded_known"]?.bool == true,
                updatedAtMs = num("updated_at_ms"),
                gridDeferred = w["grid_deferred"]?.bool == true,
                planStartMs = num("plan_next_start_ms"),
                planEndMs = num("plan_next_end_ms"),
                planTotalWh = num("plan_total_wh"),
                planPending = planPending,
                planOutdated = planOutdated,
                inlinePlan = (w["plan_pending"]?.bool != null && w["plan_outdated"]?.bool != null) || w["plan_windows"]?.array != null,
                planWindows = planWindows,
                manualChargeW = if (manualActive) num("manual_charge_w") else null,
                manualMaxHoldS = num("manual_max_hold_s")?.toInt(),
                surplusOnly = w["surplus_only"]?.bool == true,
                boostActive = boostActive,
                boostExpiresAtMs = if (boostActive) boost?.get("expires_at_ms")?.number else null,
                boostReservePct = if (boostActive) pct(boost?.get("min_battery_soc")) else null,
                boostStopReason = if (!boostActive) boost?.get("stop_reason")?.string?.takeIf { it.isNotEmpty() } else null,
                schedule = schedule(w["schedule"]),
            )
        }

        private fun schedule(s: JsonElement?): Schedule? {
            if (s == null || s.obj == null) return null
            val minute = s["time_of_day_min_utc"]?.number ?: return null
            val limit = s["finish_at_vehicle_limit"]?.bool == true
            val socPct = pct(s["soc"]) ?: s["soc_pct"]?.number
            if (!(limit || (socPct ?: 0.0) > 0)) return null
            val clock = s["time_of_day_min"]?.number?.toLong()
            return Schedule(
                socPct = socPct ?: 100.0,
                timeOfDayMinUTC = minute.toInt(),
                clockMin = clock?.takeIf { it in 0 until 1440 }?.toInt(),
                surplusUnlockPct = (s["surplus_unlock_bat_soc"]?.number ?: 0.0) * 100,
                recurring = s["recurring"]?.bool == true,
                days = ((s["days"]?.number ?: 0.0).toLong() and 0x7f).toInt(),
                finishAtVehicleLimit = limit,
            )
        }
    }
}

// Sentences

public object EVText {
    public val dayLabels: List<String> = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    public const val MANUAL_SAVE_ERROR_TEXT: String = "This choice is active now, but could not be saved for restart. FTW is retrying."

    /** The weekday mask as a person says it. */
    public fun days(mask: Int): String {
        val m = mask and 0x7f
        if (m == 0 || m == 0x7f) return AppWords.text("every day")
        if (m == 0b0011111) return AppWords.text("weekdays")
        if (m == 0b1100000) return AppWords.text("weekends")
        return dayLabels.filterIndexed { i, _ -> m and (1 shl i) != 0 }.joinToString(", ") { AppWords.text(it) }
    }

    /** The days after a time: "on weekdays", "every day", "once". */
    internal fun dayPhrase(mask: Int, recurring: Boolean): String {
        if (!recurring) return AppWords.text("once")
        val m = mask and 0x7f
        if (m == 0 || m == 0x7f) return AppWords.text("every day")
        if (m == 0b0011111) return AppWords.text("on weekdays")
        if (m == 0b1100000) return AppWords.text("on weekends")
        return AppWords.format("on %@", days(m))
    }

    // The household clock

    /**
     * The zone the box keeps its clock in, when it names one; else the
     * phone's. "Local" is what a box sent before Core named its zone. A box
     * on UTC plans a goal's 17:00 at 17:00 UTC, so its clock is UTC here
     * too: the phone's would hide the difference in the goal's hour.
     */
    public fun householdZone(boxTZ: String?, phone: ZoneId = ZoneId.systemDefault()): ZoneId {
        if (boxTZ == null || boxTZ == "" || boxTZ == "Local") return phone
        return zone(boxTZ) ?: phone
    }

    /**
     * The zone a name gives, read as the iPhone's `TimeZone(identifier:)`
     * reads it: a tz database name, one of the old three-letter names
     * ("PST", "ECT"), or GMT or UTC with an offset of at most 18 hours
     * ("GMT+1", "UTC+1:30", "GMT+0130"). java.time also takes a bare
     * offset ("+01:00"), "Z", "UT" and "UT+1"; the iPhone does not, so
     * neither does this. Null when the iPhone would give nil.
     */
    public fun zone(id: String): ZoneId? {
        if (id.length > 3 && (id.startsWith("GMT") || id.startsWith("UTC")) && (id[3] == '+' || id[3] == '-')) return gmtOffset(id)
        if (id.startsWith("+") || id.startsWith("-") || id == "Z" || id == "UT" || id.startsWith("UT+") || id.startsWith("UT-")) return null
        return try {
            ZoneId.of(id, ZoneId.SHORT_IDS)
        } catch (_: DateTimeException) {
            null
        }
    }

    /** `GMT+h`, `GMT+hh`, `GMT+h:mm`, `GMT+hh:mm` or `GMT+hhmm`, and the same after UTC. */
    private val gmtName = Regex("""(?:GMT|UTC)([+-])(?:(\d{1,2}):(\d{2})|(\d{2})(\d{2})|(\d{1,2}))""")

    private fun gmtOffset(id: String): ZoneId? {
        val g = gmtName.matchEntire(id)?.groupValues ?: return null
        val hours = g[2].ifEmpty { g[4] }.ifEmpty { g[6] }.toInt()
        val minutes = g[3].ifEmpty { g[5] }.ifEmpty { "0" }.toInt()
        val seconds = hours * 3_600 + minutes * 60
        if (minutes > 59 || seconds > 18 * 3_600) return null
        if (seconds == 0) return ZoneId.of("GMT")
        return ZoneId.ofOffset("GMT", ZoneOffset.ofTotalSeconds(if (g[1] == "-") -seconds else seconds))
    }

    /**
     * The household clock is UTC and the phone's is not: a box whose host
     * names no zone. Times on it are said to be UTC. Swift asks for the
     * next daylight saving change and java.time for the next change of
     * offset; for every zone at offset 0 they agree
     * (`CarTextTests.onUTCAgreesWithIPhoneOnEveryKindOfZone`).
     */
    internal fun onUTC(zone: ZoneId, phone: ZoneId, at: Instant): Boolean =
        zone.rules.getOffset(at).totalSeconds == 0 && zone.rules.nextTransition(at) == null && phone.rules.getOffset(at).totalSeconds != 0

    /** The instant at [ms] on the phone's clock, to the millisecond. */
    private fun instant(ms: Double): Instant = Instant.ofEpochMilli(floor(ms).toLong())

    /**
     * The first instant on [day]'s date at which the clock shows [clock]
     * minutes or later: Core's `wallClock`. A skipped time gives the end of
     * the gap, a repeated one its first pass.
     */
    internal fun wallClock(day: LocalDate, clock: Int, zone: ZoneId): Instant {
        val start = day.atStartOfDay(zone).toInstant()
        val hour = clock / 60
        val minute = clock % 60
        if (hour !in 0..23 || minute !in 0..59) return start
        val local = day.atTime(hour, minute)
        if (zone.rules.getValidOffsets(local).isEmpty()) return zone.rules.getTransition(local).instant
        return ZonedDateTime.ofLocal(local, zone, null).toInstant()
    }

    internal fun wallClock(day: Instant, clock: Int, zone: ZoneId): Instant = wallClock(day.atZone(zone).toLocalDate(), clock, zone)

    /**
     * A UTC minute of day as the box reads it: the time on [at]'s date in
     * [zone] that has that UTC minute. Core's `clockFromUTC`.
     */
    public fun clockFromUTC(minuteUTC: Int, at: Instant, zone: ZoneId): Int {
        val m = ((minuteUTC % 1440) + 1440) % 1440
        val start = wallClock(at, 0, zone)
        var t = start.atZone(ZoneOffset.UTC).toLocalDate().atTime(m / 60, m % 60).toInstant(ZoneOffset.UTC)
        if (t < start) t = t.plusSeconds(86_400)
        val l = t.atZone(zone)
        return l.hour * 60 + l.minute
    }

    /**
     * The household clock as the box's API carries it: the UTC minute of
     * that time on [at]'s date. Core's `utcMinuteToday`.
     */
    public fun minuteUTC(clock: Int, at: Instant, zone: ZoneId): Int {
        val u = wallClock(at, clock, zone).atZone(ZoneOffset.UTC)
        return u.hour * 60 + u.minute
    }

    /** The ready time the box uses, on the household clock. */
    public fun goalClock(s: Loadpoint.Schedule, at: Instant, zone: ZoneId): Int = s.clockMin ?: clockFromUTC(s.timeOfDayMinUTC, at, zone)

    /**
     * The next time the household clock shows the ready time on an allowed
     * day, strictly after now: Core's `NextDeadlineUTC`.
     */
    public fun nextDeadlineMs(s: Loadpoint.Schedule, nowMs: Double, zone: ZoneId): Double {
        val now = instant(nowMs)
        val clock = goalClock(s, now, zone)
        val today = now.atZone(zone).toLocalDate()
        for (i in 0 until 15) {
            val day = today.plusDays(i.toLong())
            val iso = day.dayOfWeek.value - 1
            if (s.days != 0 && (s.days and (1 shl iso)) == 0) continue
            val t = wallClock(day, clock, zone).toEpochMilli().toDouble()
            if (t > nowMs) return t
        }
        return nowMs
    }

    /** "80 % by 07:00 on weekdays", on the household clock. */
    public fun goal(s: Loadpoint.Schedule, at: Instant, zone: ZoneId, phone: ZoneId = ZoneId.systemDefault()): String {
        val clock = AppWords.clock(goalClock(s, at, zone))
        val time = if (onUTC(zone, phone, at)) AppWords.format("%@ UTC", clock) else clock
        val whenText = dayPhrase(s.days, s.recurring)
        if (s.finishAtVehicleLimit) return AppWords.format("Charge to the car's limit by %1\$@ %2\$@", time, whenText)
        return AppWords.format("%1\$@ by %2\$@ %3\$@", AppWords.percent(s.socPct), time, whenText)
    }

    /**
     * The deadline the box plans for: its own, or worked out the way it
     * works it out. Shown on the household clock, said so when the phone is
     * somewhere else.
     */
    public fun nextGoal(lp: Loadpoint, nowMs: Double, zone: ZoneId, phone: ZoneId = ZoneId.systemDefault()): String? {
        val s = lp.schedule ?: return null
        val at = lp.targetTimeMs?.takeIf { it > nowMs } ?: nextDeadlineMs(s, nowMs, zone)
        val day = AppWords.day(at, nowMs, zone)
        val now = instant(nowMs)
        if (onUTC(zone, phone, now)) return AppWords.format("Next: %@ UTC. FTW's clock is set to UTC.", day)
        val away = zone.rules.getOffset(now) != phone.rules.getOffset(now)
        return AppWords.format(if (away) "Next: %@, home time" else "Next: %@", day)
    }

    /** The goal VISION names, offered when there is none. */
    public data class SuggestedGoal(val socPct: Double, val clock: Int, val days: Int)

    public val suggestedGoal: SuggestedGoal = SuggestedGoal(socPct = 80.0, clock = 7 * 60, days = 0b0011111)

    public fun suggestedGoalText(): String =
        AppWords.format(
            "%1\$@ by %2\$@ %3\$@",
            AppWords.percent(suggestedGoal.socPct),
            AppWords.clock(suggestedGoal.clock),
            dayPhrase(suggestedGoal.days, recurring = true),
        )

    // The car's level

    /** Where the level on screen comes from, said as such. */
    public data class Level(
        val pct: Double,
        val origin: Origin,
        /** When the car reported it, or when it was set here. */
        val atMs: Double? = null,
        /** What was set here, once the estimate has moved on from it. */
        val setPct: Double? = null,
    ) {
        public enum class Origin {
            /** The car reported it within the last five minutes. */
            CAR,

            /** The car reported it, longer ago than that. */
            CAR_EARLIER,

            /** Someone set it in this app for this plug-in. */
            YOU,

            /** The box's estimate from energy delivered. */
            ESTIMATED,

            /** The box assumes it; nobody has said. */
            ASSUMED,

            /** The car stopped charging; the level is a guess pinned to the goal. */
            UNCONFIRMED,
        }
    }

    /** A level set in this app, kept for as long as the car stays plugged in. */
    public data class LevelSet(val pct: Double, val atMs: Double)

    /** Core plans from a car's report for five minutes (VehicleMaxAge). */
    public const val CAR_LEVEL_MAX_AGE_MS: Double = 5 * 60_000.0

    /** What the box assumes at plug-in when nothing is known. */
    public const val ASSUMED_PCT: Double = 20.0

    /**
     * The level and where it comes from. Null when no car is plugged in:
     * the box takes no level then, so none is offered.
     */
    public fun level(lp: Loadpoint, answeredAtMs: Double, nowMs: Double, set: LevelSet? = null): Level? {
        if (!lp.pluggedIn) return null
        val vehicle = lp.vehicleSocPct
        val soc = lp.socPct
        val car: Pair<Double, Double>? = when {
            vehicle != null -> vehicle to (answeredAtMs - max(0.0, lp.vehicleSocAgeS ?: 0.0) * 1000)
            lp.socSource == "vehicle" && soc != null -> soc to (lp.socReadAtMs(answeredAtMs) ?: answeredAtMs)
            else -> null
        }
        if (car != null && (set?.let { it.atMs <= car.second } ?: true)) {
            val old = lp.vehicleStale || nowMs - car.second > CAR_LEVEL_MAX_AGE_MS
            return Level(pct = car.first, origin = if (old) Level.Origin.CAR_EARLIER else Level.Origin.CAR, atMs = car.second, setPct = null)
        }
        return when (lp.socSource) {
            "assumed" -> Level(pct = lp.socPct ?: ASSUMED_PCT, origin = Level.Origin.ASSUMED)
            "completed" -> lp.socPct?.let { Level(pct = it, origin = Level.Origin.UNCONFIRMED) }
            else -> {
                if (set != null) {
                    val pct = lp.socPct ?: set.pct
                    return Level(pct = pct, origin = Level.Origin.YOU, atMs = set.atMs, setPct = if (abs(pct - set.pct) >= 1) set.pct else null)
                }
                lp.socPct?.let { Level(pct = it, origin = Level.Origin.ESTIMATED) }
            }
        }
    }

    /** The sentence under the level: who said it, and when if it matters. */
    public fun origin(l: Level, zone: ZoneId): String = when (l.origin) {
        Level.Origin.CAR -> AppWords.text("From the car")
        Level.Origin.CAR_EARLIER -> AppWords.format("From the car, last reported %@", l.atMs?.let { AppWords.clock(it, zone) } ?: "—")
        Level.Origin.YOU -> {
            val at = l.atMs?.let { AppWords.clock(it, zone) } ?: "—"
            val set = l.setPct
            if (set != null) {
                AppWords.format("Set to %1\$@ at %2\$@, plus what has charged since.", AppWords.percent(set), at)
            } else {
                AppWords.format("You set %1\$@ at %2\$@", AppWords.percent(l.pct), at)
            }
        }
        Level.Origin.ESTIMATED -> AppWords.text("FTW's estimate from energy delivered")
        Level.Origin.ASSUMED -> AppWords.format("FTW assumes %@.", AppWords.percent(l.pct))
        Level.Origin.UNCONFIRMED -> AppWords.text("The car stopped charging. Its level is not confirmed.")
    }

    /** Two or three words for a row: "FTW assumes", "from the car". */
    public fun originShort(l: Level, zone: ZoneId): String = when (l.origin) {
        Level.Origin.CAR -> AppWords.text("from the car")
        Level.Origin.CAR_EARLIER -> AppWords.format("reported %@", l.atMs?.let { AppWords.clock(it, zone) } ?: "—")
        Level.Origin.YOU -> AppWords.text("you set")
        Level.Origin.ESTIMATED -> AppWords.text("estimated")
        Level.Origin.ASSUMED -> AppWords.text("FTW assumes")
        Level.Origin.UNCONFIRMED -> AppWords.text("not confirmed")
    }

    /**
     * "from the car · 2 min ago": where the level comes from and how old it
     * is, under the car's level. Minutes, never seconds; a level with no
     * time of its own says only where it comes from.
     */
    public fun originAged(l: Level, nowMs: Double, zone: ZoneId): String {
        val from = originShort(l, zone)
        val at = l.atMs
        if (at == null || !(l.origin == Level.Origin.CAR || l.origin == Level.Origin.YOU)) return from
        val age = max(0.0, nowMs - at)
        return from + " · " + PowerFormat.age(if (age < 60_000) 0.0 else floor(age / 60_000) * 60_000)
    }

    /** The chips, and a step of five from wherever the level stands. */
    public val levelPresets: List<Double> = listOf(20.0, 40.0, 60.0, 80.0)

    public fun stepped(pct: Double, up: Boolean): Double {
        val next = if (up) floor(pct / 5) * 5 + 5 else ceil(pct / 5) * 5 - 5
        return min(100.0, max(0.0, next))
    }

    /** The level under a finger [at] along a battery drawn [width] wide, by fives. */
    public fun draggedLevel(at: Double, width: Double): Double =
        if (width > 0) floor(min(1.0, max(0.0, at / width)) * 20 + 0.5) * 5 else 0.0

    /**
     * Whether the car's page asks for the level right under it: while the
     * box only [guessed], and once [asked], until the answer's receipt has
     * gone ([answered]).
     */
    public fun asksLevel(guessed: Boolean, asked: Boolean, answered: Boolean): Boolean = guessed || (asked && answered)

    // What the charger does

    /** What the charger is doing, in a few words. Power leads when there is any. */
    public fun status(lp: Loadpoint, zone: ZoneId = ZoneId.systemDefault()): String {
        if (lp.manualRestoreUnconfirmed) return AppWords.text("Charging waits for a choice. FTW could not confirm the charger.")
        val c = lp.charger
        if (c != null && c.available != true) {
            return AppWords.text(if (c.known) "Charger status is out of date." else "Waiting for the charger's first report.")
        }
        if (!lp.pluggedIn) return AppWords.text("Not plugged in")
        if (lp.manualActive) return manualStatus(lp)
        if (lp.powerW >= 100) return AppWords.format("Charging at %@", AppWords.power(lp.powerW))
        if (lp.chargingDeclined) return AppWords.text("The car stopped asking for power.")
        if (lp.commandedKnown && lp.commandedReason == "site_meter_stale") return AppWords.text("Paused for safety: the electricity meter is not reporting.")
        if (lp.commandedKnown && lp.commandedW == 0.0 && lp.commandedReason in listOf("fuse_cooldown", "fuse_limit")) {
            return AppWords.text("Paused by the main fuse. It resumes on its own.")
        }
        if (!lp.planPending && !lp.planOutdated) {
            val first = lp.planWindows.firstOrNull()
                ?: lp.planStartMs?.let { Loadpoint.Window(fromMs = it, toMs = lp.planEndMs ?: it, peakW = null, energyWh = null) }
            if (first != null && first.fromMs > 0) return AppWords.format("Plugged in · charges at %@", AppWords.clock(first.fromMs, zone))
        }
        return AppWords.text("Plugged in, not charging now")
    }

    /** A zero hold is a pause; older boxes omit their zero setpoint. */
    public fun isPaused(lp: Loadpoint): Boolean {
        if (lp.manualRestoreUnconfirmed || !lp.manualActive) return false
        if (lp.manualChargeW == 0.0) return true
        if (lp.manual?.state == "paused" || lp.manual?.state == "pausing") return true
        return lp.manualChargeW == null && (lp.manual?.requestedW == 0.0 || lp.manual?.requestedA == 0.0)
    }

    /**
     * Charge now is on, in the box's account. A hold the box keeps at zero
     * because it could not confirm the charger is neither this nor a pause:
     * nobody chose it, and it waits for a choice.
     */
    public fun isHolding(lp: Loadpoint): Boolean = lp.manualActive && !lp.manualRestoreUnconfirmed && !isPaused(lp)

    public enum class HoldChoice {
        PLAN,
        CHARGE_NOW,
        PAUSE,
        ;

        public val id: HoldChoice get() = this
    }

    /**
     * What the car's three controls mark as chosen, or null while the box
     * waits for the owner to choose (the web and the box's page offer all
     * three then too).
     */
    public fun holdChoice(lp: Loadpoint): HoldChoice? {
        if (lp.manualRestoreUnconfirmed) return null
        if (isPaused(lp)) return HoldChoice.PAUSE
        return if (lp.manualActive) HoldChoice.CHARGE_NOW else HoldChoice.PLAN
    }

    /**
     * Whether a tap sends a command. The chosen one sends nothing, except
     * Charge now while the car draws nothing: a person who presses it wants
     * the car charging and must see the box answer (xorath, 6 Nov 2026), and
     * the box takes the same hold again.
     */
    public fun tapSends(choice: HoldChoice, lp: Loadpoint): Boolean {
        if (holdChoice(lp) != choice) return true
        return choice == HoldChoice.CHARGE_NOW && lp.powerW <= ReceiptLog.DRAWING_W
    }

    /** The hold is intent; only a fresh charger reading proves charging. */
    public fun manualStatus(lp: Loadpoint): String {
        if (isPaused(lp)) {
            if (lp.manual?.state == "pausing" || (lp.manual?.state == "stalled" && lp.powerW >= 100)) {
                return AppWords.text("Pause sent. Waiting for the charger to stop.")
            }
            return AppWords.text("Paused by you")
        }
        if (lp.powerW >= 100) return AppWords.format("Charging now at %@", AppWords.power(lp.powerW))
        return when (lp.manual?.state) {
            "unavailable" -> AppWords.text("Charger status is out of date.")
            "accepted", "charging" -> AppWords.text("The charger is starting…")
            "not_drawing" -> AppWords.text("The car is not taking power. Check the car's charge limit.")
            "stalled" -> AppWords.text("The charger has not responded. Check the charger.")
            "limited" -> when (lp.manual?.limitReason) {
                "charger_limit" -> AppWords.text("The charger limits the current.")
                "site_meter_stale" -> AppWords.text("Paused for safety: the electricity meter is not reporting.")
                "fuse_cooldown" -> AppWords.text("Paused by the main fuse. It resumes on its own.")
                else -> AppWords.text("The main fuse limits charging right now.")
            }
            else -> AppWords.text("Charge now sent to the charger")
        }
    }

    /** The plan for this car in one line, or why there is none. */
    public fun plan(lp: Loadpoint, windows: List<Loadpoint.Window>, nowMs: Double, zone: ZoneId): String? {
        if (lp.planPending) return AppWords.text("Updating the plan…")
        if (lp.planOutdated) return AppWords.text("Charging times are unavailable. Your goal is saved.")
        if (!lp.pluggedIn || lp.manualActive || lp.chargingDeclined || lp.charger?.available == false) return null
        if (lp.gridDeferred && lp.schedule != null) return AppWords.text("Waiting for tomorrow's prices. Spare solar can charge meanwhile.")
        val ahead = windows.filter { it.toMs > nowMs }
        val first = ahead.firstOrNull() ?: return if (lp.schedule == null) null else AppWords.text("No charging planned yet.")
        val wh = ahead.mapNotNull { it.energyWh }.fold(0.0) { sum, e -> sum + e }
        val from = AppWords.clock(max(first.fromMs, nowMs), zone)
        val to = AppWords.clock(first.toMs, zone)
        val total = AppWords.energy(if (wh > 0) wh else (lp.planTotalWh ?: 0.0))
        if (ahead.size > 1) {
            return AppWords.format("Charging %1\$@–%2\$@, about %3\$@, and %4\$@ more times.", from, to, total, (ahead.size - 1).toString())
        }
        return AppWords.format("Charging %1\$@–%2\$@, about %3\$@.", from, to, total)
    }

    public fun session(lp: Loadpoint): String? {
        if (!lp.pluggedIn || !(lp.sessionWh >= 50)) return null
        return AppWords.format("%@ this session", AppWords.energy(lp.sessionWh))
    }

    // Will the car be ready?

    public sealed interface Readiness {
        public data object Reached : Readiness

        public data class OnTrack(val targetPct: Double, val byMs: Double) : Readiness

        public data class Short(val reachPct: Double, val targetPct: Double, val byMs: Double) : Readiness
    }

    /**
     * Within this much of the goal the plan counts as making it: a few
     * hundred watt-hours is rounding inside the plan, not a missed morning.
     */
    internal fun onTrackWh(capacityWh: Double): Double = max(300.0, capacityWh * 0.005)

    /**
     * Whether the car reaches its goal, from the plan's own shortfall for
     * it. Null when the box has not said: no goal, a charge-now hold that
     * sets the plan aside, a plan being remade, or no shortfall read yet.
     */
    public fun readiness(lp: Loadpoint, level: Level?, shortfallWh: Double?, nowMs: Double, zone: ZoneId): Readiness? {
        val s = lp.schedule
        if (!lp.pluggedIn || s == null || lp.manualActive || lp.planPending || lp.planOutdated) return null
        if (lp.goalComplete) return Readiness.Reached
        if (shortfallWh == null || !shortfallWh.isFinite()) return null
        val target = if (s.finishAtVehicleLimit) 100.0 else s.socPct
        val by = lp.targetTimeMs?.takeIf { it > nowMs } ?: nextDeadlineMs(s, nowMs, zone)
        val pct = level?.pct
        if (pct != null && pct >= target) return Readiness.Reached
        val capacity = lp.vehicleCapacityWh?.takeIf { it > 0 } ?: 60_000.0
        if (shortfallWh <= onTrackWh(capacity)) return Readiness.OnTrack(targetPct = target, byMs = by)
        val reach = max(level?.pct ?: 0.0, floor(target - shortfallWh / capacity * 100))
        return Readiness.Short(reachPct = reach, targetPct = target, byMs = by)
    }

    public fun readiness(r: Readiness, level: Level?, nowMs: Double, zone: ZoneId): String {
        val main = when (r) {
            Readiness.Reached -> return AppWords.text("Goal reached.")
            is Readiness.OnTrack ->
                AppWords.format("On track: %1\$@ by %2\$@.", AppWords.percent(r.targetPct), AppWords.day(r.byMs, nowMs, zone))
            is Readiness.Short ->
                AppWords.format(
                    "Will not make it: about %1\$@ by %2\$@, not %3\$@.",
                    AppWords.percent(r.reachPct),
                    AppWords.day(r.byMs, nowMs, zone),
                    AppWords.percent(r.targetPct),
                )
        }
        if (level != null && (level.origin == Level.Origin.ASSUMED || level.origin == Level.Origin.UNCONFIRMED)) {
            return main + " " + AppWords.format("Counted from FTW's guess of %@.", AppWords.percent(level.pct))
        }
        return main
    }

    // A command's outcome

    /** One command from the car view, followed from tap to outcome. */
    public data class Step(
        val ask: Ask,
        /** The box said it has the intent (`cmd.ack`). */
        val acked: Boolean = false,
        /**
         * After that, lane 0 showed the car doing what was asked: drawing
         * for Charge now, still for Pause, as the plan says for Back to the
         * plan. Never for a level.
         */
        val measured: Boolean = false,
        /** What the box said happened (`cmd.result`), or why not. */
        val result: Result? = null,
    ) {
        public sealed interface Ask {
            public data class Level(val pct: Double) : Ask

            public data object ChargeNow : Ask

            public data object Pause : Ask

            public data object Resume : Ask

            /** The car's "Only spare solar", on or off. */
            public data class SurplusOnly(val on: Boolean) : Ask

            /** The home battery's help for the car, started or stopped. */
            public data class Boost(val on: Boolean) : Ask

            /** Whether lane 0 can show it done: the car drawing or still. */
            public val measurable: Boolean
                get() = when (this) {
                    ChargeNow, Pause, Resume -> true
                    is Level, is SurplusOnly, is Boost -> false
                }
        }

        public sealed interface Result {
            /** The box did it, and read back what it now holds. */
            public data class Applied(val observed: Double?) : Result

            /** Something else changed it first; the box holds [observed]. */
            public data class Superseded(val observed: Double?) : Result

            /**
             * Taken, not confirmed. Not a failure and not a success; the
             * note says more when the box did.
             */
            public data class Unconfirmed(val note: String?) : Result

            /** Refused, or never arrived. The reason is ready to show. */
            public data class Refused(val reason: String) : Result
        }

        public val settled: Boolean get() = result != null
    }

    /** The receipt under a control: three marks and one sentence. */
    public data class Outcome(
        val sent: Mark,
        val received: Mark,
        val done: Mark,
        val text: String,
        val tone: Tone,
    ) {
        public enum class Mark { DONE, ACTIVE, WAITING, FAILED }

        public enum class Tone {
            WORKING, DONE, WARNING, FAILED;

            /** The one haptic the box's answer plays: none while it works. */
            public val haptic: Haptic?
                get() = when (this) {
                    WORKING -> null
                    DONE -> Haptic.SUCCESS
                    WARNING -> Haptic.WARNING
                    FAILED -> Haptic.ERROR
                }
        }
    }

    public fun outcome(step: Step, lp: Loadpoint?): Outcome {
        val received: Outcome.Mark
        val done: Outcome.Mark
        val tone: Outcome.Tone
        when (step.result) {
            null -> {
                received = if (step.acked) Outcome.Mark.DONE else Outcome.Mark.ACTIVE
                done = if (step.acked) Outcome.Mark.ACTIVE else Outcome.Mark.WAITING
                tone = Outcome.Tone.WORKING
            }
            is Step.Result.Applied -> {
                received = Outcome.Mark.DONE
                done = Outcome.Mark.DONE
                tone = Outcome.Tone.DONE
            }
            is Step.Result.Superseded -> {
                received = Outcome.Mark.DONE
                done = Outcome.Mark.FAILED
                tone = Outcome.Tone.WARNING
            }
            is Step.Result.Unconfirmed -> {
                received = Outcome.Mark.DONE
                done = Outcome.Mark.WAITING
                tone = Outcome.Tone.WARNING
            }
            is Step.Result.Refused -> {
                received = if (step.acked) Outcome.Mark.DONE else Outcome.Mark.FAILED
                done = Outcome.Mark.FAILED
                tone = Outcome.Tone.FAILED
            }
        }
        return Outcome(sent = Outcome.Mark.DONE, received = received, done = done, text = outcomeText(step, lp), tone = tone)
    }

    /**
     * The receipt log for one command: SENT at once, ACCEPTED on the box's
     * `cmd.ack`, MEASURED once lane 0 shows the car doing what was asked,
     * CONFIRMED on `cmd.result`. A refusal, or a change that came first,
     * takes the last slot with the reason. A level, the solar switch and
     * the battery have no MEASURED.
     */
    public fun receipt(step: Step, lp: Loadpoint?): ReceiptLog {
        var r = ReceiptLog(accepted = step.acked, measured = step.measured)
        if (!step.ask.measurable) r = r.copy(slots = listOf(ReceiptLog.Slot.SENT, ReceiptLog.Slot.ACCEPTED, ReceiptLog.Slot.CONFIRMED))
        when (val result = step.result) {
            is Step.Result.Applied -> r = r.copy(confirmed = true)
            is Step.Result.Refused -> r = r.copy(refused = result.reason)
            is Step.Result.Superseded -> r = r.copy(refused = outcomeText(step, lp))
            is Step.Result.Unconfirmed, null -> {}
        }
        return r
    }

    internal fun outcomeText(step: Step, lp: Loadpoint?): String {
        val result = step.result
        if (result is Step.Result.Refused) return result.reason
        return when (val ask = step.ask) {
            is Step.Ask.SurplusOnly, is Step.Ask.Boost -> ChargeText.outcomeText(step, lp)
            is Step.Ask.Level -> {
                val pct = AppWords.percent(ask.pct)
                when (result) {
                    null -> AppWords.format(if (step.acked) "FTW received %@." else "Sending %@ to FTW…", pct)
                    is Step.Result.Applied -> AppWords.format("FTW now plans from %@.", AppWords.percent(result.observed?.let { it * 100 } ?: ask.pct))
                    is Step.Result.Superseded ->
                        AppWords.format("FTW kept %@. A newer level came first.", result.observed?.let { AppWords.percent(it * 100) } ?: "—")
                    is Step.Result.Unconfirmed -> result.note ?: AppWords.format("FTW received %@ but has not confirmed it yet.", pct)
                    is Step.Result.Refused -> ""
                }
            }
            Step.Ask.ChargeNow, Step.Ask.Pause, Step.Ask.Resume -> when (result) {
                null -> {
                    if (step.acked) return AppWords.text("FTW received it.")
                    when (ask) {
                        Step.Ask.Pause -> AppWords.text("Sending Pause…")
                        Step.Ask.Resume -> AppWords.text("Sending Back to the plan…")
                        else -> AppWords.text("Sending Charge now…")
                    }
                }
                is Step.Result.Superseded -> AppWords.text("Something else changed charging first. Try again.")
                is Step.Result.Unconfirmed -> result.note ?: AppWords.text("FTW received it but has not confirmed the result yet.")
                is Step.Result.Applied -> when (ask) {
                    Step.Ask.Resume -> AppWords.text("Back to the plan. FTW decides when to charge.")
                    Step.Ask.Pause -> {
                        if (lp != null && lp.manualActive && lp.powerW >= 100) {
                            AppWords.text("Pause sent. Waiting for the charger to stop.")
                        } else {
                            AppWords.text("Paused. The car will not charge until you choose.")
                        }
                    }
                    else -> {
                        // The box holds the charge now; the charger's own
                        // account says whether the car takes it.
                        if (lp == null || !lp.manualActive || isPaused(lp)) return AppWords.text("FTW started charging. Waiting for the car to draw power.")
                        if (lp.powerW >= 100) {
                            val charging = AppWords.format("Charging at %@", AppWords.power(lp.powerW))
                            // With a time the plan takes over by itself, and
                            // the page says when.
                            return if (lp.manual?.expiresAtMs == null) AppWords.format("%@. The plan waits until you go back to it.", charging) else "$charging."
                        }
                        when (lp.manual?.state) {
                            "not_drawing", "stalled", "limited", "unavailable" -> manualStatus(lp)
                            else -> AppWords.text("FTW started charging. Waiting for the car to draw power.")
                        }
                    }
                }
                is Step.Result.Refused -> ""
            }
        }
    }

    /** Why a command did not happen, from the box's stable code. */
    public fun refusal(r: CmdResult): String {
        if (r.state == CmdResult.State.EXPIRED) return AppWords.text("That took too long to reach FTW. Try again.")
        return when (r.errorCode) {
            "E_UNAVAILABLE" -> when (r.errorArgs["reason"]?.string) {
                "unplugged" -> AppWords.text("Plug the car in first. FTW takes a level only while the car is plugged in.")
                "persistence_unconfirmed" -> AppWords.text("FTW received it but could not save it for a restart.")
                else -> AppWords.text("FTW cannot reach the charger right now. Try again shortly.")
            }
            "E_PRECONDITION", "E_CONFLICT" -> AppWords.text("Something changed at home while this was sending. Try again.")
            "E_SCOPE_DENIED", "E_GRANT_REVOKED" -> AppWords.text("Only the home's owner can control charging.")
            "E_CMD_EXPIRED" -> AppWords.text("That took too long to reach FTW. Try again.")
            "E_BOOTING" -> AppWords.text("FTW is starting. Give it a minute.")
            "E_UNKNOWN_OP" -> AppWords.text("Your box cannot do this yet. It may need an update.")
            else -> AppWords.text("That did not go through. Try again.")
        }
    }

    /** Why a command never reached an answer. */
    public fun failure(error: Throwable): String {
        if (error is CommandError) {
            return if (error.code == "E_NO_ACK") AppWords.text("Did not reach FTW. Try again.") else AppWords.text("That did not go through. Try again.")
        }
        if (error is SessionError) return AppWords.text("Not connected to FTW right now. Try again when the connection is back.")
        return AppWords.text("That did not go through. Try again.")
    }

    // Charge now, in amps

    public data class Current(
        val minA: Int,
        val maxA: Int,
        val wattsPerAmp: Double,
        val phases: Int,
    )

    /**
     * The range, with the box page's fallbacks: three phases at 230 V, 6 to
     * 16 A when no floor or ceiling was reported.
     */
    public fun current(lp: Loadpoint): Current {
        val phases = lp.phases?.takeIf { it > 0 } ?: 3.0
        val volts = lp.voltageV?.takeIf { it > 0 } ?: 230.0
        val perAmp = phases * volts

        fun toA(w: Double?): Int {
            if (w == null || !(w > 0)) return 0
            return (w / perAmp).rounded().toInt()
        }
        val minA = max(1, if (toA(lp.minChargeW) == 0) 6 else toA(lp.minChargeW))
        var maxA = if (toA(lp.maxChargeW) == 0) 16 else toA(lp.maxChargeW)
        if (maxA <= minA) maxA = minA + 1
        return Current(minA = minA, maxA = maxA, wattsPerAmp = perAmp, phases = phases.toInt())
    }

    /** Watts for a current, never above the ceiling the box declared. */
    public fun watts(lp: Loadpoint, amps: Int): Double {
        val w = (amps.toDouble() * current(lp).wattsPerAmp).rounded()
        val cap = lp.maxChargeW
        if (cap != null && cap > 0) return min(w, cap)
        return w
    }

    public fun amps(lp: Loadpoint, watts: Double): Int = (watts / current(lp).wattsPerAmp).rounded().toInt()

    /** "16 A · 11.0 kW". */
    public fun readout(lp: Loadpoint, amps: Int): String = "$amps A · ${PowerFormat.fixed(watts(lp, amps) / 1000, 1)} kW"
}

// The home file's required fields, as JSONDecoder's `decode` reads them.

private fun JsonObject.text(key: String): String = optString(key) ?: throw JsonShape("$key is missing")

private fun JsonObject.flag(key: String): Boolean = optBool(key) ?: throw JsonShape("$key is missing")

private fun JsonObject.real(key: String): Double = optDouble(key) ?: throw JsonShape("$key is missing")

/** Swift's Int, within Kotlin's. */
private fun JsonObject.whole(key: String): Int {
    val v = optLong(key) ?: throw JsonShape("$key is missing")
    if (v !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("$key is past an Int")
    return v.toInt()
}
