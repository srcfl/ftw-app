@file:OptIn(DebugBuildOnly::class)

package energy.ftw.kit.carrier

import energy.ftw.kit.support.ManualScheduler
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.carrier.CloudTiles
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.carrier.FakeCloudBox
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.identity.CloudEndpoint
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.protocol.encodeCbor
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.net.URI
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whether [keys] holds [key], byte for byte. */
internal fun List<ByteArray>.holdsKey(key: ByteArray): Boolean = any { it.contentEquals(key) }

/**
 * FTW Cloud's app endpoint, as `ftwcloudd` answers it, behind fake sockets:
 * Noise IK as responder, a phone admitted only by a key in its roster, the
 * snapshot in message 2, then pushes.
 */
class FakeCloudService(val scheduler: ManualScheduler) {
    val staticKey: Primitives.KeyPair = Primitives.generateKeyPair()
    var roster: List<ByteArray> = emptyList()
    var held: List<CloudWire.Envelope> = emptyList()

    /** The box's tiles the service holds, as it answers `tiles.get`. */
    var tiles: List<CloudWire.Envelope> = emptyList()
    var online = true
    var latencyMs = 10.0

    /** Refuse every handshake made with this key, as a service that has moved to another key would. */
    var refuseKey: ByteArray? = null

    /** The box behind the service, for the tunnel. Null: no box takes `tun`, and the service ends each box session a phone starts. */
    var tunBox: FakeTunnelBox? = null

    /** The roster lists the phone without `tun`, as an older box's does: the service passes nothing on and says nothing. */
    var silentTun = false

    /** Pairing hashes the box lists while its QR shows. Each admits one session. */
    val pending: MutableList<ByteArray> = mutableListOf()
    val dialled = mutableListOf<URI>()
    val nows = mutableListOf<Int>()

    /** Message 1's `now` bodies, whole. */
    val nowBodies = mutableListOf<Cbor>()

    /** Every `tun` a phone sent, from message 1 or the stream. */
    val tunsFromPhone = mutableListOf<CloudWire.Tun>()
    val received = mutableListOf<CloudWire.Envelope>()
    private val sessions = mutableListOf<FakeCloudSocket>()

    val endpoint: CloudEndpoint get() = CloudEndpoint(URI("wss://cloud.test/v1/app"), listOf(staticKey.publicKey))

    val factory: WebSocketFactory = WebSocketFactory { url, events ->
        dialled += url
        val socket = FakeCloudSocket(this, url, events)
        sessions += socket
        scheduler.after(latencyMs) { if (!socket.closed) events.onOpen() }
        socket
    }

    val current: FakeCloudSocket? get() = sessions.lastOrNull { !it.closed }

    fun push(env: CloudWire.Envelope) {
        held = held + env
        current?.push(env)
    }

    fun close(code: Int) {
        val s = current ?: return
        s.closed = true
        s.events.onClose(code, "")
    }

    internal fun receive(bytes: ByteArray, socket: FakeCloudSocket) {
        val transport = socket.transport
        if (transport != null) {
            val env = runCatching { CloudWire.Envelope.decode(CloudWire.decodeFrame(transport.decrypt(bytes))) }.getOrNull()
            if (env == null) {
                socket.closeFromService(CloudWire.CLOSE_PROTOCOL)
                return
            }
            received += env
            if (env.t == CloudWire.MSG_TUN) runCatching { CloudWire.Tun.from(env.b) }.getOrNull()?.let { phoneTun(it, socket) }
            if (env.t == CloudTiles.MSG_TILES_GET) answerTiles(env, socket)
            return
        }
        val home = socket.url.query?.split("&")?.firstOrNull { it.startsWith("home=") }?.removePrefix("home=") ?: ""
        val key = if (refuseKey?.contentEquals(staticKey.publicKey) == true) Primitives.generateKeyPair() else staticKey
        val hs = HandshakeState.responder(key, CloudWire.appPrologue(home))
        val now = runCatching { CloudWire.Envelope.decode(hs.readMessage(bytes)) }.getOrNull()
        if (now == null || now.t != CloudWire.MSG_NOW) {
            socket.closeFromService(CloudWire.CLOSE_DENIED)
            return
        }
        val body = runCatching { decodeCbor(now.b) }.getOrDefault(Cbor.Null)
        nowBodies += body
        nows += body["hz"]?.int32 ?: -1
        val opened = runCatching { hs.writeMessage(snapshotPayload()) to hs.split() }.getOrNull()
        if (opened == null) {
            socket.closeFromService(CloudWire.CLOSE_DENIED)
            return
        }
        val (message2, keys) = opened
        var admitted = roster.holdsKey(keys.remoteStatic)
        val pair = body["pair"]?.byteString
        if (!admitted && pair != null && pending.removeIf { it.contentEquals(pair) }) admitted = true
        if (!admitted) {
            socket.closeFromService(CloudWire.CLOSE_DENIED)
            return
        }
        socket.transport = NoiseTransport(keys)
        socket.device = keys.remoteStatic
        socket.deliver(message2)
        body["tun"]?.let { t -> runCatching { CloudWire.Tun.from(encodeCbor(t)) }.getOrNull()?.let { phoneTun(it, socket) } }
    }

