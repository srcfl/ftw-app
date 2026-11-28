package energy.ftw.demo

import energy.ftw.kit.HttpReply
import energy.ftw.kit.HttpSend
import energy.ftw.kit.access.AccessWire
import energy.ftw.kit.access.AgentAdd
import energy.ftw.kit.access.AgentRequest
import energy.ftw.kit.access.AgentRow
import energy.ftw.kit.access.AgentWiden
import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.AuditRow
import energy.ftw.kit.access.Caps
import energy.ftw.kit.access.GrantOffer
import energy.ftw.kit.access.InvitationCreate
import energy.ftw.kit.access.InvitationWire
import energy.ftw.kit.access.OfferKeys
import energy.ftw.kit.access.OfferLookup
import energy.ftw.kit.access.Principal
import energy.ftw.kit.access.SignedFor
import energy.ftw.kit.access.SignedOffer
import energy.ftw.kit.access.SoftwareSigner
import energy.ftw.kit.access.encodeDeterministic
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.hex
import energy.ftw.wire.support.randomBytes
import java.net.URI
import java.net.URLDecoder
import kotlin.math.abs
import kotlin.math.min

/**
 * The simulated box's agents (docs/agents.md in srcfl/ftw): an assistant,
 * a support grant for one ticket, a request waiting for the owner, and the
 * audit log behind them. It checks each approval signature as the box
 * does, over the bytes the box would build, with the key the phone
 * registered.
 *
 * It is not the box: it keeps nothing, runs no op and lets no one in. Its
 * offers are signed with a key made in this process, which only the demo
 * pins, so a demo offer reaches the simulated box and nothing else.
 *
 * Left out against iPhone: `SimulatedKeyring` and `SimulatedDesk`, which
 * implement the access model's `ApprovalKeyring`, `ApprovalUnlock` and
 * `SupportDesk` (step A7).
 */
public class SimulatedAccess internal constructor(internal val nowMs: () -> Double) {
    public var rows: List<AgentRow> = emptyList()
        private set
    public var requests: List<AgentRequest> = emptyList()
        private set

    /** deviceId → registered approval key. */
    private val keyMap = LinkedHashMap<String, ByteArray>()

    /** deviceId → registered approval key; copies. */
    public val keys: Map<String, ByteArray> get() = keyMap.mapValues { it.value.copyOf() }
    public var audit: List<AuditRow> = emptyList()
        private set

    /**
     * The longest grant this box takes for each role, as its `agent.list`
     * says. Null is a box from before `longestMs`: it says nothing and takes
     * 30 days for an assistant.
     */
    public var longestMs: Map<String, Long>? =
        listOf(Contract.ROLE_AGENT, Contract.ROLE_SUPPORT, Contract.ROLE_RELEASE).associateWith { AccessWire.longestMs(it) }
    private val invitations = LinkedHashMap<String, Cbor>()
    private val invitationRequests = LinkedHashMap<String, Cbor>()
    public var loseNextInvitationAnswer: Boolean = false

    /** The digests of every signed message seen, by hex. */
    private val seen = HashSet<String>()
    private var seq: ULong = 0uL

    internal val signedFor: SignedFor = demoFor

    /**
     * The simulated consent page's code lookup on this box's clock. On
     * iPhone, the static `SimulatedAccess.lookup`.
     */
    @DebugBuildOnly
    public val lookup: OfferLookup get() = lookup(nowMs)

    internal fun longest(role: String): Long = longestMs?.get(role) ?: AccessWire.unstatedLongestMs(role)

