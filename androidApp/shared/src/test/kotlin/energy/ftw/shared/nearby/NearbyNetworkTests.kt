package energy.ftw.shared.nearby

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Swift's `FTWSharedTests/NearbyNetworkTests.swift`. */
class NearbyNetworkTests {
    private fun hex(data: ByteArray): String = data.joinToString("") { "%02x".format(it) }

    private fun trouble(block: () -> Unit): NearbyNetwork.Trouble = assertFailsWith<NearbyNetwork.TroubleException> { block() }.trouble

    /**
     * The box reads these bytes (TestANetworkIsTheBytesThePhoneWrites in
     * srcfl/ftw, go/internal/nearby/wire_test.go).
     */
    @Test
    fun writesTheBytesTheBoxReads() {
        assertEquals("0100054f72696f6e636f727265637420686f727365", hex(NearbyNetwork.bytes(name = "Orion", password = "correct horse")))
        assertEquals(
            "010305436166c3a9",
            hex(NearbyNetwork.bytes(name = "Café".toByteArray(Charsets.UTF_8), password = "", hidden = true, wpa3Only = true)),
        )
    }

    @Test
    fun takesOnlyANetworkWiFiCouldHave() {
        val key = "0123456789abcdef".repeat(4)
        for (password in listOf("", "12345678", "x".repeat(63), key)) {
            NearbyNetwork.bytes(name = "Home", password = password)
        }
        NearbyNetwork.bytes(name = "n".repeat(32), password = "")
        assertEquals(NearbyNetwork.Trouble.NAME, trouble { NearbyNetwork.bytes(name = "", password = "") })
        assertEquals(NearbyNetwork.Trouble.NAME, trouble { NearbyNetwork.bytes(name = "n".repeat(33), password = "") })
        // Four bytes each: 9 of them is longer than Wi-Fi allows.
        assertEquals(NearbyNetwork.Trouble.NAME, trouble { NearbyNetwork.bytes(name = "😀".repeat(9), password = "") })
        for (password in listOf("1234567", "x".repeat(64), "x".repeat(65), "pass\nword", "lösenord!")) {
            assertEquals(NearbyNetwork.Trouble.PASSWORD, trouble { NearbyNetwork.bytes(name = "Home", password = password) })
        }
    }
}
