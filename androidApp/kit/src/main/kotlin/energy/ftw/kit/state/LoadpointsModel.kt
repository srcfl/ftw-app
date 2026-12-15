package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.ChargeOrder
import energy.ftw.kit.format.ChargeText
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.format.shownName
import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.PlanCharger
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.rounded
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.optObject
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.Haptic
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.ChargerCar
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The car view. Everything on it is a fact the box served; the controls
 * express intent and the box decides. Each command is followed from the
 * tap to the box's answer and stays on screen, and after any outcome the
 * charger is read again, because the box's account is the truth to
 * repaint from.
 *
 * No timer asks the box. The chargers are read when a screen that shows
 * them appears, after a command, when the stream says the car started or
 * stopped drawing power, when FTW Cloud or a pushed plan says a cable went
 * in or out, when a pushed plan says the goal changed elsewhere, and when
 * the stream comes back. Each car's plan comes with the plan the box
 * pushes when it replans. A box whose plan comes without chargers pushes
 * none: it is read each quarter while a car is plugged in, and every 15 s
 * while it says its plan is being made or a cable just moved.
 *
 * [scope] is the owner's, for the reads [LiveAsk] starts and for each
 * command, goal and read of the chargers, which run to their end there.
 * `charging` is taken and not read, as on iPhone.
 *
 * Left out, each with the step that brings it: the Live Activity and the
 * Control (`ChargeNowHost`, `chargeNowHost`, `sharedChargeNowHost`,
 * `activityHost`, `activityAsk`, `showChargeNow`, `readOutside`,
 * `lastHolding`, `endLiveActivities`, and the Live Activity's part of
 * `hold` and `noticeDrawing`: A9); the widgets' car record (the `cache`
 * a cold start may paint from, `CacheReader` and `CarEntry`, FTW Cloud's
 * chargers in `takeCloud`, `cloudTaken` and `loadpoint(_:readAtMs:)`, and
 * `shareOutside`: A9); commands from outside the app (`perform`,
 * `target`, `remoteOutcome`, which take `RemoteCommand` and give
 * `RemoteOutcome`: A9).
 */
