package energy.ftw.kit.nearby

import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.concat
import energy.ftw.wire.support.get
import energy.ftw.wire.support.isNull
import energy.ftw.wire.support.number
import energy.ftw.wire.support.randomBytes
import energy.ftw.wire.support.string
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * A new box says over Bluetooth that it is here, so the phone beside it
 * pairs without the box's page. The box hands the phone the v3 pairing
 * link its Settings QR shows, sealed to a key the phone made for this one
 * ask. The link then takes the path a scanned QR takes.
 *
 * The iPhone's twin is `FTWKit/Nearby/NearbyWire.swift`; the box's side is
 * `go/internal/nearby/wire.go` in srcfl/ftw. All three open the same
 * vector, made outside any of them.
 */
public object NearbyWire {
    /** The box's setup service, advertised only while the box has no owner. */
    public const val SERVICE: String = "7B1F0001-6C5E-4F2A-9D3B-F7A2E5C40B17"

    /** Read: what the box says of itself, as JSON ([Info]). */
    public const val INFO: String = "7B1F0002-6C5E-4F2A-9D3B-F7A2E5C40B17"

    /** Write the ask here; the reply comes back as notifications. */
    public const val PAIR: String = "7B1F0003-6C5E-4F2A-9D3B-F7A2E5C40B17"

    public const val VERSION: Byte = 1
    internal const val REFUSED: Byte = 0
    internal const val KEY_BYTES: Int = 32
    internal val label: ByteArray = "ftw.nearby.pair.v1".toByteArray(Charsets.UTF_8)

    /** A pairing link is a few hundred bytes; nothing near this is one. */
    internal const val LONGEST: Int = 4_096

    /** ChaCha20-Poly1305's nonce, which leads a sealed box as CryptoKit combines it. */
    private const val NONCE_BYTES: Int = 12
    private const val TAG_BYTES: Int = 16

    /**
     * What a box says of itself before anyone pairs. Read in the clear, so
     * it holds nothing a stranger in range may not know.
     */
    public data class Info(
        /** The protocol version the box speaks. */
        val v: Int = VERSION.toInt(),
        /** This box's own name, as on its label. */
        val name: String,
        /** `new` while the box has no owner. Only a new box pairs this way. */
        val state: String,
        /**
         * The box has a way out to the internet, which a phone pairs
         * through. A box too old to say is taken as online.
         */
        val online: Boolean? = null,
        /**
         * How the last network a phone gave went: `joining`, `joined`,
         * `password`, `notfound`, `address` or `failed`.
         */
        val wifi: String? = null,
    ) {
        val isNew: Boolean get() = v == VERSION.toInt() && state == "new"
        val isOnline: Boolean get() = online ?: true
    }

