package energy.ftw.wire.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

/** Not in Swift's tests: field ids read as Swift's `Int(_:)` reads them. */
class MessagesTest {
    /**
     * `Int(_:)` takes an optional sign and ASCII digits. Kotlin's
     * `toIntOrNull` also takes other scripts' digits, such as Arabic-Indic
     * or full-width ones, which would make a field id out of text Swift
     * drops.
     */
    @Test
    fun aFieldIdIsAsciiDigits() {
        val fields = decodeFields(
            Cbor.map(
                "2" to Cbor.int(-3000), "+3" to Cbor.int(3), "-4" to Cbor.int(4), "٢" to Cbor.int(9), "５" to Cbor.int(9),
                "" to Cbor.int(9), "+" to Cbor.int(9), "1 " to Cbor.int(9), "0x5" to Cbor.int(9),
            ),
        )
        assertEquals(mapOf(2 to -3000.0, 3 to 3.0, -4 to 4.0), fields)
        val dict = decodeDict(
            Cbor.map(
                "2" to Cbor.map("name" to Cbor.Text("grid_w")), "٢" to Cbor.map("name" to Cbor.Text("x")),
                "５" to Cbor.map("name" to Cbor.Text("y")),
            ),
        )
        assertEquals(mapOf(2 to FieldDef(name = "grid_w", unit = null, srcId = null)), dict)
    }
}
