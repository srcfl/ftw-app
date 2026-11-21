package energy.ftw.demo

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.min

// The demo box's days, as Core's `GET /api/energy/daily` gives them:
// `?days=N` ending today, or `?month=YYYY-MM` for a calendar month, each
// day from its own midnight on the household's clock. The demo home's FTW
// came in `RECORDED_DAYS` ago: before that the box holds nothing. One day
// has gaps and one lacks the sun, so History has both to say.

internal const val RECORDED_DAYS: Int = 75

/** Days back from today with something to say. */
internal const val DAY_WITH_GAPS: Int = 9
internal const val DAY_WITHOUT_SUN: Int = 23

internal fun SimulatedBox.dailyEnergy(query: Map<String, String>, nowMs: Double): Pair<Int, JsonElement> {
    val zone = house.timeZone
    val today = Instant.ofEpochMilli(nowMs.toLong()).atZone(zone).toLocalDate()
    val first: LocalDate
    val count: Int
    val raw = query["month"]
    if (readsMonths && raw != null) {
        val month = Regex("""(\d{4})-(\d{2})""").matchEntire(raw)?.let {
            runCatching { YearMonth.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.getOrNull()
        } ?: return 400 to obj("error" to str("month must be YYYY-MM"))
        val start = month.atDay(1)
        if (start.isAfter(today)) return 400 to obj("error" to str("month cannot be in the future"))
        first = start
        count = if (month == YearMonth.from(today)) today.dayOfMonth else month.lengthOfMonth()
    } else {
        count = ((query["days"] ?: "7").toIntOrNull() ?: 7).coerceIn(1, 90)
        first = today.minusDays((count - 1).toLong())
    }
    val rows = (0 until count).map { i ->
        val day = first.plusDays(i.toLong())
        val startMs = day.atStartOfDay(zone).toInstant().toEpochMilli().toDouble()
        val endMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli().toDouble()
        val offset = ChronoUnit.DAYS.between(day, today).toInt()
        dayRow(house.localDay(startMs), offset, min(nowMs, endMs) - startMs, nowMs)
    }
    return 200 to obj("days" to arr(rows), "tz" to str(zone.id))
}

private fun SimulatedBox.dayRow(day: String, offset: Int, periodMs: Double, nowMs: Double): JsonElement {
    if (offset > RECORDED_DAYS) {
        return obj(
            "day" to str(day), "coverage_ms" to num(0), "period_ms" to num(periodMs), "history_quality" to str("incomplete"),
            "load_wh" to JsonNull, "pv_wh" to JsonNull, "import_wh" to JsonNull, "export_wh" to JsonNull,
            "bat_charged_wh" to JsonNull, "bat_discharged_wh" to JsonNull,
        )
    }
    val l = house.ledger(dayOffset = offset, nowMs = nowMs)
    val sunless = offset == DAY_WITHOUT_SUN
    return obj(
        "day" to str(day),
        "coverage_ms" to num(if (offset == DAY_WITH_GAPS) (periodMs * 0.7).rounded() else periodMs),
        "period_ms" to num(periodMs),
        "history_quality" to str(if (sunless) "incomplete" else "complete"),
        "load_wh" to num(l.load), "pv_wh" to if (sunless) JsonNull else num(l.pv), "import_wh" to num(l.imp),
        "export_wh" to num(l.exp), "bat_charged_wh" to num(l.charged), "bat_discharged_wh" to num(l.discharged),
    )
}

/** Core's bucket: "1h", "24h", "1440m". */
internal fun bucketMs(raw: String?): Double {
    val n = raw?.dropLast(1)?.toDoubleOrNull()
    if (raw == null || n == null || n <= 0) return 3_600_000.0
    return when (raw.last()) {
        'm' -> n * 60_000
        'h' -> n * 3_600_000
        'd' -> n * 86_400_000
        else -> 3_600_000.0
    }
}
