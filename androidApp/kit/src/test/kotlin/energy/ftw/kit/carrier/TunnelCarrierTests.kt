@file:OptIn(DebugBuildOnly::class)

package energy.ftw.kit.carrier

import energy.ftw.kit.support.ManualScheduler
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.identity.CloudEndpoint
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.net.URI
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A box behind the fake FTW Cloud: the responder half of each phone's own
 * session, one per `sid`, admitting a paired key or a live pairing code and
 * answering a key it does not know with silence, as Core does. It echoes
 * each frame. (On iPhone it can also hand frames to a simulated box, for
 * the shell tests that come with the app model.)
 */
class FakeTunnelBox {
    private class Held(val key: ByteArray, val transport: NoiseTransport, val reply: (CloudWire.Tun) -> Unit)

    val staticKey: Primitives.KeyPair = Primitives.generateKeyPair()
    var paired: List<ByteArray> = emptyList()

    /** The QR code on the box's screen. Spent once. */
    var code: ByteArray? = null

    /** End each session at the phone's first transport frame, as the box does when another session of the device holds the slot. */
    var endsOnFirstFrame = false
    val opened = mutableListOf<UInt>()
    val ended = mutableListOf<UInt>()
    val frames = mutableListOf<ByteArray>()
    private val sessions = LinkedHashMap<UInt, Held>()

    val prologue: ByteArray get() = NoiseCarrier.prologue(staticKey.publicKey)

    fun receive(tun: CloudWire.Tun, device: ByteArray, reply: (CloudWire.Tun) -> Unit) {
        if (tun.ended) {
            sessions.remove(tun.sid)
            ended += tun.sid
            return
        }
        val s = sessions[tun.sid]
        if (s != null) {
            val frame = runCatching { s.transport.decrypt(tun.d) }.getOrNull() ?: return
            if (endsOnFirstFrame) {
                end(tun.sid)
                return
            }
            frames += frame
            runCatching { s.transport.encrypt(frame) }.getOrNull()?.let { reply(CloudWire.Tun(tun.sid, it)) }
            return
        }
        val hs = HandshakeState.responder(staticKey, prologue)
        val opening = runCatching {
            val payload = hs.readMessage(tun.d)
            Triple(payload, hs.writeMessage(), hs.split())
        }.getOrNull()
        if (opening == null) {
            // Not message 1 of a session this box holds: start again.
            reply(CloudWire.Tun(tun.sid, ByteArray(0)))
            return
        }
        val (payload, message2, keys) = opening
        // The service names the device; the handshake proves it.
        if (!keys.remoteStatic.contentEquals(device)) return
        if (!paired.holdsKey(keys.remoteStatic)) {
            val code = code
            if (code == null || !payload.contentEquals(code)) return
            this.code = null
            paired = paired + keys.remoteStatic
        }
        // One session per device: a new one ends the older.
        sessions.entries.removeIf { it.value.key.contentEquals(keys.remoteStatic) }
        sessions[tun.sid] = Held(keys.remoteStatic, NoiseTransport(keys), reply)
        opened += tun.sid
        reply(CloudWire.Tun(tun.sid, message2))
    }

    /** The box drops a session and says so. */
    fun end(sid: UInt) {
        val s = sessions.remove(sid) ?: return
        s.reply(CloudWire.Tun(sid, ByteArray(0)))
    }
}