    /**
     * A lived-in home: Claude for a week, Sourceful on a ticket, and Claude
     * asking for a change of mode.
     */
    public fun seed() {
        val now = nowMs().toLong()
        val day = 86_400_000L
        rows = listOf(
            AgentRow(
                id = "q7Xn2vKd", key = ByteArray(32) { 0x11 }, role = Contract.ROLE_AGENT,
                scopes = listOf("ftw.goals.request", "ftw.health.read", "ftw.live.read", "ftw.plan.read"), ops = listOf("site.mode.set"),
                caps = Caps(perMin = 6uL), expiresAtMs = now + 23 * day,
                principal = Principal(client = "Claude", clientId = "https://claude.ai/oauth/mcp-oauth-client-metadata"),
                approvedBy = "app:${signedFor.deviceID}", addedAtMs = now - 7 * day, lastSeenMs = now - 12 * 60_000, epoch = 1uL,
            ),
            AgentRow(
                id = "Hs93LmQa", key = ByteArray(32) { 0x22 }, role = Contract.ROLE_SUPPORT,
                scopes = listOf("ftw.config.read", "ftw.diag.run", "ftw.health.read", "ftw.live.read", "ftw.logs.read"), ops = emptyList(),
                caps = Caps(perMin = 6uL), expiresAtMs = now + 5 * day,
                principal = Principal(client = "Sourceful support", clientId = AccessWire.SUPPORT_CLIENT_ID, ticket = "FTW-1042"),
                approvedBy = "app:${signedFor.deviceID}", addedAtMs = now - 2 * day, lastSeenMs = now - 3 * 3_600_000, epoch = 1uL,
            ),
        )
        requests = listOf(
            AgentRequest(
                reqId = "AAECAwQFBgcICQoLDA0ODw", agent = "q7Xn2vKd", op = "site.mode.set",
                args = Cbor.map("mode" to Cbor.Text("self_consumption")),
                why = "Tomorrow looks sunny and tonight's prices are flat, so the battery can wait for the sun.",
                atMs = now - 4 * 60_000, expiresAtMs = now - 4 * 60_000 + 12 * 3_600_000, state = "pending",
            ),
        )
        // Oldest first, so the newest row has the highest seq.
        val past = listOf(
            Past("app:${signedFor.deviceID}", "", "agent.add", 0uL),
            Past("agent:q7Xn2vKd", "", "live.get", 12uL), Past("agent:q7Xn2vKd", "", "plan.get", 4uL), Past("agent:q7Xn2vKd", "", "agent.request", 0uL),
            Past("agent:Hs93LmQa", "staff:anna.lindqvist", "health.get", 1uL), Past("agent:Hs93LmQa", "staff:anna.lindqvist", "logs.get", 3uL),
        )
        for ((i, row) in past.withIndex()) {
            log(row.actor, by = row.by, what = row.what, result = "ok", count = row.count, atMs = now - (past.size - i).toLong() * 9 * 60_000)
        }
    }

    private class Past(val actor: String, val by: String, val what: String, val count: ULong)

    /**
     * The tester's home on 17 October 2026: Grok took four tries, so three
     * grants never called and one did. On top of [seed].
     */
    public fun seedGrokTries() {
        val now = nowMs().toLong()
        val day = 86_400_000L
        for (i in 0 until 4) {
            val key = ByteArray(32) { (0x31 + i).toByte() }
            rows = rows + AgentRow(
                id = Base64url.encode(key).take(8), key = key, role = Contract.ROLE_AGENT,
                scopes = listOf("ftw.health.read", "ftw.live.read", "ftw.plan.read"), ops = emptyList(),
                caps = Caps(perMin = 6uL), expiresAtMs = now + 30 * day - i.toLong() * 60_000,
                principal = Principal(client = "Grok", clientId = "https://grok.com/oauth/mcp-client"),
                approvedBy = "app:${signedFor.deviceID}", addedAtMs = now - (4 - i).toLong() * 6 * 60_000,
                lastSeenMs = if (i == 3) now - 2 * 60_000 else 0, epoch = 1uL,
            )
        }
    }

    // Messages

    /**
     * For a test: act on the next message but lose its answer, as a
     * dropped connection would.
     */
    public var loseNextAnswer: Boolean = false

    /** For a test: rows whose removal the box refuses, as a busy box does. */
    public var refuseRemoving: Set<String> = emptySet()

    /** How many times the phone read the list. */
    public var lists: Int = 0
        private set

