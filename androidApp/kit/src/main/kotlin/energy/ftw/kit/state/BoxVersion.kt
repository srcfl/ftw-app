package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.BoxRefusal
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.encoded
import energy.ftw.kit.support.parseJson
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * What `GET /api/version/check` says: the version that runs, the newest on
 * the box's channel and whether the box can take it. Only a native install
 * answers it. Docker and Home Assistant answer 503, because something else
 * updates FTW there.
 */
public data class VersionCheck(
    val current: String,
    val native: Boolean,
    val latest: String,
    /** The release's notes, as the box read them from GitHub. */
    val notes: String,
    val notesURL: String?,
    val updateAvailable: Boolean,
    val installReady: Boolean,
    val fullBackupRequired: Boolean,
    /**
     * A release that failed on this box: its first start did not reach
     * control, and the box went back.
     */
    val lastFailed: String,
    /** The box's last check for a newer release failed. */
    val err: String,
) {
    public companion object {
        public operator fun invoke(json: JsonElement): VersionCheck = VersionCheck(
            current = json["current"]?.string ?: "",
            native = json["native"]?.bool == true,
            latest = json["latest"]?.string ?: "",
            notes = json["release_body"]?.string ?: "",
            notesURL = json["release_notes_url"]?.string?.takeIf { it.isNotEmpty() },
            updateAvailable = json["update_available"]?.bool == true,
            installReady = json["install_ready"]?.bool == true,
            fullBackupRequired = json["full_backup_required"]?.bool == true,
            lastFailed = json["last_failed"]?.string ?: "",
            err = json["err"]?.string ?: "",
        )
    }
}

/**
 * What the version row offers, from one answer of the box. The same order
 * as the box's own page: nothing newer, a failed check, a change to stored
 * data, a box not ready, then the button.
 */
public sealed interface UpdateOffer {
    /** Nothing newer on the box's channel. */
    public data object Current : UpdateOffer

    public data class Update(val version: String) : UpdateOffer

    /**
     * The newer version failed on this box before. Sent again only when
     * the owner asks, with `retry`.
     */
    public data class Retry(val version: String) : UpdateOffer

    /**
     * The newer version changes stored data, which a native update cannot
     * take yet.
     */
    public data class StoredData(val version: String) : UpdateOffer

    /** The box's release slots are not ready, or it has no room. */
    public data class NotReady(val version: String) : UpdateOffer

    /** The box could not check just now. */
    public data object CheckFailed : UpdateOffer

    /** The version a tap would install, when the box takes one. */
    public val target: String?
        get() = when (this) {
            is Update -> version
            is Retry -> version
            else -> null
        }

    /** The newer version the box knows, sendable or not. */
    public val newer: String?
        get() = when (this) {
            is Update -> version
            is Retry -> version
            is StoredData -> version
            is NotReady -> version
            Current, CheckFailed -> null
        }

    public companion object {
        public operator fun invoke(c: VersionCheck): UpdateOffer {
            if (!c.updateAvailable || c.latest.isEmpty()) return if (c.err.isEmpty()) Current else CheckFailed
            if (c.err.isNotEmpty()) return CheckFailed
            if (c.fullBackupRequired) return StoredData(c.latest)
            if (!c.installReady) return NotReady(c.latest)
            return if (c.lastFailed == c.latest) Retry(c.latest) else Update(c.latest)
        }
    }
}

/**
 * The box's saved record of its last update, `GET
 * /api/version/update/status`. It sits beside the release slots, so the
 * Core that starts next serves how the run ended.
 */
public data class UpdateStatus(
    val state: String,
    val action: String,
    val target: String,
    /** The run's name: when the box accepted it, as the box wrote it. */
    val startedAt: String,
    val message: String,
    val step: Int,
    val totalSteps: Int,
    val progressBytes: Double,
    val totalBytes: Double,
) {
    public val inFlight: Boolean get() = state in listOf("starting", "pulling", "checking", "restarting")

    public companion object {
        public operator fun invoke(json: JsonElement): UpdateStatus {
            val bytes = json["progress_unit"]?.string == "bytes"
            return UpdateStatus(
                state = json["state"]?.string ?: "idle",
                action = json["action"]?.string ?: "",
                target = json["target"]?.string ?: "",
                startedAt = json["started_at"]?.string ?: "",
                message = json["message"]?.string ?: "",
                step = (json["step"]?.number ?: 0.0).toInt(),
                totalSteps = (json["total_steps"]?.number ?: 0.0).toInt(),
                progressBytes = if (bytes) json["progress_current"]?.number ?: 0.0 else 0.0,
                totalBytes = if (bytes) json["progress_total"]?.number ?: 0.0 else 0.0,
            )
        }
    }
}

