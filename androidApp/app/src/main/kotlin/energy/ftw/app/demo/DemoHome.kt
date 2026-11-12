package energy.ftw.app.demo

import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.kit.state.ModeModel
import energy.ftw.kit.state.NodeFreshness
import energy.ftw.kit.state.SiteModel
import energy.ftw.kit.support.LiveScheduler
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.Freshness
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.ApiResponse
import java.time.ZoneId
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlin.math.floor
import kotlin.math.max

/**
 * The scripted home as Now reads it: one snapshot of the site, its
 * chargers and its mode per change. It stands behind the stand-in models
 * of `:kit`, as the real site model will.
 */
internal data class DemoHome(
    val site: DemoSite,
    val loadpoints: DemoLoadpoints,
) {
    val mode: ModeModel get() = DemoMode

    companion object {
        /** The demo home's name, as the iPhone's `HomeName.demo`. */
        val name: String get() = if (Words.language == Words.Language.SV) "Demohem" else "Demo home"

        /**
         * The home at tick [n] of a feed that started at [startSecond] of
         * the loop at [launchMs]: tick n is due at launchMs + n s. A function
         * of the tick alone, so a feed that stops and starts again picks up
         * where the clock says, and a second with nothing new gives the same
         * home as the one before it.
         */
        fun at(n: Long, startSecond: Int, launchMs: Double, zone: ZoneId = ZoneId.systemDefault()): DemoHome {
            val second = Math.floorMod(startSecond + n, DemoScript.PERIOD.toLong()).toInt()
            val (readSecond, back) = DemoScript.lastReading(second)
            val reading = checkNotNull(DemoScript.at(readSecond))
            val readAt = launchMs + (n - back) * 1_000
            val quiet = back >= DemoScript.QUIET_AFTER
            // Nothing changes while the stream is silent until it counts as
            // quiet; then the home changes once, when live ends.
            val changedAt = if (quiet) launchMs + (n - back + DemoScript.QUIET_AFTER) * 1_000 else readAt
            val site = DemoSite(
                session = SessionState(phase = SessionPhase.STREAMING, fields = reading.fields, heardFromBox = true),
                nowMs = changedAt,
                lastFrameAtMs = readAt,
                quiet = quiet,
                householdZone = zone,
            )
            val car = if (reading.plugged) EVText.Level(20.0, EVText.Level.Origin.ASSUMED) else null
            return DemoHome(site, DemoLoadpoints(listOf(Loadpoint(powerW = reading.evW)), site.nodeFreshness(), car))
        }

        /**
         * The home once a second from [startSecond] of the loop, emitted only
         * when it changes. It ticks while collected and stops when the
         * collector does.
         */
        fun feed(startSecond: Int, launchMs: Double, clockMs: () -> Double = { System.currentTimeMillis().toDouble() }): Flow<DemoHome> = flow {
            var n = max(0L, floor((clockMs() - launchMs) / 1_000).toLong())
            while (true) {
                emit(at(n, startSecond, launchMs))
                n++
                delay(max(0.0, launchMs + n * 1_000 - clockMs()).toLong())
            }
        }.distinctUntilChanged()
    }
}

/** The demo's site: live while readings come, quiet once the stream has been silent [DemoScript.QUIET_AFTER] seconds. */
internal data class DemoSite(
    override val session: SessionState,
    override val nowMs: Double,
    override val lastFrameAtMs: Double?,
    val quiet: Boolean,
    override val householdZone: ZoneId,
) : SiteModel {
    override val isLive: Boolean get() = !quiet
    override val srcState: SourceState get() = if (quiet) SourceState.LAGGING else SourceState.LIVE
    override val ageMs: Double? get() = lastFrameAtMs?.let { nowMs - it }
    override val readingAtMs: Double? get() = lastFrameAtMs
    override val cachedAtMs: Double? get() = null
    override val keptNodes: List<EnergyNode>? get() = null

    override fun freshness(noCarrier: Boolean): Freshness.Band =
        Freshness.band(CARRIER, CARRIER, srcState, ageMs, session.phase, 0.0, null, noCarrier)

    override fun freshness(fid: Int): NodeFreshness =
        if (session.fields[fid] == null) NodeFreshness(CARRIER, SourceState.NEVER, null, null) else nodeFreshness()

    fun nodeFreshness(): NodeFreshness = NodeFreshness(CARRIER, srcState, ageMs, SOURCE)

    /** The wall clock on the main thread, as the app's own models run; the demo sets no timer of its own. */
    override val scheduler: Scheduler get() = clock

    /** A snapshot never changes: [DemoHome.feed] hands Now the next home instead, so no listener is ever called. */
    override fun observe(listener: () -> Unit): Int = 0

    override fun unobserve(token: Int) {}

    /** The scripted home has no box behind it, so nothing answers its API. */
    override suspend fun api(req: ApiRequest): ApiResponse = throw SessionError.NoCarrier()

    /** Nothing in the demo needs a passkey. */
    override val stepUp: (suspend () -> StepUpOutcome)? get() = null

    private companion object {
        /** The demo runs in this process; this is the carrier the simulated box's readings would take. */
        val CARRIER = CarrierKind.RELAY
        const val SOURCE = "Demo"

        /** Made on first use, so a JVM test that never asks needs no main thread. */
        val clock: Scheduler by lazy { LiveScheduler(MainScope()) }
    }
}

/** The demo's charger: the car's draw and an assumed level once it is plugged in. */
internal data class DemoLoadpoints(
    override val points: List<Loadpoint>,
    override val freshness: NodeFreshness,
    override val carLevel: EVText.Level?,
) : LoadpointsModel {
    override val stale: Boolean get() = false
}

/** The demo runs FTW's plan; nobody changes the mode here. */
internal object DemoMode : ModeModel {
    override val actual: String = "planner_self"
    override val change: ModeModel.Change? = null
}
