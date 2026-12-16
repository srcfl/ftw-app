package energy.ftw.wire.protocol

import energy.ftw.shared.PriceSlot
import energy.ftw.shared.Prices
import energy.ftw.shared.SourceState
import energy.ftw.wire.identity.CloudIdentity

// The message shapes. Names shared with the box come from
// protocol/registry.yaml, through `Contract`.
//
// Every decoder here ignores keys it does not know and defaults what an
// older box leaves out. Every age is measured against the box's uptime,
// never its wall clock: a Pi has no RTC and reads 1970 until NTP answers.

/** The protocol versions this app speaks. */
public object Proto {
    public const val MIN: Int = 0
    public const val MAX: Int = 1

    /** The frozen subset: an app too old for full mode still draws the core. */
    public const val FLOOR: Int = 0
}

/** How much of the protocol the box serves now. */
public enum class BoxMode(
    /** The name on the wire. */
    public val raw: String,
) {
    FULL("full"),
    FLOOR("floor"),
    BOOTING("booting"),
    READONLY("readonly"),
    ;

    public companion object {
        /** The mode named [raw], or null. */
        public fun of(raw: String): BoxMode? = entries.firstOrNull { it.raw == raw }
    }
}

/** One device the box reads, and how fresh its readings are. */
public data class Source(
    val kind: String,
    val name: String,
    /** Box uptime at the last good reading. Not wall clock. */
    val lastOkMs: Double,
    val staleAfterMs: Double,
    val state: SourceState,
) {
    public companion object {
        /** A source from the wire, or null when [c] is not a map. A state this build does not know reads as never. */
        public fun from(c: Cbor): Source? {
            if (c.entries == null) return null
            return Source(
                kind = c["kind"]?.string ?: "",
                name = c["name"]?.string ?: "",
                lastOkMs = c["lastOkMs"]?.double ?: 0.0,
                staleAfterMs = c["staleAfterMs"]?.double ?: 0.0,
                state = c["state"]?.string?.let { SourceState.of(it) } ?: SourceState.NEVER,
            )
        }
    }
}

/** One field in the box's dictionary. */
public data class FieldDef(
    val name: String,
    val unit: String?,
    /**
     * The source this field's freshness comes from. Null for fields the box
     * computes itself, such as the mode.
     */
    val srcId: String?,
)

/** One mode the box offers. */
public data class ModeInfo(
    val key: String,
    val label: String,
    val tooltip: String,
    /** Placement, not permission: primary, advanced or hidden. */
    val tier: String,
) {
    /** A mode is known by its key, as Swift's `Identifiable` has it. */
    val id: String get() = key
}

/** How far a starting box has come. */
public data class BootProgress(
    val phase: String,
    val pct: Int,
    val etaMs: Double?,
)

/** The box's id, build and time zone. */
public data class BoxInfo(
    val id: String,
    val build: String,
    val tz: String,
)

