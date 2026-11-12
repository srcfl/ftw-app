package energy.ftw.shared

/**
 * Plain values the app and its widgets share, the twin of FTWShared on
 * iPhone: the cache records, the price and freshness formatters and their
 * Swedish and English words, and the check of a push. No secret keys and
 * no main thread. It stands alone: it reads no other module, so it carries
 * its own small CBOR reader and P-256 check.
 */
public object Shared {
    public const val MODULE: String = "shared"
    public const val TWIN: String = "FTWShared"

    /** The modules this one may read: none. */
    public val reads: List<String> = emptyList()
}
