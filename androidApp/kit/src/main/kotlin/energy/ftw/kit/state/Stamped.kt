package energy.ftw.kit.state

/**
 * A value with when it was true and where it came from. Screens branch on
 * whether a value exists, never on whether it is loaded: a value from the
 * cache is drawn in its final place, dated, and replaced when the box
 * speaks.
 *
 * Swift's `Codable` conformance comes with the first stamped member of
 * [HomeCache] that is ported; none is yet.
 */
public data class Stamped<Value>(
    val value: Value,
    /** When the box said it, by the phone clock. */
    val asOfMs: Double,
    val origin: StampOrigin,
) {
    /** The same value, read back from the disk. */
    val cached: Stamped<Value> get() = copy(origin = StampOrigin.CACHE)

    val fromCache: Boolean get() = origin == StampOrigin.CACHE

    /**
     * What to show once [next] arrives, or null when nothing on screen
     * should change. The same value again changes nothing, unless it is
     * the box confirming what the cache said: then only its origin and age
     * move. A copy older than what the box already said never replaces it.
     */
    public fun taking(next: Stamped<Value>): Stamped<Value>? {
        if (next.value == value) {
            return if (origin == StampOrigin.CACHE && next.origin != StampOrigin.CACHE) next else null
        }
        if (origin != StampOrigin.CACHE && next.asOfMs < asOfMs) return null
        return next
    }

    public companion object {
        /** [next] on top of what may be shown, by the rule above. */
        public fun <Value> taking(next: Stamped<Value>, over: Stamped<Value>?): Stamped<Value>? {
            if (over == null) return next
            return over.taking(next)
        }
    }
}

/**
 * Where a stamped value came from. One type for every value, so a stamp
 * can move from one value to another.
 */
public enum class StampOrigin(
    /** The name Swift's `Codable` writes. */
    public val raw: String,
) {
    /** Kept on this phone from an earlier launch. True when written, never live. */
    CACHE("cache"),

    /** From the box's own session, over the relay or WebRTC. */
    RELAY("relay"),

    /** From FTW Cloud, signed by the box. */
    CLOUD("cloud"),
}
