package energy.ftw.wire.protocol

import energy.ftw.wire.VectorFiles
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The twin of FrameTests in FrameTests.swift, test for test. */
class FrameTest {
    @Test
    fun everySharedFrameDecodesAndReencodesByteForByte() {
        val frames = VectorFiles.interop.frames
        assertTrue(frames.isNotEmpty())
        for (want in frames) {
            val wire = bytesFromHex(want.bytes)
            assertEquals(want.bucket, wire.size, want.name)
            val frame = Frame.decode(wire)
            assertEquals(want.lane, frame.lane, want.name)
            assertEquals(want.flags, frame.flags, want.name)

            // The whole payload survives a round trip, unknown keys included,
            // because maps keep their order.
            val payload = wire.copyOfRange(Frame.HEADER_BYTES, Frame.HEADER_BYTES + want.payloadLen)
            val value = decodeCbor(payload)
            assertContentEquals(payload, encodeCbor(value), want.name)
            assertEquals(want.envelopeKeys, value.entries?.mapNotNull { it.key.string }, want.name)

            // Frames that carry only the envelope's own keys re-encode exactly.
            if (want.envelopeKeys.all { it in setOf("t", "id", "b") }) {
                val again = Frame.encode(frame.lane, frame.flags, frame.envelope, want.bucket)
                assertContentEquals(wire, again, want.name)
            }
        }
    }

    @Test
    fun truncatedFlagIsRead() {
        val delta = VectorFiles.interop.frames.first { it.name == "delta_truncated" }
        assertTrue(Frame.decode(bytesFromHex(delta.bytes)).truncated)
    }

    @Test
    fun laneZeroIsAlwaysTheBucket() {
        for (body in listOf(Cbor.EMPTY_MAP, Cbor.map("seq" to Cbor.int(1), "uptimeMs" to Cbor.int(123_456_789)))) {
            val frame = Frame.encode(Frame.LANE_CONTROL, envelope = Envelope(t = "tick", b = body), bucket = 512)
            assertEquals(512, frame.size)
        }
    }

    @Test
    fun refusesToGrowTheBucket() {
        val big = Envelope(t = "x", b = Cbor.Bytes(ByteArray(600) { 7 }))
        val e = assertFailsWith<Frame.FrameException> { Frame.encode(0, envelope = big, bucket = 512) }
        assertEquals("E_FRAME_EXCEEDS_BUCKET", e.code)
    }

    @Test
    fun bulkPicksTheSmallestBucket() {
        assertEquals(1024, Frame.encodeBulk(Envelope(t = "plan.get", id = 1u)).size)
        assertEquals(4096, Frame.encodeBulk(Envelope(t = "x", b = Cbor.Bytes(ByteArray(2000)))).size)
    }

    @Test
    fun junkIsRefusedWithACode() {
        val cases = mapOf(
            "E_FRAME_SHORT" to byteArrayOf(1, 0),
            "E_FRAME_VERSION" to byteArrayOf(2, 0, 0, 0, 0, 0),
            "E_FRAME_TRUNCATED" to byteArrayOf(1, 0, 0, 0, 0, 9, 0xa0.toByte()),
        )
        for ((code, bytes) in cases) {
            assertEquals(code, assertFailsWith<Frame.FrameException> { Frame.decode(bytes) }.code)
        }
    }

    // Beyond the Swift suite.

    @Test
    fun anEnvelopeIsAMapWithAStringTypeAndAnIdThatFits() {
        assertEquals("E_FRAME_ENVELOPE", assertFailsWith<Frame.FrameException> { Frame.decode(frame("a0")) }.code)
        assertEquals("E_FRAME_ENVELOPE", assertFailsWith<Frame.FrameException> { Frame.decode(frame("a1617401")) }.code)
        assertEquals("E_FRAME_CBOR", assertFailsWith<Frame.FrameException> { Frame.decode(frame("a1")) }.code)
        // An id past u32 or below zero is dropped, not refused; unknown keys are ignored.
        assertNull(Frame.decode(frame("a2617461786269641b0000000100000000")).envelope.id)
        assertNull(Frame.decode(frame("a26174617862696420")).envelope.id)
        assertEquals(7u, Frame.decode(frame("a36174617862696407617a01")).envelope.id)
        // Padding past the payload is never inspected.
        assertEquals("x", Frame.decode(frame("a161746178") + byteArrayOf(1, 2, 3)).envelope.t)
    }

    @Test
    fun envelopeKeysAreWrittenTIdB() {
        val bytes = Frame.encode(1, envelope = Envelope(t = "a", id = 2u, b = Cbor.Null), bucket = 64)
        assertEquals("01010000000c" + "a3" + "6174" + "6161" + "626964" + "02" + "6162" + "f6", bytes.copyOf(18).hex)
        assertTrue(bytes.drop(18).all { it == 0.toByte() })
    }

    private fun frame(payloadHex: String): ByteArray {
        val payload = bytesFromHex(payloadHex)
        return byteArrayOf(1, 0, 0, 0, 0, payload.size.toByte()) + payload
    }
}