/** The box's answer to `hello`. */
public data class HelloOk(
    val proto: Int,
    val mode: BoxMode,
    val box: BoxInfo,
    val clockSource: String,
    val syncedAtMs: Double?,
    val uptimeMs: Double,
    val role: String?,
    val scopes: List<String>?,
    val caps: List<String>,
    val modes: List<ModeInfo>,
    val boot: BootProgress?,
    val hint: String?,
    val subscribed: Boolean,
    /** The box's FTW Cloud key, home and names, while the grant is on. */
    val cloud: CloudIdentity?,
) {
    public companion object {
        /** `hello_ok` from the wire, with an older box's gaps filled. */
        public fun from(c: Cbor): HelloOk {
            val b = c["box"]
            val clock = c["clock"]
            // Go sends 0 for never synced; 0 is a real 1970 timestamp, so it
            // means null here.
            val synced = clock?.get("syncedAtMs")?.double ?: 0.0
            val boot = c["boot"]
            return HelloOk(
                proto = c["proto"]?.int32 ?: Proto.MAX,
                mode = c["mode"]?.string?.let { BoxMode.of(it) } ?: BoxMode.FULL,
                box = BoxInfo(id = b?.get("id")?.string ?: "", build = b?.get("build")?.string ?: "", tz = b?.get("tz")?.string ?: ""),
                clockSource = clock?.get("source")?.string ?: "none",
                syncedAtMs = if (synced > 0) synced else null,
                uptimeMs = clock?.get("uptimeMs")?.double ?: 0.0,
                role = c["role"]?.string?.takeIf { it.isNotEmpty() },
                scopes = c["scopes"]?.stringArray,
                caps = c["caps"]?.stringArray ?: emptyList(),
                modes = (c["modes"]?.array ?: emptyList()).mapNotNull { m ->
                    val key = m["key"]?.string ?: return@mapNotNull null
                    ModeInfo(key, m["label"]?.string ?: key, m["tooltip"]?.string ?: "", m["tier"]?.string ?: "advanced")
                },
                boot = if (boot != null && boot.entries != null) {
                    BootProgress(boot["phase"]?.string ?: "", boot["pct"]?.int32 ?: 0, boot["etaMs"]?.double)
                } else {
                    null
                },
                hint = c["hint"]?.string,
                subscribed = c["subscribed"]?.bool ?: false,
                cloud = CloudIdentity.from(c["cloud"]),
            )
        }
    }
}

/** Fields arrive as a text-keyed map of integers: `{"2": -3000}`. */
internal fun decodeFields(c: Cbor?): Map<Int, Double> {
    val out = LinkedHashMap<Int, Double>()
    for (e in c?.entries ?: emptyList()) {
        val k = e.key
        val key = if (k is Cbor.Text) swiftInt(k.value) else k.int32
        val v = e.value.double
        if (key != null && v != null) out[key] = v
    }
    return out
}

/**
 * Swift's `Int(_:)` on text: an optional `+` or `-`, then ASCII digits and
 * nothing else. Kotlin's `toIntOrNull` also takes other scripts' digits.
 */
internal fun swiftInt(s: String): Int? {
    val digits = if (s.startsWith('+') || s.startsWith('-')) s.substring(1) else s
    if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
    return s.toIntOrNull()
}

internal fun decodeSources(c: Cbor?): Map<String, Source> {
    val out = LinkedHashMap<String, Source>()
    for (e in c?.entries ?: emptyList()) {
        val k = e.key.string ?: continue
        out[k] = Source.from(e.value) ?: continue
    }
    return out
}

internal fun decodeDict(c: Cbor?): Map<Int, FieldDef> {
    val out = LinkedHashMap<Int, FieldDef>()
    for (e in c?.entries ?: emptyList()) {
        val k = e.key.string?.let(::swiftInt) ?: e.key.int32 ?: continue
        out[k] = FieldDef(name = e.value["name"]?.string ?: "", unit = e.value["unit"]?.string, srcId = e.value["srcId"]?.string)
    }
    return out
}

/** The full state the box sends when a stream starts. */
public data class Snap(
    val uptimeMs: Double,
    val controlRev: ULong,
    val dict: Map<Int, FieldDef>,
    val fields: Map<Int, Double>,
    val sources: Map<String, Source>,
    val dispatchBlockedBy: List<String>,
) {
    public companion object {
        public fun from(c: Cbor): Snap = Snap(
            uptimeMs = c["uptimeMs"]?.double ?: 0.0,
            controlRev = maxOf(0L, c["controlRev"]?.int64 ?: 0L).toULong(),
            dict = decodeDict(c["dict"]),
            fields = decodeFields(c["fields"]),
            sources = decodeSources(c["sources"]),
            dispatchBlockedBy = c["dispatchBlockedBy"]?.stringArray ?: emptyList(),
        )
    }
}

