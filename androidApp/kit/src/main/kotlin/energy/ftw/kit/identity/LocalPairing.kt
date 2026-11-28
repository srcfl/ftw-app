package energy.ftw.kit.identity

import energy.ftw.kit.HttpReply
import energy.ftw.kit.HttpRequest
import energy.ftw.kit.HttpSend
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.support.UrlParts
import energy.ftw.kit.support.encoded
import energy.ftw.kit.support.parseJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException

/**
 * A short code is exchanged directly with the box on the home network.
 * Its full enrollment link then follows the same path as a camera scan.
 *
 * [send] is the platform's HTTP. Swift's default is [request]; here `:app`
 * passes it, or its own sender that keeps the same rules ([HttpSend]).
 *
 * The box answers in plain HTTP on the home network. Android refuses
 * cleartext by default and its network security config cannot name the
 * private address ranges, so the app allows cleartext as a whole
 * (`app/src/main/res/xml/network_security_config.xml`) and [request] is
 * the guard: it sends plain HTTP only to a host [localHost] calls local,
 * as the iPhone's `NSAllowsLocalNetworking` allows it there alone.
 */
public class LocalPairing(private val send: HttpSend) {
    /**
     * The pairing link the box gave for [code], checked to parse. Throws
     * [LocalPairingException].
     */
    public suspend fun redeem(address: String, code: String, password: String = ""): String {
        val input = input(address, code)
        // A header carries printable ASCII only. CR, LF or a letter outside
        // ASCII would make the platform throw, which would read as no answer.
        if (!password.all { it in ' '..'~' }) throw LocalPairingException(LocalPairingError.PASSWORD)
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = "application/json"
        if (password.isNotEmpty()) headers["Authorization"] = "Bearer $password"
        val body = buildJsonObject {
            put("kind", "claim")
            put("code", input.code)
        }.encoded()
        val reply = try {
            send.send(
                HttpRequest(
                    input.url, "POST", headers, body,
                    timeoutMs = 20_000, deadlineMs = DEADLINE_MS, maxReplyBytes = MAX_REPLY_BYTES,
                ),
            )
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

    internal data class Input(val url: String, val code: String) {
        /** Leaves out the code, which pairs a phone with the box. */
        override fun toString(): String = "Input(url=$url)"
    }

    /** How a name becomes addresses. A seam for tests; the app uses the system's. */
    public fun interface Resolver {
        /** Every address [host] resolves to. Throws [IOException] when it resolves to none. */
        public fun addresses(host: String): List<InetAddress>

        public companion object {
            public val SYSTEM: Resolver = Resolver { InetAddress.getAllByName(it).toList() }
        }
    }

    public companion object {
        /** A reply this long or longer is no pairing link. */
        public const val MAX_REPLY_BYTES: Int = 8_192

        /** The whole exchange, start to end: Swift's `timeoutIntervalForResource`. */
        public const val DEADLINE_MS: Long = 30_000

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
            val scheme = target.scheme?.lowercase()
            val authority = target.rawAuthority
            val raw = target.rawHost
            val port = target.port
            val path = target.path
            if (scheme !in setOf("http", "https") || authority == null || raw == null ||
                target.userInfo != null || target.rawQuery != null || target.rawFragment != null ||
                !(path == "" || path == "/") ||
                (port != null && port !in 1..65535)
            ) {
                throw LocalPairingException(LocalPairingError.ADDRESS)
            }
            val sent = sentHost(raw, bracketed = authority.startsWith("[")) ?: throw LocalPairingException(LocalPairingError.ADDRESS)
            return Input("$scheme://$sent${port?.let { ":$it" } ?: ""}/api/app-link/pairing", canonical)
        }

        /**
         * The host as it goes out, or null when [localHost] does not approve
         * it. The guard reads what is sent, never a decoded copy: a `%`
         * escape is refused except as an IPv6 zone (`%25` and the zone's
         * name), brackets hold an IPv6 literal and nothing else, and a name
         * is plain ASCII letters, digits, `-`, `.` and `_`.
         */
        internal fun sentHost(raw: String, bracketed: Boolean): String? {
            if (!bracketed) {
                val name = raw.lowercase()
                if (!name.all { it in 'a'..'z' || it in '0'..'9' || it in "-._" }) return null
                return name.takeIf { localHost(it) }
            }
            val zoneAt = raw.indexOf('%')
            val address = (if (zoneAt < 0) raw else raw.substring(0, zoneAt)).lowercase()
            val zone = if (zoneAt < 0) null else raw.substring(zoneAt)
            if (zone != null && (!zone.startsWith("%25") || zone.length == 3 || !zone.substring(3).all { it in ZONE_CHARS })) return null
            val literal = address + (zone?.let { "%" + it.substring(3) } ?: "")
            if (ipv6(literal) == null || !localHost(literal)) return null
            return "[" + address + (zone ?: "") + "]"
        }

        /** RFC 6874: a zone's name is unreserved characters. */
        private const val ZONE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

        /** Private, link-local and loopback addresses, and the names a home network gives itself. */
        internal fun localHost(host: String): Boolean {
            val name = host.lowercase().trim('[', ']')
            if (name == "localhost" || name.endsWith(".local") || name.endsWith(".localhost") || name.endsWith(".home.arpa")) return true
            ipv4(name)?.let { b -> return localV4(b) }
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
         * own `HttpURLConnection`, keeping every rule [HttpRequest] carries
         * as Swift's `request` keeps them: no redirect is followed (a 3xx
         * comes back as itself), no proxy, no cache, at most
         * [HttpRequest.maxReplyBytes] plus one byte of the body, the time
         * without bytes, and the deadline for the whole exchange. It stops
         * when its coroutine is cancelled, closing the connection. The
         * blocking part runs on [Dispatchers.IO]. Throws [IOException] when
         * no answer came in time.
         *
         * Plain HTTP goes only to the home network. The app allows
         * cleartext for the short code alone, and this is where that is
         * held: an `http` URL whose host [localHost] does not call local
         * throws [IOException] before anything is sent, and so does one
         * whose name [resolve] answers with any address that is not
         * private, link-local or loopback ([localAddress]), so a `.local`
         * name a network points elsewhere never gets the code or the house
         * password. The connection then goes to the address that was
         * checked, never to a second lookup. The iPhone's `request` has
         * no such check on the addresses.
         */
        public suspend fun request(request: HttpRequest, resolve: Resolver = Resolver.SYSTEM): HttpReply {
            val url = URL(request.url)
            val plain = url.protocol.equals("http", ignoreCase = true)
            if (plain && !localHost(url.host)) throw IOException(NOT_LOCAL)
            val opened = AtomicReference<HttpURLConnection?>(null)
            try {
                return withTimeoutOrNull(request.deadlineMs) {
                    suspendCancellableCoroutine { done ->
                        // Closing the connection is what unblocks a read in progress.
                        done.invokeOnCancellation { opened.get()?.disconnect() }
                        Dispatchers.IO.asExecutor().execute {
                            done.resumeWith(
                                runCatching {
                                    val target = if (plain) pinned(url, resolve) else url
                                    val connection = open(target, request)
                                    opened.set(connection)
                                    if (!done.isActive) throw IOException("cancelled")
                                    exchange(connection, request)
                                },
                            )
                        }
                    }
                } ?: throw IOException("no answer within ${request.deadlineMs} ms")
            } finally {
                opened.get()?.disconnect()
            }
        }

        private const val NOT_LOCAL = "plain HTTP goes only to the home network"

        /**
         * [url] with its host replaced by the address it resolves to, once
         * every address it resolves to is local. Blocks on the resolver.
         */
        private fun pinned(url: URL, resolve: Resolver): URL {
            val addresses = resolve.addresses(url.host.trim('[', ']'))
            if (addresses.isEmpty() || !addresses.all { localAddress(it.address) }) throw IOException(NOT_LOCAL)
            val first = addresses.first()
            val host = if (first is Inet6Address) "[" + first.hostAddress + "]" else first.hostAddress
            return URL(url.protocol, host, url.port, url.file)
        }

        private fun open(url: URL, request: HttpRequest): HttpURLConnection {
            val opened = if (request.useProxy) url.openConnection() else url.openConnection(Proxy.NO_PROXY)
            return opened as? HttpURLConnection ?: throw IOException("not an HTTP URL")
        }

        /**
         * An address on the home network: private, link-local or loopback,
         * in IPv4 or IPv6, an IPv4-mapped IPv6 address by its IPv4 half.
         * The same ranges [localHost] takes as text.
         */
        internal fun localAddress(address: ByteArray): Boolean {
            val b = IntArray(address.size) { address[it].toInt() and 0xff }
            if (b.size == 4) return localV4(b)
            if (b.size != 16) return false
            val mapped = (0 until 10).all { b[it] == 0 } && b[10] == 0xff && b[11] == 0xff
            if (mapped) return localV4(b.copyOfRange(12, 16))
            val loopback = (0 until 15).all { b[it] == 0 } && b[15] == 1
            return loopback || b[0] and 0xfe == 0xfc || (b[0] == 0xfe && b[1] and 0xc0 == 0x80)
        }

        private fun localV4(b: IntArray): Boolean =
            b[0] == 10 || b[0] == 127 || (b[0] == 172 && b[1] in 16..31) || (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)

        /** Blocks on the network. */
        private fun exchange(connection: HttpURLConnection, request: HttpRequest): HttpReply {
            connection.instanceFollowRedirects = request.followRedirects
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
            val limit = request.maxReplyBytes + 1
            val data = stream?.use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (buffer.size() < limit) {
                    val n = input.read(chunk, 0, minOf(chunk.size, limit - buffer.size()))
                    if (n < 0) break
                    buffer.write(chunk, 0, n)
                }
                buffer.toByteArray()
            } ?: ByteArray(0)
            return HttpReply(status, data)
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
                PASSWORD -> "Enter the house password you use on the box's page."
                // Android asks no permission to reach the home network; a VPN
                // on the phone can still keep its traffic off it.
                UNREACHABLE -> "Could not reach the box. Stay on your home Wi-Fi, check its address and pause any VPN on this phone."
                UNAVAILABLE -> "Could not pair with a code. Update the box under More → Version on its page, make a new code and try again, or use a picture of its QR."
            },
        )
}

/** A [LocalPairingError] thrown. Swift throws the enum itself; Kotlin throws only exceptions. */
public class LocalPairingException(public val error: LocalPairingError) : Exception(error.name), HelpfulError {
    override val help: String get() = error.help
}