/** One line of an update's progress. */
public data class UpdateStep(val id: Int, val title: String, val detail: String?, val mark: Mark) {
    public enum class Mark { WAITING, NOW, DONE, FAILED }
}

/**
 * The box's version and, on a native install, the newer one and the
 * button that installs it. Settings shows it under the home.
 *
 * The version that runs comes from the box's hello, so it is known before
 * any read and changes the moment the box comes back on another one. An
 * owner's phone also reads `GET /api/version/check`; a box that asks for
 * the passkey first (a Core from before srcfl/ftw#2027) gets a button that
 * runs the ceremony and then reads.
 *
 * An update is one `POST /api/version/update`, with the ceremony. The box
 * then downloads, checks and restarts on its own. No push reports that, so
 * the phone reads the box's saved status every two seconds while the run
 * lasts and the session streams, as the box's own page does. The restart
 * drops the session, which comes back by itself; the status then says how
 * the run ended and the hello says what runs.
 *
 * Each call runs to its end in [scope], the owner's, so a page that closes
 * mid-update leaves the run followed.
 */
public class BoxVersion(private val site: SiteModel, private val scope: CoroutineScope) {
    public sealed interface Host {
        public data class HomeAssistant(val version: String?) : Host

        /** Docker, or a Core started without the launcher. */
        public data object Other : Host
    }

    public sealed interface Phase {
        /** Not read yet. */
        public data object Unknown : Phase

        /** The box wants the passkey before it says. */
        public data object AskFirst : Phase

        public data class Native(val check: VersionCheck) : Phase

        /** Something else updates FTW on this box. */
        public data class Hosted(val host: Host) : Phase

        /** A box without the version routes. */
        public data object OldBox : Phase
    }

    public sealed interface Outcome {
        public data object Done : Outcome

        /** The box's own words on why. */
        public data class Failed(val message: String) : Outcome
    }

    /** The update this phone follows. */
    public data class Run(
        val target: String,
        /** What ran when the owner asked. */
        val from: String,
        val startedAt: String? = null,
        /**
         * The box's run before this one, to tell them apart while the
         * accepted reply is lost.
         */
        internal val prior: String? = null,
        val status: UpdateStatus? = null,
        /** The request is on its way and the box has not accepted it. */
        val sending: Boolean,
        val outcome: Outcome? = null,
    )

    public var phase: Phase by mutableStateOf(Phase.Unknown)
        private set
    public var run: Run? by mutableStateOf(null)
        private set

    /** The last read or request failed, with a sentence to show. */
    public var problem: String? by mutableStateOf(null)
        private set

    /** A read with the passkey, or the update request, is on its way. */
    public var busy: Boolean by mutableStateOf(false)
        private set

    private var readAtMs: Double? = null
    private var poll: Cancellable? = null
    private var wasStreaming = false
    private var generation = 0L
    private var loading = false

    /** Status reads since the request that showed no run of it. */
    private var unseen = 0
    private var retry: Cancellable? = null
    private var retryMs = RETRY_FIRST_MS

    @Suppress("unused")
    private val token: Int = site.observe(::sessionMoved)

    /** The version the box runs, from its hello. */
    public val running: String?
        get() = site.session.box?.build?.takeIf { it.isNotEmpty() }

    /** Only an owner, over a box that serves its own API. */
    public val canChange: Boolean get() = site.canConfigure && site.hasPassthrough

    /** Whether the box is listening, for a view that reads when it comes back. */
    public val streaming: Boolean get() = site.session.phase == SessionPhase.STREAMING

    /** Whether the box has spoken, so a sentence about it is not invented. */
    public val heardFromBox: Boolean get() = site.heardFromBox

    public val offer: UpdateOffer?
        get() = (phase as? Phase.Native)?.let { UpdateOffer(it.check) }

