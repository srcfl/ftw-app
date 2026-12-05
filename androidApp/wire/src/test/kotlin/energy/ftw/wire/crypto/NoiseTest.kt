package energy.ftw.wire.crypto

import energy.ftw.wire.VectorFiles
import energy.ftw.wire.checks.NoiseChecks
import energy.ftw.wire.support.randomBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The twin of NoiseTests.swift, test for test. */
class NoiseTest {
    @Test
    fun namesTheProtocol() {
        assertEquals("Noise_IK_25519_ChaChaPoly_SHA256", Noise.PROTOCOL_NAME)
        assertEquals(32, Noise.PROTOCOL_NAME.encodeToByteArray().size)
    }

    @Test
    fun cacophonyHandshakeAndTransport() = NoiseChecks.cacophonyHandshakeAndTransport()

    @Test
    fun splitTwiceIsRefused() {
        val (i, r) = pair()
        r.readMessage(i.writeMessage())
        i.readMessage(r.writeMessage())
        i.split()
        val e = assertFailsWith<Noise.NoiseException> { i.split() }
        assertEquals("E_NOISE_STATE", e.code)
    }

    @Test
    fun aStrayMessageTwoLeavesTheHandshakeWaiting() {
        // Two phones in one room of the retired relay read each other's
        // 48-byte replies. A reply that does not authenticate must not poison
        // the state.
        val (i, r) = pair()
        r.readMessage(i.writeMessage())
        val genuine = r.writeMessage()
        assertFailsWith<Noise.NoiseException> { i.readMessage(randomBytes(48)) }
        i.readMessage(genuine)
        assertTrue(i.isComplete)
    }

    @Test
    fun aPinnedKeyThatIsNotTheBoxFailsAtTheFirstDecryption() {
        val box = Primitives.generateKeyPair()
        val impostor = Primitives.generateKeyPair()
        val app = Primitives.generateKeyPair()
        val i = HandshakeState.initiator(staticKey = app, remoteStatic = box.publicKey)
        val r = HandshakeState.responder(staticKey = impostor)
        val m1 = i.writeMessage()
        val e = assertFailsWith<Noise.NoiseException> { r.readMessage(m1) }
        assertEquals("E_NOISE_AUTH", e.code)
    }

    @Test
    fun sharedInteropVectors() = NoiseChecks.sharedInteropVectors(VectorFiles.interop)

    @Test
    fun replayWindowRefusesARepeatAndAcceptsLateFrames() {
        val (app, boxSide) = transports()
        val w0 = boxSide.encrypt(byteArrayOf(0))
        val w1 = boxSide.encrypt(byteArrayOf(1))
        val w2 = boxSide.encrypt(byteArrayOf(2))
        assertContentEquals(byteArrayOf(2), app.decrypt(w2))
        assertContentEquals(byteArrayOf(0), app.decrypt(w0))
        assertEquals("E_NOISE_REPLAY", assertFailsWith<Noise.NoiseException> { app.decrypt(w0) }.code)
        assertContentEquals(byteArrayOf(1), app.decrypt(w1))

        // A forged frame does not move the window.
        val forged = boxSide.encrypt(byteArrayOf(3))
        forged[forged.size - 1] = (forged[forged.size - 1].toInt() xor 1).toByte()
        assertEquals("E_NOISE_AUTH", assertFailsWith<Noise.NoiseException> { app.decrypt(forged) }.code)
    }

    /**
     * The window spans 16 words. Frames in a shuffled order, over shifts of
     * every size, open exactly as a plain record of what was seen says they
     * should; the same as appwire's test in srcfl/ftw.
     */
    @Test
    fun theWindowMatchesARecordOfWhatWasSeen() {
        val (app, boxSide) = transports()
        val n = 3_000
        val wires = List(n) { boxSide.encrypt(byteArrayOf(it.toByte())) }
        val rng = SplitMix(1uL)
        val window = NoiseTransport.REPLAY_WINDOW.toInt()
        val order = MutableList(n) { it }
        for (k in order.indices) {
            val j = minOf(order.size - 1, k + (rng.next() % (2 * window).toULong()).toInt())
            order[k] = order[j].also { order[j] = order[k] }
        }
        repeat(n / 10) { order.add((rng.next() % n.toULong()).toInt()) }
        val seen = HashSet<Int>()
        var highest = -1
        for (k in order) {
            val want = k !in seen && (highest < 0 || k > highest || highest - k < window)
            val got = runCatching { app.decrypt(wires[k]) }.isSuccess
            assertEquals(want, got, "frame $k with highest $highest")
            if (got) {
                seen.add(k)
                highest = maxOf(highest, k)
            }
        }
    }

