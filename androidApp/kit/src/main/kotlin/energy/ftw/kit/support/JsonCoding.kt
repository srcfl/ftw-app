package energy.ftw.kit.support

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
 * The JSON in [bytes], or null when it is not strict UTF-8 JSON: `:shared`'s
 * reader, with its depth limit and its note on a repeated key, rather than
 * a second copy of it.
 */
internal fun parseJson(bytes: ByteArray): JsonElement? = energy.ftw.shared.parseJson(bytes)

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

/**
 * Swift's `Int(_:)` on text, as a dictionary with integer keys reads its
 * keys: an optional `+` or `-`, then ASCII digits and nothing else.
 * Kotlin's `toIntOrNull` also takes other scripts' digits.
 */
internal fun swiftInt(s: String): Int? {
    val digits = if (s.startsWith('+') || s.startsWith('-')) s.substring(1) else s
    if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
    return s.toIntOrNull()
}

internal fun JsonObject.optDouble(key: String): Double? {
    val v = present(key) ?: return null
    val p = (v as? JsonPrimitive)?.takeIf { !it.isString && NUMBER.matches(it.content) } ?: throw JsonShape("$key is not a number")
    return p.content.toDouble()
}

internal fun JsonObject.double(key: String): Double = optDouble(key) ?: throw JsonShape("$key is missing")

/** A whole number from 0 up, as JSONDecoder reads a UInt64. */
internal fun JsonObject.uLong(key: String): ULong {
    val v = present(key) ?: throw JsonShape("$key is missing")
    val p = (v as? JsonPrimitive)?.takeIf { !it.isString && NUMBER.matches(it.content) } ?: throw JsonShape("$key is not a number")
    return p.content.toULongOrNull() ?: throw JsonShape("$key is not a whole number from 0 up")
}

internal fun JsonObject.bool(key: String): Boolean = optBool(key) ?: throw JsonShape("$key is missing")

internal fun JsonObject.optObject(key: String): JsonObject? {
    val v = present(key) ?: return null
    return v as? JsonObject ?: throw JsonShape("$key is not an object")
}

/** Text in a JSON array, as JSONDecoder reads `[String]`. */
internal fun JsonArray.texts(key: String): List<String> =
    map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw JsonShape("$key holds a value that is not text") }

/** A text-to-text dictionary. */
internal fun JsonObject.textMap(key: String): Map<String, String>? = optObject(key)?.let { m ->
    m.mapValues { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw JsonShape("$key.$k is not text") }
}

/** `[UInt8]`, as JSONEncoder writes it: an array of numbers. */
internal fun JsonObject.byteList(key: String): ByteArray {
    val a = optArray(key) ?: throw JsonShape("$key is missing")
    return ByteArray(a.size) { i ->
        val p = (a[i] as? JsonPrimitive)?.takeIf { !it.isString } ?: throw JsonShape("$key holds a value that is not a byte")
        val n = p.content.toIntOrNull()?.takeIf { it in 0..255 } ?: throw JsonShape("$key holds a value that is not a byte")
        n.toByte()
    }
}

/** `[UInt8]` as JSONEncoder writes it. */
internal fun byteListJson(bytes: ByteArray): JsonArray = JsonArray(bytes.map { JsonPrimitive(it.toInt() and 0xff) })

/**
 * The same value with every object's keys in order, as JSONEncoder's
 * `.sortedKeys` writes it, so equal values give equal bytes.
 */
internal fun JsonElement.sortedKeys(): JsonElement = when (this) {
    is JsonObject -> JsonObject(entries.sortedBy { it.key }.associate { it.key to it.value.sortedKeys() })
    is JsonArray -> JsonArray(map { it.sortedKeys() })
    else -> this
}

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