    /** `tiles.get`: each tile held that the phone lacks, then `tiles.end`. */
    private fun answerTiles(ask: CloudWire.Envelope, socket: FakeCloudSocket) {
        val have = HashMap<String, String>()
        for (e in runCatching { decodeCbor(ask.b) }.getOrNull()?.get("have")?.entries ?: emptyList()) {
            val k = e.key.string ?: continue
            have[k] = e.value.string ?: continue
        }
        var n = 0
        for (env in tiles) {
            val t = runCatching { CloudTiles.Tiles.from(env.b) }.getOrNull()
            if (t != null && !t.partial && have[t.tileId] == t.etag) continue
            socket.push(env)
            n += 1
        }
        socket.push(CloudWire.Envelope.decode(CloudWire.encodeUnsigned(CloudTiles.MSG_TILES_END, Cbor.map("n" to Cbor.int(n)))))
    }

    /** One `tun` from a phone: to the box, or ended at once when there is no box to take it. */
    private fun phoneTun(tun: CloudWire.Tun, socket: FakeCloudSocket) {
        tunsFromPhone += tun
        if (silentTun) return
        val box = tunBox
        if (box == null) {
            if (!tun.ended) socket.tun(CloudWire.Tun(tun.sid, ByteArray(0)))
            return
        }
        box.receive(tun, socket.device ?: ByteArray(0)) { reply -> socket.tun(reply) }
    }

    fun snapshotPayload(envelopes: List<CloudWire.Envelope>? = null): ByteArray {
        val envs = (envelopes ?: held).map { Cbor.map("b" to Cbor.Bytes(it.b), "t" to Cbor.Text(it.t), "sig" to Cbor.Bytes(it.sig)) }
        return CloudWire.encodeUnsigned(
            CloudWire.MSG_SNAPSHOT,
            Cbor.map("envelopes" to Cbor.Array(envs), "lastSeenMs" to Cbor.int(scheduler.nowMs.toLong()), "online" to Cbor.Bool(online), "more" to Cbor.int(0)),
        )
    }

    val watches: List<Int>
        get() = received.filter { it.t == CloudWire.MSG_WATCH }.mapNotNull { runCatching { decodeCbor(it.b) }.getOrNull()?.get("hz")?.int32 }
}

/** One socket to the [FakeCloudService]. */
class FakeCloudSocket(private val service: FakeCloudService, val url: URI, val events: WebSocketEvents) : WebSocketConnection {
    var closed = false
    var transport: NoiseTransport? = null

    /** The key message 1 proved. */
    var device: ByteArray? = null

    override fun send(data: ByteArray) {
        if (closed) return
        service.scheduler.after(service.latencyMs) { if (!closed) service.receive(data, this) }
    }

    fun deliver(bytes: ByteArray) {
        service.scheduler.after(service.latencyMs) { if (!closed) events.onBinary(bytes) }
    }

    /** As a QUIC datagram. */
    fun deliverDatagram(bytes: ByteArray) {
        service.scheduler.after(service.latencyMs) {
            if (!closed) (events.onDatagram ?: events.onBinary)(bytes)
        }
    }

    fun push(env: CloudWire.Envelope) {
        val transport = transport ?: return
        val message = runCatching { transport.encrypt(CloudWire.encodeFrame(env.encode())) }.getOrNull() ?: return
        deliver(message)
    }

