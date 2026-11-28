package energy.ftw.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Ten seconds of Now with the ring running. The app opens on the simulated
 * home, whose ring runs from its first reading; the setup waits
 * [RING_WAIT_MS] for that reading and the ignite after it. The simulated
 * house follows the clock, so the sun's arc lights only by day. The plan's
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
            startActivityAndWait { it.putExtra(DEMO, true) }
            Thread.sleep(RING_WAIT_MS)
        },
    ) {
        Thread.sleep(MEASURED_MS)
    }

    private companion object {
        /**
         * The first live reading comes about 0.4 s after the first
         * frame on an emulator; two seconds leave room for a slow phone and
         * the ignite.
         */
        const val RING_WAIT_MS = 2_000L
        const val MEASURED_MS = 10_000L
    }
}
