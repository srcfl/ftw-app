package energy.ftw.kit.store

import energy.ftw.kit.FakePasskeys
import kotlinx.coroutines.test.runTest
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.state.noSockets
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.FlakyStore
import energy.ftw.kit.LockedStore
import energy.ftw.kit.identity.EnrollmentTest
import energy.ftw.kit.identity.Pairing
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words.Language
import energy.ftw.kit.runNow
import energy.ftw.kit.store.SealedFiles.Companion.KEY_NAME
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Not in Swift, whose Vault reads its record with `get`: a store that cannot
 * answer, or did not keep a write, never passes for an empty vault or a
 * stored key.
 */
class StoreFailureTest {
    private val site = StoredSite("s1", "Home", ByteArray(32) { 1 }, null, null, null, addedAtMs = 0, lastSeenAtMs = 0)

    /** The device key a box trusts is never written over because a read failed. */
    @Test
    fun anUnreadableStoreNeverReadsAsAnEmptyVault() {
        val store = FlakyStore()
        val vault = Vault(store)
        val local = vault.localWrappingKey()
        val trusted = vault.deviceKey(local).publicKey
        store.unreadable = true
        assertFailsWith<SecureStoreUnavailable> { vault.isEnrolled }
        assertFailsWith<SecureStoreUnavailable> { vault.deviceKey(local) }
        assertFailsWith<SecureStoreUnavailable> { vault.userHandle() }
        assertFailsWith<SecureStoreUnavailable> { runNow { Pairing(vault, SiteList(store), FakePasskeys()).pair(EnrollmentTest.V3) } }
        store.unreadable = false
        assertContentEquals(trusted, vault.deviceKey(local).publicKey)
        assertTrue(SiteList(store).all().isEmpty())
    }

    /** A record that is there but does not read is not absence: it stays until the phone signs out. */
    @Test
    fun aRecordThatDoesNotReadIsNotReplaced() {
        val store = MemoryStore()
        val vault = Vault(store)
        val local = vault.localWrappingKey()
        val broken = """{"publicKey":7}""".encodeToByteArray()
        store.put(Vault.VAULT_KEY, broken)
        assertEquals("E_VAULT_UNREADABLE", assertFailsWith<Vault.VaultError> { vault.deviceKey(local) }.code)
        assertEquals("E_VAULT_UNREADABLE", assertFailsWith<Vault.VaultError> { vault.isEnrolled }.code)
        // The way out is Settings' Remove this phone, in the iPhone's words
        // (srcfl/ftw-app#190).
        AppWords.withLanguage(Language.EN) {
            assertEquals(
                "This phone can no longer read its key. Choose Remove this phone, then pair it again.",
                assertFailsWith<Vault.VaultError> { vault.deviceKey(local) }.help,
            )
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals(
                "Telefonen kan inte längre läsa sin nyckel. Välj Ta bort den här telefonen och parkoppla den sedan igen.",
                assertFailsWith<Vault.VaultError> { vault.deviceKey(local) }.help,
            )
        }
        assertContentEquals(broken, store.get(Vault.VAULT_KEY))
        vault.reset()
        assertFalse(vault.isEnrolled)
        vault.deviceKey(vault.localWrappingKey())
        assertTrue(vault.isEnrolled)
    }

    /** Each write a lost value would strand the person over throws when the store did not keep it. */
    @Test
    fun aWriteTheStoreDidNotKeepFails() {
        fun refusing(key: String) = FlakyStore().apply { refuses = { it == key } }

        val noRecord = refusing(Vault.VAULT_KEY)
        val vault = Vault(noRecord)
        assertFailsWith<SecureStoreUnavailable> { vault.deviceKey(vault.localWrappingKey()) }
        assertFalse(vault.isEnrolled)

        assertFailsWith<SecureStoreUnavailable> { Vault(refusing(Vault.LOCAL_WRAP_KEY)).localWrappingKey() }
        assertFailsWith<SecureStoreUnavailable> { Vault(refusing(Vault.USER_HANDLE_KEY)).userHandle() }
        assertFailsWith<SecureStoreUnavailable> { SiteList(refusing(SiteList.SITES_KEY)).put(site) }

        // Pairing returns a home only once it is stored.
        val noSites = refusing(SiteList.SITES_KEY)
        assertFailsWith<SecureStoreUnavailable> { runNow { Pairing(Vault(noSites), SiteList(noSites), FakePasskeys()).pair(EnrollmentTest.V3) } }
        assertTrue(SiteList(noSites).all().isEmpty())

        // No cache key kept, so nothing is sealed under one that is gone.
        val dir = Files.createTempDirectory("ftw-unkept-").toFile()
        val files = SealedFiles(dir, refusing(KEY_NAME))
        files.write("snapshot-s1", byteArrayOf(1, 2, 3))
        assertNull(files.writeLater("snapshot-s2", byteArrayOf(1)))
        assertNull(files.read("snapshot-s1"))
        assertFalse(dir.resolve("sealed/snapshot-s1").exists())
    }
}

