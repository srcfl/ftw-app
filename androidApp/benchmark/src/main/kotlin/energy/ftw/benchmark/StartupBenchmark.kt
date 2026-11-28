package energy.ftw.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold start, from tap to the first frame (time to initial display) and to
 * the first content (time to full display, from `reportFullyDrawn`). The
 * plan's ceiling is 400 ms to cached content on a Pixel.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    /** As a user gets it from Play: the Baseline Profile installed. */
    @Test
    fun coldStartWithBaselineProfile() = coldStart(CompilationMode.Partial(BaselineProfileMode.Require))

    /** With no ahead-of-time compilation, to show what the profile is worth. */
    @Test
    fun coldStartWithoutCompilation() = coldStart(CompilationMode.None())

    /**
     * As a paired phone opens: the demo keeps its sealed cache (`demoCache`),
     * so the start paints the home from it before the first reading, and
     * the time to full display is the time to the cached content. The
     * setup opens the demo, lets a reading come, sends the app to the
     * background, which writes the cache, and ends the process, so the
     * measured start is cold.
     */
    @Test
    fun coldStartFromCache() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        iterations = 10,
        startupMode = StartupMode.COLD,
        setupBlock = {
            pressHome()
            startActivityAndWait { it.putExtra(DEMO, true).putExtra(DEMO_CACHE, true) }
            Thread.sleep(READING_WAIT_MS)
            pressHome()
            Thread.sleep(WRITE_WAIT_MS)
            killProcess()
        },
    ) {
        startActivityAndWait { it.putExtra(DEMO, true).putExtra(DEMO_CACHE, true) }
    }

    private fun coldStart(mode: CompilationMode) = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = mode,
        iterations = 10,
        startupMode = StartupMode.COLD,
    ) {
        pressHome()
        startActivityAndWait { it.putExtra(DEMO, true) }
    }
}

internal const val TARGET_PACKAGE = "energy.ftw.app"

/** The launch extra that opens the simulated home (`LaunchOptions.DEMO`); without it a fresh install opens on pairing. */
internal const val DEMO = "demo"

/** The launch extra that lets the demo keep its sealed cache (`LaunchOptions.DEMO_CACHE`). */
internal const val DEMO_CACHE = "demoCache"

/** Long enough for the simulated box's first readings. */
private const val READING_WAIT_MS = 2_000L

/** Long enough for the cache written in the background to land. */
private const val WRITE_WAIT_MS = 500L
