package energy.ftw.app

import android.app.Activity
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import energy.ftw.app.platform.Passkeys
import energy.ftw.kit.identity.PasskeyCancelled
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.identity.WrappingSource
import energy.ftw.kit.store.MemoryStore
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals

/**
 * A passkey asked of Credential Manager on this device. Until
 * app.ftw.energy publishes an assetlinks.json naming this build, a
 * provider refuses the RP; the test records what it answered (logcat tag
 * FTWPasskeys and FTWPasskeyTest) and holds that the refusal is a failure
 * the vault answers with the local key, never a crash and never a cancel.
 */
@RunWith(AndroidJUnit4::class)
class PasskeysOnDeviceTest {
    private lateinit var scenario: ActivityScenario<MainActivity>
    private var activity: Activity? = null

    @Before
    fun open() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity = it }
    }

    @After
    fun close() {
        scenario.close()
    }

    private fun <T> onMain(block: suspend () -> T): Result<T> {
        var out: Result<T>? = null
        val done = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            MainScope().launch {
                out = runCatching { withTimeout(60_000) { block() } }
                done.countDown()
            }
        }
        done.await()
        return checkNotNull(out)
    }

    @Test
    fun aPasskeyThisDeviceCannotMakeLeavesThePhoneOnItsLocalKey() {
        val passkeys = Passkeys { activity }
        val registered = onMain { passkeys.register("FTW", ByteArray(16) { 1 }, emptyList()) }
        Log.i(TAG, "register: ${registered.fold({ "outcome $it" }, { "${it.javaClass.name}: ${it.message}" })}")
        val asserted = onMain { passkeys.assert(emptyList()) }
        Log.i(TAG, "assert: ${asserted.fold({ "outcome $it" }, { "${it.javaClass.name}: ${it.message}" })}")
        if (registered.isSuccess) return // A provider vouched for this build: nothing to fall back from.
        check(registered.exceptionOrNull() !is PasskeyCancelled) { "a refusal is not a cancel" }

        // What the person sees: pairing goes on under the local key, and a
        // step-up says this phone cannot confirm it is the owner's.
        val vault = Vault(MemoryStore())
        val wrapping = onMain { vault.enrollWrappingKey(passkeys) }.getOrThrow()
        assertEquals(WrappingSource.LOCAL, wrapping.source)
        vault.deviceKey(wrapping)
        val stepUp = onMain { vault.stepUp(passkeys) }.getOrThrow()
        assertEquals(StepUpOutcome.UNAVAILABLE, stepUp)
        Log.i(TAG, "step-up: ${stepUp.help}")
    }

    private companion object {
        const val TAG = "FTWPasskeyTest"
    }
}
