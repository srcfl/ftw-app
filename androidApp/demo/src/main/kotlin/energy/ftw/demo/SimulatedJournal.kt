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
 * at 08:02 the charger goes quiet for seven minutes. The morning is today's
 * once it has passed, else yesterday's.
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
