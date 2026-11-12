package energy.ftw.kit.state

import energy.ftw.kit.access.AccessWire
import energy.ftw.wire.protocol.Contract
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    /**
     * Android's own. The scopes AccessWire names are written by hand, on
     * iPhone too; each must be one the registry has, so a name the box
     * does not know never gates the offer or a grant.
     */
    @Test
    fun theScopesAccessWireNamesAreTheRegistrys() {
        for (scope in listOf(AccessWire.SCOPE_SETUP, AccessWire.SCOPE_HOLD, AccessWire.SCOPE_REQUEST)) {
            assertTrue(scope in Contract.SCOPES, scope)
        }
    }
}
