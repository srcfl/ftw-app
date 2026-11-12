package energy.ftw.kit.store

import energy.ftw.kit.LockedStore
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.store.SealedFiles.Companion.KEY_NAME
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ReviewFixTests.swift's `aLockedKeychainLeadsToNoWrite`, as far as it reaches without AppModel. */
class ReviewFixTest {
    /**
     * Before the first unlock the store cannot answer. Nothing is then
     * written: no new wrap key over the old one, no cache key, no list of
     * homes with the others dropped. Swift then launches AppModel on the
     * same store and checks it writes nothing either; AppModel is not
     * ported, so that half waits for it.
     */
    @Test
    fun aLockedKeychainLeadsToNoWrite() {
        val store = LockedStore()
        val vault = Vault(store)
        assertFailsWith<SecureStoreUnavailable> { vault.localWrappingKey() }
        val files = SealedFiles(Files.createTempDirectory("ftw-locked-").toFile(), store)
        files.write("snapshot-s1", byteArrayOf(1, 2, 3))
        assertNull(files.read("snapshot-s1"))
        SiteList(store).put(StoredSite("s1", "Home", ByteArray(32) { 1 }, null, null, null, addedAtMs = 0, lastSeenAtMs = 0))
        assertEquals(emptyList(), store.writes)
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
        // On disk: nonce, ciphertext, tag; never the plaintext.
        val raw = dir.resolve("snapshot-s1").readBytes()
        assertEquals(12 + 3 + 16, raw.size)
        // A file renamed over another does not open: the name is sealed in.
        dir.resolve("snapshot-s1").copyTo(dir.resolve("snapshot-s2"))
        assertNull(files.read("snapshot-s2"))
        // A slash never leaves the directory.
        files.write("a/b", byteArrayOf(9))
        assertTrue(dir.resolve("a_b").isFile)
        assertContentEquals(byteArrayOf(9), files.read("a/b"))
        // A second instance on the same store reads the same files.
        assertContentEquals(byteArrayOf(1, 2, 3), SealedFiles(dir, store).read("snapshot-s1"))
        // Another key reads nothing.
        assertNull(SealedFiles(dir, MemoryStore()).read("snapshot-s1"))
        files.remove("snapshot-s1")
        assertNull(files.read("snapshot-s1"))
        files.clear()
        assertTrue(!dir.exists())
        assertNull(store.get(KEY_NAME))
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
}
