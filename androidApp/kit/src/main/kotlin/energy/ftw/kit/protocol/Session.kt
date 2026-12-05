package energy.ftw.kit.protocol

import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.carrier.CarrierStatus
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.state.HomeCache
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.Scheduler
import energy.ftw.kit.support.double
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.optObject
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.string
import energy.ftw.kit.support.swiftInt
import energy.ftw.kit.support.texts
import energy.ftw.kit.support.uLong
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.Prices
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.identity.CloudIdentity
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.ApiResponse
import energy.ftw.wire.protocol.BootProgress
import energy.ftw.wire.protocol.BoxInfo
import energy.ftw.wire.protocol.BoxMode
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Delta
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.protocol.ErrorMsg
import energy.ftw.wire.protocol.FieldDef
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.protocol.Guard
import energy.ftw.wire.protocol.HelloOk
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.HistEnd
import energy.ftw.wire.protocol.HistQuery
import energy.ftw.wire.protocol.ModeInfo
import energy.ftw.wire.protocol.Prices as pricesFrom
import energy.ftw.wire.protocol.Proto
import energy.ftw.wire.protocol.Snap
import energy.ftw.wire.protocol.Source
import energy.ftw.wire.protocol.TerminateReason
import energy.ftw.wire.support.hex
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.pow

/**
 * What the session knows: handshake, subscription and the field register.
 *
 * Freshness is two facts, never one: [carrier], how frames are reaching us,
 * and [sources], whether the box's own devices are answering.
 */
public data class SessionState(
    val phase: SessionPhase = SessionPhase.IDLE,
    val carrier: CarrierKind = CarrierKind.NONE,
    val proto: Int = Proto.MAX,
    val mode: BoxMode = BoxMode.FULL,
    val caps: Set<String> = emptySet(),
    /**
     * What this enrolment may do, as the box named it. Read only to decide
     * what to draw. A box from before roles sends nothing and treats every
     * paired phone as an owner, so that is what absent means.
     */
    val role: String = Contract.ROLE_OWNER,
    /**
     * That role expanded, as the box expanded it. What a control is checked
     * against; [role] is what a sentence names.
     */
    val scopes: Set<String> = Contract.ROLE_SCOPES[Contract.ROLE_OWNER].orEmpty().toSet(),
    /**
     * Whether the box has answered a hello since the app opened. Before
     * that, role and caps are this app's opening assumptions, and a screen
     * that states something about the box from them would be inventing it.
     */
    val heardFromBox: Boolean = false,
    val box: BoxInfo? = null,
    /** FTW Cloud as the box described it in hello: its key, home and names. Null while the grant is off. */
    val cloud: CloudIdentity? = null,
    /** Box uptime at the last frame. All ages are deltas against this. */
    val uptimeMs: Double = 0.0,
    val controlRev: ULong = 0uL,
    val fields: Map<Int, Double> = emptyMap(),
    val dict: Map<Int, FieldDef> = emptyMap(),
    val sources: Map<String, Source> = emptyMap(),
    val dispatchBlockedBy: List<String> = emptyList(),
    val boot: BootProgress? = null,
    val lastError: ErrorMsg? = null,
    val terminated: TerminateReason? = null,
    /** The box says this app is too old for everything. */
    val needsUpdate: Boolean = false,
    /**
     * FTW Cloud turned this phone away: the home already has as many
     * sessions as it serves. Someone else is looking; nothing broke. Set
     * when a carrier closes as busy, and kept while it dials again and
     * opens, since only the box's answer shows this phone got in. Cleared
     * when the box answers hello or a new carrier is connected.
     */
    val busy: Boolean = false,
    /** The last delta could not carry every changed field. Not a fault. */
    val truncated: Boolean = false,
    /** Every mode the box accepts, in its order. Field 1 indexes this list. */
    val modes: List<ModeInfo> = emptyList(),
    /**
     * What the box means to do, as it last said. Kept here because a plan
     * also arrives unasked, right after a command this phone sent.
     */
    val plan: Plan? = null,
)

/** What lane 0 carries and how often. */
public data class Subscription(
    /** Lane 0 bucket, fixed for the session. */
    val bucket: Int = 512,
    /** 1 while someone can see it, 0.2 while hidden. */
    val hz: Double = 1.0,
) {
    internal val cbor: Cbor get() = Cbor.map("bucket" to Cbor.int(bucket), "hz" to Cbor.number(hz))
}

/** Errors carry what a screen needs, never a code it would have to render. */
public sealed class SessionError(message: String) : Exception(message) {
    public class NoCarrier : SessionError("no carrier")

    public class CarrierClosed : SessionError("the carrier closed")

    public class TimedOut(public val what: String) : SessionError("$what timed out")

    public class OutOfOrder : SessionError("a chunk came out of order")

    public class NoStatus : SessionError("the answer had no status")

    public class QueueTimedOut : SessionError("waited too long for the API slot")
}

/** The box answered a request with a stable code instead of an answer. */
public class BoxRefusal(public val detail: ErrorMsg) : Exception(detail.code)

/** A command's fate as a sentence the person can act on. */
public class CommandError(public val code: String, override val help: String) : Exception(code), HelpfulError {
    override fun equals(other: Any?): Boolean = other is CommandError && code == other.code && help == other.help

