package energy.ftw.app

import kotlin.test.Test
import kotlin.test.assertEquals

/** The app's one scene phase over its activities' lifecycles. */
class AppPhaseTest {
    private val calls = mutableListOf<String>()
    private val phase = AppPhase(
        visible = { calls += if (it) "visible" else "hidden" },
        glance = { calls += "glance" },
        background = { calls += "suspend" },
    )

    @Test
    fun theBackgroundHidesTheHomeAndClosesTheSession() {
        phase.started()
        phase.resumed()
        phase.paused()
        phase.stopped(changingConfigurations = false)
        assertEquals(listOf("visible", "glance", "hidden", "suspend"), calls)
    }

    /** The old activity stops after the new one is on screen: nothing closes until the last one stops. */
    @Test
    fun aSecondActivityOnScreenKeepsTheSessionOpen() {
        phase.started()
        phase.resumed()
        phase.paused()
        phase.started()
        phase.resumed()
        phase.stopped(changingConfigurations = false)
        assertEquals(listOf("visible", "glance", "visible"), calls)
        phase.paused()
        phase.stopped(changingConfigurations = false)
        assertEquals(listOf("visible", "glance", "visible", "glance", "hidden", "suspend"), calls)
    }

    @Test
    fun aRotationClosesNothing() {
        phase.started()
        phase.resumed()
        phase.paused()
        phase.stopped(changingConfigurations = true)
        phase.started()
        phase.resumed()
        assertEquals(listOf("visible", "glance", "visible"), calls)
        // The new activity's background closes as any other.
        phase.paused()
        phase.stopped(changingConfigurations = false)
        assertEquals(listOf("visible", "glance", "visible", "glance", "hidden", "suspend"), calls)
    }

    @Test
    fun aStopWithNoStartCountsNoLowerThanNone() {
        phase.stopped(changingConfigurations = false)
        calls.clear()
        phase.started()
        phase.stopped(changingConfigurations = false)
        assertEquals(listOf("hidden", "suspend"), calls)
    }
}
