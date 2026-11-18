package energy.ftw.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The app's activity on screen, for a sheet to rise over. Not
 * ActivityScenario: it waits for an idle main thread, and the simulated
 * home's ring never lets it be idle.
 */
class OnScreen : AutoCloseable {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application

    @Volatile
    var activity: Activity? = null
        private set

    init {
        val resumed = CountDownLatch(1)
        val watch = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity is MainActivity) {
                    this@OnScreen.activity = activity
                    resumed.countDown()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        app.registerActivityLifecycleCallbacks(watch)
        instrumentation.targetContext.startActivity(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        check(resumed.await(30, TimeUnit.SECONDS)) { "the app did not come up; is the screen unlocked?" }
        app.unregisterActivityLifecycleCallbacks(watch)
    }

    /** [block] on the main thread, as the app calls it, with time for a person at each sheet. */
    fun <T> onMain(timeoutMs: Long = 120_000, block: suspend () -> T): Result<T> {
        var out: Result<T>? = null
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            MainScope().launch {
                out = runCatching { withTimeout(timeoutMs) { block() } }
                done.countDown()
            }
        }
        done.await()
        return checkNotNull(out)
    }

    override fun close() {
        activity?.let { a -> instrumentation.runOnMainSync { a.finish() } }
    }
}
