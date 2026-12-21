package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ControlFeedback
import energy.ftw.kit.format.ControlRow
import energy.ftw.kit.format.PlanNow
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.swiftOrder
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The box's own answer to "Are we in control?": `control_feedback` from
 * GET /api/status, one row per device function. The status line says when
 * a device needs a look, and the control sheet says why.
 *
 * Core works the answer out only when asked, so the phone asks while a
 * home's bar is on screen, and only when the answer may have changed: on
 * looking, once the last answer is a minute old; when the stream says
 * something that changes it (dispatch blocked or freed, a device going
 * quiet or coming back, a new mode); at each new quarter and each new
 * plan, when FTW's targets move; when the battery's or the car's power
 * moved since the answer; and once more when a device was still within
 * the time Core gives it to respond. Never on a timer.
 *
 * Confined to the models' thread. [scope] is the owner's, for the reads
 * [LiveAsk] makes.
 */
public class ControlCheck(private val site: SiteModel, private val scope: CoroutineScope) {
    public var rows: List<ControlRow> by mutableStateOf(emptyList())
        private set

    /** Whether the batteries do what the plan meant, from the same answer. */
    public var planNow: PlanNow? by mutableStateOf(null)
        private set

    /** When the box last answered, by the phone clock. */
    public var readAtMs: Double? by mutableStateOf(null)
        private set

    /** The last read failed, with a sentence to show. */
    public var problem: String? by mutableStateOf(null)
        private set

    /** Since when a bar has been on screen; null while none is. */
    public var lookingSinceMs: Double? by mutableStateOf(null)
        private set

    private var generation = 0
    private var looking = 0
    private var ask: LiveAsk? = null
    private var token: Int? = null

    /**
     * Bumped when power moved or a response was due, so the next look at
     * the name asks again.
     */
    private var epoch = 0
    private var wattsAtRead: Map<Int, Double> = emptyMap()
    private var followUp: Cancellable? = null

    /**
     * The stream's facts behind the answer. A new key is a reason to ask
     * again.
     */
    public val key: String
        get() {
            val s = site.session
            val quiet = s.sources.filter { it.value.state != SourceState.LIVE }.keys.sortedWith(swiftOrder).joinToString(",")
            val mode = s.fields[Contract.FID.MODE]?.let { it.toInt().toString() } ?: "-"
            return "${s.phase == SessionPhase.STREAMING} ${s.dispatchBlockedBy.joinToString(",")} $quiet $mode"
        }

    /** The box answers only over its own API, on a session that streams. */
    public val canRead: Boolean get() = site.session.phase == SessionPhase.STREAMING && site.hasPassthrough

    /**
     * The answer is current while the session streams; a sheet left open
     * on a dropped session says so, as the box's page does.
     */
    public val live: Boolean get() = readAtMs != null && site.session.phase == SessionPhase.STREAMING

    /**
     * The rows the owner should look at, while the answer is current:
     * Core's warnings and alarms. An answer from before someone started
     * looking stands only as long as it would be asked again.
     */
    public val attention: List<ControlRow>
        get() {
            if (!live) return emptyList()
            val since = lookingSinceMs ?: return emptyList()
            val at = readAtMs ?: return emptyList()
            if (at < since - STANDS_MS) return emptyList()
            return rows.filter { it.severity == "warning" || it.severity == "alarm" }
        }

    /** The box says it only measures, while the answer is current. */
    public val measuresOnly: Boolean
        get() {
            if (!live) return false
            val since = lookingSinceMs ?: return false
            val at = readAtMs ?: return false
            if (at < since - STANDS_MS) return false
            return ControlFeedback.measuresOnly(rows)
        }

    /** A home's bar came on screen. */
    public fun activate() {
        looking += 1
        if (looking != 1) return
        lookingSinceMs = site.scheduler.nowMs
        token = site.observe { moved() }
        ask = LiveAsk(site, scope, ReadOrder.STATUS, ttlMs = STANDS_MS, want = { wanted }, ask = { fetch() })
        ask?.evaluate()
    }

