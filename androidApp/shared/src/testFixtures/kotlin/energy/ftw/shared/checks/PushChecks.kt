package energy.ftw.shared.checks

import energy.ftw.shared.PushAlert
import energy.ftw.shared.PushKind
import energy.ftw.shared.crypto.P256
import java.util.Base64
import kotlin.test.assertEquals

/**
 * A push's text through the public road, signed here, so the platform's
 * UTF-8 decoder is what is tested: Android's is not the JDK's. The JVM
 * tests and :devicecheck both run this.
 */
public object PushChecks {
    private const val HOME = "fjzyr67buzpyncqmjliwgezvde"
    private const val WALL = 1_791_820_800_000L
    private val key by lazy { P256.SigningKey(hexBytes("01".repeat(32))) }

    /**
     * Text is strict UTF-8, as Swift's String(validating:as:) reads it: an
     * `lp` holding a surrogate, an overlong form, a code point past U+10FFFF
     * or a cut sequence makes the event unreadable, so the push is generic.
     * A byte order mark is kept, not dropped.
     */
    public fun textIsStrictUtf8() {
        val plain = read(TestCbor.T("garage"))
        assertEquals(PushAlert.Verdict.EVENT, plain.verdict)
        assertEquals("garage", plain.lp)
        assertEquals("😀", read(TestCbor.RawText(hexBytes("f09f9880"))).lp)
        assertEquals("﻿garage", read(TestCbor.RawText(hexBytes("efbbbf") + "garage".encodeToByteArray())).lp)
        for (bad in listOf("eda080", "c080", "f4908080", "ff", "c3")) {
            assertEquals(PushAlert.Verdict.GENERIC, read(TestCbor.RawText(hexBytes("41$bad"))).verdict, bad)
        }
    }

    /** A fresh charging.connected with [lp], signed for [HOME] and read a second after it was sent. */
    private fun read(lp: TestCbor): PushAlert {
        val body = TestCbor.M(
            listOf(
                "seq" to TestCbor.U(1u), "boot" to TestCbor.B(ByteArray(16) { 0xb0.toByte() }), "wallMs" to TestCbor.U(WALL.toULong()),
                "kind" to TestCbor.T(PushKind.CHARGING_CONNECTED), "lp" to lp,
            ),
        ).encoded
        // The signed input, written here from docs/protocol-cloud.md rather than taken from :shared.
        val input = "ftw.cloud.v1\u0000".encodeToByteArray() + TestCbor.A(listOf(TestCbor.T(HOME), TestCbor.T("event"), TestCbor.B(body))).encoded
        val envelope = TestCbor.M(listOf("t" to TestCbor.T("event"), "b" to TestCbor.B(body), "sig" to TestCbor.B(key.sign(input)))).encoded
        val payload = """{"ftw":{"v":1,"home":"$HOME","event":"${Base64.getEncoder().encodeToString(envelope)}"}}"""
        return PushAlert.read(payload.encodeToByteArray(), { if (it == HOME) key.publicKey else null }, nowMs = WALL + 1_000)
    }
}