public class LoadpointsModel(
    private val site: SiteModel,
    private val scope: CoroutineScope,
    @Suppress("UNUSED_PARAMETER") charging: ChargingWatch?,
) : Activatable {
    public sealed interface GoalSave {
        public data object Saving : GoalSave

        public data object Saved : GoalSave

        public data object Removed : GoalSave

        public data class Failed(val help: String) : GoalSave

        /** A goal saved or removed plays success; one refused, an error. */
        public val haptic: Haptic?
            get() = when (this) {
                Saving -> null
                Saved, Removed -> Haptic.SUCCESS
                is Failed -> Haptic.ERROR
            }
    }

    /**
     * The chargers as the box last described them, and when and how that
     * reached this phone. The same chargers again change nothing.
     */
    public var stamp: Stamped<List<Loadpoint>>? by mutableStateOf(null)
        private set
    public val points: List<Loadpoint> get() = stamp?.value ?: emptyList()
    public var windows: Map<String, List<Loadpoint.Window>> by mutableStateOf(emptyMap())
        private set
    public var planMissing: Boolean by mutableStateOf(false)
        private set
    public var loading: Boolean by mutableStateOf(false)
        private set

    /** Whether the box has ever answered. No answer is not an empty bay. */
    public var loaded: Boolean by mutableStateOf(false)
        private set
    public var readAtMs: Double? by mutableStateOf(null)
        private set
    public var error: String? by mutableStateOf(null)
        private set

    /**
     * The plan's shortfall per car, in battery watt-hours, read while the
     * car view is open. Missing means the plan has no goal for that car.
     */
    public var shortfallWh: Map<String, Double> by mutableStateOf(emptyMap())
        private set
    public var shortfallReadAtMs: Double? by mutableStateOf(null)
        private set

    /**
     * The last level and the last charge command per charger, from the
     * tap to the box's answer.
     */
    public var levelStep: Map<String, EVText.Step> by mutableStateOf(emptyMap())
        private set
    public var holdStep: Map<String, EVText.Step> by mutableStateOf(emptyMap())
        private set

    /**
     * The last start or stop of the home battery's help, and the last
     * "Only spare solar" per charger, from the tap to the box's answer.
     */
    public var boostStep: Map<String, EVText.Step> by mutableStateOf(emptyMap())
        private set
    public var surplusStep: Map<String, EVText.Step> by mutableStateOf(emptyMap())
        private set

    /**
     * The speed Charge now runs at, chosen on this phone, per charger, in
     * amps: the next Charge now from here starts at it. Kept while the app
     * runs; the box's own hold says the speed while Charge now runs.
     */
    public var speedChosen: Map<String, Int> by mutableStateOf(emptyMap())
        private set

    /** A speed sent to a running Charge now and not yet answered. */
    public var speedWanted: Map<String, Int> by mutableStateOf(emptyMap())
        private set
    public var goalSave: Map<String, GoalSave> by mutableStateOf(emptyMap())
        private set

    /** A level tapped and not yet answered: what the view shows meanwhile. */
    public var levelWanted: Map<String, Double> by mutableStateOf(emptyMap())
        private set

    /**
     * Levels set from this phone, kept while the car stays plugged in, so
     * the view can say "you set it".
     */
    public var levelSet: Map<String, EVText.LevelSet> by mutableStateOf(emptyMap())
        private set

    /**
     * What is on screen came from the phone's own cache, not the box. True
     * from a cold start until the first read.
     */
    public val fromCache: Boolean get() = stamp?.fromCache ?: false

    /** The chargers and their plan, as the home file keeps them. */
    public data class Chargers(
        val points: List<Loadpoint>,
        val windows: Map<String, List<Loadpoint.Window>>,
    ) {
        /** As JSONEncoder writes the Swift value. */
        internal val json: JsonElement
            get() = buildJsonObject {
                put("points", JsonArray(points.map { it.json }))
                put("windows", JsonObject(windows.mapValues { (_, w) -> JsonArray(w.map { it.json }) }))
            }

        internal companion object {
            /** The value, or [JsonShape] for anything JSONDecoder would refuse. */
            fun decode(e: JsonElement): Chargers {
                val m = e as? JsonObject ?: throw JsonShape("the chargers are not an object")
                return Chargers(
                    points = (m.optArray("points") ?: throw JsonShape("points is missing")).map(Loadpoint::decode),
                    windows = (m.optObject("windows") ?: throw JsonShape("windows is missing")).mapValues { (k, v) ->
                        (v as? JsonArray ?: throw JsonShape("windows.$k is not an array")).map(Loadpoint.Window::decode)
                    },
                )
            }
        }
    }

    private var ask: LiveAsk? = null
    private var planAsk: LiveAsk? = null
    private var active = 0L
    private var planWatchers = 0L
    private var token = 0L
    private var inlinePlan = false

    /** The read on the wire, which a second caller waits for rather than asking twice. */
    private var reading: CompletableDeferred<Unit>? = null
    private val levelSending = mutableSetOf<String>()
    private val clearing = mutableMapOf<String, Cancellable>()

    /** One read just after the earliest time is up: Charge now's or the home battery's. */
    private var timeUp: Cancellable? = null

    /**
     * The owner's cars, from a box that keeps them. Set by [CarsModel];
     * Swift holds it weakly, and the home's models live and go together.
     */
    public var cars: CarsModel? = null
        internal set

    /** Bumped by [reread]: a person asked to look again. */
    private var rereads = 0L

    /**
     * Bumped when FTW Cloud or a pushed plan says a cable went in or out,
     * or names a car this phone has not read: a reason to read the
     * chargers once. A read itself never bumps it.
     */
    private var plugNews = 0L
        set(value) {
            field = value
            plugNewsAtMs = site.scheduler.nowMs
        }
    private var plugNewsAtMs: Double? = null

    /**
     * Bumped when a pushed plan says a charger's goal changed, wherever
     * that was done: the schedule and target are read once.
     */
    private var goalNews = 0L

    /** Each charger's goal revision as the last pushed plan gave it. */
    private val goalRevs = mutableMapOf<String, UInt>()

    /** The plan whose chargers were last taken, so a pushed plan is taken once. */
    private var planTaken: Plan? = null

    /**
     * Bumped each time a plan's chargers are taken. A read on the wire while
     * one arrived does not put its older plan back.
     */
    private var planTakes = 0L

    init {
        // A cold start paints the chargers as last read: from the sealed
        // home file, with their goals and windows. (The record left for the
        // widgets, which the iPhone takes when it is newer, comes with A9;
        // until then there is none, and its time counts as 0.)
        val kept = site.kept?.chargers
        if (kept != null && kept.asOfMs >= 0) {
            stamp = Stamped(kept.value.points, kept.asOfMs, StampOrigin.CACHE)
            windows = kept.value.windows
            readAtMs = kept.asOfMs
        }
        site.keep { home ->
            val stamp = stamp ?: return@keep home
            home.copy(chargers = Stamped(Chargers(stamp.value, windows), stamp.asOfMs, stamp.origin))
        }
        site.observe {
            takePlan()
            noticeDrawing()
        }
    }

    /**
     * A plan the box sent carries each car's share: its windows, its
     * cable, whether a newer plan is being made, and its shortfall. Taken
     * at once, without a read. A cable that moved, or a car this phone has
     * not read, is read once for the rest of the car.
     */
    internal fun takePlan() {
        val plan = site.session.plan ?: return
        if (plan == planTaken) return
        val chargers = plan.chargers ?: return
        planTaken = plan
        planTakes += 1
        val nextWindows = windows.toMutableMap()
        val nextShortfall = shortfallWh.toMutableMap()
        val lps = points.toMutableList()
        for (car in chargers) {
            // While the next plan is made, the box goes on with this one.
            nextWindows[car.id] = if (car.outdated && !car.pending) emptyList() else car.windows
            val shortfall = if (car.pending || car.outdated) null else car.shortfallWh
            if (shortfall == null) nextShortfall.remove(car.id) else nextShortfall[car.id] = shortfall
            car.goalRev?.let { rev ->
                val seen = goalRevs[car.id]
                if (seen != null && seen != rev) goalNews += 1
                goalRevs[car.id] = rev
            }
            val i = lps.indexOfFirst { it.id == car.id }
            if (i < 0) {
                plugNews += 1
                continue
            }
            if (lps[i].pluggedIn != car.pluggedIn) plugNews += 1
            lps[i] = plan(lps[i].copy(pluggedIn = car.pluggedIn), car)
        }
        if (nextWindows != windows) windows = nextWindows
        if (nextShortfall != shortfallWh) shortfallWh = nextShortfall
        shortfallReadAtMs = site.scheduler.nowMs
        val stamp = stamp
        if (stamp != null && lps != stamp.value) this.stamp = Stamped(lps, stamp.asOfMs, stamp.origin)
        cars?.planTaken(chargers)
        ask?.evaluate()
    }

    /**
     * The charger's car as the box's answer to a tap gave it, before the
     * next read: the car view names the car at once.
     */
    internal fun takeChargerCar(id: String, held: ChargerCar) {
        val s = stamp ?: return
        val i = s.value.indexOfFirst { it.id == id }
        if (i < 0 || !s.value[i].pluggedIn) return
        stamp = s.copy(value = s.value.toMutableList().also { it[i] = it[i].copy(chargerCar = held) })
    }

    /**
     * Whether this box pushes its plan, chargers and all, each time it
     * replans: a plan with chargers has come.
     */
    internal val boxPushesPlan: Boolean get() = site.session.plan?.chargers != null

    override fun activate() {
        active += 1
        if (ask == null) {
            ask = LiveAsk(site, scope, ReadOrder.LOADPOINTS, READ_STANDS_MS, want = {
                if (active > 0 && site.documentVisible && site.hasPassthrough) {
                    "loadpoints $rereads $drawing $plugNews $goalNews$unpushedPlan"
                } else {
                    null
                }
            }, ask = { load() })
        }
        ask?.evaluate()
    }

    /**
     * For a box known to push no plan, because its plan came without
     * chargers: the quarter while a car is plugged in, since the box
     * replans each quarter, and every 15 s while it says the plan is being
     * made or for a minute after a cable moved: such a box notices a cable
     * within 10 s, or 40 s after a replan of its own, and then solves.
     * Nothing until a plan has come, so a box that pushes never pays for
     * the fallback.
     */
    internal val unpushedPlan: String
        get() {
            val plan = site.session.plan ?: return ""
            if (plan.chargers != null) return ""
            val nowMs = site.nowMs
            val settling = plugNewsAtMs?.let { nowMs - it < PLUG_SETTLE_MS } ?: false
            if (settling || points.any { it.planPending }) return " pending ${(nowMs / PENDING_ASK_MS).toLong()}"
            if (points.any { it.pluggedIn }) return " quarter ${(nowMs / 900_000).toLong()}"
            return ""
        }

    /**
     * Whether the stream says a car is drawing power. A change is a reason
     * to read the chargers; nothing else on lane 0 is.
     */
    internal val drawing: String
        get() {
            val w = site.session.fields[Contract.FID.EV_W] ?: return "-"
            return if (w >= 100) "on" else "off"
        }

    override fun deactivate() {
        active = max(0L, active - 1)
        ask?.evaluate()
    }

    /**
     * The car view is open: read the plan's shortfall too, whenever the
     * car's plan changes. A box that pushes its plan sends the shortfall
     * with it.
     */
    public fun watchPlan() {
        planWatchers += 1
        if (planAsk == null) {
            planAsk = LiveAsk(site, scope, ReadOrder.PLAN, want = want@{
                if (!(planWatchers > 0 && site.documentVisible && site.hasPassthrough && inlinePlan && !boxPushesPlan)) return@want null
                val goals = points.filter { it.pluggedIn && it.schedule != null && !it.planPending && !it.planOutdated }
                if (goals.isEmpty()) null else "plan ${goals.joinToString(",") { planKey(it) }}"
            }, ask = { readShortfall() })
        }
        planAsk?.evaluate()
    }

    public fun unwatchPlan() {
        planWatchers = max(0L, planWatchers - 1)
        planAsk?.evaluate()
    }

    /**
     * Out of date: from the cache, the read failed, or the stream stopped.
     * An answer is not out of date for being minutes old: the stream would
     * have said if the car started or stopped drawing.
     */
    public val stale: Boolean
        get() = fromCache || error != null || site.session.phase != SessionPhase.STREAMING

    /**
     * How fresh the chargers' figures are, as a node says it: live while
     * this session's read stands, else stale and as old as the read.
     */
    public val freshness: NodeFreshness
        get() {
            val age = readAtMs?.let { max(0.0, site.nowMs - it) }
            if (!stale) return NodeFreshness(site.carrier, SourceState.LIVE, age, null)
            return NodeFreshness(if (fromCache) CarrierKind.CACHE else site.carrier, SourceState.STALE, age, null)
        }

    /** Ask again now: pull to refresh, or the demo's cable. */
    public fun reread() {
        rereads += 1
        ask?.evaluate()
    }

    // Reads

    /**
     * Read the chargers. A read already on the wire is waited for, not
     * asked again. It runs in the owner's scope, as the iPhone starts its
     * own task for it, so a first caller that is cancelled leaves it to
     * land for the others; it keeps that caller's [ReadOrder], as the
     * iPhone's task keeps its task-local.
     */
    public suspend fun loadChargers() {
        val read = reading ?: CompletableDeferred<Unit>().also { done ->
            reading = done
            scope.launch(currentCoroutineContext()[ReadOrder] ?: EmptyCoroutineContext, start = CoroutineStart.UNDISPATCHED) {
                try {
                    readChargers()
                    done.complete(Unit)
                } catch (e: Throwable) {
                    done.completeExceptionally(e)
                } finally {
                    if (reading === done) reading = null
                }
            }
        }
        read.await()
    }

    /** `try? await loadChargers()`: the read's outcome is on screen either way. */
    private suspend fun tryLoadChargers() {
        try {
            loadChargers()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun readChargers() {
        token += 1
        val mine = token
        val takes = planTakes
        loading = true
        try {
            val wire = try {
                site.callBox(ApiMethod.GET, "/api/loadpoints")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine != token) return
                error = if (e is BoxApiError && points.isEmpty()) e.help else AppWords.text("Not up to date — your box is out of reach")
                throw e
            }
            if (mine != token) return
            val list = wire?.get("loadpoints")?.array ?: emptyList()
            val before = LinkedHashMap<String, Loadpoint>()
            for (lp in points) before.putIfAbsent(lp.id, lp)
            val now = site.scheduler.nowMs
            // A plan pushed while this read was on the wire is at least as
            // new as the read's: its cable and its share of each charger stay.
            val pushed = planTakes != takes
            val read = list.map { json ->
                val lp = Loadpoint.from(json)
                val car = if (pushed) planTaken?.chargers?.firstOrNull { it.id == lp.id } else null
                if (car != null) plan(lp.copy(pluggedIn = car.pluggedIn), car) else lp
            }
            Stamped.taking(Stamped(read, now, StampOrigin.RELAY), stamp)?.let { stamp = it }
            for (lp in points) {
                // A level set here belongs to one plug-in.
                val was = before[lp.id]
                if (!lp.pluggedIn || (was?.let { lp.sessionWh + 100 < it.sessionWh } ?: false)) {
                    if (lp.id in levelSet) levelSet = levelSet - lp.id
                }
            }
            inlinePlan = points.isNotEmpty() && points.all { it.inlinePlan }
            if (inlinePlan && !pushed) {
                // Two chargers with one id: the first counts, as in
                // `before`. Swift traps here (uniqueKeysWithValues).
                val next = LinkedHashMap<String, List<Loadpoint.Window>>()
                for (lp in points) next.putIfAbsent(lp.id, lp.planWindows)
                if (next != windows) windows = next
                if (planMissing) planMissing = false
            }
            if (!loaded) loaded = true
            readAtMs = now
            watchTimeUp()
            if (error != null) error = null
            cars?.chargersRead(points)
            planAsk?.evaluate()
        } finally {
            if (mine == token) loading = false
        }
    }

    /**
     * The chargers, then the plan's windows for a box that reports them
     * separately. A failed plan read is a note, not a failure.
     */
    public suspend fun load() {
        loadChargers()
        if (inlinePlan) return
        val mine = token
        try {
            val wire = site.callBox(ApiMethod.GET, "/api/mpc/plan")
            if (mine != token) return
            val pending = wire?.get("meta")?.get("replanning")?.bool == true || wire?.get("meta")?.get("outdated")?.bool == true
            val actions = wire?.get("plan")?.get("actions")?.array ?: emptyList()
            val out = LinkedHashMap<String, List<Loadpoint.Window>>()
            for (lp in points) {
                out[lp.id] = if (pending || lp.planPending || lp.planOutdated) emptyList() else chargeWindows(actions, lp.id)
            }
            if (out != windows) windows = out
            takeShortfall(wire, pending)
            if (planMissing) planMissing = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (mine != token) return
            planMissing = true
        }
    }

    private suspend fun readShortfall() {
        val wire = site.callBox(ApiMethod.GET, "/api/mpc/plan")
        takeShortfall(wire, pending = wire?.get("meta")?.get("replanning")?.bool == true || wire?.get("meta")?.get("outdated")?.bool == true)
    }

    /** A plan being remade says nothing about whether the car makes it. */
    private fun takeShortfall(wire: JsonElement?, pending: Boolean) {
        val out = LinkedHashMap<String, Double>()
        if (!pending) {
            for ((id, wh) in wire?.get("plan")?.get("loadpoint_shortfall_wh")?.obj ?: emptyMap()) {
                val v = wh.number
                if (v != null && v.isFinite()) out[id] = max(0.0, v)
            }
        }
        shortfallWh = out
        shortfallReadAtMs = site.scheduler.nowMs
    }

    // The level

    /**
     * The level a person tapped. It goes to the box at once; taps made
     * while one is on its way are folded into the next send, so ±5 pressed
     * three times sends the last value, not three.
     */
    public suspend fun setLevel(lp: Loadpoint, pct: Double): Unit = scope.runToEnd setLevel@{
        val id = lp.id
        // Swift's max(0, x) is `x >= 0 ? x : 0`, so a tap that is not a
        // number asks for 0; Kotlin's max would keep the NaN.
        val rounded = pct.rounded()
        levelWanted = levelWanted + (id to min(100.0, if (rounded >= 0.0) rounded else 0.0))
        if (id in levelSending) return@setLevel
        levelSending += id
        try {
            var sent: Double? = null
            while (true) {
                val want = levelWanted[id] ?: break
                if (want == sent) break
                sent = want
                follow(id, EVText.Step.Ask.Level(want), Contract.OP_LOADPOINT_SOC_SET, listOf("id" to Cbor.Text(id), "soc" to Cbor.number(want / 100)), Steps.LEVEL)
                val result = levelStep[id]?.result
                if (result is EVText.Step.Result.Applied) {
                    levelSet = levelSet + (id to EVText.LevelSet(result.observed?.let { (it * 100).rounded() } ?: want, site.scheduler.nowMs))
                }
                if (levelWanted[id] == want) {
                    // Settled and nothing newer: the box's own reading takes over.
                    tryLoadChargers()
                    if (levelWanted[id] == want) levelWanted = levelWanted - id
                }
            }
        } finally {
            levelSending -= id
        }
    }

    /**
     * The level beside the car's power on Now and in the car's node: the
     * car on the charger with a car plugged in, else the first charger's.
     * On a box that keeps cars, a car with every cable out still has its
     * last level; a plugged-in car the box cannot name has none, and never
     * borrows another car's.
     */
    public val carLevel: EVText.Level?
        get() {
            val plugged = points.firstOrNull { it.pluggedIn }
            val lp = plugged ?: points.firstOrNull()
            if (lp != null) level(lp)?.let { return it }
            val cars = cars
            if (plugged != null || cars == null || !cars.keepsCars) return null
            val car = cars.ordered.firstOrNull() ?: return null
            return cars.level(car)?.asLevel(site.nowMs)
        }

    /**
     * The level to show: the box's account. A tap on its way shows as the
     * chosen chip and the receipt, never as the level: only the box's
     * answer moves the number. Between its answer and the next read, the
     * level it confirmed is the newest fact. On a box that keeps cars, a
     * charger whose car it knows shows that car's own level.
     */
    public fun level(lp: Loadpoint): EVText.Level? {
        val cars = cars
        if (cars != null && cars.keepsCars) {
            val car = cars.car(on = lp)
            if (car != null) return cars.level(car)?.asLevel(site.nowMs)
        }
        val set = levelSet[lp.id]
        var level = EVText.level(lp, answeredAtMs = readAtMs ?: site.nowMs, nowMs = site.nowMs, set = set) ?: return null
        if (set != null && (readAtMs ?: 0.0) < set.atMs) {
            level = EVText.Level(pct = set.pct, origin = EVText.Level.Origin.YOU, atMs = set.atMs, setPct = null)
        }
        return level
    }

    /** The chip to show as chosen: the tap on its way, else the level. */
    public fun chosenLevel(lp: Loadpoint): Double? = levelWanted[lp.id] ?: level(lp)?.pct

    // Charge now, Pause, Back to the plan

    /**
     * Charge now, held until Back to the plan or an unplug, at its speed
     * ([speed]): the charger's full current unless the owner chose less.
     * No time limit and no level gate: the level is often a guess, and a
     * guess must not lock the owner out (Fredrik, 4 Sep 2026). The way in
     * for a long press; the car view asks for the rest first ([start]).
     */
    public suspend fun chargeNow(lp: Loadpoint, cmdId: String? = null) {
        chargeNowAt(lp, speed(lp), cmdId = cmdId)
    }

    /** Swift's private `chargeNow(_:amps:durationS:cmdId:)`. */
    private suspend fun chargeNowAt(lp: Loadpoint, amps: Int, durationS: Int? = null, cmdId: String? = null) {
        val range = EVText.current(lp)
        hold(
            lp,
            EVText.Step.Ask.ChargeNow,
            listOf(
                "id" to Cbor.Text(lp.id),
                "power_w" to Cbor.number(EVText.watts(lp, amps = amps)),
                "hold_s" to Cbor.int(durationS ?: 0),
                "phase_mode" to Cbor.Text(if (range.phases == 1) "1p" else "3p"),
            ),
            cmdId,
        )
    }

    /**
     * Start in the Charge now sheet: the car first, at the speed and for
     * the time chosen, then the home battery's help for as long. When the
     * box refuses the charge the battery is not asked; when it refuses only
     * the battery the car charges on, and the page says why. Runs to its
     * end in the owner's scope, since the sheet that asked has closed.
     */
    public suspend fun start(lp: Loadpoint, order: ChargeOrder): Unit = scope.runToEnd start@{
        if (holdSending(lp)) return@start
        speedChosen = speedChosen + (lp.id to order.amps)
        chargeNowAt(lp, order.amps, order.durationS)
        if (took(EVText.Step.Ask.ChargeNow, lp)) help(lp, order.reservePct, order.durationS)
    }

    /** The same Charge now once more, for a car that draws nothing ([EVText.tapSends]). */
    public suspend fun startAgain(lp: Loadpoint) {
        chargeNowAt(lp, speed(lp), ChargeText.leftS(lp, site.scheduler.nowMs))
    }

    /**
     * Another time for a Charge now that runs, counted from now, at the
     * same speed; null runs on until the owner stops it. The home battery's
     * help follows it.
     */
    public suspend fun setTime(lp: Loadpoint, durationS: Int?): Unit = scope.runToEnd time@{
        if (!EVText.isHolding(lp) || holdSending(lp)) return@time
        val keep = if (lp.boostActive) lp.boostReservePct?.toInt() else null
        chargeNowAt(lp, speed(lp), durationS)
        if (keep != null && took(EVText.Step.Ask.ChargeNow, lp)) help(lp, keep, durationS)
    }

    /**
     * The home battery's help for a Charge now that runs, for as long as it
     * has left; null stops it.
     */
    public suspend fun setHelp(lp: Loadpoint, reservePct: Int?) {
        help(lp, reservePct, ChargeText.leftS(lp, site.scheduler.nowMs))
    }

    private suspend fun help(lp: Loadpoint, reservePct: Int?, durationS: Int?) {
        if (reservePct != null) {
            // Core takes a minute at the least.
            startBoost(lp, reservePct = reservePct, durationS = max(60, durationS ?: ChargeText.BOOST_MOST_S))
        } else if (points.firstOrNull { it.id == lp.id }?.boostActive == true) {
            stopBoost(lp)
        }
    }

    /** Whether the box has the last charge command, confirmed or not yet. */
    private fun took(ask: EVText.Step.Ask, lp: Loadpoint): Boolean {
        val step = holdStep[lp.id]?.takeIf { it.ask == ask } ?: return false
        return step.result is EVText.Step.Result.Applied || step.result is EVText.Step.Result.Unconfirmed
    }

    /**
     * The speed Charge now runs at, in amps, within the charger's range: one
     * on its way to a running Charge now, else the box's own while it
     * holds, else the one chosen on this phone, else the full current.
     */
    public fun speed(lp: Loadpoint): Int {
        val range = EVText.current(lp)
        fun fit(a: Int): Int = min(range.maxA, max(range.minA, a))
        speedWanted[lp.id]?.let { return fit(it) }
        val w = lp.manualChargeW
        if (EVText.isHolding(lp) && w != null && w > 0) return fit(EVText.amps(lp, watts = w))
        return fit(speedChosen[lp.id] ?: range.maxA)
    }

    /**
     * A speed let go on the slider. While Charge now runs it goes to the box
     * at once, as the same hold at the new power and for the time it has
     * left, with the bar's receipt; otherwise the next Charge now from this
     * phone starts at it.
     */
    public suspend fun setSpeed(lp: Loadpoint, amps: Int): Unit = scope.runToEnd speed@{
        val range = EVText.current(lp)
        val a = min(range.maxA, max(range.minA, amps))
        speedChosen = speedChosen + (lp.id to a)
        if (!EVText.isHolding(lp) || holdSending(lp) || a == speed(lp)) return@speed
        speedWanted = speedWanted + (lp.id to a)
        chargeNowAt(lp, a, ChargeText.leftS(lp, site.scheduler.nowMs))
        speedWanted = speedWanted - lp.id
    }

    /**
     * A zero hold: the charger stays off until the owner chooses. The home
     * battery's help ends with Charge now.
     */
    public suspend fun pause(lp: Loadpoint, cmdId: String? = null): Unit = scope.runToEnd {
        hold(lp, EVText.Step.Ask.Pause, listOf("id" to Cbor.Text(lp.id), "power_w" to Cbor.int(0), "hold_s" to Cbor.int(0)), cmdId)
        if (took(EVText.Step.Ask.Pause, lp)) help(lp, null, null)
    }

    /** Release the hold; the plan takes back over, without the home battery's help. */
    public suspend fun backToPlan(lp: Loadpoint, cmdId: String? = null): Unit = scope.runToEnd {
        hold(lp, EVText.Step.Ask.Resume, listOf("id" to Cbor.Text(lp.id), "clear" to Cbor.Bool(true)), cmdId)
        if (took(EVText.Step.Ask.Resume, lp)) help(lp, null, null)
    }

    /**
     * Runs to its end in the owner's scope: on iPhone the command's wait
     * never hears a cancel, so a caller that goes away still leaves the
     * step settled, and the next Charge now, Pause or Back to the plan
     * goes.
     */
    private suspend fun hold(lp: Loadpoint, ask: EVText.Step.Ask, args: List<Pair<String, Cbor>>, cmdId: String? = null): Unit = scope.runToEnd hold@{
        val step = holdStep[lp.id]
        if (step != null && !step.settled) return@hold
        // An earlier answer about the battery is not about this.
        if (boostStep[lp.id]?.settled == true) boostStep = boostStep - lp.id
        follow(lp.id, ask, Contract.OP_LOADPOINT_HOLD, args, Steps.HOLD, cmdId)
        tryLoadChargers()
    }

    // The home battery

    /**
     * Let the home battery charge the car for a while (`loadpoint.boost`),
     * keeping at least [reservePct] in it. Core ends it on its own: at that
     * level, when the time is up, on unplug, and under Only spare solar.
     */
    public suspend fun startBoost(lp: Loadpoint, reservePct: Int, durationS: Int): Unit = scope.runToEnd start@{
        if (boostSending(lp)) return@start
        follow(
            lp.id, EVText.Step.Ask.Boost(true), Contract.OP_LOADPOINT_BOOST,
            listOf("id" to Cbor.Text(lp.id), "duration_s" to Cbor.int(durationS), "min_battery_soc_pct" to Cbor.int(reservePct)),
            Steps.BOOST, refusal = ChargeText::boostRefusal,
        )
        // The box confirmed it running: the block says so before the read.
        if (boostStep[lp.id]?.result is EVText.Step.Result.Applied) {
            patch(lp.id) {
                it.copy(boostActive = true, boostExpiresAtMs = site.nowMs + durationS * 1000.0, boostReservePct = reservePct.toDouble(), boostStopReason = null)
            }
        }
        tryLoadChargers()
    }

    /** Withdraw the battery's help. */
    public suspend fun stopBoost(lp: Loadpoint): Unit = scope.runToEnd stop@{
        if (boostSending(lp)) return@stop
        follow(
            lp.id, EVText.Step.Ask.Boost(false), Contract.OP_LOADPOINT_BOOST,
            listOf("id" to Cbor.Text(lp.id), "cancel" to Cbor.Bool(true)),
            Steps.BOOST, refusal = ChargeText::boostRefusal,
        )
        if (boostStep[lp.id]?.result is EVText.Step.Result.Applied) {
            patch(lp.id) { it.copy(boostActive = false, boostExpiresAtMs = null, boostStopReason = "cancelled") }
        }
        tryLoadChargers()
    }

    /**
     * Core ends Charge now and the battery's help when their time is up and
     * says so on no stream, and a car that charges on by the plan draws as
     * before. So read the chargers once, just after the earliest time, and
     * the page says what the box says. One the box still calls running
     * after its time waits for the next read.
     */
    private fun watchTimeUp() {
        timeUp?.cancel()
        timeUp = null
        val wait = timeUpInMs(points, site.scheduler.nowMs) ?: return
        timeUp = site.scheduler.after(wait) { reread() }
    }

    public fun boostSending(lp: Loadpoint): Boolean = boostStep[lp.id]?.let { !it.settled } ?: false

    /** Swift's `receipt(boost:)`. */
    public fun boostReceipt(lp: Loadpoint): ReceiptLog? = boostStep[lp.id]?.let { EVText.receipt(it, lp) }

    /** Swift's `outcome(boost:)`. */
    public fun boostOutcome(lp: Loadpoint): EVText.Outcome? = boostStep[lp.id]?.let { EVText.outcome(it, lp) }

    // Only spare solar

    /**
     * "Only spare solar" for the car on this charger, where the car view
     * shows the charger: the session's own choice on a box that keeps cars
     * (`car.goal.set` with `charger_id`), the charger's on one without.
     */
    public suspend fun setSurplusOnly(lp: Loadpoint, on: Boolean): Unit = scope.runToEnd set@{
        if (surplusSending(lp)) return@set
        val keeps = cars?.keepsCars == true
        val op = if (keeps) Contract.OP_CAR_GOAL_SET else Contract.OP_LOADPOINT_SURPLUS_ONLY_SET
        val args = listOf((if (keeps) "charger_id" else "id") to Cbor.Text(lp.id), "surplus_only" to Cbor.Bool(on))
        follow(lp.id, EVText.Step.Ask.SurplusOnly(on), op, args, Steps.SURPLUS, refusal = ChargeText::surplusRefusal)
        val result = surplusStep[lp.id]?.result
        if (result is EVText.Step.Result.Applied) patch(lp.id) { it.copy(surplusOnly = result.observed?.let { seen -> seen > 0.5 } ?: on) }
        tryLoadChargers()
    }

    /** The switch as shown: the choice on its way, else the box's. */
    public fun surplusOnly(lp: Loadpoint): Boolean {
        val step = surplusStep[lp.id]
        val ask = step?.ask
        if (step != null && !step.settled && ask is EVText.Step.Ask.SurplusOnly) return ask.on
        return lp.surplusOnly
    }

    public fun surplusSending(lp: Loadpoint): Boolean = surplusStep[lp.id]?.let { !it.settled } ?: false

    /** Swift's `receipt(surplus:)`. */
    public fun surplusReceipt(lp: Loadpoint): ReceiptLog? = surplusStep[lp.id]?.let { EVText.receipt(it, lp) }

    /** Swift's `outcome(surplus:)`. */
    public fun surplusOutcome(lp: Loadpoint): EVText.Outcome? = surplusStep[lp.id]?.let { EVText.outcome(it, lp) }

    /**
     * One charger as the box confirmed it in a `cmd.result`, until the
     * next read says the rest.
     */
    private fun patch(id: String, change: (Loadpoint) -> Loadpoint) {
        val s = stamp ?: return
        val i = s.value.indexOfFirst { it.id == id }
        if (i < 0) return
        stamp = s.copy(value = s.value.toMutableList().also { it[i] = change(it[i]) })
    }

    /**
     * MEASURED on the receipt: lane 0 shows the car doing what was asked,
     * live, once the box has the command. Lane 0 has one car figure for
     * every charger, so it lights the car view's receipt only for a home
     * with one charger.
     */
    private fun noticeDrawing() {
        val evW = site.session.fields[Contract.FID.EV_W]
        val live = site.isLive
        if (!live || evW == null || points.size != 1) return
        val lp = points.first()
        val step = holdStep[lp.id] ?: return
        if (!step.acked || step.measured) return
        when (step.result) {
            is EVText.Step.Result.Refused, is EVText.Step.Result.Superseded -> return
            is EVText.Step.Result.Applied, is EVText.Step.Result.Unconfirmed, null -> {}
        }
        val nowMs = site.nowMs
        val planned = (windows[lp.id] ?: lp.planWindows).any { it.fromMs <= nowMs && nowMs < it.toMs }
        if (!measures(step.ask, evW, planned)) return
        holdStep[lp.id]?.let { holdStep = holdStep + (lp.id to it.copy(measured = true)) }
        // Its last slot has lit: a success fades a while after this.
        if (step.result is EVText.Step.Result.Applied) fadeLater("hold ${lp.id}", Steps.HOLD, lp.id, afterMs = DONE_SHOWN_MS)
    }

    /** The home a Live Activity and an answer belong to: the site, or the demo's own. */
    public val activityHome: String get() = site.siteId ?: "demo"

    /**
     * Where a command's steps are written: the level's, the charge
     * command's, the battery's or the solar switch's. Swift passes the key
     * path.
     */
    private enum class Steps(val tag: String) {
        LEVEL("level"),
        HOLD("hold"),
        BOOST("boost"),
        SURPLUS("surplus"),
    }

    private fun steps(into: Steps): Map<String, EVText.Step> = when (into) {
        Steps.LEVEL -> levelStep
        Steps.HOLD -> holdStep
        Steps.BOOST -> boostStep
        Steps.SURPLUS -> surplusStep
    }

    private fun setStep(into: Steps, id: String, step: EVText.Step?) {
        val now = steps(into)
        val next = if (step == null) now - id else now + (id to step)
        when (into) {
            Steps.LEVEL -> levelStep = next
            Steps.HOLD -> holdStep = next
            Steps.BOOST -> boostStep = next
            Steps.SURPLUS -> surplusStep = next
        }
    }

    /**
     * One command, written into [into] at every stage: sent, received, and
     * what the box did or why not.
     */
    private suspend fun follow(
        id: String,
        ask: EVText.Step.Ask,
        op: String,
        args: List<Pair<String, Cbor>>,
        into: Steps,
        cmdId: String? = null,
        refusal: (CmdResult) -> String = EVText::refusal,
    ) {
        val key = "${into.tag} $id"
        clearing[key]?.cancel()
        setStep(into, id, EVText.Step(ask))
        val result: EVText.Step.Result = try {
            val r = site.core.command(op, args, onAck = {
                val now = steps(into)[id]
                if (now != null && now.ask == ask) setStep(into, id, now.copy(acked = true))
            }, cmdId = cmdId)
            val outcome = when (r.state) {
                CmdResult.State.APPLIED -> EVText.Step.Result.Applied(r.observedValue)
                CmdResult.State.SUPERSEDED -> EVText.Step.Result.Superseded(r.observedValue)
                CmdResult.State.UNCONFIRMED -> EVText.Step.Result.Unconfirmed(if (r.errorCode == null) null else refusal(r))
                CmdResult.State.REJECTED, CmdResult.State.EXPIRED -> EVText.Step.Result.Refused(refusal(r))
            }
            steps(into)[id]?.let { setStep(into, id, it.copy(acked = true)) }
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EVText.Step.Result.Refused(EVText.failure(e))
        }
        val now = steps(into)[id] ?: return
        if (now.ask != ask) return
        setStep(into, id, now.copy(result = result))
        // A success fades once the screen shows its effect; a refusal stays
        // until the next tap. A charge command waits up to a minute for
        // MEASURED, which comes when the car has started or stopped.
        if (result is EVText.Step.Result.Applied) {
            val waits = into == Steps.HOLD && steps(into)[id]?.measured == false
            fadeLater(key, into, id, afterMs = if (waits) MEASURE_WAIT_MS else DONE_SHOWN_MS)
        }
    }

    /**
     * A settled success leaves the screen after [afterMs], unless another
     * command took its place.
     */
    private fun fadeLater(key: String, into: Steps, id: String, afterMs: Double) {
        val step = steps(into)[id] ?: return
        if (step.result !is EVText.Step.Result.Applied) return
        clearing[key]?.cancel()
        clearing[key] = site.scheduler.after(afterMs) {
            val now = steps(into)[id] ?: return@after
            if (now.ask != step.ask || now.result !is EVText.Step.Result.Applied) return@after
            setStep(into, id, null)
        }
    }

    // The goal

    /**
     * Save a goal in one PUT. The ready time goes as the household clock
     * and as today's UTC minute: a box that reads the clock takes it, an
     * older one reads the minute on today's date, as Core does.
     */
    public suspend fun saveGoal(lp: Loadpoint, socPct: Double, clock: Int, recurring: Boolean, days: Int, zone: ZoneId): Unit = scope.runToEnd save@{
        if (clock !in 0 until 1440) {
            goalSave = goalSave + (lp.id to GoalSave.Failed(AppWords.text("Choose a valid ready time.")))
            return@save
        }
        if (socPct !in 10.0..100.0) {
            goalSave = goalSave + (lp.id to GoalSave.Failed(AppWords.text("Choose a charge target from 10 to 100 %.")))
            return@save
        }
        if (recurring && days and 0x7f == 0) {
            goalSave = goalSave + (lp.id to GoalSave.Failed(AppWords.text("Choose at least one day.")))
            return@save
        }
        val minuteUTC = EVText.minuteUTC(clock, Instant.ofEpochMilli(floor(site.nowMs).toLong()), zone)
        val mask = if (!recurring || days and 0x7f == 0x7f) 0 else days and 0x7f
        goalSave = goalSave + (lp.id to GoalSave.Saving)
        val saved = try {
            site.callBox(
                ApiMethod.PUT,
                "/api/loadpoints/${escape(lp.id)}/schedule",
                body = JsonObject(
                    linkedMapOf(
                        "soc" to jsonNumber(socPct / 100),
                        "time_of_day_min" to jsonNumber(clock.toDouble()),
                        "time_of_day_min_utc" to jsonNumber(minuteUTC.toDouble()),
                        "recurring" to JsonPrimitive(recurring),
                        "days" to jsonNumber(mask.toDouble()),
                        "surplus_unlock_bat_soc" to jsonNumber((lp.schedule?.surplusUnlockPct ?: 0.0) / 100),
                    ),
                ),
            )
            GoalSave.Saved
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            GoalSave.Failed(e.help)
        } catch (_: Exception) {
            GoalSave.Failed(AppWords.text("That did not go through. Try again."))
        }
        goalSave = goalSave + (lp.id to saved)
        tryLoadChargers()
    }

    public suspend fun removeGoal(lp: Loadpoint): Unit = scope.runToEnd {
        goalSave = goalSave + (lp.id to GoalSave.Saving)
        val removed = try {
            site.callBox(ApiMethod.DELETE, "/api/loadpoints/${escape(lp.id)}/schedule")
            // The DELETE confirms the removal even if the reread fails.
            val s = stamp
            val i = s?.value?.indexOfFirst { it.id == lp.id } ?: -1
            if (s != null && i >= 0) {
                stamp = s.copy(value = s.value.toMutableList().also { it[i] = it[i].copy(schedule = null, targetSocPct = null) })
            }
            GoalSave.Removed
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            GoalSave.Failed(e.help)
        } catch (_: Exception) {
            GoalSave.Failed(AppWords.text("That did not go through. Try again."))
        }
        goalSave = goalSave + (lp.id to removed)
        tryLoadChargers()
    }

    // What the view shows

    /** The household zone, from the box's hello. */
    public val zone: ZoneId get() = EVText.householdZone(site.session.box?.tz)

    public fun readiness(lp: Loadpoint): EVText.Readiness? =
        EVText.readiness(lp, level(lp), shortfallWh[lp.id], site.nowMs, zone)

    /** Swift's `outcome(level:)`. */
    public fun levelOutcome(lp: Loadpoint): EVText.Outcome? = levelStep[lp.id]?.let { EVText.outcome(it, lp) }

    /** Swift's `outcome(hold:)`. */
    public fun holdOutcome(lp: Loadpoint): EVText.Outcome? = holdStep[lp.id]?.let { EVText.outcome(it, lp) }

    /**
     * The receipt log for the last level, Swift's `receipt(level:)`:
     * `SENT ▸ ACCEPTED ▸ CONFIRMED`, each lit on its evidence.
     */
    public fun levelReceipt(lp: Loadpoint): ReceiptLog? = levelStep[lp.id]?.let { EVText.receipt(it, lp) }

    /**
     * The receipt log for the last charge command, Swift's
     * `receipt(hold:)`: `SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED`.
     */
    public fun holdReceipt(lp: Loadpoint): ReceiptLog? = holdStep[lp.id]?.let { EVText.receipt(it, lp) }

    public fun holdSending(lp: Loadpoint): Boolean = holdStep[lp.id]?.let { !it.settled } ?: false

    // From outside the app

    /** The charger the app means when a person names none: the one with a car, then the one that holds, then the first. */
    public val primary: Loadpoint? get() = primary(points)

    /**
     * The app opened because a command from outside it did not happen:
     * the reason stays on the car's receipt until the next tap.
     */
    public fun show(refusal: String) {
        val lp = primary ?: return
        clearing["hold ${lp.id}"]?.cancel()
        holdStep = holdStep + (lp.id to EVText.Step(EVText.Step.Ask.ChargeNow, acked = false, result = EVText.Step.Result.Refused(refusal)))
    }

    /**
     * Read what "Is the car ready?" needs: the chargers, and the plan's
     * shortfall when a car has a goal. False when the stream did not come
     * in time; the answer is then the last one this phone had.
     */
    public suspend fun refreshForAnswer(waitMs: Double = REMOTE_STREAM_WAIT_MS): Boolean {
        if (!streaming(waitMs) || !site.hasPassthrough) return false
        return try {
            loadChargers()
            if (points.any { it.pluggedIn && it.schedule != null && !it.manualActive }) readShortfall()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * "Is the car ready?" from what the box last said. Locked, the answer
     * is the gist alone: no level, no time and no power.
     */
    public fun answer(locked: Boolean): CarAnswer {
        val lp = primary ?: return CarAnswer(
            gist = CarAnswer.Gist.NO_CHARGER, headline = say("FTW has no charger to control."), details = emptyList(), readAtMs = readAtMs,
            loadpointId = null, holding = false, canChargeNow = false, home = activityHome,
        )
        val r = readiness(lp)
        val holds = holding(lp)
        val gist = when {
            !lp.pluggedIn -> CarAnswer.Gist.UNPLUGGED
            holds -> CarAnswer.Gist.CHARGING_NOW
            EVText.isPaused(lp) -> CarAnswer.Gist.PAUSED
            r != null -> when (r) {
                EVText.Readiness.Reached -> CarAnswer.Gist.READY
                is EVText.Readiness.OnTrack -> CarAnswer.Gist.ON_TRACK
                is EVText.Readiness.Short -> CarAnswer.Gist.SHORT
            }
            else -> CarAnswer.Gist.PLUGGED_IN
        }
        val answer = CarAnswer(
            gist = gist, headline = say(CarAnswer.gistWords[gist] ?: ""), details = emptyList(), readAtMs = readAtMs, loadpointId = lp.id,
            holding = holds, canChargeNow = lp.pluggedIn && !holds, home = activityHome,
        )
        if (locked) return answer
        val level = level(lp)
        val headline = when (gist) {
            CarAnswer.Gist.READY, CarAnswer.Gist.ON_TRACK, CarAnswer.Gist.SHORT -> EVText.readiness(r!!, level, site.nowMs, zone)
            CarAnswer.Gist.CHARGING_NOW, CarAnswer.Gist.PAUSED -> EVText.manualStatus(lp)
            else -> EVText.status(lp, zone)
        }
        val details = mutableListOf<String>()
        if (level != null) details += "${AppWords.percent(level.pct)} · ${EVText.originShort(level, zone)}"
        // A car with the cable out still has its last level, on a box that
        // keeps cars.
        val cars = cars
        if (level == null && cars != null && cars.keepsCars) {
            val car = cars.ordered.firstOrNull()
            val l = car?.let { cars.level(it) }
            if (car != null && l != null) details += "${car.shownName}: ${CarText.percent(l)} · ${CarText.origin(l, site.nowMs, zone)}"
        }
        val plan = if (!holds) EVText.plan(lp, windows[lp.id] ?: lp.planWindows, site.nowMs, zone) else null
        if (plan != null) {
            details += plan
        } else {
            val goal = EVText.nextGoal(lp, site.nowMs, zone)
            if (goal != null && gist == CarAnswer.Gist.PLUGGED_IN) details += goal
        }
        return answer.copy(headline = headline, details = details, receipt = holdOutcome(lp)?.text)
    }

    /** True once the session streams, false if it has not within [within] ms. */
    private suspend fun streaming(within: Double): Boolean {
        if (site.session.phase == SessionPhase.STREAMING) return true
        val wait = RemoteWait()
        try {
            return suspendCancellableCoroutine { cont ->
                wait.continuation = cont
                wait.token = site.observe { if (site.session.phase == SessionPhase.STREAMING) wait.settle(true) }
                wait.timer = site.scheduler.after(within) { wait.settle(false) }
            }
        } finally {
            wait.timer?.cancel()
            wait.token?.let { site.unobserve(it) }
        }
    }

    public companion object {
        /**
         * How long a read of the chargers stands when someone starts looking
         * again. The stream says when a car starts or stops drawing; this
         * covers a cable plugged in while nobody looked.
         */
        public const val READ_STANDS_MS: Double = 60_000.0
        internal const val PENDING_ASK_MS: Double = 15_000.0
        internal const val PLUG_SETTLE_MS: Double = 60_000.0
        internal const val DONE_SHOWN_MS: Double = 20_000.0

        /** How long a confirmed charge command waits for lane 0 to show it. */
        internal const val MEASURE_WAIT_MS: Double = 60_000.0

        /**
         * How long a command from outside the app waits for the stream. An
         * intent gets about 30 s in all, and the box's receipt and result can
         * take 20 of them.
         */
        public const val REMOTE_STREAM_WAIT_MS: Double = 10_000.0

        /** A charger's plan as the box pushed it. */
        internal fun plan(lp: Loadpoint, from: PlanCharger): Loadpoint {
            val gone = from.outdated && !from.pending
            val windows = if (gone) emptyList() else from.windows
            return lp.copy(
                planPending = from.pending,
                planOutdated = from.outdated,
                planWindows = windows,
                planTotalWh = if (gone) null else from.totalWh,
                planStartMs = windows.firstOrNull()?.fromMs,
                planEndMs = windows.firstOrNull()?.toMs,
                gridDeferred = from.gridDeferred,
            )
        }

        /** What would make a shortfall read out of date for one car. */
        internal fun planKey(lp: Loadpoint): String {
            val s = lp.schedule
            return "${lp.id}:${lp.socPct ?: -1.0}:${s?.socPct ?: -1.0}:${s?.timeOfDayMinUTC ?: -1}:${lp.planWindows.size}:" +
                "${(lp.planWindows.firstOrNull()?.fromMs ?: 0.0).toLong()}:${(lp.planTotalWh ?: 0.0).toLong()}"
        }

        /**
         * Adjacent charging slots fold into one window; a person asks when
         * it will charge, not when the reason changes.
         */
        internal fun chargeWindows(actions: List<JsonElement>, loadpointID: String): List<Loadpoint.Window> {
            val out = mutableListOf<Loadpoint.Window>()
            for (a in actions) {
                val start = a["slot_start_ms"]?.number ?: continue
                val len = a["slot_len_min"]?.number ?: continue
                val w = a["loadpoint_power_w"]?.get(loadpointID)?.number ?: continue
                if (!(w > 0)) continue
                val end = start + len * 60_000
                val wh = w * len / 60
                val last = out.lastOrNull()
                if (last != null && start <= last.toMs) {
                    out[out.size - 1] = last.copy(toMs = end, peakW = max(last.peakW ?: 0.0, w), energyWh = (last.energyWh ?: 0.0) + wh)
                } else {
                    out += Loadpoint.Window(fromMs = start, toMs = end, peakW = w, energyWh = wh)
                }
            }
            return out
        }

        /**
         * Whether Charge now is on for this charger, in the box's account.
         * The box ends the hold when the car is unplugged; its flag says so.
         */
        internal fun holding(lp: Loadpoint): Boolean = EVText.isHolding(lp)

        /**
         * Whether lane 0's car power is what the command asked for: drawing
         * for Charge now, still for Pause, and for Back to the plan whatever
         * the plan says for this moment.
         */
        internal fun measures(ask: EVText.Step.Ask, evW: Double, planCharges: Boolean): Boolean {
            val drawing = evW > ReceiptLog.DRAWING_W
            return when (ask) {
                EVText.Step.Ask.ChargeNow -> drawing
                EVText.Step.Ask.Pause -> !drawing
                EVText.Step.Ask.Resume -> drawing == planCharges
                is EVText.Step.Ask.Level, is EVText.Step.Ask.SurplusOnly, is EVText.Step.Ask.Boost -> false
            }
        }

        /**
         * How long until the read after the earliest time that has not
         * passed, or null when nothing runs on one.
         */
        internal fun timeUpInMs(points: List<Loadpoint>, nowMs: Double): Double? =
            points.flatMap { listOf(if (it.boostActive) it.boostExpiresAtMs else null, if (EVText.isHolding(it)) it.manual?.expiresAtMs else null) }
                .mapNotNull { end -> end?.let { it + TIME_UP_SLACK_MS - nowMs } }
                .filter { it > 0 }
                .minOrNull()

        /** Core checks a lease each control tick, so give it a few seconds. */
        internal const val TIME_UP_SLACK_MS: Double = 3_000.0

        public fun goalText(save: GoalSave): String = when (save) {
            GoalSave.Saving -> AppWords.text("Saving the goal…")
            GoalSave.Saved -> AppWords.text("Goal saved. FTW is updating the plan.")
            GoalSave.Removed -> AppWords.text("Goal removed.")
            is GoalSave.Failed -> save.help
        }

        /**
         * A charger's id as one path segment, as Foundation's
         * `urlPathAllowed` without `/` leaves it: ASCII letters, digits and
         * `!$&'()*+,-.:;=@_~` stay, every other byte of its UTF-8 is `%XX`.
         */
        internal fun escape(id: String): String {
            val out = StringBuilder()
            for (b in id.encodeToByteArray()) {
                val c = b.toInt() and 0xff
                val ch = c.toChar()
                if (c < 0x80 && (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in PATH_KEEPS)) {
                    out.append(ch)
                } else {
                    out.append('%').append(HEX[c shr 4]).append(HEX[c and 0xf])
                }
            }
            return out.toString()
        }

        private const val PATH_KEEPS = "!$&'()*+,-.:;=@_~"
        private const val HEX = "0123456789ABCDEF"

        /**
         * A number as the iPhone's `JSON` writes it: a whole number below
         * 2^53 without a fraction, which Core's integer fields need, and
         * null for one that is not finite.
         */
        internal fun jsonNumber(n: Double): JsonElement = when {
            !n.isFinite() -> JsonNull
            n.rounded() == n && abs(n) < 9_007_199_254_740_992.0 -> JsonPrimitive(n.toLong())
            else -> JsonPrimitive(n)
        }

        internal fun primary(points: List<Loadpoint>): Loadpoint? =
            points.firstOrNull { it.pluggedIn } ?: points.firstOrNull { it.manualActive } ?: points.firstOrNull()

        /**
         * FTWKit's Swedish lives in `AppWords`; these few sentences are said
         * only outside the app.
         */
        internal fun say(en: String): String = if (AppWords.language == Words.Language.SV) remoteSv[en] ?: en else en

        internal val remoteSv: Map<String, String> = mapOf(
            "FTW has no charger to control." to "FTW har ingen laddare att styra.",
            "The car is not plugged in." to "Bilen är inte inkopplad.",
            "Charge now is on." to "Ladda nu är på.",
            "Charging is paused." to "Laddningen är pausad.",
            "The car is ready." to "Bilen är klar.",
            "The car will be ready in time." to "Bilen blir klar i tid.",
            "The car will not be ready in time." to "Bilen blir inte klar i tid.",
            "The car is plugged in." to "Bilen är inkopplad.",
            "Read %@." to "Läst %@.",
            "Read %@" to "Läst %@",
            "FTW is still busy with your last command. Try again in a moment." to
                "FTW arbetar fortfarande med ditt förra kommando. Försök igen om en stund.",
            "That card was for another home. It is closed now." to "Kortet gällde ett annat hem. Det är stängt nu.",
            "FTW is busy: as many apps and browsers are watching this home as it serves. Try again when one closes." to
                "FTW är upptaget: lika många appar och webbläsare tittar på hemmet som det klarar. Försök igen när någon stänger.",
        )
    }
}

/** "Is the car ready?", answered for the assistant and its card. */
public data class CarAnswer(
    val gist: Gist,
    /** The answer in one sentence. */
    val headline: String,
    /** The level and the plan, as the car view says them. Empty when locked. */
    val details: List<String>,
    /** When the box said it, so the card can date it. */
    val readAtMs: Double?,
    val loadpointId: String?,
    /** Charge now is on: the card offers Back to the plan. */
    val holding: Boolean,
    /** A car is plugged in and not held: the card offers Charge now. */
    val canChargeNow: Boolean,
    /** The home the answer is about, for the card's Back to the plan. */
    val home: String,
    /**
     * The last command's receipt, as the car view shows it: what was sent
     * and what the box did. Null when locked or when there is none.
     */
    val receipt: String? = null,
) {
    public enum class Gist { NO_CHARGER, UNPLUGGED, CHARGING_NOW, PAUSED, READY, ON_TRACK, SHORT, PLUGGED_IN }

    /** Spoken: the answer, and its age once it is minutes old. */
    public fun spoken(nowMs: Double): String {
        val at = readAtMs
        if (at == null || nowMs - at < 5 * 60_000) return headline
        return headline + " " + LoadpointsModel.say("Read %@.").replace("%@", PowerFormat.age(nowMs - at))
    }

    /** On the card: "Read just now", "Read 12 min ago". */
    public fun readText(nowMs: Double): String? {
        val at = readAtMs ?: return null
        return LoadpointsModel.say("Read %@").replace("%@", PowerFormat.age(max(0.0, nowMs - at)))
    }

    internal companion object {
        /** What a locked phone says. */
        val gistWords: Map<Gist, String> = mapOf(
            Gist.NO_CHARGER to "FTW has no charger to control.",
            Gist.UNPLUGGED to "The car is not plugged in.",
            Gist.CHARGING_NOW to "Charge now is on.",
            Gist.PAUSED to "Charging is paused.",
            Gist.READY to "The car is ready.",
            Gist.ON_TRACK to "The car will be ready in time.",
            Gist.SHORT to "The car will not be ready in time.",
            Gist.PLUGGED_IN to "The car is plugged in.",
        )
    }
}

/**
 * One wait for the stream, settled once. The timer settles it even if the
 * model is gone, so a caller always ends.
 */
private class RemoteWait {
    var continuation: CancellableContinuation<Boolean>? = null
    var token: Int? = null
    var timer: Cancellable? = null

    fun settle(ok: Boolean) {
        val cont = continuation ?: return
        continuation = null
        timer?.cancel()
        cont.resume(ok)
    }
}
