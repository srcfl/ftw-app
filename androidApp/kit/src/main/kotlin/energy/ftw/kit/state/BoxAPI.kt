package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.BoxRefusal
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.encoded
import energy.ftw.kit.support.parseJson
import energy.ftw.shared.SessionPhase
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.ApiResponse
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.support.get
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.min

/**
 * Something a screen can put in front of a person. [code] is kept for the
 * few callers that branch on it; no caller renders it.
 */
public class BoxApiError(
    public val code: String,
    override val help: String,
    /** The HTTP status when a handler answered. Null when none ran. */
    public val status: Int?,
    /** The handler's own words (`{"error": "…"}`), as the box wrote them. */
    public val said: String? = null,
) : Exception(code), HelpfulError {
    override fun equals(other: Any?): Boolean =
        other is BoxApiError && code == other.code && help == other.help && status == other.status && said == other.said

    override fun hashCode(): Int = listOf(code, help, status, said).hashCode()
}

/**
 * Call the box's own API and get JSON back, with sentences.
 *
 * It runs the step-up: a write refused with E_NEEDS_STEP_UP is asked
 * again once, after the passkey ceremony, and never with the flag before
 * one has run. The box prices each route; this app carries no list of
 * them. [freshStepUp] runs the ceremony first, for a route that asks for
 * it on the request itself whatever window a settings screen opened, such
 * as adding a watch.
 *
 * Throws [BoxApiError]; null is an answer with no body.
 */
public suspend fun SiteModel.callBox(
    method: ApiMethod,
    path: String,
    query: Map<String, String> = emptyMap(),
    body: JsonElement? = null,
    freshStepUp: Boolean = false,
): JsonElement? {
    if (freshStepUp) {
        val outcome = stepUp?.invoke() ?: StepUpOutcome.UNAVAILABLE
        if (outcome != StepUpOutcome.DONE) throw BoxApiError("E_NEEDS_STEP_UP", outcome.help ?: "", null)
    }
    val res = sendBox(method, path, query, body, freshStepUp)
    if (res.status !in 200 until 300) {
        val code = SiteModel.codeFromBody(res.body)
        throw BoxApiError(code ?: "HTTP_${res.status}", SiteModel.statusHelp(res.status, code), res.status, SiteModel.saidInBody(res.body))
    }
    val bytes = res.body
    if (bytes.isEmpty()) return null
    return parseJson(bytes) ?: throw BoxApiError("E_BAD_BODY", AppWords.text("Your box sent something this app couldn't read."), res.status)
}

private suspend fun SiteModel.sendBox(method: ApiMethod, path: String, query: Map<String, String>, body: JsonElement?, stepUp: Boolean): ApiResponse {
    try {
        return api(ApiRequest(method, path, query, body?.encoded(), stepUp))
    } catch (refusal: BoxRefusal) {
        val code = refusal.detail.code
        // The one place a step-up runs, and only once. A second refusal
        // after a ceremony is the box saying something else.
        if (code == "E_NEEDS_STEP_UP" && !stepUp) {
            val outcome = this.stepUp?.invoke() ?: StepUpOutcome.UNAVAILABLE
            if (outcome != StepUpOutcome.DONE) throw BoxApiError(code, outcome.help ?: "", null)
            return sendBox(method, path, query, body, stepUp = true)
        }
        throw BoxApiError(code, SiteModel.refusalHelp(code, refusal.detail.args), null)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // No code and no status: the wire went away or the deadline
        // passed. Both heal on their own.
        throw BoxApiError("E_NO_ANSWER", AppWords.text("Your box didn't answer. Still trying."), null)
    }
}

/** The words a handler that refused put in `error`, or null. */
internal fun SiteModel.Companion.saidInBody(body: ByteArray): String? {
    if (body.isEmpty()) return null
    return parseJson(body)?.get("error")?.string?.trim()?.takeIf { it.isNotEmpty() }
}

internal fun SiteModel.Companion.codeFromBody(body: ByteArray): String? {
    if (body.isEmpty()) return null
    return parseJson(body)?.get("code")?.string?.takeIf { it.startsWith("E_") }
}

/** What happens now, for a refusal that never reached a handler. */
public fun SiteModel.Companion.refusalHelp(code: String, args: Map<String, Cbor> = emptyMap()): String = when (code) {
    "E_UNKNOWN_OP" -> AppWords.text("Your box doesn't have that yet — it may be running older software.")
    "E_UNAVAILABLE" -> AppWords.text(
        if (args["reason"]?.string == "busy") {
            "Your box is busy with something else. This will fill in shortly."
        } else {
            "Your box can't answer that right now. Still trying."
        },
    )
    "E_SCOPE_DENIED" -> AppWords.text("Only the owner of this home can change that.")
    "E_GRANT_REVOKED" -> AppWords.text("Your access to this home was withdrawn by its owner.")
    "E_USE_CMD" -> AppWords.text("That has to be done from the controls on the home screen.")
    "E_UNSUPPORTED_MEDIA", "E_WHOLE_DOCUMENT", "E_LOCAL_ONLY" -> AppWords.text("That one is only available on your box's own page, from home.")
    "E_RESPONSE_TOO_LARGE" -> AppWords.text("That's more than we can send over your connection — narrow the range.")
    "E_NEEDS_STEP_UP" -> AppWords.text("Your box needs more proof than this phone can give. Do it on your box.")
    else -> AppWords.text("That didn't work. Nothing on your box has changed.")
}

