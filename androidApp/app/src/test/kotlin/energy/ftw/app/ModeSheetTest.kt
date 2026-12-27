package energy.ftw.app

import energy.ftw.kit.state.AwayModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Android's own: the return time under Away is chosen on the system's
 * calendar and clock, so the sheet turns a date and a clock into the
 * moment it sends (srcfl/ftw-app#374). The iPhone's date picker does both
 * by itself.
 */
class ModeSheetTest {
    private val stockholm = ZoneId.of("Europe/Stockholm")

    /** Noon on Monday 12 October 2026 in Stockholm. */
    private val now = 1_791_799_200_000.0
    private val hour = 3_600_000.0
    private val day = 24 * hour

    /** A date and a clock are a time at the house, whatever zone the phone is in. */
    @Test
    fun theReturnTimeIsOnTheHouseholdsClock() {
        val friday = LocalDate.of(2026, 10, 16)
        assertEquals(now + 100 * hour, returnMs(friday, LocalTime.of(16, 0), stockholm, now))
        // The same date and clock at a house on UTC is two hours later.
        assertEquals(now + 102 * hour, returnMs(friday, LocalTime.of(16, 0), ZoneId.of("UTC"), now))
        // Past the change to winter time, the clock is the winter's.
        assertEquals(now + 20 * day + 5 * hour, returnMs(LocalDate.of(2026, 11, 1), LocalTime.of(16, 0), stockholm, now))
    }

    /** A time that has passed, or lies past the box's year, is held to the nearest the box takes. */
    @Test
    fun theReturnTimeStaysBetweenTheNearestAndTheFarthest() {
        val today = LocalDate.of(2026, 10, 12)
        assertEquals(now + AwayModel.SOONEST_MS, returnMs(today, LocalTime.of(8, 0), stockholm, now))
        assertEquals(now + AwayModel.SOONEST_MS, returnMs(today, LocalTime.of(12, 4), stockholm, now))
        assertEquals(now + 6 * 60_000, returnMs(today, LocalTime.of(12, 6), stockholm, now))
        assertEquals(now + AwayModel.LONGEST_MS, returnMs(LocalDate.of(2028, 1, 1), LocalTime.of(0, 0), stockholm, now))
    }

    /** The calendar offers the days from the nearest return time to the farthest, as the house counts them. */
    @Test
    fun theCalendarOffersTheHouseholdsDays() {
        val days = returnDays(now, stockholm)
        assertEquals(LocalDate.of(2026, 10, 12), LocalDate.ofEpochDay(days.first))
        assertEquals(LocalDate.of(2027, 10, 11), LocalDate.ofEpochDay(days.last))
        // Two minutes to midnight at the house: the nearest return is tomorrow.
        val late = now + 12 * hour - 2 * 60_000
        assertEquals(LocalDate.of(2026, 10, 13), LocalDate.ofEpochDay(returnDays(late, stockholm).first))
        // The same moment is still Monday evening on UTC.
        assertEquals(LocalDate.of(2026, 10, 12), LocalDate.ofEpochDay(returnDays(late, ZoneId.of("UTC")).first))
    }
}
