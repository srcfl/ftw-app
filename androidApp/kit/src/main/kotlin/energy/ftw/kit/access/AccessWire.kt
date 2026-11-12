package energy.ftw.kit.access

import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.hex

/**
 * The agent messages on the app session (docs/agents.md in srcfl/ftw,
 * Messages), in the shapes `go/protocol/agents.go` gives them. Every
 * request gets `agent.ok` with its id, or an `error` with that id.
 *
 * Left out against iPhone: the `Codable` forms of [Caps], [Principal] and
 * [AgentRow], which only the access model's kept file reads (step A7).
 */
public object AccessWire {
    public const val MSG_KEY_SET: String = Approval.KEY_SET
    public const val MSG_ADD: String = Approval.ADD
    public const val MSG_WIDEN: String = Approval.WIDEN
    public const val MSG_CONFIRM: String = Approval.CONFIRM
    public const val MSG_REVOKE: String = "agent.revoke"
    public const val MSG_LIST: String = "agent.list"
    public const val MSG_AUDIT: String = "audit.get"
    public const val MSG_OK: String = "agent.ok"

    public const val ROLE_AGENT: String = Contract.ROLE_AGENT
    public const val ROLE_SUPPORT: String = Contract.ROLE_SUPPORT
    public const val ROLE_RELEASE: String = Contract.ROLE_RELEASE

    /**
     * The one client a support offer may come from: the support tooling's
     * client at FTW Cloud.
     */
    public const val SUPPORT_CLIENT_ID: String = "https://cloud.ftw.energy/clients/sourceful-support"

    /** The longest grant each role may have, in ms. */
    public fun longestMs(role: String): Long = when (role) {
        ROLE_SUPPORT -> 14 * 86_400_000L
        ROLE_RELEASE -> 90 * 86_400_000L
        else -> 365 * 86_400_000L
    }

    /**
     * The longest grant a box takes when its `agent.list` names none.
     * Boxes before `longestMs` took 30 days for an assistant and refuse
     * more, so the app offers them no more (docs/agents.md in srcfl/ftw,
     * Mixed versions).
     */
    public fun unstatedLongestMs(role: String): Long = when (role) {
        ROLE_SUPPORT, ROLE_RELEASE -> longestMs(role)
        else -> 30 * 86_400_000L
    }

    /** The scopes an owner ticks "control" to add. */
    public const val SCOPE_SETUP: String = "ftw.setup.write"
    public const val SCOPE_HOLD: String = "ftw.dispatch.hold"
    public const val SCOPE_REQUEST: String = "ftw.goals.request"
    public val CONTROL_SCOPES: Set<String> = setOf(SCOPE_HOLD, SCOPE_REQUEST)

    /** The box's own limits on caps. */
    public val HOLD_S_RANGE: ULongRange = 60uL..1_800uL
    public val MAX_W_RANGE: ULongRange = 1uL..100_000uL
    public const val PER_MIN_DEFAULT: ULong = 6uL
}

public data class Caps(
    val holdS: ULong = 0uL,
    val maxW: ULong = 0uL,
    val perMin: ULong = 0uL,
) {
    internal constructor(c: Cbor?) : this(c?.get("holdS")?.uint ?: 0uL, c?.get("maxW")?.uint ?: 0uL, c?.get("perMin")?.uint ?: 0uL)

    internal val cbor: Cbor get() = Cbor.map("holdS" to Cbor.Unsigned(holdS), "maxW" to Cbor.Unsigned(maxW), "perMin" to Cbor.Unsigned(perMin))

    /** `[holdS, maxW, perMin]`, as the signature carries them. */
    internal val array: Cbor get() = Cbor.Array(listOf(Cbor.Unsigned(holdS), Cbor.Unsigned(maxW), Cbor.Unsigned(perMin)))
}

public data class Principal(
    val client: String = "",
    val clientId: String = "",
    val ticket: String = "",
) {
    internal constructor(c: Cbor?) : this(c?.get("client")?.string ?: "", c?.get("clientId")?.string ?: "", c?.get("ticket")?.string ?: "")

    internal val cbor: Cbor get() = Cbor.map("client" to Cbor.Text(client), "clientId" to Cbor.Text(clientId), "ticket" to Cbor.Text(ticket))

    /** Leaves out the ticket, as the offer's own text does. */
    override fun toString(): String = "Principal(client=$client, clientId=$clientId)"
}