/** A phone's FTW Cloud session with its box session riding it. */
class TunnelRig(
    private val test: TestScope,
    paired: Boolean = true,
    pair: ByteArray? = null,
    endpoint: ((FakeCloudService) -> CloudEndpoint)? = null,
) {
    val scheduler = ManualScheduler()
    val service = FakeCloudService(scheduler)
    val box = FakeTunnelBox()
    val device: Primitives.KeyPair = Primitives.generateKeyPair()
    val cloud: CloudCarrier
    val frames = mutableListOf<ByteArray>()
    val statuses = mutableListOf<CarrierStatus>()

    /** Send one frame the moment the session opens, as `Session` sends its hello. */
    var sayHello = false

    init {
        service.tunBox = box
        if (paired) {
            service.roster = listOf(device.publicKey)
            box.paired = listOf(device.publicKey)
        }
        cloud = CloudCarrier(endpoint?.invoke(service) ?: service.endpoint, HOME, device, looking = true, pair = pair, scheduler = scheduler, makeSocket = service.factory)
        cloud.setHandlers(onSnapshot = { _, _ -> }, onEnvelope = { _, _ -> }, onStatus = {})
    }

    /** The same Noise session the app carries through FTW Cloud. */
    fun session(code: ByteArray = ByteArray(0)): NoiseCarrier {
        val inner = TunnelCarrier(cloud, scheduler)
        val noise = NoiseCarrier(inner, device, box.staticKey.publicKey, box.prologue, code, scheduler)
        noise.setHandlers(
            onFrame = { frames += it },
            onStatus = { s ->
                statuses += s
                if (sayHello && s.isOpen) noise.send(byteArrayOf(0x68))
            },
        )
        return noise
    }

    /** Box sessions that opened, by their message 1 through the service. */
    val message1Sids: List<UInt> get() = box.opened

    fun run(ms: Double, step: Double = 5.0) {
        var left = ms
        while (left > 0) {
            test.runCurrent()
            scheduler.advance(min(step, left))
            left -= step
        }
        test.runCurrent()
    }

    companion object {
        const val HOME = "abcdefghijklmnopqrstuvwx23"
    }
}

/** Whether [needle] appears in [hay], byte for byte. */
private fun holds(hay: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty() || hay.size < needle.size) return false
    return (0..hay.size - needle.size).any { at -> needle.indices.all { hay[at + it] == needle[it] } }
}

/** The twin of TunnelCarrierTests.swift. */
class TunnelCarrierTests {
    /**
     * The box session's message 1 rides the app session's, so the box's
     * answer follows message 2 by one leg: up one round trip after TLS.
     */
    @Test
    fun theBoxSessionRidesMessage1AndIsUpOneRoundTripAfterTLS() = runTest {
        val rig = TunnelRig(this)
        rig.cloud.start()
        val noise = rig.session()
        // Socket open at 10 ms, message 1 at the service at 20, message 2
        // and the box's answer back at 30.
        rig.run(30.0)
        assertTrue(noise.status.isOpen)
        assertEquals(energy.ftw.shared.CarrierKind.TUNNEL, noise.kind)
        assertEquals(1, rig.service.nowBodies.size)
        assertNotNull(rig.service.nowBodies.first()["tun"])
        assertNull(rig.service.nowBodies.first()["pair"])
        assertEquals(1, rig.message1Sids.size)

        // Frames go both ways, sealed for the box alone.
        val frame = ByteArray(Frame.CONTROL_BUCKETS[0]) { 0x42 }
        assertTrue(noise.send(frame))
        rig.run(30.0)
        assertEquals(1, rig.box.frames.size)
        assertContentEquals(frame, rig.box.frames[0])
        assertEquals(1, rig.frames.size)
        assertContentEquals(frame, rig.frames[0])
        assertFalse(rig.service.tunsFromPhone.any { holds(it.d, frame.copyOf(32)) })
    }

    /**
     * The service already runs on the app's other key and refuses message
     * 1 under the first. The retry on the next key carries the box
     * session's message 1 again, or the box would never see it.
     */
    @Test
    fun aRetryOnTheOtherServiceKeyCarriesMessage1Again() = runTest {
        val rig = TunnelRig(this) { service ->
            CloudEndpoint(URI("wss://cloud.test/v1/app"), listOf(Primitives.generateKeyPair().publicKey, service.staticKey.publicKey))
        }
        rig.cloud.start()
        val noise = rig.session()
        rig.run(80.0)
        assertEquals(2, rig.service.dialled.size)
        assertEquals(1, rig.service.nowBodies.size)
        assertNotNull(rig.service.nowBodies.first()["tun"])
        assertTrue(noise.status.isOpen)
    }