    /** The box is gone for the restart, or the session dropped mid-run. */
    public val waitingForBox: Boolean
        get() {
            val run = run ?: return false
            if (run.outcome != null || run.sending) return false
            return site.session.phase != SessionPhase.STREAMING
        }

    // Reading

    /**
     * Read the check when the last answer is older than [maxAgeMs], and
     * follow an update the box already runs.
     */
    public suspend fun load(maxAgeMs: Double = 0.0): Unit = scope.runToEnd load@{
        if (!canChange || site.session.phase != SessionPhase.STREAMING || busy || loading || phase == Phase.AskFirst) return@load
        val at = readAtMs
        if (at != null && phase != Phase.Unknown && site.scheduler.nowMs - at < maxAgeMs) return@load
        // The row and the page may both ask as the page opens: one read.
        loading = true
        try {
            read(proof = false)
            followRunning()
        } finally {
            loading = false
        }
    }

    /**
     * Follow an update the box already runs, from its page or another
     * phone, once the check says the box updates itself.
     */
    private suspend fun followRunning() {
        if (run != null || phase !is Phase.Native) return
        val status = statusOrNull() ?: return
        if (!status.inFlight) return
        run = Run(target = status.target, from = running ?: "", startedAt = status.startedAt, status = status, sending = false)
        follow()
    }

    /** The box wants the passkey before it says: run the ceremony, then read. */
    public suspend fun checkWithProof(): Unit = scope.runToEnd check@{
        if (!canChange || busy) return@check
        busy = true
        try {
            val outcome = site.stepUp?.invoke() ?: StepUpOutcome.UNAVAILABLE
            if (outcome != StepUpOutcome.DONE) {
                problem = UpdateWords.text(outcome.help ?: "")
                return@check
            }
            read(proof = true)
            followRunning()
        } finally {
            busy = false
        }
    }

    private suspend fun read(proof: Boolean) {
        try {
            val (status, json) = send(ApiMethod.GET, "/api/version/check", stepUp = proof)
            readAtMs = site.scheduler.nowMs
            when {
                status in 200 until 300 -> {
                    val check = VersionCheck(json ?: JsonNull)
                    phase = if (check.native) Phase.Native(check) else Phase.Hosted(Host.Other)
                    problem = null
                }
                status == 503 && json?.get("error")?.string == "self-update disabled" -> {
                    phase = Phase.Hosted(host())
                    problem = null
                }
                status == 404 -> {
                    phase = Phase.OldBox
                    problem = null
                }
                else -> {
                    // Starting, or a handler that failed: read again in a while.
                    readAtMs = null
                    problem = SiteModel.statusHelp(status, null)
                    retryLater()
                    return
                }
            }
            answered()
        } catch (e: CancellationException) {
            throw e
        } catch (refusal: BoxRefusal) {
            val code = refusal.detail.code
            when {
                code == "E_NEEDS_STEP_UP" && !proof -> {
                    phase = Phase.AskFirst
                    problem = null
                }
                code == "E_UNKNOWN_OP" -> {
                    phase = Phase.OldBox
                    problem = null
                }
                else -> problem = SiteModel.refusalHelp(code, refusal.detail.args)
            }
        } catch (_: Exception) {
            problem = AppWords.text("Your box didn't answer. Still trying.")
            retryLater()
        }
    }

    /** The box answered: the next failure waits the shortest time again. */
    private fun answered() {
        retry?.cancel()
        retry = null
        retryMs = RETRY_FIRST_MS
    }

    /**
     * Read again once the box may answer, while the session streams; the
     * page reads anyway when the session comes back.
     */
    private fun retryLater() {
        if (retry != null) return
        val wait = retryMs
        retryMs = min(wait * 2, RETRY_LAST_MS)
        retry = site.scheduler.after(wait) {
            scope.launch {
                retry = null
                load()
            }
        }
    }

    /** Who updates FTW, on a box that does not update itself. */
    private suspend fun host(): Host {
        val answer = try {
            send(ApiMethod.GET, "/api/components")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Host.Other
        }
        if (answer.first !in 200 until 300) return Host.Other
        val bundle = answer.second?.get("bundle") ?: return Host.Other
        if (bundle["kind"]?.string != "home_assistant_addon") return Host.Other
        return Host.HomeAssistant(bundle["version"]?.string)
    }

    private suspend fun status(): UpdateStatus? {
        val (status, json) = send(ApiMethod.GET, "/api/version/update/status")
        if (status !in 200 until 300 || json == null) return null
        return UpdateStatus(json)
    }

