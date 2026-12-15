package energy.ftw.kit.format

import energy.ftw.shared.Words.Language
import kotlin.test.Test
import kotlin.test.assertEquals

class CarChargeTests {
    @Test
    fun offersWhatCarsAreSoldWithInWholeAmps() {
        AppWords.withLanguage(Language.EN) {
            assertEquals(
                listOf(
                    "Not set", "3.7 kW, one phase", "7.4 kW, one phase", "7.4 kW, two phases", "11 kW, three phases", "22 kW, three phases",
                ),
                CarCharge.choices().map { it.label },
            )
        }
        for (c in CarCharge.known) assertEquals(0, c.maxW % (230 * c.phases))
    }

    @Test
    fun saysItInSwedish() {
        AppWords.withLanguage(Language.SV) {
            assertEquals("7,4 kW, två faser", CarCharge(7_360, 2).label)
            assertEquals("Inte angivet", CarCharge.unset.label)
        }
    }

    /** A value the box got elsewhere keeps a row of its own. */
    @Test
    fun keepsAValueTheBoxGotElsewhere() {
        val own = CarCharge(6_600, 1)
        assertEquals(own, CarCharge.choices(own).last())
        assertEquals(6, CarCharge.choices(CarCharge(7_360, 2)).size)
        AppWords.withLanguage(Language.EN) { assertEquals("6.6 kW, one phase", own.label) }
    }
}