    /** A session already dialling has sent its message 1: the box session's waits for message 2 and goes then. */
    @Test
    fun message1WaitsForMessage2WhenTheAppSessionIsAlreadyDialling() = runTest {
        val rig = TunnelRig(this)
        rig.cloud.start()
        rig.run(15.0)
        val noise = rig.session()
        rig.run(15.0)
        assertFalse(noise.status.isOpen)
        rig.run(25.0)
        assertTrue(noise.status.isOpen)
        assertNull(rig.service.nowBodies.first()["tun"])
        assertEquals(1, rig.service.tunsFromPhone.size)
    }

    /**
     * Every handshake draws a new sid, so the late end of an older session
     * can never end the new one, and the box never mistakes a second
     * message 1 for a frame of the first.
     */
    @Test
    fun eachHandshakeDrawsANewSid() = runTest {
        val rig = TunnelRig(this)
        rig.box.paired = emptyList()
        rig.cloud.start()
        val noise = rig.session()
        rig.run(100.0)
        // The box answers a key it does not know with silence.
        assertFalse(noise.status.isOpen)
        assertEquals(1, rig.service.tunsFromPhone.size)
        rig.box.paired = listOf(rig.device.publicKey)
        // The handshake's own deadline, then a retry with backoff.
        rig.run(NoiseCarrier.HANDSHAKE_DEADLINE_MS + NoiseCarrier.HANDSHAKE_BACKOFF_BASE_MS, step = 50.0)
        assertTrue(noise.status.isOpen)
        val sids = rig.service.tunsFromPhone.map { it.sid }
        assertEquals(2, sids.size)
        assertEquals(2, sids.toSet().size)
        assertEquals(listOf(sids[1]), rig.message1Sids)
    }

    /** The box dropped the session: a new one starts after a short backoff, under a new sid, on the same app session. */
    @Test
    fun anEndFromTheBoxStartsANewSession() = runTest {
        val rig = TunnelRig(this)
        rig.cloud.start()
        val noise = rig.session()
        rig.run(40.0)
        val first = rig.message1Sids.first()
        rig.box.end(first)
        rig.run(12.0)
        assertFalse(noise.status.isOpen)
        rig.run(TunnelCarrier.BACKOFF_BASE_MS + 50)
        assertTrue(noise.status.isOpen)
        assertEquals(2, rig.message1Sids.size)
        assertNotEquals(first, rig.message1Sids[1])
        assertEquals(1, rig.service.dialled.size)
    }

    /**
     * The box ends each session at the phone's first transport frame, as
     * when another session of this device holds the slot. The phone cannot
     * tell that from a box that dropped it, so it starts again, but ever
     * more slowly: no loop.
     */
    @Test
    fun endsAfterEachHandshakeSlowDown() = runTest {
        val rig = TunnelRig(this)
        rig.sayHello = true
        rig.box.endsOnFirstFrame = true
        rig.cloud.start()
        rig.session()
        rig.run(60_000.0, step = 50.0)
        // 0.25, 0.5, 1, 2, 4, 8, 16 and 30 s apart at the scheduler's
        // midpoint: eight sessions in a minute, not two hundred.
        assertTrue(rig.message1Sids.size <= 9)
        assertTrue(rig.message1Sids.size >= 6)
        assertEquals(1, rig.service.dialled.size)
    }

    /** A session that carried for a while and then ended, as when the box restarts, starts again at once whatever ended before it. */
    @Test
    fun aSettledSessionThatEndsStartsAgainAtOnce() = runTest {
        val rig = TunnelRig(this)
        rig.sayHello = true
        rig.box.endsOnFirstFrame = true
        rig.cloud.start()
        val noise = rig.session()
        rig.run(8_000.0, step = 50.0)
        val before = rig.message1Sids.size
        rig.box.endsOnFirstFrame = false
        rig.run(20_000.0, step = 50.0)
        assertTrue(noise.status.isOpen)
        rig.run(TunnelCarrier.SETTLED_MS, step = 100.0)
        val carried = rig.message1Sids.last()
        rig.box.end(carried)
        rig.run(TunnelCarrier.BACKOFF_BASE_MS, step = 10.0)
        assertEquals(before + 2, rig.message1Sids.size)
        assertTrue(noise.status.isOpen)
    }