    internal fun receive(env: Envelope, given: (Envelope) -> Unit) {
        var reply = given
        if (loseNextAnswer) {
            loseNextAnswer = false
            reply = {}
        }
        if (env.t == InvitationWire.CREATE && loseNextInvitationAnswer) {
            loseNextInvitationAnswer = false
            reply = {}
        }
        val body = env.b ?: Cbor.EMPTY_MAP
        fun ok(b: Cbor) = reply(Envelope(AccessWire.MSG_OK, env.id, b))
        fun refuse(code: String, args: List<Pair<String, Cbor>>) = reply(
            Envelope("error", env.id, Cbor.map("code" to Cbor.Text(code), "retryable" to Cbor.Bool(Contract.isRetryable(code)), "args" to Cbor.map(args))),
        )
        val now = nowMs().toLong()
        when (env.t) {
            InvitationWire.LIST -> ok(
                Cbor.map("invitations" to Cbor.Array(invitations.values.toList()), "nowMs" to Cbor.int(now), "clockReady" to Cbor.Bool(true)),
            )
            InvitationWire.CANCEL -> {
                val id = body["id"]?.string
                val row = id?.let { invitations[it] }
                val m = id?.let { InvitationCreate.decode(invitationRequests[it] ?: Cbor.EMPTY_MAP) }
                if (id == null || row == null || m == null) return refuse("E_NOT_FOUND", emptyList())
                val updated = if (row["state"]?.string == "pending") invitation(m, signedFor.boxKey, state = "cancelled") else row
                invitations[id] = updated
                ok(Cbor.map("invitation" to updated))
            }
            InvitationWire.CREATE -> {
                val m = InvitationCreate.decode(body)
                val pub = keyMap[signedFor.deviceID]
                val msg = m?.let { runCatching { it.signedBytes(signedFor) }.getOrNull() }
                if (m == null || pub == null || msg == null) return refuse("E_BAD_SIGNATURE", emptyList())
                val old = invitationRequests[m.id]
                val held = invitations[m.id]
                if (old != null && held != null) {
                    if (old != body) return refuse("E_CONFLICT", emptyList())
                    ok(Cbor.map("invitation" to held))
                    return
                }
                if (!(m.claimUntilMs > now && m.claimUntilMs <= now + 86_400_000 && m.claimUntilMs <= m.expiresAtMs)) {
                    return refuse("E_BAD_SIGNATURE", listOf("field" to Cbor.Text("claimUntilMs")))
                }
                if (!(m.expiresAtMs > now && m.expiresAtMs <= now + longest(AccessWire.ROLE_AGENT))) {
                    return refuse("E_CAP_EXCEEDED", listOf("cap" to Cbor.Text("expiresAtMs")))
                }
                check(pub, msg, m.sig, atMs = m.atMs, now = now)?.let { return refuse(it.first, it.second) }
                val row = invitation(m, signedFor.boxKey, state = "pending")
                invitations[m.id] = row
                invitationRequests[m.id] = body
                ok(Cbor.map("invitation" to row))
            }
            AccessWire.MSG_LIST -> {
                lists += 1
                val list = mutableListOf<Pair<String, Cbor>>(
                    "agents" to Cbor.Array(rows.map { cbor(it) }),
                    "requests" to Cbor.Array(requests.map { cbor(it) }),
                    "keys" to Cbor.Array(keyMap.keys.sorted().map { Cbor.map("deviceId" to Cbor.Text(it), "setAtMs" to Cbor.int(now)) }),
                )
                val longest = longestMs
                if (longest != null) {
                    list += "longestMs" to Cbor.Map(longest.keys.sorted().map { Cbor.Entry(Cbor.Text(it), Cbor.int(longest[it] ?: 0)) })
                }
                ok(Cbor.map(list))
            }
            AccessWire.MSG_AUDIT -> {
                // Swift's UInt64(_:) traps on a negative beforeSeq; here it wraps.
                val before = body["beforeSeq"]?.int64?.toULong() ?: ULong.MAX_VALUE
                val n = min(body["n"]?.int64 ?: 200, 200).toInt()
                val page = audit.filter { it.seq < before }.take(n)
                ok(Cbor.map("rows" to Cbor.Array(page.map { cbor(it) }), "more" to Cbor.Bool(audit.count { it.seq < before } > n)))
            }
            AccessWire.MSG_KEY_SET -> {
                val pub = body["pub"]?.byteString
                val atMs = body["atMs"]?.int64
                val sig = body["sig"]?.byteString
                if (pub == null || atMs == null || sig == null) return refuse("E_UNKNOWN_OP", listOf("field" to Cbor.Text("body")))
                val msg = Approval.keySetBytes(signedFor, atMs = atMs, pub = pub)
                val old = keyMap[signedFor.deviceID]
                if (old != null && old.isNotEmpty()) {
                    val prev = body["prevSig"]?.byteString
                    if (prev == null || !Approval.verify(old, msg, prev)) return refuse("E_BAD_SIGNATURE", listOf("field" to Cbor.Text("prevSig")))
                }
                check(pub, msg, sig, atMs = atMs, now = now)?.let { return refuse(it.first, it.second) }
                keyMap[signedFor.deviceID] = pub.copyOf()
                log("app:${signedFor.deviceID}", what = AccessWire.MSG_KEY_SET, target = signedFor.deviceID, result = "ok")
                ok(Cbor.map("deviceId" to Cbor.Text(signedFor.deviceID), "setAtMs" to Cbor.int(now)))
            }
            AccessWire.MSG_ADD -> {
                val pub = keyMap[signedFor.deviceID]
                if (pub == null || pub.isEmpty()) return refuse("E_NO_APPROVAL_KEY", emptyList())
                val key = body["key"]?.byteString
                val atMs = body["atMs"]?.int64
                val sig = body["sig"]?.byteString
                if (key == null || key.size != 32 || atMs == null || sig == null) return refuse("E_UNKNOWN_OP", listOf("field" to Cbor.Text("body")))
                val add = AgentAdd(
                    key = key, role = body["role"]?.string ?: "", scopes = body["scopes"]?.stringArray ?: emptyList(),
                    ops = body["ops"]?.stringArray ?: emptyList(), caps = capsOf(body["caps"]),
                    expiresAtMs = body["expiresAtMs"]?.int64 ?: 0,
                    principal = Principal(
                        client = body["principal"]?.get("client")?.string ?: "", clientId = body["principal"]?.get("clientId")?.string ?: "",
                        ticket = body["principal"]?.get("ticket")?.string ?: "",
                    ),
                    atMs = atMs, sig = sig,
                )
                val msg = runCatching { Approval.addBytes(signedFor, add) }.getOrNull()
                    ?: return refuse("E_UNKNOWN_OP", listOf("field" to Cbor.Text("order")))
                check(pub, msg, sig, atMs = atMs, now = now)?.let { return refuse(it.first, it.second) }
                if (!(add.expiresAtMs > now && add.expiresAtMs <= now + longest(add.role))) {
                    return refuse("E_CAP_EXCEEDED", listOf("cap" to Cbor.Text("expiresAtMs"), "max" to Cbor.int(now + longest(add.role))))
                }
                val id = Base64url.encode(key).take(8)
                if (rows.any { it.id == id }) return refuse("E_UNKNOWN_OP", listOf("field" to Cbor.Text("key")))
                var caps = add.caps
                if (caps.perMin == 0uL) caps = caps.copy(perMin = AccessWire.PER_MIN_DEFAULT)
                val row = AgentRow(
                    id = id, key = key, role = add.role, scopes = add.scopes, ops = add.ops, caps = caps, expiresAtMs = add.expiresAtMs,
                    principal = add.principal, approvedBy = "app:${signedFor.deviceID}", addedAtMs = now, lastSeenMs = 0, epoch = 1uL,
                )
                rows = (rows + row).sortedBy { it.id }
                log("app:${signedFor.deviceID}", what = AccessWire.MSG_ADD, target = id, result = "ok")
                ok(Cbor.map("agent" to cbor(row)))
            }
            AccessWire.MSG_WIDEN -> {
                val pub = keyMap[signedFor.deviceID]
                if (pub == null || pub.isEmpty()) return refuse("E_NO_APPROVAL_KEY", emptyList())
                val id = body["id"]?.string
                val i = if (id == null) -1 else rows.indexOfFirst { it.id == id }
                if (id == null || i < 0) return refuse("E_NOT_FOUND", emptyList())
                val epoch = body["epoch"]?.int64
                // Swift's UInt64(_:) traps on a negative epoch; here it wraps.
                if (epoch == null || epoch.toULong() != rows[i].epoch) {
                    return refuse("E_CONFLICT", listOf("expected" to (body["epoch"] ?: Cbor.Null), "actual" to Cbor.Unsigned(rows[i].epoch)))
                }
                val atMs = body["atMs"]?.int64
                val sig = body["sig"]?.byteString
                if (atMs == null || sig == null) return refuse("E_UNKNOWN_OP", listOf("field" to Cbor.Text("body")))
                val m = AgentWiden(
                    id = id, epoch = epoch.toULong(), scopes = body["scopes"]?.stringArray ?: emptyList(), ops = body["ops"]?.stringArray ?: emptyList(),
                    caps = capsOf(body["caps"]), expiresAtMs = body["expiresAtMs"]?.int64 ?: 0, atMs = atMs,
                )
                val msg = runCatching { Approval.widenBytes(signedFor, m, key = rows[i].key) }.getOrNull()
                    ?: return refuse("E_UNKNOWN_OP", listOf("field" to Cbor.Text("order")))
                check(pub, msg, sig, atMs = atMs, now = now)?.let { return refuse(it.first, it.second) }
                if (!(m.expiresAtMs > now && m.expiresAtMs <= now + longest(rows[i].role))) {
                    return refuse("E_CAP_EXCEEDED", listOf("cap" to Cbor.Text("expiresAtMs"), "max" to Cbor.int(now + longest(rows[i].role))))
                }
                val widened = rows[i].copy(scopes = m.scopes, ops = m.ops, caps = m.caps, expiresAtMs = m.expiresAtMs, epoch = rows[i].epoch + 1uL)
                rows = rows.toMutableList().also { it[i] = widened }
                log("app:${signedFor.deviceID}", what = AccessWire.MSG_WIDEN, target = id, result = "ok")
                ok(Cbor.map("agent" to cbor(widened)))
            }
            AccessWire.MSG_REVOKE -> {
                val id = body["id"]?.string
                if (id == null || rows.none { it.id == id }) return refuse("E_NOT_FOUND", emptyList())
                if (id in refuseRemoving) return refuse("E_UNAVAILABLE", emptyList())
                rows = rows.filter { it.id != id }
                requests = requests.filter { it.agent != id }
                log("app:${signedFor.deviceID}", what = AccessWire.MSG_REVOKE, target = id, result = "ok")
                ok(Cbor.map("id" to Cbor.Text(id)))
            }
            AccessWire.MSG_CONFIRM -> {
                val reqId = body["reqId"]?.string
                val i = if (reqId == null) -1 else requests.indexOfFirst { it.reqId == reqId && it.pending }
                if (reqId == null || i < 0) return refuse("E_NOT_FOUND", emptyList())
                if (body["approve"]?.bool != true) {
                    requests = requests.toMutableList().also { it[i] = it[i].copy(state = "declined") }
                    log("app:${signedFor.deviceID}", what = AccessWire.MSG_CONFIRM, target = reqId, result = "declined")
                    return ok(Cbor.map("reqId" to Cbor.Text(reqId), "state" to Cbor.Text("declined")))
                }
                val pub = keyMap[signedFor.deviceID]
                if (pub == null || pub.isEmpty()) return refuse("E_NO_APPROVAL_KEY", emptyList())
                val atMs = body["atMs"]?.int64
                val sig = body["sig"]?.byteString
                if (atMs == null || sig == null) return refuse("E_UNKNOWN_OP", listOf("field" to Cbor.Text("body")))
                val msg = Approval.confirmBytes(signedFor, reqId = reqId, atMs = atMs, request = requests[i])
                check(pub, msg, sig, atMs = atMs, now = now)?.let { return refuse(it.first, it.second) }
                requests = requests.toMutableList().also { it[i] = it[i].copy(state = "approved") }
                log("app:${signedFor.deviceID}", what = AccessWire.MSG_CONFIRM, target = reqId, result = "approved")
                ok(Cbor.map("reqId" to Cbor.Text(reqId), "state" to Cbor.Text("approved"), "cmdId" to Cbor.Text("req:$reqId")))
            }
            else -> refuse("E_UNKNOWN_OP", listOf("t" to Cbor.Text(env.t)))
        }
    }

