package energy.ftw.kit.access

import energy.ftw.kit.AccessWire
import energy.ftw.kit.Caps
import energy.ftw.kit.HttpRequest
import energy.ftw.kit.HttpSend
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.UrlParts
import energy.ftw.kit.support.encoded
import energy.ftw.kit.support.long
import energy.ftw.kit.support.parseJson
import energy.ftw.kit.support.splitOnceOmittingEmpty
import energy.ftw.kit.support.string
import energy.ftw.kit.uint
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.constantTimeEqual
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.cancellation.CancellationException

/**
 * The grant offer (docs/agents.md in srcfl/ftw, The grant offer): what FTW
 * Cloud's consent page asks the owner to grant, signed by FTW Cloud's offer
 * key, which this app pins. The universal link carries it in its fragment;
 * the short code on the page finds it once at FTW Cloud.
 *
 * Its caps, and with them its constructor, stay internal until `Caps` is
 * ported (see StandIns.kt): outside this module an offer comes from
 * [SignedOffer.open].
 */
public class GrantOffer internal constructor(
    public val v: ULong = 0uL,
    /** Empty: the owner picks the home. */
    public val home: String = "",
    key: ByteArray = ByteArray(0),
    public val role: String = "",
    /** The name the client gives itself. Its own word, never checked. */
    public val client: String = "",
    public val clientId: String = "",
    /** The host of the client's metadata document or redirect URI. */
    public val clientHost: String = "",
    /** FTW Cloud knows the client from its own list. */
    public val verified: Boolean = false,
    scopes: List<String> = emptyList(),
    ops: List<String> = emptyList(),
    internal val caps: Caps = Caps(),
    public val ttlS: ULong = 0uL,
    public val ticket: String = "",
    /** What the consent page shows, for the owner to type or compare. */
    public val code: String = "",
    /** Wall-clock ms when the offer stops being good. */
    public val expMs: Long = 0,
) {
    private val keyBytes = key.copyOf()

    /** The agent's X25519 key, made by FTW Cloud's keys part; a copy. */
    public val key: ByteArray get() = keyBytes.copyOf()
    public val scopes: List<String> = scopes.toList()
    public val ops: List<String> = ops.toList()

    internal fun copy(
        v: ULong = this.v,
        home: String = this.home,
        key: ByteArray = keyBytes,
        role: String = this.role,
        client: String = this.client,
        clientId: String = this.clientId,
        clientHost: String = this.clientHost,
        verified: Boolean = this.verified,
        scopes: List<String> = this.scopes,
        ops: List<String> = this.ops,
        caps: Caps = this.caps,
        ttlS: ULong = this.ttlS,
        ticket: String = this.ticket,
        code: String = this.code,
        expMs: Long = this.expMs,
    ): GrantOffer = GrantOffer(v, home, key, role, client, clientId, clientHost, verified, scopes, ops, caps, ttlS, ticket, code, expMs)

    /** The offer's own deterministic CBOR, as FTW Cloud signs it. */
    public val cbor: Cbor
        get() = Cbor.map(
            "v" to Cbor.Unsigned(v), "home" to Cbor.Text(home), "key" to Cbor.Bytes(keyBytes), "role" to Cbor.Text(role),
            "client" to Cbor.Text(client), "clientId" to Cbor.Text(clientId), "clientHost" to Cbor.Text(clientHost),
            "verified" to Cbor.Bool(verified), "scopes" to Cbor.Array(scopes.map { Cbor.Text(it) }),
            "ops" to Cbor.Array(ops.map { Cbor.Text(it) }), "caps" to caps.cbor, "ttlS" to Cbor.Unsigned(ttlS),
            "ticket" to Cbor.Text(ticket), "code" to Cbor.Text(code), "exp" to Cbor.int(expMs),
        ).deterministic

    public val isSupport: Boolean get() = role == AccessWire.ROLE_SUPPORT

    /** It asks to hold a charger or to ask for durable changes. */
    public val asksControl: Boolean get() = scopes.any { it in AccessWire.controlScopes }

    override fun equals(other: Any?): Boolean =
        other is GrantOffer && v == other.v && home == other.home && keyBytes.contentEquals(other.keyBytes) &&
            role == other.role && client == other.client && clientId == other.clientId && clientHost == other.clientHost &&
            verified == other.verified && scopes == other.scopes && ops == other.ops && caps == other.caps &&
            ttlS == other.ttlS && ticket == other.ticket && code == other.code && expMs == other.expMs

    override fun hashCode(): Int = listOf(v, home, keyBytes.contentHashCode(), role, client, clientId, code, expMs).hashCode()

    override fun toString(): String = "GrantOffer(role=$role, client=$client, clientHost=$clientHost, scopes=$scopes, expMs=$expMs)"

    public companion object {
        public const val VERSION: ULong = 1uL

        /** The longest an offer may live. */
        public const val TTL_MS: Long = 10 * 60 * 1000

        /**
         * Strict, as the box reads it: a key it does not know, a key twice or
         * a value of the wrong kind is no offer. (A key twice never gets
         * here: the CBOR decoder refuses it.)
         */
        internal fun strict(c: Cbor): GrantOffer {
            val entries = c.entries ?: throw OfferException(OfferError.MALFORMED)
            var o = GrantOffer()
            for (e in entries) {
                val k = e.key.string ?: throw OfferException(OfferError.MALFORMED)
                val v = e.value
                o = when (k) {
                    "v" -> o.copy(v = need(v.uint))
                    "home" -> o.copy(home = need(v.string))
                    "key" -> o.copy(key = need(v.byteString))
                    "role" -> o.copy(role = need(v.string))
                    "client" -> o.copy(client = need(v.string))
                    "clientId" -> o.copy(clientId = need(v.string))
                    "clientHost" -> o.copy(clientHost = need(v.string))
                    "verified" -> o.copy(verified = need(v.bool))
                    "scopes" -> o.copy(scopes = texts(v))
                    "ops" -> o.copy(ops = texts(v))
                    "caps" -> o.copy(caps = caps(v))
                    "ttlS" -> o.copy(ttlS = need(v.uint))
                    "ticket" -> o.copy(ticket = need(v.string))
                    "code" -> o.copy(code = need(v.string))
                    "exp" -> o.copy(expMs = need(v.int64))
                    else -> throw OfferException(OfferError.MALFORMED)
                }
            }
            return o
        }

        private fun <T> need(v: T?): T = v ?: throw OfferException(OfferError.MALFORMED)

        private fun texts(v: Cbor): List<String> {
            if (v.isNull) return emptyList()
            val items = v.array ?: throw OfferException(OfferError.MALFORMED)
            return items.map { need(it.string) }
        }

        private fun caps(v: Cbor): Caps {
            val entries = v.entries ?: throw OfferException(OfferError.MALFORMED)
            var c = Caps()
            for (e in entries) {
                c = when (e.key.string) {
                    "holdS" -> c.copy(holdS = need(e.value.uint))
                    "maxW" -> c.copy(maxW = need(e.value.uint))
                    "perMin" -> c.copy(perMin = need(e.value.uint))
                    else -> throw OfferException(OfferError.MALFORMED)
                }
            }
            return c
        }
    }
}

