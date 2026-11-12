package energy.ftw.shared

import energy.ftw.wire.Wire

/**
 * Plain values the app and its widgets share, the twin of FTWShared on
 * iPhone: the cache records, the price and freshness formatters and their
 * Swedish and English words. No keys and no main thread.
 */
public object Shared {
    public const val MODULE: String = "shared"
    public const val TWIN: String = "FTWShared"

    /** The modules this one may read. */
    public val reads: List<String> = listOf(Wire.MODULE)
}