    /** Reads what the box says. A field of the wrong kind is no answer at all, as Swift's decoder has it. */
    public fun info(data: ByteArray): Info {
        if (data.size > 512) throw Fault.Malformed()
        val json = try {
            Json.parseToJsonElement(data.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            throw Fault.Malformed()
        }
        if (json !is JsonObject) throw Fault.Malformed()
        val v = json["v"]?.number?.takeIf { it == Math.floor(it) && it in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble() }?.toInt()
            ?: throw Fault.Malformed()
        val name = json["name"]?.string ?: throw Fault.Malformed()
        val state = json["state"]?.string ?: throw Fault.Malformed()
        val online = json.optional("online") { it.bool }
        val wifi = json.optional("wifi") { it.string }
        if (name.isEmpty() || name.codePointCount(0, name.length) > 32) throw Fault.Malformed()
        return Info(v, name, state, online, wifi)
    }

    /** A field that may be absent or null; present, it must be of its kind. */
    private fun <T : Any> JsonElement.optional(key: String, read: (JsonElement) -> T?): T? {
        val field = this[key] ?: return null
        if (field.isNull) return null
        return read(field) ?: throw Fault.Malformed()
    }

    public sealed class Fault(message: String) : Exception(message) {
        /** The bytes are not this protocol's, or were changed on the way. */
        public class Malformed : Fault("not a reply of this protocol")

        /** The box said no, with its reason: `owned`, `busy`, `offline` or `failed`. */
        public class Refused(public val reason: String) : Fault("the box said no: $reason")
    }

    /** One ask for a pairing link. The key lives as long as the ask. */
    public class Ask internal constructor(private val key: Primitives.KeyPair) {
        public constructor() : this(Primitives.generateKeyPair())

        /** What the phone writes: the version, then its public key. */
        public val request: ByteArray get() = byteArrayOf(VERSION) + key.publicKey

        /**
         * The link in the box's reply. Only the holder of this ask's key
         * opens it.
         */
        public fun open(reply: ByteArray): String {
            val kind = reply.firstOrNull() ?: throw Fault.Malformed()
            if (kind == REFUSED) {
                throw Fault.Refused(reply.copyOfRange(1, minOf(reply.size, 33)).toString(Charsets.UTF_8))
            }
            if (kind != VERSION || reply.size <= 1 + KEY_BYTES) throw Fault.Malformed()
            val boxKey = reply.copyOfRange(1, 1 + KEY_BYTES)
            val sealed = reply.copyOfRange(1 + KEY_BYTES, reply.size)
            try {
                if (sealed.size < NONCE_BYTES + TAG_BYTES) throw Fault.Malformed()
                val secret = secret(key.secretKey, boxKey, phone = key.publicKey, box = boxKey)
                val plain = Primitives.chachaOpen(
                    secret, sealed.copyOfRange(0, NONCE_BYTES), ByteArray(0), sealed.copyOfRange(NONCE_BYTES, sealed.size),
                )
                val link = strictUtf8(plain)
                if (link.isNullOrEmpty()) throw Fault.Malformed()
                return link
            } catch (fault: Fault) {
                throw fault
            } catch (_: Exception) {
                throw Fault.Malformed()
            }
        }

        internal companion object {
            /** With a given key, for a test vector. */
            internal fun withKey(rawKey: ByteArray): Ask = Ask(Primitives.keyPairFromSecret(rawKey))
        }
    }

    /** The box's side: the link sealed to the key in the phone's request. */
    public fun answer(request: ByteArray, link: String): ByteArray {
        if (request.size != 1 + KEY_BYTES || request[0] != VERSION) throw Fault.Malformed()
        val phoneKey = request.copyOfRange(1, request.size)
        try {
            val mine = Primitives.generateKeyPair()
            val boxKey = mine.publicKey
            val secret = secret(mine.secretKey, phoneKey, phone = phoneKey, box = boxKey)
            val nonce = randomBytes(NONCE_BYTES)
            val sealed = Primitives.chachaSeal(secret, nonce, ByteArray(0), link.toByteArray(Charsets.UTF_8))
            return concat(byteArrayOf(VERSION), boxKey, nonce, sealed)
        } catch (_: Exception) {
            throw Fault.Malformed()
        }
    }

    /** The box's no, with one short word for why. */
    public fun refusal(reason: String): ByteArray {
        val word = reason.toByteArray(Charsets.UTF_8)
        return byteArrayOf(REFUSED) + word.copyOfRange(0, minOf(word.size, 32))
    }

    /**
     * One key for one ask: both public keys salt it, so a reply to another
     * ask never opens.
     */
    private fun secret(mine: ByteArray, theirs: ByteArray, phone: ByteArray, box: ByteArray): ByteArray =
        Primitives.hkdf(Primitives.x25519(mine, theirs), salt = phone + box, info = label, length = 32)

    /** Text only when the bytes are UTF-8, as Swift's `String(data:encoding:)`. */
    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        null
    }

    /**
     * A reply is longer than one notification: two bytes of length, then
     * the reply, cut to what the link carries at a time.
     */
    public fun chunks(reply: ByteArray, size: Int): List<ByteArray> {
        val framed = byteArrayOf((reply.size shr 8).toByte(), (reply.size and 0xff).toByte()) + reply
        val step = maxOf(size, 3)
        return (framed.indices step step).map { framed.copyOfRange(it, minOf(it + step, framed.size)) }
    }

    /** Puts a reply together again from its notifications. */
    public class Assembler {
        private var bytes = ByteArray(0)

        /** The whole reply once its last piece is in; null until then. */
        public fun add(chunk: ByteArray): ByteArray? {
            bytes += chunk
            if (bytes.size < 2) return null
            val length = (bytes[0].toInt() and 0xff shl 8) or (bytes[1].toInt() and 0xff)
            if (length <= 0 || length > LONGEST || bytes.size > length + 2) throw Fault.Malformed()
            return if (bytes.size == length + 2) bytes.copyOfRange(2, bytes.size) else null
        }
    }
}