    /** One message of the phone's box session, from the box. */
    fun tun(t: CloudWire.Tun) {
        push(CloudWire.Envelope.decode(CloudWire.encodeUnsigned(CloudWire.MSG_TUN, t.body)))
    }

    fun closeFromService(code: Int) {
        service.scheduler.after(service.latencyMs) {
            if (!closed) {
                closed = true
                events.onClose(code, "")
            }
        }
    }

    override fun close() {
        closed = true
    }
}

/** A phone's carrier and the events it delivered. */
class CloudRig(private val test: TestScope, looking: Boolean = true, endpoint: ((FakeCloudService) -> CloudEndpoint)? = null) {
    val scheduler = ManualScheduler()
    val service = FakeCloudService(scheduler)
    val device: Primitives.KeyPair = Primitives.generateKeyPair()
    val box = FakeCloudBox(1)
    val carrier: CloudCarrier
    val snapshots = mutableListOf<CloudWire.Snapshot>()
    val envelopes = mutableListOf<CloudWire.Envelope>()
    val statuses = mutableListOf<CloudCarrier.Status>()

    init {
        service.roster = listOf(device.publicKey)
        carrier = CloudCarrier(endpoint?.invoke(service) ?: service.endpoint, box.home, device, looking, scheduler = scheduler, makeSocket = service.factory)
        carrier.setHandlers(
            onSnapshot = { s, _ -> snapshots += s },
            onEnvelope = { e, _ -> envelopes += e },
            onStatus = { s -> statuses += s },
        )
    }

    val at: Long get() = scheduler.nowMs.toLong()

    fun run(ms: Double) {
        var left = ms
        while (left > 0) {
            test.runCurrent()
            scheduler.advance(min(10.0, left))
            left -= 10
        }
    }
}

/** The twin of CloudCarrierTests.swift. */
class CloudCarrierTests {
    /**
     * One round trip after the socket opens, the service's copy is here;
     * each later change follows on the same socket.
     */
    @Test
    fun theSnapshotComesInMessage2AndChangesFollow() = runTest {
        val rig = CloudRig(this)
        rig.box.start = rig.at - 60_000
        rig.service.held = listOf(rig.box.fullLive(rig.at, age = 500))
        rig.carrier.start()
        rig.run(50.0)
        assertEquals("wss://cloud.test/v1/app?home=${rig.box.home}", rig.service.dialled.first().toString())
        assertEquals(listOf(CloudWire.HZ_LOOKING), rig.service.nows)
        assertTrue(rig.carrier.status.isOpen)
        assertEquals(1, rig.snapshots.size)
        assertEquals(rig.service.held, rig.snapshots.first().envelopes)

        val hb = rig.box.hb(rig.at, age = 900, liveSeq = 1uL)
        rig.service.push(hb)
        rig.run(30.0)
        assertEquals(listOf(hb), rig.envelopes)
    }

    @Test
    fun lookingAwayAndBackIsSaid() = runTest {
        val rig = CloudRig(this, looking = false)
        rig.carrier.start()
        rig.run(50.0)
        assertEquals(listOf(CloudWire.HZ_AWAY), rig.service.nows)
        rig.carrier.setLooking(true)
        rig.carrier.setLooking(true)
        rig.carrier.setLooking(false)
        rig.run(30.0)
        assertEquals(listOf(1, 0), rig.service.watches)
    }

    /**
     * A launch passes through the background, so message 1 may say the
     * phone looks away. The app comes to the front before message 2: the
     * service hears it once the session opens, or the box stays at 5 s.
     */
    @Test
    fun lookingChangedDuringTheHandshakeIsSaidOnceOpen() = runTest {
        val rig = CloudRig(this, looking = false)
        rig.carrier.start()
        rig.run(15.0)
        assertEquals(emptyList(), rig.service.nows)
        assertFalse(rig.carrier.status.isOpen)
        rig.carrier.setLooking(true)
        rig.run(50.0)
        assertEquals(listOf(CloudWire.HZ_AWAY), rig.service.nows)
        assertTrue(rig.carrier.status.isOpen)
        assertEquals(listOf(1), rig.service.watches)

        // And the other way: the phone looked when it dialled and looked
        // away before the session opened.
        val away = CloudRig(this, looking = true)
        away.carrier.start()
        away.run(15.0)
        away.carrier.setLooking(false)
        away.run(50.0)
        assertEquals(listOf(CloudWire.HZ_LOOKING), away.service.nows)
        assertEquals(listOf(0), away.service.watches)
    }

