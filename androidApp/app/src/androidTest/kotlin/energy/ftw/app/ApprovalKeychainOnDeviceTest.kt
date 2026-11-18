package energy.ftw.app

import android.app.Activity
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import energy.ftw.app.access.ApprovalKeychain
import energy.ftw.app.platform.KeystoreStore
import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.ApprovalKeyLost
import energy.ftw.kit.checks.ApprovalVectors
import energy.ftw.shared.crypto.P256
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The approval key in the real Keystore, behind the real sheet. The phone
 * needs a screen lock and a fingerprint; each signature waits for a touch.
 * On the emulator the host touches the sensor while this runs:
 *
 *     adb -s emulator-5556 emu finger touch 1
 *
 * [aNewFingerprintVoidsTheKey] runs only when asked
 * (`-e afterEnrolment true`), after [aKeySignsTheApprovalVectors] has kept
 * its key and a second finger has been enrolled.
 */
@RunWith(AndroidJUnit4::class)
class ApprovalKeychainOnDeviceTest {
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

    private fun keychain(): ApprovalKeychain {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return ApprovalKeychain(context, KeystoreStore(context), { activity })
    }

    private fun vectors(): ApprovalVectors {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return ApprovalVectors.parse(assets.open(ApprovalVectors.FILE).use { it.readBytes().decodeToString() })
    }

    /** On the main thread, as the app calls it, with time for a touch on each sheet. */
    private fun <T> onMain(block: suspend () -> T): T {
        var out: Result<T>? = null
        val done = java.util.concurrent.CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            kotlinx.coroutines.MainScope().launch {
                out = runCatching { withTimeout(120_000) { block() } }
                done.countDown()
            }
        }
        done.await()
        return checkNotNull(out).getOrThrow()
    }

    @Test
    fun aKeySignsTheApprovalVectors() {
        val keys = keychain()
        keys.forget(HOME)
        val v = vectors()
        val (publicKey, signatures) = onMain {
            val unlock = keys.unlock(HOME, "FTW approval key test")
            assertNull(unlock.existing())
            val signer = unlock.make()
            unlock.keep(signer)
            val sigs = v.cases.map { case -> signer.sign(bytesFromHex(case.signedHex)) }
            unlock.end()
            signer.publicKey to sigs
        }
        assertEquals(P256.PUBLIC_KEY_BYTES, publicKey.size)
        assertEquals(4.toByte(), publicKey[0])
        for ((case, sig) in v.cases.zip(signatures)) {
            val message = bytesFromHex(case.signedHex)
            assertEquals(P256.SIGNATURE_BYTES, sig.size, case.what)
            assertTrue(P256.verify(publicKey, message, sig), case.what)
            assertTrue(Approval.verify(publicKey, message, sig), case.what)
            // Not a signature over some other message.
            assertTrue(!P256.verify(publicKey, message + byteArrayOf(0), sig), case.what)
        }
        Log.i(TAG, "signed ${signatures.size} approval vectors with ${publicKey.hex.take(18)}…")
        // The next approval finds the key the store kept.
        val again = onMain { keys.unlock(HOME, "FTW approval key test").existing()?.publicKey }
        assertContentEquals(publicKey, assertNotNull(again))
    }

    /** A fingerprint enrolled after the key was made voids it: the key is lost, never absent. */
    @Test
    fun aNewFingerprintVoidsTheKey() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("afterEnrolment") == "true")
        val keys = keychain()
        val error = runBlocking { runCatching { keys.unlock(HOME, "FTW approval key test").existing() }.exceptionOrNull() }
        Log.i(TAG, "after a new enrolment: $error")
        assertFailsWith<ApprovalKeyLost> { throw checkNotNull(error) }
        keys.forget(HOME)
    }

    private companion object {
        const val TAG = "FTWApprovalTest"
        const val HOME = "device-test-home"
    }
}
