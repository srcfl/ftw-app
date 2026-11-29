package energy.ftw.shared

// `:shared` is what the app shares with its widgets, and later with its
// notifications. Every type here is a plain value with no main thread.
//
// The names are the registry's `carrier_states` and `source_states`
// (protocol/registry.yaml), checked by ReadingsTests.

/**
 * How frames reach the phone. Orthogonal to [SourceState], never merged
 * with it: "connected, but the inverter went quiet 40 seconds ago" needs
 * both.
 */
public enum class CarrierKind(
    /** The registry's name. */
    public val raw: String,
) {
    WEBRTC("webrtc"),

    /** The box's own session, carried end to end by FTW Cloud, which cannot read it. */
    TUNNEL("tunnel"),

    /** The box-signed copy FTW Cloud holds and can read. */
    CLOUD("cloud"),
    CACHE("cache"),
    NONE("none"),
    ;

    /** Readings arrive now, from the box's session or FTW Cloud's copy. */
    public val connected: Boolean
        get() = when (this) {
            WEBRTC, TUNNEL, CLOUD -> true
            CACHE, NONE -> false
        }

    public companion object {
        /**
         * The carrier the registry names [raw], or null. "relay", which
         * builds before the relay was retired wrote for the box's own
         * session, reads as [TUNNEL], the way that session goes now.
         */
        public fun of(raw: String): CarrierKind? = if (raw == RETIRED_RELAY) TUNNEL else entries.firstOrNull { it.raw == raw }

        /** What older builds wrote for the box's own session. */
        private const val RETIRED_RELAY = "relay"
    }
}

/**
 * Whether the box's own device behind a reading answers. Ordered from
 * best to worst, so `a < b` means a is fresher.
 */
public enum class SourceState(
    /** The registry's name. */
    public val raw: String,
) {
    LIVE("live"),
    LAGGING("lagging"),
    STALE("stale"),
    DOWN("down"),
    NEVER("never"),
    ;

    public companion object {
        /** The state the registry names [raw], or null. */
        public fun of(raw: String): SourceState? = entries.firstOrNull { it.raw == raw }
    }
}

/** Where the session is between a carrier and a stream. */
public enum class SessionPhase {
    IDLE,
    HANDSHAKING,
    SUBSCRIBING,
    STREAMING,
    BOOTING,
    TERMINATED,
    FAILED,
}
