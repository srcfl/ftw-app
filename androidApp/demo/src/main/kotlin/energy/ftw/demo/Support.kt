package energy.ftw.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sign
import kotlin.math.truncate

// What the Swift gets from Foundation and its own `JSON` type, and Kotlin
// does not have: rounding half away from zero, a `Date` from milliseconds,
// and JSON written the way the iPhone's `JSON.text` writes it.

/**
 * Rounds half away from zero, as Swift's `rounded()` does. Kotlin's
 * `round` goes to the even neighbour.
 */
internal fun Double.rounded(): Double {
    if (!isFinite()) return this
    val whole = truncate(this)
    return if (abs(this - whole) >= 0.5) whole + sign(this) else whole
}

/** `Date(timeIntervalSince1970: ms / 1000)`, to the nanosecond. */
internal fun instant(ms: Double): Instant {
    val seconds = floor(ms / 1000)
    val nanos = ((ms - seconds * 1000) * 1_000_000).toLong().coerceIn(0, 999_999_999)
    return Instant.ofEpochSecond(seconds.toLong(), nanos)
}

/** Milliseconds since 1970, as `timeIntervalSince1970 * 1000`. */
internal fun Instant.ms(): Double = epochSecond * 1000.0 + nano / 1_000_000.0

// JSON, as the Swift builds it with literals.

/** An object, keys in the order given. */
internal fun obj(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(linkedMapOf(*pairs))

/**
 * A number as Swift's `JSON.number` writes it: a whole number as an
 * integer, anything else as a decimal, and null when it is not finite.
 */
internal fun num(v: Double): JsonElement = when {
    !v.isFinite() -> JsonNull
    v == floor(v) && abs(v) < 9_007_199_254_740_992.0 -> JsonPrimitive(v.toLong())
    else -> JsonPrimitive(v)
}

internal fun num(v: Int): JsonElement = JsonPrimitive(v.toLong())

internal fun num(v: Long): JsonElement = JsonPrimitive(v)

internal fun str(s: String): JsonElement = JsonPrimitive(s)

internal fun flag(b: Boolean): JsonElement = JsonPrimitive(b)

internal fun arr(items: List<JsonElement>): JsonElement = JsonArray(items)

/** A copy with one key set, keeping the others and their order: Swift's `JSON.setting`. */
internal fun JsonElement.setting(key: String, value: JsonElement): JsonElement {
    val o = this as? JsonObject ?: return this
    val out = LinkedHashMap<String, JsonElement>(o)
    out[key] = value
    return JsonObject(out)
}

/** Swift's `JSON.encoded()`: the compact text, as UTF-8. */
internal fun JsonElement.encoded(): ByteArray = toString().encodeToByteArray()

/**
 * The zone's name as Foundation's `TimeZone.identifier` gives it: a tz
 * database name as it is, and an offset from GMT as `GMT+0130`, where
 * java.time writes `GMT+01:30`.
 */
internal val ZoneId.identifier: String
    get() {
        val m = Regex("""GMT([+-])(\d{2}):(\d{2})""").matchEntire(id) ?: return id
        return "GMT" + m.groupValues[1] + m.groupValues[2] + m.groupValues[3]
    }
