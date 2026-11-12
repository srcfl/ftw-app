package energy.ftw.wire.support

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Base64urlTest {
    // From IdentityTests.swift: a final character with bits set past the last byte.
    @Test
    fun refusesNonCanonicalBase64AndWrongLengths() {
        assertFailsWith<Base64url.DecodeException> { Base64url.decode("AB") }
        assertContentEquals(byteArrayOf(0), Base64url.decode("AA"))
    }

    @Test
    fun agreesWithTheJdkForEveryLength() {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        for (size in 0..66) {
            val bytes = ByteArray(size) { (it * 37 + size).toByte() }
            val text = Base64url.encode(bytes)
            assertEquals(encoder.encodeToString(bytes), text, "$size")
            assertContentEquals(bytes, Base64url.decode(text), "$size")
        }
    }

    @Test
    fun refusesPaddingForeignCharactersAndImpossibleLengths() {
        for (text in listOf("AAA=", "AA==", "A", "AAAAA", "AA+A", "AA/A", "AA A", "Ä")) {
            assertFailsWith<Base64url.DecodeException>(text) { Base64url.decode(text) }
        }
        assertEquals("length 5 is not a base64url length", assertFailsWith<Base64url.DecodeException> { Base64url.decode("AAAAA") }.message)
        assertEquals("trailing bits are not zero", assertFailsWith<Base64url.DecodeException> { Base64url.decode("AAB") }.message)
    }
}
