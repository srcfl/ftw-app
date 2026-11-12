package energy.ftw.wire.carrier

import energy.ftw.shared.PushAlert
import energy.ftw.shared.SourceState
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.protocol.encodeCbor
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.concat
import energy.ftw.wire.support.hex

/**
 * The FTW Cloud wire, as a phone reads it.
 *
 * FTW Cloud keeps a box-signed copy of a home and serves it to that home's
 * phones. The service cannot sign for the box, so this file is what lets
 * the phone check the box's bytes itself: the unpadded frame, the envelope
 * and what its signature covers, the home id, and the bodies of the classes
 * a phone reads. srcfl/ftw `docs/protocol-cloud.md` is the normative text
 * and `go/protocol/cloudwire` the reference; its golden vectors replay in
 * `CloudWireTests` byte for byte.
 *
 * Bodies are read as Go's decoder reads them: unknown keys are ignored,
 * null reads as absent, and a known key of the wrong type refuses the body,
 * so the phone never keeps a message the reference would drop.
 *
 * Left out for now: the QUIC transport's ALPN (`alpnApp`,
 * "ftw-cloud-app/1"), which only QUIC reads; Android starts on the WebSocket.
 */
public object CloudWire {
    // Constants

    /** Byte 0 of every frame. */
    public const val VERSION: Int = 1

    /**
     * Byte 1 of every frame. Lane 1 without the app protocol's bulk
     * buckets: the service reads the content, so padding would hide little.
     */
    public const val LANE: Int = 1

    /** ver, lane, flags, rsvd and a u16 length. */
    public const val HEADER_BYTES: Int = 6
    public const val MAX_PAYLOAD: Int = 0xffff

    private val signTagBytes = "ftw.cloud.v1\u0000".encodeToByteArray()
    private val homeTagBytes = "ftw.cloud.home.v1".encodeToByteArray()
    private val appPrologueTagBytes = "ftw.cloud.v1:".encodeToByteArray()
    private val pairingTagBytes = "ftw.cloud.pair.v1\u0000".encodeToByteArray()

    /** "ftw.cloud.v1" and a zero byte. Starts every signed input. A copy. */
    public val SIGN_TAG: ByteArray get() = signTagBytes.copyOf()

    /** Starts the hash a home id is cut from. A copy. */
    public val HOME_TAG: ByteArray get() = homeTagBytes.copyOf()

    /** Starts the app session's Noise prologue; the home id follows. A copy. */
    public val APP_PROLOGUE_TAG: ByteArray get() = appPrologueTagBytes.copyOf()

    /** ES256 as r ‖ s, each 32 bytes big-endian. */
    public const val SIG_BYTES: Int = 64

    /** An uncompressed SEC1 P-256 point: the box key as the phone holds it. */
    public const val PUBLIC_KEY_BYTES: Int = 65
    public const val BOOT_BYTES: Int = 16

    // Message types. The classes a phone may read. hb goes to every device
    // in the roster; the service forwards the rest by the device's scope.

    public const val MSG_LIVE: String = "live"
    public const val MSG_LP: String = "lp"
    public const val MSG_PRICES: String = "prices"
    public const val MSG_PLAN: String = "plan"
    public const val MSG_HEALTH: String = "health"
    public const val MSG_EVENT: String = "event"
    public const val MSG_TILES: String = "tiles"
    public const val MSG_HB: String = "hb"

    /** Each car's level and goal, by opaque id (srcfl/ftw `docs/cars.md`). */
    public const val MSG_CAR: String = "car"

    /**
     * Everything else the box sends (hello, roster, bye, notice) is the
     * service's alone and never reaches a phone as a class.
     */
    public val PHONE_CLASSES: Set<String> = setOf(MSG_LIVE, MSG_LP, MSG_CAR, MSG_PRICES, MSG_PLAN, MSG_HEALTH, MSG_EVENT, MSG_TILES, MSG_HB)

    // The app session's own types. All unsigned.

    /** Handshake message 1, `{hz}`. */
    public const val MSG_NOW: String = "now"

    /** Handshake message 2: what the service holds. */
    public const val MSG_SNAPSHOT: String = "snapshot"

    /** Phone to service, `{hz}`: whether the phone can see the home. */
    public const val MSG_WATCH: String = "watch"

    /** An owner's, `{deviceId}`. They only narrow access. */
    public const val MSG_SUSPEND: String = "suspend"
    public const val MSG_UNSUSPEND: String = "unsuspend"

    /**
     * Phone to service, `{apnsToken, environment, kind}`: where Apple can
     * reach this phone. The service binds it to the phone's roster entry.
     */
    public const val MSG_PUSH_REGISTER: String = "push.register"