/** Why an offer does not reach biometrics. Each says what happens now. */
public enum class OfferError {
    /** This build pins no offer key: it opens no offer. */
    NO_PINNED_KEY,

    /** No pinned key signed it. */
    UNSIGNED,
    EXPIRED,
    MALFORMED,

    /** A support or release offer from a client that is not Sourceful's. */
    NOT_FROM_SOURCEFUL,

    /** The client's host is written in letters that could imitate another address. */
    STRANGE_HOST,

    /** The owner already answered this offer, here or elsewhere. */
    USED,

    /** For a home this phone does not have. */
    UNKNOWN_HOME,

    /** The code typed is not the offer's. */
    WRONG_CODE,

    /** FTW Cloud has no offer under that code or link, or it was used. */
    NOT_FOUND,

    /** FTW Cloud could not be reached. */
    UNREACHABLE,
}

/** An [OfferError] thrown. Swift throws the enum itself; Kotlin throws only exceptions. */
public class OfferException(public val error: OfferError) : Exception(error.name)

/**
 * An offer as it travels: [o] is the offer's deterministic CBOR, [sig] FTW
 * Cloud's offer key's signature over `["ftw.offer.v1", o]`, and [kid]
 * names that key.
 */
public class SignedOffer(o: ByteArray, public val kid: String, sig: ByteArray) {
    private val oBytes = o.copyOf()
    private val sigBytes = sig.copyOf()

    /** A copy. */
    public val o: ByteArray get() = oBytes.copyOf()

    /** A copy. */
    public val sig: ByteArray get() = sigBytes.copyOf()

    /** Base64url without padding, as the link's fragment and the code lookup carry it. */
    public val base64url: String
        get() = Base64url.encode(encodeDeterministic(Cbor.map("o" to Cbor.Bytes(oBytes), "kid" to Cbor.Text(kid), "sig" to Cbor.Bytes(sigBytes))))

