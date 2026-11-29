package energy.ftw.kit.carrier

import energy.ftw.shared.CarrierKind
import energy.ftw.wire.protocol.Contract
import java.net.URI

/** Where a carrier is: dialling, open since a moment, or closed and why. */
public sealed interface CarrierStatus {
    public data object Connecting : CarrierStatus

    public data class Open(val sinceMs: Double) : CarrierStatus

    public data class Closed(val reason: String, val retryable: Boolean) : CarrierStatus

    public val isOpen: Boolean get() = this is Open

    /** A carrier refused this session because it was full. */
    public val isBusy: Boolean get() = this is Closed && reason == BUSY_REASON

    public companion object {
        /**
         * Why a carrier closed when the home already has as many sessions
         * as the service allows: FTW Cloud's 4429.
         */
        public const val BUSY_REASON: String = "home is full"
    }
}

/**
 * Moves opaque frames and nothing else. It cannot read a frame and has no
 * opinion about the protocol, so a LAN path can be added later as one more
 * implementation without a line changing above this.
 *
 * Every carrier is confined to the models' thread: its handlers run there,
 * and it must be called from there.
 */
public interface Carrier {
    public val kind: CarrierKind
    public val status: CarrierStatus

    /**
     * Whether the frame went out. A carrier that is not open drops it and
     * says so, so a command can fail at once instead of waiting out a
     * deadline for an answer that cannot come.
     */
    public fun send(frame: ByteArray): Boolean

    /**
     * Replaces the handlers. One owner at a time: the carrier stack is
     * built as a chain, each layer owning the one below it.
     */
    public fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit)

    /** Recheck the live path after the app or network wakes. Frames are never replayed. */
    public fun wake()

    public fun close(reason: String = "closed by client")

    /**
     * A new session with the box starts here: the next frame is its
     * handshake message 1. A carrier that names sessions on the wire draws
     * a new name; one that does not ignores it.
     */
    public fun beginSession() {}
}

// WebSockets

/**
 * The socket underneath a carrier, reduced to what the carriers use. `:app`
 * implements it over OkHttp; tests use fakes.
 */
public interface WebSocketConnection {
    public fun send(data: ByteArray)

    public fun close()

    /** How it travels, by the registry's `cloud_transports`. */
    public val transportName: String get() = Contract.TRANSPORT_WEB_SOCKET
}

/**
 * What a socket says to its carrier. Every event must arrive on the
 * models' thread: OkHttp calls back on its own threads, so `:app` posts
 * each event to the main dispatcher, in order, before calling these.
 */
public class WebSocketEvents(
    public val onOpen: () -> Unit,
    public val onText: (String) -> Unit,
    public val onBinary: (ByteArray) -> Unit,
    /** Close code and reason. A socket that failed to open closes with 1006. */
    public val onClose: (code: Int, reason: String) -> Unit,
    /**
     * A message that came as a QUIC datagram, which the network may drop,
     * repeat or bring late. A WebSocket has none; a QUIC socket would.
     */
    public val onDatagram: ((ByteArray) -> Unit)? = null,
)

/**
 * Opens one socket to [URI] and reports on it through [WebSocketEvents].
 *
 * Left out against iPhone: the QUIC socket and the race that starts QUIC
 * first and the WebSocket 250 ms later (CloudSocketRace.swift); Android
 * dials the WebSocket alone. A race would be one more factory that wraps
 * two others, and the carriers would not change.
 */
public fun interface WebSocketFactory {
    public fun open(url: URI, events: WebSocketEvents): WebSocketConnection
}