    /** The only kind of push registration so far. */
    public const val PUSH_KIND_ALERT: String = "alert"

    /**
     * Both ways, `{sid, d}`: one message of the phone's own session with
     * its box, which the service carries and cannot read ([Tun]).
     */
    public const val MSG_TUN: String = "tun"

    public const val HZ_LOOKING: Int = 1
    public const val HZ_AWAY: Int = 0

    // Close codes on /v1/app.

    /** The phone sent something the protocol does not allow. */
    public const val CLOSE_PROTOCOL: Int = 4400

    /**
     * Every refusal, without saying which: no such home, not in the
     * roster, suspended, roster expired, grant off.
     */
    public const val CLOSE_DENIED: Int = 4403

    /** A newer session from the same device took over. */
    public const val CLOSE_REPLACED: Int = 4408

    /** The roster changed what this device may read. Reconnect at once. */
    public const val CLOSE_CHANGED: Int = 4409

    /** The home has as many sessions as the service allows, as on the relay. */
    public const val CLOSE_BUSY: Int = 4429

    /** A frame, envelope or body this protocol does not send. Local only. */
    public class WireError(public val code: String, message: String) : Exception(message)

    // Frames

    /**
     * One envelope in one frame: lane 1, flags 0 and no padding, so the
     * message is exactly 6 + len bytes.
     */
    public fun encodeFrame(envelope: ByteArray): ByteArray {
        if (envelope.size > MAX_PAYLOAD) throw WireError("E_CLOUD_FRAME", "${envelope.size} bytes do not fit the length field")
        val out = ByteArray(HEADER_BYTES + envelope.size)
        out[0] = VERSION.toByte()
        out[1] = LANE.toByte()
        out[4] = (envelope.size shr 8).toByte()
        out[5] = envelope.size.toByte()
        envelope.copyInto(out, HEADER_BYTES)
        return out
    }

    /**
     * The envelope bytes of one frame. Stricter than `Frame.decode`: lane 0,
     * a flag, a reserved bit or a byte past the declared length is not a
     * frame this protocol sends.
     */
    public fun decodeFrame(message: ByteArray): ByteArray {
        fun refuse(why: String) = WireError("E_CLOUD_FRAME", why)
        if (message.size < HEADER_BYTES) throw refuse("${message.size} bytes")
        val b = { i: Int -> message[i].toInt() and 0xff }
        if (b(0) != VERSION) throw refuse("version ${b(0)}")
        if (b(1) != LANE) throw refuse("lane ${b(1)}")
        if (b(2) != 0 || b(3) != 0) throw refuse("flags ${b(2)} ${b(3)}")
        val len = b(4) shl 8 or b(5)
        if (len != message.size - HEADER_BYTES) throw refuse("declares $len bytes, carries ${message.size - HEADER_BYTES}")
        return message.copyOfRange(HEADER_BYTES, message.size)
    }

    // Envelope

    /**
     * One message, `{t, b, sig}`. [b] is the body's exact bytes, carried as
     * a byte string so the signature covers what was sent and the service
     * can forward it unchanged. [sig] is empty on whatever the box did not
     * sign.
     */
    public class Envelope(
        public val t: String,
        b: ByteArray,
        sig: ByteArray = ByteArray(0),
    ) {
        private val bBytes: ByteArray = b.copyOf()
        private val sigBytes: ByteArray = sig.copyOf()

        /** The body's bytes; a copy. */
        public val b: ByteArray get() = bBytes.copyOf()

        /** The signature; a copy. */
        public val sig: ByteArray get() = sigBytes.copyOf()

        internal val rawB: ByteArray get() = bBytes

        /** A copy with the fields given changed. */
        public fun copy(t: String = this.t, b: ByteArray = this.bBytes, sig: ByteArray = this.sigBytes): Envelope = Envelope(t, b, sig)

        /**
         * A three-entry map in core deterministic key order, b, t, sig. An
         * empty signature is an empty byte string, never null.
         */
        public fun encode(): ByteArray = encodeCbor(Cbor.map("b" to Cbor.Bytes(bBytes), "t" to Cbor.Text(t), "sig" to Cbor.Bytes(sigBytes)))

        override fun equals(other: Any?): Boolean =
            other is Envelope && t == other.t && bBytes.contentEquals(other.bBytes) && sigBytes.contentEquals(other.sigBytes)

        override fun hashCode(): Int = listOf(t, bBytes.contentHashCode(), sigBytes.contentHashCode()).hashCode()

        override fun toString(): String = "Envelope(t=$t, b=${bBytes.hex}, sig=${sigBytes.hex})"

        public companion object {
            /**
             * Parses one envelope. `t` must be text and `b` and `sig` byte
             * strings, checked rather than converted: an envelope whose body
             * is text is not the envelope that was signed. Unknown keys are
             * ignored.
             */
            public fun decode(raw: ByteArray): Envelope {
                val value = try {
                    decodeCbor(raw)
                } catch (e: Cbor.DecodeException) {
                    throw envelopeError("${e.message}")
                }
                return from(value)
            }

            /** An envelope embedded as a CBOR map, as in a snapshot. */
            internal fun from(value: Cbor): Envelope {
                val entries = (value as? Cbor.Map)?.entries ?: throw envelopeError("not a map")
                var t: String? = null
                var b: ByteArray? = null
                var sig: ByteArray? = null
                for (e in entries) {
                    val key = (e.key as? Cbor.Text)?.value ?: throw envelopeError("a key is not text")
                    val v = e.value
                    when (key) {
                        "t" -> t = (v as? Cbor.Text)?.value ?: throw envelopeError("t has the wrong type")
                        "b" -> b = (v as? Cbor.Bytes)?.value ?: throw envelopeError("b has the wrong type")
                        "sig" -> sig = (v as? Cbor.Bytes)?.value ?: throw envelopeError("sig has the wrong type")
                    }
                }
                if (t == null || b == null || sig == null) throw envelopeError("t, b and sig are all required")
                if (t.isEmpty()) throw envelopeError("empty type")
                return Envelope(t, b, sig)
            }
        }
    }