/** What changed since the last frame. A null table was not sent, which is not an empty one. */
public data class Delta(
    val seq: ULong,
    val uptimeMs: Double,
    val fields: Map<Int, Double>,
    val sources: Map<String, Source>?,
    val dispatchBlockedBy: List<String>?,
) {
    public companion object {
        public fun from(c: Cbor): Delta = Delta(
            seq = maxOf(0L, c["seq"]?.int64 ?: 0L).toULong(),
            uptimeMs = c["uptimeMs"]?.double ?: 0.0,
            fields = decodeFields(c["fields"]),
            sources = c["sources"]?.let { decodeSources(it) },
            // The two travel together, and a box leaves out an empty list:
            // with the sources and no list, nothing stops dispatch any more.
            dispatchBlockedBy = c["dispatchBlockedBy"]?.stringArray ?: if (c["sources"] == null) null else emptyList(),
        )
    }
}

// Prices

/**
 * The box's price answer from the wire, the twin of Swift's
 * `Prices(_ c: CBOR)`. A slot without a start is dropped; an hour is the
 * default slot, and the spot price stands in for a missing total.
 */
public fun Prices(c: Cbor): Prices = Prices(
    zone = c["zone"]?.string ?: "",
    currency = c["currency"]?.string ?: "SEK",
    slots = (c["slots"]?.array ?: emptyList()).mapNotNull { s ->
        val start = s["startMs"]?.double ?: return@mapNotNull null
        PriceSlot(
            startMs = start,
            durationMs = s["durationMs"]?.double ?: 3_600_000.0,
            spotMinor = s["spotMinor"]?.double ?: 0.0,
            totalMinor = s["totalMinor"]?.double ?: s["spotMinor"]?.double ?: 0.0,
        )
    },
    stale = c["stale"]?.bool ?: false,
    vatPermille = c["vatPermille"]?.int32,
)

// The box's own API

/** An HTTP method the session carries. */
public enum class ApiMethod(
    /** The name on the wire. */
    public val raw: String,
) {
    GET("GET"),
    HEAD("HEAD"),
    POST("POST"),
    PUT("PUT"),
    PATCH("PATCH"),
    DELETE("DELETE"),
}

/**
 * A request against the box's own HTTP API, carried in the session.
 *
 * There is no headers field, deliberately: the caller's identity rides on
 * the request context inside the box, put there by the session that
 * authenticated it, so no byte this app sends becomes a claim about who is
 * asking. The query is parsed, never a raw string.
 */
public class ApiRequest(
    public val method: ApiMethod,
    public val path: String,
    public val query: Map<String, String> = emptyMap(),
    body: ByteArray? = null,
    public val stepUp: Boolean = false,
) {
    private val bodyBytes: ByteArray? = body?.copyOf()

    /** The body; a copy. */
    public val body: ByteArray? get() = bodyBytes?.copyOf()

    /** The request as the session sends it. Keys in the web app's order. */
    public val cbor: Cbor
        get() = Cbor.map(
            buildList {
                add("maxBytes" to Cbor.int(MAX_BYTES))
                add("method" to Cbor.Text(method.raw))
                add("path" to Cbor.Text(path))
                if (query.isNotEmpty()) add("query" to Cbor.map(query.entries.sortedBy { it.key }.map { it.key to Cbor.Text(it.value) }))
                if (bodyBytes != null) add("body" to Cbor.Bytes(bodyBytes))
                if (stepUp) add("stepUp" to Cbor.Bool(true))
            },
        )

    override fun equals(other: Any?): Boolean = other is ApiRequest && method == other.method && path == other.path &&
        query == other.query && stepUp == other.stepUp && bodyBytes.contentEquals(other.bodyBytes)

    override fun hashCode(): Int = listOf(method, path, query, stepUp, bodyBytes?.contentHashCode()).hashCode()

    override fun toString(): String = "ApiRequest(method=$method, path=$path, query=$query, body=${bodyBytes?.size} bytes, stepUp=$stepUp)"

    public companion object {
        /** The most an answer may carry. `Session.apiMaxBytes` reads it. */
        public const val MAX_BYTES: Int = 8 * 1024 * 1024
    }
}

