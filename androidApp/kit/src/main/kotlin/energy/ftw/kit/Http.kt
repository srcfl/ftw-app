package energy.ftw.kit

/**
 * One HTTP request: the part of Foundation's `URLRequest` that the short
 * pairing code and the grant offer's lookup use, with the rules a sender
 * must keep for it. A plain value, so a test can read what would have gone
 * out.
 */
public class HttpRequest(
    public val url: String,
    public val method: String = "GET",
    headers: Map<String, String> = emptyMap(),
    body: ByteArray? = null,
    /** How long the request may wait for the next bytes, in milliseconds, as `URLRequest`'s `timeoutInterval`. */
    public val timeoutMs: Long,
    /** How long the whole request may take, start to end, in milliseconds. */
    public val deadlineMs: Long = timeoutMs,
    /**
     * The most of the reply's body the caller reads. A sender reads no
     * more than one byte past it, so the caller can tell a reply that was
     * too long from one that fits.
     */
    public val maxReplyBytes: Int = DEFAULT_MAX_REPLY_BYTES,
    /** Whether a 3xx may be followed. Never, here: a redirect comes back as itself, as Swift's sessions return it. */
    public val followRedirects: Boolean = false,
    /** Whether the request may go through a proxy. Never, here: the box is on the home network and FTW Cloud is pinned. */
    public val useProxy: Boolean = false,
) {
    public val headers: Map<String, String> = headers.toMap()
    private val bodyBytes = body?.copyOf()

    /** A copy of the body, or null when there is none. */
    public val body: ByteArray? get() = bodyBytes?.copyOf()

    /** The header's value, its name matched without regard to case, as `URLRequest.value(forHTTPHeaderField:)` does. */
    public fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** Leaves out the query, which can carry a code, and the headers and body, which can carry a password. */
    override fun toString(): String = "HttpRequest($method ${url.substringBefore('?').substringBefore('#')})"

    public companion object {
        /** Enough for any answer the pairing code or the offer lookup expects. */
        public const val DEFAULT_MAX_REPLY_BYTES: Int = 65_536
    }
}

/** The status and the body of an answer. */
public class HttpReply(public val status: Int, body: ByteArray) {
    private val bodyBytes = body.copyOf()

    /** A copy of the body. */
    public val body: ByteArray get() = bodyBytes.copyOf()

    override fun toString(): String = "HttpReply(status=$status, ${bodyBytes.size} bytes)"
}

/**
 * The platform's HTTP, injected so `:kit` opens no socket of its own: the
 * twin of `LocalPairing.Send` and `OfferLookup.Fetch` on iPhone. `:app`
 * fills it in off the main thread. Throwing means the request got no
 * answer; any status, 500 included, is an answer.
 *
 * An implementation must honour every rule the request carries: follow no
 * redirect unless [HttpRequest.followRedirects] says so, use no proxy
 * unless [HttpRequest.useProxy] says so (on the JDK and Android,
 * `openConnection(Proxy.NO_PROXY)`), read at most
 * [HttpRequest.maxReplyBytes] plus one byte of the body, give up after
 * [HttpRequest.timeoutMs] without bytes and after [HttpRequest.deadlineMs]
 * in all, and stop when the calling coroutine is cancelled. Keep no cache.
 * [energy.ftw.kit.identity.LocalPairing.request] is one that does.
 */
public fun interface HttpSend {
    public suspend fun send(request: HttpRequest): HttpReply
}