    override fun hashCode(): Int = 31 * code.hashCode() + help.hashCode()
}

/**
 * Which read goes first when several wait for the box's one API slot: what
 * Now's car needs, then the mode, then the plan, then the device status,
 * then the rest. Anything a person asked for goes before all of them.
 *
 * A coroutine context element, as Swift's task-local is: `LiveAsk` runs
 * its read inside `withContext(order)`, and [Session.api] reads it. A read
 * with none is a person's.
 */
public enum class ReadOrder : CoroutineContext.Element {
    PERSON,
    LOADPOINTS,
    PREFS,
    PLAN,
    STATUS,
    LATER,
    ;

    override val key: CoroutineContext.Key<*> get() = Key

    public companion object Key : CoroutineContext.Key<ReadOrder> {
        /** The order of the read running now. */
        public suspend fun current(): ReadOrder = currentCoroutineContext()[Key] ?: PERSON
    }
}

/**
 * The session: handshake, subscription and the field register.
 *
 * Owns exactly one carrier at a time and turns frames into state.
 * Everything above reads state; nothing above touches a frame. Confined to
 * the models' thread, as the carriers are; its requests suspend until the
 * box answers, a deadline passes or the carrier goes.
 */
public class Session(
    private val build: String,
    private val ua: String = "native",
    private val locales: List<String> = listOf("en"),
    subscription: Subscription = Subscription(),
    private val scheduler: Scheduler,
) {
    public var state: SessionState = SessionState()
        private set(value) {
            field = value
            onChange?.invoke(value)
        }

    /**
     * Request frames sent since the session was made: history, the plan,
     * prices and API reads. Commands are not counted; a person asked.
     */
    public var requestsSent: Int = 0
        private set

    /** One listener: the site model. Called after every change. */
    public var onChange: ((SessionState) -> Unit)? = null

    private var subscription = subscription
    private var carrier: Carrier? = null
    private var helloSub: Subscription? = null

    /**
     * A hello asked for while streaming, for its session information
     * alone: its `hello_ok` leaves the stream as it is.
     */
    private var refreshingHello = false
    private var nextRequestId: UInt = 1u
    private var bootRetry: Cancellable? = null

    /** A request waiting for its answer, under a deadline. */
    private sealed interface Waiting {
        val continuation: CancellableContinuation<*>
        val timer: Cancellable?
    }

    private class Pending<T>(override val continuation: CancellableContinuation<T>, override val timer: Cancellable?) : Waiting

    private class PendingApi(override val continuation: CancellableContinuation<ApiResponse>) : Waiting {
        override var timer: Cancellable? = null
        var status: Int? = null
        var headers: Map<String, String> = emptyMap()
        val chunks = ByteArrayOutputStream()
        var nextSeq = 0
    }

    private class PendingCommand(
        val continuation: CancellableContinuation<CmdResult>,
        val ackTimer: Cancellable,
        val confirmTimer: Cancellable,
        val onAck: (() -> Unit)?,
    ) {
        var acked = false
    }

    private class PendingHistory(val onChunk: (HistChunk) -> Unit, override val continuation: CancellableContinuation<HistEnd>) : Waiting {
        override var timer: Cancellable? = null
    }

    private class ApiWaiter(val id: Int, val order: ReadOrder, val continuation: CancellableContinuation<Unit>, val timer: Cancellable)

    private val pendingPrices = LinkedHashMap<UInt, Pending<Prices>>()
    private val pendingHistory = LinkedHashMap<UInt, PendingHistory>()
    private val pendingPlan = LinkedHashMap<UInt, Pending<Plan>>()
    private val pendingApi = LinkedHashMap<UInt, PendingApi>()
    private val pendingCommands = LinkedHashMap<String, PendingCommand>()
    private val pendingAsks = LinkedHashMap<UInt, Pending<Cbor>>()

    // The api queue: one call on the wire at a time, because that is how
    // many the box serves. Waiting calls go in ReadOrder, then in turn.
    private var apiBusy = false
    private val apiWaiters = mutableListOf<ApiWaiter>()
    private var apiWaiterSeq = 0
    private var apiGeneration = 0
    private var apiGrant: Cancellable? = null

    // Lifecycle

    /**
     * Seed state from the cache before any carrier exists, in one change.
     * The readings were true when captured and the band says how long ago;
     * carrier stays `cache`, which is a carrier and not a failure.
     *
     * [hello] is what the box said at hello on an earlier launch: its caps,
     * its modes, the box and this phone's role, so the mode label and the
     * household's clock are there in the first frame. `heardFromBox` stays
     * false, so none of it unlocks a control, and hello replaces it all.
     *
     * The cache read races the connect. Landing mid-handshake, only the
     * data paints: the phase, carrier and clock belong to the connection.
     */
    public fun restore(snapshot: CachedSnapshot?, hello: HomeCache.Hello? = null) {
        var s = state
        if (hello != null && !s.heardFromBox) s = hello.apply(s)
        if (snapshot != null) {
            s = when (s.phase) {
                SessionPhase.STREAMING -> s
                SessionPhase.HANDSHAKING, SessionPhase.SUBSCRIBING, SessionPhase.BOOTING ->
                    if (s.fields.isEmpty()) snapshot.apply(s, includeClock = false) else s
                else -> snapshot.apply(s, includeClock = true).copy(phase = SessionPhase.IDLE, carrier = CarrierKind.CACHE)
            }
        }
        state = s
    }

    /** Attach a carrier and start the handshake. Replaces any current one. */
    public fun connect(next: Carrier) {
        detach()
        // Keep the readings, but drop the old transport claim now: an old
        // stream must never read as live while the new carrier dials. What
        // turned the old one away says nothing about the new one.
        state = state.copy(phase = SessionPhase.IDLE, carrier = CarrierKind.NONE, busy = false)
        carrier = next
        next.setHandlers(
            onFrame = ::onFrame,
            onStatus = { status -> if (carrier === next) onCarrierStatus(status, next.kind) },
        )
        if (next.status.isOpen) onCarrierStatus(next.status, next.kind)
    }

    public fun close() {
        detach()
        state = state.copy(phase = SessionPhase.IDLE, carrier = CarrierKind.NONE, busy = false)
    }

    /** Match lane 0 to whether anybody can see it. The bucket stays fixed. */
    public fun setTelemetryHz(hz: Double) {
        if (subscription.hz == hz) return
        subscription = subscription.copy(hz = hz)
        if (state.phase == SessionPhase.SUBSCRIBING || state.phase == SessionPhase.STREAMING) sendSub()
    }

    /** Ask the carrier stack to replace a path that may have slept stale. */
    public fun wake(): Boolean {
        val carrier = carrier ?: return false
        carrier.wake()
        return true
    }

    public val hasCarrier: Boolean get() = carrier != null

    // Freshness

    /**
     * Age of a source's last good reading, in ms of box uptime. Null when the
     * two numbers come from different boots: unknown, not "just now".
     */
    public fun ageOf(srcId: String): Double? {
        val src = state.sources[srcId] ?: return null
        val age = state.uptimeMs - src.lastOkMs
        return if (age < 0) null else age
    }

    /** Worst state across the given sources. */
    public fun worstSourceState(ids: List<String>): SourceState =
        ids.maxOfOrNull { state.sources[it]?.state ?: SourceState.NEVER } ?: SourceState.LIVE

    // Requests

    private fun takeRequestId(): UInt {
        val id = nextRequestId
        // u32, and wrapping is harmless: a request that old has settled.
        nextRequestId = if (nextRequestId == UInt.MAX_VALUE) 1u else nextRequestId + 1u
        return id
    }

    /**
     * Prices across a window. Wall clock, unlike every age: prices are
     * about hours a person plans around.
     */
    public suspend fun prices(fromMs: Double, toMs: Double): Prices {
        if (carrier == null) throw SessionError.NoCarrier()
        val id = takeRequestId()
        val frame = Frame.encodeBulk(Envelope("price.get", id, Cbor.map("fromMs" to Cbor.ms(fromMs), "toMs" to Cbor.ms(toMs))))
        return single(pendingPrices, id, frame, PRICE_TIMEOUT_MS, "prices", failUnsent = false)
    }

    /**
     * A history window. Tiles arrive as they land; the call returns on
     * `hist.end`. Bulk lane: a query carrying a `have` list varies in length.
     */
    public suspend fun history(query: HistQuery, onChunk: (HistChunk) -> Unit): HistEnd {
        if (carrier == null) throw SessionError.NoCarrier()
        val id = takeRequestId()
        val frame = Frame.encodeBulk(Envelope("hist.query", id, query.cbor))
        return suspendCancellableCoroutine { cont ->
            pendingHistory[id] = PendingHistory(onChunk, cont)
            cont.invokeOnCancellation { pendingHistory.remove(id)?.timer?.cancel() }
            armHistory(id)
            sent()
            carrier?.send(frame)
        }
    }

    /** What the box means to do. The answer also lands on `state.plan`. */
    public suspend fun plan(): Plan {
        if (carrier == null) throw SessionError.NoCarrier()
        val id = takeRequestId()
        val frame = Frame.encodeBulk(Envelope("plan.get", id))
        return single(pendingPlan, id, frame, PLAN_TIMEOUT_MS, "plan", failUnsent = false)
    }

    /**
     * One of the box's own messages that answers in kind: the agent
     * messages, which get `agent.ok` with the request's id, or an `error`
     * with it ([BoxRefusal]). Bulk lane, since a signed body or a list of
     * grants varies in length with what it says.
     */
    public suspend fun ask(t: String, body: Cbor, timeoutMs: Double = PLAN_TIMEOUT_MS): Cbor {
        if (carrier == null) throw SessionError.NoCarrier()
        val id = takeRequestId()
        val frame = Frame.encodeBulk(Envelope(t, id, body))
        return single(pendingAsks, id, frame, timeoutMs, t, failUnsent = true)
    }

    /** One request that one message answers, under one deadline. */
    private suspend fun <T> single(
        table: MutableMap<UInt, Pending<T>>,
        id: UInt,
        frame: ByteArray,
        timeoutMs: Double,
        timedOut: String,
        failUnsent: Boolean,
    ): T = suspendCancellableCoroutine { cont ->
        val timer = scheduler.after(timeoutMs) { table.remove(id)?.continuation?.resumeWithException(SessionError.TimedOut(timedOut)) }
        table[id] = Pending(cont, timer)
        cont.invokeOnCancellation { table.remove(id)?.timer?.cancel() }
        sent()
        if (carrier?.send(frame) != true && failUnsent) {
            table.remove(id)?.let {
                it.timer?.cancel()
                it.continuation.resumeWithException(SessionError.CarrierClosed())
            }
        }
    }

    /**
     * Call the box's own HTTP API. A 404 is an answer here, not a failure;
     * [BoxRefusal] means the passthrough refused and no handler ran.
     *
     * One call on the wire at a time, in [ReadOrder]. The queue is released
     * on settle, not success, and a call never crosses a disconnect into a
     * new session.
     */
    public suspend fun api(req: ApiRequest): ApiResponse {
        val generation = apiGeneration
        acquireApiSlot(ReadOrder.current())
        try {
            var attempt = 0
            while (true) {
                if (generation != apiGeneration) throw SessionError.CarrierClosed()
                try {
                    return dispatchApi(req)
                } catch (refusal: BoxRefusal) {
                    // The box can send its last frame before releasing its slot.
                    // Only this explicit refusal proves no handler ran; never
                    // retry anything else.
                    val d = refusal.detail
                    if (d.code != "E_UNAVAILABLE" || d.args["reason"]?.string != "busy" || !d.retryable || attempt >= 3) throw refusal
                    sleep(250 * 2.0.pow(attempt))
                    attempt += 1
                }
            }
        } finally {
            releaseApiSlot()
        }
    }

    private suspend fun sleep(ms: Double) = suspendCancellableCoroutine { cont ->
        val timer = scheduler.after(ms) { cont.resume(Unit) }
        cont.invokeOnCancellation { timer.cancel() }
    }

    private suspend fun acquireApiSlot(order: ReadOrder) {
        apiWaiterSeq += 1
        val mine = apiWaiterSeq
        suspendCancellableCoroutine { cont ->
            val timer = scheduler.after(API_TIMEOUT_MS) {
                if (apiWaiters.removeAll { it.id == mine }) cont.resumeWithException(SessionError.QueueTimedOut())
            }
            apiWaiters += ApiWaiter(mine, order, cont, timer)
            cont.invokeOnCancellation {
                timer.cancel()
                apiWaiters.removeAll { it.id == mine }
            }
            if (order == ReadOrder.PERSON) {
                grantApiSlot()
            } else if (!apiBusy && apiGrant == null) {
                apiGrant = scheduler.after(API_GATHER_MS) {
                    apiGrant = null
                    grantApiSlot()
                }
            }
        }
    }

    private fun releaseApiSlot() {
        apiBusy = false
        grantApiSlot()
    }

    /** The slot to the first waiting call in order. */
    private fun grantApiSlot() {
        if (apiBusy) return
        val next = apiWaiters.minWithOrNull(compareBy<ApiWaiter>({ it.order }, { it.id })) ?: return
        apiWaiters.remove(next)
        next.timer.cancel()
        apiBusy = true
        // A caller cancelled after the grant never runs its call: the slot
        // goes on to the next.
        next.continuation.resume(Unit) { _, _, _ -> releaseApiSlot() }
    }

    private suspend fun dispatchApi(req: ApiRequest): ApiResponse {
        val carrier = carrier ?: throw SessionError.NoCarrier()
        if (carrier.status is CarrierStatus.Closed) throw SessionError.CarrierClosed()
        val id = takeRequestId()
        val frame = Frame.encodeBulk(Envelope("api.req", id, req.cbor))
        return suspendCancellableCoroutine { cont ->
            pendingApi[id] = PendingApi(cont)
            cont.invokeOnCancellation { pendingApi.remove(id)?.timer?.cancel() }
            armApi(id)
            sent()
            carrier.send(frame)
        }
    }

    /**
     * Express an intent and follow it to its outcome. Three deadlines,
     * because they are three events: no ack means it never reached the box;
     * ack but no result means the hardware has not confirmed; a result is
     * what actually happened. [onAck] runs when the box takes the intent,
     * so a screen can say so before the result. [cmdId] is given when the
     * intent was made elsewhere (the watch), so the box runs it once
     * whichever way it arrives.
     */
    public suspend fun command(
        op: String,
        args: List<Pair<String, Cbor>>,
        guards: List<Guard> = emptyList(),
        onAck: (() -> Unit)? = null,
        cmdId: String? = null,
    ): CmdResult {
        val carrier = carrier ?: throw SessionError.NoCarrier()
        val id = cmdId ?: uuidv7(scheduler.nowMs)
        val body = Cbor.map(
            "cmdId" to Cbor.Text(id),
            "op" to Cbor.Text(op),
            "args" to Cbor.map(args),
            // Box uptime, the only clock both ends agree on.
            "notValidAfterMs" to Cbor.ms(state.uptimeMs + CMD_VALID_FOR_MS),
            "expect" to Cbor.map(
                "rev" to Cbor.Unsigned(state.controlRev),
                "guards" to Cbor.Array(guards.map { Cbor.map("fid" to Cbor.int(it.fid), "op" to Cbor.Text(it.op), "value" to Cbor.number(it.value)) }),
            ),
        )
        val frame = Frame.encode(lane = Frame.LANE_CONTROL, envelope = Envelope("cmd", b = body), bucket = subscription.bucket)
        // A carrier that is reconnecting inside itself would drop the frame
        // in silence; saying so now beats waiting out the ack deadline.
        if (!carrier.status.isOpen) throw notSent()
        return suspendCancellableCoroutine { cont ->
            val ackTimer = scheduler.after(CMD_ACK_TIMEOUT_MS) {
                val p = pendingCommands[id]
                if (p != null && !p.acked) {
                    pendingCommands.remove(id)
                    p.confirmTimer.cancel()
                    p.continuation.resumeWithException(notSent())
                }
            }
            val confirmTimer = scheduler.after(CMD_CONFIRM_TIMEOUT_MS) {
                val p = pendingCommands[id]
                if (p != null && p.acked) {
                    pendingCommands.remove(id)
                    // Accepted, never confirmed: not a failure and not a
                    // success, and the screen has to be able to say so.
                    p.continuation.resume(CmdResult(id, CmdResult.State.UNCONFIRMED))
                }
            }
            pendingCommands[id] = PendingCommand(cont, ackTimer, confirmTimer, onAck)
            cont.invokeOnCancellation {
                pendingCommands.remove(id)?.let {
                    it.ackTimer.cancel()
                    it.confirmTimer.cancel()
                }
            }
            if (!carrier.send(frame)) {
                pendingCommands.remove(id)?.let {
                    it.ackTimer.cancel()
                    it.confirmTimer.cancel()
                    it.continuation.resumeWithException(notSent())
                }
            }
        }
    }

    /**
     * One request frame more. iPhone also logs what it asked, under the
     * "asks" category, so a log can count what a return from the background
     * costs; `:kit` has no log, so the count is the measure here.
     */
    private fun sent() {
        requestsSent += 1
    }

    // Frames in

    private fun onCarrierStatus(status: CarrierStatus, kind: CarrierKind) {
        when (status) {
            is CarrierStatus.Open -> {
                // A carrier that opens again after a busy close keeps busy:
                // the service may turn this phone away again before the box
                // answers. Hello's answer clears it.
                state = state.copy(phase = SessionPhase.HANDSHAKING, carrier = kind)
                sendHello()
            }
            is CarrierStatus.Closed -> {
                // Losing the carrier does not clear the readings. They are still
                // true, just older, and the band says so.
                state = state.copy(phase = SessionPhase.FAILED, carrier = CarrierKind.NONE, busy = status.isBusy)
                bootRetry?.cancel()
                // The ordinary way a carrier goes away: it reconnects inside
                // itself, keeping its handlers. Every request in flight ends now,
                // so no view waits out a deadline against a reply that cannot come.
                settlePending()
            }
            CarrierStatus.Connecting -> Unit
        }
    }

    private fun onFrame(bytes: ByteArray) {
        // A frame that does not parse is not a reason to tear down a working
        // session; the next one may be fine.
        val frame = runCatching { Frame.decode(bytes) }.getOrNull() ?: return
        val env = frame.envelope
        val body = env.b ?: Cbor.EMPTY_MAP
        when (env.t) {
            "hello_ok" -> onHelloOk(HelloOk.from(body))
            "snap" -> onSnap(Snap.from(body))
            "delta" -> onDelta(Delta.from(body), frame.truncated)
            "tick" -> state = state.copy(uptimeMs = body["uptimeMs"]?.double ?: state.uptimeMs)
            "price" -> {
                val id = env.id ?: return
                val p = pendingPrices.remove(id) ?: return
                p.timer?.cancel()
                p.continuation.resume(pricesFrom(body))
            }
            "hist.chunk" -> {
                val id = env.id ?: return
                val chunk = HistChunk.from(body) ?: return
                val p = pendingHistory[id] ?: return
                armHistory(id)
                p.onChunk(chunk)
            }
            "hist.end" -> {
                val id = env.id ?: return
                val p = pendingHistory.remove(id) ?: return
                p.timer?.cancel()
                p.continuation.resume(HistEnd.from(body))
            }
            "plan" -> {
                // Asked for, or pushed after a command: either way the box's
                // latest word on what it means to do.
                val plan = Plan.from(body)
                state = state.copy(plan = plan)
                val p = env.id?.let { pendingPlan.remove(it) } ?: return
                p.timer?.cancel()
                p.continuation.resume(plan)
            }
            "api.head" -> onApiHead(env.id, body)
            "api.chunk" -> onApiChunk(env.id, body)
            "api.end" -> onApiEnd(env.id, body)
            "cmd.ack" -> {
                val p = body["cmdId"]?.string?.let { pendingCommands[it] } ?: return
                p.ackTimer.cancel()
                val first = !p.acked
                p.acked = true
                if (first) p.onAck?.invoke()
            }
            "cmd.result" -> {
                val result = CmdResult.from(body)
                val p = pendingCommands.remove(result.cmdId) ?: return
                p.ackTimer.cancel()
                p.confirmTimer.cancel()
                p.continuation.resume(result)
            }
            "agent.ok" -> {
                val id = env.id ?: return
                val p = pendingAsks.remove(id) ?: return
                p.timer?.cancel()
                p.continuation.resume(body)
            }
            "error" -> onError(ErrorMsg.from(body), env.id)
            "session.terminate" -> {
                state = state.copy(
                    phase = SessionPhase.TERMINATED,
                    terminated = body["reason"]?.string?.let { TerminateReason.of(it) } ?: TerminateReason.SUPERSEDED,
                    carrier = CarrierKind.NONE,
                )
                detach()
            }
            // Unknown types are ignored: a newer box talking to this app.
            else -> Unit
        }
    }

    private fun onHelloOk(b: HelloOk) {
        val role = b.role ?: Contract.ROLE_OWNER
        // The box's own expansion, never this app's, except for a box from
        // before roles that sends no list at all.
        val scopes = (b.scopes ?: Contract.ROLE_SCOPES[role].orEmpty()).toSet()
        if (refreshingHello && state.phase == SessionPhase.STREAMING && b.mode != BoxMode.BOOTING) {
            // The answer to refreshHello: what the box says about this
            // session, and nothing about the stream, which runs on.
            refreshingHello = false
            state = state.copy(caps = b.caps.toSet(), role = role, scopes = scopes, modes = b.modes, box = b.box, cloud = b.cloud)
            return
        }
        refreshingHello = false
        var s = state.copy(
            proto = b.proto,
            mode = b.mode,
            caps = b.caps.toSet(),
            role = role,
            scopes = scopes,
            heardFromBox = true,
            // The box answered, so this phone got in.
            busy = false,
            modes = b.modes,
            box = b.box,
            cloud = b.cloud,
            uptimeMs = b.uptimeMs,
            boot = b.boot,
            needsUpdate = b.hint == "app_update" || b.proto == Proto.FLOOR,
        )
        if (b.mode == BoxMode.BOOTING) {
            state = s.copy(phase = SessionPhase.BOOTING)
            bootRetry?.cancel()
            bootRetry = scheduler.after(BOOT_RETRY_MS) { sendHello() }
            return
        }
        s = s.copy(phase = SessionPhase.SUBSCRIBING)
        state = s
        if (b.subscribed) {
            // Visibility can change while hello crosses FTW Cloud; send only
            // if the ask has moved since then.
            if (helloSub != subscription) sendSub()
            return
        }
        // An older box ignored hello.sub and needs the separate exchange.
        sendSub()
    }

    private fun onSnap(b: Snap) {
        state = state.copy(
            phase = SessionPhase.STREAMING,
            carrier = carrier?.kind ?: state.carrier,
            uptimeMs = b.uptimeMs,
            controlRev = b.controlRev,
            dict = b.dict,
            fields = b.fields,
            sources = b.sources,
            dispatchBlockedBy = b.dispatchBlockedBy,
        )
    }

    private fun onDelta(b: Delta, truncated: Boolean) {
        // A gap means frames were lost. The values held are still true, so
        // what arrived is applied rather than blanking the screen.
        state = state.copy(
            phase = SessionPhase.STREAMING,
            uptimeMs = b.uptimeMs,
            fields = state.fields + b.fields,
            truncated = truncated,
            sources = b.sources ?: state.sources,
            dispatchBlockedBy = b.dispatchBlockedBy ?: state.dispatchBlockedBy,
        )
    }

    private fun onApiHead(id: UInt?, body: Cbor) {
        val p = id?.let { pendingApi[it] } ?: return
        // A second status for one request: the first is the one committed to.
        if (p.status != null) return
        val headers = LinkedHashMap<String, String>()
        for (e in body["headers"]?.entries ?: emptyList()) {
            val k = e.key.string ?: continue
            val v = e.value.string ?: continue
            headers[k.lowercase()] = v
        }
        p.status = body["status"]?.int32 ?: 0
        p.headers = headers
        armApi(id)
    }

    private fun onApiChunk(id: UInt?, body: Cbor) {
        val p = id?.let { pendingApi[it] } ?: return
        // A body assembled out of order is bytes that were never sent,
        // presented as the box's. Fail the request instead.
        if (body["seq"]?.int32 != p.nextSeq) {
            pendingApi.remove(id)
            p.timer?.cancel()
            p.continuation.resumeWithException(SessionError.OutOfOrder())
            return
        }
        p.nextSeq += 1
        body["data"]?.byteString?.let { p.chunks.write(it) }
        armApi(id)
    }

    private fun onApiEnd(id: UInt?, body: Cbor) {
        val p = id?.let { pendingApi.remove(it) } ?: return
        p.timer?.cancel()
        // Half a document is wrong in a way no caller above can see.
        if (body["truncated"]?.bool == true) {
            val tooLarge = ErrorMsg("E_RESPONSE_TOO_LARGE", retryable = false, args = mapOf("bytes" to (body["bytes"] ?: Cbor.Null)))
            p.continuation.resumeWithException(BoxRefusal(tooLarge))
            return
        }
        val status = p.status
        if (status == null) {
            p.continuation.resumeWithException(SessionError.NoStatus())
            return
        }
        p.continuation.resume(ApiResponse(status, p.headers, p.chunks.toByteArray()))
    }

    /**
     * An error carrying a request id belongs to that request alone, so one
     * window the box could not serve never makes the whole app look broken.
     */
    private fun onError(b: ErrorMsg, id: UInt?) {
        if (id != null) {
            // Request ids are unique across the tables, so at most one holds it.
            val waiting: Waiting? = pendingPrices.remove(id) ?: pendingApi.remove(id) ?: pendingHistory.remove(id)
                ?: pendingPlan.remove(id) ?: pendingAsks.remove(id)
            if (waiting != null) {
                waiting.timer?.cancel()
                waiting.continuation.resumeWithException(BoxRefusal(b))
                return
            }
        }
        state = state.copy(lastError = b)
    }

    // Frames out

    /**
     * Ask the box again for what hello says about this session, such as
     * FTW Cloud's table of opaque ids, while the stream runs. A hello with
     * no `sub` is answered with `hello_ok` alone, so the subscription and
     * its frames go on as they were.
     */
    public fun refreshHello() {
        if (state.phase != SessionPhase.STREAMING || refreshingHello) return
        refreshingHello = true
        send(Envelope("hello", b = Cbor.map(helloPairs())))
    }

    private fun helloPairs(): List<Pair<String, Cbor>> = listOf(
        "proto" to Cbor.map("min" to Cbor.int(Proto.MIN), "max" to Cbor.int(Proto.MAX)),
        "app" to Cbor.map("build" to Cbor.Text(build), "ua" to Cbor.Text(ua)),
        "locales" to Cbor.Array(locales.map { Cbor.Text(it) }),
    )

    private fun sendHello() {
        // Any hello supersedes a retry waiting to send one.
        bootRetry?.cancel()
        refreshingHello = false
        helloSub = subscription
        send(Envelope("hello", b = Cbor.map(helloPairs() + ("sub" to subscription.cbor))))
    }

    private fun sendSub() {
        send(Envelope("sub", b = subscription.cbor))
    }

    private fun send(envelope: Envelope) {
        val carrier = carrier ?: return
        val frame = runCatching { Frame.encode(lane = Frame.LANE_CONTROL, envelope = envelope, bucket = subscription.bucket) }.getOrNull() ?: return
        carrier.send(frame)
    }

    // Deadlines

    private fun armApi(id: UInt) {
        val p = pendingApi[id] ?: return
        p.timer?.cancel()
        p.timer = scheduler.after(API_TIMEOUT_MS) {
            pendingApi.remove(id)?.continuation?.resumeWithException(SessionError.TimedOut("api"))
        }
    }

    private fun armHistory(id: UInt) {
        val p = pendingHistory[id] ?: return
        p.timer?.cancel()
        p.timer = scheduler.after(HISTORY_TIMEOUT_MS) {
            pendingHistory.remove(id)?.continuation?.resumeWithException(SessionError.TimedOut("history"))
        }
    }

    private fun detach() {
        bootRetry?.cancel()
        carrier?.let {
            it.setHandlers(onFrame = {}, onStatus = {})
            it.close("closed by client")
        }
        carrier = null
        settlePending()
    }

    /**
     * End everything waiting on a carrier that will not answer. A command
     * is settled the way its own deadlines would settle it: never acked
     * means it did not reach the box; acked means it may well have run.
     */
    private fun settlePending() {
        apiGeneration += 1
        for (table in listOf(pendingPrices, pendingApi, pendingHistory, pendingPlan, pendingAsks)) table.endAll()
        val commands = pendingCommands.toMap()
        pendingCommands.clear()
        for ((cmdId, p) in commands) {
            p.ackTimer.cancel()
            p.confirmTimer.cancel()
            if (p.acked) {
                p.continuation.resume(CmdResult(cmdId, CmdResult.State.UNCONFIRMED))
            } else {
                p.continuation.resumeWithException(notSent())
            }
        }
    }

    /** Ends each waiting request with [SessionError.CarrierClosed], and empties the table. */
    private fun MutableMap<UInt, out Waiting>.endAll() {
        val waiting = values.toList()
        clear()
        for (w in waiting) {
            w.timer?.cancel()
            w.continuation.resumeWithException(SessionError.CarrierClosed())
        }
    }

    public companion object {
        public const val API_TIMEOUT_MS: Double = 20_000.0
        public const val PRICE_TIMEOUT_MS: Double = 8_000.0

        /**
         * History through FTW Cloud can be dozens of bulk frames; this is the
         * wait between two of them, not for the whole answer.
         */
        public const val HISTORY_TIMEOUT_MS: Double = 20_000.0

        /** A plan is one bulk message. */
        public const val PLAN_TIMEOUT_MS: Double = 8_000.0

        /**
         * A box that is starting refuses a subscription and does not announce
         * when it is ready, so the session asks again on its own.
         */
        public const val BOOT_RETRY_MS: Double = 5_000.0

        /**
         * Two minutes of box uptime: survives a slow path, and a command queued
         * in a tunnel is refused rather than acted on as though new.
         */
        public const val CMD_VALID_FOR_MS: Double = 120_000.0
        public const val CMD_ACK_TIMEOUT_MS: Double = 5_000.0
        public const val CMD_CONFIRM_TIMEOUT_MS: Double = 15_000.0
        public const val API_MAX_BYTES: Int = ApiRequest.MAX_BYTES

        /**
         * An idle slot waits one display frame before a read gets it, so reads
         * asked for in the same moment go in their order, not in the order
         * their coroutines happened to start. What a person asked for never
         * waits.
         */
        internal const val API_GATHER_MS: Double = 16.0

        /**
         * A command that never left this phone. The registry's no-ack code,
         * because that is what it is: the box never had it.
         */
        internal fun notSent(): CommandError = CommandError("E_NO_ACK", "That didn't reach your box. Try again.")

        /** UUIDv7: time-ordered, so the box can expire idempotency keys by prefix. */
        internal fun uuidv7(nowMs: Double): String {
            val bytes = randomBytes(16)
            val ms = maxOf(0.0, nowMs).toLong()
            for (i in 0 until 6) bytes[i] = (ms ushr (8 * (5 - i))).toByte()
            bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x70).toByte()
            bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
            val h = bytes.hex
            return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}"
        }
    }
}