    /** Swift's `try? await status()`. */
    private suspend fun statusOrNull(): UpdateStatus? = try {
        status()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun send(method: ApiMethod, path: String, body: JsonElement? = null, stepUp: Boolean = false): Pair<Int, JsonElement?> {
        val res = site.api(ApiRequest(method, path, body = body?.encoded(), stepUp = stepUp))
        val bytes = res.body
        return res.status to (if (bytes.isEmpty()) null else parseJson(bytes))
    }

    // Updating

    /**
     * Install the newer version the box offers. The box asks for the
     * passkey, then downloads, checks and restarts on its own; this phone
     * follows.
     */
    public suspend fun update(): Unit = scope.runToEnd update@{
        val offer = offer
        val target = offer?.target
        if (!canChange || busy || (run != null && run?.outcome == null) || offer == null || target == null) return@update
        busy = true
        try {
            updating(offer, target)
        } finally {
            busy = false
        }
    }

    private suspend fun updating(offer: UpdateOffer, target: String) {
        problem = null
        generation += 1
        unseen = 0
        run = Run(target = target, from = running ?: "", sending = true)
        // The box's run before this one, so the one this starts is told
        // from it. A run already under way, from the box's page or another
        // phone, is followed instead.
        val prior: UpdateStatus? = try {
            status()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            run = null
            problem = AppWords.text("Your box didn't answer. Nothing has changed. Try again when the home is live.")
            return
        }
        if (prior != null && prior.inFlight) {
            run = Run(target = prior.target, from = running ?: "", startedAt = prior.startedAt, status = prior, sending = false)
            follow()
            return
        }
        run = run?.copy(prior = prior?.startedAt)
        try {
            val body: JsonElement? = if (offer == UpdateOffer.Retry(target)) JsonObject(mapOf("retry" to JsonPrimitive(true))) else null
            val answer = site.callBox(ApiMethod.POST, "/api/version/update", body = body)
            val accepted = answer?.get("target")?.string?.takeIf { it.isNotEmpty() }
            run = run?.let { it.copy(sending = false, startedAt = answer?.get("started_at")?.string, target = accepted ?: it.target) }
            follow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            if (e.code == "E_NO_ANSWER") {
                // It may have reached the box. Follow the status; never send
                // the request twice.
                run = run?.copy(sending = false, startedAt = null)
                follow()
                return
            }
            run = null
            if (e.status == null) {
                // No ceremony, or a refusal that never reached the handler.
                problem = UpdateWords.text(e.help)
                return
            }
            if (e.status == 503) {
                // Only "self-update disabled" says something else updates
                // FTW; any other 503 is a native box whose API is starting.
                // The check tells the two apart.
                read(proof = false)
                if (phase is Phase.Hosted) return
                problem = UpdateWords.text("Your box is still starting. Nothing has changed. Try again in a moment.")
                return
            }
            // 409 or 502: read again, so the row says why from the box's
            // own state; a run that started meanwhile is followed.
            read(proof = false)
            problem = UpdateWords.text("Your box did not start the update. Nothing has changed.")
            val now = statusOrNull()
            if (now != null && now.inFlight) {
                problem = null
                run = Run(target = now.target, from = running ?: "", startedAt = now.startedAt, status = now, sending = false)
                follow()
            }
        } catch (_: Exception) {
            run = null
            problem = AppWords.text("That didn't work. Nothing on your box has changed.")
        }
    }

    /** Read the box's status again in two seconds, while the session streams. */
    private fun follow() {
        poll?.cancel()
        val run = run ?: return
        if (run.outcome != null || run.sending || site.session.phase != SessionPhase.STREAMING) return
        val mine = generation
        poll = site.scheduler.after(FOLLOW_MS) { scope.launch { tick(mine) } }
    }

    private suspend fun tick(mine: Long) {
        if (mine != generation || run?.outcome != null || site.session.phase != SessionPhase.STREAMING) return
        val read = statusOrNull()
        var run = this.run
        if (mine != generation || run == null || run.outcome != null) return
        if (read != null && matches(read, run)) {
            run = run.copy(status = read)
            if (run.startedAt == null) run = run.copy(startedAt = read.startedAt, target = read.target.ifEmpty { run.target })
            when (read.state) {
                "done" -> run = run.copy(outcome = Outcome.Done)
                "failed" -> run = run.copy(outcome = Outcome.Failed(read.message))
            }
            this.run = run
            if (run.outcome != null) {
                // What the box offers now: nothing newer, or a retry.
                read(proof = false)
                return
            }
        } else if (read != null && run.startedAt == null && !run.sending) {
            unseen += 1
            if (unseen >= UNSEEN_READS) {
                // The box answers, and no run of this request is there: it
                // never got it, or refused it with the answer lost. Nothing
                // is sent again; the button is back for the owner to press.
                this.run = null
                read(proof = false)
                if (mine == generation && this.run == null) {
                    problem = UpdateWords.text("Your box did not start the update. Nothing has changed.")
                }
                return
            }
        }
        follow()
    }

    /**
     * The session dropped or came back. Back, the status is read at once:
     * a restart is over.
     */
    private fun sessionMoved() {
        val streaming = site.session.phase == SessionPhase.STREAMING
        if (streaming == wasStreaming) return
        wasStreaming = streaming
        val run = run ?: return
        if (run.outcome != null || run.sending) return
        poll?.cancel()
        if (streaming) {
            val mine = generation
            scope.launch { tick(mine) }
        }
    }

    // What the screen says

    /** The update's three steps, lit as the box reports them. */
    public val steps: List<UpdateStep>
        get() {
            val run = run ?: return emptyList()
            return steps(run.status, run.outcome)
        }

    /** One sentence for where the run is now. */
    public val headline: String?
        get() {
            val run = run ?: return null
            return headline(run, running, site.session.phase == SessionPhase.STREAMING)
        }

    public companion object {
        internal const val FOLLOW_MS: Double = 2_000.0

        /**
         * Reads of the box's status, with the session up, that show no run
         * of this request before it counts as one the box never started.
         * The box writes the run's status before it answers, so the first
         * read after a reconnect already shows it; three allow for a read
         * that overtook it.
         */
        internal const val UNSEEN_READS: Int = 3

        /**
         * The first wait before reading again after the box could not
         * answer, doubled each time up to the last.
         */
        internal const val RETRY_FIRST_MS: Double = 5_000.0
        internal const val RETRY_LAST_MS: Double = 60_000.0

        /**
         * A status belongs to this run when the box named it so, or, with
         * the accepted reply lost, when it is newer than the run before.
         */
        internal fun matches(status: UpdateStatus, run: Run): Boolean {
            if (status.action.isNotEmpty() && status.action != "update") return false
            val startedAt = run.startedAt
            if (startedAt != null) return status.startedAt == startedAt
            return status.startedAt.isNotEmpty() && status.startedAt != (run.prior ?: "")
        }

        public fun steps(status: UpdateStatus?, outcome: Outcome?): List<UpdateStep> {
            val titles = listOf("Download", "Unpack and check", "Start the new version")
            val at = status?.step ?: 0
            return titles.mapIndexed { i, title ->
                val n = i + 1
                var mark = if (n < at) UpdateStep.Mark.DONE else if (n == at) UpdateStep.Mark.NOW else UpdateStep.Mark.WAITING
                when (outcome) {
                    Outcome.Done -> mark = UpdateStep.Mark.DONE
                    is Outcome.Failed -> if (n == max(at, 1)) mark = UpdateStep.Mark.FAILED else if (n > at) mark = UpdateStep.Mark.WAITING
                    null -> Unit
                }
                var detail: String? = null
                if (n == 1 && status != null && status.totalBytes > 0 && mark == UpdateStep.Mark.NOW) {
                    detail = UpdateWords.format("%@ of %@", megabytes(status.progressBytes), megabytes(status.totalBytes))
                }
                UpdateStep(n, UpdateWords.text(title), detail, mark)
            }
        }

        internal fun megabytes(bytes: Double): String =
            AppWords.decimal(String.format(Locale.ROOT, "%.1f", bytes / 1_000_000)) + " MB"

        public fun headline(run: Run, running: String?, streaming: Boolean): String {
            when (val outcome = run.outcome) {
                Outcome.Done -> return UpdateWords.format("%@ runs on your box.", running ?: run.target)
                is Outcome.Failed -> {
                    val now = running ?: run.from
                    if (now.isNotEmpty() && now != run.target) {
                        return UpdateWords.format("%@ did not start, so your box went back to %@.", run.target, now)
                    }
                    return UpdateWords.format("The update stopped. %@ still runs.", now)
                }
                null -> Unit
            }
            if (run.sending) return UpdateWords.text("Asking your box…")
            if (!streaming) {
                return if (run.status?.state == "restarting") {
                    UpdateWords.text("Your box is restarting. This phone reconnects by itself.")
                } else {
                    UpdateWords.text("Waiting for your box. This phone reconnects by itself.")
                }
            }
            return when (run.status?.state) {
                "pulling" -> UpdateWords.format("Downloading %@…", run.target)
                "checking" -> UpdateWords.format("Checking %@…", run.target)
                "restarting" -> UpdateWords.format("Starting %@…", run.target)
                else -> UpdateWords.text("Your box accepted the update.")
            }
        }

        /** What the row says under the version, for the offer. */
        public fun sentence(offer: UpdateOffer, running: String): String = when (offer) {
            UpdateOffer.Current -> UpdateWords.text("FTW is up to date.")
            is UpdateOffer.Update -> UpdateWords.format(
                "Your box downloads it, checks it and restarts on it. If it does not start, your box goes back to %@.", running,
            )
            is UpdateOffer.Retry -> UpdateWords.format("%@ did not start on your box before, so it went back to %@.", offer.version, running)
            is UpdateOffer.StoredData -> UpdateWords.format(
                "%@ changes how your box stores its data, which an update from here cannot do yet. %@ stays installed.", offer.version, running,
            )
            is UpdateOffer.NotReady -> UpdateWords.text(
                "Your box is not ready to update itself. Check its installation and free space on the box's own page.",
            )
            UpdateOffer.CheckFailed -> UpdateWords.text("Your box could not check for a newer version just now. It tries again by itself.")
        }

        /** Who updates FTW, in a sentence. */
        public fun sentence(host: Host): String = when (host) {
            is Host.HomeAssistant -> UpdateWords.text("Home Assistant installs FTW's updates on this box.")
            Host.Other -> UpdateWords.text(
                "FTW does not update itself on this box. With Docker, change FTW_VERSION in .env and run docker compose up -d --build.",
            )
        }
    }
}

/**
 * The release notes as lines a phone can show: headings, items and
 * paragraphs, with lines a list item wrapped onto joined again.
 */
public object ReleaseNotes {
    public sealed interface Block {
        public data class Heading(val text: String) : Block