    /** A frame or an end that arrives for a session this phone has left is dropped: the sid names the session it belongs to. */
    @Test
    fun aLateFrameOfAnOlderSessionIsDropped() = runTest {
        val rig = TunnelRig(this)
        rig.service.silentTun = true
        rig.cloud.start()
        val tunnel = TunnelCarrier(rig.cloud, rig.scheduler)
        val frames = mutableListOf<ByteArray>()
        tunnel.setHandlers(onFrame = { frames += it }, onStatus = {})
        tunnel.beginSession()
        val old = tunnel.sid
        assertTrue(tunnel.send(byteArrayOf(0xaa.toByte())))
        rig.run(40.0)
        tunnel.beginSession()
        val socket = assertNotNull(rig.service.current)
        socket.tun(CloudWire.Tun(old, byteArrayOf(1)))
        socket.tun(CloudWire.Tun(old, ByteArray(0)))
        socket.tun(CloudWire.Tun(tunnel.sid, byteArrayOf(2)))
        rig.run(30.0)
        assertEquals(listOf(listOf<Byte>(2)), frames.map { it.toList() })
        assertTrue(tunnel.status.isOpen)
    }

    /** A wake after sleep dials the app session afresh, as the relay does: a socket that looks open may be dead. */
    @Test
    fun aWakeDialsAfresh() = runTest {
        val rig = TunnelRig(this)
        rig.cloud.start()
        val noise = rig.session()
        rig.run(40.0)
        noise.wake()
        rig.run(40.0)
        assertEquals(2, rig.service.dialled.size)
        assertTrue(noise.status.isOpen)
        // Its message 1 rode the new app session's.
        assertEquals(2, rig.service.nowBodies.size)
        assertNotNull(rig.service.nowBodies.last()["tun"])
    }

    /** Closing the box session ends it at the box and leaves the app session up for the readable copy. */
    @Test
    fun closingEndsTheBoxSessionAndLeavesTheAppSession() = runTest {
        val rig = TunnelRig(this)
        rig.cloud.start()
        val noise = rig.session()
        rig.run(40.0)
        val sid = rig.message1Sids.first()
        noise.close("test")
        rig.run(30.0)
        assertEquals(listOf(sid), rig.box.ended)
        assertTrue(rig.cloud.status.isOpen)
    }

    /** The app session closing for good closes the tunnel for good. */
    @Test
    fun aClosedAppSessionClosesTheTunnel() = runTest {
        val rig = TunnelRig(this)
        rig.cloud.start()
        val tunnel = TunnelCarrier(rig.cloud, rig.scheduler)
        rig.run(40.0)
        assertTrue(tunnel.status.isOpen)
        rig.cloud.close()
        assertEquals(CarrierStatus.Closed("FTW Cloud session closed", retryable = false), tunnel.status)
        assertFalse(tunnel.send(byteArrayOf(1)))
    }

    /**
     * A new phone is in no roster. It proves the code it scanned by its
     * hash, the service admits it once, and the box pairs it inside the
     * session as over the relay: the code itself never leaves the Noise
     * session to the box.
     */
    @Test
    fun aNewPhonePairsThroughTheService() = runTest {
        val code = randomBytes(16)
        val hash = CloudWire.pairingHash(TunnelRig.HOME, code)
        val rig = TunnelRig(this, paired = false, pair = hash)
        rig.service.pending += hash
        rig.box.code = code
        rig.cloud.start()
        val noise = rig.session(code)
        rig.run(40.0)
        assertTrue(noise.status.isOpen)
        assertContentEquals(hash, rig.service.nowBodies.first()["pair"]?.byteString)
        assertTrue(rig.service.pending.isEmpty())
        assertEquals(1, rig.box.paired.size)
        assertContentEquals(rig.device.publicKey, rig.box.paired[0])
        assertFalse(rig.service.tunsFromPhone.any { holds(it.d, code) })
    }
}
