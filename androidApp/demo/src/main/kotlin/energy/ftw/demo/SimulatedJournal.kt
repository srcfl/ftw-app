package energy.ftw.demo

import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.math.max

/**
 * The demo box's control journal, GET /api/control/journal: one morning as
 * the owner's box kept it on 8 Nov 2026. The box restarts at 05:52 and
 * holds dispatch for 3 s until its meter reads again; from 06:14 to 06:29
 * FTW asks the battery for 4.2 kW of charge and it takes 1.2 kW, so the
 * quarter from 06:15 falls behind the plan and the box sends a notice;
 * at 08:02 the charger goes quiet for seven minutes. The night before,
 * FTW charges the battery at 5 kW from the grid; the inverter holds grid
 * import at 4.3 kW, so the battery takes 3.6 kW, which Core knows as its
 * usual limit (srcfl/ftw#2068), and at 03:12 the inverter sits on standby
 * for six minutes. The morning is today's once it has passed, else
 * yesterday's.
 */
internal fun SimulatedBox.journalJSON(nowMs: Double, query: Map<String, String>): JsonElement {
    val zone = house.timeZone
    val now = instant(nowMs)
    var day = now.atZone(zone).toLocalDate()
    fun at(h: Int, m: Int, s: Double = 0.0): Double = day.atTime(h, m).atZone(zone).toInstant().ms() + s * 1000
    if (nowMs < at(8, 30)) day = day.minusDays(1)
    val mode = house.modeKey

    fun battery(actual: Double, atMs: Double): JsonElement = obj(
        "driver" to str("sungrow"), "kind" to str("battery"), "mode" to str(mode), "status" to str("not_following"), "reason" to str("power_below_target"),
        "severity" to str("warning"), "evidence" to str("measured"), "readings_fresh" to flag(true), "requested_w" to num(4200), "sent_w" to num(4200),
        "readback_w" to num(4200), "actual_w" to num(actual), "battery_soc" to num(0.41), "tolerance_w" to num(150),
        "command_at_ms" to num(atMs - 4_000), "observed_at_ms" to num(atMs - 1_000), "site_confirmation" to str("no_clear_change"),
    )

    fun power(min: Double, max: Double, mean: Double, n: Double): JsonElement =
        obj("min" to num(min), "max" to num(max), "mean" to num(mean), "n" to num(n))

    fun span(
        id: Int,
        subject: String,
        driver: String = "",
        kind: String,
        status: String,
        reason: String = "",
        severity: String,
        from: Double,
        to: Double?,
        requested: JsonElement = JsonNull,
        actual: JsonElement = JsonNull,
        first: JsonElement? = null,
        last: JsonElement? = null,
    ): JsonElement {
        // A span that still holds has no end; its numbers run to now.
        val end = to ?: nowMs
        var j: JsonElement = obj(
            "id" to num(id.toDouble()), "subject" to str(subject), "kind" to str(kind), "status" to str(status),
            "severity" to str(severity), "mode" to str(mode), "start_ms" to num(from), "end_ms" to (to?.let { num(it) } ?: JsonNull),
            "updated_ms" to num(end), "duration_s" to num((end - from) / 1000), "samples" to num(max(1.0, ((end - from) / 5_000).rounded())),
            "requested_w" to requested, "actual_w" to actual,
        )
        if (driver.isNotEmpty()) j = j.setting("driver", str(driver))
        if (reason.isNotEmpty()) j = j.setting("reason", str(reason))
        if (first != null) j = j.setting("first", first)
        if (last != null) j = j.setting("last", last)
        return j
    }

    // The night's grid charge, held at the inverter's import limit.
    fun night(limit: DemoBatteryLimit, atMs: Double): JsonElement =
        limit.row(battery(0.0, atMs = atMs), nowMs = atMs, sinceMs = atMs - 14 * 86_400_000.0)

    val charge = at(1, 0)
    val standby = at(3, 12, 20.0)
    val woke = at(3, 18, 5.0)
    val charged = at(4, 40)
    val restart = at(5, 52, 10.0)
    val lowStart = at(6, 14, 5.0)
    val lowEnd = at(6, 29, 40.0)
    val quiet = at(8, 2, 30.0)
    val back = at(8, 9, 10.0)
    val charger = obj(
        "status" to str("offline"), "consecutive_errors" to num(40), "last_success_ms" to num(quiet - 30_000),
        "last_error" to str("no answer from the charger"),
    )
    var spans = listOf(
        span(
            10, "battery:sungrow", driver = "sungrow", kind = "battery", status = "following", reason = "plan", severity = "info",
            from = lowEnd, to = null, requested = power(-1800.0, 2400.0, 300.0, 400.0), actual = power(-1790.0, 2390.0, 296.0, 400.0),
        ),
        span(
            9, "source:easee", driver = "easee", kind = "source", status = "offline", reason = "telemetry_stale", severity = "warning",
            from = quiet, to = back, first = charger, last = charger,
        ),
        // The charger's control row says the same in the same minutes.
        span(8, "ev:easee", driver = "easee", kind = "ev", status = "no_contact", reason = "telemetry_stale", severity = "warning", from = quiet, to = back),
        span(
            7, "slot:battery", kind = "slot", status = "under_delivered", severity = "warning", from = at(6, 15), to = at(6, 30),
            requested = power(4200.0, 4200.0, 4200.0, 1.0), actual = power(1260.0, 1260.0, 1260.0, 1.0),
            first = obj("planned_wh" to num(1050), "actual_wh" to num(315), "ratio" to num(0.3), "replans" to num(0)),
        ),
        span(
            6, "battery:sungrow", driver = "sungrow", kind = "battery", status = "not_following", reason = "power_below_target", severity = "warning",
            from = lowStart, to = lowEnd, requested = power(4200.0, 4200.0, 4200.0, 187.0), actual = power(1090.0, 1350.0, 1200.0, 187.0),
            first = battery(1240.0, atMs = lowStart), last = battery(1160.0, atMs = lowEnd),
        ),
        span(
            5, "slot:battery", kind = "slot", status = "on_target", severity = "info", from = at(6, 0), to = at(6, 15),
            first = obj("planned_wh" to num(1050), "actual_wh" to num(1000), "ratio" to num(0.95), "replans" to num(0)),
        ),
        span(
            4, "battery:sungrow", driver = "sungrow", kind = "battery", status = "following", reason = "plan", severity = "info",
            from = restart + 15_000, to = lowStart, requested = power(0.0, 4200.0, 3100.0, 240.0), actual = power(0.0, 4190.0, 3080.0, 240.0),
        ),
        span(3, "site:dispatch", kind = "dispatch", status = "free", severity = "info", from = restart + 3_000, to = null),
        span(
            2, "battery:sungrow", driver = "sungrow", kind = "battery", status = "not_controlled", reason = "site_meter_stale", severity = "warning",
            from = restart, to = restart + 3_000,
        ),
        span(1, "site:dispatch", kind = "dispatch", status = "blocked", reason = "site_meter_stale", severity = "warning", from = restart, to = restart + 3_000),
        span(
            13, "battery:sungrow", driver = "sungrow", kind = "battery", status = "limited", reason = "learned_limit", severity = "info",
            from = woke, to = charged, requested = power(5000.0, 5000.0, 5000.0, 1003.0), actual = power(3380.0, 3790.0, 3610.0, 1003.0),
            first = night(DemoBatteryLimit.LEARNED, atMs = woke), last = night(DemoBatteryLimit.LEARNED, atMs = charged),
        ),
        span(
            12, "battery:sungrow", driver = "sungrow", kind = "battery", status = "not_following", reason = "device_standby", severity = "warning",
            from = standby, to = woke, requested = power(5000.0, 5000.0, 5000.0, 70.0), actual = power(0.0, 0.0, 0.0, 70.0),
            first = night(DemoBatteryLimit.STANDBY, atMs = standby), last = night(DemoBatteryLimit.STANDBY, atMs = woke),
        ),
        span(
            11, "battery:sungrow", driver = "sungrow", kind = "battery", status = "limited", reason = "learned_limit", severity = "info",
            from = charge, to = standby, requested = power(5000.0, 5000.0, 5000.0, 1336.0), actual = power(3350.0, 3800.0, 3600.0, 1336.0),
            first = night(DemoBatteryLimit.LEARNED, atMs = charge), last = night(DemoBatteryLimit.LEARNED, atMs = standby),
        ),
    )
    val since = query["since"]?.toDoubleOrNull() ?: (nowMs - 86_400_000)
    val until = query["until"]?.toDoubleOrNull() ?: nowMs
    val wanted: Set<String>? = if (query["severity"] == "warning") setOf("warning", "alarm") else null
    spans = spans.filter { s ->
        val start = s["start_ms"]?.number ?: 0.0
        val end = s["end_ms"]?.number ?: nowMs
        start <= until && end >= since && (wanted?.contains(s["severity"]?.string ?: "") ?: true)
    }
    val notices = listOf(
        obj(
            "id" to num(31), "ts_ms" to num(lowStart + 600_000), "event_type" to str("control.not_following"), "driver" to str("sungrow"),
            "title" to str("sungrow is not following FTW"), "body" to str("Asked for 4.2 kW charge for 10 minutes; it delivers 1.2 kW."),
            "priority" to num(4), "status" to str("sent"),
        ),
    ).filter { (it["ts_ms"]?.number ?: 0.0) >= since && (it["ts_ms"]?.number ?: 0.0) <= until }
    return obj(
        "since_ms" to num(since), "until_ms" to num(until), "spans" to arr(spans), "more" to flag(false),
        "notifications" to arr(notices), "notifications_more" to flag(false),
    )
}

