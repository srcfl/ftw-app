package energy.ftw.demo

import energy.ftw.kit.support.ManualScheduler
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The demo box answers `GET /api/energy/daily` as Core does: the last N
 * days, or a calendar month by name, each day from its own midnight, with
 * its coverage and a missing flow as null. The twin of
 * SimulatedDaysTests.swift; both hold the same facts.
 */
class SimulatedDaysTests {
    /** 28 October 2026, 12:00 in Stockholm: the week the clocks went back. */
    private val now = 1_793_185_200_000.0

    private fun box() = SimulatedBox(ManualScheduler(now), SimulatedHouse(ZoneId.of("Europe/Stockholm")))

    private fun days(answer: Pair<Int, JsonElement>): List<JsonElement> = answer.second["days"]?.array ?: emptyList()

    @Test
    fun theDailyLedgerAnswersDaysAndMonths() {
        val b = box()
        val week = days(b.dailyEnergy(mapOf("days" to "7"), now))
        assertEquals(
            listOf("2026-10-22", "2026-10-23", "2026-10-24", "2026-10-25", "2026-10-26", "2026-10-27", "2026-10-28"),
            week.mapNotNull { it["day"]?.string },
        )
        assertEquals(25 * 3_600_000.0, week[3]["period_ms"]?.number)
        assertEquals(12 * 3_600_000.0, week[6]["period_ms"]?.number)
        assertEquals(12 * 3_600_000.0, week[6]["coverage_ms"]?.number)
        assertEquals("Europe/Stockholm", b.dailyEnergy(emptyMap(), now).second["tz"]?.string)

        // This month so far, and a month that is over whole.
        assertEquals(28, days(b.dailyEnergy(mapOf("month" to "2026-10"), now)).size)
        val september = days(b.dailyEnergy(mapOf("month" to "2026-09"), now))
        assertEquals(30, september.size)
        assertEquals("2026-09-01", september.first()["day"]?.string)
        assertTrue(september.all { it["period_ms"]?.number == 86_400_000.0 })

        // Nine days back has gaps; 23 days back lacks the sun.
        val october = days(b.dailyEnergy(mapOf("month" to "2026-10"), now))
        assertEquals((0.7 * 86_400_000).roundToLong().toDouble(), october[18]["coverage_ms"]?.number)
        assertEquals(JsonNull, october[4]["pv_wh"])
        assertEquals("incomplete", october[4]["history_quality"]?.string)
        assertNotNull(october[4]["load_wh"]?.number)

        // Before the demo home's FTW came in, the box holds nothing.
        val july = days(b.dailyEnergy(mapOf("month" to "2026-07"), now))
        assertEquals(31, july.size)
        assertTrue(july.all { it["load_wh"] == JsonNull && it["coverage_ms"]?.number == 0.0 })

        assertEquals(400, b.dailyEnergy(mapOf("month" to "2026-11"), now).first)

        // A box from before Core 0.164 reads no month.
        b.readsMonths = false
        assertEquals("2026-10-28", days(b.dailyEnergy(mapOf("month" to "2026-09"), now)).last()["day"]?.string)
        assertEquals(7, days(b.dailyEnergy(mapOf("month" to "2026-09"), now)).size)
    }

    /**
     * Today, and every day the tiles cover, comes from the tiles' own
     * buckets: the house without the car, as Core's consumer use and its
     * daily `load_wh` both are.
     */
    @Test
    fun theDaysTheTilesCoverComeFromTheirBuckets() {
        val b = box()
        val today = days(b.dailyEnergy(mapOf("days" to "1"), now)).first()
        val midnight = Instant.ofEpochMilli(now.toLong()).atZone(ZoneId.of("Europe/Stockholm")).toLocalDate()
            .atStartOfDay(ZoneId.of("Europe/Stockholm")).toInstant().toEpochMilli().toDouble()
        var load = 0.0
        var t = midnight
        while (t + 300_000 <= now) {
            val x = b.house.bucket(t, now)
            if (x != null) load += max(0.0, x.load.rounded()) / 12
            t += 300_000
        }
        assertTrue(abs((today["load_wh"]?.number ?: -1.0) - load) < 0.001)
        // 02:00, the car charging: the house's load holds none of it.
        val night = assertNotNull(b.house.bucket(midnight + 2 * 3_600_000, now))
        assertTrue(night.ev > 0)
        assertTrue(night.load < night.ev)
    }

    /** The car's ledger in buckets of the asked length from `since`. */
    @Test
    fun theCarsLedgerKeepsTheAskedBucket() {
        val b = box()
        val since = now - 12 * 3_600_000 - 2 * 86_400_000
        val rows = b.carEnergyRows(sinceMs = since, untilMs = now, bucketMs = bucketMs("1440m"))
        assertTrue(rows.isNotEmpty())
        assertTrue(
            rows.all { r ->
                val start = r["bucket_start_ms"]?.number ?: -1.0
                start in listOf(since, since + 86_400_000, since + 2 * 86_400_000) && r["bucket_len_ms"]?.number == 86_400_000.0
            },
        )
        assertEquals(3_600_000.0, bucketMs("1h"))
        assertEquals(25 * 3_600_000.0, bucketMs("25h"))
        assertEquals(3_600_000.0, bucketMs(null))
    }
}
