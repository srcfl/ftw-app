package energy.ftw.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import energy.ftw.app.platform.Passkeys
import energy.ftw.kit.identity.PasskeyCancelled
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.identity.WrappingSource
import energy.ftw.kit.store.MemoryStore
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals

/**
 * A passkey asked of Credential Manager on this device. Until
 * app.ftw.energy publishes an assetlinks.json naming this build, a
 * provider refuses the RP; the test records what it answered (logcat tag
 * FTWPasskeys and FTWPasskeyTest) and holds that the refusal is a failure
 * the vault answers with the local key, never a crash. Where the system
 * offers a sheet first (Android 14 and newer offer another device),
 * someone at the emulator taps Continue, which gives the refusal, or
 * closes it, which is a cancel.
 */
@RunWith(AndroidJUnit4::class)
class PasskeysOnDeviceTest {
    private lateinit var screen: OnScreen

    @Before
    fun open() {
        screen = OnScreen()
    }

    @After
    fun close() {
        screen.close()
    }


    @Test
    fun aPasskeyThisDeviceCannotMakeLeavesThePhoneOnItsLocalKey() {
        val passkeys = Passkeys { screen.activity }
        val registered = screen.onMain { passkeys.register("FTW", ByteArray(16) { 1 }, emptyList()) }
        Log.i(TAG, "register: ${registered.fold({ "outcome $it" }, { "${it.javaClass.name}: ${it.message}" })}")
        val asserted = screen.onMain { passkeys.assert(emptyList()) }
        Log.i(TAG, "assert: ${asserted.fold({ "outcome $it" }, { "${it.javaClass.name}: ${it.message}" })}")
        if (registered.isSuccess) return // A provider vouched for this build: nothing to fall back from.
        // Android 14 and newer may first offer to make the passkey on
        // another device; closing that sheet is the person cancelling, and
        // the vault keeps a cancel a cancel (IdentityTest on the JVM).
        if (registered.exceptionOrNull() is PasskeyCancelled) return

        // What the person sees: pairing goes on under the local key, and a
        // step-up, which asks for any passkey for FTW and gets none, says
        // to pair this phone again.
        val vault = Vault(MemoryStore())
        val wrapping = screen.onMain { vault.enrollWrappingKey(passkeys) }.getOrThrow()
        assertEquals(WrappingSource.LOCAL, wrapping.source)
        vault.deviceKey(wrapping)
        val stepUp = screen.onMain { vault.stepUp(passkeys) }.getOrThrow()
        assertEquals(StepUpOutcome.UNAVAILABLE, stepUp)
        Log.i(TAG, "step-up: ${stepUp.help}")
    }

    private companion object {
        const val TAG = "FTWPasskeyTest"
    }
}
