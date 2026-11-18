package energy.ftw.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The slot under a finger, which the price chart's marker and haptic read.
 * It must exist for every place a finger can be. Ported from
 * FTWSharedTests/SlotLookupTests.swift.
 */
class SlotLookupTests {
    // Slots at 0, 10 and 30: a gap from 20 to 30.
    private val starts: List<Double> = listOf(0.0, 10.0, 30.0)

    private fun slot(ms: Double): Int? = SlotLookup.clamped(starts, ms) { it }

    @Test
    fun aMomentFallsInTheSlotThatHoldsIt() {
        assertEquals(0, slot(0.0))
        assertEquals(0, slot(9.9))
        assertEquals(1, slot(10.0))
        assertEquals(2, slot(30.0))
    }

    @Test
    fun aFingerPastEitherEdgeStaysOnTheEdgesSlot() {
        assertEquals(0, slot(-1_000.0))
        assertEquals(2, slot(40.0))
        assertEquals(2, slot(1e15))
    }

    @Test
    fun aGapReadsAsTheSlotBeforeIt() {
        assertEquals(1, slot(25.0))
    }

    @Test
    fun onlyNoSlotsGiveNoSlot() {
        assertNull(SlotLookup.clamped(emptyList<Double>(), 5.0) { it })
        assertEquals(0, SlotLookup.clamped(listOf(7.0), Double.NaN) { it })
    }
}