    /**
     * The box's checks on a signature: fresh, never seen, and over these
     * bytes.
     */
    private fun check(pub: ByteArray, msg: ByteArray, sig: ByteArray, atMs: Long, now: Long): Pair<String, List<Pair<String, Cbor>>>? {
        if (abs(atMs - now) > Approval.SKEW_MS) return "E_CLOCK_SKEW" to listOf("boxMs" to Cbor.int(now))
        if (!Approval.verify(pub, msg, sig)) return "E_BAD_SIGNATURE" to emptyList()
        val digest = Primitives.sha256(msg).hex
        if (!seen.add(digest)) return "E_BAD_SIGNATURE" to listOf("field" to Cbor.Text("replay"))
        return null
    }

    private fun log(actor: String, by: String = "", what: String, target: String = "", result: String, count: ULong = 0uL, atMs: Long? = null) {
        seq += 1uL
        val role = if (actor.startsWith("agent:")) (rows.firstOrNull { "agent:${it.id}" == actor }?.role ?: "") else Contract.ROLE_OWNER
        audit = listOf(
            AuditRow(seq = seq, atMs = atMs ?: nowMs().toLong(), actor = actor, role = role, by = by, what = what, target = target, result = result, count = count),
        ) + audit
    }

    public companion object {
        /**
         * For the simulated home: a box key and a device id the simulated box
         * knows too. On iPhone this is `AccessModel.demoFor`
         * (FTWKit/Access/AccessModel.swift); it moves there with the access
         * model (step A7).
         */
        public val demoFor: SignedFor = SignedFor(ByteArray(32) { 0x5a }, "demoPh01")

        // Offers

        /** The demo's own offer key, made in this process. */
        public val offerKey: SoftwareSigner = SoftwareSigner()

        /**
         * `kid:pub` for the demo's offer key, for the demo's `OfferKeys`.
         * It pins a key no release pins, so only a debug build may take it.
         */
        @DebugBuildOnly
        public val offerKeys: OfferKeys
            get() = OfferKeys(listOf("${OfferKeys.kid(offerKey.publicKey)}:${Base64url.encode(offerKey.publicKey)}"))

        /**
         * An offer as FTW Cloud's consent page makes one, signed by the demo's
         * key: Claude, asking to read and to control, or Sourceful support for
         * one ticket.
         */
        public fun offer(support: Boolean = false, ticket: String = "FTW-1043", code: String = "K7QF2MXD", nowMs: Double): SignedOffer {
            // Support reads the logs too; an assistant does not.
            val scopes = if (support) {
                listOf(
                    AccessWire.SCOPE_SETUP, "ftw.config.read", "ftw.diag.run", "ftw.dispatch.hold", "ftw.events.read", "ftw.goals.request",
                    "ftw.health.read", "ftw.history.read", "ftw.live.read", "ftw.logs.read", "ftw.plan.read",
                )
            } else {
                listOf(
                    AccessWire.SCOPE_SETUP, "ftw.config.read", "ftw.diag.run", "ftw.dispatch.hold", "ftw.events.read", "ftw.goals.request",
                    "ftw.health.read", "ftw.history.read", "ftw.live.read", "ftw.plan.read",
                )
            }
            val o = GrantOffer(
                v = GrantOffer.VERSION,
                key = randomBytes(32),
                role = if (support) Contract.ROLE_SUPPORT else Contract.ROLE_AGENT,
                client = if (support) "Sourceful support" else "Claude",
                clientId = if (support) AccessWire.SUPPORT_CLIENT_ID else "https://claude.ai/oauth/mcp-oauth-client-metadata",
                clientHost = if (support) "cloud.ftw.energy" else "claude.ai",
                verified = true,
                scopes = scopes,
                ops = listOf("car.goal.set", "loadpoint.hold", "planner.prefs.set", "site.mode.set"),
                caps = Caps(holdS = 1_800uL, maxW = 11_000uL, perMin = 6uL),
                ttlS = (AccessWire.longestMs(if (support) Contract.ROLE_SUPPORT else Contract.ROLE_AGENT) / 1000).toULong(),
                ticket = if (support) ticket else "",
                code = code,
                expMs = nowMs.toLong() + 9 * 60_000,
            )
            val raw = encodeDeterministic(o.cbor)
            val sig = runCatching { offerKey.signNow(SignedOffer.signedBytes(raw)) }.getOrDefault(ByteArray(0))
            return SignedOffer(raw, OfferKeys.kid(offerKey.publicKey), sig)
        }

        /**
         * The simulated consent page's code lookup: the demo's code finds a
         * fresh offer, any other none. It points the app at a lookup no
         * release uses, so only a debug build may take it.
         *
         * It reads the time from [nowMs], the simulated box's clock, as
         * everything in `:demo` does. The iPhone's static `lookup` reads the
         * wall clock (`Date()`) instead, so there a demo run on a clock of
         * its own finds an offer it then calls expired: a fault in the
         * iPhone app.
         */
        @DebugBuildOnly
        public fun lookup(nowMs: () -> Double): OfferLookup = OfferLookup("https://demo.invalid", HttpSend { req ->
            val url = URI(req.url)
            if (url.path == "/oauth/invitations" && req.method == "POST") {
                val expires = nowMs().toLong() + 600_000
                return@HttpSend HttpReply(200, """{"code":"K7M-4PX","expiresAtMs":$expires}""".encodeToByteArray())
            }
            val code = (url.rawQuery ?: "").split('&').firstNotNullOfOrNull { item ->
                val parts = item.split('=', limit = 2)
                if (parts[0] == "code") URLDecoder.decode(parts.getOrElse(1) { "" }, Charsets.UTF_8) else null
            }
            if (code != "K7QF2MXD") return@HttpSend HttpReply(404, ByteArray(0))
            val signed = offer(nowMs = nowMs()).base64url
            HttpReply(200, """{"offer":"$signed","status":"pending"}""".encodeToByteArray())
        })

        // Encoding, as the box encodes

        internal fun cbor(r: AgentRow): Cbor = Cbor.map(
            "id" to Cbor.Text(r.id), "key" to Cbor.Bytes(r.key), "role" to Cbor.Text(r.role),
            "scopes" to Cbor.Array(r.scopes.map { Cbor.Text(it) }), "ops" to Cbor.Array(r.ops.map { Cbor.Text(it) }),
            "caps" to Cbor.map("holdS" to Cbor.Unsigned(r.caps.holdS), "maxW" to Cbor.Unsigned(r.caps.maxW), "perMin" to Cbor.Unsigned(r.caps.perMin)),
            "expiresAtMs" to Cbor.int(r.expiresAtMs),
            "principal" to Cbor.map(
                "client" to Cbor.Text(r.principal.client), "clientId" to Cbor.Text(r.principal.clientId), "ticket" to Cbor.Text(r.principal.ticket),
            ),
            "approvedBy" to Cbor.Text(r.approvedBy), "addedAtMs" to Cbor.int(r.addedAtMs), "lastSeenMs" to Cbor.int(r.lastSeenMs), "epoch" to Cbor.Unsigned(r.epoch),
        )

        internal fun cbor(r: AgentRequest): Cbor = Cbor.map(
            "reqId" to Cbor.Text(r.reqId), "agent" to Cbor.Text(r.agent), "op" to Cbor.Text(r.op), "args" to r.args, "why" to Cbor.Text(r.why),
            "atMs" to Cbor.int(r.atMs), "expiresAtMs" to Cbor.int(r.expiresAtMs), "state" to Cbor.Text(r.state),
        )

        internal fun cbor(r: AuditRow): Cbor = Cbor.map(
            "seq" to Cbor.Unsigned(r.seq), "atMs" to Cbor.int(r.atMs), "actor" to Cbor.Text(r.actor), "role" to Cbor.Text(r.role),
            "principal" to Cbor.Text(r.principal), "by" to Cbor.Text(r.by), "what" to Cbor.Text(r.what), "target" to Cbor.Text(r.target),
            "result" to Cbor.Text(r.result), "count" to Cbor.Unsigned(r.count),
        )

        /**
         * An invitation as the box lists it. The scopes and ops are the
         * request's, sorted as the grant keeps them: on iPhone
         * `m.grant.scopes`; the grant is internal to `:kit` until the access
         * model comes (step A7), so they are read off the request's own CBOR,
         * which carries the grant's.
         */
        private fun invitation(m: InvitationCreate, box: ByteArray, state: String): Cbor {
            val c = m.cbor
            return Cbor.map(
                "id" to Cbor.Text(m.id), "home" to Cbor.Text(m.home), "box" to Cbor.Bytes(box), "label" to Cbor.Text(m.label), "state" to Cbor.Text(state),
                "scopes" to (c["scopes"] ?: Cbor.Array(emptyList())), "ops" to (c["ops"] ?: Cbor.Array(emptyList())),
                "claimUntilMs" to Cbor.int(m.claimUntilMs), "expiresAtMs" to Cbor.int(m.expiresAtMs),
            )
        }

        /**
         * Caps as the box reads them from a request. Swift's `UInt64(_:)`
         * traps on a negative value; here it wraps.
         */
        private fun capsOf(c: Cbor?): Caps = Caps(
            holdS = (c?.get("holdS")?.int64 ?: 0).toULong(),
            maxW = (c?.get("maxW")?.int64 ?: 0).toULong(),
            perMin = (c?.get("perMin")?.int64 ?: 0).toULong(),
        )
    }
}
