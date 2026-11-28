package energy.ftw.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import energy.ftw.app.access.ApprovalKeychain
import energy.ftw.app.platform.KeystoreStore
import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.ApprovalKeyLost
import energy.ftw.kit.checks.ApprovalVectors
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.shared.crypto.P256
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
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
    private lateinit var screen: OnScreen

    @Before
    fun open() {
        screen = OnScreen()
    }

    @After
    fun close() {
        screen.close()
    }

    private fun keychain(): ApprovalKeychain {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return ApprovalKeychain(context, KeystoreStore(context), { screen.activity })
    }

    private fun vectors(): ApprovalVectors {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return ApprovalVectors.parse(assets.open(ApprovalVectors.FILE).use { it.readBytes().decodeToString() })
    }

    @Test
    fun aKeySignsTheApprovalVectors() {
        val keys = keychain()
        keys.forget(HOME)
        val v = vectors()
        val (publicKey, signatures) = screen.onMain {
            val unlock = keys.unlock(HOME, "FTW approval key test")
            assertNull(unlock.existing())
            val signer = unlock.make()
            unlock.keep(signer)
            val sigs = v.cases.map { case -> signer.sign(bytesFromHex(case.signedHex)) }
            unlock.end()
            signer.publicKey to sigs
        }.getOrThrow()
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
        val again = screen.onMain { keys.unlock(HOME, "FTW approval key test").existing()?.publicKey }.getOrThrow()
        assertContentEquals(publicKey, assertNotNull(again))
    }

    /**
     * Forgetting a home leaves no key of it in the Keystore: neither the
     * kept key, the replacement waiting beside it, nor one made and never
     * kept, and not when the store cannot say which alias it kept. Another
     * home's key stays.
     */
    @Test
    fun forgettingAHomeLeavesNoKeystoreKey() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = object : SecureStore {
            val held = MemoryStore()
            var unreadable = false

            override fun get(key: String): ByteArray? = if (unreadable) null else held.get(key)

            override fun read(key: String): ByteArray? = if (unreadable) throw SecureStoreUnavailable(-1) else held.get(key)

            override fun put(key: String, value: ByteArray) = held.put(key, value)

            override fun remove(key: String) = held.remove(key)
        }
        val keys = ApprovalKeychain(context, store, { screen.activity })
        fun held(home: String) = keystoreAliases().filter { it.startsWith(ApprovalKeychain.homePrefix(home)) }
        for (unreadable in listOf(false, true)) {
            for (home in listOf(FORGOTTEN, OTHER)) {
                screen.onMain {
                    val unlock = keys.unlock(home, "FTW approval key test")
                    unlock.keep(unlock.make())
                    unlock.keepPending(unlock.make())
                    unlock.make() // never kept: goes when the approval ends
                    unlock.end()
                }.getOrThrow()
            }
            assertEquals(2, held(FORGOTTEN).size, "unreadable: $unreadable")
            store.unreadable = unreadable
            keys.forget(FORGOTTEN)
            store.unreadable = false
            assertTrue(held(FORGOTTEN).isEmpty(), "unreadable: $unreadable, left ${held(FORGOTTEN)}")
            assertEquals(2, held(OTHER).size, "unreadable: $unreadable")
            assertNull(store.get(ApprovalKeychain.account(FORGOTTEN)))
            assertNull(store.get(ApprovalKeychain.pendingAccount(FORGOTTEN)))
            keys.forget(OTHER)
            assertTrue(held(OTHER).isEmpty())
        }
        Log.i(TAG, "forget left ${keystoreAliases().count { it.startsWith(ApprovalKeychain.ALIAS_PREFIX) }} approval keys")
    }

    private fun keystoreAliases(): List<String> = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.aliases().toList()

    /** A fingerprint enrolled after the key was made voids it: the key is lost, never absent. */
    @Test
    fun aNewFingerprintVoidsTheKey() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("afterEnrolment") == "true")
        val keys = keychain()
        // The key is still in the Keystore: void, not gone.
        assertTrue(keystoreAliases().any { it.startsWith(ApprovalKeychain.homePrefix(HOME)) })
        val error = runBlocking { runCatching { keys.unlock(HOME, "FTW approval key test").existing() }.exceptionOrNull() }
        Log.i(TAG, "after a new enrolment: $error")
        assertFailsWith<ApprovalKeyLost> { throw checkNotNull(error) }
        keys.forget(HOME)
    }

    private companion object {
        const val TAG = "FTWApprovalTest"
        const val HOME = "device-test-home"
        // Homes of their own, so the key the vectors test keeps for the
        // enrolment run is never among those forgotten here.
        const val FORGOTTEN = "device-test-forgotten-home"
        const val OTHER = "device-test-other-home"
    }
}