    // Beyond the Swift suite: what the port must also keep.

    @Test
    fun aClosedTransportRefusesBothWays() {
        val (app, boxSide) = transports()
        val wire = boxSide.encrypt(byteArrayOf(1))
        app.close()
        assertEquals("E_NOISE_CLOSED", assertFailsWith<Noise.NoiseException> { app.decrypt(wire) }.code)
        assertEquals("E_NOISE_CLOSED", assertFailsWith<Noise.NoiseException> { app.encrypt(byteArrayOf(1)) }.code)
    }

    @Test
    fun theCounterNeverReachesTheReservedNonce() {
        val c = CipherState(ByteArray(32))
        assertEquals(
            "E_NOISE_NONCE_EXHAUSTED",
            assertFailsWith<Noise.NoiseException> { c.setNonce(Noise.MAX_NONCE) }.code,
        )
        c.setNonce(Noise.MAX_NONCE - 1uL)
        c.encrypt(ByteArray(0), ByteArray(0))
        assertEquals(
            "E_NOISE_NONCE_EXHAUSTED",
            assertFailsWith<Noise.NoiseException> { c.encrypt(ByteArray(0), ByteArray(0)) }.code,
        )
    }

    @Test
    fun aCipherWithoutAKeyPassesDataThroughAndADestroyedOneRefuses() {
        val c = CipherState()
        val data = byteArrayOf(1, 2, 3)
        val out = c.encrypt(ByteArray(0), data)
        assertContentEquals(data, out)
        out[0] = 9
        assertEquals(1, data[0], "the pass-through is a copy")
        c.destroy()
        assertEquals("E_NOISE_CLOSED", assertFailsWith<Noise.NoiseException> { c.encrypt(ByteArray(0), data) }.code)
    }

    @Test
    fun aLowOrderEphemeralEndsTheHandshakeWithTheDhCode() {
        val box = Primitives.generateKeyPair()
        val r = HandshakeState.responder(staticKey = box)
        val m1 = ByteArray(Noise.MESSAGE1_OVERHEAD)
        val e = assertFailsWith<Noise.NoiseException> { r.readMessage(m1) }
        assertEquals("E_NOISE_DH", e.code)
    }

    @Test
    fun theTransportSaysItsOverheadAndKeepsTheFrameLength() {
        val (app, boxSide) = transports()
        for (size in listOf(0, 1, 256, 512, 16384)) {
            val wire = app.encrypt(ByteArray(size))
            assertEquals(size + NoiseTransport.OVERHEAD, wire.size)
            assertEquals(size, boxSide.decrypt(wire).size)
        }
        assertEquals("E_NOISE_MESSAGE", assertFailsWith<Noise.NoiseException> { app.decrypt(ByteArray(23)) }.code)
    }

    private fun pair(): Pair<HandshakeState, HandshakeState> {
        val box = Primitives.generateKeyPair()
        val app = Primitives.generateKeyPair()
        return HandshakeState.initiator(staticKey = app, remoteStatic = box.publicKey) to
            HandshakeState.responder(staticKey = box)
    }

    private fun transports(): Pair<NoiseTransport, NoiseTransport> {
        val (i, r) = pair()
        r.readMessage(i.writeMessage())
        i.readMessage(r.writeMessage())
        return NoiseTransport(i.split()) to NoiseTransport(r.split())
    }
}

/** A small seeded generator, so the shuffle is the same on every run. */
private class SplitMix(private var state: ULong) {
    fun next(): ULong {
        state += 0x9E37_79B9_7F4A_7C15uL
        var z = state
        z = (z xor (z shr 30)) * 0xBF58_476D_1CE4_E5B9uL
        z = (z xor (z shr 27)) * 0x94D0_49BB_1331_11EBuL
        return z xor (z shr 31)
    }
}
