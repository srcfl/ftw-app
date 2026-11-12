package energy.ftw.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

// JSON read the way Swift's JSONSerialization and JSONDecoder read it, and
// written the way JSONEncoder writes a Codable: Data as padded base64, a nil
// optional left out. Built on kotlinx's JsonElement, without its compiler
// plugin, so nothing is generated and nothing is reflected.

/** A value did not have the type its field asks for, or a required field is missing. */
internal class JsonShape(message: String) : Exception(message)

private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

/**
 * The JSON in [text], or null when it is not JSON. kotlinx's tree parser
 * takes an unquoted word as a value; Foundation refuses the whole text, so
 * this refuses it too. Values nested deeper than [MAX_JSON_DEPTH] are
 * refused, as the iPhone's `JSON` refuses them, so a deep answer never
 * overflows the stack. One difference stays: for a key twice in an
 * object, Swift keeps the first value and kotlinx the last. `:wire` and
 * `:kit` read with it too, where the iPhone has its own `JSON` type.
 */
public fun parseJson(text: String): JsonElement? {
    val tree = try {
        Json.parseToJsonElement(text)
    } catch (_: IllegalArgumentException) {
        return null
    }
    return if (strict(tree, 0)) tree else null
}

/** The deepest a value may sit, counting the outermost as 0: FTWWire's `JSON` refuses a value at 128. */
public const val MAX_JSON_DEPTH: Int = 127

/** The JSON in [bytes], which must be UTF-8, or null. */
public fun parseJson(bytes: ByteArray): JsonElement? = try {
    parseJson(bytes.decodeToString(throwOnInvalidSequence = true))
} catch (_: java.nio.charset.CharacterCodingException) {
    null
}

private fun strict(e: JsonElement, depth: Int): Boolean = depth <= MAX_JSON_DEPTH && when (e) {
    is JsonObject -> e.values.all { strict(it, depth + 1) }
    is JsonArray -> e.all { strict(it, depth + 1) }
    JsonNull -> true
    is JsonPrimitive -> e.isString || e.content == "true" || e.content == "false" || NUMBER.matches(e.content)
}

// Reading fields. A missing key and a null read as absent, as
// decodeIfPresent has them; a value of another type throws JsonShape.

internal fun JsonObject.present(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

internal fun JsonObject.optString(key: String): String? {
    val v = present(key) ?: return null
    return (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw JsonShape("$key is not text")
}

internal fun JsonObject.string(key: String): String = optString(key) ?: throw JsonShape("$key is missing")

/** A whole number, as JSONDecoder reads an Int: `1`, `1.0` and `1e0` are 1, `1.5` and `"1"` are not. */
internal fun JsonObject.optLong(key: String): Long? {
    val v = present(key) ?: return null
    val p = (v as? JsonPrimitive)?.takeIf { !it.isString && NUMBER.matches(it.content) } ?: throw JsonShape("$key is not a number")
    p.content.toLongOrNull()?.let { return it }
    val d = p.content.toDouble()
    if (d != Math.floor(d) || d < -9.223372036854775808e18 || d >= 9.223372036854775808e18) throw JsonShape("$key is not a whole number")
    return d.toLong()
}

internal fun JsonObject.long(key: String): Long = optLong(key) ?: throw JsonShape("$key is missing")

internal fun JsonObject.optDouble(key: String): Double? {
    val v = present(key) ?: return null
    val p = (v as? JsonPrimitive)?.takeIf { !it.isString && NUMBER.matches(it.content) } ?: throw JsonShape("$key is not a number")
    return p.content.toDouble()
}

internal fun JsonObject.double(key: String): Double = optDouble(key) ?: throw JsonShape("$key is missing")

internal fun JsonObject.bool(key: String): Boolean {
    val p = present(key) as? JsonPrimitive ?: throw JsonShape("$key is missing")
    return when {
        p.isString -> throw JsonShape("$key is not a Boolean")
        p.content == "true" -> true
        p.content == "false" -> false
        else -> throw JsonShape("$key is not a Boolean")
    }
}

internal fun JsonObject.optObject(key: String): JsonObject? {
    val v = present(key) ?: return null
    return v as? JsonObject ?: throw JsonShape("$key is not an object")
}

internal fun JsonObject.optArray(key: String): JsonArray? {
    val v = present(key) ?: return null
    return v as? JsonArray ?: throw JsonShape("$key is not an array")
}

/** Data, as JSONDecoder reads it: standard base64 with its padding. */
internal fun JsonObject.optData(key: String): ByteArray? = optString(key)?.let { base64(it) ?: throw JsonShape("$key is not base64") }

/** A text-to-text dictionary. */
internal fun JsonObject.textMap(key: String): Map<String, String>? = optObject(key)?.let { m ->
    m.mapValues { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw JsonShape("$key.$k is not text") }
}

/**
 * Standard base64, padded, as Foundation's `Data(base64Encoded:)` takes
 * it: Java's decoder also takes it unpadded, Foundation does not.
 */
internal fun base64(s: String): ByteArray? {
    if (s.length % 4 != 0) return null
    return try {
        Base64.getDecoder().decode(s)
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
