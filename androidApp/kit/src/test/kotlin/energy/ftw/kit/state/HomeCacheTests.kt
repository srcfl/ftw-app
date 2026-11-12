package energy.ftw.kit.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * From HomeCacheTests.swift: the two `StampedTests` that need no other
 * model. `aStampReadBackIsTheCache` stamps a `PriceEntry` (A9), and the
 * suites `HomeCacheTests` and `CloudStampTests` run the home's models
 * against the simulated box; they come with those.
 */
class StampedTests {
    @Test
    fun theSameValueAgainChangesNothing() {
        val shown = Stamped(42, asOfMs = 1_000.0, origin = StampOrigin.RELAY)
        assertNull(shown.taking(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.RELAY)))
        assertNull(shown.taking(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.CLOUD)))
        // The box confirming what the cache said moves its origin and age.
        val kept = Stamped(42, asOfMs = 1_000.0, origin = StampOrigin.CACHE)
        assertEquals(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.RELAY), kept.taking(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.RELAY)))
    }

    @Test
    fun anOlderCopyNeverReplacesWhatTheBoxSaid() {
        val shown = Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.RELAY)
        assertNull(shown.taking(Stamped(41, asOfMs = 1_000.0, origin = StampOrigin.CLOUD)))
        assertEquals(Stamped(43, asOfMs = 3_000.0, origin = StampOrigin.CLOUD), shown.taking(Stamped(43, asOfMs = 3_000.0, origin = StampOrigin.CLOUD)))
        // Anything the box says replaces the cache, however old the cache.
        val kept = Stamped(42, asOfMs = 5_000.0, origin = StampOrigin.CACHE)
        assertEquals(40, kept.taking(Stamped(40, asOfMs = 1_000.0, origin = StampOrigin.RELAY))?.value)
        assertEquals(1, Stamped.taking(Stamped(1, asOfMs = 0.0, origin = StampOrigin.RELAY), over = null)?.value)
    }
}
