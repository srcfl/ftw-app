package energy.ftw.app.access

import android.hardware.biometrics.BiometricPrompt
import energy.ftw.kit.access.AccessWords
import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.ApprovalCancelled
import energy.ftw.kit.access.ApprovalKeyLost
import energy.ftw.kit.access.ApprovalLocked
import energy.ftw.kit.access.ApprovalSigningFailed
import energy.ftw.kit.access.SignedFor
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.shared.Words
import kotlinx.coroutines.test.runTest
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The keychain's rules on the JVM, with the Keystore and the sheet behind
 * their seams: a JDK P-256 key for each alias, and a sheet that says yes
 * or no. The Keystore itself is proven on a device
 * (`ApprovalKeychainOnDeviceTest`). The iPhone's `ApprovalKeychain` has no
 * test of its own; these are Android's.
 */
class ApprovalKeychainTest {
    private class FakeKeys : ApprovalKeychain.Keys {
        val held = LinkedHashMap<String, KeyPair>()
        val voided = mutableSetOf<String>()
        var missing: Exception? = null

        override fun missing(): Exception? = missing

        override fun make(alias: String): ByteArray {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            held[alias] = pair
            return ApprovalKeychain.sec1(pair.public as ECPublicKey)
        }

        override fun publicKey(alias: String): ByteArray? = held[alias]?.let { ApprovalKeychain.sec1(it.public as ECPublicKey) }

        override fun startSigning(alias: String): Signature {
            if (alias in voided) throw UnrecoverableKeyException("void")
            val pair = held[alias] ?: throw UnrecoverableKeyException("none")
            return Signature.getInstance("SHA256withECDSA").apply { initSign(pair.private) }
        }

        override fun delete(alias: String) {
            held.remove(alias)
        }

        override fun aliases(): List<String> = held.keys.toList()
    }

    private class FakeSheet : ApprovalKeychain.Sheet {
        val reasons = mutableListOf<String>()
        var answer: Exception? = null

        override suspend fun authorize(signature: Signature, reason: String) {
            reasons += reason
            answer?.let { throw it }
        }
    }

    private val store = MemoryStore()
    private val keys = FakeKeys()
    private val sheet = FakeSheet()
    private val keychain = ApprovalKeychain(store, keys, sheet)
    private val signedFor = SignedFor(ByteArray(32) { 7 }, "abcdefgh")

    @Test
    fun aKeyIsMadeKeptAndSignsWhatTheBoxChecks() = runTest {
        val unlock = keychain.unlock("home1", "Approve Claude")
        assertNull(unlock.existing())
        val signer = unlock.make()
        assertEquals(Approval.PUB_BYTES, signer.publicKey.size)
        assertEquals(4.toByte(), signer.publicKey[0])
        unlock.keep(signer)
        val msg = Approval.keySetBytes(signedFor, 1_792_000_000_000, signer.publicKey)
        val sig = signer.sign(msg)
        assertEquals(Approval.SIG_BYTES, sig.size)
        assertTrue(Approval.verify(signer.publicKey, msg, sig))
        // One sheet per signature, with the approval's reason.
        signer.sign(msg)
        assertEquals(listOf("Approve Claude", "Approve Claude"), sheet.reasons)
        unlock.end()

        // The next approval finds the same key under the home.
        val again = keychain.unlock("home1", "Approve")
        assertContentEquals(signer.publicKey, assertNotNull(again.existing()).publicKey)
        assertEquals(1, keys.held.size)
    }

    /** A new enrolment voids the key: the phone says the key is lost, never that it has none. */
    @Test
    fun aVoidedKeyIsALostKey() = runTest {
        val unlock = keychain.unlock("home1", "r")
        val signer = unlock.make()
        unlock.keep(signer)
        keys.voided += keys.held.keys
        assertFailsWith<ApprovalKeyLost> { keychain.unlock("home1", "r").existing() }
        // A signer from before the enrolment cannot sign either.
        assertFailsWith<ApprovalKeyLost> { signer.sign(byteArrayOf(1)) }
        // The handle outlived its key altogether.
        keys.held.clear()
        assertFailsWith<ApprovalKeyLost> { keychain.unlock("home1", "r").existing() }
    }

