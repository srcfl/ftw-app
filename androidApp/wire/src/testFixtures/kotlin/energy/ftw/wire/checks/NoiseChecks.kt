package energy.ftw.wire.checks

import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.Noise
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Whole handshakes and transport messages against fixed vectors. The JVM
 * tests and :devicecheck both run these.
 */
public object NoiseChecks {
    /** Cacophony's vector for Noise_IK_25519_ChaChaPoly_SHA256, the one the web app tests against. */
    public fun cacophonyHandshakeAndTransport() {
        fun key(hex: String) = Primitives.keyPairFromSecret(bytesFromHex(hex))
        val prologue = bytesFromHex("4a6f686e2047616c74")
        val initStatic = key("e61ef9919cde45dd5f82166404bd08e38bceb5dfdfded0a34c8df7ed542214d1")
        val respRemoteStatic = "31e0303fd6418d2f8c0e78b91f22e8caed0fbe48656dcf4767e4834f701b8f62"
        val handshakeHash = "0b0f68fb0c27e03ce9b97565995ed4838cc0581b762ef72b062f6a546419fad7"
        val messages = listOf(
            "4c756477696720766f6e204d69736573" to
                "ca35def5ae56cec33dc2036731ab14896bc4c75dbb07a61f879f8e3afa4c7944718da798efbcd91528520204f904b9bd" +
                "6c7413dccdc214d951e15253e39987f18146e8cd0873654207148333479d4d16c289f0294b29960a72f48e0b7bba2e89" +
                "083169825e59642148d492020664ccf7",
            "4d757272617920526f746862617264" to
                "95ebc60d2b1fa672c1f46a8aa265ef51bfe38e7ccb39ec5be34069f1448088435361e70b2ed446e6c9ec387d1d6b3b84" +
                "0f194e373979d241b203c4acafccf5",
            "462e20412e20486179656b" to "050e9f3c8fac16b68dbce8f8c4bfbf6617c897f9ada4aa29aa19c8",
            "4361726c204d656e676572" to "344233a6cabb7141d80f3da2fedc311d9646bbb0f505afe403a667",
            "4a65616e2d426170746973746520536179" to "62cdeeb172ad7ade7aa7d9e069da5790f12331bfa00177787a1d0810c67dc3b2b4",
            "457567656e2042f6686d20766f6e2042617765726b" to "029bead1b40992327044d409d9a1f3ad8f36c3c452775d557e18bbeb2e8dfcead32d514024",
        )

        val initiator = HandshakeState.initiator(
            staticKey = initStatic,
            remoteStatic = bytesFromHex(respRemoteStatic),
            prologue = prologue,
            ephemeral = key("893e28b9dc6ca8d611ab664754b8ceb7bac5117349a4439a6b0569da977c464a"),
        )
        val responder = HandshakeState.responder(
            staticKey = key("4a3acbfdb163dec651dfa3194dece676d437029c62a408b4c5ea9114246e4893"),
            prologue = prologue,
            ephemeral = key("bbdb4cdbd309f1a1f2e1456967fe288cadd6f712d65dc7b7793d5e63da6b375b"),
        )

        val m1 = initiator.writeMessage(bytesFromHex(messages[0].first))
        assertEquals(messages[0].second, m1.hex)
        assertEquals(messages[0].first, responder.readMessage(m1).hex)

        val m2 = responder.writeMessage(bytesFromHex(messages[1].first))
        assertEquals(messages[1].second, m2.hex)
        assertEquals(messages[1].first, initiator.readMessage(m2).hex)

        val a = initiator.split()
        val b = responder.split()
        assertEquals(handshakeHash, a.handshakeHash.hex)
        assertEquals(handshakeHash, b.handshakeHash.hex)
        assertEquals(respRemoteStatic, a.remoteStatic.hex)
        assertContentEquals(initStatic.publicKey, b.remoteStatic)

        messages.drop(2).forEachIndexed { i, (plain, cipher) ->
            val fromInitiator = i % 2 == 0
            val sender = if (fromInitiator) a.send else b.send
            val receiver = if (fromInitiator) b.recv else a.recv
            val ct = sender.encrypt(ByteArray(0), bytesFromHex(plain))
            assertEquals(cipher, ct.hex)
            assertEquals(plain, receiver.decrypt(ByteArray(0), ct).hex)
        }
    }

    /**
     * The web app's handshake and transport, byte for byte: keys, both
     * handshake messages, the handshake hash, and every transport step from
     * each side.
     */
    public fun sharedInteropVectors(v: InteropVectors) {
        assertEquals(Noise.PROTOCOL_NAME, v.protocolName)
        val hs = v.handshake
        val appStatic = Primitives.keyPairFromSecret(bytesFromHex(hs.initiatorStatic))
        val boxStatic = Primitives.keyPairFromSecret(bytesFromHex(hs.responderStatic))
        assertEquals(hs.initiatorStaticPublic, appStatic.publicKey.hex)
        assertEquals(hs.responderStaticPublic, boxStatic.publicKey.hex)

        val app = HandshakeState.initiator(
            staticKey = appStatic,
            remoteStatic = boxStatic.publicKey,
            prologue = bytesFromHex(hs.prologue),
            ephemeral = Primitives.keyPairFromSecret(bytesFromHex(hs.initiatorEphemeral)),
        )
        val box = HandshakeState.responder(
            staticKey = boxStatic,
            prologue = bytesFromHex(hs.prologue),
            ephemeral = Primitives.keyPairFromSecret(bytesFromHex(hs.responderEphemeral)),
        )
        val m1 = app.writeMessage(bytesFromHex(hs.message1Payload))
        assertEquals(hs.message1, m1.hex)
        assertEquals(hs.message1Payload, box.readMessage(m1).hex)
        val m2 = box.writeMessage(bytesFromHex(hs.message2Payload))
        assertEquals(hs.message2, m2.hex)
        assertEquals(hs.message2Payload, app.readMessage(m2).hex)

        val appSide = NoiseTransport(app.split())
        val boxSide = NoiseTransport(box.split())
        assertEquals(hs.handshakeHash, appSide.handshakeHash.hex)

        val frames = v.frames.associate { it.name to bytesFromHex(it.bytes) }
        for (step in v.transport) {
            val frame = frames.getValue(step.frame)
            if (step.from == "app") {
                assertEquals(step.seq, appSide.nextSeq)
                val wire = appSide.encrypt(frame)
                assertEquals(step.wire, wire.hex, "app frame ${step.frame} at ${step.seq}")
                assertContentEquals(frame, boxSide.decrypt(wire))
            } else {
                assertContentEquals(frame, appSide.decrypt(bytesFromHex(step.wire)), "box frame ${step.frame} at ${step.seq}")
            }
        }
    }
}