/** What happens now, for a status a handler answered with. */
public fun SiteModel.Companion.statusHelp(status: Int, code: String?): String {
    if (code == "E_LAST_OWNER_PROTECTED") return AppWords.text("Someone has to own this home, so the last owner cannot be removed.")
    return when {
        status == 404 -> AppWords.text("That's no longer on your box.")
        status == 403 -> AppWords.text("Your box refused that from this phone.")
        status == 409 -> AppWords.text("Something changed on your box first. Nothing here was applied.")
        status == 503 -> AppWords.text("Your box can't answer that yet. Still trying.")
        status >= 500 -> AppWords.text("Something went wrong on your box. Nothing has changed.")
        else -> AppWords.text("Your box couldn't do that.")
    }
}

/**
 * Runs [block] to its end in this scope, the owner's, and waits for it.
 * On iPhone a command, its waits and a shared read wait on continuations
 * a cancel never reaches, so they finish and settle the model whatever
 * becomes of the task that asked. Here the same holds: a caller that is
 * cancelled, such as a sheet's scope closing, stops only its own wait. The
 * block starts at once, in the caller's turn and with its [ReadOrder], as
 * a Swift task keeps its task-locals. What it throws goes to the caller,
 * never to the owner's scope; ending that scope ends the block.
 */
internal suspend fun <T> CoroutineScope.runToEnd(block: suspend () -> T): T {
    val done = CompletableDeferred<T>()
    launch(currentCoroutineContext()[ReadOrder] ?: EmptyCoroutineContext, start = CoroutineStart.UNDISPATCHED) {
        try {
            done.complete(block())
        } catch (e: Throwable) {
            done.completeExceptionally(e)
        }
    }
    return done.await()
}

/**
 * One rule for everything a screen asks the box for. [want] names the
 * data by its age: the five minutes for history, the quarter for the
 * plan, the day for prices. An answer stands while that name holds. When
 * someone starts looking again (a view appears, or the stream comes back)
 * an answer older than [ttlMs] no longer stands. Neither a view appearing
 * nor a redial asks by itself, and no timer does: an answer from before
 * the app went to the background still stands when it comes back.
 *
 * An answer a dropped carrier never gave is asked for at the next live
 * moment. A failure is asked again after a wait that doubles up to a
 * quarter of an hour. Reads that wait for the box's one API slot go in
 * [order].
 *
 * [want] names what to ask for, or null when nobody looks. [ask] throws
 * to be asked again. Each ask runs in [scope], the owner's: [stop] leaves
 * a read already on the wire to land unheard, as on iPhone, since its
 * slot at the box is taken either way; ending the owner's scope ends it.
 */
public class LiveAsk(
    private val site: SiteModel,
    private val scope: CoroutineScope,
    private val order: ReadOrder = ReadOrder.LATER,
    private val ttlMs: Double = Double.POSITIVE_INFINITY,
    private val want: () -> String?,
    private val ask: suspend () -> Unit,
) {
    private class Answer(val name: String, val atMs: Double)

    /** The last answer, by name, and when it came. */
    private var answered: Answer? = null

    /** What is on the wire now. */
    private var asking: String? = null

    /** What failed, waiting out its backoff. */
    private var failed: String? = null

    /** Whether someone looked at the last evaluation, while it streamed. */
    private var looking = false
    private var waitMs = RETRY_MS
    private var timer: Cancellable? = null
    private var generation = 0
    private var token: Int? = site.observe(::evaluate)

    public fun stop() {
        generation += 1
        timer?.cancel()
        token?.let { site.unobserve(it) }
        token = null
    }

    /**
     * Check whether to ask now. Called on every session change and clock
     * tick, and by the owner when what it wants changes.
     */
    public fun evaluate() {
        if (token == null) return
        if (site.session.phase != SessionPhase.STREAMING) {
            // What was on the wire is settled with the carrier. The next
            // live moment asks again at once rather than waiting out a
            // backoff; an answer already given still stands.
            generation += 1
            asking = null
            failed = null
            waitMs = RETRY_MS
            timer?.cancel()
            looking = false
            return
        }
        val name = want()
        if (name == null) {
            // Nobody looks: no retry. What is on the wire may still land.
            failed = null
            timer?.cancel()
            looking = false
            return
        }
        if (!looking) {
            looking = true
            val answered = answered
            if (answered != null && site.scheduler.nowMs - answered.atMs >= ttlMs) this.answered = null
        }
        if (asking == name || failed == name || answered?.name == name) return
        start(name)
    }

    private fun start(name: String) {
        timer?.cancel()
        failed = null
        asking = name
        generation += 1
        val mine = generation
        scope.launch {
            val ok = try {
                withContext(order) { ask() }
                true
            } catch (e: CancellationException) {
                // The owner's scope ended: nothing is left to settle.
                if (!isActive) throw e
                // A cancel from elsewhere, such as a shared read whose
                // first reader went away, fails like any other error, as
                // Swift's catch takes them all.
                false
            } catch (_: Exception) {
                false
            }
            if (mine != generation) return@launch
            asking = null
            if (ok) {
                answered = Answer(name, site.scheduler.nowMs)
                waitMs = RETRY_MS
            } else {
                failed = name
                timer = site.scheduler.after(waitMs) {
                    failed = null
                    evaluate()
                }
                waitMs = min(waitMs * 2, CEILING_MS)
            }
        }
    }

    internal companion object {
        const val RETRY_MS: Double = 30_000.0
        const val CEILING_MS: Double = 15 * 60_000.0
    }
}
