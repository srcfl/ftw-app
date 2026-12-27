package energy.ftw.demo

import energy.ftw.kit.access.AccessWire
import energy.ftw.kit.access.InvitationWire
import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.carrier.CarrierStatus
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.PlanCharger
import energy.ftw.kit.protocol.Subscription
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.HistEnd
import energy.ftw.wire.protocol.HistQuery
import energy.ftw.wire.protocol.ModeInfo
import energy.ftw.wire.protocol.Proto
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.lang.ref.WeakReference
import java.net.URLDecoder
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A box that lives in this process: the other end of the protocol, for the
 * demo and for the tests. It speaks frames exactly as a box does, holds a
 * [SimulatedHouse], and answers the same routes and commands the app uses.
 *
 * It is not the box and says so: the demo runs behind its own band and
 * writes nothing to disk.
 *
 * Lives on the models' thread, as `@MainActor` has it on iPhone: every
 * call, and every timer of its [Scheduler], runs there.
 */
public class SimulatedBox(
    internal val scheduler: Scheduler,
    public val house: SimulatedHouse = SimulatedHouse(),
    private val requireStepUp: Boolean = false,
    uptimeAtStartMs: Double = 3_600_000.0,
) {
    // Uptime counts on the monotonic clock, as a box's does: a phone that
    // sets its wall clock does not move the box's uptime.
    private var bootedAtMono: Double = scheduler.monoMs - uptimeAtStartMs

    /** Its updater, and how it is installed. */
    public val update: SimulatedUpdate = SimulatedUpdate()

    /** Set by the carrier: the box goes away for a restart and comes back. */
    internal var onRestart: ((Double, () -> Unit) -> Unit)? = null

    /** Away for a restart: it hears nothing and sends nothing. */
    public var down: Boolean = false
        private set

    /** Frames to the app. */
    public var send: ((ByteArray) -> Unit)? = null

    private var subscription: Subscription? = null
    private var telemetry: Cancellable? = null
    private var seq: ULong = 0uL
    private var controlRev: ULong = 1uL
    private var lastSent: Map<Int, Double> = emptyMap()
    public var booting: Boolean = false

    /** Silence instead of answers, to test the app's deadlines. */
    public var mute: Boolean = false

    /** Ack commands but never report a result. */
    public var neverConfirm: Boolean = false

    /**
     * How long the box takes from ack to result: the demo waits as a
     * charger write does, so the receipt has a moment to show.
     */
    public var resultDelayMs: Double = 0.0

    /**
     * Holds one closed tile of the first history answer back this long,
     * then sends it, as a slow box would: the app bridges the gap with an
     * estimate meanwhile and the data grows into it. 0 sends all at once.
     */
    public var holdTileMs: Double = 0.0

    /** History-only failures for native UI checks. Live keeps running. */
    public var historyOnlyMissing: Boolean = false
    public var historyUnavailable: Boolean = false
    private var heldTile = false

    /** The plan as last made, with the quarter and revision it was made for. A tuple on iPhone. */
    internal data class MadePlan(val quarter: Double, val rev: ULong, val plan: Plan)

    /**
     * The plan as last made, with the quarter and revision it was made
     * for. Core plans each quarter and sends the same plan until the next.
     */
    internal var madePlan: MadePlan? = null

    /**
     * The share of today the box has prices for, as
     * `priced_coverage_pct`. Below 0.95 the grid widget marks its cost
     * partial.
     */
    public var pricedShare: Double = 1.0

    /**
     * The share of each day the box knew the home's use, as
     * `history_coverage_pct`. Core compares only that time
     * (srcfl/ftw#2144), so the priced share never passes it.
     */
    public var homeKnownShare: Double = 1.0

    /**
     * The hour tomorrow's prices publish, local. 24 holds them back all
     * day, as on a day the market is late.
     */
    public var publishHour: Double = 13.0

    /**
     * A Core with srcfl/ftw#1586 reads and sends the ready time as
     * `time_of_day_min` on the household clock. Off, it is a Core that
     * knows only `time_of_day_min_utc`.
     */
    public var readsHouseholdClock: Boolean = true

    /**
     * Whether the box says when Charge now ends and how long it takes, as a
     * Core from December 2026 does.
     */
    public var saysHoldEnd: Boolean = true

    /** Core's `MaxManualHold`, in seconds. */
    internal val maxManualHoldS: Int = 14_400

    /**
     * A Core with srcfl/ftw#1643 puts each charger's share on the plan and
     * pushes the plan when it replans. Off, it is a Core that does neither.
     */
    public var pushesPlan: Boolean = true

    /**
     * How long the box takes to replan after a cable, a goal, a level or
     * solar-only charging: its checks, the solve and the push's settle. The
     * plan is pending meanwhile. A hold replans nothing, as in Core.
     */
    public var replanMs: Double = 300.0
    private var replanning: Cancellable? = null

    /**
     * How long an API answer waits to leave after the box made it: a slow
     * box, whose answer can land after a newer push.
     */
    public var answerDelayMs: Double = 0.0

    /** The last schedule body the app sent, as sent. */
    public var lastScheduleBody: JsonElement? = null
        private set
    private val commandList = mutableListOf<String>()
    private val requestList = mutableListOf<String>()
    private val askList = mutableListOf<String>()
    private val priceWindowList = mutableListOf<ClosedFloatingPointRange<Double>>()

    public val receivedCommands: List<String> get() = commandList.toList()

    /** The arguments of the last command, as sent. */
    public var lastCommandArgs: Cbor? = null
        private set

    /** Every API request, as "METHOD /path", so a test can count reads. */
    public val receivedRequests: List<String> get() = requestList.toList()

    /** The same with its query, sorted: "GET /api/energy/daily days=7". */
    public val receivedQueries: List<String> get() = queryList.toList()
    private val queryList = mutableListOf<String>()

    /**
     * A box from before Core 0.164, which reads no `?month=` and answers
     * its last seven days.
     */
    public var readsMonths: Boolean = true

    /**
     * Every request frame in the order it came: `hist.query`, `plan.get`,
     * `price.get`, and each API request as "METHOD /path".
     */
    public val asks: List<String> get() = askList.toList()

    /**
     * Every price window asked for, so a test can tell the days ahead
     * from the days behind.
     */
    public val priceWindows: List<ClosedFloatingPointRange<Double>> get() = priceWindowList.toList()

    /**
     * A box that hears a price window and never answers it, for the wait
     * a phone out of reach sees.
     */
    public var answersPrices: Boolean = true
    public var stepUpsSeen: Int = 0
        private set

    /** Its assistants, support grants, requests and audit log. */
    public val access: SimulatedAccess by lazy { SimulatedAccess { scheduler.nowMs } }

    /**
     * How long an answer about agents waits to leave: a box behind FTW
     * Cloud, far from the phone.
     */
    public var accessDelayMs: Double = 0.0

    /**
     * A battery that does the opposite of what FTW asked, as Core then
     * reports it: asked for 812 W one way while it runs the other.
     */
    public var batteryNotFollowing: Boolean = false

    /**
     * A battery held by a limit or on standby, as Core reports it since
     * srcfl/ftw#2068.
     */
    public var batteryLimit: DemoBatteryLimit? = null

    /** The battery covers the home while the plan means to charge it. */
    public var offPlan: Boolean = false

    /**
     * A Core with the control journal (GET /api/control/journal). Off, it
     * is a box from before it, which answers 404.
     */
    public var keepsJournal: Boolean = true

    /**
     * Capabilities this box offers beyond [CAPS], for a test that needs a
     * box of another build.
     */
    public var moreCaps: List<String> = emptyList()

    /**
     * A Core that keeps cars apart from chargers (`der.car`,
     * srcfl/ftw#1650): the cars it keeps. Null is a box from before cars,
     * whose charger is the car.
     */
    public var cars: List<SimulatedCar>? = null

    /** The garage charger's plug-in on a box that keeps cars. */
    public var garage: SimulatedSession? = null

    /**
     * A box linked to FTW Cloud: hello carries its session information,
     * with the table of opaque car ids for the cars it keeps then.
     */
    public var linkedToCloud: Boolean = false

    /**
     * The key the box names as its own for FTW Cloud, when a demo FTW
     * Cloud holds its signed copy; a placeholder otherwise.
     */
    internal var cloudKey: ByteArray? = null

    /** False for a box that never answers `hist.query`, as one going away. */
    internal var answersHistory: Boolean = true
    public var statisticsAvailable: Boolean = true

    /**
     * A Core with research sharing (GET and POST /api/research/share,
     * srcfl/ftw#2147). Off, it is a box from before it, which answers 404.
     */
    public var keepsResearch: Boolean = true

    /** False while a partner controls the site. */
    public var researchAllowed: Boolean = true

    /**
     * A Core that keeps whether the owner answered. Off, it sends no
     * `asked`, as srcfl/ftw#2147 first shipped.
     */
    public var keepsResearchAsked: Boolean = true
    public var researchSharing: Boolean = false
        internal set
    public var researchAsked: Boolean = false
        internal set

    /** A key from before off kept the days: off then deletes them. */
    public var researchStopDeletes: Boolean = false

    /** The next write fails with this, as Core's 500 carries its error. */
    public var researchFails: String? = null

    /** When sharing began: the box sends a day a second, as far back as its record goes. */
    private var researchSince: Double? = null

    /**
     * A Core whose plan follows Home and Away (srcfl/ftw#2552):
     * `GET /api/loadmodel` says `away_until_ms`, and the profile route
     * takes `until_ms` with no step-up. Off, it is a box from before it,
     * which says the profile alone.
     */
    public var plansAway: Boolean = true

    /** A Core with a consumption forecast. Off, it says `enabled: false`. */
    public var forecastsLoad: Boolean = true

    /** The house stands empty, until [awayUntilMs] or with no end (0). */
    public var awayProfile: Boolean = false
        internal set
    public var awayUntilMs: Double = 0.0
        internal set

    /** The next profile write fails with this, as Core's 500 carries its error. */
    public var awayFails: String? = null
    private var statisticsOn = false
    private var cloudCopyOn = true
    private var cloudTermsAccepted = false

    /** Every hello, and every sub, as they came. */
    public var hellos: Int = 0
        private set
    public var subs: Int = 0
        private set

    /** The ids an owner removed, as `GET /api/cars` lists them. */
    public var removed: List<String> = emptyList()
        internal set
    internal var sessions: Int = 0

    /**
     * The session's energy when someone last set the plugged-in car's
     * level, and when: the energy since makes it an estimate.
     */
    internal var levelMarkWh: Double = 0.0
    internal var levelSetAtMs: Double? = null

    init {
        house.step(nowMs = scheduler.nowMs, dtMs = 1_000.0)
    }

    internal val uptimeMs: Double get() = scheduler.monoMs - bootedAtMono

    /** Move the house and send what a box would send for that second. */
    public fun tick(dtMs: Double = 1_000.0) {
        house.step(nowMs = scheduler.nowMs, dtMs = dtMs)
    }

    public fun stop() {
        telemetry?.cancel()
        telemetry = null
        send = null
    }

    // Frames in

    public fun receive(bytes: ByteArray) {
        if (mute || down) return
        val frame = runCatching { Frame.decode(bytes) }.getOrNull() ?: return
        val env = frame.envelope
        val body = env.b ?: Cbor.EMPTY_MAP
        if (env.t in listOf("price.get", "hist.query", "plan.get")) askList += env.t
        when (env.t) {
            "hello" -> {
                hellos += 1
                onHello(body)
            }
            "sub" -> {
                subs += 1
                val first = subscription == null
                subscription = Subscription(body["bucket"]?.int32 ?: 512, body["hz"]?.double ?: 1.0)
                if (first) sendSnap()
                restartTelemetry()
            }
            "price.get" -> {
                // The box decodes times into int64 and drops a body with a
                // fraction in one, answering nothing. So does this.
                val from = wholeMs(body["fromMs"]) ?: return
                val to = wholeMs(body["toMs"]) ?: return
                priceWindowList += from..max(from, to)
                if (!answersPrices) return
                sendBulk(Envelope("price", env.id, pricesCBOR(from = from, to = to)))
            }
            "hist.query" -> {
                if (!answersHistory) return
                if (historyUnavailable) return refuse(env.id, "E_UNAVAILABLE", emptyList())
                // The box refuses a malformed query by name and answers the rest
                // tile by tile, then once more to say it is done.
                val q = HistQuery.from(body)
                if (q == null || q.series.isEmpty() || !(q.toMs > q.fromMs)) {
                    return refuse(env.id, "E_UNKNOWN_OP", listOf("t" to Cbor.Text("hist.query")))
                }
                val chunks = historyTiles(q).toMutableList()
                var held: HistChunk? = null
                if (holdTileMs > 0 && !heldTile && chunks.size >= 3) {
                    // A closed tile in the middle, so measured data sits on
                    // both sides of it.
                    heldTile = true
                    held = chunks.removeAt(chunks.size - 2)
                }
                for (chunk in chunks) sendBulk(Envelope("hist.chunk", env.id, chunk.wire))
                val end = Envelope("hist.end", env.id, HistEnd(resActual = q.res, gaps = emptyList()).wire)
                val late = held
                if (late != null) {
                    scheduler.after(holdTileMs) {
                        sendBulk(Envelope("hist.chunk", env.id, late.wire))
                        sendBulk(end)
                    }
                } else {
                    sendBulk(end)
                }
            }
            "plan.get" -> sendBulk(Envelope("plan", env.id, sessionPlan().wire))
            "api.req" -> onAPI(env.id, body)
            "cmd" -> onCommand(body)
            InvitationWire.CREATE, InvitationWire.LIST, InvitationWire.CANCEL, AccessWire.MSG_LIST, AccessWire.MSG_AUDIT, AccessWire.MSG_KEY_SET,
            AccessWire.MSG_ADD, AccessWire.MSG_WIDEN, AccessWire.MSG_REVOKE, AccessWire.MSG_CONFIRM,
            -> access.receive(env) { reply ->
                if (accessDelayMs > 0) {
                    scheduler.after(accessDelayMs) { sendBulk(reply) }
                } else {
                    sendBulk(reply)
                }
            }
            else -> Unit
        }
    }

    private fun onHello(body: Cbor) {
        val wantsSub = body["sub"]
        val pairs = mutableListOf(
            "proto" to Cbor.int(Proto.MAX),
            "mode" to Cbor.Text(if (booting) "booting" else "full"),
            "box" to Cbor.map("id" to Cbor.Text("demo-box"), "build" to Cbor.Text(update.current), "tz" to Cbor.Text(house.timeZone.identifier)),
            "clock" to Cbor.map("source" to Cbor.Text("ntp"), "syncedAtMs" to Cbor.number(scheduler.nowMs - 60_000), "uptimeMs" to Cbor.number(uptimeMs)),
            "caps" to Cbor.Array((CAPS + Contract.CAP_CLOUD_LINK + moreCaps + (if (cars == null) emptyList() else listOf(Contract.CAP_DER_CAR))).map { Cbor.Text(it) }),
            "capsHash" to Cbor.Text("demo"),
            "modes" to Cbor.Array(
                MODES.map { Cbor.map("key" to Cbor.Text(it.key), "label" to Cbor.Text(it.label), "tooltip" to Cbor.Text(it.tooltip), "tier" to Cbor.Text(it.tier)) },
            ),
            "role" to Cbor.Text(Contract.ROLE_OWNER),
            "scopes" to Cbor.Array(Contract.SCOPES.map { Cbor.Text(it) }),
        )
        if (linkedToCloud && cars != null) pairs += "cloud" to cloudSession()
        if (booting) {
            pairs += "boot" to Cbor.map("phase" to Cbor.Text("vacuum"), "pct" to Cbor.int(40), "etaMs" to Cbor.Null)
        } else if (wantsSub?.entries != null) {
            pairs += "subscribed" to Cbor.Bool(true)
        }
        sendBulk(Envelope("hello_ok", b = Cbor.map(pairs)))
        if (!booting && wantsSub?.entries != null) {
            subscription = Subscription(wantsSub["bucket"]?.int32 ?: 512, wantsSub["hz"]?.double ?: 1.0)
            sendSnap()
            restartTelemetry()
        }
    }

    // Telemetry

    internal val fields: Map<Int, Double>
        get() {
            val f = LinkedHashMap<Int, Double>()
            f[Contract.FID.MODE] = max(0, MODES.indexOfFirst { it.key == house.modeKey }).toDouble()
            f[Contract.FID.GRID_W] = house.gridW
            f[Contract.FID.PV_W] = house.pvW
            f[Contract.FID.BATTERY_W] = house.batteryW
            f[Contract.FID.BATTERY_SOC] = (house.socFraction * 1000).rounded()
            // The house alone, as Core sends it: grid − battery − solar −
            // car. The car is its own field.
            f[Contract.FID.LOAD_W] = house.baseLoadW
            f[Contract.FID.EV_W] = house.evWatts
            f.putAll(phases)
            // Both inverters report their rated AC power, so the box sends the
            // sum as the sun's scale.
            f[Contract.FID.PV_RATED_W] = 8_000.0
            return f
        }

    /**
     * The grid's phases as Core sends them, in tenths of an ampere and
     * signed by the site convention, under a 20 A fuse. The inverter and
     * the car spread over all three; the house leans on L1.
     */
    internal val phases: Map<Int, Double>
        get() {
            val even = (house.batteryW + house.pvW + house.evWatts) / 3
            val shares = listOf(0.45, 0.33, 0.22).map { it * house.baseLoadW }
            val f = LinkedHashMap<Int, Double>()
            f[Contract.FID.GRID_FUSE_DA] = 200.0
            for ((fid, load) in Contract.FID.GRID_PHASES.zip(shares)) {
                f[fid] = ((load + even) / 230 * 10).rounded()
            }
            return f
        }

    private fun sourcesCBOR(): Cbor {
        val now = uptimeMs
        fun src(kind: String, name: String): Cbor = Cbor.map(
            "kind" to Cbor.Text(kind), "name" to Cbor.Text(name), "lastOkMs" to Cbor.number(now - 400),
            "staleAfterMs" to Cbor.int(10_000), "state" to Cbor.Text("live"),
        )
        // Keyed by driver, as Core keys them: a meter, a hybrid inverter with
        // the battery, a second inverter on the garage roof, and the charger.
        val all = mutableListOf(
            "sdm630" to src("meter", "sdm630"), "sungrow" to src("inverter", "sungrow"),
            "fronius" to src("inverter", "fronius"), "easee" to src("charger", "easee"),
        )
        // A box that keeps cars reads the Tesla's level through Home
        // Assistant, as Fredrik's does.
        if (cars != null) all += "tesla-ha" to src("vehicle", "tesla-ha")
        return Cbor.map(all)
    }

    private fun sendSnap() {
        val f = fields
        lastSent = f
        fun def(name: String, unit: String?, src: String?): Cbor = Cbor.map(
            "name" to Cbor.Text(name), "unit" to (unit?.let { Cbor.Text(it) } ?: Cbor.Null), "srcId" to (src?.let { Cbor.Text(it) } ?: Cbor.Null),
        )
        val dict = listOf(
            "1" to def("mode", null, null),
            "2" to def("grid_w", "W", "sdm630"),
            "3" to def("pv_w", "W", "sungrow"),
            "4" to def("battery_w", "W", "sungrow"),
            "5" to def("battery_soc", "permille", "sungrow"),
            "6" to def("load_w", "W", "sdm630"),
            "10" to def("ev_w", "W", "easee"),
            "11" to def("grid_l1_da", "dA", "sdm630"),
            "12" to def("grid_l2_da", "dA", "sdm630"),
            "13" to def("grid_l3_da", "dA", "sdm630"),
            "14" to def("grid_fuse_da", "dA", null),
            "15" to def("pv_rated_w", "W", null),
        )
        sendBulk(
            Envelope(
                "snap",
                b = Cbor.map(
                    "uptimeMs" to Cbor.number(uptimeMs),
                    "controlRev" to Cbor.Unsigned(controlRev),
                    "dict" to Cbor.map(dict),
                    "fields" to Cbor.map(f.entries.sortedBy { it.key }.map { it.key.toString() to Cbor.number(it.value) }),
                    "sources" to sourcesCBOR(),
                    "dispatchBlockedBy" to Cbor.Array(emptyList()),
                ),
            ),
        )
    }

    private fun restartTelemetry() {
        telemetry?.cancel()
        val sub = subscription ?: return
        val period = 1_000 / max(0.01, sub.hz)
        fun loop() {
            telemetry = scheduler.after(period) {
                if (send == null) return@after
                tick(period)
                sendTelemetry()
                loop()
            }
        }
        loop()
    }

    /**
     * A delta when something moved, a tick when nothing did: the same size
     * and cadence either way.
     */
    internal fun sendTelemetry() {
        val sub = subscription ?: return
        if (mute) return
        seq += 1uL
        val f = fields
        val changed = f.entries.filter { (k, v) -> lastSent[k] != v }.sortedBy { it.key }
        lastSent = f
        val env = if (changed.isEmpty()) {
            Envelope("tick", b = Cbor.map("seq" to Cbor.Unsigned(seq), "uptimeMs" to Cbor.number(uptimeMs)))
        } else {
            Envelope(
                "delta",
                b = Cbor.map(
                    "seq" to Cbor.Unsigned(seq),
                    "uptimeMs" to Cbor.number(uptimeMs),
                    "fields" to Cbor.map(changed.map { it.key.toString() to Cbor.number(it.value) }),
                ),
            )
        }
        val frame = runCatching { Frame.encode(lane = Frame.LANE_CONTROL, envelope = env, bucket = sub.bucket) }.getOrNull() ?: return
        send?.invoke(frame)
    }

    // Prices

    internal fun pricesCBOR(from: Double, to: Double): Cbor {
        // Quarter hours, as the Nordic day-ahead market has priced since
        // October 2025.
        val slotMs = 900_000.0
        // Tomorrow's rates publish at 13:00 local.
        val midnight = scheduler.nowMs - house.hourOfDay(scheduler.nowMs) * 3_600_000
        val published = midnight + (if (house.hourOfDay(scheduler.nowMs) >= publishHour) 48 else 24) * 3_600_000.0
        val end = min(to, published)
        val slots = mutableListOf<Cbor>()
        var t = floor(from / slotMs) * slotMs
        while (t < end) {
            val total = house.priceAt(t)
            slots += Cbor.map(
                "startMs" to Cbor.number(t), "durationMs" to Cbor.number(slotMs),
                "spotMinor" to Cbor.number((total * 0.6).rounded()), "totalMinor" to Cbor.number(total),
            )
            t += slotMs
        }
        // The VAT rate the totals carry, as a box from srcfl/ftw#1949 says it.
        return Cbor.map(
            "zone" to Cbor.Text("SE3"), "currency" to Cbor.Text("SEK"), "slots" to Cbor.Array(slots),
            "stale" to Cbor.Bool(end < to), "vatPermille" to Cbor.number(250.0),
        )
    }

    // Commands

    private fun onCommand(body: Cbor) {
        val cmdId = body["cmdId"]?.string ?: ""
        val op = body["op"]?.string ?: ""
        val args = body["args"] ?: Cbor.EMPTY_MAP
        commandList += op
        lastCommandArgs = args
        val notAfter = body["notValidAfterMs"]?.double
        if (notAfter != null && notAfter < uptimeMs) {
            result(cmdId, "expired", error = "E_CMD_EXPIRED" to emptyList())
            return
        }
        sendControl(
            Envelope(
                "cmd.ack",
                b = Cbor.map("cmdId" to Cbor.Text(cmdId), "leaseId" to Cbor.Text("lease-${cmdId.take(8)}"), "expiresAtMs" to Cbor.number(uptimeMs + 60_000)),
            ),
        )
        if (neverConfirm) return
        if (resultDelayMs > 0) {
            scheduler.after(resultDelayMs) { act(cmdId, op, args) }
        } else {
            act(cmdId, op, args)
        }
    }

    private fun act(cmdId: String, op: String, args: Cbor) {
        when (op) {
            Contract.OP_SET_MODE -> {
                val mode = args["mode"]?.string
                if (mode == null || MODES.none { it.key == mode }) {
                    result(cmdId, "rejected", error = "E_PRECONDITION" to emptyList())
                    return
                }
                house.modeKey = mode
                // Choosing one of the two plans says whether the battery sells.
                if (mode == "planner_arbitrage") house.batteryExport = "allowed"
                if (mode == "planner_passive_arbitrage") house.batteryExport = "not_allowed"
                controlRev += 1uL
                result(cmdId, "applied", observed = max(0, MODES.indexOfFirst { it.key == mode }).toDouble())
                // Core sends the plan after an applied command on the session.
                sendBulk(Envelope("plan", b = sessionPlan().wire))
            }
            Contract.OP_SITE_TIME_ZONE_PROPOSE -> {
                val tz = args["tz"]?.string
                // Read as Foundation's TimeZone(identifier:) reads it.
                val zone = tz?.let { EVText.zone(it) }
                if (zone == null) {
                    result(cmdId, "rejected", error = "E_UNKNOWN_OP" to listOf("op" to Cbor.Text(op), "arg" to Cbor.Text("tz")))
                    return
                }
                if (!(house.timeZone.identifier == "UTC" || house.timeZone.identifier == "GMT")) {
                    result(cmdId, "rejected", error = "E_PRECONDITION" to listOf("op" to Cbor.Text(op), "tz" to Cbor.Text(house.timeZone.identifier)))
                    return
                }
                // Core stores it and restarts; the next hello names it.
                house.timeZone = zone
                result(cmdId, "applied")
            }
            Contract.OP_PLANNER_PREFS_SET -> {
                val k = args["safety_k"]?.double
                val export = args["battery_export"]?.string
                if (!((k != null || export != null) && (export?.let { it in listOf("unknown", "not_allowed", "allowed") } ?: true))) {
                    result(cmdId, "rejected", error = "E_UNKNOWN_OP" to listOf("op" to Cbor.Text(op)))
                    return
                }
                if (k != null) house.safetyK = max(0.0, min(2.0, k))
                if (export != null) house.batteryExport = export
                // A planner mode follows the prefs; a manual one is left alone.
                if (house.modeKey.startsWith("planner_")) {
                    house.modeKey = if (house.batteryExport == "allowed") "planner_arbitrage" else "planner_passive_arbitrage"
                }
                controlRev += 1uL
                // New prefs make a new plan, as Core replans on them.
                house.planRev += 1uL
                result(cmdId, "applied", observed = house.safetyK)
                sendBulk(Envelope("plan", b = sessionPlan().wire))
            }
            Contract.OP_LOADPOINT_HOLD -> {
                house.manualRestoreUnconfirmed = false
                if (args["clear"]?.bool == true) {
                    house.manualHoldW = null
                } else {
                    val holdS = args["hold_s"]?.int64 ?: 0L
                    if (holdS !in 0L..maxManualHoldS) {
                        result(cmdId, "rejected", error = "E_UNKNOWN_OP" to listOf("op" to Cbor.Text(op), "arg" to Cbor.Text("hold_s")))
                        return
                    }
                    house.manualHoldW = args["power_w"]?.double ?: 0.0
                    house.manualUntilMs = if (holdS > 0) scheduler.nowMs + holdS * 1000.0 else null
                }
                result(cmdId, "applied", observed = house.manualHoldW ?: 0.0)
            }
            Contract.OP_LOADPOINT_BOOST -> {
                // Core's own check, in its order, with its reasons: Charge now
                // and a boost run together.
                val reserve = (args["min_battery_soc_pct"]?.double ?: 30.0) / 100
                val refusal = when {
                    !house.carPluggedIn -> "vehicle_unplugged"
                    house.surplusOnly -> "surplus_only"
                    house.socFraction <= reserve -> "battery_reserve_reached"
                    else -> null
                }
                if (args["cancel"]?.bool == true) {
                    house.boostUntilMs = null
                    house.lastBoostStop = "cancelled"
                } else if (refusal != null) {
                    result(cmdId, "rejected", error = "E_UNAVAILABLE" to listOf("op" to Cbor.Text(op), "reason" to Cbor.Text(refusal)))
                    return
                } else {
                    house.boostReserve = reserve
                    house.boostUntilMs = scheduler.nowMs + (args["duration_s"]?.double ?: 3_600.0) * 1000
                    house.lastBoostStop = null
                }
                // Read back, as Core does: 1 while it runs, 0 once stopped.
                result(cmdId, "applied", observed = if (house.boostUntilMs == null) 0.0 else 1.0)
            }
            Contract.OP_LOADPOINT_SOC_SET -> {
                if (!house.carPluggedIn) {
                    result(cmdId, "rejected", error = "E_UNAVAILABLE" to listOf("op" to Cbor.Text(op), "reason" to Cbor.Text("unplugged")))
                    return
                }
                house.carSocFraction = max(0.0, min(1.0, args["soc"]?.double ?: house.carSocFraction))
                house.carSocSource = "inferred"
                house.carReportedAtMs = house.carReportedAtMs?.let { min(it, scheduler.nowMs - 1) }
                result(cmdId, "applied", observed = house.carSocFraction)
                replan()
            }
            Contract.OP_LOADPOINT_SURPLUS_ONLY_SET -> {
                house.surplusOnly = args["surplus_only"]?.bool ?: false
                result(cmdId, "applied", observed = if (house.surplusOnly) 1.0 else 0.0)
                replan()
            }
            Contract.OP_SESSION_CAR_SET, Contract.OP_CAR_SOC_SET, Contract.OP_CAR_GOAL_SET, Contract.OP_CAR_ADD, Contract.OP_CAR_UPDATE, Contract.OP_CAR_REMOVE ->
                actCar(cmdId, op, args)
            else -> result(cmdId, "rejected", error = "E_UNKNOWN_OP" to emptyList())
        }
    }

    internal fun result(
        cmdId: String,
        state: String,
        observed: Double? = null,
        error: Pair<String, List<Pair<String, Cbor>>>? = null,
        extra: List<Pair<String, Cbor>> = emptyList(),
    ) {
        val pairs = mutableListOf<Pair<String, Cbor>>("cmdId" to Cbor.Text(cmdId), "state" to Cbor.Text(state))
        pairs += extra
        if (observed != null) {
            pairs += "observed" to Cbor.map("value" to Cbor.number(observed), "src" to Cbor.Text("core"), "uptimeMs" to Cbor.number(uptimeMs))
        }
        if (error != null) pairs += "error" to Cbor.map("code" to Cbor.Text(error.first), "args" to Cbor.map(error.second))
        sendControl(Envelope("cmd.result", b = Cbor.map(pairs)))
    }

    // The box's own API

    internal enum class Tier { READ, CONFIGURE, ACTUATE, LOCAL }

    internal class Route(val method: String, val path: String, val tier: Tier, val op: String?)

    internal class Match(val tier: Tier, val op: String?, val pattern: String, val id: String?)

    private fun onAPI(id: UInt?, body: Cbor) {
        val method = body["method"]?.string ?: "GET"
        val path = body["path"]?.string ?: ""
        val stepUp = body["stepUp"]?.bool == true
        val query = LinkedHashMap<String, String>()
        for (e in body["query"]?.entries ?: emptyList()) {
            val k = e.key.string
            val v = e.value.string
            if (k != null && v != null) query[k] = v
        }
        val requestBody = body["body"]?.byteString?.let { parseJson(it) }
        if (update.losesNextRequest && method == "POST" && path == "/api/version/update") {
            update.losesNextRequest = false
            onRestart?.invoke(1_000.0) {}
            return
        }
        requestList += "$method $path"
        queryList += (listOf("$method $path") + query.entries.sortedBy { it.key }.map { "${it.key}=${it.value}" }).joinToString(" ")
        askList += "$method $path"

        val route = if (path.startsWith("/api/")) match(method, path) else null
        if (route == null) return refuse(id, "E_UNKNOWN_OP", emptyList())
        when (route.tier) {
            Tier.LOCAL -> return refuse(id, "E_LOCAL_ONLY", emptyList())
            Tier.ACTUATE -> return refuse(id, "E_USE_CMD", route.op?.let { listOf("op" to Cbor.Text(it)) } ?: emptyList())
            Tier.CONFIGURE -> {
                if (stepUp) stepUpsSeen += 1
                // Core reads the version check without a ceremony since
                // srcfl/ftw#2027; an older Core asks for one.
                // The profile route asks for none, like a car's ready time
                // (srcfl/ftw#2552); before that Core it was never offered.
                val needsStepUp = when {
                    route.pattern == "/api/version/check" -> update.checkNeedsStepUp
                    route.pattern == "/api/loadmodel/profile" && plansAway -> false
                    else -> requireStepUp
                }
                if (needsStepUp && !stepUp) return refuse(id, "E_NEEDS_STEP_UP", emptyList())
            }
            Tier.READ -> Unit
        }
        val (status, json) = answer(method, route.pattern, route.id, query, requestBody)
        if (!(answerDelayMs > 0)) {
            respond(id, status, json)
            return
        }
        scheduler.after(answerDelayMs) { respond(id, status, json) }
    }

    /**
     * Core's answer to "Are we in control?" for the demo's battery and
     * charger, in the shape `control_feedback` has on a real box: the
     * battery follows the plan and the meter saw it, the charger waits for
     * the plan's hours or follows them.
     */
    private fun controlFeedback(now: Double): List<JsonElement> {
        val mode = house.modeKey
        val bat = house.batteryW
        val moved = abs(bat) >= 100
        var battery: JsonElement = obj(
            "driver" to str("sungrow"), "kind" to str("battery"), "mode" to str(mode), "status" to str("following"),
            "reason" to str(if (moved) "plan" else "idle"), "severity" to str("info"), "evidence" to str(if (moved) "confirmed" else "measured"),
            "readings_fresh" to flag(true), "requested_w" to num(bat), "sent_w" to num(bat), "readback_w" to num(bat),
            "actual_w" to num((bat * 0.995).rounded()), "battery_soc" to num(house.socFraction), "tolerance_w" to num(150),
            "command_at_ms" to num(now - 4_000), "observed_at_ms" to num(now - 1_000),
            "site_confirmation" to str(if (moved) "confirmed" else "no_clear_change"),
            "on_plan" to flag(!offPlan),
        )
        val limit = batteryLimit
        if (limit != null) {
            battery = limit.row(battery, nowMs = now, sinceMs = now - 14 * 86_400_000.0)
        } else if (batteryNotFollowing) {
            val asked = if (bat >= 0) -812.0 else 812.0
            battery = battery.setting("status", str("not_following")).setting("severity", str("warning"))
                .setting("reason", str(if (moved) "power_wrong_direction" else "no_power_response")).setting("evidence", str("measured"))
                .setting("requested_w", num(asked)).setting("sent_w", num(asked)).setting("readback_w", num(asked))
                .setting("actual_w", num(bat)).setting("site_confirmation", str("no_clear_change"))
        } else if (moved) {
            battery = battery.setting("confirmed_at_ms", num(now - 2_000)).setting(
                "site_evidence",
                obj(
                    "device_change_w" to num((bat * 0.4).rounded()), "grid_change_w" to num((bat * 0.4).rounded()),
                    "grid_before_w" to num(house.gridW - (bat * 0.4).rounded()), "grid_after_w" to num(house.gridW),
                    "samples" to num(8), "window_s" to num(12), "tolerance_w" to num(120),
                ),
            )
        }
        val ev = house.evWatts
        val charging = ev >= 100
        val car = obj(
            "driver" to str("easee"), "kind" to str("ev"), "mode" to str(mode), "status" to str(if (charging) "following" else "waiting"),
            "reason" to str(if (charging) (if (house.manualHoldW != null) "manual_hold" else "plan") else (if (house.carPluggedIn) "no_plan_budget" else "not_connected")),
            "severity" to str("info"), "evidence" to str(if (charging) "measured" else ""), "readings_fresh" to flag(true),
            "sent_w" to num(ev), "actual_w" to num(ev), "requested_a" to (if (charging) num((ev / 690).rounded()) else JsonNull),
            "command_at_ms" to num(now - 60_000), "observed_at_ms" to num(now - 1_000),
            "site_confirmation" to str(if (charging) "device_response_unconfirmed" else "not_controlling"),
        )
        return listOf(battery, car)
    }

    /**
     * The box's notification rules, as Core seeds them: off, apart from
     * FTW Cloud, access, which car, a device that does not follow and a
     * newer FTW (srcfl/ftw#2033). A template rule the phone does not name
     * rides along untouched.
     */
    public var notifyOn: Boolean = false
        private set
    public var notifyRules: List<JsonElement> = listOf(
        obj("type" to str("driver_offline"), "enabled" to flag(false), "threshold_s" to num(600), "priority" to num(4), "cooldown_s" to num(3600)),
        obj("type" to str("charging.connected"), "enabled" to flag(false), "priority" to num(3), "cooldown_s" to num(60)),
        obj("type" to str("charging.session_complete"), "enabled" to flag(false), "priority" to num(3)),
        obj("type" to str("charging.interrupted"), "enabled" to flag(false), "priority" to num(4), "cooldown_s" to num(3600)),
        obj("type" to str("charging.goal_at_risk"), "enabled" to flag(false), "priority" to num(4)),
        obj("type" to str("update.available"), "enabled" to flag(true), "priority" to num(3)),
        obj("type" to str("update.installed"), "enabled" to flag(false), "priority" to num(2)),
        obj("type" to str("driver.offline"), "enabled" to flag(false), "threshold_s" to num(600), "priority" to num(4), "cooldown_s" to num(3600)),
        obj("type" to str("fuse.over_limit"), "enabled" to flag(false), "threshold_s" to num(30), "priority" to num(5), "cooldown_s" to num(900)),
        obj("type" to str("control.not_following"), "enabled" to flag(true), "threshold_s" to num(600), "priority" to num(4), "cooldown_s" to num(3600)),
        obj("type" to str("cloud.granted"), "enabled" to flag(true), "priority" to num(3)),
        obj("type" to str("cloud.revoked"), "enabled" to flag(true), "priority" to num(3)),
        obj("type" to str("agent.added"), "enabled" to flag(true), "priority" to num(3)),
        obj("type" to str("agent.request"), "enabled" to flag(true), "priority" to num(4)),
        obj("type" to str("agent.expiring"), "enabled" to flag(true), "priority" to num(3)),
        obj("type" to str("approval.key.set"), "enabled" to flag(true), "priority" to num(3)),
        obj("type" to str("owner.added"), "enabled" to flag(true), "priority" to num(3)),
        obj("type" to str("car.which"), "enabled" to flag(true), "priority" to num(3)),
    )
        private set

    private fun notifyState(): JsonElement = obj("enabled" to flag(notifyOn), "events" to arr(notifyRules))

    /**
     * The PUT: each entry replaces the rule of its type whole; types not
     * named keep what they had.
     */
    private fun putNotifyRules(body: JsonElement?) {
        body?.get("enabled")?.bool?.let { notifyOn = it }
        val rules = notifyRules.toMutableList()
        for (e in body?.get("events")?.array ?: emptyList()) {
            val type = e["type"]?.string ?: continue
            val i = rules.indexOfFirst { it["type"]?.string == type }
            if (i >= 0) rules[i] = e else rules += e
        }
        notifyRules = rules
    }

    /** The research choice as Core reports it. */
    private fun researchState(now: Double): JsonElement {
        val sent = researchSince?.let { minOf(RECORDED_DAYS, ((now - it) / 1_000).toInt()) } ?: 0
        var out: JsonElement = obj(
            "sharing" to flag(researchSharing), "allowed" to flag(researchAllowed),
            "endpoint" to str("https://research.ftw.energy/v1/episodes"),
            "sent_episodes" to num(sent), "backfill_done" to flag(researchSharing && sent >= RECORDED_DAYS),
            "deletes_pending" to num(0), "stop_deletes" to flag(researchSharing && researchStopDeletes),
        )
        if (keepsResearchAsked) out = out.setting("asked", flag(researchAsked))
        if (researchSharing) out = out.setting("research_id", str("6f0d3c9a2b7e4d18a5c1f9e03b6d2a47"))
        return out
    }

    /** The owner's answer. Either one counts as asked; off forgets the days. */
    private fun setResearch(body: JsonElement?, now: Double): Pair<Int, JsonElement> {
        if (!keepsResearch) return 404 to obj()
        researchFails?.let { return 500 to obj("error" to str(it)) }
        val on = body?.get("sharing")?.bool ?: return 400 to obj("error" to str("send {\"sharing\": true} or {\"sharing\": false}"))
        researchAsked = true
        if (on != researchSharing) {
            researchSharing = on
            researchSince = if (on) now else null
        }
        return 200 to researchState(now)
    }

    /** Sharing since [atMs], for a launch extra or a test. */
    public fun shareResearch(atMs: Double) {
        researchSharing = true
        researchAsked = true
        researchSince = atMs
    }

    /**
     * Away at a moment: the box is home again by itself once the return
     * time has passed, and needs no timer for it.
     */
    private fun isAway(now: Double): Boolean = awayProfile && (awayUntilMs == 0.0 || now < awayUntilMs)

    /** The consumption forecast as Core reports it, with the profile. */
    private fun loadModelState(now: Double): JsonElement {
        if (!forecastsLoad) return obj("enabled" to flag(false))
        val away = isAway(now)
        var out: JsonElement = obj(
            "enabled" to flag(true), "profile" to str(if (away) "away" else "home"), "active_profile" to str(if (away) "away" else "home"),
            "samples" to num(2_016), "mae_w" to num(212), "peak_w" to num(6_400), "quality" to num(0.82),
        )
        if (plansAway) out = out.setting("away_until_ms", num(if (away) awayUntilMs else 0.0))
        return out
    }

    /**
     * Home, or Away until a time or with no end, as Core takes it: a time
     * that has passed or lies more than a year ahead is refused.
     */
    private fun setProfile(body: JsonElement?, now: Double): Pair<Int, JsonElement> {
        if (!forecastsLoad) return 400 to obj("error" to str("loadmodel disabled"))
        val raw = body?.get("profile")?.string ?: body?.get("mode")?.string ?: ""
        if (raw != "home" && raw != "away") return 400 to obj("error" to str("unknown load profile: $raw"))
        val until = if (plansAway) body?.get("until_ms")?.number ?: 0.0 else 0.0
        if (until != 0.0) {
            if (raw != "away") return 400 to obj("error" to str("until_ms goes with the away profile"))
            if (until <= now) return 400 to obj("error" to str("until_ms must be in the future"))
            if (until - now > 365 * 86_400_000.0) return 400 to obj("error" to str("until_ms must be within a year"))
        }
        awayFails?.let { return 500 to obj("error" to str("persist failed: $it")) }
        awayProfile = raw == "away"
        awayUntilMs = if (awayProfile) until else 0.0
        var out: JsonElement = obj("status" to str("ok"), "profile" to str(raw))
        if (plansAway) out = out.setting("away_until_ms", num(awayUntilMs))
        return 200 to out
    }

    private fun cloudConsentState(): JsonElement = obj(
        "state" to str(if (cloudCopyOn) "on" else "off"), "connected" to flag(true),
        "cloudPolicy" to str(CLOUD_POLICY), "cloudTermsAccepted" to flag(cloudTermsAccepted),
        "statisticsPolicy" to str(CLOUD_STATS_POLICY),
        "statisticsActive" to flag(statisticsOn), "statisticsReady" to flag(statisticsAvailable),
    )

    @Suppress("UNUSED_PARAMETER")
    private fun answer(method: String, pattern: String, itemID: String?, query: Map<String, String>, body: JsonElement?): Pair<Int, JsonElement> {
        val now = scheduler.nowMs
        return when (method to pattern) {
            "GET" to "/api/cloud/stats-policy" -> 200 to obj(
                "policy" to str(CLOUD_STATS_POLICY), "cloud_policy" to str(CLOUD_POLICY), "cloud_includes_statistics" to flag(true),
                "available" to flag(statisticsAvailable),
            )
            "GET" to "/api/cloud" -> 200 to cloudConsentState()
            "POST" to "/api/cloud/grant" -> {
                if (body?.get("policy")?.string != CLOUD_POLICY) return 400 to obj("code" to str("E_UNAVAILABLE"))
                cloudCopyOn = true
                cloudTermsAccepted = true
                statisticsOn = true
                200 to cloudConsentState()
            }
            "POST" to "/api/cloud/stats" -> {
                if (!statisticsAvailable || body?.get("policy")?.string != CLOUD_STATS_POLICY) return 409 to obj("code" to str("E_UNAVAILABLE"))
                statisticsOn = true
                200 to cloudConsentState()
            }
            "DELETE" to "/api/cloud/stats" -> {
                if (cloudTermsAccepted) return 409 to obj("code" to str("E_UNAVAILABLE"))
                statisticsOn = false
                200 to cloudConsentState()
            }
            "DELETE" to "/api/cloud", "DELETE" to "/api/cloud/grant" -> {
                cloudCopyOn = false
                cloudTermsAccepted = false
                statisticsOn = false
                200 to cloudConsentState()
            }
            "GET" to "/api/research/share" -> if (keepsResearch) 200 to researchState(now) else 404 to obj()
            "POST" to "/api/research/share" -> setResearch(body, now)
            "GET" to "/api/loadmodel" -> 200 to loadModelState(now)
            "POST" to "/api/loadmodel/profile" -> setProfile(body, now)
            "GET" to "/api/version/check" -> update.check()
            "GET" to "/api/version/update/status" -> update.statusAnswer()
            "POST" to "/api/version/update" -> update.start(body, scheduler) { ms, boot -> restartForUpdate(ms, boot) }
            "GET" to "/api/components" -> update.components()
            "GET" to "/api/notifications/rules" -> 200 to notifyState()
            "PUT" to "/api/notifications/rules" -> {
                putNotifyRules(body)
                200 to notifyState()
            }
            "GET" to "/api/status" -> {
                val perPhase = house.gridW / 3
                200 to obj(
                    "grid_w" to num(house.gridW), "pv_w" to num(house.pvW), "bat_w" to num(house.batteryW),
                    "load_w" to num(house.baseLoadW),
                    "energy" to obj(
                        "today" to obj(
                            "import_wh" to num(house.todayImportWh), "export_wh" to num(house.todayExportWh),
                            "pv_wh" to num(house.todayPVWh), "load_wh" to num(house.todayLoadWh),
                            "bat_charged_wh" to num(house.todayChargedWh), "bat_discharged_wh" to num(house.todayDischargedWh),
                        ),
                    ),
                    "drivers" to obj(
                        "sdm630" to obj("status" to str("ok"), "meter_w" to num(house.gridW)),
                        "sungrow" to obj(
                            "status" to str("ok"), "pv_w" to num((house.pvW * 0.62).rounded()), "bat_w" to num(house.batteryW),
                            "bat_soc" to num(house.socFraction),
                        ),
                        "fronius" to obj("status" to str("ok"), "pv_w" to num(house.pvW - (house.pvW * 0.62).rounded())),
                        "easee" to obj("status" to str("ok"), "ev_w" to num(house.evWatts)),
                    ),
                    "fuse" to obj("max_amps" to num(house.fuseAmps), "phases" to num(3), "voltage" to num(230)),
                    "phase_amps" to arr((0 until 3).map { num(((perPhase + it * 90) / 230 * 10).rounded() / 10) }),
                    "phase_powers" to arr((0 until 3).map { num((perPhase + it * 90).rounded()) }),
                    "control_feedback" to arr(controlFeedback(now)),
                    "plan_now" to if (offPlan) {
                        obj(
                            "status" to str("off_plan"), "why" to str("less_solar"), "since_ms" to num(now - 240_000),
                            "battery_w" to num(-1231), "planned_battery_w" to num(2595), "pv_w" to num(-1392), "planned_pv_w" to num(-3814),
                            "load_w" to num(1230), "planned_load_w" to num(1219), "ev_w" to num(0), "planned_ev_w" to num(0),
                        )
                    } else {
                        JsonNull
                    },
                )
            }
            "GET" to "/api/control/journal" -> if (keepsJournal) 200 to journalJSON(nowMs = now, query = query) else 404 to obj()
            "GET" to "/api/energy/daily" -> dailyEnergy(query, now)
            "GET" to "/api/savings/daily" -> {
                val days = max(1, min(90, query["days"].orDefault("7").toIntOrNull() ?: 7))
                200 to savingsAnswer(days = days, nowMs = now)
            }
            "GET" to "/api/loadpoints" -> 200 to obj("enabled" to flag(true), "loadpoints" to arr(listOf(loadpointJSON())))
            // A box from before cars has no such route.
            "GET" to "/api/cars" -> if (cars == null) 404 to obj() else 200 to carsJSON()
            "GET" to "/api/planner/prefs" -> {
                val mapped = if (house.batteryExport == "allowed") "planner_arbitrage" else "planner_passive_arbitrage"
                200 to obj(
                    "forecast_trust" to str(if (house.safetyK <= 0.25) "bold" else if (house.safetyK < 1.5) "balanced" else "cautious"),
                    "battery_export" to str(house.batteryExport),
                    "safety_k" to num(house.safetyK),
                    "mapped_k" to num(house.safetyK),
                    "mapped_mode" to str(mapped),
                )
            }
            "GET" to "/api/energy/history" -> {
                val until = min(now, query["until"].orDefault("").toDoubleOrNull() ?: now)
                val since = query["since"].orDefault("").toDoubleOrNull() ?: (until - 86_400_000)
                200 to obj(
                    "scope" to str("system"), "since_ms" to num(since), "until_ms" to num(until), "truncated" to flag(false),
                    "points" to arr(carEnergyRows(sinceMs = since, untilMs = until, bucketMs = bucketMs(query["bucket"]))),
                )
            }
            "GET" to "/api/mpc/plan" -> {
                var plan: JsonElement = obj("actions" to arr(mpcActions()))
                // The planner's own reckoning: its cost and the same hours with
                // no battery, imports at the price and exports at the spot.
                val steps = house.plan(nowMs = now)
                fun cost(grid: (Step) -> Double): Double = steps.fold(0.0) { sum, s ->
                    val kWh = grid(s) / 1000 * s.durationMs / 3_600_000
                    sum + kWh * (if (kWh >= 0) s.priceMinor else s.priceMinor * 0.6)
                }
                plan = plan.setting("total_cost_ore", num(cost { it.gridW }.rounded()))
                    .setting("initial_soc", num(house.socFraction))
                    .setting("baselines", obj("no_battery_ore" to num(cost { it.gridW - it.batteryW }.rounded())))
                house.carPlan(now)?.let { p -> plan = plan.setting("loadpoint_shortfall_wh", obj("garage" to num(p.shortfallWh))) }
                200 to obj("plan" to plan, "meta" to obj("replanning" to flag(false), "outdated" to flag(false)))
            }
            "POST" to "/api/loadpoints/{id}/vehicle" -> {
                val wh = body?.get("capacity_wh")?.number
                if (wh != null && wh >= 1_000) house.carCapacityWh = wh
                200 to obj("ok" to flag(true))
            }
            "PUT" to "/api/loadpoints/{id}/schedule" -> {
                // The household clock when sent, else the UTC minute read on
                // today's date: what Core does.
                lastScheduleBody = body
                val today = instant(now)
                val fromUTC = EVText.clockFromUTC((body?.get("time_of_day_min_utc")?.number ?: 300.0).toInt(), today, house.timeZone)
                val clock = if (readsHouseholdClock) body?.get("time_of_day_min")?.number?.toInt() ?: fromUTC else fromUTC
                house.schedule = SimulatedHouse.Schedule(
                    body?.get("soc")?.number ?: 0.8,
                    clock,
                    body?.get("recurring")?.bool ?: false,
                    (body?.get("days")?.number ?: 0.0).toInt(),
                    body?.get("surplus_unlock_bat_soc")?.number ?: 0.0,
                )
                replan()
                200 to obj("ok" to flag(true))
            }
            "DELETE" to "/api/loadpoints/{id}/schedule" -> {
                house.schedule = null
                replan()
                200 to obj("ok" to flag(true))
            }
            else -> 404 to obj()
        }
    }

    internal fun loadpointJSON(): JsonElement {
        val h = house
        val now = scheduler.nowMs
        // A car that reports counts as the car's word for five minutes, as
        // in Core; after that its report is shown, dated, and FTW estimates.
        var socSource = h.carSocSource
        val reported = h.carReportedAtMs
        if (reported != null && socSource == "vehicle" && now - reported > 5 * 60_000) socSource = "inferred"
        var lp: JsonElement = obj(
            "id" to str("garage"),
            "driver_name" to str("easee"),
            "plugged_in" to flag(h.carPluggedIn),
            "vehicle_capacity_wh" to num(h.carCapacityWh),
            "capacity_source" to str("user"),
            "soc_retention" to str("session"),
            "current_soc" to num(h.carSocFraction),
            "soc_source" to str(if (h.carPluggedIn) socSource else ""),
            "current_power_w" to num(h.evWatts),
            "delivered_wh_session" to num(h.sessionWh),
            "min_charge_w" to num(4_140),
            "max_charge_w" to num(11_000),
            "phases" to num(3),
            "voltage_v" to num(230),
            "manual_active" to flag(h.manualHoldW != null),
            "manual_restore_unconfirmed" to flag(h.manualRestoreUnconfirmed),
            "manual_charge_w" to (h.manualHoldW?.let { num(it) } ?: JsonNull),
            "manual_max_hold_s" to (if (saysHoldEnd) num(maxManualHoldS.toDouble()) else JsonNull),
            "surplus_only" to flag(h.surplusOnly),
            "charger" to obj("known" to flag(true), "available" to flag(true), "updated_at_ms" to num(scheduler.nowMs - 2_000)),
            "plan_pending" to flag(replanning != null),
            "plan_outdated" to flag(replanning != null),
            "commanded_known" to flag(true),
            "commanded_w" to num(h.evWatts),
            "commanded_reason" to str(""),
            "battery_boost" to obj(
                "active" to flag(h.boostUntilMs != null),
                "expires_at_ms" to (h.boostUntilMs?.let { num(it) } ?: JsonNull),
                "min_battery_soc" to num(h.boostReserve),
                "stop_reason" to str(h.lastBoostStop ?: ""),
            ),
        )
        if (reported != null && h.carPluggedIn) {
            val age = max(0.0, (now - reported) / 1000).rounded()
            lp = lp.setting("vehicle_driver", str("demo_car"))
            lp = lp.setting("vehicle_soc", num(h.carSocFraction))
            lp = lp.setting("vehicle_soc_age_s", num(age))
            lp = lp.setting("vehicle_stale", flag(age > 15 * 60))
        }
        val manual = h.manualHoldW
        if (manual != null) {
            val since = h.manualSinceMs ?: now
            val state = when {
                manual == 0.0 -> "paused"
                h.evWatts > 100 -> "charging"
                !h.holdActing -> if (now - since < h.chargerRampMs / 2) "sent" else "accepted"
                else -> "not_drawing"
            }
            lp = lp.setting(
                "manual",
                obj(
                    "active" to flag(true),
                    "state" to str(state),
                    "requested_w" to num(manual),
                    "requested_a" to num((manual / 690).rounded()),
                    "started_at_ms" to num(since),
                    "expires_at_ms" to (if (saysHoldEnd) h.manualUntilMs?.let { num(it) } ?: JsonNull else JsonNull),
                ),
            )
        }
        val s = h.schedule
        if (s != null) {
            var schedule: JsonElement = obj(
                "soc" to num(s.socFraction),
                // Today's UTC minute of the household clock, as Core answers.
                "time_of_day_min_utc" to num(EVText.minuteUTC(s.clockMin, instant(now), h.timeZone).toDouble()),
                "recurring" to flag(s.recurring), "days" to num(s.days.toDouble()), "surplus_unlock_bat_soc" to num(s.surplusUnlock),
            )
            if (readsHouseholdClock) schedule = schedule.setting("time_of_day_min", num(s.clockMin.toDouble()))
            lp = lp.setting("schedule", schedule)
            lp = lp.setting("target_soc", num(s.socFraction))
            h.deadlineMs(now)?.let { deadline ->
                // ISO8601DateFormatter: whole seconds in UTC.
                lp = lp.setting("target_time", str(DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(floor(deadline / 1000).toLong()))))
            }
        }
        val windows = h.carWindows(now)
        val p = windows.firstOrNull()
        if (replanning == null && p != null) {
            lp = lp.setting(
                "plan_windows",
                arr(windows.map { obj("start_ms" to num(it.startMs.rounded()), "end_ms" to num(it.endMs.rounded()), "wh" to num(it.wh)) }),
            )
            lp = lp.setting("plan_next_start_ms", num(p.startMs.rounded()))
            lp = lp.setting("plan_next_end_ms", num(p.endMs.rounded()))
            lp = lp.setting("plan_total_wh", num(windows.sumOf { it.wh }))
        } else {
            lp = lp.setting("plan_windows", arr(emptyList()))
        }
        return chargerCarJSON(lp)
    }

    // Frames out

    /**
     * The box restarts for an update: away for [ms], then back on the
     * version its updater left, with a new uptime.
     */
    public fun restartForUpdate(ms: Double, boot: () -> Unit) {
        telemetry?.cancel()
        telemetry = null
        subscription = null
        down = true
        val back = {
            boot()
            bootedAtMono = scheduler.monoMs
            down = false
        }
        val carrier = onRestart
        if (carrier != null) carrier(ms, back) else scheduler.after(ms, back)
    }

    private fun refuse(id: UInt?, code: String, args: List<Pair<String, Cbor>>) {
        sendBulk(Envelope("error", id, Cbor.map("code" to Cbor.Text(code), "retryable" to Cbor.Bool(Contract.isRetryable(code)), "args" to Cbor.map(args))))
    }

    private fun respond(id: UInt?, status: Int, json: JsonElement) {
        val body = json.encoded()
        sendBulk(
            Envelope(
                "api.head", id,
                Cbor.map("status" to Cbor.int(status), "headers" to Cbor.map("content-type" to Cbor.Text("application/json")), "len" to Cbor.int(body.size)),
            ),
        )
        var seq = 0
        var at = 0
        while (at < body.size) {
            val end = min(body.size, at + 12_288)
            sendBulk(Envelope("api.chunk", id, Cbor.map("seq" to Cbor.int(seq), "data" to Cbor.Bytes(body.copyOfRange(at, end)))))
            seq += 1
            at = end
        }
        sendBulk(Envelope("api.end", id, Cbor.map("bytes" to Cbor.int(body.size), "truncated" to Cbor.Bool(false))))
    }

    private fun sendBulk(env: Envelope) {
        val frame = runCatching { Frame.encodeBulk(env) }.getOrNull() ?: return
        send?.invoke(frame)
    }

    private fun sendControl(env: Envelope) {
        val frame = runCatching { Frame.encode(lane = Frame.LANE_CONTROL, envelope = env, bucket = subscription?.bucket ?: 512) }.getOrNull() ?: return
        send?.invoke(frame)
    }

    // The demo's own controls

    /** Plug the demo car in or out. */
    public fun setCarPluggedIn(on: Boolean) {
        if (on) house.plugIn() else house.unplug()
        carCable(pluggedIn = on)
        replan()
    }

    /**
     * The charger's share of the plan, as Core puts it on the plan it
     * sends. A box that keeps no cars names none.
     */
    internal fun planCharger(nowMs: Double): PlanCharger {
        val pending = replanning != null
        var car = PlanCharger(
            id = "garage", carId = pluggedCarID, pluggedIn = house.carPluggedIn, pending = pending, outdated = pending, goalRev = goalRev,
            windows = emptyList(), totalWh = 0.0,
        )
        val windows = house.carWindows(nowMs)
        val p = house.carPlan(nowMs)
        if (p != null && windows.isNotEmpty()) {
            car = car.copy(
                windows = windows.map { Loadpoint.Window(fromMs = it.startMs.rounded(), toMs = it.endMs.rounded(), peakW = null, energyWh = it.wh) },
                totalWh = windows.sumOf { it.wh },
                shortfallWh = if (pending) null else p.shortfallWh,
            )
        }
        return car
    }

    /** Moves when the goal or solar-only choice does, as Core's does. */
    internal val goalRev: UInt
        get() {
            val s = house.schedule
            val text = "${s?.let { "${it.socFraction} ${it.clockMin} ${it.recurring} ${it.days}" } ?: "-"} ${house.surplusOnly}"
            return text.encodeToByteArray().fold(2_166_136_261u) { h, b -> (h xor b.toUByte().toUInt()) * 16_777_619u }
        }

    /**
     * Something the plan depends on changed: the box replans, saying so
     * meanwhile. A box that pushes sends the plan when the replan starts,
     * pending, and again when the new one is made.
     */
    public fun replan() {
        replanning?.cancel()
        replanning = scheduler.after(replanMs) {
            replanning = null
            house.planRev += 1uL
            pushPlan()
        }
        pushPlan()
    }

    private fun pushPlan() {
        if (!pushesPlan || subscription == null) return
        sendBulk(Envelope("plan", b = sessionPlan().wire))
    }

    public companion object {
        public val MODES: List<ModeInfo> = listOf(
            ModeInfo(
                "planner_passive_arbitrage", "Passive arbitrage",
                "Charge from the cheapest available source (PV when sunny, grid during cheap hours). Never exports from battery.", "primary",
            ),
            ModeInfo(
                "planner_arbitrage", "Active arbitrage",
                "Full price arbitrage — charge cheap, discharge into expensive hours (battery may export to grid).", "primary",
            ),
            ModeInfo("idle", "Stop batteries", "Hold every battery at 0 W for as long as this mode is on.", "advanced"),
            ModeInfo("self_consumption", "Self (manual)", "Manual self-consumption — PI chases grid target, no plan.", "advanced"),
            ModeInfo("peak_shaving", "Peak", "Limit grid import to the configured peak limit.", "advanced"),
            ModeInfo("charge", "Charge", "Force full charge regardless of price.", "advanced"),
        )

        /**
         * What a box with a meter, an inverter, a battery and a charger
         * offers. Registry names only; `ContractTests` checks.
         */
        public val CAPS: List<String> = listOf(
            "status.core", "status.drivers", "history.5m", "history.1h", "history.etag", "cmd.lease",
            "cmd.readback", "der.battery", "der.ev", "plan.dispatch", "price.spot", "api.passthrough", "access.agents", "access.invites",
            "cmd.exchange",
        )

        /** FTW Cloud's terms, as the box checks a grant against them. */
        private const val CLOUD_POLICY = CloudConsent.POLICY
        private const val CLOUD_STATS_POLICY = CloudConsent.STATS_POLICY

        /** Priced beside the route, never from the method, as the box does. */
        internal val ROUTES: List<Route> = listOf(
            Route("GET", "/api/status", Tier.READ, null),
            Route("GET", "/api/control/journal", Tier.READ, null),
            Route("GET", "/api/notifications/rules", Tier.READ, null),
            Route("PUT", "/api/notifications/rules", Tier.CONFIGURE, null),
            Route("GET", "/api/cloud", Tier.CONFIGURE, null),
            Route("DELETE", "/api/cloud", Tier.CONFIGURE, null),
            Route("GET", "/api/cloud/stats-policy", Tier.CONFIGURE, null),
            Route("POST", "/api/cloud/grant", Tier.CONFIGURE, null),
            Route("DELETE", "/api/cloud/grant", Tier.CONFIGURE, null),
            Route("POST", "/api/cloud/stats", Tier.CONFIGURE, null),
            Route("DELETE", "/api/cloud/stats", Tier.CONFIGURE, null),
            Route("GET", "/api/research/share", Tier.READ, null),
            Route("POST", "/api/research/share", Tier.CONFIGURE, null),
            Route("GET", "/api/loadmodel", Tier.READ, null),
            Route("POST", "/api/loadmodel/profile", Tier.CONFIGURE, null),
            Route("GET", "/api/energy/daily", Tier.READ, null),
            Route("GET", "/api/savings/daily", Tier.READ, null),
            Route("GET", "/api/loadpoints", Tier.READ, null),
            Route("GET", "/api/cars", Tier.READ, null),
            Route("GET", "/api/mpc/plan", Tier.READ, null),
            Route("GET", "/api/planner/prefs", Tier.READ, null),
            Route("GET", "/api/energy/history", Tier.READ, null),
            Route("POST", "/api/planner/prefs", Tier.ACTUATE, Contract.OP_PLANNER_PREFS_SET),
            Route("POST", "/api/loadpoints/{id}/vehicle", Tier.CONFIGURE, null),
            Route("PUT", "/api/loadpoints/{id}/schedule", Tier.CONFIGURE, null),
            Route("DELETE", "/api/loadpoints/{id}/schedule", Tier.CONFIGURE, null),
            Route("POST", "/api/loadpoints/{id}/soc", Tier.ACTUATE, Contract.OP_LOADPOINT_SOC_SET),
            Route("POST", "/api/mode", Tier.ACTUATE, Contract.OP_SET_MODE),
            Route("GET", "/api/config", Tier.LOCAL, null),
            Route("GET", "/api/support/dump", Tier.LOCAL, null),
            Route("GET", "/api/version/check", Tier.CONFIGURE, null),
            Route("POST", "/api/version/update", Tier.CONFIGURE, null),
            Route("GET", "/api/version/update/status", Tier.READ, null),
            Route("GET", "/api/components", Tier.READ, null),
        )

        internal fun match(method: String, path: String): Match? {
            val parts = path.split("/")
            for (r in ROUTES) {
                if (r.method != method) continue
                val want = r.path.split("/")
                if (want.size != parts.size) continue
                var id: String? = null
                var ok = true
                for ((a, b) in want.zip(parts)) {
                    if (a == "{id}") {
                        id = removingPercentEncoding(b)
                    } else if (a != b) {
                        ok = false
                        break
                    }
                }
                if (ok) return Match(r.tier, r.op, r.path, id)
            }
            return null
        }

        /** An integer, as Go's int64 decoding demands; a float is refused. */
        internal fun wholeMs(c: Cbor?): Double? = when (c) {
            is Cbor.Unsigned -> c.value.toDouble()
            is Cbor.Negative -> -1.0 - c.value.toDouble()
            else -> null
        }

        /** Swift's `removingPercentEncoding`: `%XX` decoded, a plus left a plus, null when malformed. */
        private fun removingPercentEncoding(s: String): String? = try {
            URLDecoder.decode(s.replace("+", "%2B"), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            null
        }


        /** The box the demo is showing, for the demo's own controls (plug the car in or out). Null outside the demo. */
        public val current: SimulatedBox? get() = currentBox?.get()
        private var currentBox: WeakReference<SimulatedBox>? = null

        /**
         * The demo as the app model takes it: a fresh simulated home behind a
         * loopback carrier, a car just plugged in, and a box and charger that
         * take a moment to answer, as real ones do. [options] are the
         * iPhone's `-FTWDemo…` launch arguments.
         */
        public fun loopback(scheduler: Scheduler, options: DemoOptions = DemoOptions()): Carrier {
            val box = SimulatedBox(scheduler)
            box.access.seed()
            box.resultDelayMs = 900.0
            box.house.chargerRampMs = 4_000.0
            // For UI tests that look while a command waits: 2500 answers
            // later than the test's wait for the app to settle.
            options.resultDelayMs?.let { box.resultDelayMs = it }
            // For the removal test: "grok" adds the four Grok grants a
            // tester was left with, and an access delay of 600 answers about
            // agents as late as a box behind FTW Cloud.
            if (options.access == "grok") box.access.seedGrokTries()
            options.accessDelayMs?.let { box.accessDelayMs = it }
            // For screenshots: "unplugged" and the like.
            options.car?.let { DemoCar.of(it) }?.apply(box.house, nowMs = scheduler.nowMs)
            // For screenshots of what the battery sells: lets it sell when
            // that pays, as the mode sheet's switch does.
            if (options.export) {
                box.house.batteryExport = "allowed"
                box.house.modeKey = "planner_arbitrage"
            }
            // The battery does the opposite of what FTW asked, as xorath's
            // did on 5 Nov 2026.
            if (options.notFollowing) box.batteryNotFollowing = true
            if (options.offPlan) box.offPlan = true
            options.batteryLimit?.let { DemoBatteryLimit.of(it) }?.let { box.batteryLimit = it }
            // The box lost sight of the charger during Charge now and waits
            // for a choice.
            if (options.chargerUnconfirmed) {
                box.house.manualHoldW = 0.0
                box.house.manualRestoreUnconfirmed = true
            }
            // The demo is a Core that keeps cars, with one car on the charger.
            // For screenshots: "two", or "old" for a box from before cars.
            (options.cars?.let { DemoCars.of(it) } ?: DemoCars.ONE).apply(box, nowMs = scheduler.nowMs)
            // For recordings: holds a tile back for 2 s.
            if (options.gap) box.holdTileMs = 2_000.0
            options.history?.let { state ->
                box.historyOnlyMissing = state == "empty"
                box.historyUnavailable = state == "unavailable"
                if (state == "waiting") box.holdTileMs = 15_000.0
            }
            // For the grid widget: a long summer's day that sells more than
            // it buys, and a day with a fifth of it unpriced.
            if (options.sunny) box.house.sunny = true
            if (options.partial) box.pricedShare = 0.8
            // For the savings: the box knew the home's use for this share
            // of each day.
            options.homeUnknown?.let { box.homeKnownShare = it }
            // For the plan's pictures: tomorrow's prices held back, and
            // another planning style to start on.
            if (options.unpublished) box.publishHour = 24.0
            // For the update's pictures: "current", "failed", "fails",
            // "storedData", "notReady", "askFirst", "docker" or
            // "homeAssistant". With none, a newer version waits.
            when (options.update) {
                "current" -> box.update.latest = box.update.current
                "failed" -> box.update.lastFailed = box.update.latest
                "fails" -> box.update.failsToStart = true
                "storedData" -> box.update.fullBackupRequired = true
                "notReady" -> box.update.installReady = false
                "askFirst" -> box.update.checkNeedsStepUp = true
                "docker" -> box.update.install = SimulatedUpdate.Install.DOCKER
                "homeAssistant" -> box.update.install = SimulatedUpdate.Install.HOME_ASSISTANT
            }
            when (options.research) {
                "sharing" -> box.shareResearch(atMs = scheduler.nowMs - 12_000)
                "asked" -> box.researchAsked = true
                "partner" -> box.researchAllowed = false
                "old" -> box.keepsResearch = false
            }
            options.safetyK?.let { box.house.safetyK = it }
            // For the live chart's pictures: the battery held near this many
            // watts, charging, with a few watts of noise.
            options.batteryW?.let { box.house.heldBatteryW = it }
            // For recordings of light and its decay: quiet 8 keeps the box
            // quiet for 8 s in every 16, so Now goes from live to quiet and
            // back.
            val quiet = options.quiet ?: 0.0
            if (quiet > 0) {
                fun flip() {
                    box.mute = !box.mute
                    scheduler.after(quiet * 1_000) { flip() }
                }
                scheduler.after(quiet * 1_000) { flip() }
            }
            currentBox = WeakReference(box)
            val carrier = LoopbackCarrier(box, scheduler)
            // For pictures of a box that goes away: it streams for three
            // seconds and sends no history, then goes. FTW Cloud's copy
            // (SimulatedCloud) holds its signed tiles of the 48 hours before.
            if (options.boxAway) {
                val cloud = SimulatedCloud(box, scheduler)
                box.linkedToCloud = true
                box.cloudKey = cloud.pk
                box.answersHistory = false
                val away = WeakReference(carrier)
                scheduler.after(3_000.0) {
                    cloud.awayAtMs = scheduler.nowMs
                    away.get()?.drop()
                }
            }
            return carrier
        }
    }
}

