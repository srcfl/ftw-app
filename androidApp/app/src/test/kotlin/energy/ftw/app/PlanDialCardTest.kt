package energy.ftw.app

import energy.ftw.shared.PlanEntry
import energy.ftw.shared.charts.PlanDial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The dial's middle and its spoken value read the quarter shown. The dial
 * is made again each minute and loses a quarter at each quarter hour when
 * the plan reaches past twelve hours, so a quarter a finger or TalkBack
 * held can fall past the end (review of #228).
 */
class PlanDialCardTest {
    private val nowMs = 1_791_799_200_000.0

    @Test
    fun aQuarterPastTheDialsEndReadsItsLast() {
        val dial = PlanDial(plan = PlanEntry(battery = emptyList(), charges = emptyList(), prices = emptyList(), currency = "SEK", boxStale = false), prices = null, nowMs = nowMs)
        val count = dial.quarters.size
        val past = count + 3
        val i = DialIndex.shown(past, null, count)
        assertEquals(count - 1, i)
        // What the middle reads, at the clamped quarter, never past the end.
        dial.prices[i]
        dial.doing[i]
        dial.time(i)
        dial.`when`(i)
        assertEquals(count - 1, DialIndex.shown(null, past, count))
        assertEquals(0, DialIndex.shown(null, null, count))
        assertEquals(5, DialIndex.shown(5, 9, count))
        assertEquals(0, DialIndex.shown(-2, null, count))
        assertEquals(0, DialIndex.shown(4, null, 0))
    }

    /** The launch's plan look opens the first plan on it, and the viewer's choice holds after. */
    @Test
    fun theLaunchsPlanStyleIsTakenOnce() {
        LaunchSheet.planStyle = "lanes"
        assertEquals("lanes", LaunchSheet.takePlanStyle())
        assertNull(LaunchSheet.takePlanStyle())
        assertNull(LaunchSheet.planStyle)
    }
}