/** Not in Swift, whose tests reach these through AppModel and the caches: the store, the homes and the sealed files on their own. */
class StoreTest {
    private fun site(id: String, label: String = "Home") =
        StoredSite(id, label, ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(16) { 3 }, "10.0.0.2:8080", "fjzyr67buzpyncqmjliwgezvde", 1, 2)

    @Test
    fun homesAreAddedReplacedAndChosen() {
        val store = MemoryStore()
        val sites = SiteList(store)
        assertNull(sites.current())
        sites.put(site("a"))
        sites.put(site("b", "Cabin").copy(cloudPaused = true, pairingCode = null, lanHint = null))
        assertEquals(site("a"), sites.current())
        sites.setCurrent("b")
        assertEquals("Cabin", sites.current()?.label)
        assertEquals(true, sites.get("b")?.cloudPaused)
        assertNull(sites.get("b")?.pairingCode)
        sites.update("a") { it.copy(label = "House") }
        assertEquals(listOf("b", "a"), sites.all().map { it.siteId })
        assertEquals("House", sites.get("a")?.label)
        // A pointer left behind after its row is gone is ignored.
        store.put(SiteList.SITES_KEY, store.get(SiteList.SITES_KEY)!!.decodeToString().replace("\"b\"", "\"c\"").encodeToByteArray())
        assertEquals("c", sites.all().first().siteId)
        assertEquals("c", sites.current()?.siteId)
        sites.clear()
        assertTrue(sites.all().isEmpty())
        assertEquals(emptyList(), store.keys)
    }

    @Test
    fun aHomeIsStoredAsSwiftsCodableWritesIt() {
        val store = MemoryStore()
        SiteList(store).put(site("a").copy(lanHint = null))
        val json = store.get(SiteList.SITES_KEY)!!.decodeToString()
        assertEquals(
            """[{"siteId":"a","label":"Home","boxStaticKey":"AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",""" +
                """"rendezvousSecret":"AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=","pairingCode":"AwMDAwMDAwMDAwMDAwMDAw==",""" +
                """"cloudHome":"fjzyr67buzpyncqmjliwgezvde","addedAtMs":1,"lastSeenAtMs":2}]""",
            json,
        )
        // A row Swift wrote, with a whole Double for its times, reads back.
        store.put(SiteList.SITES_KEY, json.replace("\"addedAtMs\":1", "\"addedAtMs\":1.0").encodeToByteArray())
        assertEquals(1L, SiteList(store).get("a")?.addedAtMs)
        // One row that is not a row loses the list, as JSONDecoder loses it.
        store.put(SiteList.SITES_KEY, "[{\"siteId\":\"a\"}]".encodeToByteArray())
        assertTrue(SiteList(store).all().isEmpty())
    }