/** A null option is an empty argument, as `UserDefaults` reads one. */
private fun String?.orDefault(fallback: String): String = this ?: fallback

/**
 * The iPhone's `-FTWDemo…` launch arguments, one field per argument and
 * named after it, each "not set" by default, as `SimulatedBox.loopback`
 * takes them. The iPhone reads all but [cars] only in a debug build; the
 * app keeps that rule when it fills them in.
 */
public data class DemoOptions(
    /** `-FTWDemoResultDelayMs`: how long a command waits for its result. */
    val resultDelayMs: Double? = null,
    /** `-FTWDemoAccess`: "grok" adds the four Grok grants. */
    val access: String? = null,
    /** `-FTWDemoAccessDelayMs`: how long an answer about agents waits. */
    val accessDelayMs: Double? = null,
    /** `-FTWDemoCar`: a [DemoCar] by its raw value. */
    val car: String? = null,
    /** `-FTWDemoExport`: the battery may sell. */
    val export: Boolean = false,
    /** `-FTWDemoNotFollowing`: the battery does the opposite of what FTW asked. */
    val notFollowing: Boolean = false,
    /** `-FTWDemoOffPlan`: the battery covers the home while the plan means to charge it. */
    val offPlan: Boolean = false,
    /** A [DemoBatteryLimit] by its raw value, as `-FTWDemoBatteryLimit` on iPhone. No launch extra sets it on Android yet. */
    val batteryLimit: String? = null,
    /** `-FTWDemoChargerUnconfirmed`: the box lost sight of the charger during Charge now. */
    val chargerUnconfirmed: Boolean = false,
    /** `-FTWDemoCars`: a [DemoCars] by its raw value; [DemoCars.ONE] when not set. */
    val cars: String? = null,
    /** `-FTWDemoGap`: one tile held back for 2 s. */
    val gap: Boolean = false,
    /** `-FTWDemoHistory`: "empty", "unavailable" or "waiting". */
    val history: String? = null,
    /** `-FTWDemoSunny`: a long summer's day. */
    val sunny: Boolean = false,
    /** `-FTWDemoPartial`: a fifth of today unpriced. */
    val partial: Boolean = false,
    /** `-FTWDemoHomeUnknown`: the share of each day the box knew the home's use. */
    val homeUnknown: Double? = null,
    /** `-FTWDemoUnpublished`: tomorrow's prices held back. */
    val unpublished: Boolean = false,
    /** `-FTWDemoSafetyK`: the planning style to start on. */
    val safetyK: Double? = null,
    /** `-FTWDemoBatteryW`: the battery held near this many watts. */
    val batteryW: Double? = null,
    /** `-FTWDemoQuiet`: seconds quiet in every twice as many. */
    val quiet: Double? = null,
    /** `-FTWDemoBoxAway`: the box streams for three seconds, then goes. */
    val boxAway: Boolean = false,
    /** `-FTWDemoUpdate`: what the box's updater knows, such as "fails" or "docker". */
    val update: String? = null,
    /** Research sharing: "sharing", "asked" (answered no), "partner" or "old" (no route). With none, the box asks. */
    val research: String? = null,
)

