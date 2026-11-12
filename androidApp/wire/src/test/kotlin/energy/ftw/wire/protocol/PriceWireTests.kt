package energy.ftw.wire.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The box's answer to `price.get`, as srcfl/ftw#1949 sends it: the slots,
 * and the VAT rate the box taxed the totals at, in permille. The twin of
 * PriceWireTests.swift.
 */
class PriceWireTests {
    private fun answer(vararg extra: Pair<String, Cbor>): Cbor = Cbor.map(
        listOf(
            "zone" to Cbor.Text("SE3"), "currency" to Cbor.Text("SEK"), "stale" to Cbor.Bool(false),
            "slots" to Cbor.Array(
                listOf(
                    Cbor.map(
                        "startMs" to Cbor.int(1_800_000_000_000), "durationMs" to Cbor.int(900_000),
                        "spotMinor" to Cbor.int(249), "totalMinor" to Cbor.int(462),
                    ),
                ),
            ),
        ) + extra,
    )

    @Test
    fun theAnswerCarriesTheBoxsVATRate() {
        val p = Prices(answer("vatPermille" to Cbor.int(255)))
        assertEquals(255, p.vatPermille)
        assertTrue(p.slots.firstOrNull()?.spotMinor == 249.0 && p.slots.firstOrNull()?.totalMinor == 462.0)
        // Zero is a rate.
        assertEquals(0, Prices(answer("vatPermille" to Cbor.int(0))).vatPermille)
    }

    /** An older box leaves it out: the rate is unknown, not zero. */
    @Test
    fun anOlderBoxSaysNoRate() {
        assertNull(Prices(answer()).vatPermille)
    }
}
