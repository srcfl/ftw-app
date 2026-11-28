package energy.ftw.shared

import energy.ftw.shared.Words.Language
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * What the plan saves, said only where it compares honestly: the plan ends
 * about where it starts, there is a saving to speak of, and the baseline is
 * no battery at all. Ported from FTWSharedTests/PlanSavingTests.swift.
 */
class PlanSavingTests {
    private val zone: ZoneId = ZoneId.of("Europe/Stockholm")

    private fun at(day: Int, hour: Int): Double =
        ZonedDateTime.of(2026, 10, day, 0, 0, 0, 0, zone).plusHours(hour.toLong()).toInstant().toEpochMilli().toDouble()

    /**
     * The home box on 14 Oct: 43.50 kr against 71.69 kr with no battery,
     * full at both ends, to Thursday 24:00.
     */
    @Test
    fun theHomeBoxsPlanSays28Kronor() = Words.withLanguage(Language.EN) {
        val s = PlanSaving(costMinor = 4_350.49, noBatteryMinor = 7_168.53, startLevel = 1.0, endLevel = 1.0, endMs = at(16, 0))
        assertEquals(28.0, s.savedMinor?.let { (it / 100).rounded() })
        assertEquals("ABOUT 28 KR LESS THAN NO BATTERY · TO THU 24:00", s.text(currency = "SEK", nowMs = at(14, 16), zone = zone))
        // Within the day, no day is named.
        val soon = PlanSaving(costMinor = 4_350.49, noBatteryMinor = 7_168.53, startLevel = 1.0, endLevel = 1.0, endMs = at(14, 22))
        assertEquals("ABOUT 28 € LESS THAN NO BATTERY · TO 22:00", soon.text(currency = "EUR", nowMs = at(14, 16), zone = zone))
    }

    /**
     * A plan that ends emptier has spent stored energy; the plain
     * difference would flatter it, so nothing is said.
     */
    @Test
    fun aPlanThatEndsEmptierSaysNothing() {
        assertNull(PlanSaving(costMinor = 1_954.0, noBatteryMinor = 7_168.0, startLevel = 1.0, endLevel = 0.32, endMs = at(16, 0)).savedMinor)
        assertNotNull(PlanSaving(costMinor = 4_350.0, noBatteryMinor = 7_168.0, startLevel = 0.5, endLevel = 0.55, endMs = at(16, 0)).savedMinor)
        assertNull(PlanSaving(costMinor = 4_350.0, noBatteryMinor = 7_168.0, startLevel = 0.5, endLevel = 0.56, endMs = at(16, 0)).savedMinor)
    }

    @Test
    fun noSavingToSpeakOfSaysNothing() {
        assertNull(PlanSaving(costMinor = 7_100.0, noBatteryMinor = 7_168.0, startLevel = 1.0, endLevel = 1.0, endMs = at(16, 0)).savedMinor)
        assertNull(PlanSaving(costMinor = 8_000.0, noBatteryMinor = 7_168.0, startLevel = 1.0, endLevel = 1.0, endMs = at(16, 0)).savedMinor)
        assertNull(PlanSaving(costMinor = Double.NaN, noBatteryMinor = 7_168.0, startLevel = 1.0, endLevel = 1.0, endMs = at(16, 0)).savedMinor)
    }
}
