package energy.ftw.wire.support

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The box's HTTP answers, read tolerantly, as the iPhone's `JSON` reads
// them: a missing or mistyped field is null, never a crash, so a newer
// box's extra fields and an older box's missing ones are both ordinary.
// The value itself is kotlinx's JsonElement; `parseJson` in `:shared`
// reads the text and refuses a value nested past the iPhone's limit of
// 128. For a key twice in an object, Swift keeps the first value and
// kotlinx the last. These are the iPhone type's accessors, no more.

/** The value under [key] in an object, or null. */
public operator fun JsonElement.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)

/** The value at [index] in an array, or null. */
public operator fun JsonElement.get(index: Int): JsonElement? = (this as? JsonArray)?.getOrNull(index)

/** A finite number, or null. Text that spells a number is not one. */
public val JsonElement.number: Double?
    get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }

/** Text, or null. */
public val JsonElement.string: String?
    get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** `true` or `false`, or null. */
public val JsonElement.bool: Boolean?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p.isString) return null
        return when (p.content) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

/** The items of an array, or null. */
public val JsonElement.array: List<JsonElement>?
    get() = this as? JsonArray

/** The entries of an object, or null. */
public val JsonElement.obj: Map<String, JsonElement>?
    get() = this as? JsonObject

/** Whether this is JSON's null. */
public val JsonElement.isNull: Boolean
    get() = this is JsonNull
