package energy.ftw.shared

import energy.ftw.shared.crypto.P256
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// A push from FTW Cloud, as the phone checks it. The box signs every event;
// the service wraps the box's envelope, unchanged, in the platform's push.
// The phone checks the signature with the box key it holds (CloudKeys),
// writes its own text from the kind (PushText) and picks the buttons from a
// verified kind alone. The service picks nothing: not the words, not the
// buttons, not the priority.
//
// This is a port of PushAlert.swift, itself a port of ReadAlert in
// srcfl/ftw, go/protocol/cloudwire/push.go; docs/protocol-cloud.md, "Push",
// is the normative text. The tests replay the Go side's push vectors case
// by case.

/**
 * The kinds in the push catalogue (`protocol/push-catalogue.yaml`).
 * `PushKindTest` holds [all] to the file.
 */
public object PushKind {
    public const val CHARGING_CONNECTED: String = "charging.connected"
    public const val CHARGING_SESSION_COMPLETE: String = "charging.session_complete"
    public const val CHARGING_GOAL_AT_RISK: String = "charging.goal_at_risk"
    public const val CHARGING_INTERRUPTED: String = "charging.interrupted"

    /**
     * A newer FTW an owner can install from the app. Owners alone get it:
     * an event needs `ftw.events.read`, which a viewer does not have.
     */
    public const val UPDATE_AVAILABLE: String = "update.available"
    public const val UPDATE_INSTALLED: String = "update.installed"
    public const val DRIVER_OFFLINE: String = "driver.offline"
    public const val FUSE_OVER_LIMIT: String = "fuse.over_limit"

    /** A device that has not done what FTW asked for ten minutes, by the box's own answer to "Are we in control?". */
    public const val CONTROL_NOT_FOLLOWING: String = "control.not_following"

    /** The one alert the service writes itself: a box that cannot reach the service cannot sign one. */
    public const val BOX_UNREACHABLE: String = "box.unreachable"
    public const val CLOUD_GRANTED: String = "cloud.granted"
    public const val CLOUD_REVOKED: String = "cloud.revoked"

    /**
     * Access from outside the house, for every owner (docs/agents.md in
     * srcfl/ftw). They come as the box's `notice`, never as an event, and
     * FTW Cloud brings them with the readable copy on or off.
     */
    public const val AGENT_ADDED: String = "agent.added"
    public const val AGENT_REQUEST: String = "agent.request"
    public const val AGENT_EXPIRING: String = "agent.expiring"
    public const val APPROVAL_KEY_SET: String = "approval.key.set"
    public const val OWNER_ADDED: String = "owner.added"

    /** The box asks which car is on a charger. The buttons, one per car, come with the car app (docs/cars.md in srcfl/ftw). */
    public const val CAR_WHICH: String = "car.which"

    /** In the catalogue's order. */
    public val all: List<String> = listOf(
        CHARGING_CONNECTED, CHARGING_SESSION_COMPLETE, CHARGING_GOAL_AT_RISK, CHARGING_INTERRUPTED, UPDATE_AVAILABLE, UPDATE_INSTALLED,
        DRIVER_OFFLINE, FUSE_OVER_LIMIT, CONTROL_NOT_FOLLOWING, BOX_UNREACHABLE, CLOUD_GRANTED, CLOUD_REVOKED,
        AGENT_ADDED, AGENT_REQUEST, AGENT_EXPIRING, APPROVAL_KEY_SET, OWNER_ADDED, CAR_WHICH,
    )

    /** The kinds only owners may read. A box sends them as a `notice`; an `event` that names one reaches viewers too, so it reads as generic. */
    public val notices: Set<String> = setOf(AGENT_ADDED, AGENT_REQUEST, AGENT_EXPIRING, APPROVAL_KEY_SET, OWNER_ADDED)
}

/**
 * What a push says once checked. Only [read] makes one outside this module,
 * so a kind that has not been verified cannot reach the text or the buttons.
 */
