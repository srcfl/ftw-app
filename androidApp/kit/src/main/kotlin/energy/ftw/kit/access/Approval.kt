package energy.ftw.kit.access

import energy.ftw.shared.crypto.P256
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.encodeCbor
import java.security.SecureRandom

/**
 * The approval signature (docs/agents.md in srcfl/ftw, The approval
 * signature).
 *
 * An owner phone approves an agent grant, a change to one, or an agent's
 * request with a P-256 key behind biometrics. What it signs is the
 * deterministic CBOR (RFC 8949, section 4.2.1) of one array:
 *
 *     ["ftw.approval.v1", what, boxKey, deviceId, atMs, ...fields]
 *
 * built here exactly as `go/protocol/agents.go` builds it, so the box can
 * check it without trusting the app or FTW Cloud. `ApprovalTest` holds the
 * bytes to the box's golden vectors.
 */
public object Approval {
    public const val TAG: String = "ftw.approval.v1"

    /** r ‖ s, 32 bytes each. */
    public const val SIG_BYTES: Int = 64

    /** A SEC1 uncompressed P-256 point. */
    public const val PUB_BYTES: Int = 65

    /** How far `atMs` may stray from the box's wall clock. */
    public const val SKEW_MS: Long = 10 * 60 * 1000

    public const val KEY_SET: String = "approval.key.set"
    public const val ADD: String = "agent.add"
    public const val WIDEN: String = "agent.widen"
    public const val CONFIRM: String = "agent.confirm"

    /** A signed list must be sorted, with no repeats. */
    public class Unsorted(list: List<String>) : Exception("list is not sorted or repeats: $list") {
        public val list: List<String> = list.toList()
    }

    /** The bytes for [what]: the tag, the box, the phone, its clock, then the fields. */
    public fun bytes(what: String, f: SignedFor, atMs: Long, fields: List<Cbor>): ByteArray {
        val head = listOf(Cbor.Text(TAG), Cbor.Text(what), Cbor.Bytes(f.boxKey), Cbor.Text(f.deviceID), Cbor.int(atMs))
        return encodeDeterministic(Cbor.Array(head + fields))
    }

    /**
     * What `approval.key.set` signs: the key itself, as proof the phone
     * holds its private half. A replacement's `prevSig` is the old key's
     * signature over the same bytes.
     */
    public fun keySetBytes(f: SignedFor, atMs: Long, pub: ByteArray): ByteArray = bytes(KEY_SET, f, atMs, listOf(Cbor.Bytes(pub)))

    /** Throws [Unsorted] when the scopes or ops are not sorted. */
    public fun addBytes(f: SignedFor, m: AgentAdd): ByteArray = bytes(
        ADD, f, m.atMs,
        listOf(
            Cbor.Bytes(m.key), Cbor.Text(m.role), sortedList(m.scopes), sortedList(m.ops), m.caps.array,
            Cbor.int(m.expiresAtMs), Cbor.Text(m.principal.client), Cbor.Text(m.principal.clientId), Cbor.Text(m.principal.ticket),
        ),
    )

    /**
     * [key] is the row's whole key from `agent.list`: an id and an epoch
     * alone could name another row that took the same id. Throws
     * [Unsorted] when the scopes or ops are not sorted.
     */
    public fun widenBytes(f: SignedFor, m: AgentWiden, key: ByteArray): ByteArray = bytes(
        WIDEN, f, m.atMs,
        listOf(
            Cbor.Text(m.id), Cbor.Bytes(key), Cbor.Unsigned(m.epoch), sortedList(m.scopes), sortedList(m.ops), m.caps.array,
            Cbor.int(m.expiresAtMs),
        ),
    )

    /**
     * What approving a request signs: the request, the agent that asked,
     * the op and the hash of its args as the phone received and showed them.
     */
    public fun confirmBytes(f: SignedFor, reqId: String, atMs: Long, request: AgentRequest): ByteArray =
        bytes(CONFIRM, f, atMs, listOf(Cbor.Text(reqId), Cbor.Text(request.agent), Cbor.Text(request.op), Cbor.Bytes(argsHash(request.args))))

    /** SHA-256 over the deterministic CBOR of a request's args; null args count as an empty map. */
    public fun argsHash(args: Cbor): ByteArray = Primitives.sha256(encodeDeterministic(if (args.isNull) Cbor.EMPTY_MAP else args))

    internal fun sortedList(list: List<String>): Cbor {
        if (!isSortedUnique(list)) throw Unsorted(list)
        return Cbor.Array(list.map { Cbor.Text(it) })
    }

    /** Sorted as Go sorts strings, by their bytes, with no repeats. */
    public fun isSortedUnique(list: List<String>): Boolean = list.zipWithNext().all { (a, b) -> compareUtf8(a, b) < 0 }

    /** Sorted as Go sorts strings, with repeats gone. */
    public fun sorted(list: Iterable<String>): List<String> = list.toSet().sortedWith(::compareUtf8)