    /**
     * An envelope the phone says itself: the body in core deterministic
     * encoding and an empty `sig`. The same bytes as Go's
     * `cloudwire.Unsigned` for the same body.
     */
    public fun encodeUnsigned(t: String, body: Cbor): ByteArray = Envelope(t, encodeCbor(deterministic(body))).encode()

    /**
     * RFC 8949 core deterministic order: each map's keys sorted by the bytes
     * of their own encoding, which puts shorter text keys first. The encoder
     * already writes every head in its shortest form.
     */
    internal fun deterministic(value: Cbor): Cbor = when (value) {
        is Cbor.Array -> Cbor.Array(value.items.map(::deterministic))
        is Cbor.Map -> Cbor.Map(
            value.entries
                .map { Cbor.Entry(deterministic(it.key), deterministic(it.value)) }
                .map { it to encodeCbor(it.key) }
                .sortedWith { a, b -> compareBytes(a.second, b.second) }
                .map { it.first },
        )
        is Cbor.Tagged -> Cbor.Tagged(value.tag, deterministic(value.value))
        else -> value
    }

    /** Lexicographic order of unsigned bytes, a shorter prefix first. */
    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    // Signatures

    /**
     * What a signature covers: [SIGN_TAG], then the CBOR array
     * `[home, t, b]`. The home id is inside, so a message signed for one
     * home never verifies for another.
     */
    public fun signedInput(home: String, t: String, b: ByteArray): ByteArray =
        concat(signTagBytes, encodeCbor(Cbor.Array(listOf(Cbor.Text(home), Cbor.Text(t), Cbor.Bytes(b)))))

    /**
     * Whether [envelope] carries an ES256 signature by [boxKey] for [home],
     * over the bytes received, never a re-encoding. The key is the one the
     * box gave this phone over Noise, never one from the service. The
     * notification's check, so a push and a reading are checked alike.
     */
    public fun verify(boxKey: ByteArray, home: String, envelope: Envelope): Boolean =
        PushAlert.verify(boxKey, home, envelope.t, envelope.rawB, envelope.sig)

    // Ids

    /**
     * The home's name at the service: lowercase base32 without padding of
     * the first 16 bytes of SHA-256([HOME_TAG] ‖ pk), 26 characters. A hash
     * of the key, so no other box can claim the home.
     */
    public fun homeId(pk: ByteArray): String = base32(Primitives.sha256(concat(homeTagBytes, pk)).copyOf(16))

    /**
     * A source's opaque id: the first 8 bytes of
     * HMAC-SHA256(grantKey, "src\0" ‖ driver), base64url without padding.
     * The phone maps these to names from the table the box sends over
     * Noise; computing one here is for the vectors.
     */
    internal fun sourceId(grantKey: ByteArray, driver: String): String = opaqueId(grantKey, "src\u0000", driver)

    /** A loadpoint's opaque id, cut the same way with "lp\0". */
    internal fun loadpointId(grantKey: ByteArray, loadpoint: String): String = opaqueId(grantKey, "lp\u0000", loadpoint)

    /**
     * A car's opaque id, cut the same way with "car\0" from the id the
     * owner's app minted, so it differs per home.
     */
    internal fun carId(grantKey: ByteArray, car: String): String = opaqueId(grantKey, "car\u0000", car)

