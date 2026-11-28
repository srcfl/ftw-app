package energy.ftw.kit.carrier

import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.hex
import java.net.URI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/**
 * The twin of the Swift tests' RelayCarrier.swift: a WebSocket to
 * Sourceful's blind relay, wrapped so nothing above it ever learns the
 * network went away. The app no longer dials the relay; the tests keep it
 * as a plain inner carrier under [NoiseCarrier] and [energy.ftw.kit.protocol.Session].
 *
 * Frames are never queued across a reconnect: an old instruction arriving
 * as if new is what `notValidAfterMs` exists to prevent, so sending on a
 * carrier that is not open drops the frame.
 *
 * The socket outlives the peer. When the box drops off the relay the socket
 * stays up and the carrier reports closed, then open again the moment the
 * relay says the box is back.
 */
class RelayCarrier(
    private val url: URI = URI("wss://relay.test"),
    secret: ByteArray,
    private val scheduler: Scheduler,
    private val makeSocket: WebSocketFactory,
) : Carrier {
    override val kind: CarrierKind = CarrierKind.RELAY
    override var status: CarrierStatus = CarrierStatus.Connecting
        private set

    private val secret = secret.copyOf()
    private var socket: WebSocketConnection? = null
    private var socketGeneration = 0
    private var dialledAtMs = 0.0
    private var attempt = 0
    private var corrections = 0

    /** Epochs between the relay's clock and ours, learned from a correction. */
    private var epochOffset = 0L
    private var retry: Cancellable? = null
    private var shutdown = false
    var rttMs: Double? = null
        private set

    private var onFrame: (ByteArray) -> Unit = {}
    private var onStatus: (CarrierStatus) -> Unit = {}

    init {
        dial()
    }

    override fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit) {
        this.onFrame = onFrame
        this.onStatus = onStatus
    }

    override fun send(frame: ByteArray): Boolean {
        val socket = socket ?: return false
        if (!status.isOpen) return false
        socket.send(frame)
        return true
    }

    /** Drop an apparently live socket and dial now, after a foreground wake. */
    override fun wake() {
        if (shutdown) return
        // A dial started within the last second is kept: the app's own wake
        // and the network's can land together.
        if (status == CarrierStatus.Connecting && socket != null && scheduler.nowMs - dialledAtMs < 1_000) return
        retry?.cancel()
        retry = null
        attempt = 0
        rttMs = null
        drop()
        dial()
    }

    /** The network came back: skip whatever backoff is running. */
    fun networkAvailable() {
        if (shutdown || retry == null) return
        retry?.cancel()
        retry = null
        attempt = 0
        dial()
    }

    override fun close(reason: String) {
        if (shutdown) return
        shutdown = true
        retry?.cancel()
        retry = null
        drop()
        setStatus(CarrierStatus.Closed(reason, retryable = false))
        onFrame = {}
        onStatus = {}
    }

    private fun dial() {
        if (shutdown) return
        val epoch = Rendezvous.epoch(scheduler.nowMs.toLong()) + epochOffset
        val handle = try {
            Rendezvous.handle(secret, epoch)
        } catch (_: Primitives.CryptoException) {
            setStatus(CarrierStatus.Closed("rendezvous secret is missing", retryable = false))
            return
        }
        setStatus(CarrierStatus.Connecting)
        dialledAtMs = scheduler.nowMs
        socketGeneration += 1
        val generation = socketGeneration
        val target = URI("${url.toString().trimEnd('/')}/r/$epoch/$handle/app")
        socket = makeSocket.open(
            target,
            WebSocketEvents(
                onOpen = { if (generation == socketGeneration) rttMs = scheduler.nowMs - dialledAtMs },
                onText = { text -> if (generation == socketGeneration) onText(text) },
                onBinary = { bytes -> if (generation == socketGeneration) onBinary(bytes) },
                onClose = { code, reason -> if (generation == socketGeneration) onClose(code, reason) },
            ),
        )
    }

    private fun onText(text: String) {
        if (text == CTRL_READY) {
            corrections = 0
            setStatus(CarrierStatus.Open(scheduler.nowMs))
        } else if (text == CTRL_GONE) {
            // The box left. Keep the socket; the relay says when it is back.
            setStatus(CarrierStatus.Closed("box offline", retryable = true))
        }
    }

    private fun onBinary(bytes: ByteArray) {
        if (!status.isOpen) return
        // Only a delivered frame proves the path works, so this is where the
        // dial backoff resets.
        attempt = 0
        onFrame(bytes)
    }

    private fun onClose(code: Int, reason: String) {
        if (shutdown) return
        socket = null
        socketGeneration += 1
        rttMs = null

        val delayMs = when (code) {
            CLOSE_ROTATED -> {
                adoptEpoch(reason)
                scheduler.random() * ROTATE_JITTER_MS
            }
            CLOSE_EPOCH -> {
                adoptEpoch(reason)
                corrections += 1
                if (corrections > CORRECTION_LIMIT) backoff() else 0.0
            }
            else -> backoff()
        }
        setStatus(CarrierStatus.Closed(closeReason(code), retryable = true))
        schedule(delayMs)
    }

    /**
     * Take the relay's epoch as a clock correction, never as an order. A
     * relay that could name any epoch could make us publish handles of its
     * choosing, so only a strict number within one hour of ours is taken.
     */
    private fun adoptEpoch(announced: String) {
        val trimmed = announced.trim { it == ' ' || it == '\t' }
        val digits = trimmed.removePrefix("-")
        if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return
        val epoch = trimmed.toLongOrNull() ?: return
        val offset = epoch - Rendezvous.epoch(scheduler.nowMs.toLong())
        if (abs(offset) > MAX_EPOCH_CORRECTION) return
        epochOffset = offset
    }

    /** Full jitter: the whole delay is random, so peers never resynchronise. */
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
        socketGeneration += 1
        socket?.close()
        socket = null
    }

    private fun setStatus(next: CarrierStatus) {
        val same = when (val now = status) {
            CarrierStatus.Connecting -> next == CarrierStatus.Connecting
            is CarrierStatus.Open -> next is CarrierStatus.Open
            is CarrierStatus.Closed -> next is CarrierStatus.Closed && next.reason == now.reason
        }
        if (same) return
        status = next
        onStatus(next)
    }

    companion object {
        const val CLOSE_BAD_JOIN = 4400
        const val CLOSE_EPOCH = 4409
        const val CLOSE_ROTATED = 4410
        const val CLOSE_BUSY = 4429
        const val CTRL_READY = "ready"
        const val CTRL_GONE = "gone"

        const val BACKOFF_BASE_MS = 500.0
        const val BACKOFF_CAP_MS = 60_000.0

        /**
         * Rejoin spread after a rotation, so the old handle and the new one are
         * hard to line up by timing alone.
         */
        const val ROTATE_JITTER_MS = 3_000.0
        const val CORRECTION_LIMIT = 2

        /**
         * How far the relay may move our epoch. One hour covers a drifting
         * clock; it does not cover a relay steering us onto handles it chose.
         */
        const val MAX_EPOCH_CORRECTION = 1L

        fun closeReason(code: Int): String = when (code) {
            CLOSE_EPOCH, CLOSE_ROTATED -> "rendezvous rotated"
            CLOSE_BUSY -> "relay is busy"
            CLOSE_BAD_JOIN -> "relay rejected the join"
            else -> "connection lost"
        }
    }
}

/**
 * The retired relay's handles, which the box and the app used to find each
 * other there. Only this test carrier still joins a room, so they live
 * beside it and not in the app.
 *
 *     handle = HKDF-SHA256(secret, info = "ftw/rendezvous/v1/<epoch>")[0..16]
 */
object Rendezvous {
    /** An hour. */
    const val EPOCH_MS: Long = 3_600_000
    const val HANDLE_BYTES: Int = 16

    /** The epoch this device's clock guesses. The relay corrects a wrong one. */
    fun epoch(nowMs: Long): Long = Math.floorDiv(nowMs, EPOCH_MS)

    /** Throws [Primitives.CryptoException] for a secret under 16 bytes. */
    fun handle(secret: ByteArray, epoch: Long): String {
        if (secret.size < 16) throw Primitives.CryptoException("rendezvous secret is too short to be a secret")
        return Primitives.hkdf(secret, ByteArray(0), "ftw/rendezvous/v1/$epoch".encodeToByteArray(), HANDLE_BYTES).hex
    }
}
