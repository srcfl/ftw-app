package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarLevel
import energy.ftw.kit.format.CarCharge
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.format.level
import energy.ftw.kit.format.shownName
import energy.ftw.kit.protocol.PlanCharger
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.rounded
import energy.ftw.kit.support.Cancellable
import energy.ftw.shared.Haptic
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.SessionPhase
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The owner's cars, as the box keeps them (docs/cars.md in srcfl/ftw).
 *
 * A box that lists `der.car` keeps each car apart from the charger: its
 * level, its goal and its sources. The charger names the car on it, and
 * this model puts the two together: which car is on which charger, which
 * charger asks "Which car?", and each car's level when nothing is plugged
 * in. A box without `der.car` has no list; the car view draws the charger
 * as before, and this model reads nothing.
 *
 * No timer asks the box. The list is read after each hello, when the home
 * comes back on screen and the last read is over a minute old, after a
 * car command, when a read of the chargers or a pushed plan shows a car
 * that moved (plugged, named, or its level), and FTW Cloud's car class
 * moves each car's level as the box sends it.
 *
 * [scope] is the owner's: each read and command runs to its end there.
 *
 * Left out, each with the step that brings it: "Which car?" from a
 * notification's button (`perform(choice:loadpointID:session:waitMs:)`,
 * which takes `WatchShare.streaming` and gives `RemoteOutcome`: A8), and
 * the widgets' record of the cars, which `take` hands on through
 * `loadpoints.shareOutside()` (A9).
 */