    /**
     * Whether [sig], r ‖ s, is [pub]'s ECDSA P-256 signature over SHA-256 of
     * [message]. It refuses what CryptoKit refuses: a key that is not a
     * point on the curve, r or s of zero or not below the group order.
     */
    public fun verify(pub: ByteArray, message: ByteArray, sig: ByteArray): Boolean =
        pub.size == PUB_BYTES && sig.size == SIG_BYTES && P256.verify(pub, message, sig)

    private fun compareUtf8(a: String, b: String): Int {
        val x = a.encodeToByteArray()
        val y = b.encodeToByteArray()
        for (i in 0 until minOf(x.size, y.size)) {
            val d = (x[i].toInt() and 0xff) - (y[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return x.size - y.size
    }
}

/**
 * The box and the phone an approval belongs to: the box's X25519 static
 * key, as in the pairing QR code, and the signing phone's device id on that
 * box. A signature for one box is worth nothing at another.
 */
public class SignedFor(boxKey: ByteArray, public val deviceID: String) {
    private val box = boxKey.copyOf()

    /** A copy. */
    public val boxKey: ByteArray get() = box.copyOf()

    public fun copy(boxKey: ByteArray = box, deviceID: String = this.deviceID): SignedFor = SignedFor(boxKey, deviceID)

    override fun equals(other: Any?): Boolean = other is SignedFor && box.contentEquals(other.box) && deviceID == other.deviceID

    override fun hashCode(): Int = box.contentHashCode() * 31 + deviceID.hashCode()

    override fun toString(): String = "SignedFor(deviceID=$deviceID)"
}

/**
 * Something that signs approvals: the phone's Keystore key behind a
 * fingerprint or face in the app, a software key in tests. [sign] returns
 * r ‖ s and hashes the bytes itself.
 *
 * Swift's `sign` is synchronous, because one Face ID evaluated before it
 * covers every signature of an approval. Android's key asks for the
 * biometric on every use (a `BiometricPrompt` with a `CryptoObject` over
 * that one signature), so here [sign] suspends while the sheet is up.
 * Every caller on iPhone signs inside an `async` function, so the access
 * model's port keeps its shape.
 */
public interface ApprovalSigner {
    /** SEC1 uncompressed, 65 bytes. */
    public val publicKey: ByteArray

    public suspend fun sign(message: ByteArray): ByteArray
}

/**
 * A P-256 key in memory. Tests, previews and the simulated box use it;
 * the app's own key lives in the Android Keystore.
 */
public class SoftwareSigner(raw: ByteArray) : ApprovalSigner {
    private val scalar = raw.copyOf()
    private val key = P256.SigningKey(scalar)

    /** A new random key, as CryptoKit's `P256.Signing.PrivateKey()` makes one. */
    public constructor() : this(randomScalar())

    override val publicKey: ByteArray get() = key.publicKey

    /** The private scalar, for a store that keeps a software key. */
    public val rawKey: ByteArray get() = scalar.copyOf()

    override suspend fun sign(message: ByteArray): ByteArray = signNow(message)

    /**
     * The same signature without suspending, for the simulated box and
     * FTW Cloud, which sign as they build a message. Only a key in memory
     * can.
     */
    public fun signNow(message: ByteArray): ByteArray = key.sign(message)

    override fun toString(): String = "SoftwareSigner($key)"

    private companion object {
        private val random = SecureRandom()

        /** Rejection sampling: the rare 32 bytes of zero or of n or more are drawn again. */
        fun randomScalar(): ByteArray {
            while (true) {
                val candidate = ByteArray(P256.SCALAR_BYTES).also { random.nextBytes(it) }
                try {
                    P256.SigningKey(candidate)
                    return candidate
                } catch (_: P256.P256Exception) {
                    // Zero or past the order: draw again.
                }
            }
        }
    }
}

// Deterministic CBOR

/**
 * RFC 8949 section 4.2.1, as the box's encoder writes it: every map's keys
 * in the bytewise order of their own encoding, at every depth. The rest of
 * core deterministic encoding (shortest integers and lengths, the shortest
 * float that keeps the value, no indefinite lengths) is how [encodeCbor]
 * always writes.
 */
public fun encodeDeterministic(value: Cbor): ByteArray = encodeCbor(value.deterministic)

/** The same value with every map in deterministic order. */
public val Cbor.deterministic: Cbor
    get() = when (this) {
        is Cbor.Array -> Cbor.Array(items.map { it.deterministic })
        is Cbor.Map -> Cbor.Map(
            entries
                .map { e -> encodeCbor(e.key.deterministic) to Cbor.Entry(e.key.deterministic, e.value.deterministic) }
                .sortedWith { a, b -> compareBytes(a.first, b.first) }
                .map { it.second },
        )
        is Cbor.Tagged -> Cbor.Tagged(tag, value.deterministic)
        else -> this
    }

/** Swift's `lexicographicallyPrecedes` on bytes: unsigned, a prefix first. */
private fun compareBytes(x: ByteArray, y: ByteArray): Int {
    for (i in 0 until minOf(x.size, y.size)) {
        val d = (x[i].toInt() and 0xff) - (y[i].toInt() and 0xff)
        if (d != 0) return d
    }
    return x.size - y.size
}
