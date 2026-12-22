package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The owner's choice to share the home's energy days with FTW research
 * (research.ftw.energy): GET and POST /api/research/share (srcfl/ftw#2147).
 * Off until the owner says yes. The box does the work; this phone only asks
 * and says what the box answered.
 *
 * It is a free choice (Fredrik, 1 Dec 2026): asked once, on a card with two
 * buttons of equal weight, and never again once the box says it was
 * answered ([Status.asked]), whichever the answer. Settings keeps the
 * switch. Only an owner sees either, and a box without the route shows
 * nothing.
 *
 * Stopping ends new uploads and the box forgets its key; the days sent stay
 * until the owner asks, by email, to have them deleted (Fredrik, 8 Dec
 * 2026). A box that began sharing before then keeps its old promise and
 * deletes what it sent ([Status.stopDeletes]).
 *
 * The last answer is kept in `research-<site>`, so Settings paints its row
 * and the card at once, and the box's answer corrects them. "Not now" sends
 * off, which deletes nothing on a box that does not share. It asks the box
 * first, so a card left open never stops sharing the owner turned on
 * elsewhere. The twin of ResearchShare.swift; each call runs to its end in
 * [scope], the owner's.
 */
public class ResearchShare(private val site: SiteModel, private val scope: CoroutineScope) {
    /** What the box says about the choice. */
    public data class Status(
        val sharing: Boolean,
        /** False while a partner controls the site: nothing to ask. */
        val allowed: Boolean,
        /**
         * The owner has answered, yes or not now. Null from a box that does
         * not keep the answer, which is never asked.
         */
        val asked: Boolean?,
        val sentEpisodes: Int = 0,
        val backfillDone: Boolean = false,
        val deletesPending: Int = 0,
        /**
         * Off deletes what the box sent: a key from before off kept the
         * days. True from a box too old to say.
         */
        val stopDeletes: Boolean = true,
        val lastError: String? = null,
        val lastUploadMs: Double? = null,
        val researchId: String? = null,
        val endpoint: String? = null,
    ) {
        /** As Swift's `Codable` writes it, for the phone's copy. */
        internal val json: JsonElement
            get() = buildJsonObject {
                put("sharing", sharing)
                put("allowed", allowed)
                asked?.let { put("asked", it) }
                put("sentEpisodes", sentEpisodes)
                put("backfillDone", backfillDone)
                put("deletesPending", deletesPending)
                put("stopDeletes", stopDeletes)
                lastError?.let { put("lastError", it) }
                lastUploadMs?.let { put("lastUploadMs", it) }
                researchId?.let { put("researchID", it) }
                endpoint?.let { put("endpoint", it) }
            }

        public companion object {
            /** The box's answer, or null when it is not one. */
            public fun from(json: JsonElement?): Status? {
                json as? JsonObject ?: return null
                val sharing = json["sharing"]?.bool ?: return null
                val allowed = json["allowed"]?.bool ?: return null
                return Status(
                    sharing = sharing,
                    allowed = allowed,
                    asked = json["asked"]?.bool,
                    sentEpisodes = maxOf(0, json["sent_episodes"]?.number?.toInt() ?: 0),
                    backfillDone = json["backfill_done"]?.bool ?: false,
                    deletesPending = maxOf(0, json["deletes_pending"]?.number?.toInt() ?: 0),
                    stopDeletes = json["stop_deletes"]?.bool ?: true,
                    lastError = json["last_error"]?.string?.takeIf { it.isNotEmpty() },
                    lastUploadMs = json["last_upload_ms"]?.number,
                    researchId = json["research_id"]?.string?.takeIf { it.isNotEmpty() },
                    endpoint = json["endpoint"]?.string,
                )
            }

            /**
             * The phone's copy, as [json] wrote it. A copy from before
             * [Status.stopDeletes] reads it as true, as from an older box, so
             * it still paints at once.
             */
            internal fun kept(json: JsonElement?): Status? {
                json as? JsonObject ?: return null
                return Status(
                    sharing = json["sharing"]?.bool ?: return null,
                    allowed = json["allowed"]?.bool ?: return null,
                    asked = json["asked"]?.bool,
                    sentEpisodes = json["sentEpisodes"]?.number?.toInt() ?: 0,
                    backfillDone = json["backfillDone"]?.bool ?: false,
                    deletesPending = json["deletesPending"]?.number?.toInt() ?: 0,
                    stopDeletes = json["stopDeletes"]?.bool ?: true,
                    lastError = json["lastError"]?.string,
                    lastUploadMs = json["lastUploadMs"]?.number,
                    researchId = json["researchID"]?.string,
                    endpoint = json["endpoint"]?.string,
                )
            }
        }
    }

    /** What the stop asks before it goes. */
    public data class Stop(
        val title: String,
        /** Null: the title says it all. */
        val message: String?,
        val button: String,
    )

    public enum class Phase {
        /** Not read yet. */
        UNKNOWN,
        READY,

        /** The box has no such route: older software. */
        ABSENT,
    }

    public var status: Status? by mutableStateOf(null)
        private set
    public var phase: Phase by mutableStateOf(Phase.UNKNOWN)
        private set
    public var saving: Boolean by mutableStateOf(false)
        private set

    /** What the owner asked for, shown until the box answers. */
    public var pending: Boolean? by mutableStateOf(null)
        private set

    /** The last write failed: the box's own words, or a sentence. */
    public var problem: String? by mutableStateOf(null)
        private set

    /** The owner answered the card from this phone, and the box took it. */
    public var answered: Boolean by mutableStateOf(false)
        private set

    private var readAtMs: Double? = null
    private var loading = false

    /** What `research-<site>` holds. */
    internal class File(val status: Status?, val absent: Boolean, val version: Int = VERSION) {
        val json: JsonElement
            get() = buildJsonObject {
                put("version", version)
                put("status", status?.json ?: JsonNull)
                put("absent", absent)
            }

        companion object {
            const val VERSION: Int = 1

            fun decode(json: JsonElement): File? {
                json as? JsonObject ?: return null
                return File(
                    status = Status.kept(json["status"]),
                    absent = json["absent"]?.bool ?: false,
                    version = json["version"]?.number?.toInt() ?: return null,
                )
            }
        }
    }

    init {
        val kept = site.keptFile(FILE)?.let(File::decode)
        if (kept != null && kept.version == File.VERSION) {
            status = kept.status
            if (kept.absent) phase = Phase.ABSENT else if (kept.status != null) phase = Phase.READY
        }
        site.keepFile(FILE) {
            if (phase == Phase.UNKNOWN) null else File(status, absent = phase == Phase.ABSENT).json
        }
    }

    // What the screens show

    /** Only an owner, over a box that serves its own API. */
    public val canChange: Boolean get() = site.canConfigure && site.hasPassthrough

    /** Settings' row: for an owner, once the box has a choice to show. */
    public val rowShown: Boolean get() = canChange && phase == Phase.READY && status != null

    /** The switch: what the owner asked for until the box answers. */
    public val on: Boolean get() = pending ?: status?.sharing ?: false

    /**
     * The switch moves while the box can take it: on where this home may
     * share, and off whenever it shares, so a partner's site can still stop.
     */
    public val canToggle: Boolean
        get() {
            val status = status ?: return false
            if (saving || !site.heardFromBox || site.session.phase != SessionPhase.STREAMING) return false
            return status.allowed || status.sharing
        }

    /**
     * The card, until this phone has answered it. Not the first thing a new
     * home sees: it comes some hours later.
     */
    public val asks: Boolean get() = !answered && !site.isNew && asks(status, owner = canChange && site.heardFromBox)

    // Reading

    /** Read the choice when the last answer is older than [maxAgeMs]. */
    public suspend fun load(maxAgeMs: Double = 0.0): Unit = scope.runToEnd { loading(maxAgeMs) }

    private suspend fun loading(maxAgeMs: Double) {
        if (!canChange || site.session.phase != SessionPhase.STREAMING || loading || saving) return
        val readAt = readAtMs
        if (maxAgeMs > 0 && readAt != null && site.scheduler.nowMs - readAt < maxAgeMs) return
        loading = true
        try {
            take(site.callBox(ApiMethod.GET, PATH))
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            if (e.status == 404 || e.code == "E_UNKNOWN_OP") {
                readAtMs = site.scheduler.nowMs
                phase = Phase.ABSENT
                status = null
            }
            // Otherwise what is shown stays; the next look asks again.
        } catch (_: Exception) {
            // What is shown stays; the next look asks again.
        } finally {
            loading = false
        }
    }

    private fun take(json: JsonElement?) {
        val next = Status.from(json) ?: return
        readAtMs = site.scheduler.nowMs
        status = next
        phase = Phase.READY
    }

    // Writing

    /**
     * The card's answer. "Not now" asks the box first: a card left open a
     * while must never turn off sharing the owner chose elsewhere since.
     */
    public suspend fun answer(share: Boolean): Unit = scope.runToEnd {
        if (!share) {
            loading(0.0)
            if (!asks) return@runToEnd
        }
        if (setting(share)) answered = true
    }

    /**
     * Share, or stop. Stopping deletes what was sent only on a box that keeps
     * its old promise ([Status.stopDeletes]). A failed write leaves the
     * choice as the box holds it, and says why. True once the box took it.
     */
    public suspend fun set(share: Boolean): Boolean = scope.runToEnd { setting(share) }

    private suspend fun setting(share: Boolean): Boolean {
        if (!canChange || saving) return false
        saving = true
        pending = share
        problem = null
        try {
            take(site.callBox(ApiMethod.POST, PATH, body = body(share)))
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            problem = e.said ?: if (e.code == "E_NO_ANSWER") ResearchWords.text("Your box didn't answer. Try again.") else e.help
        } catch (_: Exception) {
            problem = ResearchWords.text("Your box didn't answer. Try again.")
        } finally {
            saving = false
            pending = null
        }
        return false
    }

    public companion object {
        public const val PATH: String = "/api/research/share"
        internal const val FILE: String = "research"

        /**
         * The one rule for the card: an owner, a home that may share and
         * does not, and a box that keeps the answer and has none yet.
         */
        public fun asks(status: Status?, owner: Boolean): Boolean {
            if (!owner || status == null) return false
            val asked = status.asked ?: return false
            return status.allowed && !status.sharing && !asked
        }

        /** The one fact under the switch. */
        public fun fact(s: Status): String {
            if (s.sharing) {
                if (!s.allowed) return ResearchWords.text("Paused. A partner controls this home.")
                return if (s.sentEpisodes == 1) {
                    ResearchWords.text("On. 1 day sent.")
                } else {
                    ResearchWords.format("On. %@ days sent.", s.sentEpisodes.toString())
                }
            }
            if (s.deletesPending > 0) return ResearchWords.text("Off. Deleting what was sent…")
            return if (s.allowed) ResearchWords.text("Off.") else ResearchWords.text("Off. A partner controls this home.")
        }

        /**
         * The line under the fact while sharing: the id the owner emails to
         * have the days deleted. Null when not sharing or the box sends none.
         */
        public fun idLine(s: Status): String? {
            if (!s.sharing) return null
            val id = s.researchId ?: return null
            return ResearchWords.format("Research id %@", id)
        }

        /**
         * What Settings asks before it stops. A box that keeps its old
         * promise deletes what it sent and says so; a newer one only stops,
         * and names the id to email while the box still knows it.
         */
        public fun stop(s: Status?): Stop {
            if (s == null || s.stopDeletes) {
                return Stop(
                    title = ResearchWords.text("Stop sharing and delete everything this box has sent?"),
                    message = null,
                    button = ResearchWords.text("Stop and delete"),
                )
            }
            val message = s.researchId?.let {
                ResearchWords.format(
                    "Days already sent stay with research. To have them deleted, email this id to support@sourceful.energy: %@. Note it first, because the box forgets it when you stop.",
                    it,
                )
            } ?: ResearchWords.text("Days already sent stay with research.")
            return Stop(title = ResearchWords.text("Stop sharing?"), message = message, button = ResearchWords.text("Stop sharing"))
        }

        /** The write's body. */
        public fun body(share: Boolean): JsonElement = JsonObject(mapOf("sharing" to JsonPrimitive(share)))
    }
}

/**
 * The words of research sharing, in English or Swedish. Keyed by the
 * English, so a missing entry shows English; a test reads the sources and
 * fails on any sentence without Swedish.
 */
public object ResearchWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: AppWords.text(en) else en

    /** Each `%@` in order, as on iPhone. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        "Help FTW plan better" to "Hjälp FTW planera bättre",
        "Share your home's energy data with FTW research. It trains better forecasts and plans for every home. We'd really appreciate it." to
            "Dela hemmets energidata med FTW:s forskning. Den lär fram bättre prognoser och planer för alla hem. Vi uppskattar det mycket.",
        "Share" to "Dela",
        "Not now" to "Inte nu",
        "What goes" to "Vad som skickas",
        "Share with research" to "Dela med forskning",
        "Stop sharing and delete everything this box has sent?" to "Sluta dela och radera allt som boxen har skickat?",
        "Stop and delete" to "Sluta och radera",
        "Stop sharing?" to "Sluta dela?",
        "Days already sent stay with research. To have them deleted, email this id to support@sourceful.energy: %@. Note it first, because the box forgets it when you stop." to
            "Dygn som redan skickats ligger kvar hos forskningen. Vill du få dem raderade, mejla detta id till support@sourceful.energy: %@. Spara det först, för boxen glömmer det när du slutar.",
        "Days already sent stay with research." to "Dygn som redan skickats ligger kvar hos forskningen.",
        "Stop sharing" to "Sluta dela",
        "Research id %@" to "Forsknings-id %@",
        "Cancel" to "Avbryt",
        "On. 1 day sent." to "På. 1 dygn skickat.",
        "On. %@ days sent." to "På. %@ dygn skickade.",
        "Off." to "Av.",
        "Off. A partner controls this home." to "Av. En partner styr hemmet.",
        "Paused. A partner controls this home." to "Pausad. En partner styr hemmet.",
        "Off. Deleting what was sent…" to "Av. Raderar det som skickats…",
        "Your box didn't answer. Try again." to "Boxen svarade inte. Försök igen.",
    )
}
