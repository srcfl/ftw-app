package energy.ftw.kit.store

import energy.ftw.kit.support.encoded
import kotlinx.serialization.json.JsonElement

/**
 * Small secrets and records, by name.
 *
 * On iPhone this is the Keychain, readable after first unlock and never
 * synced or migrated to another device. On Android `:app` fills it in with
 * values sealed under a Keystore key, kept out of backups. Tests use
 * [MemoryStore].
 *
 * Everything here is a cache of what the box holds, except the device key,
 * which is this phone's identity. Clearing the store is signing out. Use a
 * store from one thread, the main one in the app.
 */
public interface SecureStore {
    /**
     * The value, or null when it is absent or could not be read. Fine for
     * showing something; never decide to create or replace a value on its
     * null, since a store that cannot answer gives null too. Use [read].
     */
    public fun get(key: String): ByteArray?

    /**
     * The value, null only when it is absent, and [SecureStoreUnavailable]
     * when the store could not answer, as before the first unlock. Anything
     * that would create a value on null must use this: a store that cannot
     * answer does not mean the value is gone. The default is for a store
     * that cannot fail to answer, such as [MemoryStore].
     */
    @Throws(SecureStoreUnavailable::class)
    public fun read(key: String): ByteArray? = get(key)

    /** Keeps the value, or silently does not. Only for what may be lost, such as a choice the app can make again. */
    public fun put(key: String, value: ByteArray)

    /**
     * As [put], and [SecureStoreUnavailable] when the store did not keep it:
     * anything a box will hold this phone to, such as the device key, its
     * local wrap key or the list of homes, must know. The default is for a
     * store that cannot fail to keep.
     */
    @Throws(SecureStoreUnavailable::class)
    public fun write(key: String, value: ByteArray) {
        put(key, value)
    }

    public fun remove(key: String)
}

/** The store could not answer, so nothing may be written on its word. */
public class SecureStoreUnavailable(public val status: Int) : Exception("secure store unavailable ($status)") {
    override fun equals(other: Any?): Boolean = other is SecureStoreUnavailable && status == other.status

    override fun hashCode(): Int = status
}

/** A [SecureStore] in memory, for tests and previews. Values are copied in and out. */
public class MemoryStore : SecureStore {
    private val map = HashMap<String, ByteArray>()

    override fun get(key: String): ByteArray? = map[key]?.copyOf()

    override fun put(key: String, value: ByteArray) {
        map[key] = value.copyOf()
    }

    override fun remove(key: String) {
        map.remove(key)
    }

    public val keys: List<String> get() = map.keys.sorted()
}

/** As [SecureStore.write], for JSON. */
@Throws(SecureStoreUnavailable::class)
internal fun SecureStore.writeJson(key: String, value: JsonElement) {
    write(key, value.encoded())
}
