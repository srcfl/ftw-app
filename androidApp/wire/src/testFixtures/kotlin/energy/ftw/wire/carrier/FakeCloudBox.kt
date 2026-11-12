package energy.ftw.wire.carrier

import energy.ftw.shared.crypto.P256
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.encodeCbor
import energy.ftw.wire.support.bytesFromHex

// In test fixtures, so :kit's carrier tests sign with the same box.

/**
 * A box that signs what it sends. [start] is the phone time at which its
 * uptime was zero; [clockLead] moves its wall clock against the phone's.
 */
class FakeCloudBox(boot: Int) {
    val key: P256.SigningKey
    val home: String
    val pk: ByteArray
    var boot: ByteArray = ByteArray(CloudWire.BOOT_BYTES) { boot.toByte() }
    var seq: ULong = 0uL
    var start: Long = 1_000_000
    var clockLead: Long = 0
    var noClock: Boolean = false

    init {
        val v = CloudVectors.load()
        key = v.boxSigner()
        home = v.home
        pk = bytesFromHex(v.boxKey.pk)
    }

    fun header(at: Long): List<Pair<String, Cbor>> {
        seq += 1uL
        val h = mutableListOf("seq" to Cbor.Unsigned(seq), "boot" to Cbor.Bytes(boot), "uptimeMs" to Cbor.int(at - start))
        if (!noClock) h += "wallMs" to Cbor.int(at + clockLead)
        return h
    }

    fun seal(t: String, body: List<Pair<String, Cbor>>): CloudWire.Envelope {
        val b = encodeCbor(CloudWire.deterministic(Cbor.map(body)))
        return CloudWire.Envelope(t, b, cloudSign(key, home, t, b))
    }

    /** A full live with one source "m", S = 10 s, read [age] ms before [at]. */
    fun fullLive(at: Long, age: Long, state: String = "live", srcRev: ULong = 1uL): CloudWire.Envelope {
        val h = header(at)
        val m = Cbor.map("kind" to Cbor.Text("driver"), "state" to Cbor.Text(state), "lastOkMs" to Cbor.int(at - start - age), "staleAfterMs" to Cbor.int(10_000))
        return seal(
            CloudWire.MSG_LIVE,
            h + listOf(
                "fields" to Cbor.map("2" to Cbor.int(1000), "1" to Cbor.int(0)),
                "fieldSources" to Cbor.map("2" to Cbor.Array(listOf(Cbor.Text("m")))),
                "sources" to Cbor.map("m" to m),
                "srcRev" to Cbor.Unsigned(srcRev),
                "ages" to Cbor.map("m" to Cbor.int(age)),
                "dispatchBlockedBy" to Cbor.Array(emptyList()),
            ),
        )
    }

    fun hb(at: Long, age: Long, srcRev: ULong = 1uL, liveSeq: ULong, lpSeq: ULong = 0uL): CloudWire.Envelope {
        val h = header(at)
        return seal(
            CloudWire.MSG_HB,
            h + listOf(
                "clock" to Cbor.Text("ntp"), "srcRev" to Cbor.Unsigned(srcRev), "liveSeq" to Cbor.Unsigned(liveSeq),
                "lpSeq" to Cbor.Unsigned(lpSeq), "ages" to Cbor.map("m" to Cbor.int(age)),
            ),
        )
    }

    /** A message the service drops: it only uses up a seq. */
    fun dropped(at: Long) {
        header(at)
    }

    fun view(): CloudView = CloudView(home, pk)
}
