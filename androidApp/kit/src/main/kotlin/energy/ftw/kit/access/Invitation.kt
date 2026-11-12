package energy.ftw.kit.access

import energy.ftw.kit.Caps
import energy.ftw.kit.Grant
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.concat
import energy.ftw.wire.support.randomBytes

/** The owner-made invitation codes for one agent (docs/agents.md in srcfl/ftw). */
public object InvitationWire {
    public const val CREATE: String = "agent.invite.create"
    public const val LIST: String = "agent.invite.list"
    public const val CANCEL: String = "agent.invite.cancel"

    /** What the box keeps of the secret: SHA-256 over the tag, the home, a zero byte and the secret. */
    public fun hash(home: String, secret: ByteArray): ByteArray =
        Primitives.sha256(concat("ftw.agent.invite.v1\u0000".encodeToByteArray(), home.encodeToByteArray(), byteArrayOf(0), secret))

    /** The code an agent redeems: base64url of the deterministic CBOR of the home, the box and the secret. */
    public fun code(home: String, box: ByteArray, secret: ByteArray): String = Base64url.encode(
        encodeDeterministic(
            Cbor.map("v" to Cbor.Unsigned(1uL), "home" to Cbor.Text(home), "box" to Cbor.Bytes(box), "secret" to Cbor.Bytes(secret)),
        ),
    )
}

/**
 * `agent.invite.create`: the owner's signed request for one invitation.
 * Its grant stays internal until `Grant` is ported (see StandIns.kt).
 */
public class InvitationCreate internal constructor(
    public val id: String,
    public val home: String,
    public val label: String,
    hash: ByteArray,
    internal val grant: Grant,
    public val claimUntilMs: Long,
    public val expiresAtMs: Long,
    public val atMs: Long,
    sig: ByteArray = ByteArray(0),
) {
    private val hashBytes = hash.copyOf()
    private val sigBytes = sig.copyOf()

    /** A copy. */
    public val hash: ByteArray get() = hashBytes.copyOf()

    /** A copy; empty until signed. */
    public val sig: ByteArray get() = sigBytes.copyOf()

    internal fun copy(
        label: String = this.label,
        claimUntilMs: Long = this.claimUntilMs,
        expiresAtMs: Long = this.expiresAtMs,
        atMs: Long = this.atMs,
        sig: ByteArray = sigBytes,
    ): InvitationCreate = InvitationCreate(id, home, label, hashBytes, grant, claimUntilMs, expiresAtMs, atMs, sig)

    /** The same request with its signature. */
    public fun withSig(sig: ByteArray): InvitationCreate = copy(sig = sig)

    /** What the owner's approval key signs. Throws [Approval.Unsorted] for an unsorted list. */
    public fun signedBytes(f: SignedFor): ByteArray = Approval.bytes(
        InvitationWire.CREATE, f, atMs,
        listOf(
            Cbor.Text(home), Cbor.Text(id), Cbor.Bytes(hashBytes), Cbor.Text(label),
            Approval.sortedList(grant.scopes), Approval.sortedList(grant.ops), grant.caps.array,
            Cbor.int(claimUntilMs), Cbor.int(expiresAtMs),
        ),
    )

    /** The request as it goes to the box, deterministic. */
    public val cbor: Cbor
        get() = Cbor.map(
            "id" to Cbor.Text(id), "home" to Cbor.Text(home), "hash" to Cbor.Bytes(hashBytes), "label" to Cbor.Text(label),
            "scopes" to Cbor.Array(grant.scopes.map { Cbor.Text(it) }),
            "ops" to Cbor.Array(grant.ops.map { Cbor.Text(it) }), "caps" to grant.caps.cbor,
            "claimUntilMs" to Cbor.int(claimUntilMs), "expiresAtMs" to Cbor.int(expiresAtMs),
            "atMs" to Cbor.int(atMs), "sig" to Cbor.Bytes(sigBytes),
        ).deterministic

    override fun equals(other: Any?): Boolean =
        other is InvitationCreate && id == other.id && home == other.home && label == other.label &&
            hashBytes.contentEquals(other.hashBytes) && grant == other.grant && claimUntilMs == other.claimUntilMs &&
            expiresAtMs == other.expiresAtMs && atMs == other.atMs && sigBytes.contentEquals(other.sigBytes)

    override fun hashCode(): Int = listOf(id, home, label, hashBytes.contentHashCode(), grant, claimUntilMs, expiresAtMs, atMs).hashCode()

    override fun toString(): String = "InvitationCreate(id=$id, home=$home, label=$label)"

    public companion object {
        /** The request as a box echoes it, or null when a required field is missing. */
        public fun decode(c: Cbor): InvitationCreate? {
            val id = c["id"]?.string ?: return null
            val home = c["home"]?.string ?: return null
            val hash = c["hash"]?.byteString ?: return null
            val claim = c["claimUntilMs"]?.int64 ?: return null
            val end = c["expiresAtMs"]?.int64 ?: return null
            val at = c["atMs"]?.int64 ?: return null
            return InvitationCreate(
                id, home, c["label"]?.string ?: "", hash,
                Grant(c["scopes"]?.stringArray ?: emptyList(), c["ops"]?.stringArray ?: emptyList(), Caps(c["caps"]), end - at),
                claim, end, at, c["sig"]?.byteString ?: ByteArray(0),
            )
        }
    }
}