    /**
     * The offer, if a pinned key signed it and it is still good. A support
     * offer counts only from Sourceful's own client, and a release offer
     * from none yet: no release client is pinned. A client host must be
     * plain ASCII, so no look-alike letter can pass for a known address.
     * Throws [OfferException].
     */
    public fun open(keys: OfferKeys, nowMs: Long): GrantOffer {
        if (keys.isEmpty) throw OfferException(OfferError.NO_PINNED_KEY)
        val pub = keys.pub(kid)
        if (pub == null || !Approval.verify(pub, signedBytes(oBytes), sigBytes)) throw OfferException(OfferError.UNSIGNED)
        val c = try {
            decodeCbor(oBytes)
        } catch (_: Cbor.DecodeException) {
            throw OfferException(OfferError.MALFORMED)
        }
        val offer = GrantOffer.strict(c)
        if (offer.v != GrantOffer.VERSION || offer.key.size != 32 ||
            offer.role !in listOf(AccessWire.ROLE_AGENT, AccessWire.ROLE_SUPPORT, AccessWire.ROLE_RELEASE)
        ) {
            throw OfferException(OfferError.MALFORMED)
        }
        if (!(nowMs < offer.expMs && offer.expMs <= nowMs + GrantOffer.TTL_MS)) throw OfferException(OfferError.EXPIRED)
        if (offer.isSupport && offer.clientId != AccessWire.SUPPORT_CLIENT_ID) throw OfferException(OfferError.NOT_FROM_SOURCEFUL)
        if (offer.role == AccessWire.ROLE_RELEASE) throw OfferException(OfferError.NOT_FROM_SOURCEFUL)
        if (!plainHost(offer.clientHost)) throw OfferException(OfferError.STRANGE_HOST)
        return offer
    }

    override fun equals(other: Any?): Boolean =
        other is SignedOffer && oBytes.contentEquals(other.oBytes) && kid == other.kid && sigBytes.contentEquals(other.sigBytes)

    override fun hashCode(): Int = (oBytes.contentHashCode() * 31 + kid.hashCode()) * 31 + sigBytes.contentHashCode()

    override fun toString(): String = "SignedOffer(kid=$kid)"

    public companion object {
        public const val TAG: String = "ftw.offer.v1"

        /**
         * Reads base64url without padding, as the link's fragment and the
         * code lookup carry it. Throws [OfferException] with
         * [OfferError.MALFORMED] for anything but a map of exactly `o`,
         * `kid` and `sig`.
         */
        public fun parse(base64url: String): SignedOffer {
            val c = try {
                decodeCbor(Base64url.decode(base64url))
            } catch (_: Base64url.DecodeException) {
                null
            } catch (_: Cbor.DecodeException) {
                null
            }
            val o = c?.get("o")?.byteString
            val kid = c?.get("kid")?.string
            val sig = c?.get("sig")?.byteString
            if (c?.entries?.size != 3 || o == null || kid == null || sig == null) throw OfferException(OfferError.MALFORMED)
            return SignedOffer(o, kid, sig)
        }

        /** What the offer key signs. */
        public fun signedBytes(o: ByteArray): ByteArray = encodeDeterministic(Cbor.Array(listOf(Cbor.Text(TAG), Cbor.Bytes(o))))

        /**
         * ASCII letters, digits, hyphens and dots, and a port: a host no
         * look-alike letter can hide in. Punycode stays as it is, `xn--`.
         */
        internal fun plainHost(host: String): Boolean {
            val utf8 = host.encodeToByteArray()
            return utf8.isNotEmpty() && utf8.size <= 253 && utf8.all { b ->
                val c = b.toInt() and 0xff
                c in 0x41..0x5a || c in 0x61..0x7a || c in 0x30..0x39 || c == 0x2d || c == 0x2e || c == 0x3a
            }
        }
    }
}

/**
 * The offer keys this build pins, kid → SEC1 P-256 point, as it pins the
 * service's Noise key. A build that pins none opens no offer. An entry
 * whose kid is not its key's is dropped, as the box drops one.
 *
 * FTW Cloud's keys part makes the key on its host and publishes it at
 * `https://cloud.ftw.energy/.well-known/ftw-offer-key`; a release pins it
 * here, and [current] is that. Only a debug build may pin another, for a
 * local `ftwcloudd`: `<kid>:<base64url pub>[,<kid>:<pub>]`, through
 * [debug] or the public constructor, both behind [DebugBuildOnly].
 */
public class OfferKeys private constructor(private val keys: Map<String, ByteArray>) {
    /** Keys from `kid:pub` pins, for a debug build or a test. */
    @DebugBuildOnly
    public constructor(pins: List<String>) : this(parse(pins))