public class CarsModel(
    private val site: SiteModel,
    private val loadpoints: LoadpointsModel,
    private val scope: CoroutineScope,
) : Activatable {
    /** One answer to "Which car?", from the tap to the box's answer. */
    public data class Choice(
        /** The car tapped; empty for "None of these". */
        val carId: String,
        val acked: Boolean = false,
        val result: Result? = null,
    ) {
        public sealed interface Result {
            public data object Applied : Result

            public data object Unconfirmed : Result

            public data class Refused(val reason: String) : Result

            /** The box's answer to "Which car?", felt as any command's is. */
            public val haptic: Haptic
                get() = when (this) {
                    Applied -> Haptic.SUCCESS
                    Unconfirmed -> Haptic.WARNING
                    is Refused -> Haptic.ERROR
                }
        }

        val settled: Boolean get() = result != null
    }

    /** One change to the list: add, rename, capacity, sources or remove. */
    public sealed interface Edit {
        public data object Saving : Edit

        public data object Saved : Edit

        public data object Removed : Edit

        public data class Failed(val reason: String) : Edit
    }

    /** What the receipt under "Which car?" says. Swift's `(text:, tone:)`. */
    public data class Said(val text: String, val tone: EVText.Outcome.Tone)

    /**
     * The cars as the box last listed them, and when and how that reached
     * this phone.
     */
    public var stamp: Stamped<List<Car>>? by mutableStateOf(null)
        private set
    public val cars: List<Car> get() = stamp?.value ?: emptyList()

    /** Whether the box has ever answered in this session. */
    public var loaded: Boolean by mutableStateOf(false)
        private set
    public var error: String? by mutableStateOf(null)
        private set

    /** The last level per car, from the tap to the box's answer. */
    public var levelStep: Map<String, EVText.Step> by mutableStateOf(emptyMap())
        private set

    /** A level tapped and not yet answered. */
    public var levelWanted: Map<String, Double> by mutableStateOf(emptyMap())
        private set
    public var goalSave: Map<String, LoadpointsModel.GoalSave> by mutableStateOf(emptyMap())
        private set

    /** The last "Only spare solar" per car, from the tap to the box's answer. */
    public var surplusStep: Map<String, EVText.Step> by mutableStateOf(emptyMap())
        private set

    /** The last "Which car?" answer per charger. */
    public var choice: Map<String, Choice> by mutableStateOf(emptyMap())
        private set

    /**
     * The last change to the list per car; [NEW_CAR_KEY] while a car is
     * being added.
     */
    public var edit: Map<String, Edit> by mutableStateOf(emptyMap())
        private set

    private var ask: LiveAsk? = null
    private var active = 0L

    /** The read on the wire, which a second caller waits for rather than asking twice. */
    private var reading: CompletableDeferred<Unit>? = null
    private var token = 0L
    private val levelSending = mutableSetOf<String>()
    private val clearing = mutableMapOf<String, Cancellable>()

    /** Bumped each time the session starts streaming: the list is read after each hello. */
    private var hellos = 0L
    private var wasStreaming = false

    /**
     * Bumped when a read of the chargers or a pushed plan shows a car that
     * moved: a reason to read the list once.
     */
    private var news = 0L

    /** What the chargers last said about their cars, so the same again is no news. */
    private var chargerSeen: List<String> = emptyList()
    private var planSeen: List<String> = emptyList()

    /** FTW Cloud's cars as last taken, so they are taken once. */
    private var cloudTaken: Stamped<List<Car>>? = null

    private class Adding(val id: String, val asked: List<Pair<String, Cbor>>)

    /** The add the box has not confirmed, and its id. */
    private var adding: Adding? = null

    /** The cars the cloud table lacked when hello was last asked for again. */
    private var askedTableFor: List<String> = emptyList()

    init {
        // A cold start paints the cars as last read, from the sealed home
        // file, before the box has answered.
        site.kept?.cars?.let { stamp = it.cached }
        site.keep { home ->
            val stamp = stamp ?: return@keep home
            home.copy(cars = stamp)
        }
        site.observe {
            noticeHello()
            takeCloud()
        }
        loadpoints.cars = this
    }

    // What the box offers

    /**
     * The box keeps cars apart from chargers. Before hello this is what the
     * box said last time, from the home file.
     */
    public val keepsCars: Boolean get() = Contract.CAP_DER_CAR in site.session.caps

    /** This phone may keep the owner's list: add, rename, remove. */
    public val canEdit: Boolean
        get() = site.canConfigure && Contract.SCOPE_CARS_WRITE in site.session.scopes && site.heardFromBox

    /**
     * This phone may set a car's goal and level and say which car is on a
     * charger.
     */
    public val canControl: Boolean get() = site.canConfigure && site.heardFromBox

    // Reading

    override fun activate() {
        active += 1
        if (ask == null) {
            ask = LiveAsk(site, scope, ReadOrder.LOADPOINTS, READ_STANDS_MS, want = {
                if (active > 0 && keepsCars && site.documentVisible && site.hasPassthrough) "cars $hellos $news" else null
            }, ask = { load() })
        }
        ask?.evaluate()
    }

    override fun deactivate() {
        active = max(0L, active - 1)
        ask?.evaluate()
    }

    private fun noticeHello() {
        val streaming = site.session.phase == SessionPhase.STREAMING
        val was = wasStreaming
        wasStreaming = streaming
        if (!streaming || was) return
        hellos += 1
        ask?.evaluate()
    }

    /**
     * Read the list now. Two reads at once are one. It runs in the owner's
     * scope, as the iPhone starts its own task for it.
     */
    public suspend fun load() {
        val read = reading ?: CompletableDeferred<Unit>().also { done ->
            reading = done
            scope.launch(currentCoroutineContext()[ReadOrder] ?: EmptyCoroutineContext, start = CoroutineStart.UNDISPATCHED) {
                try {
                    readCars()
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

    private suspend fun readCars() {
        token += 1
        val mine = token
        val wire = try {
            site.callBox(ApiMethod.GET, "/api/cars")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine != token) return
            error = if (e is BoxApiError && cars.isEmpty()) e.help else AppWords.text("Not up to date — your box is out of reach")
            throw e
        }
        if (mine != token) return
        val list = (wire?.get("cars")?.array ?: emptyList()).mapNotNull(Car::fromJson)
        takeList(Stamped(list, site.scheduler.nowMs, StampOrigin.RELAY))
        if (!loaded) loaded = true
        if (error != null) error = null
    }

    /** Swift's `take(_:)`; Kotlin cannot overload it beside `take(cloud:)`. */
    private fun takeList(next: Stamped<List<Car>>) {
        val taken = Stamped.taking(next, stamp) ?: return
        stamp = taken
        site.shareCarNames(taken.value)
        refreshCloudTable()
    }

    /**
     * FTW Cloud names a car by an opaque id the box gives in hello. A car
     * the table lacks, one added here or on the box page, gets no cloud
     * level and no "Which car?" button until the table is asked for again:
     * once per set of missing cars.
     */
    private fun refreshCloudTable() {
        if (!keepsCars) return
        val table = site.session.cloud?.cars ?: return
        val known = table.values.toSet()
        val missing = cars.map { it.id }.filter { it !in known }
        if (missing.isEmpty() || missing == askedTableFor) return
        askedTableFor = missing
        site.refreshHello()
    }

    // From outside the app

    /**
     * A read of the chargers landed. A car that moved (plugged in, named,
     * asked about, or its level) is a reason to read the list once, so the
     * car view and the widgets show the car's own level.
     */
    internal fun chargersRead(points: List<Loadpoint>) {
        if (!keepsCars) return
        val seen = points.map { lp ->
            "${lp.id} ${lp.pluggedIn} ${lp.chargerCar?.carId ?: "-"} ${lp.chargerCar?.identifiedBy ?: "-"} ${lp.socPct ?: -1.0} ${lp.socSource}"
        }
        val before = chargerSeen
        chargerSeen = seen
        // The first read after a hello is news only for a car the list does
        // not have; the hello reads the list anyway.
        val unknown = loaded && points.any { lp -> car(on = lp) == null && !(lp.chargerCar?.carId ?: "").isEmpty() }
        if (!(unknown || (before.isNotEmpty() && seen != before))) return
        news += 1
        ask?.evaluate()
    }

    /**
     * A pushed plan names each charger's car. A car this phone has not
     * read, or a charger whose car changed, is read once.
     */
    internal fun planTaken(chargers: List<PlanCharger>) {
        if (!keepsCars) return
        val seen = chargers.map { "${it.id} ${it.carId ?: "-"}" }
        val before = planSeen
        planSeen = seen
        val unknown = chargers.any { c -> c.carId?.let { id -> cars.none { it.id == id } } ?: false }
        if (!(unknown || (seen != before && before.isNotEmpty()))) return
        news += 1
        ask?.evaluate()
    }

    /**
     * FTW Cloud's car class: each car's level and goal as the box sent
     * them, under ids the phone maps from the table the box gave over
     * Noise. Taken when newer than the box's last answer here.
     */
    private fun takeCloud() {
        val cloud = site.cloudCarList ?: return
        take(cloud = cloud)
    }

    internal fun take(cloud: Stamped<List<Car>>) {
        if (!keepsCars || cloud == cloudTaken) return
        cloudTaken = cloud
        val stamp = stamp ?: return
        if (!(stamp.fromCache || stamp.asOfMs < cloud.asOfMs)) return
        val byId = LinkedHashMap<String, Car>()
        for (c in cloud.value) byId.putIfAbsent(c.id, c)
        val shift = (cloud.asOfMs - stamp.asOfMs) / 1000
        val next = stamp.value.map { car ->
            val c = byId[car.id] ?: return@map car.copy(socAgeS = car.socAgeS?.let { it + shift })
            car.copy(
                socPermille = c.socPermille, socSource = c.socSource, socAgeS = c.socAgeS, energySinceWh = c.energySinceWh,
                socEstimate = c.socEstimate, chargeLimitPermille = c.chargeLimitPermille, goal = c.goal, surplusOnly = c.surplusOnly,
            )
        }
        takeList(Stamped(next, cloud.asOfMs, StampOrigin.CLOUD))
    }

    // What the screens read

    public val readAtMs: Double? get() = stamp?.asOfMs

    /** The clock the screens date levels by, ticking by the minute. */
    public val minuteMs: Double get() = site.minuteMs

    /** The household zone, from the box's hello. */
    public val zone: ZoneId get() = loadpoints.zone

    /**
     * When the list is out of date, what to say: the box's last word and
     * when, or why there is none now. Null while it stands.
     */
    public val staleNote: String?
        get() {
            if (!stale) return null
            val error = error
            if (error != null && !fromCache) return error
            val at = readAtMs ?: return AppWords.text("Waiting for your box.")
            return AppWords.format("Last known %@.", AppWords.clock(at, zone))
        }
    public val fromCache: Boolean get() = stamp?.fromCache ?: false

    public fun car(id: String?): Car? {
        if (id.isNullOrEmpty()) return null
        return cars.firstOrNull { it.id == id }
    }

    /** The charger a car is plugged into, as the chargers last said. */
    public fun charger(of: Car): Loadpoint? = loadpoints.points.firstOrNull { it.pluggedIn && it.chargerCar?.carId == of.id }

    /** The car on a charger, when the box knows which. */
    public fun car(on: Loadpoint): Car? {
        if (!on.pluggedIn) return null
        return car(on.chargerCar?.carId)
    }

    /**
     * The cars in the order the screens show them: each on a charger
     * first, then the rest as the box lists them.
     */
    public val ordered: List<Car>
        get() {
            val on = cars.filter { charger(of = it) != null }
            return on + cars.filter { charger(of = it) == null }
        }

    /**
     * The chargers that ask "Which car?": a car is plugged in, the box
     * waits for a tap, and it named the cars a tap may pick.
     */
    public val asking: List<Loadpoint>
        get() = loadpoints.points.filter { it.pluggedIn && it.chargerCar?.asking == true && !(it.chargerCar?.session?.isEmpty() ?: true) }

    /**
     * The cars a tap may pick on a charger that asks, by name, in the
     * box's order. A car this phone has not read yet is left out until the
     * list is read.
     */
    public fun choices(lp: Loadpoint): List<Car> = (lp.chargerCar?.choose ?: emptyList()).mapNotNull { car(it) }

    /**
     * The plugged-in chargers with a car the box cannot name and no longer
     * asks about: a visitor's.
     */
    public val visitors: List<Loadpoint> get() = loadpoints.points.filter { unnamed(it) && it.chargerCar?.asking != true }

    /**
     * The car whose level stands beside the car's power: the one on a
     * charger, else the first. Null while a plugged-in car is one the box
     * cannot name, so a visitor never shows another car's level.
     */
    public val shownCar: Car?
        get() {
            val plugged = loadpoints.points.firstOrNull { it.pluggedIn }
            if (plugged != null) return car(on = plugged)
            return ordered.firstOrNull()
        }

    /**
     * A plugged-in charger whose car the box cannot name: a visitor's, or
     * one it still asks about.
     */
    public fun unnamed(lp: Loadpoint): Boolean = lp.pluggedIn && (lp.chargerCar?.carId ?: "").isEmpty()

    /**
     * The car's level, dated from when the box said it. A level tapped and
     * confirmed shows at once from the box's answer.
     */
    public fun level(car: Car): CarLevel? = car.level(answeredAtMs = readAtMs ?: site.nowMs)

    /**
     * Nobody has said how full this car is: it is on a charger, it has not
     * reported a level for this plug-in, and the box plans from its guess.
     */
    public fun needsLevel(car: Car): Boolean = charger(of = car) != null && (level(car)?.guessed ?: true)

    /**
     * The car to ask about over the home, once per plug-in: one no source
     * on the box reads, so nothing but a person can say its level. A car
     * with a source may still report by itself; the car's page alone asks
     * for it. Null once the plug-in is among those [asked], and while what
     * this phone knows is not the box's word from this session.
     */
    public fun levelAsk(asked: String): LevelAsk? {
        if (!keepsCars || !canControl || stale || loadpoints.fromCache) return null
        val done = asked.split(",")
        for (lp in loadpoints.points) {
            val car = car(on = lp) ?: continue
            val session = lp.chargerCar?.session
            if (car.sources.isNotEmpty() || !needsLevel(car) || car.id in levelSending || session.isNullOrEmpty() || session in done) continue
            return LevelAsk(session, car.id)
        }
        return null
    }

    /** A plug-in whose car's level is asked for. */
    public data class LevelAsk(val session: String, val carId: String) {
        /** The plug-ins asked about, with this one last; the newest eight. */
        public fun addedTo(asked: String): String =
            (asked.split(",").filter { it.isNotEmpty() && it != session } + session).takeLast(8).joinToString(",")
    }

    /** The chip to show as chosen: the tap on its way, else the level. */
    public fun chosenLevel(car: Car): Double? = levelWanted[car.id] ?: level(car)?.pct

    /** Out of date: from the cache, the read failed, or the stream stopped. */
    public val stale: Boolean get() = fromCache || error != null || site.session.phase != SessionPhase.STREAMING

    // Which car?

    /**
     * One tap names the car on a charger, or none of them for a visitor.
     * The tap names the plug-in, so the box refuses it once the car has
     * left.
     */
    public suspend fun choose(lp: Loadpoint, carId: String?, cmdId: String? = null): Unit = scope.runToEnd choose@{
        val session = lp.chargerCar?.session
        if (session.isNullOrEmpty()) return@choose
        val step = choice[lp.id]
        if (step != null && !step.settled) return@choose
        val id = lp.id
        val want = carId ?: ""
        clearing["choice $id"]?.cancel()
        choice = choice + (id to Choice(want))
        val result: Choice.Result = try {
            val r = site.core.command(
                Contract.OP_SESSION_CAR_SET,
                listOf("id" to Cbor.Text(id), "session" to Cbor.Text(session), "car_id" to Cbor.Text(want)),
                onAck = {
                    val now = choice[id]
                    if (now != null && now.carId == want) choice = choice + (id to now.copy(acked = true))
                },
                cmdId = cmdId,
            )
            val outcome = when (r.state) {
                CmdResult.State.APPLIED -> Choice.Result.Applied
                CmdResult.State.UNCONFIRMED -> Choice.Result.Unconfirmed
                CmdResult.State.SUPERSEDED, CmdResult.State.REJECTED, CmdResult.State.EXPIRED -> Choice.Result.Refused(CarText.refusal(r))
            }
            val held = r.charger
            if (r.state == CmdResult.State.APPLIED && held != null) loadpoints.takeChargerCar(id, held)
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Choice.Result.Refused(EVText.failure(e))
        }
        val now = choice[id]
        if (now == null || now.carId != want) return@choose
        choice = choice + (id to now.copy(acked = true, result = result))
        if (result == Choice.Result.Applied) fadeLater("choice $id") { choice = choice - id }
        // The box planned again for the car it now has; read what it says.
        tryRun { loadpoints.loadChargers() }
        tryRun { load() }
    }

    /** What the receipt under "Which car?" says. */
    public fun choiceText(c: Choice): Said = when (val result = c.result) {
        null -> Said(CarWords.text(if (c.acked) "FTW received your choice." else "Sending your choice…"), EVText.Outcome.Tone.WORKING)
        Choice.Result.Applied -> if (c.carId.isEmpty()) {
            Said(CarWords.text("FTW now charges it as a visitor's car."), EVText.Outcome.Tone.DONE)
        } else {
            Said(CarWords.format("FTW now plans for %@.", car(c.carId)?.shownName ?: CarWords.text("Car")), EVText.Outcome.Tone.DONE)
        }
        Choice.Result.Unconfirmed -> Said(AppWords.text("FTW received it but has not confirmed the result yet."), EVText.Outcome.Tone.WARNING)
        is Choice.Result.Refused -> Said(result.reason, EVText.Outcome.Tone.FAILED)
    }

    /** The same answer in the three marks the watch shows. */
    public fun choiceOutcome(c: Choice): EVText.Outcome {
        val said = choiceText(c)
        val (received, done) = when (c.result) {
            null -> if (c.acked) EVText.Outcome.Mark.DONE to EVText.Outcome.Mark.ACTIVE else EVText.Outcome.Mark.ACTIVE to EVText.Outcome.Mark.WAITING
            Choice.Result.Applied -> EVText.Outcome.Mark.DONE to EVText.Outcome.Mark.DONE
            Choice.Result.Unconfirmed -> EVText.Outcome.Mark.DONE to EVText.Outcome.Mark.WAITING
            is Choice.Result.Refused -> (if (c.acked) EVText.Outcome.Mark.DONE else EVText.Outcome.Mark.FAILED) to EVText.Outcome.Mark.FAILED
        }
        return EVText.Outcome(sent = EVText.Outcome.Mark.DONE, received = received, done = done, text = said.text, tone = said.tone)
    }

    public fun choiceReceipt(c: Choice): ReceiptLog {
        val r = ReceiptLog(accepted = c.acked, slots = listOf(ReceiptLog.Slot.SENT, ReceiptLog.Slot.ACCEPTED, ReceiptLog.Slot.CONFIRMED))
        return when (val result = c.result) {
            Choice.Result.Applied -> r.copy(confirmed = true)
            is Choice.Result.Refused -> r.copy(refused = result.reason)
            Choice.Result.Unconfirmed, null -> r
        }
    }

    // The level

    /**
     * The level a person tapped, as the car's own (`car.soc.set`). Taps made
     * while one is on its way fold into the next send.
     */
    public suspend fun setLevel(car: Car, pct: Double): Unit = scope.runToEnd setLevel@{
        val id = car.id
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
                follow(id, EVText.Step.Ask.Level(want), Contract.OP_CAR_SOC_SET, listOf("id" to Cbor.Text(id), "soc" to Cbor.number(want / 100)))
                if (levelWanted[id] == want) {
                    tryRun { load() }
                    if (levelWanted[id] == want) levelWanted = levelWanted - id
                }
            }
        } finally {
            levelSending -= id
        }
    }

    /** Swift's `receipt(level:)`. */
    public fun levelReceipt(car: Car): ReceiptLog? = levelStep[car.id]?.let { EVText.receipt(it, null) }

    /** Swift's `outcome(level:)`. */
    public fun levelOutcome(car: Car): EVText.Outcome? = levelStep[car.id]?.let { EVText.outcome(it, null) }

    /** Where a command's steps are written. Swift passes the key path. */
    private enum class Steps(val tag: String) {
        LEVEL("level"),
        SURPLUS("surplus"),
    }

    private fun steps(into: Steps): Map<String, EVText.Step> = if (into == Steps.LEVEL) levelStep else surplusStep

    private fun setStep(into: Steps, id: String, step: EVText.Step?) {
        val now = steps(into)
        val next = if (step == null) now - id else now + (id to step)
        if (into == Steps.LEVEL) levelStep = next else surplusStep = next
    }

    private suspend fun follow(id: String, ask: EVText.Step.Ask, op: String, args: List<Pair<String, Cbor>>, into: Steps = Steps.LEVEL) {
        val key = "${into.tag} $id"
        clearing[key]?.cancel()
        setStep(into, id, EVText.Step(ask))
        val result: EVText.Step.Result = try {
            val r = site.core.command(op, args, onAck = {
                val now = steps(into)[id]
                if (now != null && now.ask == ask) setStep(into, id, now.copy(acked = true))
            })
            val outcome = when (r.state) {
                CmdResult.State.APPLIED -> EVText.Step.Result.Applied(r.observedValue)
                CmdResult.State.SUPERSEDED -> EVText.Step.Result.Superseded(r.observedValue)
                CmdResult.State.UNCONFIRMED -> EVText.Step.Result.Unconfirmed(if (r.errorCode == null) null else CarText.refusal(r))
                CmdResult.State.REJECTED, CmdResult.State.EXPIRED -> EVText.Step.Result.Refused(CarText.refusal(r))
            }
            r.car?.let { patch(it) }
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EVText.Step.Result.Refused(EVText.failure(e))
        }
        val now = steps(into)[id] ?: return
        if (now.ask != ask) return
        setStep(into, id, now.copy(acked = true, result = result))
        if (result is EVText.Step.Result.Applied) {
            fadeLater(key) {
                // Swift clears whatever step stands then, as here.
                setStep(into, id, null)
            }
        }
    }

    // Only spare solar

    /**
     * "Only spare solar": the car charges only from solar the home does
     * not use, wherever it is plugged in. The car's own choice
     * (`car.goal.set` with `surplus_only` alone), so it leaves the goal as
     * it is, and a car that is away keeps it for its next plug-in.
     */
    public suspend fun setSurplusOnly(car: Car, on: Boolean): Unit = scope.runToEnd set@{
        if (surplusSending(car)) return@set
        follow(car.id, EVText.Step.Ask.SurplusOnly(on), Contract.OP_CAR_GOAL_SET, listOf("id" to Cbor.Text(car.id), "surplus_only" to Cbor.Bool(on)), Steps.SURPLUS)
        // The box planned again for the choice; the charger says so too.
        tryRun { loadpoints.loadChargers() }
    }

    /** The switch as shown: the choice on its way, else the box's. */
    public fun surplusOnly(car: Car): Boolean {
        val step = surplusStep[car.id]
        val ask = step?.ask
        if (step != null && !step.settled && ask is EVText.Step.Ask.SurplusOnly) return ask.on
        return car.surplusOnly
    }

    public fun surplusSending(car: Car): Boolean = surplusStep[car.id]?.let { !it.settled } ?: false

    /** Swift's `receipt(surplus:)`. */
    public fun surplusReceipt(car: Car): ReceiptLog? = surplusStep[car.id]?.let { EVText.receipt(it, null) }

    /** Swift's `outcome(surplus:)`. */
    public fun surplusOutcome(car: Car): EVText.Outcome? = surplusStep[car.id]?.let { EVText.outcome(it, null) }

    /**
     * A car as a `cmd.result` gave it, in brief: its level, goal and
     * surplus choice now. The rest stays as last read.
     */
    private fun patch(brief: Car) {
        val s = stamp ?: return
        val i = s.value.indexOfFirst { it.id == brief.id }
        if (i < 0) return
        val now = site.scheduler.nowMs
        val shift = (now - s.asOfMs) / 1000
        val value = s.value.mapIndexed { j, car ->
            if (j != i) return@mapIndexed car.copy(socAgeS = car.socAgeS?.let { it + shift })
            car.copy(
                socPermille = brief.socPermille, socSource = brief.socSource, socAgeS = brief.socAgeS, energySinceWh = brief.energySinceWh,
                socEstimate = brief.socEstimate, chargeLimitPermille = brief.chargeLimitPermille ?: car.chargeLimitPermille,
                goal = brief.goal, surplusOnly = brief.surplusOnly,
            )
        }
        stamp = Stamped(value, now, StampOrigin.RELAY)
    }

    // The goal

    /**
     * One goal per car (`car.goal.set`), used wherever it is plugged in.
     * [recurring] false is once; every day is all seven days. The goal is
     * replaced whole, so "to the car's own limit" goes with it each time.
     */
    public suspend fun saveGoal(car: Car, socPct: Double, clock: Int, recurring: Boolean, days: Int, finishAtLimit: Boolean = false): Unit =
        scope.runToEnd save@{
            if (clock !in 0 until 1440) {
                goalSave = goalSave + (car.id to LoadpointsModel.GoalSave.Failed(AppWords.text("Choose a valid ready time.")))
                return@save
            }
            if (socPct !in 10.0..100.0) {
                goalSave = goalSave + (car.id to LoadpointsModel.GoalSave.Failed(AppWords.text("Choose a charge target from 10 to 100 %.")))
                return@save
            }
            if (recurring && days and 0x7F == 0) {
                goalSave = goalSave + (car.id to LoadpointsModel.GoalSave.Failed(AppWords.text("Choose at least one day.")))
                return@save
            }
            goalOp(
                car,
                listOf(
                    "target" to Cbor.number(socPct / 100), "ready_by_min" to Cbor.int(clock), "days" to Cbor.int(goalDays(recurring, days)),
                    "finish_at_limit" to Cbor.Bool(finishAtLimit),
                ),
                removing = false,
            )
        }

    public suspend fun removeGoal(car: Car): Unit = scope.runToEnd { goalOp(car, listOf("clear" to Cbor.Bool(true)), removing = true) }

    private suspend fun goalOp(car: Car, args: List<Pair<String, Cbor>>, removing: Boolean) {
        goalSave = goalSave + (car.id to LoadpointsModel.GoalSave.Saving)
        val saved = try {
            val r = site.core.command(Contract.OP_CAR_GOAL_SET, listOf("id" to Cbor.Text(car.id)) + args)
            when (r.state) {
                CmdResult.State.APPLIED -> {
                    r.car?.let { patch(it) }
                    if (removing) LoadpointsModel.GoalSave.Removed else LoadpointsModel.GoalSave.Saved
                }
                CmdResult.State.UNCONFIRMED -> LoadpointsModel.GoalSave.Failed(AppWords.text("FTW received it but has not confirmed the result yet."))
                CmdResult.State.SUPERSEDED, CmdResult.State.REJECTED, CmdResult.State.EXPIRED -> LoadpointsModel.GoalSave.Failed(CarText.refusal(r))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoadpointsModel.GoalSave.Failed(EVText.failure(e))
        }
        goalSave = goalSave + (car.id to saved)
        tryRun { load() }
    }

    // The list

    /**
     * Add a car with the id this phone mints. The same add after one the
     * box did not confirm keeps the id, so it updates that car rather than
     * adding a second. Another car gets its own.
     */
    public suspend fun add(name: String, capacityWh: Double, charge: CarCharge = CarCharge.unset): Unit = scope.runToEnd {
        val args = mutableListOf<Pair<String, Cbor>>("name" to Cbor.Text(name.trim()))
        if (capacityWh > 0) args += "capacity_wh" to Cbor.int(capacityWh.rounded().toLong())
        if (charge != CarCharge.unset) args += chargeArgs(charge)
        val id = adding?.takeIf { it.asked == args }?.id ?: Car.mintId()
        adding = Adding(id, args)
        listOp(NEW_CAR_KEY, Contract.OP_CAR_ADD, listOf("id" to Cbor.Text(id)) + args, removing = false)
    }

    /** Change what the box knows about a car: what is null stays. */
    public suspend fun update(
        car: Car,
        name: String? = null,
        capacityWh: Double? = null,
        charge: CarCharge? = null,
        sources: List<String>? = null,
    ): Unit = scope.runToEnd up@{
        val args = mutableListOf<Pair<String, Cbor>>("id" to Cbor.Text(car.id))
        if (name != null) args += "name" to Cbor.Text(name.trim())
        // Swift's max(0, x) keeps 0 for a NaN, as `x >= 0 ? x : 0`.
        if (capacityWh != null) args += "capacity_wh" to Cbor.int((if (capacityWh >= 0) capacityWh else 0.0).rounded().toLong())
        if (charge != null) args += chargeArgs(charge)
        if (sources != null) args += "sources" to Cbor.Array(sources.map { Cbor.Text(it) })
        if (args.size <= 1) return@up
        listOp(car.id, Contract.OP_CAR_UPDATE, args, removing = false)
    }

    private fun chargeArgs(charge: CarCharge): List<Pair<String, Cbor>> =
        listOf("max_w" to Cbor.int(charge.maxW.toLong()), "phases" to Cbor.int(charge.phases.toLong()))

    /**
     * Remove a car. The box keeps its id as removed, and a session on it
     * becomes a visitor's.
     */
    public suspend fun remove(car: Car): Unit = scope.runToEnd {
        listOp(car.id, Contract.OP_CAR_REMOVE, listOf("id" to Cbor.Text(car.id)), removing = true)
    }

    private suspend fun listOp(key: String, op: String, args: List<Pair<String, Cbor>>, removing: Boolean) {
        clearing["edit $key"]?.cancel()
        edit = edit + (key to Edit.Saving)
        try {
            val r = site.core.command(op, args)
            when (r.state) {
                CmdResult.State.APPLIED -> {
                    edit = edit + (key to if (removing) Edit.Removed else Edit.Saved)
                    if (key == NEW_CAR_KEY) adding = null
                    val s = stamp
                    if (removing && s != null) stamp = s.copy(value = s.value.filter { it.id != key })
                    fadeLater("edit $key") { edit = edit - key }
                }
                CmdResult.State.UNCONFIRMED -> edit = edit + (key to Edit.Failed(AppWords.text("FTW received it but has not confirmed the result yet.")))
                CmdResult.State.SUPERSEDED, CmdResult.State.REJECTED, CmdResult.State.EXPIRED -> edit = edit + (key to Edit.Failed(CarText.refusal(r)))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            edit = edit + (key to Edit.Failed(EVText.failure(e)))
        }
        tryRun { load() }
        if (removing) tryRun { loadpoints.loadChargers() }
    }

    /**
     * The level sources this box could bind to a car: each source the car
     * has, then each driver the box reports that no other car has and that
     * is not a charger.
     */
    public fun sourceChoices(car: Car): List<String> {
        val taken = cars.filter { it.id != car.id }.flatMap { it.sources }.toSet() + loadpoints.points.mapNotNull { it.driverName }
        val others = site.session.sources.keys.filter { it !in taken && it !in car.sources }.sorted()
        return car.sources + others
    }

    // Shared

    /** `try? await …`: what it did is on screen either way. */
    private suspend fun tryRun(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun fadeLater(key: String, clear: () -> Unit) {
        clearing[key]?.cancel()
        clearing[key] = site.scheduler.after(LoadpointsModel.DONE_SHOWN_MS) { clear() }
    }

    public companion object {
        public const val NEW_CAR_KEY: String = "new"

        /**
         * How long a read of the list stands when the home comes back on
         * screen. A car that is not plugged in changes only when its own
         * source reads it.
         */
        internal const val READ_STANDS_MS: Double = 60_000.0

        /** A goal's days on the wire: 0 once, 127 every day, else the mask. */
        internal fun goalDays(recurring: Boolean, days: Int): Int {
            if (!recurring) return 0
            val m = days and 0x7F
            return if (m == 0) Car.Goal.EVERY_DAY else m
        }

        /**
         * The goal as the car view's sentences read it: the car's goal in a
         * charger's schedule, on the household clock.
         */
        public fun schedule(goal: Car.Goal, nowMs: Double, zone: ZoneId): Loadpoint.Schedule {
            val at = Instant.ofEpochMilli(floor(nowMs).toLong())
            val everyDay = goal.days and 0x7F == 0x7F
            return Loadpoint.Schedule(
                socPct = (goal.targetPermille.toDouble() / 10).rounded(),
                timeOfDayMinUTC = EVText.minuteUTC(goal.readyByMin, at, zone),
                clockMin = goal.readyByMin,
                surplusUnlockPct = 0.0,
                recurring = goal.days != 0,
                days = if (everyDay) 0 else goal.days and 0x7F,
                finishAtVehicleLimit = goal.finishAtLimit,
            )
        }

        public fun editText(e: Edit): String = when (e) {
            Edit.Saving -> CarWords.text("Saving…")
            Edit.Saved -> CarWords.text("Saved.")
            Edit.Removed -> CarWords.text("Removed.")
            is Edit.Failed -> e.reason
        }
    }
}
