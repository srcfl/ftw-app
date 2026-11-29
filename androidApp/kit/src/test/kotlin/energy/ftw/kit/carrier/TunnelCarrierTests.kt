@file:OptIn(DebugBuildOnly::class)

package energy.ftw.kit.carrier

import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.FakePasskeys
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.Enrollment
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.state.StatusLine
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.shared.Freshness
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.Words.Language
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.identity.CloudEndpoint
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.net.URI
import kotlin.io.path.createTempDirectory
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
 * each frame, or hands it to [simulated] and sends back what that box
 * says on the newest session.
 */
class FakeTunnelBox(val simulated: SimulatedBox? = null) {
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

    private var newest: UInt? = null

    init {
        simulated?.send = { frame ->
            val sid = newest
            val s = sid?.let { sessions[it] }
            val wire = s?.let { runCatching { it.transport.encrypt(frame) }.getOrNull() }
            if (sid != null && s != null && wire != null) s.reply(CloudWire.Tun(sid, wire))
        }
    }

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
            val simulated = simulated
            if (simulated != null) {
                simulated.receive(frame)
            } else {
                runCatching { s.transport.encrypt(frame) }.getOrNull()?.let { reply(CloudWire.Tun(tun.sid, it)) }
            }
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
        newest = tun.sid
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

    /** A wake after sleep dials the app session afresh: a socket that looks open may be dead. */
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
     * FTW Cloud closes with 4429 when the home has as many sessions as it
     * serves. The box session says busy, not lost, and the app session
     * dials again after its usual backoff.
     */
    @Test
    fun aFullHomeClosesTheBoxSessionAsBusy() = runTest {
        val rig = TunnelRig(this)
        rig.cloud.start()
        val noise = rig.session()
        rig.run(40.0)
        assertTrue(noise.status.isOpen)
        rig.service.close(CloudWire.CLOSE_BUSY)
        rig.run(5.0)
        assertEquals(CarrierStatus.Closed(CarrierStatus.BUSY_REASON, retryable = true), noise.status)
        assertTrue(noise.status.isBusy)
        assertTrue(rig.statuses.last().isBusy)
        rig.run(CloudCarrier.BACKOFF_BASE_MS + 100)
        assertEquals(2, rig.service.dialled.size)
        assertTrue(noise.status.isOpen)
        assertFalse(noise.status.isBusy)
    }

    /**
     * A new phone is in no roster. It proves the code it scanned by its
     * hash, the service admits it once, and the box pairs it inside the
     * session: the code itself never leaves the Noise session to the box.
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

/**
 * The shell through FTW Cloud's one door: pairing, the stream, a return
 * from the background, and what happens when the door will not open. No
 * other address answers, and a dial to one would show.
 */
class OneDoorShellTests {
    class World(private val test: TestScope) {
        val scheduler = ManualScheduler()
        val store = MemoryStore()
        val files = SealedFiles(createTempDirectory("ftw-test-").toFile(), store)
        val passkeys = FakePasskeys()
        val simulated = SimulatedBox(scheduler)
        val service = FakeCloudService(scheduler)

        /** The box behind FTW Cloud, when the tunnel world has one. */
        val tunnelBox: FakeTunnelBox? = FakeTunnelBox(simulated)
        val boxKey: ByteArray
        /** Sockets dialled anywhere but FTW Cloud. */
        val otherDials = mutableListOf<URI>()
        val code: ByteArray = randomBytes(16)

        init {
            val box = checkNotNull(tunnelBox)
            box.code = code
            boxKey = box.staticKey.publicKey
            service.tunBox = box
            service.pending += CloudWire.pairingHash(HOME, code)
        }

        val cloudEndpoint: CloudEndpoint get() = CloudEndpoint(URI("wss://cloud.test/v1/app"), listOf(service.staticKey.publicKey))

        val sockets: WebSocketFactory = WebSocketFactory { url, events ->
            if (url.host == "cloud.test") return@WebSocketFactory service.factory.open(url, events)
            otherDials += url
            // Nothing answers anywhere else.
            scheduler.after(10.0) { events.onClose(1006, "") }
            DeadSocket()
        }

        fun app(): AppModel = AppModel(
            store, files, passkeys, test.backgroundScope, scheduler, build = "test", ua = "test",
            cloudEndpoint = cloudEndpoint, makeSocket = sockets,
        )

        fun qr(home: String?): String = Enrollment(boxKey, code, "", randomBytes(32), home).url()

        fun run(ms: Double, step: Double = 20.0) {
            var left = ms
            while (left > 0) {
                test.runCurrent()
                scheduler.advance(min(step, left))
                left -= step
            }
            test.runCurrent()
        }

        companion object {
            const val HOME: String = "fjzyr67buzpyncqmjliwgezvde"
        }
    }

    class DeadSocket : WebSocketConnection {
        override fun send(data: ByteArray) {}

        override fun close() {}
    }

