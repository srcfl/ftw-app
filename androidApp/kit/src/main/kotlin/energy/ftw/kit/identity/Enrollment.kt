package energy.ftw.kit.identity

import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.support.UrlParts
import energy.ftw.shared.CloudKeys
import energy.ftw.wire.support.Base64url

/**
 * The pairing payload.
 *
 *     https://app.ftw.energy/p#v2.<box_noise_pub>.<pairing_code>.<lan_hint>.<rendezvous_secret>
 *     https://app.ftw.energy/p#v3.<box_noise_pub>.<pairing_code>.<lan_hint>.<rendezvous_secret>.<home>
 *
 * v3 is v2 with the home id at FTW Cloud, base64url of its 26 characters,
 * so a new phone can reach the box through FTW Cloud before any session
 * with it (srcfl/ftw `docs/protocol-cloud.md`, "Pairing through the
 * service"). Both are read.
 *
 * Everything after `#` is a fragment and never sent in a request, so the
 * trust anchor reaches the phone from the box: a QR, a link, a paste, or a
 * local code exchange. It reaches no cloud server on the way.
 */
public class Enrollment(
    boxStaticPublic: ByteArray,
    pairingCode: ByteArray,
    /** Where the box believes it can be reached on the LAN. May be empty. */
    public val lanHint: String,
    rendezvousSecret: ByteArray,
    /** The home id at FTW Cloud. Null from a v2 code. */
    public val home: String? = null,
) {
    private val box = boxStaticPublic.copyOf()
    private val code = pairingCode.copyOf()
    private val secret = rendezvousSecret.copyOf()

    /** The box's Noise static public key. The trust anchor. A copy. */
    public val boxStaticPublic: ByteArray get() = box.copyOf()

    /** Single use. The box refuses it a second time. Never log this. A copy. */
    public val pairingCode: ByteArray get() = code.copyOf()

    /** The long-lived secret the rotating relay handle is derived from. A copy. */
    public val rendezvousSecret: ByteArray get() = secret.copyOf()

    public fun copy(
        boxStaticPublic: ByteArray = box,
        pairingCode: ByteArray = code,
        lanHint: String = this.lanHint,
        rendezvousSecret: ByteArray = secret,
        home: String? = this.home,
    ): Enrollment = Enrollment(boxStaticPublic, pairingCode, lanHint, rendezvousSecret, home)

    /** The inverse, for tests and the loopback box: v3 when it names a home, else v2. */
    public fun url(): String {
        val segments = mutableListOf(
            if (home == null) "v2" else "v3",
            Base64url.encode(box),
            Base64url.encode(code),
            Base64url.encode(lanHint.encodeToByteArray()),
            Base64url.encode(secret),
        )
        home?.let { segments.add(Base64url.encode(it.encodeToByteArray())) }
        return "https://$HOST$PATH#${segments.joinToString(".")}"
    }

    override fun equals(other: Any?): Boolean =
        other is Enrollment && box.contentEquals(other.box) && code.contentEquals(other.code) && lanHint == other.lanHint &&
            secret.contentEquals(other.secret) && home == other.home

    override fun hashCode(): Int = listOf(box.contentHashCode(), lanHint, home).hashCode()

    /** Leaves the pairing code and the secret out. */
    override fun toString(): String = "Enrollment(lanHint=$lanHint, home=$home)"

    public companion object {
        /** The newest version this app reads; it reads `v2` too. */
        public const val VERSION: String = "v3"
        public val VERSIONS: Set<String> = setOf("v2", "v3")
        public const val HOST: String = Origin.APP_HOST
        public const val PATH: String = "/p"
        public const val BOX_KEY_BYTES: Int = 32
        public const val PAIRING_CODE_BYTES: Int = 16
        public const val RENDEZVOUS_SECRET_BYTES: Int = 32
        public const val MAX_LAN_HINT_CHARS: Int = 64

        /**
         * Parse whatever a camera, a paste or a link handed over: a full URL
         * or just the fragment. Throws [EnrollmentError].
         */
        public fun parseScanned(raw: String): Enrollment {
            val text = raw.trim()
            if (text.isEmpty()) throw EnrollmentError("E_QR_NOT_FTW", "nothing scanned", "That code did not scan. Try again.")
            return if (text.startsWith("#")) parseFragment(text) else parseUrl(text)
        }

        /** Throws [EnrollmentError]. */
        public fun parseUrl(raw: String): Enrollment {
            val url = UrlParts.parse(raw)
            val scheme = url?.scheme ?: throw EnrollmentError("E_QR_NOT_FTW", "not a URL", EnrollmentError.WRONG_CODE)
            if (scheme.lowercase() != "https") {
                throw EnrollmentError("E_QR_NOT_FTW", "scheme $scheme is not https", EnrollmentError.WRONG_CODE)
            }
            if (url.host?.lowercase() != HOST || url.port != null || url.userInfo != null) {
                throw EnrollmentError("E_QR_NOT_FTW", "host is not FTW", EnrollmentError.WRONG_CODE)
            }
            if (url.path != PATH) {
                throw EnrollmentError("E_QR_NOT_FTW", "path ${url.path} is not $PATH", EnrollmentError.WRONG_CODE)
            }
            // The fragment as written, not percent-decoded: every segment is
            // base64url and a decoded one would be a different string.
            val hash = raw.indexOf('#')
            if (hash < 0) throw EnrollmentError("E_QR_NOT_FTW", "no fragment", EnrollmentError.WRONG_CODE)
            return parseFragment(raw.substring(hash))
        }

        /** Throws [EnrollmentError]. */
        public fun parseFragment(raw: String): Enrollment {
            val body = raw.removePrefix("#")
            if (body.isEmpty()) throw EnrollmentError("E_QR_NOT_FTW", "empty fragment", EnrollmentError.WRONG_CODE)
            val parts = body.split('.')
            val v = parts[0]

            // Version before shape, and which side is behind decides the
            // sentence. Telling someone to update the wrong thing is worse than
            // saying nothing.
            if (v !in VERSIONS) {
                val digits = v.drop(1)
                val n = if (v.length > 1 && v.startsWith("v") && digits.all { it in '0'..'9' }) digits.toLongOrNull() else null
                if (n != null) {
                    val ours = VERSION.drop(1).toLong()
                    throw EnrollmentError("E_QR_VERSION", "payload version $v", if (n < ours) EnrollmentError.BOX_TOO_OLD else EnrollmentError.APP_TOO_OLD)
                }
                throw EnrollmentError("E_QR_NOT_FTW", "fragment does not start with a version", EnrollmentError.WRONG_CODE)
            }
            val expected = if (v == "v2") 5 else 6
            if (parts.size != expected) {
                throw EnrollmentError("E_QR_SHAPE", "${parts.size} segments, expected $expected", EnrollmentError.SCAN_AGAIN)
            }

            val box = segment(parts[1])
            val code = segment(parts[2])
            val hintBytes = segment(parts[3])
            val secret = segment(parts[4])

            if (box.size != BOX_KEY_BYTES) {
                throw EnrollmentError("E_QR_KEY", "box key is ${box.size} bytes", EnrollmentError.SCAN_AGAIN)
            }
            if (code.size != PAIRING_CODE_BYTES) {
                throw EnrollmentError("E_QR_CODE", "pairing code is ${code.size} bytes", EnrollmentError.SCAN_AGAIN)
            }
            // The hint becomes a connection target later, so it is checked here.
            val hint = utf8(hintBytes)
            if (hint == null || hint.length > MAX_LAN_HINT_CHARS || !hint.all { it.code in 0x21..0x7e }) {
                throw EnrollmentError("E_QR_HINT", "lan hint is not a plain address", EnrollmentError.SCAN_AGAIN)
            }
            // Downstream this is HKDF input keying material, and a short secret
            // there is a handle an attacker can enumerate.
            if (secret.size != RENDEZVOUS_SECRET_BYTES) {
                throw EnrollmentError("E_QR_SECRET", "rendezvous secret is ${secret.size} bytes", EnrollmentError.SCAN_AGAIN)
            }
            var home: String? = null
            if (parts.size == 6) {
                // Where the phone dials FTW Cloud, so only a home id the
                // service could have cut is taken.
                val named = utf8(segment(parts[5]))
                if (named == null || !CloudKeys.isHomeID(named)) {
                    throw EnrollmentError("E_QR_HOME", "home is not a home id", EnrollmentError.SCAN_AGAIN)
                }
                home = named
            }
            return Enrollment(box, code, hint, secret, home)
        }

        private fun segment(s: String): ByteArray = try {
            Base64url.decode(s)
        } catch (_: Base64url.DecodeException) {
            throw EnrollmentError("E_QR_ENCODING", "segment is not base64url", EnrollmentError.SCAN_AGAIN)
        }

        /**
         * Strict UTF-8, as `String(bytes:encoding: .utf8)`, which drops one
         * leading byte order mark; this drops it too.
         */
        private fun utf8(bytes: ByteArray): String? {
            val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
            return try {
                bytes.decodeToString(start, bytes.size, throwOnInvalidSequence = true)
            } catch (_: java.nio.charset.CharacterCodingException) {
                null
            }
        }
    }
}

