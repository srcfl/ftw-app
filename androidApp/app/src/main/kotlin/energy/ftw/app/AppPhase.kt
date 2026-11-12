package energy.ftw.app

import kotlin.math.max

/**
 * The app's scene phase, as the iPhone's is: one for the app, whatever
 * its activities do. Each activity reports its own lifecycle here.
 * Resumed is active and makes the home [visible]; paused is inactive (a
 * glance at the shade or the recents, or the way back) and calls
 * [glance]; the background comes only when no activity of the process is
 * started any more, and then the home is hidden and [background] closes
 * the session. A second activity that comes up before the first one stops
 * keeps it open, and so does a rotation, which stops an activity without
 * leaving the screen.
 */
internal class AppPhase(
    private val visible: (Boolean) -> Unit,
    private val glance: () -> Unit,
    private val background: () -> Unit,
) {
    private var started = 0

    fun started() {
        started += 1
    }

    fun resumed() {
        visible(true)
    }

    fun paused() {
        glance()
    }

    fun stopped(changingConfigurations: Boolean) {
        started = max(0, started - 1)
        if (started > 0 || changingConfigurations) return
        visible(false)
        background()
    }
}
