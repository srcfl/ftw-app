package energy.ftw.kit

/**
 * One HTTP request: the part of Foundation's `URLRequest` that the short
 * pairing code and the grant offer's lookup use. A plain value, so a test
 * can read what would have gone out.
 */
public class HttpRequest(
    public val url: String,
    public val method: String = "GET",
    headers: Map<String, String> = emptyMap(),
    body: ByteArray? = null,
    /** How long the whole request may take, in milliseconds. */
    public val timeoutMs: Long,
) {
    public val headers: Map<String, String> = headers.toMap()
    private val bodyBytes = body?.copyOf()

    /** A copy of the body, or null when there is none. */
    public val body: ByteArray? get() = bodyBytes?.copyOf()

    /** The header's value, its name matched without regard to case, as `URLRequest.value(forHTTPHeaderField:)` does. */
    public fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    override fun toString(): String = "HttpRequest($method $url)"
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
 */
public fun interface HttpSend {
    public suspend fun send(request: HttpRequest): HttpReply
}
