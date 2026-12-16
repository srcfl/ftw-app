package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * What the device setup asks the box. A home answers through the box's own
 * API ([callBox], which runs the step-up when the box asks for it); a test
 * answers by itself.
 */
public fun interface DeviceSetupBox {
    public suspend fun call(method: ApiMethod, path: String, body: JsonElement?): JsonElement?
}

/** A home as the device setup's box: the iPhone's `extension SiteModel: DeviceSetupBox`. */
public fun SiteModel.asDeviceSetupBox(): DeviceSetupBox = DeviceSetupBox { method, path, body -> callBox(method, path, body = body) }

/**
 * The last step of a new box's first minute: the box looks for devices on
 * the home's network, and the owner adds the ones it recognises, one at a
 * time: Add, Add, Done. Proposed, with Bluetooth setup.
 *
 * The box does the work (srcfl/ftw, `/api/discovery`): it scans, names what
 * a driver recognises and hands over the driver block it would save. The
 * phone reads that block back to the box to try it (`/api/drivers/test`),
 * shows what it read, and adds it (`/api/devices/add`). The phone knows
 * nothing of drivers.
 *
 * [start] runs in its caller's scope and ends with it, as the iPhone's
 * look ends with the screen's `.task`. [add] runs to its end in [scope],
 * the owner's, as the iPhone's `Task` does, so a screen that closes
 * mid-add leaves the device added and nothing waiting. [tick] is the wait
 * between two asks, on the home's [Scheduler] in the app; a test passes
 * one that does not wait.
 */
