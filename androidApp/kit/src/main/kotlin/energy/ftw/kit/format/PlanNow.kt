package energy.ftw.kit.format

import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

/**
 * Whether the batteries do what the plan meant for this quarter, from
 * `plan_now` in GET /api/status. Core decides it and names the cause; this
 * only words it, as the box's web/control-feedback.js does. Watts follow the
 * site convention: charge and load positive, solar negative.
 */
public data class PlanNow(
    val status: String,
    val why: String = "",
    val deviceReason: String = "",
    /** When a change under way takes effect, by the box's clock. */
    val settlesAtMs: Double? = null,
    val batteryW: Double,
    val plannedBatteryW: Double,
    val pvW: Double? = null,
    val plannedPVW: Double? = null,
    val loadW: Double? = null,
    val plannedLoadW: Double? = null,
    val evW: Double? = null,
    val plannedEVW: Double? = null,
) {
    public val isOffPlan: Boolean get() = status == "off_plan"

    public data class Words(
        /** "Discharging 1.2 kW" */
        val now: String,
        /** "Now: discharging 1.2 kW" */
        val nowLine: String,
        /** "The plan said: charge 2.6 kW" */
        val plan: String,
        /** "The sun gives 1.4 kW; the forecast said 3.8 kW." */
        val why: String,
        /** "The battery covers the home, so you buy less."; empty when there is nothing to add. */
        val then: String,
    ) {
        /** For the line under the plan's strip. */
        public val sentence: String get() = "$now. $plan. $why"

        /** [sentence] one clause shorter each, for a narrow screen. */
        public val shorter: List<String>
            get() = listOf("$now. $plan.", ControlWords.format("%@, not as planned.", now))
    }

    /** Null while the batteries follow the plan. */
    public val words: Words?
        get() {
            if (!isOffPlan) return null
            val w = ControlWords
            fun doing(watts: Double, charge: String, discharge: String, rest: String): String {
                if (abs(watts) < 100) return w.text(rest)
                return w.format(if (watts > 0) charge else discharge, ControlFeedback.power(watts))
            }
            val now = doing(batteryW, "charging %@", "discharging %@", "idle")
            return Words(
                now = ControlFeedback.capital(now),
                nowLine = w.format("Now: %@", now),
                plan = doing(plannedBatteryW, "The plan said: charge %@", "The plan said: discharge %@", "The plan said: rest"),
                why = whyLine,
                then = thenLine,
            )
        }

    private val whyLine: String
        get() {
            val w = ControlWords
            fun pair(en: String, actual: Double?, planned: Double?): String {
                if (actual == null || planned == null) return w.text("FTW follows what the home and the sun do now, not the forecast.")
                return w.format(en, ControlFeedback.power(actual), ControlFeedback.power(planned))
            }
            return when (why) {
                "less_solar", "more_solar" -> pair("The sun gives %@; the forecast said %@.", pvW, plannedPVW)
                "more_home", "less_home" -> pair("The home uses %@; the forecast said %@.", loadW, plannedLoadW)
                "more_car", "less_car" -> pair("The car takes %@; the plan said %@.", evW, plannedEVW)
                "manual" -> w.text("You are holding the battery by hand.")
                "device" -> {
                    val title = ControlFeedback.reasonTitles[deviceReason] ?: return w.text("The battery cannot follow the plan right now.")
                    w.text(title) + "."
                }
                else -> w.text("FTW follows what the home and the sun do now, not the forecast.")
            }
        }

    private val thenLine: String
        get() {
            val w = ControlWords
            if (why !in listOf("less_solar", "more_solar", "more_home", "less_home", "more_car", "less_car")) return ""
            if (batteryW <= -100) {
                return w.text(
                    if (plannedBatteryW > -100 || abs(batteryW) > abs(plannedBatteryW)) {
                        "The battery covers the home, so you buy less."
                    } else {
                        "The battery gives only what the home needs."
                    },
                )
            }
            if (batteryW >= 100) return w.text("The battery charges with what is left over.")
            return w.text(if (plannedBatteryW > 0) "Nothing is left over to charge with." else "The battery rests.")
        }

    public companion object {
        /**
         * What a status document says; null on a box that does not compare,
         * or when no plan steers the batteries. Swift's failable
         * `init(status:)`.
         */
        public fun from(status: JsonElement?): PlanNow? {
            val j = status?.get("plan_now") ?: return null
            val s = j["status"]?.string ?: return null
            val battery = j["battery_w"]?.number ?: return null
            val planned = j["planned_battery_w"]?.number ?: return null
            return PlanNow(
                status = s,
                why = j["why"]?.string ?: "",
                deviceReason = j["device_reason"]?.string ?: "",
                settlesAtMs = j["settles_at_ms"]?.number?.takeIf { it > 0 },
                batteryW = battery,
                plannedBatteryW = planned,
                pvW = j["pv_w"]?.number,
                plannedPVW = j["planned_pv_w"]?.number,
                loadW = j["load_w"]?.number,
                plannedLoadW = j["planned_load_w"]?.number,
                evW = j["ev_w"]?.number,
                plannedEVW = j["planned_ev_w"]?.number,
            )
        }
    }
}
