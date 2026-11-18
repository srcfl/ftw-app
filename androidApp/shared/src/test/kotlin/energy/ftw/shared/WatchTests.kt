package energy.ftw.shared

import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The fixtures of FTWSharedTests/WatchTests.swift, which `PlanDialTests`
 * reads: Stockholm's clock, 14 October 2026 a Wednesday. The watch's own
 * tests come with the watch port and belong in this class.
 */
class WatchTests {
    private val zoneId: ZoneId = ZoneId.of(ZONE)

    fun at(day: Int, hour: Int, minute: Int = 0): Double =
        ZonedDateTime.of(2026, 10, day, 0, 0, 0, 0, zoneId).plusHours(hour.toLong()).plusMinutes(minute.toLong()).toInstant().toEpochMilli().toDouble()

    /** Today and tomorrow in quarters: 30 öre from 02 to 04 each night, 160 from 17 to 21, 70 otherwise. */
    fun prices(days: Int = 2): PriceEntry {
        val start = at(14, 0)
        val slots = (0 until 96 * days).map { i ->
            val t = start + i * QUARTER
            val h = ZoneClock.of(zoneId).zoned(t).hour
            val p = if (h == 2 || h == 3) 30.0 else if (h >= 17 && h < 21) 160.0 else 70.0
            PriceSlot(startMs = t, durationMs = QUARTER, spotMinor = p - 20, totalMinor = p)
        }
        return PriceEntry(fromMs = start, prices = Prices(zone = "SE3", currency = "SEK", slots = slots, stale = false), timeZone = ZONE)
    }

    /** The battery stores 22:00–23:30 and gives power 17:00–19:00; the car charges 01:00–04:45 toward 80 %. */
    fun plan(): PlanEntry {
        val start = at(14, 12)
        val battery = (0 until 96).map { i ->
            val t = start + i * QUARTER
            val local = ZoneClock.of(zoneId).zoned(t)
            val h = local.hour
            val m = local.minute
            val w = if (h == 22 || (h == 23 && m < 30)) 3_000.0 else if (h >= 17 && h < 19) -2_000.0 else 40.0
            PlanEntry.Slot(startMs = t, durationMs = QUARTER, batteryW = w, reason = "test")
        }
        return PlanEntry(
            battery = battery,
            charges = listOf(PlanEntry.Charge(loadpointID = "lp1", fromMs = at(15, 1), toMs = at(15, 4, 45), energyWh = 20_000.0, targetPct = 80.0)),
            prices = emptyList(),
            currency = "SEK",
            boxStale = false,
            timeZone = ZONE,
        )
    }

    companion object {
        const val QUARTER: Double = 900_000.0
        const val HOUR: Double = 3_600_000.0
        const val ZONE: String = "Europe/Stockholm"
    }
}
