package energy.ftw.wire

/**
 * The wire the phone speaks, the twin of FTWWire on iPhone: Noise IK,
 * frames, CBOR, the app protocol's messages and FTW Cloud's envelopes.
 * No state. Empty until step A1 ports it, proven by the shared vectors.
 */
public object Wire {
    public const val MODULE: String = "wire"
    public const val TWIN: String = "FTWWire"
}