    public val isEmpty: Boolean get() = keys.isEmpty()

    internal fun pub(kid: String): ByteArray? = keys[kid]?.copyOf()

    override fun equals(other: Any?): Boolean =
        other is OfferKeys && keys.keys == other.keys.keys && keys.all { (k, v) -> other.keys[k]?.contentEquals(v) == true }

    override fun hashCode(): Int = keys.keys.hashCode()

    override fun toString(): String = "OfferKeys(${keys.keys})"

    public companion object {
        /**
         * Release pins, `kid:pub`. cloud.ftw.energy's key is
         * alias/ftw-cloud-offer-key in KMS (eu-north-1), made 17 October 2026.
         */
        internal val releasePins: List<String> = listOf(
            "s0xLrCPjFa-AoMMl:BEUBb8ul2T01OWM_f1rX6h8Z0yFf8BkvEtUxdHsc_FXGtKv8arbcDZcPeeVOoX6nIxdP2SKYpHky9KSw-cqH-8g",
        )

        /** The first 16 characters of base64url of SHA-256 over the SEC1 point. */
        public fun kid(pub: ByteArray): String = Base64url.encode(Primitives.sha256(pub)).take(16)

        /** The keys a release pins: Swift's `current` in a release build. */
        public val current: OfferKeys = OfferKeys(parse(releasePins))

        /**
         * A debug build's keys: [pins] as Swift's debug build reads
         * `FTWOfferKeys`, `<kid>:<pub>` separated by commas, or [current]
         * when there are none.
         */
        @DebugBuildOnly
        public fun debug(pins: String?): OfferKeys =
            if (pins != null) OfferKeys(parse(pins.split(',').filter { it.isNotEmpty() })) else current

        /** Each pin whose kid is its key's; the rest are dropped. */
        private fun parse(pins: List<String>): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            for (pin in pins) {
                val parts = pin.splitOnceOmittingEmpty(':')
                if (parts.size != 2) continue
                val pub = try {
                    Base64url.decode(parts[1])
                } catch (_: Base64url.DecodeException) {
                    continue
                }
                if (pub.size != Approval.PUB_BYTES || kid(pub) != parts[0]) continue
                out[parts[0]] = pub
            }
            return out
        }
    }
}

/**
 * A link from the consent page, as FTW Cloud makes it and nothing else:
 * `https://app.ftw.energy/a#<request>.<offer>`. Both ride in the fragment,
 * which no server sees; a request id in a path would reach a server's log,
 * and alone it is worth asking FTW Cloud about.
 */
public data class OfferLink(
    public val request: String,
    /** Base64url of the signed offer. */
    public val offer: String,
) {
    public val id: String get() = request

    /** Leaves out the request id, which alone is worth asking FTW Cloud about, and the offer with its code. */
    override fun toString(): String = "OfferLink(${offer.length} characters of offer)"

    public companion object {
        public const val HOST: String = "app.ftw.energy"
        public const val PATH: String = "/a"

        /** The link in [text], or null when it is not one FTW Cloud makes. */
        public fun parse(text: String): OfferLink? {
            val url = UrlParts.parse(text) ?: return null
            if (url.scheme != "https" || url.host != HOST) return null
            if (url.path != PATH || url.rawQuery != null) return null
            val parts = (url.rawFragment ?: "").splitOnceOmittingEmpty('.')
            if (parts.size != 2 || !isToken(parts[0]) || !isToken(parts[1])) return null
            return OfferLink(parts[0], parts[1])
        }

        /** Base64url's alphabet, which has no dot. */
        internal fun isToken(s: String): Boolean = s.isNotEmpty() && s.all { c ->
            c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_'
        }
    }
}

/**
 * The short code on the consent page: eight letters and digits from an
 * alphabet with no look-alikes, shown as `ABCD-EFGH`.
 */
public object OfferCode {
    public const val LENGTH: Int = 8
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    /** The code as an owner may type it, or null when it cannot be one. */
    public fun normalize(typed: String): String? {
        val s = typed.uppercase().filter { it != '-' && it != ' ' }
        if (s.length != LENGTH || !s.all { it in ALPHABET }) return null
        return s
    }

    /** `ABCD-EFGH`. */
    public fun show(code: String): String {
        if (code.length != LENGTH) return code
        return "${code.take(LENGTH / 2)}-${code.takeLast(LENGTH / 2)}"
    }

    /** Whether what was typed is the offer's own code. */
    public fun matches(typed: String, offer: GrantOffer): Boolean {
        val t = normalize(typed) ?: return false
        val o = normalize(offer.code) ?: return false
        return constantTimeEqual(t.encodeToByteArray(), o.encodeToByteArray())
    }
}