/** One invitation as the box lists it. */
public class AgentInvitation private constructor(
    public val id: String,
    public val home: String,
    public val label: String,
    public val state: String,
    public val agentID: String,
    public val client: String,
    box: ByteArray,
    public val scopes: List<String>,
    public val ops: List<String>,
    public val claimUntilMs: Long,
    public val expiresAtMs: Long,
    public val clockUnavailable: Boolean,
) {
    private val boxBytes = box.copyOf()

    /** The box's 32-byte key; a copy. */
    public val box: ByteArray get() = boxBytes.copyOf()

    override fun equals(other: Any?): Boolean =
        other is AgentInvitation && id == other.id && home == other.home && label == other.label && state == other.state &&
            agentID == other.agentID && client == other.client && boxBytes.contentEquals(other.boxBytes) &&
            scopes == other.scopes && ops == other.ops && claimUntilMs == other.claimUntilMs &&
            expiresAtMs == other.expiresAtMs && clockUnavailable == other.clockUnavailable

    override fun hashCode(): Int = listOf(id, home, state, claimUntilMs, expiresAtMs).hashCode()

    override fun toString(): String = "AgentInvitation(id=$id, state=$state)"

    public companion object {
        /** The row, or null when a required field is missing or the box key is not 32 bytes. */
        public fun decode(c: Cbor): AgentInvitation? {
            val id = c["id"]?.string ?: return null
            val home = c["home"]?.string ?: return null
            val box = c["box"]?.byteString?.takeIf { it.size == 32 } ?: return null
            val state = c["state"]?.string ?: return null
            val claim = c["claimUntilMs"]?.int64 ?: return null
            val end = c["expiresAtMs"]?.int64 ?: return null
            return AgentInvitation(
                id, home, c["label"]?.string ?: "", state, c["agentId"]?.string ?: "", c["client"]?.string ?: "", box,
                c["scopes"]?.stringArray ?: emptyList(), c["ops"]?.stringArray ?: emptyList(), claim, end,
                c["clockUnavailable"]?.bool ?: false,
            )
        }
    }
}

/**
 * Only memory holds the code and the exact signed request. A lost reply
 * never makes a new timestamp, id, signature or secret behind the owner's
 * back. Swift's is `@Observable`; whoever shows it on Android observes it.
 * Use it from one thread.
 */
public class InvitationDraft(
    secret: ByteArray? = null,
    id: String? = null,
) {
    private val secretBytes = secret?.copyOf() ?: randomBytes(32)

    /** A copy of the 32-byte secret. */
    public val secret: ByteArray get() = secretBytes.copyOf()
    public val id: String = id ?: Base64url.encode(randomBytes(16))

    public var request: InvitationCreate? = null
    public var receipt: AgentInvitation? = null
    public var alias: InvitationAlias? = null

    /** The short code to share, while the box holds the invitation as pending. */
    public val code: String?
        get() {
            val receipt = receipt ?: return null
            if (receipt.state != "pending") return null
            return alias?.code
        }
}