/**
 * A carrier that reaches a [SimulatedBox] in this process, with latency.
 * Used by the demo; the relay and Noise are not involved, because there is
 * nothing to hide from.
 */
public class LoopbackCarrier(
    private val box: SimulatedBox,
    private val scheduler: Scheduler,
    private val latencyMs: Double = 120.0,
) : Carrier {
    override val kind: CarrierKind = CarrierKind.RELAY
    override var status: CarrierStatus = CarrierStatus.Connecting
        private set
    private var closed = false
    private var onFrame: (ByteArray) -> Unit = {}
    private var onStatus: (CarrierStatus) -> Unit = {}

    // Frames in flight, oldest first. A real socket keeps order; timers
    // with the same delay need not fire in order, so each timer delivers
    // the oldest frame rather than its own.
    private val toApp = ArrayDeque<ByteArray>()
    private val toBox = ArrayDeque<ByteArray>()

    /** The box is away for a restart. */
    private var restarting = false

    init {
        box.send = send@{ frame ->
            if (restarting) return@send
            toApp.addLast(frame)
            scheduler.after(latencyMs) {
                if (!closed && !restarting && toApp.isNotEmpty()) onFrame(toApp.removeFirst())
            }
        }
        box.onRestart = { ms, back -> restart(ms, back) }
        scheduler.after(latencyMs) {
            if (!closed) {
                status = CarrierStatus.Open(sinceMs = scheduler.nowMs)
                onStatus(status)
            }
        }
    }

    override fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit) {
        this.onFrame = onFrame
        this.onStatus = onStatus
    }

    override fun send(frame: ByteArray): Boolean {
        if (!status.isOpen || closed) return false
        toBox.addLast(frame)
        scheduler.after(latencyMs) {
            if (!closed && toBox.isNotEmpty()) box.receive(toBox.removeFirst())
        }
        return true
    }

    /**
     * The box restarts: the socket goes and comes back, as a real carrier
     * reconnects inside itself and keeps its handlers.
     */
    internal fun restart(offMs: Double, back: () -> Unit) {
        if (closed) return
        restarting = true
        toApp.clear()
        toBox.clear()
        status = CarrierStatus.Closed(reason = "box restarting", retryable = true)
        onStatus(status)
        scheduler.after(offMs) {
            if (closed) return@after
            back()
            restarting = false
            status = CarrierStatus.Open(sinceMs = scheduler.nowMs)
            onStatus(status)
        }
    }

    /** Pull to refresh in the demo: the house moves on a second. */
    override fun wake() {
        box.tick()
    }

    /** The box goes away, as the phone sees it. */
    public fun drop() {
        if (closed) return
        closed = true
        box.stop()
        status = CarrierStatus.Closed(reason = "gone", retryable = true)
        onStatus(status)
    }

    override fun close(reason: String) {
        if (closed) return
        closed = true
        box.stop()
        status = CarrierStatus.Closed(reason = reason, retryable = false)
    }
}

