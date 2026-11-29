package energy.ftw.kit.carrier

import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.wire.carrier.CloudWire
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random
import kotlin.random.nextUInt

/**
 * The phone's own session with its box, carried by FTW Cloud.
 *
 * Each frame rides the app session to FTW Cloud as `tun {sid, d}`, and FTW
 * Cloud hands it to the box under the device its own handshake proved. `d`
 * is the box session byte for byte, Noise to the box's key, so FTW Cloud
 * can drop or delay a frame and can neither read nor forge one. Lane 0
 * keeps its padding inside it. The box sends each reading as it lands
 * rather than on a one-second pulse, and a beat when nothing moves for
 * the subscribed period.
 *
 * One socket instead of two: the box session's message 1 waits for the app
 * session's message 1 and rides inside it, so the box session is up one
 * round trip after TLS.
 *
 * srcfl/ftw `docs/protocol-cloud.md`, "Tunnel", is the normative text.
 *
 * [cloud] is the home's FTW Cloud session. It stays the site model's:
 * closing this carrier ends the box session and leaves the app session up
 * for the readable copy.
 */
public class TunnelCarrier(
    private val cloud: CloudCarrier,
    private val scheduler: Scheduler,
) : Carrier {
    override val kind: CarrierKind = CarrierKind.TUNNEL
    override var status: CarrierStatus = CarrierStatus.Connecting
        private set

    /** This session's number on the wire. A new one for every handshake. */
    internal var sid: UInt = 0u
        private set

    /** The session's message 1, while the app session cannot carry it yet. */
    private var first: ByteArray? = null

    /** The box or the service ended the session; a new one starts after this backoff. */
    private var ended = false
    private var attempt = 0

    /** Frames from the box in this session: message 2, then transport. */
    private var framesThisSession = 0

    /**
     * When the box's first transport frame of this session arrived: the
     * box claims the device's slot on the phone's first transport frame,
     * so only its answer to that shows the session is this phone's.
     */
    private var carryingSinceMs: Double? = null
    private var retry: Cancellable? = null
    private var shutdown = false

    private var onFrame: (ByteArray) -> Unit = {}
    private var onStatus: (CarrierStatus) -> Unit = {}

    init {
        cloud.tunnel = this
        // A session waiting out a backoff dials now: someone wants the box.
        val s = cloud.status
        if (s is CloudCarrier.Status.Closed && s.retrying) cloud.wake()
        status = follow(cloud.status)
    }

    override fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit) {
        this.onFrame = onFrame
        this.onStatus = onStatus
    }

    override fun beginSession() {
        sid = Random.nextUInt(1u..UInt.MAX_VALUE)
        first = null
        framesThisSession = 0
        carryingSinceMs = null
    }

    override fun send(frame: ByteArray): Boolean {
        if (shutdown || !status.isOpen || frame.size > CloudWire.TUN_DATA_MAX) return false
        if (cloud.status.isOpen) return cloud.sendTun(CloudWire.Tun(sid, frame))
        // Before the app session's message 2 only message 1 can wait, and
        // only one: it rides message 1, or goes the moment message 2 is in.
        // Nothing else of a session exists before its handshake answers.
        if (first != null) return false
        first = frame.copyOf()
        return true
    }

    override fun wake() {
        if (shutdown) return
        retry?.cancel()
        retry = null
        attempt = 0
        ended = false
        cloud.redial()
        setStatus(follow(cloud.status))
    }

    /** Ends the session at the box and leaves the app session to the site model. */
    override fun close(reason: String) {
        if (shutdown) return
        shutdown = true
        retry?.cancel()
        if (first == null && sid != 0u && cloud.status.isOpen) cloud.sendTun(CloudWire.Tun(sid, ByteArray(0)))
        if (cloud.tunnel === this) cloud.tunnel = null
        first = null
        setStatus(CarrierStatus.Closed(reason, retryable = false))
        onFrame = {}
        onStatus = {}
    }

    // From the app session

    /** Message 1 of the app session goes now: the box session's message 1 rides inside it, if one waits. */
    internal fun takeFirst(): CloudWire.Tun? {
        val d = first ?: return null
        first = null
        return CloudWire.Tun(sid, d)
    }

    internal fun receive(tun: CloudWire.Tun) {
        // The late end or answer of an older session.
        if (shutdown || tun.sid != sid || sid == 0u) return
        if (tun.ended) {
            end()
            return
        }
        framesThisSession += 1
        if (framesThisSession == 2) carryingSinceMs = scheduler.nowMs
        onFrame(tun.d)
    }

    internal fun cloudStatus(s: CloudCarrier.Status) {
        if (shutdown) return
        when (s) {
            // Message 1 went before the box session's was ready.
            is CloudCarrier.Status.Open -> takeFirst()?.let { cloud.sendTun(it) }
            // Every box session ends with the app session that carried it.
            is CloudCarrier.Status.Closed -> first = null
            CloudCarrier.Status.Connecting -> Unit
        }
        if (s is CloudCarrier.Status.Closed && !s.retrying) {
            // Nothing to come back to.
            retry?.cancel()
            retry = null
            ended = false
        }
        if (ended) return
        setStatus(follow(s))
    }

    // Inside

    /**
     * An empty `d`: the box dropped the session, another session of this
     * device took its slot, the box does not hold it, or FTW Cloud had no
     * box to give it to. The phone cannot tell which. A new session starts
     * after a backoff that grows with each end and starts over only after
     * a session carried for [SETTLED_MS], so neither an absent box nor a
     * second session of this device is asked in a loop.
     */
    private fun end() {
        first = null
        ended = true
        val since = carryingSinceMs
        if (since != null && scheduler.nowMs - since >= SETTLED_MS) attempt = 0
        carryingSinceMs = null
        setStatus(CarrierStatus.Closed(ENDED_REASON, retryable = true))
        val ceiling = min(BACKOFF_CAP_MS, BACKOFF_BASE_MS * 2.0.pow(attempt))
        attempt = min(attempt + 1, 16)
        retry?.cancel()
        retry = scheduler.after(scheduler.random() * ceiling) {
            if (!shutdown) {
                retry = null
                ended = false
                setStatus(follow(cloud.status))
            }
        }
    }

    /**
     * Open while the app session dials or is up: message 1 can wait for
     * it. Closed while it waits out a backoff or has ended.
     */
    private fun follow(s: CloudCarrier.Status): CarrierStatus = when (s) {
        CloudCarrier.Status.Connecting, is CloudCarrier.Status.Open -> CarrierStatus.Open(scheduler.nowMs)
        is CloudCarrier.Status.Closed -> CarrierStatus.Closed(reason(s.code), s.retrying)
    }

    /** Says a change once: open stays open, and the same closing is not said twice. */
    private fun setStatus(next: CarrierStatus) {
        val same = when (val now = status) {
            CarrierStatus.Connecting -> next == CarrierStatus.Connecting
            is CarrierStatus.Open -> next is CarrierStatus.Open
            is CarrierStatus.Closed -> next == now
        }
        if (same) return
        status = next
        onStatus(next)
    }

    public companion object {
        public const val BACKOFF_BASE_MS: Double = 500.0
        public const val BACKOFF_CAP_MS: Double = 60_000.0

        /**
         * A session that carried this long before it ended starts the backoff
         * over. A shorter one does not, so two sessions of one device cannot
         * take the box's slot from each other in a loop.
         */
        public const val SETTLED_MS: Double = 30_000.0

        internal const val ENDED_REASON: String = "the box ended the session"

        internal fun reason(code: Int): String = when (code) {
            CloudWire.CLOSE_DENIED -> "FTW Cloud refused the session"
            CloudWire.CLOSE_REPLACED -> "another session took over"
            CloudWire.CLOSE_BUSY -> CarrierStatus.BUSY_REASON
            CloudCarrier.CLOSE_NORMAL -> "FTW Cloud session closed"
            else -> "FTW Cloud connection lost"
        }
    }
}
