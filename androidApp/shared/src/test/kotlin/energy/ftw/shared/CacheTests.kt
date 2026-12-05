package energy.ftw.shared

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * From FTWSharedTests/CacheTests.swift, the part that needs no App Group
 * files: a record read back is the cache, never live. The tests of the
 * files themselves (their names, versions, newest home, other sources,
 * signing out, the bundle's group) and of `CarEntry` come with the
 * widgets (A9).
 */
class CacheTests {
    private fun prices(total: Double = 42.0): PriceEntry = PriceEntry(
        fromMs = 0.0,
        prices = Prices("SE3", "SEK", listOf(PriceSlot(startMs = 0.0, durationMs = 3_600_000.0, spotMinor = total, totalMinor = total)), stale = false),
    )

    @Test
    fun aRecordReadsBackAsTheCacheNeverAsLive() {
        val read = CacheRead(CacheRecord(siteId = "home", carrier = CarrierKind.TUNNEL, srcState = SourceState.LIVE, readAtMs = 1_000.0, value = prices()), CacheOrigin.APP)
        assertEquals(prices(), read.value)
        assertEquals(CarrierKind.TUNNEL, read.record.carrier)
        assertEquals(CarrierKind.CACHE, read.carrier)
        assertEquals(SourceState.LIVE, read.srcState)
        assertEquals(CacheOrigin.APP, read.origin)
        assertEquals(60_000.0, read.ageMs(nowMs = 61_000.0))
        assertEquals(PriceEntry.VERSION, read.record.version)
    }
}
