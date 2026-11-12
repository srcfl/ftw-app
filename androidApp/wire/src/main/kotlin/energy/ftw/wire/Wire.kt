package energy.ftw.wire

import energy.ftw.shared.Shared

/**
 * The wire the phone speaks, the twin of FTWWire on iPhone: Noise IK,
 * frames, CBOR, the app protocol's messages and FTW Cloud's envelopes.
 * No state. Step A1 brought the base: `support` (bytes, base64url),
 * `crypto` (primitives, Noise IK, transport) and `protocol` (CBOR, frames),
 * proven by the shared vectors. The messages follow.
 */
public object Wire {
    public const val MODULE: String = "wire"
    public const val TWIN: String = "FTWWire"

    /** The modules this one may read. */
    public val reads: List<String> = listOf(Shared.MODULE)
}
