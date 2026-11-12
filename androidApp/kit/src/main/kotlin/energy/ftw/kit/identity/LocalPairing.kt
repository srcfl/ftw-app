package energy.ftw.kit.identity

import energy.ftw.kit.HttpReply
import energy.ftw.kit.HttpRequest
import energy.ftw.kit.HttpSend
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.support.UrlParts
import energy.ftw.kit.support.encoded
import energy.ftw.kit.support.parseJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

/**
 * A short code is exchanged directly with the box on the home network.
 * Its full enrollment link then follows the same path as a camera scan.
 *
 * [send] is the platform's HTTP. Swift's default is [request]; here `:app`
 * passes it, run off the main thread, since [request] blocks.
 */
public class LocalPairing(private val send: HttpSend) {
    /**
     * The pairing link the box gave for [code], checked to parse. Throws
     * [LocalPairingException].
     */
    public suspend fun redeem(address: String, code: String, password: String = ""): String {
        val input = input(address, code)
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = "application/json"
        if (password.isNotEmpty()) headers["Authorization"] = "Bearer $password"
        val body = buildJsonObject {
            put("kind", "claim")
            put("code", input.code)
        }.encoded()
        val reply = try {
            send.send(HttpRequest(input.url, "POST", headers, body, timeoutMs = 20_000))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw LocalPairingException(LocalPairingError.UNREACHABLE)
        }
        if (reply.status == 401) throw LocalPairingException(LocalPairingError.PASSWORD)
        if (reply.status != 200) {
            throw LocalPairingException(if (reply.status == 400) LocalPairingError.CODE else LocalPairingError.UNAVAILABLE)
        }
        val data = reply.body
        val url = if (data.size < MAX_REPLY_BYTES) {
            ((parseJson(data) as? JsonObject)?.get("url") as? JsonPrimitive)?.takeIf { it.isString }?.content
        } else {
            null
        }
        if (url == null || !parses(url)) throw LocalPairingException(LocalPairingError.UNAVAILABLE)
        return url
    }

    internal data class Input(val url: String, val code: String)

