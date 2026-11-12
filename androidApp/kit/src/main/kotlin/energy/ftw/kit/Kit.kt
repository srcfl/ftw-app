package energy.ftw.kit

import energy.ftw.shared.Shared
import energy.ftw.wire.Wire

/**
 * Everything that is not a pixel, the twin of FTWKit on iPhone: pairing,
 * the session, the vault and the state each screen reads. It reaches the
 * platform (socket, sealed storage, passkey, clock) through narrow
 * interfaces that `:app` fills in.
 */
public object Kit {
    public const val MODULE: String = "kit"
    public const val TWIN: String = "FTWKit"

    /** The modules this one may read. */
    public val reads: List<String> = listOf(Wire.MODULE, Shared.MODULE)
}
