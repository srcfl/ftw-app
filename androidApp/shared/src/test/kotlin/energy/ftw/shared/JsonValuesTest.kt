package energy.ftw.shared

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Not in Swift, whose JSON parser is its own: the strict reader's limits. */
class JsonValuesTest {
    private fun nested(depth: Int, leaf: String = ""): String = "[".repeat(depth) + leaf + "]".repeat(depth)

    /**
     * FTWWire's `JSON` refuses a value at depth 128, the outermost being 0.
     * A deep answer is refused here too, and never overflows the stack,
     * which nothing would catch.
     */
    @Test
    fun aValueNestedPastTheIPhonesLimitIsRefused() {
        assertNotNull(parseJson(nested(MAX_JSON_DEPTH + 1)))
        assertNotNull(parseJson(nested(MAX_JSON_DEPTH, "1")))
        assertNull(parseJson(nested(MAX_JSON_DEPTH + 2)))
        assertNull(parseJson(nested(MAX_JSON_DEPTH + 1, "1")))
        assertNull(parseJson("{\"a\":".repeat(MAX_JSON_DEPTH + 1) + "1" + "}".repeat(MAX_JSON_DEPTH + 1)))
        assertNull(parseJson(nested(100_000)))
        assertNull(parseJson(nested(100_000).encodeToByteArray()))
    }

    /** The one difference that stays: kotlinx keeps the last of a repeated key, where Swift keeps the first. */
    @Test
    fun aRepeatedKeyKeepsTheLastValue() {
        assertEquals(JsonPrimitive(2), (parseJson("""{"a":1,"a":2}""") as JsonObject)["a"])
    }
}