/** `agent.add`: an owner grants access. */
public class AgentAdd(
    key: ByteArray,
    public val role: String,
    scopes: List<String>,
    ops: List<String>,
    public val caps: Caps,
    public val expiresAtMs: Long,
    public val principal: Principal,
    public val atMs: Long,
    sig: ByteArray = ByteArray(0),
) {
    private val keyBytes = key.copyOf()
    private val sigBytes = sig.copyOf()

    /** A copy. */
    public val key: ByteArray get() = keyBytes.copyOf()
    public val scopes: List<String> = scopes.toList()
    public val ops: List<String> = ops.toList()

    /** A copy; empty until signed. */
    public val sig: ByteArray get() = sigBytes.copyOf()

    public fun copy(
        key: ByteArray = keyBytes,
        role: String = this.role,
        scopes: List<String> = this.scopes,
        ops: List<String> = this.ops,
        caps: Caps = this.caps,
        expiresAtMs: Long = this.expiresAtMs,
        principal: Principal = this.principal,
        atMs: Long = this.atMs,
        sig: ByteArray = sigBytes,
    ): AgentAdd = AgentAdd(key, role, scopes, ops, caps, expiresAtMs, principal, atMs, sig)

    /** The same grant with its signature. */
    public fun withSig(sig: ByteArray): AgentAdd = copy(sig = sig)

    public val cbor: Cbor
        get() = Cbor.map(
            "key" to Cbor.Bytes(keyBytes), "role" to Cbor.Text(role),
            "scopes" to Cbor.Array(scopes.map { Cbor.Text(it) }), "ops" to Cbor.Array(ops.map { Cbor.Text(it) }),
            "caps" to caps.cbor, "expiresAtMs" to Cbor.int(expiresAtMs), "principal" to principal.cbor,
            "atMs" to Cbor.int(atMs), "sig" to Cbor.Bytes(sigBytes),
        ).deterministic

    override fun equals(other: Any?): Boolean =
        other is AgentAdd && keyBytes.contentEquals(other.keyBytes) && role == other.role && scopes == other.scopes &&
            ops == other.ops && caps == other.caps && expiresAtMs == other.expiresAtMs && principal == other.principal &&
            atMs == other.atMs && sigBytes.contentEquals(other.sigBytes)

    override fun hashCode(): Int = listOf(keyBytes.contentHashCode(), role, scopes, ops, caps, expiresAtMs, principal, atMs).hashCode()

    override fun toString(): String = "AgentAdd(role=$role, scopes=$scopes, ops=$ops, expiresAtMs=$expiresAtMs, principal=$principal)"
}

/**
 * `agent.widen`: the whole new grant for a row, signed. Any change but a
 * revoke is one, narrowing included.
 */
public class AgentWiden(
    public val id: String,
    public val epoch: ULong,
    scopes: List<String>,
    ops: List<String>,
    public val caps: Caps,
    public val expiresAtMs: Long,
    public val atMs: Long,
    sig: ByteArray = ByteArray(0),
) {
    private val sigBytes = sig.copyOf()
    public val scopes: List<String> = scopes.toList()
    public val ops: List<String> = ops.toList()

    /** A copy; empty until signed. */
    public val sig: ByteArray get() = sigBytes.copyOf()

    public fun copy(
        id: String = this.id,
        epoch: ULong = this.epoch,
        scopes: List<String> = this.scopes,
        ops: List<String> = this.ops,
        caps: Caps = this.caps,
        expiresAtMs: Long = this.expiresAtMs,
        atMs: Long = this.atMs,
        sig: ByteArray = sigBytes,
    ): AgentWiden = AgentWiden(id, epoch, scopes, ops, caps, expiresAtMs, atMs, sig)

    /** The same change with its signature. */
    public fun withSig(sig: ByteArray): AgentWiden = copy(sig = sig)

    public val cbor: Cbor
        get() = Cbor.map(
            "id" to Cbor.Text(id), "epoch" to Cbor.Unsigned(epoch),
            "scopes" to Cbor.Array(scopes.map { Cbor.Text(it) }), "ops" to Cbor.Array(ops.map { Cbor.Text(it) }),
            "caps" to caps.cbor, "expiresAtMs" to Cbor.int(expiresAtMs), "atMs" to Cbor.int(atMs), "sig" to Cbor.Bytes(sigBytes),
        ).deterministic

    override fun equals(other: Any?): Boolean =
        other is AgentWiden && id == other.id && epoch == other.epoch && scopes == other.scopes && ops == other.ops &&
            caps == other.caps && expiresAtMs == other.expiresAtMs && atMs == other.atMs && sigBytes.contentEquals(other.sigBytes)

    override fun hashCode(): Int = listOf(id, epoch, scopes, ops, caps, expiresAtMs, atMs).hashCode()

    override fun toString(): String = "AgentWiden(id=$id, epoch=$epoch, scopes=$scopes, ops=$ops, expiresAtMs=$expiresAtMs)"
}