        public data class Item(val text: String) : Block

        public data class Paragraph(val text: String) : Block
    }

    /** Swift's `CharacterSet.newlines`: a "\r\n" is two breaks there, and so here. */
    private val newlines = Regex("[\n\u000B\u000C\r\u0085  ]")

    public fun blocks(markdown: String): List<Block> {
        val out = mutableListOf<Block>()
        var open: Block? = null
        fun close() {
            open?.let { out += it }
            open = null
        }
        for (raw in markdown.split(newlines)) {
            val line = raw.trim { it.isWhitespace() && it !in "\n\r" }
            if (line.isEmpty()) {
                close()
                continue
            }
            if (line.startsWith("#")) {
                close()
                val title = line.dropWhile { it == '#' }.trim()
                if (title.isNotEmpty()) out += Block.Heading(title)
                continue
            }
            if (line.startsWith("- ") || line.startsWith("* ")) {
                close()
                open = Block.Item(line.drop(2))
                continue
            }
            open = when (val o = open) {
                is Block.Item -> Block.Item(o.text + " " + line)
                is Block.Paragraph -> Block.Paragraph(o.text + " " + line)
                else -> Block.Paragraph(line)
            }
        }
        close()
        return out
    }
}

/**
 * The words of the box's version and its update, in English or Swedish.
 * Keyed by the English, so a missing entry shows English; a test reads the
 * sources and fails on any sentence without Swedish.
 */
public object UpdateWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: AppWords.text(en) else en

    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, whole(a))
        }
        return out
    }

    /**
     * A version keeps to one line: "v0.164.0-beta.1" breaks nowhere, with
     * a non-breaking hyphen.
     */
    public fun whole(a: String): String {
        val first = a.firstOrNull() ?: return a
        if (!(first == 'v' || first.isDigit()) || a.none { it.isDigit() }) return a
        return a.replace("-", "‑")
    }

    internal val sv: Map<String, String> = mapOf(
        "Version" to "Version",
        "FTW on your box" to "FTW på boxen",
        "%@ is ready" to "%@ finns",
        "Update FTW" to "Uppdatera FTW",
        "Try this version again" to "Försök med den här versionen igen",
        "Check for a newer version" to "Sök efter en nyare version",
        "Your box wants to know it is you before it says whether a newer version exists." to
            "Boxen vill veta att det är du innan den säger om det finns en nyare version.",
        "Updates are chosen by this home's owner." to "Uppdateringar väljs av hemmets ägare.",
        "Shown when your box is in reach." to "Visas när boxen går att nå.",
        "Reading your box…" to "Läser från din box…",
        "Runs now" to "Körs nu",
        "Newer version" to "Nyare version",
        "What's new in %@" to "Nytt i %@",
        "Full release notes" to "All versionsinformation",
        "Home Assistant app %@" to "Home Assistant-app %@",
        "FTW is up to date." to "FTW är uppdaterad.",
        "Your box downloads it, checks it and restarts on it. If it does not start, your box goes back to %@." to
            "Boxen hämtar den, kontrollerar den och startar om på den. Om den inte startar går boxen tillbaka till %@.",
        "%@ did not start on your box before, so it went back to %@." to
            "%@ startade inte på boxen förra gången, så den gick tillbaka till %@.",
        "%@ changes how your box stores its data, which an update from here cannot do yet. %@ stays installed." to
            "%@ ändrar hur boxen lagrar sina data, och det kan en uppdatering härifrån inte göra än. %@ ligger kvar.",
        "Your box is not ready to update itself. Check its installation and free space on the box's own page." to
            "Boxen är inte redo att uppdatera sig. Kontrollera installationen och ledigt utrymme på boxens egen sida.",
        "Your box could not check for a newer version just now. It tries again by itself." to
            "Boxen kunde inte söka efter en nyare version just nu. Den försöker igen av sig själv.",
        "Home Assistant installs FTW's updates on this box." to "Home Assistant installerar FTW:s uppdateringar på den här boxen.",
        "FTW does not update itself on this box. With Docker, change FTW_VERSION in .env and run docker compose up -d --build." to
            "FTW uppdaterar inte sig själv på den här boxen. Med Docker ändrar du FTW_VERSION i .env och kör docker compose up -d --build.",
        "Your box did not start the update. Nothing has changed." to "Boxen startade inte uppdateringen. Inget har ändrats.",
        "Your box is still starting. Nothing has changed. Try again in a moment." to "Boxen startar fortfarande. Inget har ändrats. Försök igen om en stund.",
        "Download" to "Hämta",
        "Unpack and check" to "Packa upp och kontrollera",
        "Start the new version" to "Starta den nya versionen",
        "%@ of %@" to "%@ av %@",
        "%@ runs on your box." to "%@ körs på boxen.",
        "%@ did not start, so your box went back to %@." to "%@ startade inte, så boxen gick tillbaka till %@.",
        "The update stopped. %@ still runs." to "Uppdateringen avbröts. %@ körs fortfarande.",
        "Asking your box…" to "Frågar boxen…",
        "Your box is restarting. This phone reconnects by itself." to "Boxen startar om. Telefonen ansluter igen av sig själv.",
        "Waiting for your box. This phone reconnects by itself." to "Väntar på boxen. Telefonen ansluter igen av sig själv.",
        "Downloading %@…" to "Hämtar %@…",
        "Checking %@…" to "Kontrollerar %@…",
        "Starting %@…" to "Startar %@…",
        "Your box accepted the update." to "Boxen tog emot uppdateringen.",
        "The box said" to "Boxen sa",
        // The ceremony's own words, from `StepUpOutcome`.
        "That needs your face or fingerprint. Try again when you are ready." to
            "Det kräver ditt ansikte eller fingeravtryck. Försök igen när du är redo.",
        "This phone found no passkey for FTW. On the box's page, open Settings → FTW app, choose Show pairing code and pair this phone again. Keep the passkey it makes." to
            "Telefonen hittade ingen passkey för FTW. Öppna Settings → FTW app på boxens sida, välj ”Show pairing code” och para telefonen igen. Behåll den passkey som skapas.",
    )
}