/** The box's answer to an [ApiRequest]. */
public class ApiResponse(
    public val status: Int,
    public val headers: Map<String, String>,
    body: ByteArray,
) {
    private val bodyBytes: ByteArray = body.copyOf()

    /** The body; a copy. */
    public val body: ByteArray get() = bodyBytes.copyOf()

    override fun equals(other: Any?): Boolean =
        other is ApiResponse && status == other.status && headers == other.headers && bodyBytes.contentEquals(other.bodyBytes)

    override fun hashCode(): Int = listOf(status, headers, bodyBytes.contentHashCode()).hashCode()

    override fun toString(): String = "ApiResponse(status=$status, headers=$headers, body=${bodyBytes.size} bytes)"
}

// Commands

/** A condition the box checks against fresh state before it runs a command. */
public data class Guard(
    val fid: Int,
    val op: String,
    val value: Double,
)

/** How a command ended. */
public data class CmdResult(
    val cmdId: String,
    val state: State,
    /** Present when the driver read the value back. The real proof. */
    val observedValue: Double? = null,
    val errorCode: String? = null,
    val errorArgs: Map<String, Cbor> = emptyMap(),
    /**
     * After a car op: the car as the box holds it now, in brief
     * (docs/cars.md, Ops). Absent from a session whose frames are too small
     * for it.
     */
    val car: Car? = null,
    /** After `session.car.set`: the charger's car as the box holds it now. */
    val charger: ChargerCar? = null,
) {
    /** A command's end state. */
    public enum class State(
        /** The name on the wire. */
        public val raw: String,
    ) {
        APPLIED("applied"),
        REJECTED("rejected"),
        EXPIRED("expired"),
        SUPERSEDED("superseded"),
        UNCONFIRMED("unconfirmed"),
        ;

        public companion object {
            /** The state named [raw], or null. */
            public fun of(raw: String): State? = entries.firstOrNull { it.raw == raw }
        }
    }

    public companion object {
        /** `cmd.result` from the wire. A state this build does not know reads as rejected. */
        public fun from(c: Cbor): CmdResult = CmdResult(
            cmdId = c["cmdId"]?.string ?: "",
            state = c["state"]?.string?.let { State.of(it) } ?: State.REJECTED,
            observedValue = c["observed"]?.get("value")?.double,
            errorCode = c["error"]?.get("code")?.string,
            errorArgs = c["error"]?.get("args")?.textMap ?: emptyMap(),
            car = c["car"]?.let { Car.fromCbor(it) },
            charger = c["charger"]?.let { ChargerCar.fromCbor(it) },
        )
    }
}

// Errors and teardown

/** An error the box sends. */
public data class ErrorMsg(
    val code: String,
    val retryable: Boolean = Contract.isRetryable(code),
    val retryAfterMs: Double? = null,
    val args: Map<String, Cbor> = emptyMap(),
) {
    public companion object {
        /** `error` from the wire. Without the box's word, the registry says whether to retry. */
        public fun from(c: Cbor): ErrorMsg {
            val code = c["code"]?.string ?: "E_UNKNOWN"
            return ErrorMsg(
                code = code,
                retryable = c["retryable"]?.bool ?: Contract.isRetryable(code),
                retryAfterMs = c["retryAfterMs"]?.double,
                args = c["args"]?.textMap ?: emptyMap(),
            )
        }
    }
}

/** Why the box ended a session. */
public enum class TerminateReason(
    /** The name on the wire. */
    public val raw: String,
) {
    REVOKED("revoked"),
    EPOCH_CHANGED("epoch_changed"),
    BOX_SHUTDOWN("box_shutdown"),
    SUPERSEDED("superseded"),
    ;

    public companion object {
        /** The reason named [raw], or null. */
        public fun of(raw: String): TerminateReason? = entries.firstOrNull { it.raw == raw }
    }
}
