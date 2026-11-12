package energy.ftw.shared

import energy.ftw.shared.checks.hexBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * PushCBOR has no tests of its own in Swift; PushAlertTests reaches it
 * through the envelope. These are the edges the port must keep.
 */
class PushCborTest {
    /**
     * Text is strict UTF-8, as Swift's String(validating:as:) reads it: a
     * surrogate, an overlong form or a code point past U+10FFFF is refused,
     * and a byte order mark is kept (`:wire`'s Cbor drops one, as Foundation
     * does; this reader does not, as the standard library does not).
     */
    @Test
    fun textIsStrictUtf8AndKeepsAByteOrderMark() {
        assertEquals(PushCbor.Text("😀"), PushCbor.decode(hexBytes("64f09f9880")))
        for (bad in listOf("63eda080", "62c080", "64f4908080", "61ff", "61c3")) {
            assertFailsWith<PushCbor.Malformed>(bad) { PushCbor.decode(hexBytes(bad)) }
        }
        assertEquals(PushCbor.Text("﻿A"), PushCbor.decode(hexBytes("64efbbbf41")))
    }

    /** Sixteen levels deep at most; indefinite lengths and reserved heads are refused; nothing may follow. */
    @Test
    fun depthAndShape() {
        PushCbor.decode(hexBytes("81".repeat(15) + "00"))
        assertFailsWith<PushCbor.Malformed> { PushCbor.decode(hexBytes("81".repeat(16) + "00")) }
        for (bad in listOf("9f00ff", "5f40ff", "1c", "f8", "fc", "0000", "", "a2f400f500")) {
            assertFailsWith<PushCbor.Malformed>(bad) { PushCbor.decode(hexBytes(bad)) }
        }
        // Simple values read as one kind, so two of them as keys are a duplicate, as in Swift.
        assertEquals(PushCbor.Null, PushCbor.decode(hexBytes("f6")))
        assertEquals(PushCbor.Simple, PushCbor.decode(hexBytes("fb3ff0000000000000")))
    }

    /** The signed input is the deterministic array after the domain, heads in their shortest form. */
    @Test
    fun theSignedInput() {
        val b = ByteArray(300)
        val input = PushCbor.signedInput("h", "event", b)
        val prefix = "ftw.cloud.v1".encodeToByteArray().joinToString("") { "%02x".format(it) } + "00" + "83" + "6168" + "656576656e74" + "59012c"
        assertEquals(prefix, input.copyOf(input.size - 300).joinToString("") { "%02x".format(it) })
    }
}
