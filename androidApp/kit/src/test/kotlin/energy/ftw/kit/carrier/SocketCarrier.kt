package energy.ftw.kit.carrier

import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.wire.carrier.CloudWire
import java.net.URI
import kotlin.math.min
import kotlin.math.pow

/**
 * A plain WebSocket to the box, wrapped so nothing above it ever learns the
 * network went away: the inner carrier the tests put under [NoiseCarrier]
 * and [energy.ftw.kit.protocol.Session]. It says it is the tunnel, the
 * one way the app reaches a box, so the session above it runs as it does
 * through FTW Cloud. The app never builds one.
 *
 * Frames are never queued across a reconnect: an old instruction arriving
 * as if new is what `notValidAfterMs` exists to prevent, so sending on a
 * carrier that is not open drops the frame.
 */
class SocketCarrier(
    private val url: URI = URI("wss://box.test"),
    private val scheduler: Scheduler,
    private val makeSocket: WebSocketFactory,
) : Carrier {
    override val kind: CarrierKind = CarrierKind.TUNNEL
    override var status: CarrierStatus = CarrierStatus.Connecting
        private set

    private var socket: WebSocketConnection? = null
    private var socketGeneration = 0
    private var dialledAtMs = 0.0
    private var attempt = 0
    private var retry: Cancellable? = null
    private var shutdown = false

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
        drop()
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
        setStatus(CarrierStatus.Connecting)
        dialledAtMs = scheduler.nowMs
        socketGeneration += 1
        val generation = socketGeneration
        socket = makeSocket.open(
            url,
            WebSocketEvents(
                onOpen = { if (generation == socketGeneration) setStatus(CarrierStatus.Open(scheduler.nowMs)) },
                onText = {},
                onBinary = { bytes -> if (generation == socketGeneration) onBinary(bytes) },
                onClose = { code, _ -> if (generation == socketGeneration) onClose(code) },
            ),
        )
    }

    private fun onBinary(bytes: ByteArray) {
        if (!status.isOpen) return
        // Only a delivered frame proves the path works, so this is where the
        // dial backoff resets.
        attempt = 0
        onFrame(bytes)
    }

    private fun onClose(code: Int) {
        if (shutdown) return
        socket = null
        socketGeneration += 1
        setStatus(CarrierStatus.Closed(closeReason(code), retryable = true))
        schedule(backoff())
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
        const val BACKOFF_BASE_MS = 500.0
        const val BACKOFF_CAP_MS = 60_000.0

        /** A full home closes as FTW Cloud closes one: 4429. */
        fun closeReason(code: Int): String = when (code) {
            CloudWire.CLOSE_BUSY -> CarrierStatus.BUSY_REASON
            else -> "connection lost"
        }
    }
}
