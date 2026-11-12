package energy.ftw.wire

import energy.ftw.shared.Shared

/**
 * The wire the phone speaks, the twin of FTWWire on iPhone: Noise IK,
 * frames, CBOR, the app protocol's messages and history, FTW Cloud's
 * envelopes, tiles and freshness rules, and the service's keys. No state.
 * `support` (bytes, base64url, JSON), `crypto` (primitives, Noise IK,
 * transport), `protocol` (CBOR, frames, messages, the contract, cars,
 * history), `carrier` (FTW Cloud's wire, view and tiles) and `identity`
 * (FTW Cloud's keys), proven by the shared vectors.
 */
public object Wire {
    public const val MODULE: String = "wire"
    public const val TWIN: String = "FTWWire"

    /** The modules this one may read. */
    public val reads: List<String> = listOf(Shared.MODULE)
}
