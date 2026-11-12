package energy.ftw.kit.state

import energy.ftw.shared.PriceEntry
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.protocol.Cbor
import kotlinx.coroutines.test.runTest
import energy.ftw.shared.Prices
import energy.ftw.shared.parseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * From HomeCacheTests.swift: the `StampedTests`, and the price half of
 * `CloudStampTests`. The suite `HomeCacheTests` runs the home's models
 * after a kill and needs the plan (`PlanModel`, A6) in every test, and
 * `theWidgetsRecordsAreReadBackWhenNothingIsSealed` the widgets' records
 * too (A9).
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

    @Test
    fun aStampReadBackIsTheCache() {
        val s = Stamped(PriceEntry(0.0, Prices("SE3", "SEK", emptyList(), stale = false)), asOfMs = 7.0, origin = StampOrigin.CLOUD)
        val text = s.json(PriceEntry::json).toString()
        val back = Stamped.decode(checkNotNull(parseJson(text))) { checkNotNull(PriceEntry.decode(it)) }
        assertEquals(s, back)
        assertEquals(StampOrigin.CACHE, back.cached.origin)
        assertEquals(7.0, back.cached.asOfMs)
    }
}

class CloudStampTests {
    /**
     * FTW Cloud's prices and chargers reach the models as the cloud's,
     * before the box session has said anything. The chargers' half needs
     * FTW Cloud's chargers on `LoadpointsModel` (`CarEntry`, A9): its four
     * lines are left out where they stood.
     */
    @Test
    fun theCloudsPricesAndCarsAreStampedAsTheClouds() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        val t0 = w.at - w.at % 86_400_000
        val prices = w.box.seal(
            CloudWire.MSG_PRICES,
            w.box.header(w.at) + listOf(
                "zone" to Cbor.Text("SE3"), "currency" to Cbor.Text("SEK"), "t0Ms" to Cbor.int(t0), "slotMs" to Cbor.int(900_000),
                "spotMinor" to Cbor.Array(listOf(Cbor.int(42), Cbor.int(40))), "totalMinor" to Cbor.Array(listOf(Cbor.int(118), Cbor.int(115))),
            ),
        )
        val lp = w.box.seal(
            CloudWire.MSG_LP,
            w.box.header(w.at) + listOf(
                "controlRev" to Cbor.int(3),
                "loadpoints" to Cbor.Array(
                    listOf(
                        Cbor.map(
                            "id" to Cbor.Text("j3HZ"), "src" to Cbor.Text("m"), "plugged" to Cbor.Bool(true),
                            "socPermille" to Cbor.int(430), "socSource" to Cbor.Text("vehicle"), "socAgeS" to Cbor.int(60),
                            "targetPermille" to Cbor.int(800), "powerW" to Cbor.int(2100),
                        ),
                    ),
                ),
                "feedback" to Cbor.Array(emptyList()),
            ),
        )
        w.service.held = listOf(w.live(gridW = 1000), prices, lp)
        w.open()
        val priceModel = PriceModel(w.site, backgroundScope)
        w.connectCloud()
        w.run(60.0)
        assertEquals(StampOrigin.CLOUD, priceModel.window?.origin)
        assertEquals(118.0, priceModel.prices?.slots?.firstOrNull()?.totalMinor)
        // Left out (A9): the chargers stamped as the cloud's, at 43 % and
        // 2,100 W.
        assertFalse(w.site.heardFromBox)
    }
}
