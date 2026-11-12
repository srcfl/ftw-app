package energy.ftw.app

import kotlin.test.Test
import kotlin.test.assertEquals

/** The start is reported done once per process, as each mark is. */
class LaunchClockTest {
    @Test
    fun theStartIsReportedDoneOnce() {
        val once = Once()
        var reported = 0
        once.run {
            reported += 1
            true
        }
        // The activity a rotation made again shows the first content too.
        once.run {
            reported += 1
            true
        }
        assertEquals(1, reported)
    }

    /** With no activity to report to, the next first content reports. */
    @Test
    fun aReportThatCouldNotRunIsLeftToTheNext() {
        val once = Once()
        var reported = 0
        once.run { false }
        once.run {
            reported += 1
            true
        }
        once.run {
            reported += 1
            true
        }
        assertEquals(1, reported)
    }
}
