package energy.ftw.kit.store

/**
 * A few plain words kept on this phone, never secret: the iPhone's
 * `UserDefaults`, which its models take as a parameter. `:app` fills it
 * with the app's shared preferences; tests and the demo keep it in memory.
 * A secret belongs in [SecureStore] instead.
 */
public interface Defaults {
    public fun string(key: String): String?

    public fun set(key: String, value: String)

    public fun remove(key: String)
}

/** [Defaults] that live as long as the process. */
public class MemoryDefaults : Defaults {
    private val held = HashMap<String, String>()

    override fun string(key: String): String? = held[key]

    override fun set(key: String, value: String) {
        held[key] = value
    }

    override fun remove(key: String) {
        held.remove(key)
    }
}
