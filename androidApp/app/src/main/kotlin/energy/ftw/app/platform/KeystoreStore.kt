package energy.ftw.app.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.wire.support.hex
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The secure store, the twin of the iPhone's `KeychainStore`: each value
 * sealed with AES-GCM under one key that lives in the Android Keystore and
 * never leaves this phone, in a file of its own under `noBackupFilesDir`,
 * which no backup or transfer takes (`data_extraction_rules.xml`). The key
 * asks for no user authentication, so a cold start reads it before any
 * prompt, which is what lets the cache paint first.
 *
 * A file is the 12-byte nonce, then the ciphertext and its tag, sealed with
 * the value's name as associated data, so a value moved under another name
 * does not open. A write goes to a temporary file that is synced and then
 * renamed over the old one, so a crash leaves the old value or the new.
 *
 * Only a missing file is absent, as only errSecItemNotFound is on iPhone.
 * A disk that cannot be read, a Keystore that cannot answer and a file
 * that does not open under the key all throw [SecureStoreUnavailable] from
 * [read] and [write], which must never lead to a new key written over the
 * old one; [get] and [put] swallow it. One case is absent by proof: when
 * the Keystore has no key and makes one, nothing sealed before it can ever
 * open, so those files go.
 *
 * Use it from the main thread alone. An opened value is kept in memory,
 * since this store is its only writer, so a value costs the Keystore once
 * per process.
 */
class KeystoreStore internal constructor(
    private val values: Values,
    private val keyring: () -> StoreKey,
) : SecureStore {
    constructor(context: Context) : this(Dir(File(context.noBackupFilesDir, DIRECTORY)), ::keystoreKey)

    /** The key, and whether the Keystore made it just now. */
    internal class StoreKey(val key: SecretKey, val made: Boolean)

    /** Where the sealed values live, by name. Each call lands, or fails, before it returns. */
    internal interface Values {
        /** The sealed bytes; null only when there are none. */
        @Throws(IOException::class)
        fun get(key: String): ByteArray?

        @Throws(IOException::class)
        fun put(key: String, value: ByteArray)

        fun remove(key: String)

        /** Every value. */
        fun clear()
    }

    private var key: SecretKey? = null

    /** The Keystore made the key in this process, and the files sealed before it went. */
    private var cleared = false
    private val opened = HashMap<String, ByteArray>()

    override fun get(key: String): ByteArray? = try {
        read(key)
    } catch (_: SecureStoreUnavailable) {
        null
    }

    override fun read(key: String): ByteArray? {
        opened[key]?.let { return it.copyOf() }
        val sealed = stored(key) ?: return null
        val known = this.key != null
        val secret = secret()
        // A key made just now took everything sealed before it, this too.
        if (!known && cleared) return null
        if (sealed.size < NONCE + TAG) throw SecureStoreUnavailable(SEAL)
        val plain = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TAG * 8, sealed, 0, NONCE))
            cipher.updateAAD(key.encodeToByteArray())
            cipher.doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (_: AEADBadTagException) {
            throw SecureStoreUnavailable(SEAL)
        } catch (_: Exception) {
            throw SecureStoreUnavailable(KEYSTORE)
        }
        opened[key] = plain.copyOf()
        return plain
    }

    override fun put(key: String, value: ByteArray) {
        try {
            write(key, value)
        } catch (_: SecureStoreUnavailable) {
            // Only for what may be lost.
        }
    }

    override fun write(key: String, value: ByteArray) {
        val secret = secret()
        val sealed = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            // The Keystore picks the nonce: it refuses one from outside.
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            cipher.updateAAD(key.encodeToByteArray())
            val body = cipher.doFinal(value)
            cipher.iv.takeIf { it.size == NONCE }?.plus(body)
        } catch (_: Exception) {
            null
        } ?: throw SecureStoreUnavailable(KEYSTORE)
        opened.remove(key)
        try {
            values.put(key, sealed)
        } catch (_: IOException) {
            throw SecureStoreUnavailable(DISK)
        }
        opened[key] = value.copyOf()
    }

    /** Gone from the disk before it returns, as SecItemDelete is. */
    override fun remove(key: String) {
        opened.remove(key)
        values.remove(key)
    }

    private fun stored(key: String): ByteArray? = try {
        values.get(key)
    } catch (_: IOException) {
        throw SecureStoreUnavailable(DISK)
    }

    /** The key, looked up once it has answered. */
    private fun secret(): SecretKey {
        key?.let { return it }
        val got = try {
            keyring()
        } catch (_: Exception) {
            throw SecureStoreUnavailable(KEYSTORE)
        }
        if (got.made) {
            values.clear()
            opened.clear()
            cleared = true
        }
        key = got.key
        return got.key
    }

    /** One file per value in [dir], named by the hex of its name. */
    internal class Dir(private val dir: File) : Values {
        init {
            // What a write cut short by a crash left behind.
            dir.listFiles { f -> f.name.endsWith(TEMP_SUFFIX) }?.forEach { it.delete() }
        }

        private fun file(key: String): File = File(dir, key.encodeToByteArray().hex)

        override fun get(key: String): ByteArray? = try {
            Files.readAllBytes(file(key).toPath())
        } catch (_: NoSuchFileException) {
            null
        }

        override fun put(key: String, value: ByteArray) {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("no directory for the secure store")
            val temp = File.createTempFile(".new-", TEMP_SUFFIX, dir)
            try {
                FileOutputStream(temp).use {
                    it.write(value)
                    it.fd.sync()
                }
                Files.move(temp.toPath(), file(key).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }

        override fun remove(key: String) {
            try {
                Files.deleteIfExists(file(key).toPath())
            } catch (_: IOException) {
                // The interface has no way to say so; a read will.
            }
        }

        override fun clear() {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    companion object {
        /** The Keystore did not answer, or refused the key. */
        const val KEYSTORE: Int = -1

        /** The disk could not read or keep the value. */
        const val DISK: Int = -2

        /** The value is there but does not open under the key. */
        const val SEAL: Int = -3

        /** Under `noBackupFilesDir`, beside SealedFiles' `sealed/`. */
        private const val DIRECTORY = "secure"
        private const val TEMP_SUFFIX = ".tmp"
        private const val ALIAS = "energy.ftw.secure"
        private const val PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val NONCE = 12
        private const val TAG = 16

        /**
         * The key in the Keystore, made the first time there is none. A
         * lookup that fails throws, and nothing is made over it.
         */
        private fun keystoreKey(): StoreKey {
            val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return StoreKey(it, made = false) }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            return StoreKey(generator.generateKey(), made = true)
        }
    }
}
