package energy.ftw.kit.nearby

import energy.ftw.kit.identity.EnrollmentTest
import energy.ftw.shared.nearby.NearbyNetwork
import energy.ftw.wire.support.bytesFromHex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Swift's `NearbyWireTests` in `FTWKitTests/NearbyTests.swift`. */
class NearbyWireTests {
    companion object {
        /**
         * Made outside this code, with X25519, HKDF-SHA256 and
         * ChaCha20-Poly1305 from Python's `cryptography`: phone key 01..20,
         * box key 65..84, nonce c8..d3. A box written in another language
         * must make the same bytes.
         */
        val phoneKey = bytesFromHex("0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20")
        val request = bytesFromHex("0107a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c")
        val reply = bytesFromHex(
            "015714769d116bf76436ae74bc793d2c30ad1903c59ac5273805c7e2698b410c36c8c9cacbcccdcecfd0d1d2d39904803673f39cf481a7cbcc71ecac" +
                "875006739835368079042a87ff62a6bd3d308165f553475903146a16e055e8f526b75e17a62bd9e6004e",
        )
        const val LINK = "https://app.ftw.energy/p#v3.nearby-vector"
    }

    @Test
    fun opensTheVectorMadeOutsideThisCode() {
        val ask = NearbyWire.Ask.withKey(phoneKey)
        assertContentEquals(request, ask.request)
        assertEquals(LINK, ask.open(reply))
    }

    @Test
    fun aReplyCrossesInPiecesAndOpensOnlyForItsAsk() {
        val ask = NearbyWire.Ask()
        val reply = NearbyWire.answer(ask.request, EnrollmentTest.V3)
        val assembler = NearbyWire.Assembler()
        var whole: ByteArray? = null
        // 20 bytes is what the oldest Bluetooth link carries at a time.
        for (chunk in NearbyWire.chunks(reply, size = 20)) {
            assertTrue(chunk.size <= 20)
            assertNull(whole)
            whole = assembler.add(chunk)
        }
        assertEquals(EnrollmentTest.V3, ask.open(whole!!))
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.Ask().open(reply) }
    }

    @Test
    fun aChangedReplyAndAStrangeRequestAreRefused() {
        val ask = NearbyWire.Ask.withKey(phoneKey)
        val changed = reply.copyOf()
        changed[changed.size - 1] = (changed[changed.size - 1].toInt() xor 1).toByte()
        assertFailsWith<NearbyWire.Fault.Malformed> { ask.open(changed) }
        assertFailsWith<NearbyWire.Fault.Malformed> { ask.open(ByteArray(0)) }
        assertFailsWith<NearbyWire.Fault.Malformed> { ask.open(byteArrayOf(1, 2, 3)) }
        assertEquals("owned", assertFailsWith<NearbyWire.Fault.Refused> { ask.open(NearbyWire.refusal("owned")) }.reason)
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.answer(byteArrayOf(2) + request.copyOfRange(1, request.size), "x") }
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.answer(byteArrayOf(1, 2, 3), "x") }
    }

    @Test
    fun anAssemblerRefusesMoreThanItWasPromised() {
        val assembler = NearbyWire.Assembler()
        assertNull(assembler.add(byteArrayOf(0)))
        assertNull(assembler.add(byteArrayOf(2, 7)))
        assertFailsWith<NearbyWire.Fault.Malformed> { assembler.add(byteArrayOf(8, 9)) }
        val empty = NearbyWire.Assembler()
        assertFailsWith<NearbyWire.Fault.Malformed> { empty.add(byteArrayOf(0, 0)) }
    }

    @Test
    fun readsWhatABoxSaysOfItself() {
        val info = NearbyWire.info("""{"v":1,"name":"FTW-7K2P","state":"new"}""".toByteArray())
        assertEquals(NearbyWire.Info(name = "FTW-7K2P", state = "new"), info)
        assertTrue(info.isNew)
        assertFalse(NearbyWire.Info(name = "FTW-7K2P", state = "owned").isNew)
        assertFalse(NearbyWire.Info(v = 2, name = "FTW-7K2P", state = "new").isNew)
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.info("{}".toByteArray()) }
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.info("""{"v":1,"name":"","state":"new"}""".toByteArray()) }
        // A box too old to say whether it is online is taken as online.
        assertTrue(info.isOnline)
        val offline = NearbyWire.info("""{"v":1,"name":"FTW-7K2P","state":"new","online":false,"wifi":"password"}""".toByteArray())
        assertFalse(offline.isOnline)
        assertEquals("password", offline.wifi)
    }

    /** Android's own: a field of the wrong kind is no answer, as Swift's decoder refuses it. */
    @Test
    fun aFieldOfTheWrongKindIsNoAnswer() {
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.info("""{"v":1,"name":"FTW-7K2P","state":"new","online":"yes"}""".toByteArray()) }
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.info("""{"v":"1","name":"FTW-7K2P","state":"new"}""".toByteArray()) }
        assertFailsWith<NearbyWire.Fault.Malformed> { NearbyWire.info("""["v"]""".toByteArray()) }
        assertNull(NearbyWire.info("""{"v":1,"name":"FTW-7K2P","state":"new","online":null,"wifi":null}""".toByteArray()).wifi)
    }

    /** The app writes the network to the service this file names. */
    @Test
    fun theNetworkGoesToTheSameService() {
        assertEquals(NearbyWire.SERVICE, NearbyNetwork.SERVICE)
    }
}
