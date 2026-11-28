package energy.ftw.kit.state

import energy.ftw.kit.FakePasskeys
import energy.ftw.kit.FlakyStore
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.EnrollmentTest
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.kit.store.SiteList
import energy.ftw.kit.store.StoredSite
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The twin of StoreFailureTests.swift (iPhone pull request 190), the half
 * that reaches PairModel and AppModel: what the person sees when the store
 * cannot answer or did not keep a write. The vault's own half has its twin
 * in StoreTest.kt, which came first (b98f1d4).
 */
class StoreFailureTests {
    private val v3 = EnrollmentTest.V3

    private fun TestScope.app(store: FlakyStore, passkeys: FakePasskeys?): AppModel =
        // No endpoint, so no test here ever reaches FTW Cloud.
        AppModel(
            store, files = null, passkeys = passkeys, scope = backgroundScope, scheduler = ManualScheduler(),
            build = "t", ua = "t", cloudEndpoint = null, makeSocket = noSockets,
        )

    private val site = StoredSite(
        "s1", "Home", ByteArray(32) { 1 }, ByteArray(32) { 2 }, null, null,
        cloudHome = "fjzyr67buzpyncqmjliwgezvde", addedAtMs = 0, lastSeenAtMs = 0,
    )

    /**
     * Pairing while the store cannot answer says to try again, asks for no
     * passkey, writes nothing and opens no home.
     */
    @Test
    fun pairingWithAnUnreadableKeychainSaysTryAgain() = runTest {
        val store = FlakyStore()
        store.unreadable = true
        val passkeys = FakePasskeys()
        val app = app(store, passkeys)
        val pair = PairModel(app, MemoryDefaults())
        val t = task { pair.pair(v3) }
        testScheduler.runCurrent()
        t.value
        assertEquals(NodeWords.text("That didn't work. Try scanning again."), pair.message)
        assertEquals(PairModel.Stage.INTRO, pair.stage)
        assertNull(app.home)
        assertTrue(passkeys.registrations == 0 && passkeys.assertions.isEmpty())
        assertTrue(store.writes.isEmpty(), "${store.writes}")
    }

    /** A home the store did not keep is not opened: pairing says to try again. */
    @Test
    fun pairingThatCouldNotKeepTheHomeSaysTryAgain() = runTest {
        val store = FlakyStore()
        store.refuses = { it == SiteList.SITES_KEY }
        val app = app(store, null)
        val pair = PairModel(app, MemoryDefaults())
        val t = task { pair.pair(v3) }
        testScheduler.runCurrent()
        t.value
        assertEquals(NodeWords.text("That didn't work. Try scanning again."), pair.message)
        assertNull(app.home)
        assertTrue(app.sites.all().isEmpty())
    }

    /**
     * A paired phone whose key cannot be read takes the locked path on
     * connecting. Once the store answers, the key is the one the box trusts.
     */
    @Test
    fun connectingWithAnUnreadableKeyTakesTheLockedPath() = runTest {
        val store = FlakyStore()
        val app = app(store, null)
        app.pairing.pair(v3)
        val trusted = assertNotNull(app.vault.devicePublic)
        val written = store.writes.toList()

        store.unreadableKeys = setOf(Vault.VAULT_KEY)
        app.launch()
        app.connect()
        assertEquals(AppWords.text(Vault.LOCKED_HELP), app.connectHelp)
        assertEquals(written, store.writes.filter { it != SiteList.CURRENT_KEY })

        store.unreadableKeys = emptySet()
        assertContentEquals(trusted, app.vault.devicePublic)
    }

    /** A key that is there but does not read says how to get back in, on connecting and on pairing, and stays. */
    @Test
    fun aKeyThatDoesNotReadSaysRemoveThisPhone() = runTest {
        val store = FlakyStore()
        val passkeys = FakePasskeys()
        val app = app(store, passkeys)
        val broken = """{"publicKey":7}""".encodeToByteArray()
        app.sites.put(site)
        store.put(Vault.VAULT_KEY, broken)

        app.launch()
        app.connect()
        assertEquals(AppWords.text(Vault.UNREADABLE_HELP), app.connectHelp)

        val pair = PairModel(app, MemoryDefaults())
        val t = task { pair.pair(v3) }
        testScheduler.runCurrent()
        t.value
        assertEquals(AppWords.text(Vault.UNREADABLE_HELP), pair.message)
        assertTrue(passkeys.registrations == 0 && passkeys.assertions.isEmpty())
        assertContentEquals(broken, store.get(Vault.VAULT_KEY))

        app.leave()
        assertFalse(app.vault.isEnrolled)
    }

    /**
     * Stopping FTW Cloud is a privacy choice. One the store did not keep,
     * or could not read the homes to keep, is not claimed: what this
     * session shows is what the next start keeps.
     */
    @Test
    fun aCloudChoiceTheStoreDidNotKeepIsNotClaimed() = runTest {
        for (unreadable in listOf(false, true)) {
            val store = FlakyStore()
            val app = app(store, null)
            app.pairing.pair(v3)
            app.launch()
            if (unreadable) store.unreadableKeys = setOf(SiteList.SITES_KEY) else store.refuses = { it == SiteList.SITES_KEY }
            app.pauseCloud()
            store.unreadableKeys = emptySet()
            val restarted = app(store, null)
            restarted.launch()
            assertNotNull(restarted.home)
            assertEquals(restarted.cloudPaused, app.cloudPaused, "unreadable: $unreadable")
            assertEquals(CloudWords.text("Not saved. Your earlier choice stands. Try again."), app.cloudChoiceHelp)

            // Tried again once the store keeps it, the choice holds and
            // survives the next start.
            store.refuses = { false }
            app.pauseCloud()
            assertTrue(app.cloudPaused && app.cloudChoiceHelp == null)
            val again = app(store, null)
            again.launch()
            assertTrue(again.cloudPaused)
        }
    }

    /** An assistant's QR while the store cannot answer says to try again, not that this phone has no home. */
    @Test
    fun anAssistantsQRWithAnUnreadableKeychainSaysTryAgain() = runTest {
        val store = FlakyStore()
        val app = app(store, null)
        app.pairing.pair(v3)
        store.unreadableKeys = setOf(Vault.VAULT_KEY)
        val pair = PairModel(app, MemoryDefaults())
        val t = task { pair.pair("https://app.ftw.energy/a#r1.b2ZmZXI") }
        testScheduler.runCurrent()
        t.value
        assertEquals(NodeWords.text("That didn't work. Try scanning again."), pair.message)
        assertNull(app.accessLink)

        // A record that does not decode says how to get back in instead.
        store.unreadableKeys = emptySet()
        store.put(Vault.VAULT_KEY, """{"publicKey":7}""".encodeToByteArray())
        val again = PairModel(app, MemoryDefaults())
        val u = task { again.pair("https://app.ftw.energy/a#r1.b2ZmZXI") }
        testScheduler.runCurrent()
        u.value
        assertEquals(AppWords.text(Vault.UNREADABLE_HELP), again.message)
        assertNull(app.accessLink)
    }
}
