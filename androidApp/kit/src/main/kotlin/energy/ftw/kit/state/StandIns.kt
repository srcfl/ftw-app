package energy.ftw.kit.state

import energy.ftw.kit.format.ControlRow
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint

// Stand-ins for the models Now reads, which later steps port whole: the
// mode model (A6), the chargers (A4) and the control check (A7). Each
// carries only what its readers read, under its iPhone name. The real
// model implements the interface, or replaces the value, and these go.

/**
 * Stand-in for the iPhone's `ModeModel`: the mode the box runs and the
 * last change this phone asked for.
 */
public interface ModeModel {
    /** The mode the box reports, by its registry key. */
    public val actual: String?

    /** The last change, followed; null when there is none. */
    public val change: Change?

    /** One change, followed: sent, received (`cmd.ack`), and what the box did. */
    public data class Change(
        /** Held until the session streams, so nothing is sent into a gap. */
        val waiting: Boolean = false,
        val acked: Boolean = false,
        val result: Result? = null,
        /** When the box answered, by the phone clock. */
        val settledAtMs: Double? = null,
    ) {
        /** What the box did with the change. */
        public sealed interface Result {
            public data object Applied : Result

            /** Something else changed it first. */
            public data object Superseded : Result

            /** Taken, never confirmed. Not a failure and not a success. */
            public data object Unconfirmed : Result

            /** Refused, or never arrived. The reason is ready to show. */
            public data class Refused(val reason: String) : Result
        }
    }
}

/** Stand-in for the iPhone's `LoadpointsModel`: the chargers as the box last reported them. */
public interface LoadpointsModel {
    public val points: List<Loadpoint>

    /** The last read is too old to stand for now. */
    public val stale: Boolean

    /** How fresh the chargers' own reading is. */
    public val freshness: NodeFreshness

    /** The car's level, when one is known. */
    public val carLevel: EVText.Level?
}

/** Stand-in for the iPhone's `ControlCheck`: the box's answer to "Are we in control?". */
public interface ControlCheck {
    /** Devices that need a look, as Core's warnings and alarms. */
    public val attention: List<ControlRow>
}
