package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.ControlFeedback
import energy.ftw.kit.format.ControlWords
import energy.ftw.kit.format.JournalAnswer
import energy.ftw.kit.format.JournalEntry
import energy.ftw.kit.format.happened
import energy.ftw.shared.SessionPhase
import energy.ftw.wire.protocol.ApiMethod
import kotlinx.coroutines.CancellationException

/**
 * What happened, from the box's own control journal: GET
 * /api/control/journal, the last 24 hours of warnings and alarms and the
 * notices the box sent. The control sheet asks when it opens and when the
 * stream's facts change while it is open; nothing else asks, and none of
 * it reaches lane 0 or the widgets. A box from before the journal answers
 * 404, and the sheet then shows nothing new.
 */
public class ControlJournal(private val site: SiteModel) {
    public enum class Phase {
        /** Not read yet. */
        UNKNOWN,
        READY,

        /** The box has no journal: older software. */
        OLD_BOX,
    }

    public var answer: JournalAnswer? by mutableStateOf(null)
        private set
    public var phase: Phase by mutableStateOf(Phase.UNKNOWN)
        private set

    /** The last read failed, with a sentence to show. */
    public var problem: String? by mutableStateOf(null)
        private set

    /** When the box last answered, by the phone clock. */
    public var readAtMs: Double? by mutableStateOf(null)
        private set

    private var generation = 0

    /** The box answers only over its own API, on a session that streams. */
    public val canRead: Boolean get() = site.session.phase == SessionPhase.STREAMING && site.hasPassthrough

    /**
     * Whether the sheet has a place for it: a box that serves its own API
     * and has not said it lacks the journal.
     */
    public val shown: Boolean get() = site.hasPassthrough && phase != Phase.OLD_BOX

    /** The lines to show, in the household's clock. */
    public fun entries(nowMs: Double? = null): List<JournalEntry> {
        val answer = answer ?: return emptyList()
        return ControlFeedback.happened(answer, sources = site.session.sources, zone = site.householdZone, nowMs = nowMs ?: site.scheduler.nowMs)
    }

    /**
     * Asked by the control sheet. An old box is asked again each time, so
     * one that updates while the app runs shows its journal.
     */
    public suspend fun read() {
        if (!canRead) return
        generation += 1
        val mine = generation
        try {
            val json = site.callBox(ApiMethod.GET, "/api/control/journal", query = QUERY)
            if (mine != generation) return
            answer = JournalAnswer.from(json)
            phase = Phase.READY
            problem = null
            readAtMs = site.scheduler.nowMs
        } catch (e: BoxApiError) {
            if (mine != generation) return
            if (e.status == 404 || e.code == "E_UNKNOWN_OP") {
                phase = Phase.OLD_BOX
                answer = null
                problem = null
            } else {
                problem = ControlWords.text("Your box didn’t answer. Open this again to ask.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (mine != generation) return
            problem = ControlWords.text("Your box didn’t answer. Open this again to ask.")
        }
    }

    public companion object {
        /** Warnings and alarms only; the newest fifty of each. */
        public val QUERY: Map<String, String> = mapOf("severity" to "warning", "limit" to "50")
    }
}
