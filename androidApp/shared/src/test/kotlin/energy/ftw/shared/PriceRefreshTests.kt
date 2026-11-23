package energy.ftw.shared

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * When the app asks the system to wake it for tomorrow's prices. Ported
 * from FTWSharedTests/PriceRefreshTests.swift; Swift's calendar is its zone.
 */
class PriceRefreshTests {
    private val zone: ZoneId = ZoneId.of("Europe/Stockholm")

    private fun at(day: Int, hour: Int, minute: Int = 0): Double =
        ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli().toDouble()

    @Test
    fun beforeTheMarketPublishesItWaitsForFivePastOne() {
        assertEquals(at(12, 13, 5), PriceRefresh.next(afterMs = at(12, 8), pricesEndMs = at(13, 0), zone = zone))
    }

    @Test
    fun withTomorrowInHandTheNextIsTomorrows() {
        assertEquals(at(13, 13, 5), PriceRefresh.next(afterMs = at(12, 13, 20), pricesEndMs = at(14, 0), zone = zone))
    }

    /**
     * The box asks the market once an hour, so at 13:05 it may not have
     * tomorrow yet. Ask again in half an hour, until the evening.
     */
    @Test
    fun withoutTomorrowItAsksAgainSoon() {
        assertEquals(at(12, 13, 40), PriceRefresh.next(afterMs = at(12, 13, 10), pricesEndMs = at(13, 0), zone = zone))
        assertEquals(at(12, 13, 40), PriceRefresh.next(afterMs = at(12, 13, 10), pricesEndMs = null, zone = zone))
        assertEquals(at(13, 13, 5), PriceRefresh.next(afterMs = at(12, 19, 50), pricesEndMs = at(13, 0), zone = zone))
    }

    /** 13:05 on the household's clock, also across the night the clocks go back. */
    @Test
    fun fivePastOneIsWallClockAcrossTheClockChange() {
        val next = PriceRefresh.next(afterMs = at(24, 14), pricesEndMs = at(26, 0), zone = zone)
        assertEquals(at(25, 13, 5), next)
        assertEquals(25 * 3_600_000.0, next - at(24, 13, 5))
    }

    /**
     * The plan changes every quarter, so the app asks to be woken every
     * half hour for it, and sooner when the prices are due first.
     */
    @Test
    fun thePlanAsksForAWakeEveryHalfHour() {
        assertEquals(at(12, 8, 30), PriceRefresh.nextWake(afterMs = at(12, 8), pricesEndMs = at(13, 0), zone = zone))
        assertEquals(at(12, 13, 5), PriceRefresh.nextWake(afterMs = at(12, 12, 50), pricesEndMs = at(13, 0), zone = zone))
        assertEquals(at(12, 22, 30), PriceRefresh.nextWake(afterMs = at(12, 22), pricesEndMs = at(14, 0), zone = zone))
    }
}