    /**
     * A v3 code names the home, so the first session already goes through
     * FTW Cloud: the service admits the new phone by its proof, the box
     * pairs it inside the session, and the band says the tunnel carries.
     */
    @Test
    fun aV3CodePairsAndStreamsThroughFTWCloud() = runTest {
        AppWords.withLanguage(Language.EN) {
            val world = World(this)
            world.simulated.moreCaps = listOf(Contract.CAP_CLOUD_TUN)
            val app = world.app()
            val pair = task { PairModel(app, MemoryDefaults()).pair(world.qr(home = World.HOME)) }
            world.run(500.0)
            pair.value
            val site = assertNotNull(app.site)
            assertEquals(SessionPhase.STREAMING, site.session.phase)
            assertEquals(CarrierKind.TUNNEL, site.carrier)
            assertEquals("Live, encrypted via FTW Cloud", site.freshness(noCarrier = false).message)
            assertTrue(world.otherDials.isEmpty())
            assertTrue(world.service.pending.isEmpty())
            assertEquals(1, world.tunnelBox?.paired?.size)
            assertEquals(World.HOME, app.sites.get(assertNotNull(site.siteId))?.cloudHome)

            // Back from the background: the box said it takes the tunnel, so
            // the tunnel again, without the proof. The box's next roster lists
            // the phone.
            world.service.roster = assertNotNull(world.tunnelBox?.paired)
            app.suspend()
            world.run(100.0)
            app.setVisible(true)
            world.run(500.0)
            assertEquals(SessionPhase.STREAMING, site.session.phase)
            assertEquals(CarrierKind.TUNNEL, site.carrier)
            assertTrue(world.otherDials.isEmpty())
            // The proof rides along while the phone holds a code; the service
            // admits a phone the roster lists by its key.
            assertEquals(2, world.service.nowBodies.size)
            assertTrue(world.service.pending.isEmpty())
        }
    }

    @Test
    fun aV2CodeNeedsANewQRBeforeAPasskeyPrompt() = runTest {
        val world = World(this)
        val app = world.app()
        PairModel(app, MemoryDefaults()).pair(world.qr(home = null))
        assertNull(app.home)
        assertEquals(0, world.passkeys.registrations)
        assertTrue(world.service.dialled.isEmpty())
        assertTrue(world.otherDials.isEmpty())
    }

    @Test
    fun aRefusingCloudDialsNothingElse() = runTest {
        val world = World(this)
        world.simulated.moreCaps = listOf(Contract.CAP_CLOUD_TUN)
        val app = world.app()
        val pair = task { PairModel(app, MemoryDefaults()).pair(world.qr(home = World.HOME)) }
        world.run(500.0)
        pair.value
        val site = assertNotNull(app.site)
        assertEquals(SessionPhase.STREAMING, site.session.phase)
        world.service.refuseKey = world.service.staticKey.publicKey
        app.suspend()
        app.setVisible(true)
        world.run(15_000.0, step = 100.0)
        assertNotEquals(SessionPhase.STREAMING, site.session.phase)
        assertFalse(site.isLive)
        assertNotNull(site.session.fields[Contract.FID.GRID_W])
        assertTrue(world.otherDials.isEmpty())
        assertTrue(world.service.dialled.size >= 2)
    }

    /**
     * The same 4429 through the whole app: the session is busy, and the
     * band and the status line say FTW is busy, as they always have, not
     * that the box cannot be reached. It stays busy while the redial opens,
     * since the service can turn the phone away again until the box
     * answers; the box's answer to hello clears it.
     */
    @Test
    fun aFullHomeSaysFTWIsBusy() = runTest {
        AppWords.withLanguage(Language.EN) {
            val world = World(this)
            world.simulated.moreCaps = listOf(Contract.CAP_CLOUD_TUN)
            val app = world.app()
            val pair = task { PairModel(app, MemoryDefaults()).pair(world.qr(home = World.HOME)) }
            world.run(500.0)
            pair.value
            val site = assertNotNull(app.site)
            val mode = assertNotNull(app.home).nodes.mode
            assertEquals(SessionPhase.STREAMING, site.session.phase)
            // The box's next roster lists the phone, so the service admits it again.
            world.service.roster = assertNotNull(world.tunnelBox?.paired)

            world.service.close(CloudWire.CLOSE_BUSY)
            world.run(20.0)
            assertTrue(site.session.busy)
            assertTrue(site.busy)
            val band = site.freshness(noCarrier = false)
            assertEquals(Freshness.Tone.BUSY, band.tone)
            assertEquals("FTW is busy", band.message)
            fun line() = StatusLine.make(StatusLine.facts(site, mode, demo = false, online = true, noCarrier = false, receipt = null))
            assertTrue(line().text.endsWith("FTW BUSY"), line().text)

            // A slow service, so the box session's redial is open well before
            // the box answers hello.
            world.service.latencyMs = 200.0
            var waited = 0
            while (site.session.phase != SessionPhase.HANDSHAKING && waited < 5_000) {
                world.run(5.0, step = 5.0)
                waited += 5
            }
            assertEquals(SessionPhase.HANDSHAKING, site.session.phase)
            assertEquals(CarrierKind.TUNNEL, site.session.carrier)
            assertTrue(site.busy)
            assertEquals("FTW is busy", site.freshness(noCarrier = false).message)
            assertTrue(line().text.endsWith("FTW BUSY"), line().text)

            // Hello's answer clears it.
            world.run(3_000.0, step = 50.0)
            assertEquals(SessionPhase.STREAMING, site.session.phase)
            assertTrue(site.session.heardFromBox)
            assertFalse(site.busy)
            assertTrue(world.otherDials.isEmpty())
        }
    }

    @Test
    fun aSavedHomeWithoutCloudIDAsksToPairAgainBeforeDialling() = runTest {
        val world = World(this)
        val app = world.app()
        val pair = task { PairModel(app, MemoryDefaults()).pair(world.qr(home = World.HOME)) }
        world.run(500.0)
        pair.value
        val siteID = assertNotNull(app.site?.siteId)
        app.suspend()
        app.sites.update(siteID) { it.copy(cloudHome = null) }
        val dials = world.service.dialled.size
        app.setVisible(true)
        world.run(500.0)
        assertNotNull(app.connectHelp)
        assertEquals(dials, world.service.dialled.size)
        assertTrue(world.otherDials.isEmpty())
        assertTrue(world.passkeys.assertions.isEmpty())
        val replacement = world.qr(home = World.HOME)
        app.offer(replacement)
        assertEquals(replacement, app.offeredLink)
    }
}
