package energy.ftw.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Writes the Baseline Profile and the Startup Profile for :app. Run it
 * with ./gradlew :app:generateBaselineProfile and commit what it writes
 * under app/src/release/generated/baselineProfiles. Each new screen adds
 * its path here.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(
        packageName = TARGET_PACKAGE,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()
        // Now with the ring running, so its drawing is in the profile.
        Thread.sleep(3_000)
    }
}
