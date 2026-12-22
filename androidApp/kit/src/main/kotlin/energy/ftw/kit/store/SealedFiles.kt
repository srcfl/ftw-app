package energy.ftw.kit.store

import energy.ftw.kit.support.encoded
import energy.ftw.kit.support.parseJson
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.concat
import energy.ftw.wire.support.randomBytes
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sealed files for what the app caches between launches: the last readings
 * and the history tiles.
 *
 * AES-GCM under a cache key kept in the secure store, and deliberately not
 * behind a passkey: a cold start must paint before any biometric prompt.
 * The honest claim is that the files resist an offline read of the disk,
 * not someone holding the unlocked phone, who can open the app and look.
 *
 * A file that will not open is treated as absent. Every file here is a
 * cache: the box holds the record.
 *
 * A file is the 12-byte nonce, then the ciphertext and its tag, sealed with
 * the file's name as associated data, so one file renamed over another
 * does not open. Swift picks the directory itself
 * (`defaultDirectory()`, Application Support); on Android `:app` passes
 * one in its credential-encrypted storage, such as `noBackupFilesDir`,
 * which is what iPhone's "complete until first user authentication" gives.
 * The files live in its `sealed/` subdirectory and nowhere else, so
 * [clear] never touches what else is there. Opening the store removes the
 * temporary files a write cut short by a crash left behind, so keep one
 * instance per directory. Use it from one thread, the main one in the
 * app; [writeLater] alone works off it. [write], [remove] and [clear]
 * wait for what it queued, so the last thing asked for is what stays.
 */
public class SealedFiles(parent: File, private val store: SecureStore) {
    /** The `sealed/` subdirectory of the directory passed in. */
    private val directory: File = File(parent, SUBDIRECTORY)

    init {
        directory.listFiles { f -> f.isFile && f.name.startsWith(".") && f.name.endsWith(TEMP_SUFFIX) }
            ?.forEach { it.delete() }
    }

    /** The key, once read, so a write does not ask the store again. */
    private var cachedKey: ByteArray? = null

    /** A write did not land since [takeLost] was last asked. */
    private val lost = AtomicBoolean()

    /** Writes off the caller's thread, one at a time in the order asked for. */
    internal val writer: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "ftw-sealed-files").apply { isDaemon = true } }
    }

    /**
     * The cache key, made only when the store says it has none. A store
     * that cannot answer gives no key, and nothing is written or read.
     */
    private val key: ByteArray?
        get() {
            cachedKey?.let { return it }
            val held = try {
                store.read(KEY_NAME)
            } catch (_: Exception) {
                return null
            }
            if (held != null && held.size == 32) {
                cachedKey = held
                return held
            }
            val k = randomBytes(32)
            // A key the store did not keep would seal files nothing opens.
            try {
                store.write(KEY_NAME, k)
            } catch (_: Exception) {
                return null
            }
            cachedKey = k
            return k
        }

    private fun file(name: String): File = File(directory, name.replace("/", "_"))

    public fun write(name: String, plain: ByteArray) {
        val key = key ?: return lost.set(true)
        settle()
        if (!seal(key, name, plain, file(name), directory)) lost.set(true)
    }

    /**
     * Seal and write off the caller's thread, in the order asked for.
     * Returns the write, for a caller that must not end before it lands, or
     * null when there is no key.
     */
    public fun writeLater(name: String, plain: ByteArray): Future<*>? {
        val key = key
        if (key == null) {
            lost.set(true)
            return null
        }
        val target = file(name)
        val copy = plain.copyOf()
        return writer.submit { if (!seal(key, name, copy, target, directory)) lost.set(true) }
    }

    /** Wait until every write [writeLater] has queued is done. */
    public fun settle() {
        writer.submit {}.get()
    }

    /**
     * Whether a write did not land since this was last asked. It does not
     * say which, so a caller that keeps count of what it wrote starts over.
     */
    public fun takeLost(): Boolean = lost.getAndSet(false)

    public fun read(name: String): ByteArray? {
        val key = key ?: return null
        val data = try {
            file(name).takeIf { it.isFile }?.readBytes()
        } catch (_: IOException) {
            null
        } ?: return null
        if (data.size <= 28) return null
        return try {
            Primitives.aesGcmOpen(key, data.copyOfRange(0, 12), name.encodeToByteArray(), data.copyOfRange(12, data.size))
        } catch (_: Primitives.CryptoException) {
            null
        }
    }

    public fun remove(name: String) {
        settle()
        file(name).delete()
    }

    /**
     * Everything, and the key with it: a phone handed on must not paint the
     * previous household's home. Only the `sealed/` subdirectory goes; the
     * directory passed in stays.
     */
    public fun clear() {
        settle()
        directory.deleteRecursively()
        store.remove(KEY_NAME)
        cachedKey = null
    }

    /** Encode here; with [wait] false the seal and the write happen off the caller's thread. */
    public fun writeJson(name: String, value: JsonElement, wait: Boolean = true) {
        val data = value.encoded()
        if (wait) write(name, data) else writeLater(name, data)
    }

    /** The JSON in the file, or null when it is absent, will not open or is not JSON. */
    public fun readJson(name: String): JsonElement? = read(name)?.let(::parseJson)

    internal companion object {
        const val KEY_NAME = "cache-key"
        const val SUBDIRECTORY = "sealed"
        private const val TEMP_SUFFIX = ".tmp"

        /** Whether the file landed. A cache that could not be written costs a slower next start, so nothing is thrown. */
        fun seal(key: ByteArray, name: String, plain: ByteArray, target: File, directory: File): Boolean {
            try {
                if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return false
                val nonce = randomBytes(12)
                val sealed = concat(nonce, Primitives.aesGcmSeal(key, nonce, name.encodeToByteArray(), plain))
                val temp = File.createTempFile(".${target.name}-", TEMP_SUFFIX, directory)
                try {
                    temp.writeBytes(sealed)
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    temp.delete()
                }
                return true
            } catch (_: IOException) {
                return false
            } catch (_: Primitives.CryptoException) {
                return false
            }
        }
    }
}
