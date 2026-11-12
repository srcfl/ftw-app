package energy.ftw.shared

import energy.ftw.shared.Words.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The band's own half of FTWKitTests/ReviewFixTests.swift's
 * `aLongWaitSaysCantReachWithTheLastReading`. Its other half counts the
 * wait on a live `SiteModel`, which comes with the site model's port.
 */
class FreshnessTests {
    @Test
    fun aLongWaitSaysCantReachWithTheLastReading() {
        Words.withLanguage(Language.EN) {
            val withReading = Freshness.band(
                carrier = CarrierKind.CACHE, transport = CarrierKind.NONE, srcState = SourceState.STALE, ageMs = 120_000.0,
                phase = SessionPhase.FAILED, waitMs = 25_000.0, bootPct = null, noCarrier = false, lastReading = "14:02",
            )
            assertEquals("Can't reach your box · last reading 14:02", withReading.message)
            assertNull(withReading.wait)
            val starting = Freshness.band(
                carrier = CarrierKind.CACHE, transport = CarrierKind.NONE, srcState = SourceState.STALE, ageMs = 120_000.0,
                phase = SessionPhase.BOOTING, waitMs = 25_000.0, bootPct = 40, noCarrier = false, lastReading = "14:02",
            )
            assertEquals("Your box is starting", starting.message)
        }
    }
}