/**
 * What the app keeps of a house between launches: enough to paint the
 * first frame honestly, with its age.
 */
public data class CachedSnapshot(
    val siteId: String,
    /** Wall clock when it was written. */
    val savedAtMs: Double,
    val uptimeMs: Double,
    val controlRev: ULong,
    val fields: Map<Int, Double>,
    val sources: Map<String, Source>,
    val dispatchBlockedBy: List<String>,
    val dict: Map<Int, FieldDef>,
) {
    public constructor(siteId: String, savedAtMs: Double, state: SessionState) : this(
        siteId,
        savedAtMs,
        state.uptimeMs,
        state.controlRev,
        state.fields,
        state.sources,
        state.dispatchBlockedBy,
        state.dict,
    )

    internal fun apply(s: SessionState, includeClock: Boolean): SessionState = s.copy(
        uptimeMs = if (includeClock) uptimeMs else s.uptimeMs,
        controlRev = controlRev,
        fields = fields,
        sources = sources,
        dispatchBlockedBy = dispatchBlockedBy,
        dict = dict,
    )

    /** As JSONEncoder writes the Swift value: integer keys as text, a nil optional left out. */
    internal val json: JsonElement
        get() = buildJsonObject {
            put("siteId", siteId)
            put("savedAtMs", savedAtMs)
            put("uptimeMs", uptimeMs)
            put("controlRev", JsonPrimitive(controlRev.toString().toBigInteger()))
            put("fields", JsonObject(fields.entries.associate { (k, v) -> k.toString() to JsonPrimitive(v) }))
            put(
                "sources",
                JsonObject(
                    sources.mapValues { (_, src) ->
                        buildJsonObject {
                            put("kind", src.kind)
                            put("name", src.name)
                            put("lastOkMs", src.lastOkMs)
                            put("staleAfterMs", src.staleAfterMs)
                            put("state", src.state.raw)
                        }
                    },
                ),
            )
            put("dispatchBlockedBy", JsonArray(dispatchBlockedBy.map { JsonPrimitive(it) }))
            put(
                "dict",
                JsonObject(
                    dict.entries.associate { (k, d) ->
                        k.toString() to buildJsonObject {
                            put("name", d.name)
                            d.unit?.let { put("unit", it) }
                            d.srcId?.let { put("srcId", it) }
                        }
                    },
                ),
            )
        }

    internal companion object {
        /** The snapshot, or null for anything JSONDecoder would refuse. */
        fun decode(e: JsonElement): CachedSnapshot? = try {
            val m = e as? JsonObject ?: throw JsonShape("a snapshot is not an object")
            fun <T> intKeyed(key: String, value: (JsonElement) -> T): Map<Int, T> =
                (m.optObject(key) ?: throw JsonShape("$key is missing")).entries.associate { (k, v) ->
                    (swiftInt(k) ?: throw JsonShape("$key has a key that is not a number")) to value(v)
                }
            CachedSnapshot(
                siteId = m.string("siteId"),
                savedAtMs = m.double("savedAtMs"),
                uptimeMs = m.double("uptimeMs"),
                controlRev = m.uLong("controlRev"),
                fields = intKeyed("fields") { v ->
                    (v as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull() ?: throw JsonShape("a field is not a number")
                },
                sources = (m.optObject("sources") ?: throw JsonShape("sources is missing")).mapValues { (_, v) ->
                    val o = v as? JsonObject ?: throw JsonShape("a source is not an object")
                    Source(
                        kind = o.string("kind"),
                        name = o.string("name"),
                        lastOkMs = o.double("lastOkMs"),
                        staleAfterMs = o.double("staleAfterMs"),
                        state = SourceState.of(o.string("state")) ?: throw JsonShape("a source state is not known"),
                    )
                },
                dispatchBlockedBy = (m.optArray("dispatchBlockedBy") ?: throw JsonShape("dispatchBlockedBy is missing")).texts("dispatchBlockedBy"),
                dict = intKeyed("dict") { v ->
                    val o = v as? JsonObject ?: throw JsonShape("a field's definition is not an object")
                    FieldDef(o.string("name"), o.optString("unit"), o.optString("srcId"))
                },
            )
        } catch (_: JsonShape) {
            null
        }
    }
}
