package energy.ftw.app.platform

import energy.ftw.kit.store.SecureStoreUnavailable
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
 * The secure store's sealing, its files and its answers, on the JVM: the
 * files are real ones in a temporary directory, and a small fake stands
 * for the Keystore, with plain AES keys.
 *
 * Only a device can prove the rest: that the Keystore makes and keeps the
 * key without asking for the screen lock, so a cold start reads before any
 * prompt; that it picks a 12-byte nonce; that `containsAlias` and `getKey`
 * answer as the fake does; that the directory sync lands; that
 * `noBackupFilesDir` stays out of backups and transfers; and how the
 * Keystore fails before the first unlock.
 */
class KeystoreStoreTest {
    private val root: File = createTempDirectory("secure").toFile()
    private val dir = File(root, "secure")

    @AfterTest
    fun clean() {
        dir.setWritable(true)
        root.deleteRecursively()
    }

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** The Keystore: the key it holds, whether it gives it, and what making one does. */
    private inner class Keystore(var held: SecretKey? = null) : KeystoreStore.Keyring {
        var gives = true
        var answers = true
        var asked = 0
        var made = 0
        var onMake: () -> Unit = {}

        override fun has(): Boolean {
            if (!answers) throw KeyStoreException("not unlocked")
            return held != null
        }

        override fun get(): SecretKey? {
            asked += 1
            return if (gives) held else null
        }

        override fun make(): SecretKey {
            onMake()
            made += 1
            return aesKey().also { held = it }
        }
    }

    private fun store(keystore: Keystore) = KeystoreStore(KeystoreStore.Dir(dir), keystore)

    private fun file(name: String) = KeystoreStore.Dir(dir).file(name)

    private fun unavailable(status: Int, block: () -> Unit) =
        assertEquals(SecureStoreUnavailable(status), assertFailsWith<SecureStoreUnavailable> { block() })