public class DeviceSetupModel(
    private val box: DeviceSetupBox,
    private val scope: CoroutineScope,
    private val tick: suspend () -> Unit,
    /** The phone's country in English, for [plan]. */
    country: String = "",
) {
    /** A home's device setup: its box, its owner's scope, and a tick of [LOOK_TICK_MS] on its clock. */
    public constructor(site: SiteModel, country: String) : this(site.asDeviceSetupBox(), site.scope, { site.scheduler.pause(LOOK_TICK_MS) }, country)

    public enum class Phase {
        /** Asking the box to look. */
        STARTING,

        /** The box is looking; a minute or so. */
        LOOKING,

        /** One device on offer: [current]. */
        OFFERING,

        /** Trying the device on offer before it is added. */
        TRYING,

        /** Adding it. */
        ADDING,

        /** Leaving it out. */
        SKIPPING,

        /** Nothing more to offer. */
        DONE,

        /** The box could not look, with [message] saying why. */
        FAILED,
    }

    /** A device the box recognised. */
    public data class Offer(
        val id: String,
        val name: String,
        val maker: String?,
        val model: String?,
        val address: String,
        /** What it reads: meter, pv, battery, ev... */
        val reads: List<String>,
        /** The name it is set up under already, when it is. */
        val configured: String?,
        internal val driver: JsonElement,
    ) {
        /** It can measure the whole home: a meter. */
        public val canMeasureHome: Boolean get() = "meter" in reads
    }

    /** How an offer ended. */
    public sealed interface Outcome {
        public data class Added(val reading: String?) : Outcome

        public data object Skipped : Outcome
    }

    public var phase: Phase by mutableStateOf(Phase.STARTING)
        private set

    /** The devices to add, in the order the box found them. */
    public var offers: List<Offer> by mutableStateOf(emptyList())
        private set
    public var index: Int by mutableIntStateOf(0)
        private set
    public var outcomes: Map<String, Outcome> by mutableStateOf(emptyMap())
        private set

    /** Devices set up before this look, which are not offered again. */
    public var alreadySetUp: List<Offer> by mutableStateOf(emptyList())
        private set

    /**
     * Devices with a Modbus port nobody recognised: the box's page can set
     * them up by hand.
     */
    public var unrecognised: Int by mutableIntStateOf(0)
        private set

    /** What follows the devices: turning on the plan, where there is one to turn on. */
    public val plan: PlanSetupModel = PlanSetupModel(box, scope, tick, country)

    /** The home has a device that measures it whole. */
    public var homeMeasured: Boolean by mutableStateOf(false)
        private set

    /**
     * The device on offer measures the whole home: on for the first meter
     * while the home has none.
     */
    public var measuresHome: Boolean by mutableStateOf(false)

    /** What went wrong, in a sentence. */
    public var message: String? by mutableStateOf(null)
        private set

    /** What the device on offer read when it was tried. */
    public var reading: String? by mutableStateOf(null)
        private set

    public val current: Offer? get() = offers.getOrNull(index)

    /** The offers added, in order. */
    public val added: List<Offer> get() = offers.filter { outcomes[it.id] is Outcome.Added }

    /** The end, with devices found and every one left out by the owner. */
    public val leftAllOut: Boolean
        get() = phase == Phase.DONE && offers.isNotEmpty() && added.isEmpty() && alreadySetUp.isEmpty()

    /**
     * Asks the box to look, and waits for what it finds. Right after
     * pairing the link to the box may still be coming up: a box that does
     * not answer yet is asked again for a while.
     */
    public suspend fun start() {
        try {
            look()
        } catch (e: CancellationException) {
            // Android's own: a rotation ends the screen, and its look with
            // it. The next screen then starts over rather than wait on a
            // look that no longer runs, as PairModel.restore has a pairing.
            if (phase == Phase.STARTING || phase == Phase.LOOKING) phase = Phase.STARTING
            throw e
        }
    }

    private suspend fun look() {
        phase = Phase.STARTING
        message = null
        var tries = 0
        while (true) {
            try {
                box.call(ApiMethod.POST, "/api/discovery", null)
                break
            } catch (e: Exception) {
                leaveIfCancelled()
                if (e !is BoxApiError || !passing(e) || tries >= START_TRIES) {
                    fail(e, unknown = NodeWords.text("Your box can't look for devices yet. You can set them up on the box's page."))
                    return
                }
                tries += 1
                tick()
                leaveIfCancelled()
                if (phase != Phase.STARTING) return
            }
        }
        phase = Phase.LOOKING
        for (ask in 0 until LOOK_TICKS) {
            tick()
            leaveIfCancelled()
            if (phase != Phase.LOOKING) return
            val look = try {
                box.call(ApiMethod.GET, "/api/discovery", null)
            } catch (_: Exception) {
                leaveIfCancelled()
                // A box that drops out a moment is asked again.
                continue
            }
            when (look?.get("state")?.string) {
                "done" -> {
                    take(look)
                    return
                }
                "failed" -> {
                    phase = Phase.FAILED
                    message = NodeWords.text("Your box could not look at the network. Try again.")
                    return
                }
            }
        }
        phase = Phase.FAILED
        message = NodeWords.text("Your box took too long to look. Try again.")
    }

    private suspend fun take(look: JsonElement?) {
        homeMeasured = look?.get("site_meter")?.bool ?: false
        val fresh = mutableListOf<Offer>()
        val before = mutableListOf<Offer>()
        var nobody = 0
        for (device in look?.get("devices")?.array ?: emptyList()) {
            val suggestion = device["suggestion"]
            val driver = suggestion?.get("driver")
            if (suggestion == null || driver == null) {
                if (device["protocol"]?.string == "modbus") nobody += 1
                continue
            }
            val ip = device["ip"]?.string ?: ""
            val offer = Offer(
                id = "$ip:${(device["port"]?.number ?: 0.0).toLong()}",
                name = suggestion["name"]?.string ?: NodeWords.text("A device"),
                maker = suggestion["manufacturer"]?.string,
                model = modelName(suggestion["model"]?.string),
                address = ip,
                reads = suggestion["capabilities"]?.array?.mapNotNull { it.string } ?: emptyList(),
                configured = suggestion["configured"]?.string,
                driver = driver,
            )
            if (offer.configured == null) fresh += offer else before += offer
        }
        offers = fresh
        alreadySetUp = before
        unrecognised = nobody
        index = 0
        outcomes = emptyMap()
        if (fresh.isEmpty()) plan.load()
        show()
    }

    /** The device on offer is done with: the next one, or the end. */
    private suspend fun goOn(offer: Offer, outcome: Outcome) {
        if (index + 1 == offers.size) plan.load()
        outcomes = outcomes + (offer.id to outcome)
        index += 1
        show()
    }

    /** The next offer, or the end. */
    private fun show() {
        reading = null
        val current = current
        if (current == null) {
            phase = Phase.DONE
            return
        }
        measuresHome = !homeMeasured && current.canMeasureHome
        phase = Phase.OFFERING
    }

    /** Tries the device on offer and adds it once it reads. */
    public suspend fun add(): Unit = scope.runToEnd add@{
        val offer = current
        if (offer == null || phase != Phase.OFFERING) return@add
        message = null
        phase = Phase.TRYING
        val tried = try {
            box.call(ApiMethod.POST, "/api/drivers/test", offer.driver)
        } catch (e: Exception) {
            leaveIfCancelled()
            phase = Phase.OFFERING
            message = words(e)
            return@add
        }
        if (tried?.get("ok")?.bool != true) {
            phase = Phase.OFFERING
            message = NodeWords.format("%@ at %@ did not answer. Check that it is on and that Modbus TCP is turned on, then try again.", offer.name, offer.address)
            return@add
        }
        val read = reading(tried)
        reading = read
        phase = Phase.ADDING
        try {
            box.call(ApiMethod.POST, "/api/devices/add", JsonObject(mapOf("driver" to offer.driver, "site_meter" to JsonPrimitive(measuresHome))))
        } catch (e: Exception) {
            leaveIfCancelled()
            // A 409: set up meanwhile, by this phone or another. It is there.
            if ((e as? BoxApiError)?.status != 409) {
                phase = Phase.OFFERING
                message = words(e)
                return@add
            }
        }
        if (measuresHome) homeMeasured = true
        goOn(offer, Outcome.Added(read))
    }

    /** Leaves the device on offer out. */
    public suspend fun skip(): Unit = scope.runToEnd skip@{
        val offer = current
        if (offer == null || phase != Phase.OFFERING) return@skip
        message = null
        phase = Phase.SKIPPING
        goOn(offer, Outcome.Skipped)
    }

    /**
     * Ends the work here when the coroutine that does it was cancelled: a
     * look's screen closed, or the owner's scope ended under an add, and
     * nothing is left to settle. A cancel from elsewhere is an error like
     * any other, as Swift's `catch` takes them all, so it goes on to the
     * sentence and never leaves a phase waiting.
     */
    private suspend fun leaveIfCancelled() = currentCoroutineContext().ensureActive()

    private fun fail(error: Exception, unknown: String) {
        phase = Phase.FAILED
        message = if (error is BoxApiError && (error.status == 404 || error.code == "E_UNKNOWN_OP")) {
            unknown
        } else {
            (error as? HelpfulError)?.help ?: NodeWords.text("That didn't work. Try again.")
        }
    }

    public companion object {
        /** How often the box is asked how its look goes, in milliseconds, and how many times. */
        public const val LOOK_TICK_MS: Double = 2_000.0

        /**
         * What to say of an Add that did not go through. An unlock the
         * owner dismissed is no fault and has no sentence: the device stays
         * on offer, and Add asks again.
         */
        internal fun words(error: Exception): String? {
            if (error is BoxApiError && error.code == "E_NEEDS_STEP_UP" && error.help.isEmpty()) return null
            val help = (error as? HelpfulError)?.help
            return if (help.isNullOrEmpty()) NodeWords.text("That didn't work. Try again.") else help
        }
        internal const val LOOK_TICKS: Int = 150

        /** How many times a box that does not answer yet is asked to start. */
        internal const val START_TRIES: Int = 20

        /** A refusal that passes by itself: no answer yet, or busy. */
        internal fun passing(e: BoxApiError): Boolean = e.code == "E_NO_ANSWER" || e.code == "E_UNAVAILABLE" || e.status == 503

        /** What a tried device read, in a few words: its first reading. */
        internal fun reading(tried: JsonElement?): String? {
            for (reading in tried?.get("readings")?.array ?: emptyList()) {
                val watts = reading["raw_w"]?.number ?: reading["smoothed_w"]?.number ?: continue
                val what = when (reading["type"]?.string) {
                    "pv" -> NodeWords.text("Solar")
                    "meter" -> NodeWords.text("Grid")
                    "battery" -> NodeWords.text("Battery")
                    "ev" -> NodeWords.text("Charger")
                    else -> NodeWords.text("Power")
                }
                val kw = abs(watts) / 1000
                // In the app's language, as the words are. The figure as
                // written, to the nearest and a tie to the even digit, as
                // the iPhone's number format rounds it.
                val format = NumberFormat.getNumberInstance(if (AppWords.language == Words.Language.SV) SWEDEN else Locale.UK)
                val digits = if (kw < 10) 1 else 0
                format.minimumFractionDigits = digits
                format.maximumFractionDigits = digits
                format.roundingMode = RoundingMode.HALF_EVEN
                return "$what ${format.format(BigDecimal(kw.toString()))} kW"
            }
            return null
        }

        /**
         * A model's name as its maker prints it. A driver that read only a
         * type code hands over "0x0E0E": a register's value, not a name,
         * and not for an owner to read.
         */
        internal fun modelName(raw: String?): String? {
            if (raw.isNullOrEmpty()) return null
            if (TYPE_CODE.containsMatchIn(raw)) return null
            return raw
        }

        private val TYPE_CODE = Regex("^0[xX][0-9A-Fa-f]+$")
        private val SWEDEN: Locale = Locale.forLanguageTag("sv-SE")
    }
}

/** Waits [ms] on this clock, and ends at once when its caller is cancelled. */
private suspend fun Scheduler.pause(ms: Double): Unit = suspendCancellableCoroutine { cont ->
    val timer = after(ms) { cont.resume(Unit) }
    cont.invokeOnCancellation { timer.cancel() }
}