    private fun opaqueId(key: ByteArray, tag: String, name: String): String =
        Base64url.encode(Primitives.hmacSha256(key, (tag + name).encodeToByteArray()).copyOf(8))

    /**
     * The Noise prologue of one home's app session. The phone learned the
     * home id from the box, so a service that answers for another home
     * fails the handshake.
     */
    public fun appPrologue(home: String): ByteArray = concat(appPrologueTagBytes, home.encodeToByteArray())

    private fun base32(bytes: ByteArray): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
        val out = StringBuilder()
        var buffer = 0L
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toLong() and 0xff)
            bits += 8
            while (bits >= 5) {
                out.append(alphabet[((buffer shr (bits - 5)) and 31).toInt()])
                bits -= 5
            }
        }
        if (bits > 0) out.append(alphabet[((buffer shl (5 - bits)) and 31).toInt()])
        return out.toString()
    }

    // App session

    /**
     * Handshake message 2: for each class the device may read, the newest
     * envelope the service holds, the newest live that carried sources and
     * the newest hb, in rising seq. [lastSeenMs] and [online] are the
     * service's own word, unsigned, and never shown as a reading. [more]
     * counts envelopes that did not fit and follow as ordinary frames.
     */
    public data class Snapshot(
        val envelopes: List<Envelope>,
        val lastSeenMs: Long,
        val online: Boolean,
        val more: Long,
    )

    /**
     * Reads message 2's payload. Each entry is a box envelope embedded as
     * a map; its `b` is the box's exact bytes, so it verifies as sent.
     */
    public fun parseSnapshot(payload: ByteArray): Snapshot {
        val env = Envelope.decode(payload)
        if (env.t != MSG_SNAPSHOT) throw envelopeError("message 2 is ${env.t}, not a snapshot")
        val f = Fields.of(env.rawB)
        return Snapshot(
            envelopes = f.list("envelopes") { Envelope.from(it) },
            lastSeenMs = f.int("lastSeenMs"),
            online = f.bool("online"),
            more = f.int("more"),
        )
    }

    // Tunnel

    /**
     * One message of the phone's session with its box, `ftw.session.v1`,
     * as it rides the app session: [d] byte for byte as it would cross the
     * relay, and an empty [d] ends the session [sid] names. The service
     * adds the device from its own handshake on the way to the box, so this
     * side never names one.
     */
    public class Tun(
        /**
         * The phone's number for one session with the box, drawn at random
         * for each, so the late end of an older one never ends a newer one.
         */
        public val sid: UInt,
        d: ByteArray,
    ) {
        private val dBytes: ByteArray = d.copyOf()

        /** The box session's bytes; a copy. */
        public val d: ByteArray get() = dBytes.copyOf()

        /** An empty [d]: the session [sid] names has ended. */
        public val ended: Boolean get() = dBytes.isEmpty()

        /** The body as the phone sends it. */
        public val body: Cbor get() = Cbor.map("sid" to Cbor.Unsigned(sid.toULong()), "d" to Cbor.Bytes(dBytes))

        override fun equals(other: Any?): Boolean = other is Tun && sid == other.sid && dBytes.contentEquals(other.dBytes)

        override fun hashCode(): Int = 31 * sid.hashCode() + dBytes.contentHashCode()

        override fun toString(): String = "Tun(sid=$sid, d=${dBytes.size} bytes)"

        public companion object {
            /** A tun body as the service sends it. Throws [WireError] for anything else. */
            public fun from(body: ByteArray): Tun {
                val f = Fields.of(body)
                val sid = f.uint("sid")
                if (sid > UInt.MAX_VALUE.toULong()) throw bodyError("sid", "below 2^32")
                return Tun(sid.toUInt(), f.bytes("d"))
            }
        }
    }

    /** The largest `d`: one transport message around the app protocol's largest bulk frame. */
    public const val TUN_DATA_MAX: Int = 16_384 + 24

    /** Starts the hash a pending pairing is listed by. A copy. */
    public val PAIRING_TAG: ByteArray get() = pairingTagBytes.copyOf()

    /**
     * What a new phone proves in message 1 so the service admits it before
     * the roster lists it: SHA-256([PAIRING_TAG] ‖ home ‖ code). The code
     * itself rides inside the box session's message 1, encrypted to the
     * box, so the service never sees it.
     */
    public fun pairingHash(home: String, code: ByteArray): ByteArray =
        Primitives.sha256(concat(pairingTagBytes, home.encodeToByteArray(), code))

    /**
     * The box's name for a paired device: the first 8 characters of its
     * Noise static key in base64url. The roster names devices this way.
     */
    public fun deviceId(key: ByteArray): String = Base64url.encode(key).take(8)

    /**
     * A home id as the service cuts one: 26 characters of lowercase
     * base32. Anything else in a QR is not a home.
     */
    public fun validHome(s: String): Boolean = s.length == 26 && s.all { it in 'a'..'z' || it in '2'..'7' }

    /**
     * Message 1's payload: whether the phone looks, the pairing proof of a
     * phone the roster does not list yet, and the box session's own
     * message 1, so that session is up one round trip after TLS.
     */
    public fun now(hz: Int, pair: ByteArray? = null, tun: Tun? = null): ByteArray {
        val body = buildList {
            add("hz" to Cbor.int(hz))
            if (pair != null) add("pair" to Cbor.Bytes(pair))
            if (tun != null) add("tun" to tun.body)
        }
        return encodeUnsigned(MSG_NOW, Cbor.map(body))
    }

    // Bodies

    /** In every body the box sends. */
    public class Header(
        /** Starts at 1 and rises by 1 per message, per boot. */
        public val seq: ULong,
        boot: ByteArray,
        /** Box monotonic time since start, at send. */
        public val uptimeMs: Long,
        /** Box wall time at send, present only while NTP has synced it. */
        public val wallMs: Long?,
    ) {
        private val bootBytes: ByteArray = boot.copyOf()

        /** Drawn at random at each Core start; a copy. */
        public val boot: ByteArray get() = bootBytes.copyOf()

        internal val rawBoot: ByteArray get() = bootBytes

        /** A copy with the fields given changed. */
        public fun copy(seq: ULong = this.seq, boot: ByteArray = bootBytes, uptimeMs: Long = this.uptimeMs, wallMs: Long? = this.wallMs): Header =
            Header(seq, boot, uptimeMs, wallMs)

        override fun equals(other: Any?): Boolean = other is Header && seq == other.seq && bootBytes.contentEquals(other.bootBytes) &&
            uptimeMs == other.uptimeMs && wallMs == other.wallMs

        override fun hashCode(): Int = listOf(seq, bootBytes.contentHashCode(), uptimeMs, wallMs).hashCode()

        override fun toString(): String = "Header(seq=$seq, boot=${bootBytes.hex}, uptimeMs=$uptimeMs, wallMs=$wallMs)"

        public companion object {
            /** The header of any body the box sends. */
            public fun from(body: ByteArray): Header = from(Fields.of(body))

            /** The header from a body's fields. */
            public fun from(f: Fields): Header = Header(f.uint("seq"), f.bytes("boot"), f.int("uptimeMs"), f.optionalInt("wallMs"))
        }
    }

    /** The site's flows and the freshness of every source behind them. */
    public data class Live(
        val header: Header,
        /**
         * Frozen field ids 1–6 and 10, keyed as text as the app protocol's
         * delta keys them. Field 1 is the mode index; the rest are watts.
         */
        val fields: Map<String, Long>,
        /** Present only when the source table changed and in every full message, as is [sources]. */
        val fieldSources: Map<String, List<String>>?,
        val sources: Map<String, Source>?,
        /** Rises by 1, per boot, each time the source table changes. */
        val srcRev: ULong,
        /**
         * For each live or lagging source, the age of its newest reading at
         * send, in ms of box uptime.
         */
        val ages: Map<String, Long>,
        val dispatchBlockedBy: List<String>,
    ) {
        public companion object {
            /** A live body. Throws [WireError] for one Go would refuse. */
            public fun from(body: ByteArray): Live {
                val f = Fields.of(body)
                return Live(
                    header = Header.from(f),
                    fields = f.dictionary("fields") { int(it, "fields") } ?: emptyMap(),
                    fieldSources = f.dictionary("fieldSources") { texts(it, "fieldSources") },
                    sources = f.dictionary("sources") { Source.from(Fields.of(it, "sources")) },
                    srcRev = f.uint("srcRev"),
                    ages = f.dictionary("ages") { int(it, "ages") } ?: emptyMap(),
                    dispatchBlockedBy = f.list("dispatchBlockedBy") { text(it, "dispatchBlockedBy") },
                )
            }
        }
    }

    /** One source's freshness as the box grades it, keyed by opaque id. */
    public data class Source(
        val kind: String,
        /** A state this build does not know ranks as never. */
        val state: SourceState,
        /** Box uptime at the last good reading, when the table was sent. */
        val lastOkMs: Long,
        val staleAfterMs: Long,
    ) {
        internal companion object {
            fun from(f: Fields): Source = Source(
                kind = f.text("kind"),
                state = SourceState.of(f.text("state")) ?: SourceState.NEVER,
                lastOkMs = f.int("lastOkMs"),
                staleAfterMs = f.int("staleAfterMs"),
            )
        }
    }

    /** Loadpoint and control feedback state. */
    public data class LP(
        val header: Header,
        val controlRev: ULong,
        val loadpoints: List<Loadpoint>,
        val feedback: List<Feedback>,
    ) {
        public companion object {
            /** An lp body. Throws [WireError] for one Go would refuse. */
            public fun from(body: ByteArray): LP {
                val f = Fields.of(body)
                return LP(
                    header = Header.from(f),
                    controlRev = f.uint("controlRev"),
                    loadpoints = f.list("loadpoints") { Loadpoint.from(Fields.of(it, "loadpoints")) },
                    feedback = f.list("feedback") { Feedback.from(Fields.of(it, "feedback")) },
                )
            }
        }
    }

    /** One charger as the household sees it. Null is the box's "not known". */
    public data class Loadpoint(
        /** Opaque loadpoint id. */
        val id: String,
        /** Opaque source id of the charger, whose freshness this follows. */
        val src: String,
        val plugged: Boolean,
        val socPermille: Long?,
        /** vehicle, inferred or assumed; empty when unplugged. */
        val socSource: String,
        /** Seconds since the level was confirmed, at send. */
        val socAgeS: Long?,
        val targetPermille: Long?,
        /** Box wall time. */
        val readyByMs: Long?,
        val recurring: Boolean,
        val powerW: Long,
        val sessionWh: Long,
        val session: String,
        val manual: Manual?,
        val commandedW: Long?,
        val commandedReason: String,
        val surplusOnly: Boolean,
        val gridDeferred: Boolean,
        val planPending: Boolean,
        val boost: Boolean,
        val nextStartMs: Long?,
        val nextEndMs: Long?,
        val nextWh: Long?,
        /**
         * Opaque id of the session's car, the join to [Cars]. Empty while
         * nothing is plugged in or the box does not know the car. With it,
         * the level and goal fields above are views of that car, and where
         * the two disagree the car class wins.
         */
        val carId: String = "",
        /** charger, car, only, tap, asking or none (`docs/cars.md`). */
        val carIdentifiedBy: String = "",
        val carCorrected: Boolean = false,
        val carCorrectedFrom: String = "",
        /** While asking: the cars a tap may pick, at most four. */
        val choose: List<String> = emptyList(),
    ) {
        internal companion object {
            fun from(f: Fields): Loadpoint = Loadpoint(
                id = f.text("id"),
                src = f.text("src"),
                plugged = f.bool("plugged"),
                socPermille = f.optionalInt("socPermille"),
                socSource = f.text("socSource"),
                socAgeS = f.optionalInt("socAgeS"),
                targetPermille = f.optionalInt("targetPermille"),
                readyByMs = f.optionalInt("readyByMs"),
                recurring = f.bool("recurring"),
                powerW = f.int("powerW"),
                sessionWh = f.int("sessionWh"),
                session = f.text("session"),
                manual = f.optional("manual")?.let { Manual.from(it) },
                commandedW = f.optionalInt("commandedW"),
                commandedReason = f.text("commandedReason"),
                surplusOnly = f.bool("surplusOnly"),
                gridDeferred = f.bool("gridDeferred"),
                planPending = f.bool("planPending"),
                boost = f.bool("boost"),
                nextStartMs = f.optionalInt("nextStartMs"),
                nextEndMs = f.optionalInt("nextEndMs"),
                nextWh = f.optionalInt("nextWh"),
                carId = f.text("carId"),
                carIdentifiedBy = f.text("carIdentifiedBy"),
                carCorrected = f.bool("carCorrected"),
                carCorrectedFrom = f.text("carCorrectedFrom"),
                choose = texts(f["choose"], "choose"),
            )
        }
    }

    /**
     * Each car's level and goal on this box. Nothing here names a car; the
     * names come from the box over Noise.
     */
    public data class Cars(
        val header: Header,
        val cars: List<Car>,
    ) {
        /** The car with this opaque id, as a charger's `carId` names it. */
        public fun car(id: String): Car? = if (id.isEmpty()) null else cars.firstOrNull { it.id == id }

        public companion object {
            /** A car body. Throws [WireError] for one Go would refuse. */
            public fun from(body: ByteArray): Cars {
                val f = Fields.of(body)
                return Cars(Header.from(f), f.list("cars") { Car.from(Fields.of(it, "cars")) })
            }
        }
    }

    /** One car's level and goal, by opaque id. */
    public data class Car(
        /** Opaque car id. */
        val id: String,
        /** The car's level; the car's or a person's own number while [socEstimate] is false. Null when the box has none. */
        val socPermille: Long?,
        /** vehicle, manual or assumed; empty without a level. */
        val socSource: String,
        /** Seconds since the car reported the level or someone set it, at send. */
        val socAgeS: Long?,
        /** Energy into the car since then; negative after V2X. */
        val energySinceWh: Long,
        val socEstimate: Boolean,
        val chargeLimitPermille: Long?,
        val goal: CarGoal?,
        val surplusOnly: Boolean,
    ) {
        internal companion object {
            fun from(f: Fields): Car = Car(
                id = f.text("id"),
                socPermille = f.optionalInt("socPermille"),
                socSource = f.text("socSource"),
                socAgeS = f.optionalInt("socAgeS"),
                energySinceWh = f.int("energySinceWh"),
                socEstimate = f.bool("socEstimate"),
                chargeLimitPermille = f.optionalInt("chargeLimitPermille"),
                goal = f.optional("goal")?.let { g ->
                    CarGoal(g.int("targetPermille"), g.int("readyByMin"), g.int("days"), g.bool("finishAtLimit"))
                },
                surplusOnly = f.bool("surplusOnly"),
            )
        }
    }

    /** A car's goal. */
    public data class CarGoal(
        val targetPermille: Long,
        /** Minutes after midnight in the box's time zone. */
        val readyByMin: Long,
        /** ISO weekday mask, Monday in bit 0; 0 is once, 127 every day. */
        val days: Long,
        val finishAtLimit: Boolean,
    )

    /** A manual charging hold. */
    public data class Manual(
        val state: String,
        val sinceAgeMs: Long,
        val requestedW: Long?,
        val commandedW: Long?,
        val reason: String,
    ) {
        internal companion object {
            fun from(f: Fields): Manual = Manual(
                state = f.text("state"),
                sinceAgeMs = f.int("sinceAgeMs"),
                requestedW = f.optionalInt("requestedW"),
                commandedW = f.optionalInt("commandedW"),
                reason = f.text("reason"),
            )
        }
    }

    /** Core's verdict on whether one device function follows. */
    public data class Feedback(
        val kind: String,
        val src: String,
        val status: String,
        val reason: String,
        val severity: String,
        val evidence: String,
        val fresh: Boolean,
        val actualW: Long?,
        /** Age of that reading by box uptime, at send. */
        val ageMs: Long?,
    ) {
        internal companion object {
            fun from(f: Fields): Feedback = Feedback(
                kind = f.text("kind"),
                src = f.text("src"),
                status = f.text("status"),
                reason = f.text("reason"),
                severity = f.text("severity"),
                evidence = f.text("evidence"),
                fresh = f.bool("fresh"),
                actualW = f.optionalInt("actualW"),
                ageMs = f.optionalInt("ageMs"),
            )
        }
    }

    /** The price window, in columns. Null where a slot has no price. */
    public data class Prices(
        val header: Header,
        val zone: String,
        val currency: String,
        /** Box wall time the first slot starts. */
        val t0Ms: Long,
        val slotMs: Long,
        /** Minor units per kWh. */
        val spotMinor: List<Long?>,
        /** What the household pays, tariff and VAT included. */
        val totalMinor: List<Long?>,
        /** The VAT rate in [totalMinor], in permille; null from a box that does not say. */
        val vatPermille: Long? = null,
    ) {
        public companion object {
            /** A prices body. Throws [WireError] for one Go would refuse. */
            public fun from(body: ByteArray): Prices {
                val f = Fields.of(body)
                return Prices(
                    header = Header.from(f),
                    zone = f.text("zone"),
                    currency = f.text("currency"),
                    t0Ms = f.int("t0Ms"),
                    slotMs = f.int("slotMs"),
                    spotMinor = f.list("spotMinor") { if (it.isNull) null else int(it, "spotMinor") },
                    totalMinor = f.list("totalMinor") { if (it.isNull) null else int(it, "totalMinor") },
                    vatPermille = f.optionalInt("vatPermille"),
                )
            }
        }
    }

    /**
     * The box is there, and this is how old its readings are. It names the
     * newest live and lp the box sent, so it never vouches for one the
     * phone has not seen.
     */
    public data class HB(
        val header: Header,
        val clock: String,
        val srcRev: ULong,
        val liveSeq: ULong,
        /** 0 if the box has sent no lp. */
        val lpSeq: ULong,
        val ages: Map<String, Long>,
    ) {
        public companion object {
            /** An hb body. Throws [WireError] for one Go would refuse. */
            public fun from(body: ByteArray): HB {
                val f = Fields.of(body)
                return HB(
                    header = Header.from(f),
                    clock = f.text("clock"),
                    srcRev = f.uint("srcRev"),
                    liveSeq = f.uint("liveSeq"),
                    lpSeq = f.uint("lpSeq"),
                    ages = f.dictionary("ages") { int(it, "ages") } ?: emptyMap(),
                )
            }
        }
    }

    internal fun envelopeError(why: String): WireError = WireError("E_CLOUD_ENVELOPE", why)

    internal fun bodyError(key: String, want: String): WireError = WireError("E_CLOUD_BODY", "$key is not $want")

    // Body decoding

    /**
     * A body's text keys. Absent and null both read as the zero value, as
     * Go leaves a field it was not given. Public for a class read beside
     * the app's own models (`:kit`'s tiles).
     */
    public class Fields private constructor(private val map: Map<String, Cbor>) {
        /** The value under [key], or null (CBOR's) when it is absent. */
        public operator fun get(key: String): Cbor = map[key] ?: Cbor.Null

        public fun uint(key: String): ULong = CloudWire.uint(this[key], key)

        public fun int(key: String): Long = CloudWire.int(this[key], key)

        public fun text(key: String): String = CloudWire.text(this[key], key)

        public fun bool(key: String): Boolean = CloudWire.bool(this[key], key)

        /** A byte string; empty when absent. */
        public fun bytes(key: String): ByteArray = when (val v = this[key]) {
            is Cbor.Bytes -> v.value
            Cbor.Null, Cbor.Undefined -> ByteArray(0)
            else -> throw bodyError(key, "a byte string")
        }

        internal fun optionalInt(key: String): Long? = if (this[key].isNull) null else CloudWire.int(this[key], key)

        internal fun optional(key: String): Fields? = if (this[key].isNull) null else of(this[key], key)

        internal fun <T> list(key: String, element: (Cbor) -> T): List<T> = when (val v = this[key]) {
            is Cbor.Array -> v.items.map(element)
            Cbor.Null, Cbor.Undefined -> emptyList()
            else -> throw bodyError(key, "an array")
        }

        /** Null when absent, so "no table in this message" stays apart from an empty one. */
        internal fun <T> dictionary(key: String, value: (Cbor) -> T): Map<String, T>? = when (val v = this[key]) {
            is Cbor.Map -> {
                val out = LinkedHashMap<String, T>()
                for (e in v.entries) {
                    val k = (e.key as? Cbor.Text)?.value ?: throw bodyError(key, "keyed by text")
                    out[k] = value(e.value)
                }
                out
            }
            Cbor.Null, Cbor.Undefined -> null
            else -> throw bodyError(key, "a map")
        }

        public companion object {
            /** The fields of one body. Throws [WireError] for an empty body, bad CBOR or anything but a map. */
            public fun of(body: ByteArray): Fields {
                if (body.isEmpty()) throw WireError("E_CLOUD_BODY", "empty body")
                val value = try {
                    decodeCbor(body)
                } catch (e: Cbor.DecodeException) {
                    throw WireError("E_CLOUD_BODY", "${e.message}")
                }
                return of(value, "body")
            }

            internal fun of(value: Cbor, key: String): Fields {
                val map = HashMap<String, Cbor>()
                when (value) {
                    is Cbor.Map -> for (e in value.entries) {
                        val k = e.key
                        // A later duplicate wins, as Go's map decoding has it,
                        // though the decoder already refuses duplicates.
                        if (k is Cbor.Text) map[k.value] = e.value
                    }
                    Cbor.Null, Cbor.Undefined -> {}
                    else -> throw bodyError(key, "a map")
                }
                return Fields(map)
            }
        }
    }

    internal fun uint(v: Cbor, key: String): ULong = when (v) {
        is Cbor.Unsigned -> v.value
        Cbor.Null, Cbor.Undefined -> 0uL
        else -> throw bodyError(key, "an unsigned integer")
    }

    internal fun int(v: Cbor, key: String): Long = when {
        v is Cbor.Unsigned && v.value <= Long.MAX_VALUE.toULong() -> v.value.toLong()
        v is Cbor.Negative && v.value <= Long.MAX_VALUE.toULong() -> -1L - v.value.toLong()
        v == Cbor.Null || v == Cbor.Undefined -> 0L
        else -> throw bodyError(key, "a 64-bit integer")
    }

    internal fun text(v: Cbor, key: String): String = when (v) {
        is Cbor.Text -> v.value
        Cbor.Null, Cbor.Undefined -> ""
        else -> throw bodyError(key, "text")
    }

    internal fun bool(v: Cbor, key: String): Boolean = when (v) {
        is Cbor.Bool -> v.value
        Cbor.Null, Cbor.Undefined -> false
        else -> throw bodyError(key, "a bool")
    }

    /** An array of text; empty when absent. */
    public fun texts(v: Cbor, key: String): List<String> = when (v) {
        is Cbor.Array -> v.items.map { CloudWire.text(it, key) }
        Cbor.Null, Cbor.Undefined -> emptyList()
        else -> throw bodyError(key, "an array of text")
    }
}
