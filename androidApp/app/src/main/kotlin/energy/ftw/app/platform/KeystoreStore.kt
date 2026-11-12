package energy.ftw.app.platform

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The secure store, the twin of the iPhone's `KeychainStore`: each value
 * sealed with AES-GCM under one key that lives in the Android Keystore and
 * never leaves this phone, kept in a private preferences file that no
 * backup or transfer takes (`data_extraction_rules.xml`). The key asks for
 * no user authentication, so a cold start reads it before any prompt, which
 * is what lets the cache paint first.
 *
 * A value is the 12-byte nonce, then the ciphertext and its tag, in base64,
 * sealed with its name as associated data, so a value moved under another
 * name does not open.
 *
 * Only a missing value is absent. When the Keystore cannot answer, [read]
 * and [write] throw [SecureStoreUnavailable], which must never lead to a
 * new key written over the old one. A value that will not open under the
 * key, as after the key was lost, is absent too: nothing can ever open it.
 *
 * Use it from the main thread alone. An opened value is kept in memory,
 * since this store is its only writer, so a value costs the Keystore once
 * per process.
 */
class KeystoreStore internal constructor(
    private val values: Values,
    private val keyring: () -> SecretKey,
) : SecureStore {
    constructor(context: Context) : this(Prefs(context.getSharedPreferences(FILE, Context.MODE_PRIVATE)), ::keystoreKey)

    /** Where the sealed values live, by name. */
    internal interface Values {
        fun get(key: String): String?

        /** Whether the value is on disk. */
        fun put(key: String, value: String): Boolean

        fun remove(key: String)
    }

    private var key: SecretKey? = null
    private val opened = HashMap<String, ByteArray>()

    override fun get(key: String): ByteArray? = try {
        read(key)
    } catch (_: SecureStoreUnavailable) {
        null
    }

    override fun read(key: String): ByteArray? {
        opened[key]?.let { return it.copyOf() }
        val text = values.get(key) ?: return null
        val sealed = try {
            Base64.getDecoder().decode(text)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (sealed.size <= NONCE + TAG) return null
        val plain = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(TAG * 8, sealed, 0, NONCE))
            cipher.updateAAD(key.encodeToByteArray())
            cipher.doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (_: AEADBadTagException) {
            return null
        } catch (e: SecureStoreUnavailable) {
            throw e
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
        val sealed = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            // The Keystore picks the nonce: it refuses one from outside.
            cipher.init(Cipher.ENCRYPT_MODE, secret())
            cipher.updateAAD(key.encodeToByteArray())
            val body = cipher.doFinal(value)
            val nonce = cipher.iv
            if (nonce.size != NONCE) throw SecureStoreUnavailable(KEYSTORE)
            nonce + body
        } catch (e: SecureStoreUnavailable) {
            throw e
        } catch (_: Exception) {
            throw SecureStoreUnavailable(KEYSTORE)
        }
        opened.remove(key)
        if (!values.put(key, Base64.getEncoder().encodeToString(sealed))) throw SecureStoreUnavailable(DISK)
        opened[key] = value.copyOf()
    }

    override fun remove(key: String) {
        opened.remove(key)
        values.remove(key)
    }

    /** The key, looked up once it has answered. */
    private fun secret(): SecretKey {
        key?.let { return it }
        val k = try {
            keyring()
        } catch (_: Exception) {
            throw SecureStoreUnavailable(KEYSTORE)
        }
        key = k
        return k
    }

    /** The private preferences file. A write lands before it returns, so a failed one is known. */
    private class Prefs(private val prefs: SharedPreferences) : Values {
        override fun get(key: String): String? = prefs.getString(key, null)

        // KTX's edit drops commit's answer, which is the point here.
        @SuppressLint("UseKtx")
        override fun put(key: String, value: String): Boolean = prefs.edit().putString(key, value).commit()

        override fun remove(key: String) {
            prefs.edit { remove(key) }
        }
    }

    companion object {
        /** The Keystore did not answer, or refused the key. */
        const val KEYSTORE: Int = -1

        /** The value was sealed but not written to disk. */
        const val DISK: Int = -2

        /** Excluded from backup and transfer with every other preferences file. */
        private const val FILE = "energy.ftw.secure"
        private const val ALIAS = "energy.ftw.secure"
        private const val PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val NONCE = 12
        private const val TAG = 16

        /**
         * The key in the Keystore, made the first time there is none. A
         * lookup that fails throws, and nothing is made over it.
         */
        private fun keystoreKey(): SecretKey {
            val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}
