package energy.ftw.kit.carrier

import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.Noise
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.concat
import kotlin.math.min
import kotlin.math.pow

/**
 * The carrier that makes every other carrier private.
 *
 * Wraps an inner carrier and runs the Noise IK handshake across it before a
 * single application frame moves. Above, an ordinary carrier; below, opaque
 * bytes. That is why FTW Cloud can carry the box's session without
 * reading it, and without the session knowing what carries it.
 *
 * Nothing here is on the first-frame path: the handshake is two round
 * trips and runs behind cached readings already on screen.
 *
 * [handshakePayload] is the single-use pairing code, sent encrypted in
 * message 1. The box spends it once and remembers the key it came with.
 */
public class NoiseCarrier(
    private val inner: Carrier,
    private val staticKey: Primitives.KeyPair,
    remoteStatic: ByteArray,
    prologue: ByteArray,
    handshakePayload: ByteArray = ByteArray(0),
    private val scheduler: Scheduler,
) : Carrier {
    private val remoteStatic = remoteStatic.copyOf()
    private val prologue = prologue.copyOf()
    private val payload = handshakePayload.copyOf()

    private var handshake: HandshakeState? = null
    private var transport: NoiseTransport? = null
    override var status: CarrierStatus = CarrierStatus.Connecting
        private set
    private var closed = false
    private var awaitingReply = false
    private var deadline: Cancellable? = null
    private var retry: Cancellable? = null
    private var attempt = 0
    private var foregroundAttempt = false

    private var onFrame: (ByteArray) -> Unit = {}
    private var onStatus: (CarrierStatus) -> Unit = {}

    init {
        inner.setHandlers(onFrame = ::onInnerFrame, onStatus = ::onInnerStatus)
        if (inner.status.isOpen) beginHandshake()
    }

    override val kind: CarrierKind get() = inner.kind

    override fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit) {
        this.onFrame = onFrame
        this.onStatus = onStatus
    }

    override fun send(frame: ByteArray): Boolean {
        // Before the handshake there is no key, and sending in the clear to
        // keep a caller happy would be worse than dropping.
        val transport = transport ?: return false
        if (!status.isOpen) return false
        val sealed = try {
            transport.encrypt(frame)
        } catch (_: Noise.NoiseException) {
            // Nonce exhaustion or a destroyed cipher: continuing would risk
            // reusing a (key, nonce) pair.
            fail("encryption failed", retryable = true)
            return false
        }
        return inner.send(sealed)
    }

    /** Abandon a session the OS may have frozen, and start a fresh one. */
    override fun wake() {
        if (closed) return
        attempt = 0
        foregroundAttempt = true
        resetSession()
        retry?.cancel()
        retry = null
        setStatus(CarrierStatus.Closed("reconnecting after wake", retryable = true))
        inner.wake()
        if (inner.status.isOpen) beginHandshake()
    }

    override fun close(reason: String) {
        if (closed) return
        closed = true
        deadline?.cancel()
        retry?.cancel()
        resetSession()
        inner.close(reason)
        setStatus(CarrierStatus.Closed(reason, retryable = false))
        onFrame = {}
        onStatus = {}
    }

    private fun onInnerStatus(s: CarrierStatus) {
        if (closed) return
        if (s.isOpen) {
            attempt = 0
            retry?.cancel()
            retry = null
            beginHandshake()
            return
        }
        // A Noise session cannot survive a gap: its keys belong to one
        // handshake and its counters to one stream. So a drop restarts.
        resetSession()
        retry?.cancel()
        retry = null
        setStatus(s)
    }

    private fun beginHandshake() {
        if (closed || awaitingReply || transport != null) return
        // A fresh handshake per connection. Reusing one would mint a second
        // cipher pair from the same chaining key.
        val hs = try {
            HandshakeState.initiator(staticKey, remoteStatic, prologue)
        } catch (_: Noise.NoiseException) {
            fail("the box key is not usable", retryable = false)
            return
        }
        handshake = hs
        awaitingReply = true
        setStatus(CarrierStatus.Connecting)

        // A refused handshake is answered with silence, so silence needs its
        // own ending or a revoked phone waits forever on an open socket.
        deadline?.cancel()
        val window = if (foregroundAttempt) FOREGROUND_HANDSHAKE_DEADLINE_MS else HANDSHAKE_DEADLINE_MS
        foregroundAttempt = false
        deadline = scheduler.after(window) {
            if (!closed && awaitingReply) fail("the box did not answer", retryable = true)
        }

        val message1 = try {
            hs.writeMessage(payload)
        } catch (_: Noise.NoiseException) {
            fail("handshake failed", retryable = true)
            return
        }
        inner.beginSession()
        inner.send(message1)
    }

    private fun onInnerFrame(bytes: ByteArray) {
        if (closed) return
        if (awaitingReply) {
            // Only something the right shape is offered to the handshake. A
            // second phone in the house starts its handshake into a running
            // telemetry stream, and those frames are not message 2.
            if (bytes.size == MESSAGE2_BYTES) completeHandshake(bytes)
            return
        }
        val transport = transport ?: return
        val frame = try {
            transport.decrypt(bytes)
        } catch (_: Noise.NoiseException) {
            // A frame that does not open (E_NOISE_AUTH, E_NOISE_REPLAY,
            // E_NOISE_MESSAGE, E_NOISE_NONCE_EXHAUSTED) is dropped, not an
            // error: one stray frame on the way is no reason to end the
            // session.
            return
        }
        onFrame(frame)
    }

    private fun completeHandshake(bytes: ByteArray) {
        val hs = handshake ?: return
        try {
            hs.readMessage(bytes)
            val keys = hs.split()
            deadline?.cancel()
            deadline = null
            transport = NoiseTransport(keys)
        } catch (_: Noise.NoiseException) {
            // On a shared room another phone's frame can match the length by
            // coincidence. A frame that does not open is somebody else's; the
            // deadline ends a handshake that is truly going nowhere.
            return
        }
        awaitingReply = false
        handshake = null
        attempt = 0
        setStatus(CarrierStatus.Open(scheduler.nowMs))
    }

    private fun setStatus(s: CarrierStatus) {
        status = s
        onStatus(s)
    }

    /**
     * A retryable failure on a socket that still stands is retried from
     * here, because nowhere else will: the inner carrier only re-emits open
     * after a real reconnect.
     */
    private fun fail(reason: String, retryable: Boolean) {
        if (closed) return
        resetSession()
        setStatus(CarrierStatus.Closed(reason, retryable))
        if (!retryable || !inner.status.isOpen) return
        retry?.cancel()
        val ceiling = min(HANDSHAKE_BACKOFF_CAP_MS, HANDSHAKE_BACKOFF_BASE_MS * 2.0.pow(attempt))
        attempt = min(attempt + 1, 16)
        retry = scheduler.after(scheduler.random() * ceiling) {
            retry = null
            beginHandshake()
        }
    }

    private fun resetSession() {
        deadline?.cancel()
        deadline = null
        transport?.close()
        transport = null
        handshake = null
        awaitingReply = false
    }

    public companion object {
        /**
         * The box answers a refused handshake with silence, on purpose, so
         * this is the only thing that tells "not yet" from "never".
         */
        public const val HANDSHAKE_DEADLINE_MS: Double = 12_000.0

        /** A foreground person should never wait out the ordinary window. */
        public const val FOREGROUND_HANDSHAKE_DEADLINE_MS: Double = 3_000.0
        public const val HANDSHAKE_BACKOFF_BASE_MS: Double = 3_000.0
        public const val HANDSHAKE_BACKOFF_CAP_MS: Double = 60_000.0

        /** Message 2 of IK: an ephemeral key and one tag over an empty payload. */
        public const val MESSAGE2_BYTES: Int = Noise.DH_BYTES + Noise.TAG_BYTES

        private val PROLOGUE_TAG = "ftw.session.v1:".encodeToByteArray()

        /**
         * Binds a session to its box, so a captured handshake cannot be
         * replayed into another one.
         */
        public fun prologue(boxStaticKey: ByteArray): ByteArray = concat(PROLOGUE_TAG, boxStaticKey)
    }
}