public class PushAlert internal constructor(
    public val verdict: Verdict,
    /** The home the payload names. Empty when the payload could not be read. */
    public val home: String,
    // The rest is set only for an event.
    public val kind: String = "",
    args: Map<String, String> = emptyMap(),
    /** The opaque id of the device the event concerns. */
    public val src: String? = null,
    /** The opaque id of the loadpoint it concerns. */
    public val lp: String? = null,
    /** The opaque ids of the cars a `car.which` offers, in the box's order. */
    cars: List<String> = emptyList(),
    boot: ByteArray? = null,
    public val seq: ULong = 0uL,
    /**
     * When it happened by the phone's reading of the box clock, less rule
     * U's drift margin when rule U dates it: never later than it arrived.
     */
    public val atMs: Long = 0,
) {
    public enum class Verdict(public val rawValue: String) {
        /**
         * Signed by the box, anchored in time and fresh, of a kind the
         * catalogue has. The phone writes its text and offers its buttons.
         */
        EVENT("event"),

        /** The service's box.unreachable. Its own text, no buttons. */
        UNREACHABLE("unreachable"),

        /** Anything else: the generic line, no buttons. */
        GENERIC("generic"),
    }

    public val args: Map<String, String> = args.toMap()
    public val cars: List<String> = cars.toList()
    private val bootBytes: ByteArray? = boot?.copyOf()

    /** The box's boot id; a copy. */
    public val boot: ByteArray? get() = bootBytes?.copyOf()

    override fun equals(other: Any?): Boolean =
        other is PushAlert && verdict == other.verdict && home == other.home && kind == other.kind && args == other.args &&
            src == other.src && lp == other.lp && cars == other.cars && seq == other.seq && atMs == other.atMs &&
            java.util.Arrays.equals(bootBytes, other.bootBytes)

    override fun hashCode(): Int = listOf(verdict, home, kind, args, src, lp, cars, bootBytes?.contentHashCode(), seq, atMs).hashCode()

    override fun toString(): String = "PushAlert(verdict=$verdict, home=$home, kind=$kind, seq=$seq, atMs=$atMs)"

    public companion object {
        /** The payload key the alert sits under, beside the platform's own. */
        public const val KEY: String = "ftw"
        internal const val VERSION = 1L

        /** How far ahead of the phone a box clock may run before the phone stops trusting it. */
        internal const val CLOCK_LEAD_MS: Long = 2_000

        /** How old an event may be and still get its text and buttons. */
        internal const val MAX_AGE_MS: Long = 10 * 60_000

        /** How old a notice may be: a day. */
        internal const val NOTICE_MAX_AGE_MS: Long = 24 * 60 * 60_000

        /** How long rule U's anchor stays usable after it was last learned. */
        internal const val RULE_U_LIFETIME_MS: Long = 24 * 60 * 60_000

        /** Rule U's drift margin: 0.01 % of the time since it was learned. */
        internal const val RULE_U_DRIFT_DIVISOR: Long = 10_000

        /**
         * Check a push, from the payload's JSON. [boxKey] is the key the
         * phone holds for a home, null when it holds none; [offset] is rule
         * U's anchor for a home, null when it holds none; [nowMs] is the
         * phone's clock when the push arrived. Whether an event was seen
         * before is [PushSeen]'s question, not this one's.
         */
        public fun read(
            payload: ByteArray,
            boxKey: (String) -> ByteArray?,
            offset: (String) -> CloudHome.Offset? = { null },
            nowMs: Long,
        ): PushAlert = read((parseJson(payload) as? JsonObject)?.get(KEY), boxKey, offset, nowMs)

        /**
         * The same, from the `ftw` part alone: the twin of Swift's
         * `read(userInfo:)`, for a platform that hands the payload over
         * already parsed.
         */
        internal fun read(ftw: JsonElement?, boxKey: (String) -> ByteArray?, offset: (String) -> CloudHome.Offset?, nowMs: Long): PushAlert {
            // The service's part: {v, home?, event? (base64, padded), kind?}.
            val wire = ftw as? JsonObject ?: return PushAlert(Verdict.GENERIC, home = "")
            val home: String
            val event: ByteArray?
            val wireKind: String?
            try {
                if (wire.long("v") != VERSION) return PushAlert(Verdict.GENERIC, home = "")
                home = wire.optString("home") ?: ""
                event = wire.optData("event")
                wireKind = wire.optString("kind")
            } catch (_: JsonShape) {
                return PushAlert(Verdict.GENERIC, home = "")
            }
            val generic = PushAlert(Verdict.GENERIC, home = home)
            if (event == null || event.isEmpty()) {
                return if (wireKind == PushKind.BOX_UNREACHABLE) PushAlert(Verdict.UNREACHABLE, home = home) else generic
            }
            // A notice reads as an event of its kind, with the client's name
            // as its one argument when it carries one.
            if (!wireKind.isNullOrEmpty()) return generic
            val env = Envelope.parse(event) ?: return generic
            val notice = env.t == "notice"
            if (env.t != "event" && !notice) return generic
            val pk = boxKey(home) ?: return generic
            if (!verify(pk, home, env)) return generic
            val ev = (if (notice) Event.parseNotice(env.b) else Event.parse(env.b)) ?: return generic
            var at = sendTime(ev, offset(home), nowMs) ?: return generic
            ev.ts?.let { at = minOf(at, it) }
            val age = nowMs - at
            val overflow = ((nowMs xor at) and (nowMs xor age)) < 0
            // A notice kind comes only as a notice, and a notice states a
            // lasting fact, so it lasts a day.
            if (ev.kind !in PushKind.all || ev.kind == PushKind.BOX_UNREACHABLE || (ev.kind in PushKind.notices) != notice ||
                overflow || age > (if (notice) NOTICE_MAX_AGE_MS else MAX_AGE_MS)
            ) {
                return generic
            }
            return PushAlert(Verdict.EVENT, home, ev.kind, ev.args, ev.src, ev.lp, ev.cars, ev.boot, ev.seq, at)
        }

        /**
         * When the event was sent, as the Go reference dates it: the earlier
         * of rule N and rule U, and when rule U gives it, earlier by the
         * drift margin so the margin counts against the age. A box clock
         * more than [CLOCK_LEAD_MS] ahead gives no rule N. Null when neither
         * rule applies. Arithmetic wraps, as Go's does, so a hostile number
         * cannot trap; Kotlin's Long wraps on its own.
         */
        internal fun sendTime(ev: Event, offset: CloudHome.Offset?, nowMs: Long): Long? {
            var at: Long? = null
            val wallMs = ev.wallMs
            if (wallMs != null && wallMs <= nowMs + CLOCK_LEAD_MS) at = minOf(wallMs, nowMs)
            if (offset == null || !offset.bootIs(ev.boot ?: ByteArray(0)) || nowMs - offset.learnedAtMs > RULE_U_LIFETIME_MS) return at
            val u = minOf(offset.offsetMs + ev.uptimeMs, nowMs)
            if (at != null && u > at) return at
            return u - maxOf(0L, nowMs - offset.learnedAtMs) / RULE_U_DRIFT_DIVISOR
        }

        internal fun verify(pk: ByteArray, home: String, env: Envelope): Boolean = verify(pk, home, env.t, env.b, env.sig)

        /**
         * ES256 by a box's cloud key, over the bytes received, never over a
         * re-encoding. The key is the box's 65-byte uncompressed P-256
         * point. The app's FTW Cloud session checks with this too
         * (`CloudWire.verify` in `:wire`), so there is one check.
         */
        public fun verify(boxKey: ByteArray, home: String, t: String, b: ByteArray, sig: ByteArray): Boolean {
            if (boxKey.size != 65 || boxKey[0] != 0x04.toByte() || sig.size != 64) return false
            return P256.verify(boxKey, PushCbor.signedInput(home, t, b), sig)
        }

        /** A notice's client name may be at most this many characters: the consent page keeps 64 and marks a cut name with "…", as in Go. */
        internal const val NOTICE_CLIENT_MAX_RUNES = 65

        /** A client name as Go's NoticeClientOK takes it: no control or format character, and not too long. */
        internal fun clientOK(c: String): Boolean {
            if (c.isEmpty() || c.codePointCount(0, c.length) > NOTICE_CLIENT_MAX_RUNES) return false
            return c.codePoints().noneMatch {
                val type = Character.getType(it)
                type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
            }
        }
    }

    /** One message: {t, b, sig}. [b] is the body's exact bytes, so the signature covers what was sent. */
    internal class Envelope(val t: String, val b: ByteArray, val sig: ByteArray) {
        companion object {
            /** t must be text and b and sig byte strings; unknown keys are ignored. Null for anything else. */
            fun parse(raw: ByteArray): Envelope? {
                val m = try {
                    PushCbor.decode(raw).textMap
                } catch (_: PushCbor.Malformed) {
                    null
                } ?: return null
                val t = m["t"]?.text?.takeIf { it.isNotEmpty() } ?: return null
                val b = (m["b"] as? PushCbor.Bytes)?.value ?: return null
                val sig = (m["sig"] as? PushCbor.Bytes)?.value ?: return null
                return Envelope(t, b, sig)
            }
        }
    }

    /**
     * The event body. A field may be missing or null; one of the wrong type
     * makes the whole body unreadable, as it does in Go.
     */
    internal class Event private constructor(
        val seq: ULong,
        val boot: ByteArray?,
        val uptimeMs: Long,
        val wallMs: Long?,
        val ts: Long?,
        val kind: String,
        val args: Map<String, String>,
        val src: String?,
        val lp: String?,
        val cars: List<String>,
    ) {
        companion object {
            fun parse(b: ByteArray): Event? {
                val m = textMap(b) ?: return null
                return try {
                    val f = Fields(m)
                    val seq = f.get("seq") { it.uint } ?: 0uL
                    val boot = f.get("boot") { it.byteString }
                    val uptimeMs = f.get("uptimeMs") { it.int64 } ?: 0
                    val wallMs = f.get("wallMs") { it.int64 }
                    f.get("eventId") { it.text }
                    val ts = f.get("ts") { it.int64 }
                    val kind = f.get("kind") { it.text } ?: ""
                    f.get("severity") { it.text }
                    val args = f.get("args") { it.textOfText } ?: emptyMap()
                    Event(seq, boot, uptimeMs, wallMs, ts, kind, args, f.get("src") { it.text }, f.get("lp") { it.text }, f.get("cars") { it.textList } ?: emptyList())
                } catch (_: PushCbor.Malformed) {
                    null
                }
            }

            /**
             * A notice body, read as ReadNotice in Go reads it: the header, a
             * notice kind and, on agent.added only, the client's name. Any
             * other field makes it no notice, so it cannot carry a reading.
             */
            fun parseNotice(b: ByteArray): Event? {
                val allowed = setOf("seq", "boot", "uptimeMs", "wallMs", "kind", "client")
                val m = textMap(b) ?: return null
                if (!allowed.containsAll(m.keys)) return null
                return try {
                    val f = Fields(m)
                    val seq = f.get("seq") { it.uint } ?: 0uL
                    val boot = f.get("boot") { it.byteString }
                    val uptimeMs = f.get("uptimeMs") { it.int64 } ?: 0
                    val wallMs = f.get("wallMs") { it.int64 }
                    val kind = f.get("kind") { it.text } ?: ""
                    val client = f.get("client") { it.text } ?: ""
                    if (kind !in PushKind.notices || boot?.size != 16 || uptimeMs < 0 ||
                        !(client.isEmpty() || (kind == PushKind.AGENT_ADDED && clientOK(client)))
                    ) {
                        return null
                    }
                    val args = if (client.isEmpty()) emptyMap() else mapOf("client" to client)
                    Event(seq, boot, uptimeMs, wallMs, null, kind, args, null, null, emptyList())
                } catch (_: PushCbor.Malformed) {
                    null
                }
            }

            private fun textMap(b: ByteArray): Map<String, PushCbor>? = try {
                PushCbor.decode(b).textMap
            } catch (_: PushCbor.Malformed) {
                null
            }
        }

        /** Missing or null reads as null; a value [read] cannot take throws. */
        private class Fields(private val m: Map<String, PushCbor>) {
            fun <T> get(key: String, read: (PushCbor) -> T?): T? {
                val v = m[key] ?: return null
                if (v == PushCbor.Null) return null
                return read(v) ?: throw PushCbor.Malformed()
            }
        }
    }
}
