package energy.ftw.app.platform

import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.wire.support.hex
import java.io.File
import java.security.KeyStoreException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The secure store's sealing, its files and its answers, on the JVM: a
 * plain AES key stands for the Keystore's, and the files are real ones in
 * a temporary directory.
 *
 * Only a device can prove the rest: that the Keystore makes and keeps the
 * key without asking for the screen lock, so a cold start reads before any
 * prompt; that it picks a 12-byte nonce; that `noBackupFilesDir` stays out
 * of backups and transfers; and how the Keystore fails before the first
 * unlock.
 */
class KeystoreStoreTest {
    private val root: File = createTempDirectory("secure").toFile()
    private val dir = File(root, "secure")

    @AfterTest
    fun clean() {
        root.setWritable(true)
        root.deleteRecursively()
    }

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** A store over [dir] whose Keystore holds [key]. */
    private fun store(key: SecretKey, made: Boolean = false) = KeystoreStore(KeystoreStore.Dir(dir)) { KeystoreStore.StoreKey(key, made) }

    private fun file(name: String) = File(dir, name.encodeToByteArray().hex)

    private fun unavailable(status: Int, block: () -> Unit) =
        assertEquals(SecureStoreUnavailable(status), assertFailsWith<SecureStoreUnavailable> { block() })

    private val bytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)

    @Test
    fun aValueComesBackAsWrittenAlsoInTheNextProcess() {
        val key = aesKey()
        val store = store(key, made = true)
        store.write("device-key", bytes)
        assertContentEquals(bytes, store.read("device-key"))
        assertContentEquals(bytes, store.get("device-key"))
        // A new process opens what the disk holds.
        assertContentEquals(bytes, store(key).read("device-key"))
    }

    @Test
    fun anEmptyValueReadsBackEmptyNotAbsent() {
        val key = aesKey()
        store(key).write("empty", ByteArray(0))
        assertContentEquals(ByteArray(0), store(key).read("empty"))
    }

    @Test
    fun valuesAreCopiedInAndOut() {
        val store = store(aesKey())
        val value = bytes.copyOf()
        store.write("k", value)
        value[0] = 99
        val out = store.read("k")!!
        out[1] = 99
        assertContentEquals(bytes, store.read("k"))
    }

    @Test
    fun theDiskHoldsTheNonceTheSealAndNoPlainText() {
        store(aesKey()).write("k", bytes)
        val sealed = file("k").readBytes()
        assertEquals(12 + bytes.size + 16, sealed.size)
        assertFalse(sealed.toList().windowed(bytes.size).any { it == bytes.toList() })
        // Nothing but the value's own file: the temporary one was renamed.
        assertEquals(listOf(file("k").name), dir.list()!!.toList())
    }

    @Test
    fun onlyAMissingValueIsAbsentAndItCostsTheKeystoreNothing() {
        val store = KeystoreStore(KeystoreStore.Dir(dir)) { throw KeyStoreException("not unlocked") }
        assertNull(store.read("nothing"))
        assertNull(store.get("nothing"))
    }

    @Test
    fun aDiskThatCannotBeReadSaysSo() {
        val key = aesKey()
        store(key).write("device-key", bytes)
        // The entry is there and cannot be read: a directory in its place.
        file("device-key").delete()
        file("device-key").mkdirs()
        val fresh = store(key)
        unavailable(KeystoreStore.DISK) { fresh.read("device-key") }
        assertNull(fresh.get("device-key"))
    }

    @Test
    fun aCorruptEntrySaysSo() {
        val key = aesKey()
        store(key).write("device-key", bytes)
        val sealed = file("device-key").readBytes()
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        file("device-key").writeBytes(sealed)
        file("short").apply { writeBytes(ByteArray(27)) }
        val fresh = store(key)
        unavailable(KeystoreStore.SEAL) { fresh.read("device-key") }
        unavailable(KeystoreStore.SEAL) { fresh.read("short") }
        assertNull(fresh.get("device-key"))
    }

    @Test
    fun aValueUnderAnotherNameDoesNotOpen() {
        val key = aesKey()
        store(key).write("a", bytes)
        file("a").copyTo(file("b"))
        unavailable(KeystoreStore.SEAL) { store(key).read("b") }
    }

    @Test
    fun aDiskThatCannotKeepAValueSaysSoAndTheOldValueStands() {
        val key = aesKey()
        val store = store(key)
        store.write("sites", bytes)
        dir.setWritable(false)
        try {
            unavailable(KeystoreStore.DISK) { store.write("sites", byteArrayOf(7)) }
            assertContentEquals(bytes, store.read("sites"))
        } finally {
            dir.setWritable(true)
        }
        // No directory to be had at all.
        File(root, "taken").writeText("a file where the directory goes")
        val nowhere = KeystoreStore(KeystoreStore.Dir(File(root, "taken"))) { KeystoreStore.StoreKey(key, made = false) }
        unavailable(KeystoreStore.DISK) { nowhere.write("sites", bytes) }
    }

    @Test
    fun aKeystoreThatCannotAnswerSaysSoAndNothingIsWrittenOverTheOldValue() {
        val key = aesKey()
        store(key).write("device-key", bytes)
        val locked = KeystoreStore(KeystoreStore.Dir(dir)) { throw KeyStoreException("not unlocked") }
        unavailable(KeystoreStore.KEYSTORE) { locked.read("device-key") }
        unavailable(KeystoreStore.KEYSTORE) { locked.write("other", bytes) }
        assertNull(locked.get("device-key"))
        locked.put("device-key", byteArrayOf(9))
        assertContentEquals(bytes, store(key).read("device-key"))
    }

    @Test
    fun aKeyThatAnsweredIsAskedForOnce() {
        var asked = 0
        val key = aesKey()
        val store = KeystoreStore(KeystoreStore.Dir(dir)) {
            asked += 1
            KeystoreStore.StoreKey(key, made = false)
        }
        store.write("a", bytes)
        store.write("b", bytes)
        store.read("a")
        assertEquals(1, asked)
    }

    /** The Keystore had no key and made one: what was sealed before can never open, and goes. */
    @Test
    fun aNewKeyTakesWhatWasSealedUnderTheLostOne() {
        store(aesKey()).write("device-key", bytes)
        store(aesKey()).write("sites", bytes)
        val fresh = store(aesKey(), made = true)
        assertNull(fresh.read("device-key"))
        assertNull(fresh.read("sites"))
        assertTrue(dir.list()!!.isEmpty())
        fresh.write("device-key", byteArrayOf(7))
        assertContentEquals(byteArrayOf(7), fresh.read("device-key"))
    }

    @Test
    fun removeIsOnTheDiskBeforeItReturns() {
        val key = aesKey()
        val store = store(key)
        store.write("k", bytes)
        store.remove("k")
        assertFalse(file("k").exists())
        assertNull(store.read("k"))
        assertNull(store(key).read("k"))
        // Removing what is not there is fine.
        store.remove("k")
    }

    @Test
    fun aWriteCutShortLeavesNothingBehind() {
        dir.mkdirs()
        File(dir, ".123.tmp").writeText("half")
        store(aesKey())
        assertTrue(dir.list()!!.isEmpty())
    }
}