/** An error that carries a sentence the person holding the phone can act on. */
public interface HelpfulError {
    public val help: String
}

/**
 * What the user does next. Never which check failed. [english] is the
 * sentence as thrown; [help] says it in the app's language.
 */
public class EnrollmentError(
    public val code: String,
    message: String,
    private val english: String,
) : Exception(message), HelpfulError {
    override val message: String get() = super.message ?: ""

    override val help: String get() = NodeWords.text(english)

    /** The box is newer than this app, so the way on is the app's store. */
    public val updatesApp: Boolean get() = english == APP_TOO_OLD

    override fun equals(other: Any?): Boolean = other is EnrollmentError && code == other.code && message == other.message && english == other.english

    override fun hashCode(): Int = listOf(code, message, english).hashCode()

    public companion object {
        internal const val SCAN_AGAIN = "That code did not read cleanly. Hold the phone steady and scan it again."
        internal const val WRONG_CODE =
            "That is not an FTW pairing code. On the box's page, open Settings → FTW app, choose Show pairing code and scan the QR shown there."
        internal const val APP_TOO_OLD = "This box needs a newer version of the app. Update the app, then scan again."
        internal const val BOX_TOO_OLD =
            "This box needs a software update before it can pair. On the box's page open More → Version and choose Update FTW, or in Home Assistant open Settings → Updates. Then scan again."
    }
}
