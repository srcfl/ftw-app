package energy.ftw.shared

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * From PriceShownTests.swift, the test of Prices itself. The rest tests
 * PriceShown and the price widget, which come with their own ports.
 */
class PriceShownTest {
    private val slot = PriceSlot(startMs = 0.0, durationMs = 900_000.0, spotMinor = 249.0, totalMinor = 462.0)

    /** An answer kept from before the rate was on the wire still reads. */
    @Test
    fun aRecordWithoutTheRateStillReads() {
        val prices = Prices("SE3", "SEK", listOf(slot), stale = false, vatPermille = 250)
        val json = assertNotNull(parseJson(Prices.encode(prices)) as? JsonObject)
        assertEquals(250, (json["vatPermille"] as JsonPrimitive).int)
        val old = assertNotNull(Prices.decode(JsonObject(json - "vatPermille").toString()))
        assertNull(old.vatPermille)
        assertEquals(prices.slots, old.slots)
        assertEquals(prices, Prices.decode(Prices.encode(prices)))
        assertEquals(0.0, slot.id)
    }
}
