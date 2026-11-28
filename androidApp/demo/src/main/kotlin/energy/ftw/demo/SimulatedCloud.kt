package energy.ftw.demo

import energy.ftw.kit.access.SoftwareSigner
import energy.ftw.kit.carrier.WebSocketConnection
import energy.ftw.kit.carrier.WebSocketEvents
import energy.ftw.kit.carrier.WebSocketFactory
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.carrier.CloudTiles
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.identity.CloudEndpoint
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.HistoryGeometry
import energy.ftw.wire.protocol.MISSING_SAMPLE
import energy.ftw.wire.protocol.Resolution
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.protocol.encodeCbor
import java.net.URI
import kotlin.math.floor

/**
 * FTW Cloud for pictures of a box that goes away (`boxAway` in
 * [DemoOptions]): the app session at the service, over loopback, through
 * the real handshake, frames and checks. It holds the demo house's tiles of
 * the 48 hours before the box went away, signed with the key the demo box
 * names as its own in hello, and answers `tiles.get` as the service does.
 * It holds no readings: the box has gone.
 *
 * The iPhone builds it only in a debug build. Here its [endpoint], which
 * names a service key no release pins, needs [DebugBuildOnly].
 */
public class SimulatedCloud internal constructor(
    internal val box: SimulatedBox,
    internal val scheduler: Scheduler,
) {
    /** When the box went away, by the phone's clock. */
    internal var awayAtMs: Double? = null
    private val serviceKey = Primitives.generateKeyPair()
    private val boxKey = SoftwareSigner()
    private var seq: ULong = 0uL

    init {
        current = this
    }

    /** The box's key, as it names it in hello. */
    internal val pk: ByteArray get() = boxKey.publicKey

    @DebugBuildOnly
    public val endpoint: CloudEndpoint
        get() = CloudEndpoint(URI("wss://cloud.demo/v1/app"), listOf(serviceKey.publicKey))

    public val factory: WebSocketFactory
        get() = WebSocketFactory { _, events -> SimulatedCloudSocket(this, events) }

    internal fun handshake(): HandshakeState =
        HandshakeState.responder(serviceKey, CloudWire.appPrologue(CloudWire.homeId(pk)))

    /**
     * The tiles of the 48 hours up to the last bucket that closed before
     * the box went away: the closed ones, and the one still filling whole,
     * each as the box signs it.
     */
    internal fun tiles(): List<CloudWire.Envelope> {
        val away = awayAtMs ?: scheduler.nowMs
        val step = 300_000.0
        val span = 43_200_000.0
        val end = floor((away - 30_000) / step) * step
        val out = mutableListOf<CloudWire.Envelope>()
        var start = HistoryGeometry.tileStart(Resolution.FIVE_MINUTES, end - CloudTiles.TILE_KEEP_MS.toDouble())
        while (start < end) {
            val columns = CloudTiles.TILE_SERIES.map { name ->
                (0 until 144).map { i ->
                    val at = start + i * step
                    val w = if (at + step <= end) box.house.bucket(at, nowMs = away)?.value(name) else null
                    w?.rounded()?.toInt() ?: MISSING_SAMPLE
                }
            }
            val data = HistoryGeometry.pack(columns)
            seq += 1uL
            val body = encodeCbor(
                Cbor.map(
                    "seq" to Cbor.Unsigned(seq), "boot" to Cbor.Bytes(ByteArray(16) { 0x0b }), "uptimeMs" to Cbor.ms(box.uptimeMs),
                    "wallMs" to Cbor.ms(end + 30_000),
                    "tileId" to Cbor.Text(HistoryGeometry.tileId(Resolution.FIVE_MINUTES, 1, start)), "etag" to Cbor.Text(HistoryGeometry.etag(data)),
                    "res" to Cbor.Text("5m"), "startMs" to Cbor.ms(start), "stepMs" to Cbor.ms(step),
                    "series" to Cbor.Array(CloudTiles.TILE_SERIES.map { Cbor.Text(it) }), "data" to Cbor.Bytes(data), "partial" to Cbor.Bool(start + span > end),
                ),
            )
            val home = CloudWire.homeId(pk)
            val sig = runCatching { boxKey.signNow(CloudWire.signedInput(home, CloudWire.MSG_TILES, body)) }.getOrNull()
            if (sig != null) out += CloudWire.Envelope(CloudWire.MSG_TILES, body, sig)
            start += span
        }
        return out
    }

    public companion object {
        /** The demo's one FTW Cloud, while a box that goes away has one. */
        public var current: SimulatedCloud? = null
            private set
    }
}

/** One phone's app session with the demo's FTW Cloud. */
internal class SimulatedCloudSocket(
    private val cloud: SimulatedCloud,
    private val events: WebSocketEvents,
) : WebSocketConnection {
    private var transport: NoiseTransport? = null
    private var closed = false
    private val latencyMs = 40.0

    init {
        cloud.scheduler.after(latencyMs) {
            if (!closed) events.onOpen()
        }
    }

    override fun send(data: ByteArray) {
        if (closed) return
        val transport = transport
        if (transport == null) {
            val hs = cloud.handshake()
            val snapshot = CloudWire.encodeUnsigned(
                CloudWire.MSG_SNAPSHOT,
                Cbor.map(
                    "envelopes" to Cbor.Array(emptyList()), "lastSeenMs" to Cbor.ms(cloud.awayAtMs ?: cloud.scheduler.nowMs),
                    "online" to Cbor.Bool(false), "more" to Cbor.int(0),
                ),
            )
            val opened = runCatching {
                hs.readMessage(data)
                val msg2 = hs.writeMessage(snapshot)
                msg2 to hs.split()
            }.getOrNull() ?: return
            this.transport = NoiseTransport(opened.second)
            deliver(opened.first)
            return
        }
        val env = runCatching { CloudWire.Envelope.decode(CloudWire.decodeFrame(transport.decrypt(data))) }.getOrNull() ?: return
        if (env.t != CloudTiles.MSG_TILES_GET) return
        val have = HashMap<String, String>()
        val entries = runCatching { decodeCbor(env.b) }.getOrNull()?.get("have")?.entries ?: emptyList()
        for (e in entries) {
            val k = e.key.string
            val v = e.value.string
            if (k != null && v != null) have[k] = v
        }
        var n = 0
        for (tile in cloud.tiles()) {
            val t = runCatching { CloudTiles.Tiles.from(tile.b) }.getOrNull()
            if (t != null && !t.partial && have[t.tileId] == t.etag) continue
            push(tile.encode())
            n += 1
        }
        push(CloudWire.encodeUnsigned(CloudTiles.MSG_TILES_END, Cbor.map("n" to Cbor.int(n))))
    }

    override fun close() {
        closed = true
    }

    private fun push(envelope: ByteArray) {
        val transport = transport ?: return
        val msg = runCatching { transport.encrypt(CloudWire.encodeFrame(envelope)) }.getOrNull() ?: return
        deliver(msg)
    }

    private fun deliver(bytes: ByteArray) {
        cloud.scheduler.after(latencyMs) {
            if (!closed) events.onBinary(bytes)
        }
    }
}