    public companion object {
        /** A reply this long or longer is no pairing link. */
        public const val MAX_REPLY_BYTES: Int = 8_192

        private const val CODE_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

        /**
         * Copying the code on the box includes its address as a fragment. The
         * code never becomes a URL path or query, including while it is pasted.
         */
        internal fun input(address: String, code: String): Input {
            var host = address.trim()
            var typed = code.trim()
            val pasted = UrlParts.parse(typed)
            if (pasted?.scheme != null) {
                val fragment = pasted.fragment
                if (fragment != null) {
                    host = typed.substringBefore('#')
                    typed = fragment
                }
            }
            val canonical = typed.uppercase().filter { !it.isWhitespace() && it != '-' }
                .replace("O", "0")
                .replace("I", "1")
                .replace("L", "1")
            if (canonical.length != 8 || !canonical.all { it in CODE_ALPHABET }) throw LocalPairingException(LocalPairingError.CODE)
            if (!host.contains("://")) host = "http://$host"
            val target = UrlParts.parse(host) ?: throw LocalPairingException(LocalPairingError.ADDRESS)
            val hostname = target.host
            val port = target.port
            val path = target.path
            if (target.scheme?.lowercase() !in setOf("http", "https") ||
                hostname == null || !localHost(hostname) ||
                target.userInfo != null || target.rawQuery != null || target.rawFragment != null ||
                !(path == "" || path == "/") ||
                (port != null && port !in 1..65535)
            ) {
                throw LocalPairingException(LocalPairingError.ADDRESS)
            }
            return Input("${target.scheme}://${target.rawAuthority}/api/app-link/pairing", canonical)
        }

        /** Private, link-local and loopback addresses, and the names a home network gives itself. */
        internal fun localHost(host: String): Boolean {
            val name = host.lowercase().trim('[', ']')
            if (name == "localhost" || name.endsWith(".local") || name.endsWith(".localhost") || name.endsWith(".home.arpa")) return true
            ipv4(name)?.let { b ->
                return b[0] == 10 || b[0] == 127 || (b[0] == 172 && b[1] in 16..31) ||
                    (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
            }
            ipv6(name)?.let { b ->
                val loopback = (0 until 15).all { b[it] == 0 } && b[15] == 1
                return loopback || b[0] and 0xfe == 0xfc || (b[0] == 0xfe && b[1] and 0xc0 == 0x80)
            }
            return false
        }

        /** Four decimal octets, 0 to 255, without leading zeros, as `inet_pton` reads them. */
        internal fun ipv4(s: String): IntArray? {
            val parts = s.split('.')
            if (parts.size != 4) return null
            val out = IntArray(4)
            for ((i, p) in parts.withIndex()) {
                if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' } || (p.length > 1 && p[0] == '0')) return null
                out[i] = p.toInt().takeIf { it <= 255 } ?: return null
            }
            return out
        }

        /**
         * The 16 bytes of an IPv6 address in text: hex groups, one `::` at
         * most, a dotted IPv4 tail, and a zone after `%`.
         */
        internal fun ipv6(s: String): IntArray? {
            val zone = s.indexOf('%')
            val text = if (zone >= 0) {
                if (zone == s.length - 1) return null
                s.substring(0, zone)
            } else {
                s
            }
            val gap = text.indexOf("::")
            val groups: List<Int>
            if (gap >= 0) {
                if (text.indexOf("::", gap + 1) >= 0) return null
                val tail = text.substring(gap + 2)
                val head = groups(text.substring(0, gap), v4Last = false) ?: return null
                val rest = groups(tail, v4Last = true) ?: return null
                if (head.size + rest.size > 7) return null
                groups = head + List(8 - head.size - rest.size) { 0 } + rest
            } else {
                groups = groups(text, v4Last = true)?.takeIf { it.size == 8 } ?: return null
            }
            val out = IntArray(16)
            for ((i, g) in groups.withIndex()) {
                out[2 * i] = g shr 8
                out[2 * i + 1] = g and 0xff
            }
            return out
        }

        private fun groups(text: String, v4Last: Boolean): List<Int>? {
            if (text.isEmpty()) return emptyList()
            val pieces = text.split(':')
            val out = ArrayList<Int>()
            for ((i, p) in pieces.withIndex()) {
                if (v4Last && i == pieces.size - 1 && '.' in p) {
                    val v4 = ipv4(p) ?: return null
                    out.add(v4[0] shl 8 or v4[1])
                    out.add(v4[2] shl 8 or v4[3])
                } else {
                    if (p.isEmpty() || p.length > 4 || !p.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
                    out.add(p.toInt(16))
                }
            }
            return out
        }

        private fun parses(url: String): Boolean = try {
            Enrollment.parseScanned(url)
            true
        } catch (_: EnrollmentError) {
            false
        }

        /**
         * The plain HTTP request [redeem] needs, on the JDK's and Android's
         * own `HttpURLConnection`, with the guards Swift's `request` has: no
         * redirect is followed (a 3xx comes back as itself), no cache, and the
         * request's time limit. It reads at most [MAX_REPLY_BYTES] bytes of
         * the body, which is all [redeem] ever takes. It blocks: call it off
         * the main thread. On Android the app's network security config must
         * allow cleartext to the box.
         */
        public fun request(request: HttpRequest): HttpReply {
            val connection = URL(request.url).openConnection() as? HttpURLConnection ?: throw IOException("not an HTTP URL")
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = request.timeoutMs.toInt()
                connection.readTimeout = request.timeoutMs.toInt()
                connection.requestMethod = request.method
                for ((k, v) in request.headers) connection.setRequestProperty(k, v)
                val body = request.body
                if (body != null) {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                }
                val status = connection.responseCode
                val stream = if (status >= 400) connection.errorStream else connection.inputStream
                val data = stream?.use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(4096)
                    while (buffer.size() <= MAX_REPLY_BYTES) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        buffer.write(chunk, 0, n)
                    }
                    buffer.toByteArray()
                } ?: ByteArray(0)
                return HttpReply(status, data)
            } finally {
                connection.disconnect()
            }
        }
    }
}

/** Why a short code did not pair. Each says what to do now. */
public enum class LocalPairingError : HelpfulError {
    ADDRESS,
    CODE,
    PASSWORD,
    UNREACHABLE,
    UNAVAILABLE,
    ;

    override val help: String
        get() = NodeWords.text(
            when (this) {
                ADDRESS -> "Enter the box address shown beside the pairing code, for example ftw.local:8080."
                CODE -> "That code has expired, was used or is incorrect. Make a new pairing code in Settings → FTW app."
                PASSWORD -> "Enter the house password you use in the box's dashboard."
                UNREACHABLE -> "Could not reach the box. Stay on your home Wi-Fi, check its address and allow Local Network access for FTW in iPhone Settings."
                UNAVAILABLE -> "Could not pair with a code. Update the box, make a new code and try again, or use a picture of its QR."
            },
        )
}

/** A [LocalPairingError] thrown. Swift throws the enum itself; Kotlin throws only exceptions. */
public class LocalPairingException(public val error: LocalPairingError) : Exception(error.name), HelpfulError {
    override val help: String get() = error.help
}