    /** A change while the session is down rides in the next message 1, and nothing more is said. */
    @Test
    fun lookingChangedWhileClosedGoesInMessage1() = runTest {
        val rig = CloudRig(this, looking = true)
        rig.carrier.start()
        rig.run(50.0)
        rig.service.close(1006)
        rig.carrier.setLooking(false)
        rig.run(600.0)
        assertTrue(rig.carrier.status.isOpen)
        assertEquals(listOf(CloudWire.HZ_LOOKING, CloudWire.HZ_AWAY), rig.service.nows)
        assertEquals(emptyList(), rig.service.watches)
    }

    /**
     * A refusal is asked again slowly, as after a service restart that has
     * not heard from the box yet, and at once on the next foreground.
     */
    @Test
    fun aRefusalIsAskedAgainSlowly() = runTest {
        val rig = CloudRig(this)
        rig.service.roster = emptyList()
        rig.carrier.start()
        rig.run(100.0)
        assertEquals(CloudCarrier.Status.Closed(CloudWire.CLOSE_DENIED, retrying = true), rig.carrier.status)
        rig.run(10_000.0)
        assertEquals(1, rig.service.dialled.size)
        rig.run(10_000.0)
        assertEquals(2, rig.service.dialled.size)
        rig.service.roster = listOf(rig.device.publicKey)
        rig.carrier.wake()
        rig.run(100.0)
        assertTrue(rig.carrier.status.isOpen)
    }

    /** Another session of this phone took over: this one stays closed. */
    @Test
    fun aReplacedSessionStaysClosed() = runTest {
        val rig = CloudRig(this)
        rig.carrier.start()
        rig.run(50.0)
        rig.service.close(CloudWire.CLOSE_REPLACED)
        rig.run(120_000.0)
        assertEquals(CloudCarrier.Status.Closed(CloudWire.CLOSE_REPLACED, retrying = false), rig.carrier.status)
        assertEquals(1, rig.service.dialled.size)
    }

    /** The roster changed what this phone may read: it asks again at once. */
    @Test
    fun aChangedRosterReconnectsAtOnce() = runTest {
        val rig = CloudRig(this)
        rig.carrier.start()
        rig.run(50.0)
        rig.service.close(CloudWire.CLOSE_CHANGED)
        rig.run(60.0)
        assertEquals(2, rig.service.dialled.size)
        assertTrue(rig.carrier.status.isOpen)
    }

    /** Anything else heals by itself, with full jitter. */
    @Test
    fun aLostSocketRedialsWithBackoff() = runTest {
        val rig = CloudRig(this)
        rig.carrier.start()
        rig.run(50.0)
        rig.service.close(1006)
        assertEquals(CloudCarrier.Status.Closed(1006, retrying = true), rig.carrier.status)
        rig.run(600.0)
        assertTrue(rig.carrier.status.isOpen)
        assertEquals(2, rig.service.dialled.size)
    }

    /**
     * The app carries two service keys so the service can rotate: a refusal
     * right after message 1 tries the other key once.
     */
    @Test
    fun aRotatedServiceKeyIsTriedNext() = runTest {
        val rig = CloudRig(this) { service ->
            CloudEndpoint(URI("wss://cloud.test/v1/app"), listOf(Primitives.generateKeyPair().publicKey, service.staticKey.publicKey))
        }
        rig.carrier.start()
        rig.run(100.0)
        assertTrue(rig.carrier.status.isOpen)
        assertEquals(2, rig.service.dialled.size)
    }

    @Test
    fun aMessageThatDoesNotDecryptEndsTheSession() = runTest {
        val rig = CloudRig(this)
        rig.carrier.start()
        rig.run(50.0)
        rig.service.current?.deliver(randomBytes(40))
        rig.run(20.0)
        assertFalse(rig.carrier.status.isOpen)
        assertTrue(rig.envelopes.isEmpty())
        rig.run(600.0)
        assertTrue(rig.carrier.status.isOpen)
    }

