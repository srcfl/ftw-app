package energy.ftw.kit.carrier

import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.protocol.Session
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.Noise
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import java.net.URI
import kotlin.math.min

// The twin of Loopback.swift: the box's end of Noise, a relay room with
// one box in it, and the whole stack as the app builds it.

/**
 * The box's end of Noise, around a [SimulatedBox]: what the Go box does in
 * front of its protocol handler.
 */
class NoiseBoxEndpoint(val box: SimulatedBox) {
    val staticKey: Primitives.KeyPair = Primitives.generateKeyPair()
    private var transport: NoiseTransport? = null
    var toApp: ((ByteArray) -> Unit)? = null
    val handshakePayloads = mutableListOf<ByteArray>()

    /** Answer handshakes with silence, as a box does for a phone it refuses. */
    var refuse = false

    init {
        box.send = { frame ->
            val wire = transport?.let { runCatching { it.encrypt(frame) }.getOrNull() }
            if (wire != null) toApp?.invoke(wire)
        }
    }

    val prologue: ByteArray get() = NoiseCarrier.prologue(staticKey.publicKey)

    fun receive(bytes: ByteArray) {
        val frame = transport?.let { runCatching { it.decrypt(bytes) }.getOrNull() }
        if (frame != null) {
            box.receive(frame)
            return
        }
        // Anything else of the right length is a new handshake.
        if (bytes.size < Noise.MESSAGE1_OVERHEAD || refuse) return
        val hs = HandshakeState.responder(staticKey, prologue)
        val payload = runCatching { hs.readMessage(bytes) }.getOrNull() ?: return
        val reply = runCatching { hs.writeMessage() }.getOrNull() ?: return
        handshakePayloads += payload
        transport = NoiseTransport(hs.split())
        toApp?.invoke(reply)
    }

    fun dropSession() {
        transport = null
    }
}

/** A relay room with one box in it, reached through fake sockets. */
class FakeRelay(val scheduler: ManualScheduler, val endpoint: NoiseBoxEndpoint) {
    var latencyMs = 10.0
    var boxOnline = true
    val dialled = mutableListOf<URI>()
    val sockets = mutableListOf<FakeSocket>()

    init {
        endpoint.toApp = { bytes ->
            val socket = current
            if (socket != null) scheduler.after(latencyMs) { socket.deliver(bytes) }
        }
    }

    val factory: WebSocketFactory = WebSocketFactory { url, events ->
        dialled += url
        val socket = FakeSocket(this, events)
        sockets += socket
        scheduler.after(latencyMs) {
            if (!socket.closed) {
                events.onOpen()
                if (boxOnline) events.onText("ready")
            }
        }
        socket
    }

    val current: FakeSocket? get() = sockets.lastOrNull { !it.closed }

    /** The relay closes the socket with a code, as it does on a rotation. */
    fun closeCurrent(code: Int, reason: String) {
        val socket = current ?: return
        socket.closed = true
        socket.events.onClose(code, reason)
    }

    fun boxLeaves() {
        boxOnline = false
        current?.events?.onText("gone")
    }

    fun boxReturns() {
        boxOnline = true
        endpoint.dropSession()
        current?.events?.onText("ready")
    }
}

/** One socket into the [FakeRelay]'s room. */
class FakeSocket(private val relay: FakeRelay, val events: WebSocketEvents) : WebSocketConnection {
    var closed = false
    val sent = mutableListOf<ByteArray>()

    override fun send(data: ByteArray) {
        if (closed) return
        sent += data
        relay.scheduler.after(relay.latencyMs) { if (!closed) relay.endpoint.receive(data) }
    }

    fun deliver(bytes: ByteArray) {
        if (!closed) events.onBinary(bytes)
    }

    override fun close() {
        closed = true
    }
}

/** The whole stack, as the app builds it, against the simulated box. */
class Rig(private val test: TestScope, requireStepUp: Boolean = false, connect: Boolean = true) {
    val scheduler = ManualScheduler()
    val box = SimulatedBox(scheduler, requireStepUp = requireStepUp)
    val endpoint = NoiseBoxEndpoint(box)
    val relay = FakeRelay(scheduler, endpoint)
    val pairingCode: ByteArray = randomBytes(16)
    val relayCarrier = RelayCarrier(URI("wss://relay.test"), ByteArray(32) { 9 }, scheduler, relay.factory)
    val noise = NoiseCarrier(
        inner = relayCarrier,
        staticKey = Primitives.generateKeyPair(),
        remoteStatic = endpoint.staticKey.publicKey,
        prologue = endpoint.prologue,
        handshakePayload = pairingCode,
        scheduler = scheduler,
    )
    val session = Session(build = "test", ua = "test", scheduler = scheduler)

    init {
        if (connect) session.connect(noise)
    }

    /** Let started coroutines reach their suspension points. */
    fun settle() {
        test.runCurrent()
    }

    /**
     * Advance in small steps, letting coroutines run between them, so a
     * request sent by a task is on the wire before its answer is due.
     */
    fun run(ms: Double, step: Double = 10.0) {
        var left = ms
        while (left > 0) {
            settle()
            scheduler.advance(min(step, left))
            left -= step
        }
        settle()
    }
}
