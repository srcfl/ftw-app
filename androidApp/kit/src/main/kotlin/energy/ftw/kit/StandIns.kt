package energy.ftw.kit

import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.deterministic
import energy.ftw.wire.protocol.Cbor

// Stand-ins for Swift types this port needs but that are not ported yet.
// Each is the smallest internal piece the ported files use, named after
// the Swift type it stands for. When the real port lands, delete the
// stand-in and point the callers at it; nothing here is public.

/**
 * Stands for `AboutWords` (FTWKit/Identity/AboutWords.swift): English or
 * Swedish by the English key. Only PhoneRemoval's three sentences are
 * here. Swift reads the language from a task-local set from the phone's
 * preference; here the caller passes it.
 */
internal object AboutWords {
    enum class Language { EN, SV }

    fun text(en: String, language: Language): String = if (language == Language.SV) sv[en] ?: en else en

    /** `%@` in order, replaced with ready text. */
    fun format(en: String, language: Language, vararg args: String): String {
        var out = text(en, language)
        for (arg in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.substring(0, at) + arg + out.substring(at + 2)
        }
        return out
    }

    private val sv = mapOf(
        "Open your box's local dashboard while on your home network." to "Öppna boxens lokala sida medan du är på hemnätverket.",
        "Go to Settings → FTW app." to "Gå till Settings → FTW app.",
        "Choose Remove next to %@." to "Välj Remove bredvid %@.",
    )
}

/**
 * Stands for `AppWords.text` (FTWKit/Format/EV.swift). English only: the
 * Swedish table and the language come with the port of AppWords.
 */
internal object AppWords {
    fun text(en: String): String = en
}

/**
 * Stands for `NodeWords.text` (FTWKit/State/NodeWords.swift). English
 * only, as [AppWords].
 */
internal object NodeWords {
    fun text(en: String): String = en
}

/**
 * Stands for the parts of `AccessWire` (FTWKit/Access/AccessWire.swift)
 * that Offer.swift reads. The roles and scopes are names in
 * `protocol/registry.yaml`; the real port takes them from the wire's
 * `Contract`, which is being ported beside this.
 */
internal object AccessWire {
    const val ROLE_AGENT = "agent"
    const val ROLE_SUPPORT = "support"
    const val ROLE_RELEASE = "release"

    /** The one client a support offer may come from. */
    const val SUPPORT_CLIENT_ID = "https://cloud.ftw.energy/clients/sourceful-support"

    const val SCOPE_HOLD = "ftw.dispatch.hold"
    const val SCOPE_REQUEST = "ftw.goals.request"
    val controlScopes: Set<String> = setOf(SCOPE_HOLD, SCOPE_REQUEST)
}

/** Stands for `CBOR.uint` (AccessWire.swift): a non-negative integer, and nothing else. */
internal val Cbor.uint: ULong? get() = (this as? Cbor.Unsigned)?.value

/** Stands for `Caps` (AccessWire.swift). */
internal data class Caps(val holdS: ULong = 0uL, val maxW: ULong = 0uL, val perMin: ULong = 0uL) {
    constructor(c: Cbor?) : this(c?.get("holdS")?.uint ?: 0uL, c?.get("maxW")?.uint ?: 0uL, c?.get("perMin")?.uint ?: 0uL)

    val cbor: Cbor get() = Cbor.map("holdS" to Cbor.Unsigned(holdS), "maxW" to Cbor.Unsigned(maxW), "perMin" to Cbor.Unsigned(perMin))

    /** `[holdS, maxW, perMin]`, as the signature carries them. */
    val array: Cbor get() = Cbor.Array(listOf(Cbor.Unsigned(holdS), Cbor.Unsigned(maxW), Cbor.Unsigned(perMin)))
}

/** Stands for `Principal` (AccessWire.swift). */
internal data class Principal(val client: String = "", val clientId: String = "", val ticket: String = "") {
    constructor(c: Cbor?) : this(c?.get("client")?.string ?: "", c?.get("clientId")?.string ?: "", c?.get("ticket")?.string ?: "")

    val cbor: Cbor get() = Cbor.map("client" to Cbor.Text(client), "clientId" to Cbor.Text(clientId), "ticket" to Cbor.Text(ticket))
}

/** Stands for `AgentAdd` (AccessWire.swift): `agent.add`, an owner grants access. */
internal class AgentAdd(
    val key: ByteArray,
    val role: String,
    val scopes: List<String>,
    val ops: List<String>,
    val caps: Caps,
    val expiresAtMs: Long,
    val principal: Principal,
    val atMs: Long,
    val sig: ByteArray = ByteArray(0),
) {
    fun withSig(sig: ByteArray): AgentAdd = AgentAdd(key, role, scopes, ops, caps, expiresAtMs, principal, atMs, sig)

    val cbor: Cbor
        get() = Cbor.map(
            "key" to Cbor.Bytes(key), "role" to Cbor.Text(role),
            "scopes" to Cbor.Array(scopes.map { Cbor.Text(it) }), "ops" to Cbor.Array(ops.map { Cbor.Text(it) }),
            "caps" to caps.cbor, "expiresAtMs" to Cbor.int(expiresAtMs), "principal" to principal.cbor,
            "atMs" to Cbor.int(atMs), "sig" to Cbor.Bytes(sig),
        ).deterministic
}

/** Stands for `AgentWiden` (AccessWire.swift): `agent.widen`, a row's whole new grant. */
internal class AgentWiden(
    val id: String,
    val epoch: ULong,
    val scopes: List<String>,
    val ops: List<String>,
    val caps: Caps,
    val expiresAtMs: Long,
    val atMs: Long,
)

/** Stands for `AgentRequest` (AccessWire.swift): a durable change an agent asked for. */
internal class AgentRequest(
    val reqId: String,
    val agent: String,
    val op: String,
    /** As the box sent them: the hash of exactly these is what approving signs. */
    val args: Cbor,
) {
    companion object {
        fun decode(c: Cbor): AgentRequest? {
            val reqId = c["reqId"]?.string ?: return null
            val agent = c["agent"]?.string ?: return null
            val op = c["op"]?.string ?: return null
            return AgentRequest(reqId, agent, op, c["args"] ?: Cbor.EMPTY_MAP)
        }
    }
}

/**
 * Stands for `Grant` (FTWKit/Access/AccessModel.swift): what the owner
 * grants. Its scopes and ops are kept sorted as Go sorts them, with no
 * repeats, as Swift's init keeps them.
 */
internal class Grant(scopes: List<String>, ops: List<String>, val caps: Caps, val lengthMs: Long) {
    val scopes: List<String> = Approval.sorted(scopes)
    val ops: List<String> = Approval.sorted(ops)

    override fun equals(other: Any?): Boolean =
        other is Grant && scopes == other.scopes && ops == other.ops && caps == other.caps && lengthMs == other.lengthMs

    override fun hashCode(): Int = listOf(scopes, ops, caps, lengthMs).hashCode()
}
