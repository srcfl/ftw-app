package energy.ftw.kit.state

import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.double
import energy.ftw.kit.support.present
import energy.ftw.kit.support.string
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A value with when it was true and where it came from. Screens branch on
 * whether a value exists, never on whether it is loaded: a value from the
 * cache is drawn in its final place, dated, and replaced when the box
 * speaks.
 *
 * Stored as the JSON Swift's `Codable` writes for it ([json], [decode]):
 * `value`, `asOfMs` and `origin`.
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

    /** The JSON Swift's `Codable` writes, with [value] written by [write]. */
    internal fun json(write: (Value) -> JsonElement): JsonElement = buildJsonObject {
        put("value", write(value))
        put("asOfMs", asOfMs)
        put("origin", origin.raw)
    }

    public companion object {
        /** [next] on top of what may be shown, by the rule above. */
        public fun <Value> taking(next: Stamped<Value>, over: Stamped<Value>?): Stamped<Value>? {
            if (over == null) return next
            return over.taking(next)
        }

        /**
         * A stamp as JSONDecoder reads one, with its value read by [read].
         * Throws [JsonShape] for anything it would refuse.
         */
        internal fun <Value> decode(m: JsonObject, read: (JsonElement) -> Value): Stamped<Value> {
            val value = m.present("value") ?: throw JsonShape("value is missing")
            val raw = m.string("origin")
            val origin = StampOrigin.entries.firstOrNull { it.raw == raw } ?: throw JsonShape("$raw is not an origin")
            return Stamped(read(value), m.double("asOfMs"), origin)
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