    public fun deactivate() {
        looking = max(0, looking - 1)
        if (looking != 0) return
        ask?.stop()
        ask = null
        token?.let { site.unobserve(it) }
        token = null
        followUp?.cancel()
        lookingSinceMs = null
        // Nobody will ask again, so what it said about the plan goes stale.
        planNow = null
    }

    /**
     * What the answer is named by: it stands while the stream's facts, the
     * quarter and the plan hold, and nothing moved.
     */
    private val wanted: String?
        get() {
            if (looking <= 0 || !site.hasPassthrough) return null
            val quarter = (site.scheduler.nowMs / 900_000).toLong()
            return "$key q$quarter p${site.session.plan?.rev ?: 0uL} e$epoch"
        }

    private fun moved() {
        val at = readAtMs ?: return
        if (site.scheduler.nowMs - at < MIN_GAP_MS) return
        val fields = site.session.fields
        if (moved(wattsAtRead, fields)) {
            epoch += 1
            ask?.evaluate()
        }
    }

    /**
     * What to say about the plan now; null unless the answer is current and
     * the batteries are off it.
     */
    public val planWords: PlanNow.Words?
        get() = if (live) planNow?.words else null

    /** Asked by the control sheet as it opens. */
    public suspend fun read() {
        try {
            fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The problem is already on screen.
        }
    }

    private suspend fun fetch() {
        if (!canRead) return
        generation += 1
        val mine = generation
        val fields = site.session.fields
        try {
            val status = site.callBox(ApiMethod.GET, "/api/status")
            if (mine != generation) return
            rows = ControlRow.rows(status)
            planNow = PlanNow.from(status)
            readAtMs = site.scheduler.nowMs
            problem = null
            wattsAtRead = fields
            followUp?.cancel()
            val waits = listOfNotNull(followUpMs(rows), planFollowUpMs(planNow, nowMs = site.scheduler.nowMs))
            val wait = waits.minOrNull()
            if (wait != null && looking > 0) {
                followUp = site.scheduler.after(wait) {
                    epoch += 1
                    ask?.evaluate()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            if (mine != generation) return
            problem = e.help
            planNow = null
            throw e
        } catch (e: Exception) {
            if (mine != generation) return
            problem = AppWords.text("Your box didn't answer. Still trying.")
            planNow = null
            throw e
        }
    }

    public companion object {
        /** An answer stands this long for someone who starts looking. */
        internal const val STANDS_MS: Double = 60_000.0

        /** Power that moved this much since the answer asks again. */
        internal const val MOVE_W: Double = 500.0
        internal const val MOVE_SHARE: Double = 0.3

        /** Never more often than this for a move, however far it went. */
        internal const val MIN_GAP_MS: Double = 15_000.0

        /** Core's wait for a device to respond, and a little more. */
        internal const val RESPONDS_MS: Double = 20_000.0
        internal const val CAR_RESPONDS_MS: Double = 130_000.0
        internal const val PLAN_REREAD_MS: Double = 60_000.0

        /**
         * Whether the battery or the car moved enough since the answer to
         * change it.
         */
        internal fun moved(before: Map<Int, Double>, now: Map<Int, Double>): Boolean =
            listOf(Contract.FID.BATTERY_W, Contract.FID.EV_W).any { fid ->
                val w = now[fid] ?: return@any false
                val was = before[fid] ?: 0.0
                abs(w - was) > max(MOVE_W, abs(was) * MOVE_SHARE)
            }

        /**
         * When to ask again for a device still within its time to respond,
         * from now; null when none is.
         */
        internal fun followUpMs(rows: List<ControlRow>): Double? =
            rows.filter { it.reason == "waiting_response" }
                .map { if (it.kind == "ev") CAR_RESPONDS_MS else RESPONDS_MS }
                .maxOrNull()

        /**
         * When to ask again about the plan: as a change under way settles, and
         * each minute while the batteries are off it, so the numbers on screen
         * stay true. The box's clock may differ, so the wait is bounded.
         */
        internal fun planFollowUpMs(plan: PlanNow?, nowMs: Double): Double? {
            if (plan == null) return null
            val at = plan.settlesAtMs
            if (at != null) return min(PLAN_REREAD_MS + 5_000, max(5_000.0, at - nowMs + 1_000))
            return if (plan.isOffPlan) PLAN_REREAD_MS else null
        }
    }
}