/**
 * Where a typed code finds its signed offer: FTW Cloud's code lookup
 * (`GET /oauth/requests?code=`, once per code). An offer that is no longer
 * waiting for the owner is none. [current] asks cloud.ftw.energy; only a
 * debug build may point at a local `ftwcloudd`, through [debug] or the
 * public constructor, both behind [DebugBuildOnly].
 */
public class OfferLookup @DebugBuildOnly constructor(
    /** FTW Cloud's origin, such as `https://cloud.ftw.energy`. */
    public val base: String,
    private val fetch: HttpSend,
) {
    /** The signed offer under [code]. Throws [OfferException]. */
    public suspend fun byCode(code: String): SignedOffer = get(path("oauth/requests") + "?code=" + queryValue(code))

    /**
     * Publishes an invitation's code at FTW Cloud and returns its short
     * alias. Throws [OfferException], or what the platform threw when no
     * answer came, as Swift lets that through too.
     */
    public suspend fun publishInvitation(invitation: String): InvitationAlias {
        val body = buildJsonObject { put("invitation", invitation) }.encoded()
        val request = HttpRequest(
            url = path("oauth/invitations"), method = "POST", headers = mapOf("Content-Type" to "application/json"),
            body = body, timeoutMs = 15_000,
        )
        val reply = fetch.send(request)
        if (reply.status != 200) throw OfferException(OfferError.UNREACHABLE)
        val alias = (parseJson(reply.body) as? JsonObject)?.let {
            try {
                InvitationAlias(it.string("code"), it.long("expiresAtMs"))
            } catch (_: JsonShape) {
                null
            }
        } ?: throw OfferException(OfferError.MALFORMED)
        if (!ALIAS.matches(alias.code)) throw OfferException(OfferError.MALFORMED)
        return alias
    }

    private suspend fun get(url: String): SignedOffer {
        val request = HttpRequest(
            url = url,
            headers = mapOf("Accept" to "application/json", "Origin" to "https://${OfferLink.HOST}"),
            timeoutMs = 15_000,
        )
        val reply = try {
            fetch.send(request)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw OfferException(OfferError.UNREACHABLE)
        }
        if (reply.status != 200) {
            throw OfferException(if (reply.status == 404 || reply.status == 410) OfferError.NOT_FOUND else OfferError.UNREACHABLE)
        }
        val json = parseJson(reply.body) as? JsonObject ?: throw OfferException(OfferError.MALFORMED)
        val offer = (json["offer"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw OfferException(OfferError.MALFORMED)
        // Approved, denied or expired at FTW Cloud: answered already.
        val status = (json["status"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (status != null && status != "pending") throw OfferException(OfferError.USED)
        return SignedOffer.parse(offer)
    }

    /** `URL.appendingPathComponent`: one slash between the base and the path. */
    private fun path(component: String): String = base.removeSuffix("/") + "/" + component

    public companion object {
        public const val RELEASE_BASE: String = "https://cloud.ftw.energy"

        private val ALIAS = Regex("^[A-HJ-NP-Z2-9]{3}-[A-HJ-NP-Z2-9]{3}$")

        /** The lookup a release uses, at [RELEASE_BASE]: Swift's `current` in a release build. */
        @OptIn(DebugBuildOnly::class)
        public fun current(fetch: HttpSend): OfferLookup = OfferLookup(RELEASE_BASE, fetch)

        /**
         * A debug build's lookup at [base], as Swift's debug build reads
         * `FTWOfferURL`; at [RELEASE_BASE] when [base] is missing or not an
         * http or https URL.
         */
        @DebugBuildOnly
        public fun debug(base: String?, fetch: HttpSend): OfferLookup {
            val chosen = base?.takeIf { UrlParts.parse(it)?.scheme.let { scheme -> scheme == "https" || scheme == "http" } }
            return OfferLookup(chosen ?: RELEASE_BASE, fetch)
        }

        /** A query value with everything but unreserved characters escaped. */
        private fun queryValue(s: String): String = buildString {
            for (b in s.encodeToByteArray()) {
                val c = b.toInt() and 0xff
                if (c.toChar() in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~") append(c.toChar())
                else append("%%%02X".format(c))
            }
        }
    }
}

/** The short code FTW Cloud gave an invitation, and when it stops working. */
public data class InvitationAlias(public val code: String, public val expiresAtMs: Long) {
    /** Leaves out the code, which lets an agent claim the invitation. */
    override fun toString(): String = "InvitationAlias(expiresAtMs=$expiresAtMs)"
}
