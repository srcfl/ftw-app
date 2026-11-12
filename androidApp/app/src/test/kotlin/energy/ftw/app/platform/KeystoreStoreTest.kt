package energy.ftw.app.platform

import energy.ftw.kit.store.SecureStoreUnavailable
import java.security.KeyStoreException
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * The secure store's sealing and its answers, on the JVM: a plain AES key
 * stands for the Keystore's, and a map for the preferences file.
 *
 * Only a device can prove the rest: that the Keystore makes and keeps the
 * key without asking for the screen lock, so a cold start reads before any
 * prompt; that it picks a 12-byte nonce; that the preferences file lands
 * on disk and stays out of backups and transfers; and how the Keystore
 * fails before the first unlock.
 */
class KeystoreStoreTest {
    private class Disk : KeystoreStore.Values {
        val map = HashMap<String, String>()
        var refuses = false

        override fun get(key: String): String? = map[key]

        override fun put(key: String, value: String): Boolean {
            if (refuses) return false
            map[key] = value
            return true
        }

        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val bytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)

    @Test
    fun aValueComesBackAsWrittenAlsoInTheNextProcess() {
        val disk = Disk()
        val key = aesKey()
        val store = KeystoreStore(disk) { key }
        store.write("device-key", bytes)
        assertContentEquals(bytes, store.read("device-key"))
        assertContentEquals(bytes, store.get("device-key"))
        // A new process opens what the disk holds.
        assertContentEquals(bytes, KeystoreStore(disk) { key }.read("device-key"))
    }

    @Test
    fun valuesAreCopiedInAndOut() {
        val store = KeystoreStore(Disk()) { aesKey() }
        val value = bytes.copyOf()
        store.write("k", value)
        value[0] = 99
        val out = store.read("k")!!
        out[1] = 99
        assertContentEquals(bytes, store.read("k"))
    }

    @Test
    fun theDiskHoldsTheNonceTheSealAndNoPlainText() {
        val disk = Disk()
        KeystoreStore(disk) { aesKey() }.write("k", bytes)
        val sealed = Base64.getDecoder().decode(disk.map.getValue("k"))
        assertEquals(12 + bytes.size + 16, sealed.size)
        assertFalse(sealed.toList().windowed(bytes.size).any { it == bytes.toList() })
    }

    @Test
    fun onlyAMissingValueIsAbsentAndItCostsTheKeystoreNothing() {
        val store = KeystoreStore(Disk()) { throw KeyStoreException("not unlocked") }
        assertNull(store.read("nothing"))
        assertNull(store.get("nothing"))
    }

    @Test
    fun aKeystoreThatCannotAnswerSaysSo() {
        val disk = Disk()
        val key = aesKey()
        KeystoreStore(disk) { key }.write("device-key", bytes)
        val locked = KeystoreStore(disk) { throw KeyStoreException("not unlocked") }
        assertEquals(SecureStoreUnavailable(KeystoreStore.KEYSTORE), assertFailsWith<SecureStoreUnavailable> { locked.read("device-key") })
        assertEquals(SecureStoreUnavailable(KeystoreStore.KEYSTORE), assertFailsWith<SecureStoreUnavailable> { locked.write("other", bytes) })
        // get and put swallow it, and nothing is written over the old value.
        assertNull(locked.get("device-key"))
        locked.put("device-key", byteArrayOf(9))
        assertContentEquals(bytes, KeystoreStore(disk) { key }.read("device-key"))
    }

    @Test
    fun aKeyThatAnsweredIsAskedForOnce() {
        var asked = 0
        val key = aesKey()
        val store = KeystoreStore(Disk()) {
            asked += 1
            key
        }
        store.write("a", bytes)
        store.write("b", bytes)
        store.read("a")
        assertEquals(1, asked)
    }

    @Test
    fun aValueSealedUnderALostKeyIsAbsent() {
        val disk = Disk()
        KeystoreStore(disk) { aesKey() }.write("device-key", bytes)
        assertNull(KeystoreStore(disk) { aesKey() }.read("device-key"))
    }

    @Test
    fun aValueMovedUnderAnotherNameDoesNotOpen() {
        val disk = Disk()
        val key = aesKey()
        KeystoreStore(disk) { key }.write("a", bytes)
        disk.map["b"] = disk.map.getValue("a")
        assertNull(KeystoreStore(disk) { key }.read("b"))
    }

    @Test
    fun aValueThatIsNotASealIsAbsent() {
        val disk = Disk()
        disk.map["a"] = "not base64!"
        disk.map["b"] = Base64.getEncoder().encodeToString(ByteArray(20))
        val store = KeystoreStore(disk) { aesKey() }
        assertNull(store.read("a"))
        assertNull(store.read("b"))
    }

    @Test
    fun aWriteTheDiskRefusedIsKnownAndTheOldValueStands() {
        val disk = Disk()
        val key = aesKey()
        val store = KeystoreStore(disk) { key }
        store.write("sites", bytes)
        disk.refuses = true
        assertEquals(SecureStoreUnavailable(KeystoreStore.DISK), assertFailsWith<SecureStoreUnavailable> { store.write("sites", byteArrayOf(7)) })
        assertContentEquals(bytes, store.read("sites"))
    }

    @Test
    fun removeForgetsTheValue() {
        val disk = Disk()
        val key = aesKey()
        val store = KeystoreStore(disk) { key }
        store.write("k", bytes)
        store.remove("k")
        assertNull(store.read("k"))
        assertNull(KeystoreStore(disk) { key }.read("k"))
    }
}