/** One agent grant as the box holds it. */
public class AgentRow(
    public val id: String,
    key: ByteArray,
    public val role: String,
    scopes: List<String>,
    ops: List<String>,
    public val caps: Caps,
    public val expiresAtMs: Long,
    public val principal: Principal,
    /** `app:<deviceId>` or `lan`. */
    public val approvedBy: String = "",
    public val addedAtMs: Long = 0,
    /** 0 when it has never called. */
    public val lastSeenMs: Long = 0,
    public val epoch: ULong = 1uL,
) {
    private val keyBytes = key.copyOf()

    /** A copy. */
    public val key: ByteArray get() = keyBytes.copyOf()
    public val scopes: List<String> = scopes.toList()
    public val ops: List<String> = ops.toList()

    public val isSupport: Boolean get() = role == AccessWire.ROLE_SUPPORT

    /** Holds a charger or asks for a durable change. */
    public val hasControl: Boolean get() = scopes.any { it in AccessWire.CONTROL_SCOPES }

    public fun copy(
        id: String = this.id,
        key: ByteArray = keyBytes,
        role: String = this.role,
        scopes: List<String> = this.scopes,
        ops: List<String> = this.ops,
        caps: Caps = this.caps,
        expiresAtMs: Long = this.expiresAtMs,
        principal: Principal = this.principal,
        approvedBy: String = this.approvedBy,
        addedAtMs: Long = this.addedAtMs,
        lastSeenMs: Long = this.lastSeenMs,
        epoch: ULong = this.epoch,
    ): AgentRow = AgentRow(id, key, role, scopes, ops, caps, expiresAtMs, principal, approvedBy, addedAtMs, lastSeenMs, epoch)

    override fun equals(other: Any?): Boolean =
        other is AgentRow && id == other.id && keyBytes.contentEquals(other.keyBytes) && role == other.role &&
            scopes == other.scopes && ops == other.ops && caps == other.caps && expiresAtMs == other.expiresAtMs &&
            principal == other.principal && approvedBy == other.approvedBy && addedAtMs == other.addedAtMs &&
            lastSeenMs == other.lastSeenMs && epoch == other.epoch

    override fun hashCode(): Int = listOf(id, keyBytes.contentHashCode(), role, scopes, ops, caps, expiresAtMs, epoch).hashCode()

    override fun toString(): String = "AgentRow(id=$id, key=${keyBytes.hex}, role=$role, scopes=$scopes, ops=$ops, expiresAtMs=$expiresAtMs, epoch=$epoch)"

    public companion object {
        /** A row from the box, or null without an id and a key. */
        internal fun decode(c: Cbor): AgentRow? {
            val id = c["id"]?.string ?: return null
            val key = c["key"]?.byteString ?: return null
            return AgentRow(
                id = id, key = key, role = c["role"]?.string ?: "", scopes = c["scopes"]?.stringArray ?: emptyList(),
                ops = c["ops"]?.stringArray ?: emptyList(), caps = Caps(c["caps"]), expiresAtMs = c["expiresAtMs"]?.int64 ?: 0,
                principal = Principal(c["principal"]), approvedBy = c["approvedBy"]?.string ?: "",
                addedAtMs = c["addedAtMs"]?.int64 ?: 0, lastSeenMs = c["lastSeenMs"]?.int64 ?: 0, epoch = c["epoch"]?.uint ?: 0uL,
            )
        }
    }
}

