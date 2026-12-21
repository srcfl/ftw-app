package energy.ftw.kit.state

import energy.ftw.kit.identity.LocalPairing

/**
 * The box's own page: what it serves on the home network, where a home's
 * devices are added and its settings kept. The app opens it in the browser
 * and never reads it. Always with a port, only ever a home address.
 *
 * The box's guide is at `/setup` (srcfl/ftw, `web/setup.js`), and takes a
 * step in its address: `?step=3` is its devices step, which the box's own
 * Settings open the same way.
 *
 * The twin of BoxPage.swift.
 */
public object BoxPage {
    /**
     * The box's guide from its first step, for a home with no device yet:
     * the home, its devices, its prices, then Start.
     */
    public fun setup(hint: String?): String = url(hint) + "/setup"

    /**
     * The guide's devices step, for a home that has been through the guide
     * and has a new device.
     */
    public fun devices(hint: String?): String = url(hint) + "/setup?step=3"

    /**
     * The page's address. [hint] is what pairing stored, such as
     * `10.0.0.2:8080`. Anything that is not on the home network becomes
     * `http://ftw.local:8080`.
     */
    public fun url(hint: String?): String {
        val fallback = "http://ftw.local:8080"
        var raw = hint?.trim().orEmpty()
        if (raw.isEmpty() || "@" in raw) return fallback
        val lower = raw.lowercase()
        raw = when {
            lower.startsWith("http://") -> raw.drop(7)
            lower.startsWith("https://") -> raw.drop(8)
            "://" in lower -> return fallback
            else -> raw
        }
        val cut = raw.indexOfAny(charArrayOf('/', '?', '#'))
        if (cut >= 0) raw = raw.substring(0, cut)
        raw = raw.trim('/')
        val (host, port) = hostPort(raw) ?: return fallback
        if (!localName(host) || port !in 1..65535) return fallback
        return "http://${if (':' in host) "[$host]" else host}:$port"
    }

    private fun hostPort(raw: String): Pair<String, Int>? {
        if (raw.startsWith("[")) {
            val end = raw.indexOf(']')
            if (end < 0) return null
            var host = raw.substring(1, end).substringBefore('%')
            val rest = raw.substring(end + 1)
            if (rest.isEmpty()) return host.lowercase() to 8080
            if (!rest.startsWith(":")) return null
            val port = rest.drop(1).toIntOrNull() ?: return null
            return host.lowercase() to port
        }
        val colon = raw.lastIndexOf(':')
        if (colon > 0 && raw.indexOf(':') == colon && raw.substring(colon + 1).all { it.isDigit() }) {
            val host = raw.substring(0, colon)
            val port = raw.substring(colon + 1).toIntOrNull() ?: return null
            if (host.isEmpty()) return null
            return host.lowercase() to port
        }
        val host = raw.substringBefore('%')
        if (host.isEmpty()) return null
        return host.lowercase() to 8080
    }

    /**
     * A name the phone can open the box at: the home network's own names,
     * and a private or link-local address. Never the phone itself: a link
     * made in a browser on the box carries `localhost` or `127.0.0.1`,
     * which on the phone is the phone.
     */
    private fun localName(host: String): Boolean = host.endsWith(".local") || host.endsWith(".home.arpa") || isHomeIP(host)

    /** A private or link-local address. Loopback is not one. */
    private fun isHomeIP(host: String): Boolean {
        val bare = host.substringBefore('%')
        val v4 = LocalPairing.ipv4(bare)
        val v6 = if (v4 == null) LocalPairing.ipv6(bare) else null
        if (v4 == null && v6 == null) return false
        if (v4 != null && v4[0] == 127) return false
        if (v6 != null && (0 until 15).all { v6[it] == 0 } && v6[15] == 1) return false
        return LocalPairing.localHost(bare)
    }
}
