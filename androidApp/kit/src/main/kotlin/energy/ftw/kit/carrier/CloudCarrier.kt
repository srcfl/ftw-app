package energy.ftw.kit.carrier

import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.wire.carrier.CloudTiles
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.Noise
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.identity.CloudEndpoint
import energy.ftw.wire.protocol.Cbor
import kotlin.math.min
import kotlin.math.pow

/**
 * The phone's session with FTW Cloud: one WebSocket, Noise IK as initiator
 * to the service's key, the home id in the prologue.
 *
 * Message 1 says whether the phone is looking, message 2 brings the copy the
 * service holds in memory, and every change the box sends after that comes
 * down the same socket. What arrives is the box's own signed envelopes; this
 * file moves them and checks nothing about them. `CloudView` checks every
 * signature with the key the box gave this phone over Noise.
 *
 * The phone's own session with its box can ride the same socket as `tun`
 * ([TunnelCarrier]). The service forwards it and cannot read it: nothing
 * the service says can change the house.
 *
 * [pair] is a new phone's pairing proof for message 1, while the roster
 * does not list it yet.
 */
public class CloudCarrier(
    private val endpoint: CloudEndpoint,
    private val home: String,
    private val deviceKey: Primitives.KeyPair,
    private var looking: Boolean,
    pair: ByteArray? = null,
    private val scheduler: Scheduler,
    private val makeSocket: WebSocketFactory,
) {
    /** Where the session is. */
    public sealed interface Status {
        public data object Connecting : Status

        public data class Open(val sinceMs: Double) : Status

        /**
         * [retrying] is false once another session of this phone took
         * over: asking again would only take it back.
         */
        public data class Closed(val code: Int, val retrying: Boolean) : Status

        public val isOpen: Boolean get() = this is Open
    }

    public var status: Status = Status.Connecting
        private set

    /**
     * How the session travels, by the registry's `cloud_transports`: the
     * WebSocket on Android. Null while closed.
     */
    public val transportName: String? get() = if (status.isOpen) socket?.transportName else null

    private val pair: ByteArray? = pair?.copyOf()

    /**
     * The box session riding this one. The carrier stack above owns it,
     * and leaves when it closes.
     */
    internal var tunnel: TunnelCarrier? = null

    /**
     * The box session's message 1 that rode this dial's message 1, kept
     * until message 2 so a retry on the app's other service key carries it
     * again.
     */
    private var riding: CloudWire.Tun? = null

    /**
     * What the service last heard: message 1's `hz`, then each `watch`.
     * Null until message 1 of this dial goes.
     */
    private var told: Boolean? = null

    private var socket: WebSocketConnection? = null
    private var generation = 0
    private var handshake: HandshakeState? = null
    private var transport: NoiseTransport? = null

    /**
     * Which of the app's service keys this dial uses. A refusal right after
     * message 1 may be a rotated key; the next one gets one try.
     */
    private var keyIndex = 0
    private var attempt = 0
    private var refusals = 0
    private var retry: Cancellable? = null
    private var deadline: Cancellable? = null
    private var shutdown = false
    private var dialledAtMs = Double.NEGATIVE_INFINITY

    private var onSnapshot: (CloudWire.Snapshot, Double) -> Unit = { _, _ -> }
    private var onEnvelope: (CloudWire.Envelope, Double) -> Unit = { _, _ -> }
    private var onStatus: (Status) -> Unit = {}

    /** One owner: the site model. [start] dials once the handlers are set. */
    public fun setHandlers(
        onSnapshot: (CloudWire.Snapshot, arrivalMs: Double) -> Unit,
        onEnvelope: (CloudWire.Envelope, arrivalMs: Double) -> Unit,
        onStatus: (Status) -> Unit,
    ) {
        this.onSnapshot = onSnapshot
        this.onEnvelope = onEnvelope
        this.onStatus = onStatus
    }

    public fun start() {
        if (shutdown || socket != null || retry != null) return
        dial()
    }

    /**
     * Whether anyone can see the home. While someone can, the service keeps
     * the box at one update a second. A closed session takes the change
     * with it into message 1 of the next. A session still opening says it
     * once message 2 is in: a launch passes through the background, so
     * message 1 often says the phone looks away.
     */
    public fun setLooking(on: Boolean) {
        if (on == looking) return
        looking = on
        tellLooking()
    }

    /** Send `watch` when the service last heard otherwise and the session is open. */
    private fun tellLooking() {
        val told = told ?: return
        if (told == looking) return
        if (send(CloudWire.MSG_WATCH, Cbor.map("hz" to Cbor.int(if (looking) CloudWire.HZ_LOOKING else CloudWire.HZ_AWAY)))) {
            this.told = looking
        }
    }

    /**
     * An owner suspends a device at FTW Cloud, or lifts it. It only narrows
     * what the box's roster allows. False when the session is not open and
     * nothing went out.
     */
    public fun suspend(deviceId: String, on: Boolean): Boolean =
        send(if (on) CloudWire.MSG_SUSPEND else CloudWire.MSG_UNSUSPEND, Cbor.map("deviceId" to Cbor.Text(deviceId)))

    /**
     * Ask for the box's history tiles this phone lacks: [have] names the
     * closed tiles it holds, by id and etag. The box's tiles come back as
     * envelopes, then `tiles.end`. False when the session is not open and
     * nothing went out.
     */
    public fun tilesGet(have: Map<String, String>): Boolean = send(CloudTiles.MSG_TILES_GET, CloudTiles.tilesGet(have))

    /**
     * The app came to the front or the network changed: dial now if the
     * session is not open, after a refusal too.
     */
    public fun wake() {
        if (shutdown || status.isOpen) return
        retry?.cancel()
        retry = null
        attempt = 0
        refusals = 0
        keyIndex = 0
        drop()
        dial()
    }

    /**
     * The box session woke with the app or the network: a socket that
     * looks open may be dead, so dial afresh, as the relay does. A dial
     * started within the last second is kept.
     */
    internal fun redial() {
        if (shutdown) return
        if (status == Status.Connecting && socket != null && scheduler.nowMs - dialledAtMs < 1_000) return
        retry?.cancel()
        retry = null
        attempt = 0
        refusals = 0
        keyIndex = 0
        drop()
        dial()
    }

    /** One message of the box session, or false when this session is not open and nothing went out. */
    internal fun sendTun(tun: CloudWire.Tun): Boolean = send(CloudWire.MSG_TUN, tun.body)

    public fun close() {
        if (shutdown) return
        shutdown = true
        retry?.cancel()
        deadline?.cancel()
        drop()
        tunnel?.cloudStatus(Status.Closed(CLOSE_NORMAL, retrying = false))
        tunnel = null
        onSnapshot = { _, _ -> }
        onEnvelope = { _, _ -> }
        onStatus = {}
    }

    // The wire

    private fun dial() {
        if (shutdown) return
        setStatus(Status.Connecting)
        dialledAtMs = scheduler.nowMs
        generation += 1
        val mine = generation
        handshake = null
        transport = null
        told = null
        // Each event checks the generation, so a socket that has been
        // dropped can never deliver a late frame to its successor.
        socket = makeSocket.open(
            endpoint.url(home),
            WebSocketEvents(
                onOpen = { if (mine == generation) sendMessage1() },
                onText = {},
                onBinary = { bytes -> if (mine == generation) receive(bytes) },
                onClose = { code, _ -> if (mine == generation) closed(code) },
                onDatagram = { bytes -> if (mine == generation) receive(bytes, datagram = true) },
            ),
        )
    }

    private fun sendMessage1() {
        if (handshake != null || transport != null) return
        val socket = socket ?: return
        val keys = endpoint.serviceKeys
        val hs = keys.getOrNull(keyIndex)?.let { key ->
            runCatching { HandshakeState.initiator(deviceKey, key, CloudWire.appPrologue(home)) }.getOrNull()
        }
        if (hs == null) {
            shutdown = true
            drop()
            setStatus(Status.Closed(CloudWire.CLOSE_DENIED, retrying = false))
            return
        }
        // The box session's message 1 rides along when it waits, so that
        // session is up one round trip after TLS.
        val tun = riding ?: tunnel?.takeFirst()
        riding = tun
        val now = CloudWire.now(if (looking) CloudWire.HZ_LOOKING else CloudWire.HZ_AWAY, pair, tun)
        val message1 = runCatching { hs.writeMessage(now) }.getOrNull() ?: return
        handshake = hs
        socket.send(message1)
        told = looking
        deadline?.cancel()
        deadline = scheduler.after(HANDSHAKE_TIMEOUT_MS) {
            if (transport == null) fail(1006, retrying = true)
        }
    }

    private fun receive(bytes: ByteArray, datagram: Boolean = false) {
        val arrival = scheduler.nowMs
        val transport = transport
        if (transport != null) {
            val frame = try {
                transport.decrypt(bytes)
            } catch (e: Noise.NoiseException) {
                // A datagram may come late, past the window, or twice: it is
                // old news, and the session goes on. On a stream the same is
                // a broken session.
                if (e.code != "E_NOISE_REPLAY" || !datagram) fail(CloudWire.CLOSE_PROTOCOL, retrying = true)
                return
            }
            val env = runCatching { CloudWire.Envelope.decode(CloudWire.decodeFrame(frame)) }.getOrNull()
            if (env == null) {
                fail(CloudWire.CLOSE_PROTOCOL, retrying = true)
                return
            }
            // Only a delivered message proves the path works.
            attempt = 0
            if (env.t == CloudWire.MSG_TUN) {
                val tun = runCatching { CloudWire.Tun.from(env.b) }.getOrNull()
                if (tun == null) {
                    fail(CloudWire.CLOSE_PROTOCOL, retrying = true)
                    return
                }
                tunnel?.receive(tun)
                return
            }
            onEnvelope(env, arrival)
            return
        }
        val hs = handshake
        val opened = hs?.let {
            runCatching {
                val snapshot = CloudWire.parseSnapshot(it.readMessage(bytes))
                snapshot to it.split()
            }.getOrNull()
        }
        if (opened == null) {
            fail(CloudWire.CLOSE_PROTOCOL, retrying = true)
            return
        }
        val (snapshot, keys) = opened
        deadline?.cancel()
        handshake = null
        riding = null
        this.transport = NoiseTransport(keys)
        attempt = 0
        refusals = 0
        setStatus(Status.Open(arrival))
        tellLooking()
        onSnapshot(snapshot, arrival)
    }

    /** One message to the service, or false when the session is not open. */
    private fun send(t: String, body: Cbor): Boolean {
        val transport = transport ?: return false
        val socket = socket ?: return false
        if (!status.isOpen) return false
        val message = runCatching { transport.encrypt(CloudWire.encodeFrame(CloudWire.encodeUnsigned(t, body))) }.getOrNull() ?: return false
        socket.send(message)
        return true
    }

    private fun closed(code: Int) {
        val beforeMessage2 = transport == null
        val carried = riding
        riding = null
        socket = null
        generation += 1
        deadline?.cancel()
        when {
            code == CloudWire.CLOSE_DENIED && beforeMessage2 && keyIndex + 1 < endpoint.serviceKeys.size -> {
                // Perhaps the service already runs on the app's other key. The
                // box session still waits for an answer to its message 1.
                keyIndex += 1
                riding = carried
                dial()
            }
            code == CloudWire.CLOSE_REPLACED -> setStatus(Status.Closed(code, retrying = false))
            code == CloudWire.CLOSE_DENIED -> {
                keyIndex = 0
                setStatus(Status.Closed(code, retrying = true))
                val ceiling = min(REFUSED_CAP_MS, REFUSED_BASE_MS * 2.0.pow(refusals))
                refusals = min(refusals + 1, 16)
                schedule(ceiling / 2 + scheduler.random() * ceiling / 2)
            }
            code == CloudWire.CLOSE_CHANGED -> {
                // The roster changed what this phone may read: ask again now,
                // once, to learn what that is.
                keyIndex = 0
                setStatus(Status.Closed(code, retrying = true))
                if (attempt == 0) {
                    attempt = 1
                    schedule(0.0)
                } else {
                    schedule(backoff())
                }
            }
            else -> {
                keyIndex = 0
                setStatus(Status.Closed(code, retrying = true))
                schedule(backoff())
            }
        }
    }

    private fun fail(code: Int, retrying: Boolean) {
        drop()
        setStatus(Status.Closed(code, retrying))
        if (retrying) schedule(backoff())
    }

    /** Full jitter, as the relay carrier and the box's uplink do. */
    private fun backoff(): Double {
        val ceiling = min(BACKOFF_CAP_MS, BACKOFF_BASE_MS * 2.0.pow(attempt))
        attempt = min(attempt + 1, 16)
        return scheduler.random() * ceiling
    }

    private fun schedule(delayMs: Double) {
        retry?.cancel()
        retry = scheduler.after(delayMs) {
            retry = null
            dial()
        }
    }

    private fun drop() {
        generation += 1
        socket?.close()
        socket = null
        handshake = null
        riding = null
        transport = null
    }

    private fun setStatus(next: Status) {
        if (next == status) return
        status = next
        tunnel?.cloudStatus(next)
        onStatus(next)
    }

    public companion object {
        public const val BACKOFF_BASE_MS: Double = 500.0
        public const val BACKOFF_CAP_MS: Double = 60_000.0

        /**
         * A refusal changes only when the box's roster or grant does, or when
         * a service that just restarted has heard from the box again. Asked
         * again slowly, and at once on `wake`.
         */
        public const val REFUSED_BASE_MS: Double = 15_000.0
        public const val REFUSED_CAP_MS: Double = 300_000.0

        /** Message 2 is one round trip after message 1; a service this slow is not one to wait on. */
        public const val HANDSHAKE_TIMEOUT_MS: Double = 10_000.0

        /** A normal close, said to the tunnel when this session ends for good. */
        public const val CLOSE_NORMAL: Int = 1000
    }
}
