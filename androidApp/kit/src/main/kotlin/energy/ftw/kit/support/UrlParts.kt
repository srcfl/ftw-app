package energy.ftw.kit.support

/**
 * A URL split into its parts as Foundation's `URLComponents(string:)`
 * splits one, for the few links this app reads: the pairing link, the
 * box's address on the home network and the consent page's link.
 *
 * RFC 3986, strict: [parse] gives null where `URLComponents(string:)`
 * gives nil, such as for a space, a second `#` or a broken `%` escape.
 * `java.net.URI` is not used: it follows the older RFC 2396 and refuses a
 * host name with `_`, which URLComponents takes.
 */
internal class UrlParts private constructor(
    /** As written, case kept. */
    val scheme: String?,
    /** The part before `@`, as written; null when the authority has no `@`. */
    val userInfo: String?,
    /** The authority as written: user, host and port. Null when there is no `//`. */
    val rawAuthority: String?,
    /** The host as written, without the brackets of an IP literal. */
    val rawHost: String?,
    /** Null when there is no port or it is empty, as URLComponents has it. */
    val port: Int?,
    val rawPath: String,
    /** As written, without `?`; null when there is no `?`. */
    val rawQuery: String?,
    /** As written, without `#`; null when there is no `#`. */
    val rawFragment: String?,
) {
    /** Percent-decoded, as `URLComponents.host` gives it. */
    val host: String? get() = rawHost?.let(::percentDecode)

    /** Percent-decoded, as `URLComponents.path` gives it. */
    val path: String? get() = percentDecode(rawPath)

    /** Percent-decoded, as `URLComponents.fragment` gives it. */
    val fragment: String? get() = rawFragment?.let(::percentDecode)

    companion object {
        private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        private const val SUB_DELIMS = "!$&'()*+,;="
        private const val HEX = "0123456789abcdefABCDEF"

        /** The parts of [text], or null when it is not a URL reference. */
        fun parse(text: String): UrlParts? {
            // RFC 3986 appendix B: scheme, authority, path, query, fragment.
            var rest = text
            var scheme: String? = null
            val colon = rest.indexOf(':')
            val firstStop = rest.indexOfAny(charArrayOf('/', '?', '#'))
            if (colon > 0 && (firstStop < 0 || colon < firstStop)) {
                scheme = rest.substring(0, colon)
                if (!scheme[0].isAsciiLetter() || !scheme.all { it.isAsciiLetter() || it in '0'..'9' || it in "+-." }) return null
                rest = rest.substring(colon + 1)
            } else if (colon == 0) {
                return null
            }

            var fragment: String? = null
            rest.indexOf('#').takeIf { it >= 0 }?.let {
                fragment = rest.substring(it + 1)
                rest = rest.substring(0, it)
            }
            var query: String? = null
            rest.indexOf('?').takeIf { it >= 0 }?.let {
                query = rest.substring(it + 1)
                rest = rest.substring(0, it)
            }

            var authority: String? = null
            var userInfo: String? = null
            var host: String? = null
            var port: Int? = null
            if (rest.startsWith("//")) {
                val end = rest.indexOf('/', 2).let { if (it < 0) rest.length else it }
                authority = rest.substring(2, end)
                rest = rest.substring(end)
                var hostPort: String = authority
                val at = authority.lastIndexOf('@')
                if (at >= 0) {
                    userInfo = authority.substring(0, at)
                    hostPort = authority.substring(at + 1)
                    if (!valid(userInfo, ":")) return null
                }
                val portText: String?
                if (hostPort.startsWith("[")) {
                    val close = hostPort.indexOf(']')
                    if (close < 0) return null
                    host = hostPort.substring(1, close)
                    if (host.isEmpty() || !valid(host, ":")) return null
                    val after = hostPort.substring(close + 1)
                    portText = when {
                        after.isEmpty() -> null
                        after.startsWith(":") -> after.substring(1)
                        else -> return null
                    }
                } else {
                    val c = hostPort.indexOf(':')
                    host = if (c < 0) hostPort else hostPort.substring(0, c)
                    portText = if (c < 0) null else hostPort.substring(c + 1)
                    if (!valid(host, "")) return null
                }
                if (portText != null && portText.isNotEmpty()) {
                    if (!portText.all { it in '0'..'9' }) return null
                    port = portText.toIntOrNull() ?: return null
                }
            }
            if (!valid(rest, ":@/")) return null
            // A relative path's first segment cannot hold a colon, so a
            // reference with no scheme and a colon there is no URL.
            if (scheme == null && authority == null && rest.substringBefore('/').contains(':')) return null
            if (query?.let { valid(it, ":@/?") } == false) return null
            if (fragment?.let { valid(it, ":@/?") } == false) return null
            return UrlParts(scheme, userInfo, authority, host, port, rest, query, fragment)
        }

        /** Only unreserved characters, sub-delims, [extra] and whole `%HH` escapes. */
        private fun valid(s: String, extra: String): Boolean {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%') {
                    if (i + 2 >= s.length || s[i + 1] !in HEX || s[i + 2] !in HEX) return false
                    i += 3
                    continue
                }
                if (c !in UNRESERVED && c !in SUB_DELIMS && c !in extra) return false
                i++
            }
            return true
        }

        /** `%HH` escapes as UTF-8 bytes; null when they do not make UTF-8. */
        fun percentDecode(s: String): String? {
            if ('%' !in s) return s
            val out = java.io.ByteArrayOutputStream(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 2 < s.length) {
                    out.write(s.substring(i + 1, i + 3).toInt(16))
                    i += 3
                } else {
                    out.write(c.toString().encodeToByteArray())
                    i++
                }
            }
            return try {
                out.toByteArray().decodeToString(throwOnInvalidSequence = true)
            } catch (_: java.nio.charset.CharacterCodingException) {
                null
            }
        }

        private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
    }
}

/**
 * Swift's `split(separator:maxSplits: 1)` with its default of omitting empty
 * pieces: `".a.b"` gives `["a", "b"]`, `"a."` gives `["a"]`. Kotlin's
 * `split(limit = 2)` keeps the empty pieces, so it differs at the edges.
 */
internal fun String.splitOnceOmittingEmpty(separator: Char): List<String> {
    val out = ArrayList<String>(2)
    var start = 0
    var i = 0
    while (i < length) {
        if (this[i] == separator) {
            val appended = i > start
            if (appended) out.add(substring(start, i))
            start = i + 1
            if (appended && out.size == 1) break
        }
        i++
    }
    if (start < length) out.add(substring(start))
    return out
}