    @Test
    fun sealedFilesOpenUnderTheirOwnNameAndKey() {
        val dir = Files.createTempDirectory("ftw-sealed-").toFile()
        val store = MemoryStore()
        val files = SealedFiles(dir, store)
        assertNull(files.read("snapshot-s1"))
        files.write("snapshot-s1", byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(1, 2, 3), files.read("snapshot-s1"))
        assertEquals(32, store.get(KEY_NAME)?.size)
        // On disk, in sealed/: nonce, ciphertext, tag; never the plaintext.
        val sealed = dir.resolve("sealed")
        val raw = sealed.resolve("snapshot-s1").readBytes()
        assertEquals(12 + 3 + 16, raw.size)
        // A file renamed over another does not open: the name is sealed in.
        sealed.resolve("snapshot-s1").copyTo(sealed.resolve("snapshot-s2"))
        assertNull(files.read("snapshot-s2"))
        // A slash never leaves the directory.
        files.write("a/b", byteArrayOf(9))
        assertTrue(sealed.resolve("a_b").isFile)
        assertContentEquals(byteArrayOf(9), files.read("a/b"))
        // A second instance on the same store reads the same files.
        assertContentEquals(byteArrayOf(1, 2, 3), SealedFiles(dir, store).read("snapshot-s1"))
        // Another key reads nothing.
        assertNull(SealedFiles(dir, MemoryStore()).read("snapshot-s1"))
        files.remove("snapshot-s1")
        assertNull(files.read("snapshot-s1"))
        files.clear()
        assertTrue(!sealed.exists())
        assertNull(store.get(KEY_NAME))
    }

    /**
     * The directory passed in may be `noBackupFilesDir` itself: clearing
     * takes only `sealed/`, and opening sweeps what a crash cut short.
     */
    @Test
    fun sealedFilesKeepToTheirOwnSubdirectory() {
        val dir = Files.createTempDirectory("ftw-nobackup-").toFile()
        val other = dir.resolve("other-part-of-the-app").apply { writeText("keep") }
        val store = MemoryStore()
        SealedFiles(dir, store).write("snapshot-s1", byteArrayOf(1, 2, 3))
        val sealed = dir.resolve("sealed")
        val leftover = sealed.resolve(".snapshot-s1-123456.tmp").apply { writeBytes(byteArrayOf(0)) }
        val files = SealedFiles(dir, store)
        assertFalse(leftover.exists())
        assertContentEquals(byteArrayOf(1, 2, 3), files.read("snapshot-s1"))
        files.clear()
        assertFalse(sealed.exists())
        assertTrue(dir.isDirectory)
        assertEquals("keep", other.readText())
    }

    @Test
    fun laterWritesLandInOrder() {
        val dir = Files.createTempDirectory("ftw-sealed-").toFile()
        val files = SealedFiles(dir, MemoryStore())
        val writes = (1..20).map { files.writeLater("last", byteArrayOf(it.toByte())) }
        writes.forEach { assertNotNull(it).get() }
        assertContentEquals(byteArrayOf(20), files.read("last"))
        files.writeJson("json", buildJsonObject { put("a", 1) }, wait = false)
        files.writeJson("json2", buildJsonObject { put("b", "x") })
        assertEquals(JsonPrimitive("x"), (files.readJson("json2") as kotlinx.serialization.json.JsonObject)["b"])
        assertNull(SealedFiles(dir, LockedStore()).writeLater("x", byteArrayOf(1)))
    }

    /**
     * Stopping FTW Cloud is a privacy choice. One the store did not keep,
     * or could not read the homes to keep, is not claimed: what this
     * session shows is what the next start keeps. From the iPhone's
     * StoreFailureTests (srcfl/ftw-app#190).
     */
    @Test
    fun aCloudChoiceTheStoreDidNotKeepIsNotClaimed() = runTest {
        for (unreadable in listOf(false, true)) {
            val store = FlakyStore()
            fun app() = AppModel(store, null, null, backgroundScope, ManualScheduler(), build = "test", ua = "test", makeSocket = noSockets)
            val app = app()
            runNow { app.pairing.pair(EnrollmentTest.V3) }
            app.launch()
            if (unreadable) store.unreadableKeys = setOf(SiteList.SITES_KEY) else store.refuses = { it == SiteList.SITES_KEY }
            app.pauseCloud()
            store.unreadableKeys = emptySet()
            val restarted = app()
            restarted.launch()
            assertNotNull(restarted.home)
            assertEquals(restarted.cloudPaused, app.cloudPaused, "unreadable: $unreadable")
            assertEquals(CloudWords.text("Not saved. Your earlier choice stands. Try again."), app.cloudChoiceHelp)

            // Tried again once the store keeps it, the choice holds and
            // survives the next start.
            store.refuses = { false }
            app.pauseCloud()
            assertTrue(app.cloudPaused && app.cloudChoiceHelp == null)
            val again = app()
            again.launch()
            assertTrue(again.cloudPaused)
        }
    }
}
