package energy.ftw.kit.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The twin of HouseholdClockTests.swift's `HouseholdClockTests`. Its
 * `HouseholdClockFlowTests` run the offer through `AppModel` against the
 * simulated box, and come with them.
 */
class HouseholdClockTests {
    private val owner = setOf("ftw.live.read", "ftw.setup.write")

    @Test
    fun aBoxOnUTCIsOfferedThePhonesZone() {
        assertEquals("Europe/Stockholm", HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = "Europe/Stockholm", scopes = owner))
        assertEquals("Europe/Stockholm", HouseholdClock.zoneToOffer(boxTZ = "Etc/UTC", phoneTZ = "Europe/Stockholm", scopes = owner))
    }

    @Test
    fun aBoxWithAZoneOfItsOwnIsOfferedNothing() {
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "Europe/Stockholm", phoneTZ = "America/New_York", scopes = owner))
    }

    @Test
    fun aPhoneOnUTCOrWithoutSetupOffersNothing() {
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = "GMT", scopes = owner))
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = null, scopes = owner))
        assertNull(HouseholdClock.zoneToOffer(boxTZ = "UTC", phoneTZ = "Europe/Stockholm", scopes = setOf("ftw.live.read")))
    }
}