/** A durable change an agent asked for, waiting for an owner. */
public data class AgentRequest(
    val reqId: String,
    val agent: String,
    val op: String,
    /**
     * As the box sent them: the hash of exactly these is what approving
     * signs.
     */
    val args: Cbor,
    /** The agent's own words, never the box's. */
    val why: String,
    val atMs: Long,
    val expiresAtMs: Long,
    /** pending, approved, declined or expired. */
    val state: String,
) {
    val id: String get() = reqId
    val pending: Boolean get() = state == "pending"

    public companion object {
        /** A request from the box, or null without its id, agent and op. */
        internal fun decode(c: Cbor): AgentRequest? {
            val reqId = c["reqId"]?.string ?: return null
            val agent = c["agent"]?.string ?: return null
            val op = c["op"]?.string ?: return null
            return AgentRequest(
                reqId, agent, op, c["args"] ?: Cbor.EMPTY_MAP, c["why"]?.string ?: "",
                c["atMs"]?.int64 ?: 0, c["expiresAtMs"]?.int64 ?: 0, c["state"]?.string ?: "",
            )
        }
    }
}

/** An owner phone that can approve, by its device id. */
public data class ApprovalKeyInfo(
    val deviceId: String,
    val setAtMs: Long,
) {
    public companion object {
        internal fun decode(c: Cbor): ApprovalKeyInfo? {
            val d = c["deviceId"]?.string ?: return null
            return ApprovalKeyInfo(d, c["setAtMs"]?.int64 ?: 0)
        }
    }
}

/** `agent.list` to an owner: every row on the box. */
public data class AgentList(
    val agents: List<AgentRow> = emptyList(),
    val requests: List<AgentRequest> = emptyList(),
    val keys: List<ApprovalKeyInfo> = emptyList(),
    /**
     * The longest grant the box takes for each role, in ms. Empty from a
     * box before `longestMs`.
     */
    val longestMs: Map<String, Long> = emptyMap(),
) {
    public companion object {
        internal fun decode(c: Cbor): AgentList {
            val longest = LinkedHashMap<String, Long>()
            for (e in c["longestMs"]?.entries ?: emptyList()) {
                val role = e.key.string ?: continue
                val ms = e.value.int64 ?: continue
                if (ms > 0) longest[role] = ms
            }
            return AgentList(
                agents = (c["agents"]?.array ?: emptyList()).mapNotNull { AgentRow.decode(it) },
                requests = (c["requests"]?.array ?: emptyList()).mapNotNull { AgentRequest.decode(it) },
                keys = (c["keys"]?.array ?: emptyList()).mapNotNull { ApprovalKeyInfo.decode(it) },
                longestMs = longest,
            )
        }
    }
}

/** One line of the box's audit log. */
public data class AuditRow(
    val seq: ULong,
    val atMs: Long,
    /** `agent:<id>`, `app:<id>`, `lan:<address>` or `box`. */
    val actor: String,
    val role: String = "",
    val principal: String = "",
    /**
     * Who made a support call, as FTW Cloud named them: `staff:<id>` or
     * `bot:<name>`. The box cannot check it.
     */
    val by: String = "",
    val what: String,
    val target: String = "",
    /** `ok` or an error code. */
    val result: String = "ok",
    /** Folded reads and refusals: how many of `what` in that minute. */
    val count: ULong = 0uL,
) {
    val id: ULong get() = seq

    public companion object {
        internal fun decode(c: Cbor): AuditRow? {
            val seq = c["seq"]?.uint ?: return null
            return AuditRow(
                seq = seq, atMs = c["atMs"]?.int64 ?: 0, actor = c["actor"]?.string ?: "", role = c["role"]?.string ?: "",
                principal = c["principal"]?.string ?: "", by = c["by"]?.string ?: "", what = c["what"]?.string ?: "",
                target = c["target"]?.string ?: "", result = c["result"]?.string ?: "", count = c["count"]?.uint ?: 0uL,
            )
        }
    }
}

public data class AuditPage(
    val rows: List<AuditRow>,
    val more: Boolean,
) {
    public companion object {
        internal fun decode(c: Cbor): AuditPage = AuditPage(
            rows = (c["rows"]?.array ?: emptyList()).mapNotNull { AuditRow.decode(it) },
            more = c["more"]?.bool ?: false,
        )
    }
}

/** A non-negative integer, and nothing else. */
internal val Cbor.uint: ULong? get() = (this as? Cbor.Unsigned)?.value
