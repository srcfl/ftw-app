package energy.ftw.kit.state

import energy.ftw.kit.format.ControlRow
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.shared.Freshness
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.FieldDef
import energy.ftw.wire.protocol.Source
import java.time.ZoneId

// Stand-ins for the models Now reads, which later steps port whole: the
// session (A1 and A3), the site model (A2 and A3), the mode model (A6), the
// chargers (A4) and the control check (A7). Each carries only what
// NowFlow and StatusLine read, under its iPhone name. The real model
// implements the interface, or replaces the value, and these go.

/**
 * Stand-in for the iPhone's `SessionState` (FTWKit/Protocol/Session.swift):
 * the session's fields Now reads.
 */
public data class SessionState(
    val phase: SessionPhase = SessionPhase.IDLE,
    /** Box uptime at the last frame. All ages are deltas against this. */
    val uptimeMs: Double = 0.0,
    val fields: Map<Int, Double> = emptyMap(),
    val dict: Map<Int, FieldDef> = emptyMap(),
    val sources: Map<String, Source> = emptyMap(),
    val dispatchBlockedBy: List<String> = emptyList(),
    /** How far a starting box has come, in percent; on iPhone `boot?.pct`. */
    val bootPct: Int? = null,
    /** Whether the box has answered a hello since the app opened. */
    val heardFromBox: Boolean = false,
)

/**
 * Stand-in for the iPhone's `SiteModel`: one home as the app has it now.
 * Only the members Now's flow and status line read.
 */
public interface SiteModel {
    public val session: SessionState

    /** The phone clock at the last change, in ms. */
    public val nowMs: Double

    /** Readings arrive now and the box says they are live. */
    public val isLive: Boolean

    /** The worst source state on screen. */
    public val srcState: SourceState

    /** How old the oldest reading on screen is, in ms. */
    public val ageMs: Double?

    /** When the last reading was read, by the phone clock. */
    public val readingAtMs: Double?

    /** When the cache on screen was written, by the phone clock. */
    public val cachedAtMs: Double?

    /** When the last frame came in this run; null before the first. */
    public val lastFrameAtMs: Double?

    /** The household's own time zone. */
    public val householdZone: ZoneId

    /** The nodes the last launch drew; on iPhone `kept?.nodes`. */
    public val keptNodes: List<EnergyNode>?

    /** Whether the box has answered a hello since the app opened. */
    public val heardFromBox: Boolean
        get() = session.heardFromBox

    /** The freshness band for the whole home. */
    public fun freshness(noCarrier: Boolean): Freshness.Band

    /** One field's freshness, from the stream as it stands. */
    public fun freshness(fid: Int): NodeFreshness
}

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
