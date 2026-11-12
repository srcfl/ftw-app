package energy.ftw.kit.state

import energy.ftw.kit.format.ControlRow
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.Freshness
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.ApiResponse
import energy.ftw.wire.protocol.BoxInfo
import energy.ftw.wire.protocol.ModeInfo
import java.time.ZoneId

// Stand-ins for the models Now and the session's helpers read, which later
// steps port whole: the site model (A2 and A3), the home's cache (A3), the
// mode model (A6), the chargers (A4) and the control check (A7). Each
// carries only what its readers read, under its iPhone name. The real
// model implements the interface, or replaces the value, and these go.

/**
 * Stand-in for the iPhone's `SiteModel`: one home as the app has it now.
 * Only the members Now's flow and status line, `LiveAsk` and `callBox`
 * read.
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

    /** The clock the home runs on. */
    public val scheduler: Scheduler

    /**
     * Calls [listener] after every change the screens see, and when the
     * clock moves. The token ends it in [unobserve].
     */
    public fun observe(listener: () -> Unit): Int

    public fun unobserve(token: Int)

    /** The box's own API, through the session (`Session.api`). */
    public suspend fun api(req: ApiRequest): ApiResponse

    /** The passkey ceremony, set by the app; null where it cannot run one. */
    public val stepUp: (suspend () -> StepUpOutcome)?
}

/**
 * Stand-in for the iPhone's `HomeCache` (FTWKit/State/HomeCache.swift):
 * only [Hello], which `Session.restore` takes. The rest of the home's
 * cache comes with the site model.
 */
public class HomeCache private constructor() {
    /**
     * What the box said at hello. Applied at start without `heardFromBox`:
     * until the box has spoken, none of it unlocks a control, and hello
     * replaces all of it.
     */
    public data class Hello(
        val caps: List<String>,
        val modes: List<ModeInfo>,
        val box: BoxInfo?,
        val role: String,
        val scopes: List<String>,
    ) {
        public constructor(s: SessionState) : this(s.caps.sorted(), s.modes, s.box, s.role, s.scopes.sorted())

        internal fun apply(s: SessionState): SessionState =
            s.copy(caps = caps.toSet(), modes = modes, box = box, role = role, scopes = scopes.toSet())
    }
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
