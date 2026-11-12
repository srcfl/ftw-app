package energy.ftw.wire.checks

import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.support.bytesFromHex
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * CBOR text, which leans on the platform's UTF-8 decoder. The JVM tests
 * and :devicecheck both run this, since Android's decoder is not the JDK's.
 */
public object CborChecks {
    /**
     * Text is strict UTF-8, as Swift reads it: a surrogate, an overlong form
     * or a code point past U+10FFFF is refused, and one leading byte order
     * mark is dropped.
     */
    public fun textIsStrictUtf8() {
        assertEquals(Cbor.Text("😀"), decodeCbor(bytesFromHex("64f09f9880")))
        for (bad in listOf("63eda080", "62c080", "64f4908080", "61ff", "61c3")) {
            assertFailsWith<Cbor.DecodeException>(bad) { decodeCbor(bytesFromHex(bad)) }
        }
        assertEquals(Cbor.Text("A"), decodeCbor(bytesFromHex("64efbbbf41")))
        assertEquals(Cbor.Text("﻿A"), decodeCbor(bytesFromHex("67efbbbfefbbbf41")))
        assertEquals(Cbor.Text(""), decodeCbor(bytesFromHex("63efbbbf")))
        assertEquals(Cbor.Text("A﻿"), decodeCbor(bytesFromHex("6441efbbbf")))
    }
}