    @Test
    fun aClosedSheetSignsNothing() = runTest {
        val unlock = keychain.unlock("home1", "r")
        val signer = unlock.make()
        sheet.answer = ApprovalCancelled()
        assertFailsWith<ApprovalCancelled> { signer.sign(byteArrayOf(1)) }
        sheet.answer = ApprovalLocked()
        assertFailsWith<ApprovalLocked> { signer.sign(byteArrayOf(1)) }
    }

    @Test
    fun anEndedApprovalSignsNothingAndDropsWhatItDidNotKeep() = runTest {
        val unlock = keychain.unlock("home1", "r")
        val kept = unlock.make()
        unlock.keep(kept)
        val loose = unlock.make()
        assertEquals(2, keys.held.size)
        unlock.end()
        assertEquals(1, keys.held.size)
        assertFailsWith<ApprovalSigningFailed> { kept.sign(byteArrayOf(1)) }
        assertFailsWith<ApprovalSigningFailed> { loose.sign(byteArrayOf(1)) }
        assertTrue(sheet.reasons.isEmpty())
    }

    /** A replacement waits beside the key until the box holds it, then takes its place. */
    @Test
    fun aReplacementWaitsThenTakesThePlace() = runTest {
        val first = keychain.unlock("home1", "r")
        val old = first.make()
        first.keep(old)
        first.end()

        val second = keychain.unlock("home1", "r")
        val fresh = second.make()
        second.keepPending(fresh)
        second.end()
        assertEquals(2, keys.held.size)
        val third = keychain.unlock("home1", "r")
        assertContentEquals(old.publicKey, assertNotNull(third.existing()).publicKey)
        assertContentEquals(fresh.publicKey, assertNotNull(third.pending()).publicKey)
        third.promote()
        assertContentEquals(fresh.publicKey, assertNotNull(third.existing()).publicKey)
        assertNull(third.pending())
        assertEquals(1, keys.held.size)

        // Refused by the box: the replacement goes, the key stays.
        val other = third.make()
        third.keepPending(other)
        third.dropPending()
        assertNull(third.pending())
        assertContentEquals(fresh.publicKey, assertNotNull(third.existing()).publicKey)
        assertEquals(1, keys.held.size)
    }

    @Test
    fun forgettingAHomeDeletesItsKeysAndNoOther() = runTest {
        for (home in listOf("home1", "home2")) {
            val u = keychain.unlock(home, "r")
            u.keep(u.make())
            u.keepPending(u.make())
            u.end()
        }
        assertEquals(4, keys.held.size)
        keychain.forget("home1")
        assertEquals(2, keys.held.size)
        assertNull(keychain.unlock("home1", "r").existing())
        assertNotNull(keychain.unlock("home2", "r").existing())
        assertNull(store.get(ApprovalKeychain.account("home1")))
        assertNull(store.get(ApprovalKeychain.pendingAccount("home1")))
    }

    /**
     * A store that cannot answer cannot say which alias it kept: the home's
     * keys still go from the Keystore, by the home in their alias, and no
     * other home's do.
     */
    @Test
    fun forgettingWhileTheStoreCannotAnswerLeavesNoKey() = runTest {
        val flaky = object : SecureStore {
            val held = MemoryStore()
            var unreadable = false

            override fun get(key: String): ByteArray? = if (unreadable) null else held.get(key)

            override fun read(key: String): ByteArray? = if (unreadable) throw SecureStoreUnavailable(-1) else held.get(key)

            override fun put(key: String, value: ByteArray) = held.put(key, value)

            override fun remove(key: String) = held.remove(key)
        }
        val keychain = ApprovalKeychain(flaky, keys, sheet)
        for (home in listOf("home1", "home2")) {
            val u = keychain.unlock(home, "r")
            u.keep(u.make())
            u.keepPending(u.make())
            u.end()
        }
        flaky.unreadable = true
        keychain.forget("home1")
        assertEquals(2, keys.held.size)
        assertTrue(keys.held.keys.all { it.startsWith(ApprovalKeychain.homePrefix("home2")) })
        flaky.unreadable = false
        assertNull(flaky.get(ApprovalKeychain.account("home1")))
        assertNotNull(keychain.unlock("home2", "r").existing())
    }