/**
 * Core's verdicts for a battery that gives less than ordered
 * (srcfl/ftw#2068), as the owner's box met them: the inverter holds grid
 * import at 4.3 kW while FTW charges at 5 kW, which Core learned as the
 * battery's usual limit; the battery reports it can discharge only 3.2 kW;
 * the inverter sits on standby. [SimulatedBox.batteryLimit], or
 * [DemoOptions.batteryLimit] (`-FTWDemoBatteryLimit` on iPhone), puts one
 * on the demo's battery.
 */
public enum class DemoBatteryLimit(public val raw: String) {
    LEARNED("learned"),
    REPORTED("reported"),
    STANDBY("standby"),
    ;

    /**
     * A battery's control feedback row with this verdict, Core's fields
     * and numbers. [sinceMs] is when Core first saw a learned limit.
     */
    internal fun row(sungrow: JsonElement, nowMs: Double, sinceMs: Double): JsonElement {
        val base = sungrow.setting("evidence", str("measured")).setting("readings_fresh", flag(true)).setting("site_confirmation", str("no_clear_change"))
            .setting("command_at_ms", num(nowMs - 4_000)).setting("observed_at_ms", num(nowMs - 1_000))
        fun asked(w: Double, got: Double): JsonElement =
            base.setting("requested_w", num(w)).setting("sent_w", num(w)).setting("readback_w", num(w)).setting("actual_w", num(got))
        return when (this) {
            LEARNED -> asked(5000.0, 3600.0).setting("status", str("limited")).setting("reason", str("learned_limit")).setting("severity", str("info"))
                .setting("limit_source", str("learned")).setting("limit_kind", str("grid_import")).setting("limit_w", num(4316)).setting("limit_room_w", num(3610))
                .setting("limit_seen", num(14)).setting("limit_since_ms", num(sinceMs))
            REPORTED -> asked(-5000.0, -3150.0).setting("status", str("limited")).setting("reason", str("battery_limit")).setting("severity", str("info"))
                .setting("limit_source", str("device")).setting("limit_kind", str("battery_reported")).setting("limit_w", num(3200))
            STANDBY -> asked(5000.0, 0.0).setting("status", str("not_following")).setting("reason", str("device_standby")).setting("severity", str("warning"))
        }
    }

    public companion object {
        /** The verdict by its raw value, as the launch extra names it. */
        public fun of(raw: String): DemoBatteryLimit? = entries.firstOrNull { it.raw == raw }
    }
}
