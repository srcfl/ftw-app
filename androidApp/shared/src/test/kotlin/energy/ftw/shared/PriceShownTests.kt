package energy.ftw.shared

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The price this phone shows. The box's numbers are Erik's morning: a 462
 * öre total is 249 öre spot, 121 öre grid fee and tax, and 25 % VAT.
 * Ported from FTWSharedTests/PriceShownTests.swift.
 */
class PriceShownTests {
    private val slot = PriceSlot(startMs = 0.0, durationMs = 900_000.0, spotMinor = 249.0, totalMinor = 462.0)

    @Test
    fun eachChoiceAtTheBoxsRate() {
        fun shown(fees: Boolean, vat: Boolean): Double = PriceShown(fees = fees, vat = vat).minor(slot, vatPermille = 250)
        assertEquals(462.0, shown(true, true))
        assertTrue(abs(shown(true, false) - 369.6) < 1e-9)
        assertTrue(abs(shown(false, true) - 311.25) < 1e-9)
        assertEquals(249.0, shown(false, false))
    }

    /**
     * A box that does not say its rate: the total keeps its VAT and the spot
     * price goes without, and the label says so.
     */
    @Test
    fun withoutTheRateTheLabelSaysWhatIsShown() = Words.withLanguage(Words.Language.EN) {
        assertEquals(PriceShown.Kind.TOTAL_WITH_VAT, PriceShown(fees = true, vat = false).kind(vatPermille = null))
        assertEquals(PriceShown.Kind.SPOT_WITHOUT_VAT, PriceShown(fees = false, vat = true).kind(vatPermille = null))
        assertEquals(249.0, PriceShown(fees = false, vat = true).minor(slot, vatPermille = null))
        assertEquals("SPOT EXCL. VAT", PriceShown.label(PriceShown.Kind.SPOT_WITHOUT_VAT))
        // Zero VAT is a rate, not a missing one.
        assertEquals(PriceShown.Kind.SPOT_WITH_VAT, PriceShown(fees = false, vat = true).kind(vatPermille = 0))
    }

    /**
     * The charts draw the total, so the choice goes into it; the default
     * leaves the answer as the box sent it.
     */
    @Test
    fun theChoiceGoesIntoTheTotal() {
        val prices = Prices("SE3", "SEK", listOf(slot), stale = false, vatPermille = 250)
        assertEquals(prices, PriceShown().apply(prices))
        assertEquals(249.0, PriceShown(fees = false, vat = false).apply(prices).slots[0].totalMinor)
        assertEquals(249.0, PriceShown(fees = false, vat = false).apply(prices).slots[0].spotMinor)
    }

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

    // The widget shows what the app shows

    private fun read(prices: Prices): CacheRead<PriceEntry> {
        val record = CacheRecord(siteId = "home", carrier = CarrierKind.TUNNEL, srcState = SourceState.LIVE, readAtMs = 1_000.0, value = PriceEntry(fromMs = 0.0, prices = prices))
        return CacheRead(record, CacheOrigin.APP)
    }

    /**
     * xorath, 11 Nov 2026: he wants the spot price. The widget now shows it
     * and names it, and keeps the reading's age and source.
     */
    @Test
    fun theWidgetShowsTheChosenPriceUnderItsName() = Words.withLanguage(Words.Language.EN) {
        val prices = Prices("SE3", "SEK", listOf(slot), stale = false, vatPermille = 250)
        val spot = PriceGlance.moment(read(prices), shown = PriceShown(fees = false, vat = false), atMs = 0.0)
        assertEquals(249.0, spot.current?.totalMinor)
        assertEquals(PriceGlance.Included.SPOT_ONLY, spot.included)
        assertEquals(1_000.0, spot.readAtMs)
        assertEquals(SourceState.LIVE, spot.srcState)
        val withVAT = PriceGlance.moment(read(prices), shown = PriceShown(fees = false, vat = true), atMs = 0.0)
        assertTrue(abs((withVAT.current?.totalMinor ?: 0.0) - 311.25) < 1e-9)
        assertEquals(PriceGlance.Included.VAT, withVAT.included)
        val moments = PriceGlance.moments(read(prices), shown = PriceShown(fees = false, vat = false), nowMs = 0.0)
        assertEquals(249.0, moments.firstOrNull()?.current?.totalMinor)
        // The default is the box's total, named as the app names it.
        val total = PriceGlance.moment(read(prices), atMs = 0.0)
        assertEquals(462.0, total.current?.totalMinor)
        assertEquals(PriceGlance.Included.GRID_FEE_AND_VAT, total.included)
        val noVAT = PriceGlance.moment(read(prices), shown = PriceShown(fees = true, vat = false), atMs = 0.0)
        assertTrue(abs((noVAT.current?.totalMinor ?: 0.0) - 369.6) < 1e-9)
        assertEquals(PriceGlance.Included.GRID_FEE, noVAT.included)
    }

    /** `UserDefaults(suiteName:)` in memory: a key holds what was set, or nothing. */
    private class MemoryDefaults : PriceShown.Defaults {
        val values = HashMap<String, Boolean>()

        override fun bool(key: String): Boolean? = values[key]

        override fun set(key: String, value: Boolean) {
            values[key] = value
        }
    }

    /**
     * Up to 0.6.13 the choice sat where no widget could read it. It moves to
     * the group once, and a choice already there wins.
     */
    @Test
    fun theChoiceMovesToTheGroupOnce() {
        val old = MemoryDefaults()
        val new = MemoryDefaults()
        assertEquals(PriceShown(fees = true, vat = true), PriceShown.stored(new))
        old.set(PriceShown.FEES_KEY, false)
        PriceShown.carryOver(old, new)
        assertEquals(PriceShown(fees = false, vat = true), PriceShown.stored(new))
        old.set(PriceShown.FEES_KEY, true)
        old.set(PriceShown.VAT_KEY, false)
        PriceShown.carryOver(old, new)
        assertEquals(PriceShown(fees = false, vat = false), PriceShown.stored(new))
    }
}