    /** StrongBox that will not take the key, by either exception a phone throws, falls back to the TEE. */
    @Test
    fun strongBoxFallsBackToTheTee() {
        val asked = mutableListOf<Boolean>()
        assertEquals("tee", ApprovalKeychain.strongBoxOrTee(true) { box -> asked += box; if (box) throw java.security.ProviderException("no StrongBox") else "tee" })
        assertEquals(listOf(true, false), asked)
        asked.clear()
        assertEquals("tee", ApprovalKeychain.strongBoxOrTee(false) { box -> asked += box; "tee" })
        assertEquals(listOf(false), asked)
        // Any other failure is not StrongBox's and is not retried.
        assertFailsWith<IllegalStateException> { ApprovalKeychain.strongBoxOrTee(true) { throw IllegalStateException() } }
    }

    /** The sheet answers once: a Cancel tap and a later error, or a success and a later cancel, give the first. */
    @Test
    fun theSheetAnswersOnce() {
        val answers = mutableListOf<Exception?>()
        SheetAnswer { answers += it }.apply {
            cancelled()
            error(BiometricPrompt.BIOMETRIC_ERROR_CANCELED)
            succeeded()
        }
        SheetAnswer { answers += it }.apply {
            succeeded()
            cancelled()
        }
        SheetAnswer { answers += it }.error(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT)
        assertEquals(3, answers.size)
        assertTrue(answers[0] is ApprovalCancelled)
        assertNull(answers[1])
        assertTrue(answers[2] is ApprovalLocked)
    }

    /** No strong biometric: the phone says to set one up, in both languages. */
    @Test
    fun noBiometricSaysToSetOneUp() = runTest {
        keys.missing = BiometricMissing()
        AccessWords.biometry = "Fingerprint Unlock"
        val e = assertFailsWith<BiometricMissing> { keychain.unlock("home1", "r") }
        AppWords.withLanguage(Words.Language.EN) {
            assertEquals("Set up Fingerprint Unlock on this phone to approve from it, or approve on your box's page.", e.help)
        }
        AppWords.withLanguage(Words.Language.SV) {
            assertEquals("Ställ in Fingerprint Unlock på telefonen för att godkänna från den, eller godkänn på boxens sida.", e.help)
            assertEquals("Avbryt", AccessWords.text("Cancel"))
        }
    }

    /** The sheet's errors as `LAError`'s map on iPhone: a cancel is a cancel, a lockout a lockout. */
    @Test
    fun theSheetsErrorsMeanWhatTheiPhonesDo() {
        for (code in listOf(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED)) {
            assertTrue(ApprovalKeychain.sheetError(code) is ApprovalCancelled, "$code")
        }
        for (code in listOf(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT, BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT)) {
            assertTrue(ApprovalKeychain.sheetError(code) is ApprovalLocked, "$code")
        }
        for (code in listOf(BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS, BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT, BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE)) {
            assertTrue(ApprovalKeychain.sheetError(code) is BiometricMissing, "$code")
        }
        assertTrue(ApprovalKeychain.sheetError(BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT) is ApprovalSigningFailed)
        assertTrue(ApprovalKeychain.meaning(UnrecoverableKeyException()) is ApprovalKeyLost)
        assertTrue(ApprovalKeychain.meaning(IllegalStateException()) is ApprovalSigningFailed)
    }
}