/**
 * The car situations the demo can open in, so each screen of the car view
 * can be shown without a box.
 */
public enum class DemoCar(
    /** The launch argument's value. */
    public val raw: String,
) {
    /** Plugged in, unread: FTW assumes 20 %. The default. */
    ASSUMED("assumed"),
    UNPLUGGED("unplugged"),

    /** A level someone gave FTW, charging since. */
    ESTIMATED("estimated"),

    /** A car that reports its own level, just now. */
    CAR("car"),

    /** A car that last reported 40 minutes ago. */
    CAR_OLD("carOld"),

    /** A goal the night is too short for. */
    LATE("late"),

    /** No goal yet. */
    NO_GOAL("noGoal"),

    /**
     * Erik's car on 31 Oct 2026: 22 % toward 100 % by Sunday 17:00,
     * topped up for a quarter now and charged in the night.
     */
    STEPS("steps"),

    /** Charge now running. */
    CHARGING("charging"),
    ;

    public fun apply(h: SimulatedHouse, nowMs: Double) {
        when (this) {
            ASSUMED -> Unit
            UNPLUGGED -> h.unplug()
            ESTIMATED -> {
                h.carSocFraction = 0.46
                h.carSocSource = "inferred"
            }
            CAR -> {
                h.carReportedAtMs = nowMs - 40_000
                h.carSocFraction = 0.64
                h.carSocSource = "vehicle"
            }
            CAR_OLD -> {
                h.carReportedAtMs = nowMs - 40 * 60_000
                h.carSocFraction = 0.58
                h.carSocSource = "vehicle"
            }
            LATE -> {
                h.carSocFraction = 0.35
                h.carSocSource = "inferred"
                h.schedule = SimulatedHouse.Schedule(0.8, 3 * 60, true, 0, 0.0)
            }
            NO_GOAL -> h.schedule = null
            STEPS -> {
                h.carSocFraction = 0.22
                h.carSocSource = "inferred"
                h.schedule = SimulatedHouse.Schedule(1.0, 17 * 60, false, 1 shl 6, 0.0)
                h.carTopUpAtMs = (floor(nowMs / 900_000) + 1) * 900_000
            }
            CHARGING -> {
                h.carSocFraction = 0.46
                h.carSocSource = "inferred"
                h.manualHoldW = 11_000.0
            }
        }
    }

    public companion object {
        /** The situation named [raw], or null. */
        public fun of(raw: String): DemoCar? = entries.firstOrNull { it.raw == raw }
    }
}