    @Test
    fun closedMeansClosed() = runTest {
        val rig = CloudRig(this)
        rig.carrier.start()
        rig.run(50.0)
        rig.carrier.close()
        rig.carrier.wake()
        rig.run(120_000.0)
        assertEquals(1, rig.service.dialled.size)
    }
}

/**
 * The carrier half of CloudEndpointTests in CloudCarrierTests.swift; the
 * endpoint's own tests are `:wire`'s CloudKeysTests.
 */
class CloudEndpointTests {
    /**
     * A service that answers with any other key refuses message 1, so the
     * phone never opens a session and holds no snapshot.
     */
    @Test
    fun aServiceWithAnotherKeyIsNotTheCloud() = runTest {
        val release = assertNotNull(CloudEndpoint.current).serviceKeys
        val rig = CloudRig(this) { svc -> CloudEndpoint(svc.endpoint.url, release) }
        rig.box.start = rig.at - 60_000
        rig.service.held = listOf(rig.box.fullLive(rig.at, age = 500))
        rig.carrier.start()
        rig.run(100.0)
        assertFalse(rig.carrier.status.isOpen)
        assertTrue(rig.snapshots.isEmpty())
        assertTrue(CloudCarrier.Status.Closed(CloudWire.CLOSE_DENIED, retrying = true) in rig.statuses)
    }
}

/**
 * The twin of CloudCarrierOverQUICTests in CloudQUICTests.swift: the
 * carrier's own rules for a datagram, which a QUIC socket would bring.
 * Android has no QUIC socket yet; the fake delivers datagrams as one would.
 */
class CloudCarrierOverQUICTests {
    /**
     * Over QUIC a datagram can come late, past the Noise window, or twice.
     * It is old news: the carrier drops it and the session goes on, where a
     * broken message still ends it.
     */
    @Test
    fun aDatagramPastTheWindowIsDroppedAndTheSessionGoesOn() = runTest {
        val rig = CloudRig(this)
        rig.carrier.start()
        rig.run(50.0)
        val socket = assertNotNull(rig.service.current)
        val transport = assertNotNull(socket.transport)
        val hb = rig.box.hb(rig.at, age = 900, liveSeq = 1uL)
        val frame = CloudWire.encodeFrame(hb.encode())
        val late = transport.encrypt(frame)
        repeat(1_100) { socket.deliver(transport.encrypt(frame)) }
        socket.deliverDatagram(late)
        rig.run(30.0)
        assertTrue(rig.carrier.status.isOpen, "a late datagram closed the session")
        assertEquals(1_100, rig.envelopes.size)

        socket.deliver(byteArrayOf(0, 1, 2, 3))
        rig.run(30.0)
        assertFalse(rig.carrier.status.isOpen, "a broken message must still end it")
    }

    /**
     * A burst of a hundred on the bulk stream overtakes a message on the
     * control stream by one packet: the window takes the late one. The same
     * message on a stream again is a broken session.
     */
    @Test
    fun aBurstOfAHundredCanOvertakeAControlMessage() = runTest {
        val rig = CloudRig(this)
        rig.carrier.start()
        rig.run(50.0)
        val socket = assertNotNull(rig.service.current)
        val transport = assertNotNull(socket.transport)
        val frame = CloudWire.encodeFrame(rig.box.hb(rig.at, age = 900, liveSeq = 1uL).encode())
        val control = transport.encrypt(frame)
        repeat(100) { socket.deliver(transport.encrypt(frame)) }
        socket.deliver(control)
        rig.run(30.0)
        assertTrue(rig.carrier.status.isOpen, "the overtaken message closed the session")
        assertEquals(101, rig.envelopes.size)

        socket.deliver(control)
        rig.run(30.0)
        assertFalse(rig.carrier.status.isOpen, "a replay on a stream must end the session")
    }

    /** The session says how it travels: here the fake's WebSocket. */
    @Test
    fun theCarrierSaysItsTransport() = runTest {
        val rig = CloudRig(this)
        assertNull(rig.carrier.transportName)
        rig.carrier.start()
        rig.run(50.0)
        assertEquals(Contract.TRANSPORT_WEB_SOCKET, rig.carrier.transportName)
    }
}
