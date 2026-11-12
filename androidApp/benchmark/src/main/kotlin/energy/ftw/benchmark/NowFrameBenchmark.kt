package energy.ftw.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Ten seconds of Now with the ring running: the demo opens at second 16 of
 * its loop, where the sun, the battery, the grid and the car all flow and
 * every arc is live, and the run ends before the demo's silence. The plan's
 * ceiling is no missed frame at the 99th percentile, on a phone.
 */
@RunWith(AndroidJUnit4::class)
class NowFrameBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun ringRunsTenSeconds() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        // The Baseline Profile when the build has one, as Play installs it.
        compilationMode = CompilationMode.Partial(),
        iterations = 5,
        // No startup mode: a cold one would kill the app after the setup,
        // and the measured ten seconds would see the launcher.
        startupMode = null,
        setupBlock = {
            pressHome()
            killProcess()
            startActivityAndWait { it.putExtra("demoAt", RUNNING_FROM) }
        },
    ) {
        Thread.sleep(MEASURED_MS)
    }

    private companion object {
        /** The loop's second where every arc is live and flowing. */
        const val RUNNING_FROM = 16
        const val MEASURED_MS = 10_000L
    }
}