    private val bytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)

    @Test
    fun aValueComesBackAsWrittenAlsoInTheNextProcess() {
        val keystore = Keystore()
        val store = store(keystore)
        store.write("device-key", bytes)
        assertContentEquals(bytes, store.read("device-key"))
        assertContentEquals(bytes, store.get("device-key"))
        // A new process opens what the disk holds.
        assertContentEquals(bytes, store(keystore).read("device-key"))
        assertEquals(1, keystore.made)
    }

    @Test
    fun anEmptyValueReadsBackEmptyNotAbsent() {
        val keystore = Keystore()
        store(keystore).write("empty", ByteArray(0))
        assertContentEquals(ByteArray(0), store(keystore).read("empty"))
    }

    @Test
    fun aLongNameFitsAFileNameAndStillSealsTheValue() {
        val keystore = Keystore()
        val name = "n".repeat(300)
        store(keystore).write(name, bytes)
        assertEquals(64, file(name).name.length)
        assertContentEquals(bytes, store(keystore).read(name))
        // The name, not its file's, is what the value is sealed with.
        file(name).copyTo(file("m".repeat(300)))
        unavailable(KeystoreStore.SEAL) { store(keystore).read("m".repeat(300)) }
    }

    @Test
    fun valuesAreCopiedInAndOut() {
        val store = store(Keystore())
        val value = bytes.copyOf()
        store.write("k", value)
        value[0] = 99
        val out = store.read("k")!!
        out[1] = 99
        assertContentEquals(bytes, store.read("k"))
    }

    @Test
    fun theDiskHoldsTheNonceTheSealAndNoPlainText() {
        store(Keystore()).write("k", bytes)
        val sealed = file("k").readBytes()
        assertEquals(12 + bytes.size + 16, sealed.size)
        assertFalse(sealed.toList().windowed(bytes.size).any { it == bytes.toList() })
        // Nothing but the value's own file: the temporary one was renamed.
        assertEquals(listOf(file("k").name), dir.list()!!.toList())
    }

    @Test
    fun onlyAMissingValueIsAbsentAndItCostsTheKeystoreNothing() {
        val keystore = Keystore().apply { answers = false }
        assertNull(store(keystore).read("nothing"))
        assertNull(store(keystore).get("nothing"))
    }

    @Test
    fun aDiskThatCannotBeReadSaysSo() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        // The entry is there and cannot be read: a directory in its place.
        file("device-key").delete()
        file("device-key").mkdirs()
        val fresh = store(keystore)
        unavailable(KeystoreStore.DISK) { fresh.read("device-key") }
        assertNull(fresh.get("device-key"))
    }

    @Test
    fun aCorruptEntrySaysSo() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        val sealed = file("device-key").readBytes()
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        file("device-key").writeBytes(sealed)
        file("short").writeBytes(ByteArray(27))
        val fresh = store(keystore)
        unavailable(KeystoreStore.SEAL) { fresh.read("device-key") }
        unavailable(KeystoreStore.SEAL) { fresh.read("short") }
        assertNull(fresh.get("device-key"))
    }

    @Test
    fun aValueUnderAnotherNameDoesNotOpen() {
        val keystore = Keystore()
        store(keystore).write("a", bytes)
        file("a").copyTo(file("b"))
        unavailable(KeystoreStore.SEAL) { store(keystore).read("b") }
    }

    @Test
    fun aDiskThatCannotKeepAValueSaysSoAndTheOldValueStands() {
        val keystore = Keystore()
        val store = store(keystore)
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
        val nowhere = KeystoreStore(KeystoreStore.Dir(File(root, "taken")), keystore)
        unavailable(KeystoreStore.DISK) { nowhere.write("sites", bytes) }
    }

    @Test
    fun aKeystoreThatCannotAnswerSaysSoAndNothingIsWrittenOverTheOldValue() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        keystore.answers = false
        val locked = store(keystore)
        unavailable(KeystoreStore.KEYSTORE) { locked.read("device-key") }
        unavailable(KeystoreStore.KEYSTORE) { locked.write("other", bytes) }
        assertNull(locked.get("device-key"))
        locked.put("device-key", byteArrayOf(9))
        keystore.answers = true
        assertContentEquals(bytes, store(keystore).read("device-key"))
        assertEquals(1, keystore.made)
    }

    /** Some phones give no key for a name the Keystore holds, after an update or a restart of it. */
    @Test
    fun aKeyTheKeystoreHoldsAndWillNotGiveClearsNothing() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        keystore.gives = false
        unavailable(KeystoreStore.KEYSTORE) { store(keystore).read("device-key") }
        unavailable(KeystoreStore.KEYSTORE) { store(keystore).write("sites", bytes) }
        assertTrue(file("device-key").exists())
        assertEquals(1, keystore.made)
        keystore.gives = true
        assertContentEquals(bytes, store(keystore).read("device-key"))
    }

    @Test
    fun aKeyThatAnsweredIsAskedForOnce() {
        val keystore = Keystore(aesKey())
        val store = store(keystore)
        store.write("a", bytes)
        store.write("b", bytes)
        store.read("a")
        assertEquals(1, keystore.asked)
    }

    /** The Keystore holds no key: what was sealed before can never open, and goes. */
    @Test
    fun aKeystoreWithNoKeyTakesWhatWasSealedBefore() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        store(keystore).write("sites", bytes)
        keystore.held = null
        val fresh = store(keystore)
        assertNull(fresh.read("device-key"))
        assertNull(fresh.read("sites"))
        assertTrue(dir.list()!!.isEmpty())
        fresh.write("device-key", byteArrayOf(7))
        assertContentEquals(byteArrayOf(7), fresh.read("device-key"))
        assertEquals(2, keystore.made)
    }

    @Test
    fun theOldFilesGoBeforeTheKeyIsMade() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        keystore.held = null
        var leftWhenMade = -1
        keystore.onMake = { leftWhenMade = dir.list()!!.size }
        store(keystore).write("sites", bytes)
        assertEquals(0, leftWhenMade)
    }

    /** A crash between the two leaves no key and no files, and the next start goes on from there. */
    @Test
    fun aCrashBeforeTheKeyIsMadeLeavesNothingThatNeverOpens() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        keystore.held = null
        keystore.onMake = { throw IllegalStateException("the process ends here") }
        unavailable(KeystoreStore.KEYSTORE) { store(keystore).write("sites", bytes) }
        assertTrue(dir.list()!!.isEmpty())
        assertNull(keystore.held)
        // The next start.
        keystore.onMake = {}
        val next = store(keystore)
        assertNull(next.read("device-key"))
        next.write("device-key", byteArrayOf(7))
        assertContentEquals(byteArrayOf(7), store(keystore).read("device-key"))
    }

    @Test
    fun aFileThatWillNotGoMakesNoKey() {
        val keystore = Keystore()
        store(keystore).write("device-key", bytes)
        // A directory with something in it does not delete.
        File(dir, "stuck").mkdirs()
        File(dir, "stuck/inside").writeText("x")
        keystore.held = null
        unavailable(KeystoreStore.DISK) { store(keystore).read("device-key") }
        assertEquals(1, keystore.made)
        assertNull(keystore.held)
    }

    @Test
    fun removeIsOnTheDiskBeforeItReturns() {
        val keystore = Keystore()
        val store = store(keystore)
        store.write("k", bytes)
        store.remove("k")
        assertFalse(file("k").exists())
        assertNull(store.read("k"))
        assertNull(store(keystore).read("k"))
        // Removing what is not there is fine.
        store.remove("k")
    }

    @Test
    fun aWriteCutShortLeavesNothingBehind() {
        dir.mkdirs()
        File(dir, ".new-123.tmp").writeText("half")
        store(Keystore())
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun getAndPutNeverThrow() {
        val broken = object : KeystoreStore.Values {
            override fun get(key: String): ByteArray = throw IllegalStateException("no")

            override fun put(key: String, value: ByteArray): Unit = throw IllegalStateException("no")

            override fun remove(key: String) = Unit

            override fun clear() = Unit
        }
        val store = KeystoreStore(broken, Keystore(aesKey()))
        assertNull(store.get("k"))
        store.put("k", bytes)
    }
}
