package energy.ftw.app

import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import energy.ftw.kit.support.ProcessClock

/**
 * How long from the process starting to each first thing on screen,
 * logged once each and marked in the system trace: the first frame, the
 * first content, and (from the site model) the first live reading. Read
 * them with:
 *
 * ```
 * adb logcat -s FTWLaunch
 * ```
 *
 * Now reports the start done at the first content as well
 * ([reportFullyDrawn]), so Macrobenchmark's `StartupTimingMetric` reports
 * the time to it.
 */
internal object LaunchClock {
    const val TAG: String = "FTWLaunch"
    const val FIRST_FRAME: String = "first frame"
    const val FIRST_CONTENT: String = "first content"

    /** Points the kit's clock at this process's start and its marks at Logcat and the trace. Once, before any mark. */
    fun install() {
        ProcessClock.source = ProcessClock.Source { (SystemClock.uptimeMillis() - Process.getStartUptimeMillis()).toDouble() }
        ProcessClock.log = ProcessClock.Log { name, ms ->
            Trace.beginSection("FTW $name")
            Trace.endSection()
            Log.i(TAG, if (ms == null) name else "$name $ms ms after process start")
        }
    }

    /** Once per event: the first frame, the first content. */
    fun mark(event: String) {
        ProcessClock.markOnce(event)
    }

    private val fullyDrawn = Once()

    /**
     * Once per process, as the marks are: [report] calls the activity's
     * `reportFullyDrawn` and says whether it could. An activity made again
     * by a rotation does not report a second start; one that had no
     * activity to report to leaves the report to the next.
     */
    fun reportFullyDrawn(report: () -> Boolean) {
        fullyDrawn.run(report)
    }
}

/** Runs actions until one says it did its work, then no more. */
internal class Once {
    private var done = false

    fun run(action: () -> Boolean) {
        if (done) return
        done = action()
    }
}
