package energy.ftw.kit.support

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

// JSON read the way Swift's JSONDecoder reads a Codable, and written the
// way JSONEncoder writes one: Data as padded base64, a nil optional left
// out. Built on kotlinx's JsonElement without its compiler plugin, so
// nothing is generated or reflected. :shared has the same helpers, but
// internal to it.

/** A value did not have the type its field asks for, or a required field is missing. */
internal class JsonShape(message: String) : Exception(message)

private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

/**
 * The JSON in [bytes], or null when it is not strict UTF-8 JSON. kotlinx's
 * tree parser takes an unquoted word as a value; Foundation refuses the
 * whole text, so this refuses it too.
 */
internal fun parseJson(bytes: ByteArray): JsonElement? {
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: java.nio.charset.CharacterCodingException) {
        return null
    }
    val tree = try {
        Json.parseToJsonElement(text)
    } catch (_: IllegalArgumentException) {
        return null
    }
    return if (strict(tree)) tree else null
}

private fun strict(e: JsonElement): Boolean = when (e) {
    is JsonObject -> e.values.all(::strict)
    is JsonArray -> e.all(::strict)
    JsonNull -> true
    is JsonPrimitive -> e.isString || e.content == "true" || e.content == "false" || NUMBER.matches(e.content)
}

internal fun JsonElement.encoded(): ByteArray = toString().encodeToByteArray()

/** A missing key and a null read as absent, as decodeIfPresent has them. */
internal fun JsonObject.present(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

internal fun JsonObject.optString(key: String): String? {
    val v = present(key) ?: return null
    return (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw JsonShape("$key is not text")
}

internal fun JsonObject.string(key: String): String = optString(key) ?: throw JsonShape("$key is missing")

/** A whole number, as JSONDecoder reads an Int64: `1` and `1.0` are 1, `1.5` and `"1"` are not. */
internal fun JsonObject.optLong(key: String): Long? {
    val v = present(key) ?: return null
    val p = (v as? JsonPrimitive)?.takeIf { !it.isString && NUMBER.matches(it.content) } ?: throw JsonShape("$key is not a number")
    p.content.toLongOrNull()?.let { return it }
    val d = p.content.toDouble()
    if (d != Math.floor(d) || d < -9.223372036854775808e18 || d >= 9.223372036854775808e18) throw JsonShape("$key is not a whole number")
    return d.toLong()
}

internal fun JsonObject.long(key: String): Long = optLong(key) ?: throw JsonShape("$key is missing")

internal fun JsonObject.optBool(key: String): Boolean? {
    val p = (present(key) ?: return null) as? JsonPrimitive ?: throw JsonShape("$key is not a Boolean")
    return when {
        p.isString -> throw JsonShape("$key is not a Boolean")
        p.content == "true" -> true
        p.content == "false" -> false
        else -> throw JsonShape("$key is not a Boolean")
    }
}

internal fun JsonObject.optArray(key: String): JsonArray? {
    val v = present(key) ?: return null
    return v as? JsonArray ?: throw JsonShape("$key is not an array")
}

/** Data, as JSONDecoder reads it: standard base64 with its padding. */
internal fun JsonObject.optData(key: String): ByteArray? =
    optString(key)?.let { base64Decode(it) ?: throw JsonShape("$key is not base64") }

internal fun JsonObject.data(key: String): ByteArray = optData(key) ?: throw JsonShape("$key is missing")

/**
 * Standard base64, padded, as Foundation's `Data(base64Encoded:)` takes it:
 * Java's decoder also takes it unpadded, Foundation does not.
 */
internal fun base64Decode(s: String): ByteArray? {
    if (s.length % 4 != 0) return null
    return try {
        Base64.getDecoder().decode(s)
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun base64Encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
