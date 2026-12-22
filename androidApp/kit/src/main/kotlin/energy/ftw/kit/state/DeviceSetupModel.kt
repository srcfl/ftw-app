package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.identity.LocalPairing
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
 * shows what it read, and adds it (`/api/devices/add`). When the scan
 * recognises nothing, the phone asks the box for the same catalog its own
 * page uses (`/api/drivers/catalog`) and sends back a Modbus block built
 * the way the box's discovery does. The phone keeps no driver list of its own.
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
    /** The box address kept at pairing, such as `10.0.0.2:8080`. One that is not on the home network is ignored. */
    pageHint: String? = null,
) {
    /** A home's device setup: its box, its owner's scope, and a tick of [LOOK_TICK_MS] on its clock. */
    public constructor(site: SiteModel, country: String, pageHint: String? = null) :
        this(site.asDeviceSetupBox(), site.scope, { site.scheduler.pause(LOOK_TICK_MS) }, country, pageHint)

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

        /** The owner is adding a device the scan did not recognise. */
        CHOOSING,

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
        /** The owner picked it from the catalog. The scan did not. */
        val byHand: Boolean = false,
        /** The catalog id, when [byHand], so a miss can say what to check. */
        val handID: String? = null,
    ) {
        /** It can measure the whole home: a meter. */
        public val canMeasureHome: Boolean get() = "meter" in reads
    }

    /** A Modbus device the scan saw and no driver recognised. */
    public data class UnknownDevice(val ip: String, val port: Int) {
        val id: String get() = "$ip:$port"
    }

    /** One Modbus driver from the box's catalog, as the owner picks it. */
    public data class DriverChoice(
        /** The catalog id: `huawei`, `solis`. */
        val catalogID: String,
        val name: String,
        val maker: String?,
        /** What the box's page says to turn on, when it says something. */
        val setupHint: String?,
        val reads: List<String>,
        val path: String,
        val readOnly: Boolean,
        val version: String,
        val unit: Int,
        val defaultPort: Int,
        val mqtt: Boolean,
        val savedName: String,
    ) {
        /** Inverter and battery, the ones a home is set up around. */
        public val hybrid: Boolean get() = "pv" in reads && "battery" in reads

        /** FTW reads it and does not steer it. */
        public val readsOnly: Boolean get() = readOnly
    }

    /** What to tell the owner about the device they picked. */
    public data class HandNote(
        val lines: List<String>,
        /** A second port worth one tap, when this device is known to use one. */
        val otherPort: Int?,
    )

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

    /** Modbus devices the scan saw and no driver recognised. */
    public var unknown: List<UnknownDevice> by mutableStateOf(emptyList())
        private set

    /** How many of those there are. */
    public val unrecognised: Int get() = unknown.size


    /** Modbus drivers the box can add by hand. */
    public var catalog: List<DriverChoice> by mutableStateOf(emptyList())
        private set

    /** The catalog is on its way. */
    public var catalogLoading: Boolean by mutableStateOf(false)
        private set

    /** The driver the owner picked, while they fill in where it is. */
    public var chosen: DriverChoice? by mutableStateOf(null)
        private set

    /** The address they are typing. A scanned device can fill it in. */
    public var address: String by mutableStateOf("")

    /** The Modbus port, as typed. Empty until a driver or a scan sets it. */
    public var portText: String by mutableStateOf("")

    /** The Modbus unit ID, as typed. */
    public var unitText: String by mutableStateOf("")

    /** The box's own page, always with a port, only ever a home address. */
    public val page: String = pageOf(pageHint)

    /** A port the scan reported for the address now in the field. 0 when the owner typed the address. */
    private var pinnedPort: Int = 0

    /** The catalog was asked for. An empty answer is an answer, and is not asked again in a loop. */
    private var catalogAsked: Boolean = false

    /** True once a catalog answer, empty or not, has come back. A cancelled ask has not. */
    public val catalogSettled: Boolean get() = catalogAsked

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

    /**
     * This run's look has given its answer. The list by hand is there at
     * once, beside a look that still runs and after one that failed: until
     * the look has answered, Back from the list looks again.
     */
    public var lookEnded: Boolean by mutableStateOf(false)
        private set

    /** Back, from the list, returns to a look that has no answer yet. */
    public val backLooksAgain: Boolean get() = phase == Phase.CHOOSING && chosen == null && !lookEnded

    /**
     * Counts the looks, so that one left for the list and started again does
     * not go on asking beside the new one.
     */
    private var looks = 0

    /**
     * Where the box reads a device now, as `host:port`. A device named by
     * hand at one of these is said to be there already: many inverters and
     * loggers take one caller at a time, so a try would hang on the one FTW
     * holds and end in words about the box, not the device.
     */
    private var readNow: Set<String> = emptySet()

    /** The scan recognised nothing, so the owner is not done until they add one or leave. */
    public val nothingKnown: Boolean get() = offers.isEmpty() && alreadySetUp.isEmpty() && added.isEmpty()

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
        chosen = null
        lookEnded = false
        looks += 1
        val mine = looks
        var tries = 0
        while (true) {
            try {
                box.call(ApiMethod.POST, "/api/discovery", null)
                // The owner may have gone to the list by hand meanwhile.
                if (mine != looks || phase != Phase.STARTING) return
                break
            } catch (e: Exception) {
                leaveIfCancelled()
                if (mine != looks || phase != Phase.STARTING) return
                if (e !is BoxApiError || !passing(e) || tries >= START_TRIES) {
                    fail(e, unknown = NodeWords.text("Your box can't look for devices yet."))
                    return
                }
                tries += 1
                tick()
                leaveIfCancelled()
                if (mine != looks || phase != Phase.STARTING) return
            }
        }
        phase = Phase.LOOKING
        for (ask in 0 until LOOK_TICKS) {
            tick()
            leaveIfCancelled()
            if (mine != looks || phase != Phase.LOOKING) return
            val look = try {
                box.call(ApiMethod.GET, "/api/discovery", null)
            } catch (_: Exception) {
                leaveIfCancelled()
                // A box that drops out a moment is asked again.
                continue
            }
            if (mine != looks || phase != Phase.LOOKING) return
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
        lookEnded = true
        homeMeasured = look?.get("site_meter")?.bool ?: false
        val fresh = mutableListOf<Offer>()
        val before = mutableListOf<Offer>()
        val seen = mutableListOf<UnknownDevice>()
        for (device in look?.get("devices")?.array ?: emptyList()) {
            val suggestion = device["suggestion"]
            val driver = suggestion?.get("driver")
            if (suggestion == null || driver == null) {
                val ip = device["ip"]?.string
                if (device["protocol"]?.string == "modbus" && !ip.isNullOrEmpty()) {
                    val port = device["port"]?.number?.toInt() ?: 502
                    seen += UnknownDevice(ip, if (port == 0) 502 else port)
                }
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
        unknown = seen
        index = 0
        outcomes = emptyMap()
        if (fresh.isEmpty()) plan.load()
        show()
    }

    /** The device on offer is done with: the next one, or the end. */
    private suspend fun goOn(offer: Offer, outcome: Outcome) {
        if (index + 1 == offers.size) plan.load()
        outcomes = outcomes + (offer.id to outcome)
        if (outcome is Outcome.Added) know(offer.address)
        index += 1
        show()
    }

    /**
     * A device was added at [added]: it no longer counts among those that
     * answered and were not known, and the next one's form starts without it.
     */
    private fun know(added: String) {
        unknown = unknown.filterNot { it.ip == added }
        if (homeAddress(address)?.host != added) return
        address = ""
        pinnedPort = 0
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
            message = noAnswer(offer)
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
     * Asks the box for its catalog and opens the form. Huawei and Solis come
     * first. It is there at once, beside a look that still runs and after
     * one that failed: nobody waits for a look to name a device they know.
     * The look is left then, and Back from the list looks again. A new box
     * restarts once right after it is paired, to take the home's time zone:
     * a box that does not answer yet is asked again for a while, as a look
     * asks it.
     */
    public suspend fun beginManual() {
        if (phase !in setOf(Phase.STARTING, Phase.LOOKING, Phase.FAILED, Phase.DONE, Phase.CHOOSING)) return
        phase = Phase.CHOOSING
        message = null
        chosen = null
        if (address.isEmpty()) unknown.firstOrNull()?.let { use(it) }
        if (catalog.isNotEmpty() || catalogLoading) {
            if (!catalogLoading) loadReadNow()
            return
        }
        catalogLoading = true
        try {
            // A new box restarts once right after it is paired, to take the
            // home's time zone: a box that does not answer yet is asked
            // again for a while, as a look asks it.
            var tries = 0
            while (true) {
                try {
                    catalog = readCatalog(box.call(ApiMethod.GET, "/api/drivers/catalog", null))
                    catalogAsked = true
                    loadReadNow()
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    leaveIfCancelled()
                    if (e !is BoxApiError || !passing(e) || tries >= START_TRIES) {
                        catalogAsked = true
                        message = words(e)
                        return
                    }
                    tries += 1
                    tick()
                    leaveIfCancelled()
                    if (phase != Phase.CHOOSING || chosen != null) return
                }
            }
        } finally {
            catalogLoading = false
        }
    }

    /**
     * Asks the box where it reads a device now: each device it has known
     * (`GET /api/devices`) whose driver still runs (`GET /api/drivers`). A
     * box that cannot say leaves what was known as it is.
     */
    private suspend fun loadReadNow() {
        try {
            val running = (box.call(ApiMethod.GET, "/api/drivers", null) as? JsonObject)?.keys ?: return
            if (running.isEmpty()) return
            val known = box.call(ApiMethod.GET, "/api/devices", null)?.get("devices")?.array ?: return
            readNow = known.mapNotNull { device ->
                if (device["driver_name"]?.string in running) place(device["endpoint"]?.string ?: "") else null
            }.toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            leaveIfCancelled()
        }
    }

    /** Puts a scanned address into the form, and the port the scan saw. */
    public fun use(device: UnknownDevice) {
        address = device.ip
        pinnedPort = device.port
        portText = "${device.port}"
    }

    /** The owner is typing the address. A scanned address keeps its port. */
    public fun editAddress(raw: String) {
        address = raw
        val trimmed = raw.trim()
        val found = unknown.firstOrNull { it.ip == trimmed }
        if (found != null) {
            pinnedPort = found.port
            portText = "${found.port}"
        } else {
            pinnedPort = 0
        }
    }

    /** The driver to try. Its port and unit fill the fields, unless the scan already named a port. */
    public fun pick(choice: DriverChoice) {
        chosen = choice
        message = null
        portText = if (pinnedPort > 0) "$pinnedPort" else "${choice.defaultPort}"
        unitText = "${choice.unit}"
    }

    /** One tap to the other port a device is known to answer on. */
    public fun usePort(port: Int) {
        portText = "$port"
        pinnedPort = 0
    }

    /** The catalog, filtered and ordered: the hybrids an electrician asks for, then the rest. */
    public fun matching(query: String): List<DriverChoice> {
        val q = query.trim()
        return catalog.filter { choice ->
            q.isEmpty() || choice.name.contains(q, ignoreCase = true) ||
                choice.maker?.contains(q, ignoreCase = true) == true ||
                choice.catalogID.contains(q, ignoreCase = true)
        }.sortedWith(compareBy<DriverChoice> { rank(it) }.thenBy { it.name.lowercase() })
    }

    /** What to say about the device on the form. */
    public fun note(choice: DriverChoice): HandNote = noteFor(choice.catalogID)

    /** Back one step: from a try to the form, from the form to the list, from the list to the summary. */
    public fun back() {
        message = null
        reading = null
        val offer = current
        if (phase == Phase.OFFERING && offer != null && offer.byHand && outcomes[offer.id] == null) {
            offers = offers.filterNot { it.id == offer.id && it.byHand }
            index = offers.size
            phase = Phase.CHOOSING
            return
        }
        if (phase == Phase.CHOOSING && chosen != null) {
            chosen = null
            return
        }
        if (phase == Phase.CHOOSING) phase = Phase.DONE
    }

    /** Builds the device and puts it on offer. Add then tries it. */
    public fun confirmManual(): Boolean {
        val choice = chosen
        if (choice == null || (phase != Phase.CHOOSING && phase != Phase.OFFERING)) return false
        val parsed = homeAddress(address)
        if (parsed == null) {
            message = NodeWords.text("Enter an address on the home network, such as 192.168.1.50.")
            return false
        }
        if (parsed.port != null) portText = "${parsed.port}"
        val port = parsed.port ?: portText.trim().toIntOrNull() ?: if (pinnedPort > 0) pinnedPort else choice.defaultPort
        if (port !in 1..65535) {
            message = NodeWords.text("Port is a whole number from 1 to 65535. 502 is usual.")
            return false
        }
        val unit = unitText.trim().toIntOrNull() ?: choice.unit
        if (unit !in 0..247) {
            message = NodeWords.text("Unit ID is a whole number from 0 to 247. 1 is usual.")
            return false
        }
        // A device FTW reads already is not tried again: it is there.
        val place = "${parsed.host}:$port"
        if (place in readNow || alreadySetUp.any { it.id == place } || added.any { it.id == place }) {
            message = NodeWords.text("FTW already reads a device at this address.")
            return false
        }
        message = null
        val kept = offers.filterNot { it.byHand && outcomes[it.id] == null }
        val offer = Offer(
            id = place, name = choice.name, maker = choice.maker, model = null, address = parsed.host,
            reads = choice.reads, configured = null, driver = driverBlock(choice, parsed.host, port, unit),
            byHand = true, handID = choice.catalogID,
        )
        offers = kept + offer
        index = offers.lastIndex
        measuresHome = !homeMeasured && offer.canMeasureHome
        reading = null
        phase = Phase.OFFERING
        return true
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
        /** `host:port` of an endpoint such as `modbus://192.168.1.50:502`. */
        internal fun place(endpoint: String): String? {
            val rest = endpoint.substringAfter("://", "").substringBefore("/")
            return rest.replace("[", "").replace("]", "").lowercase().ifEmpty { null }
        }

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

        /** An address on the form, and a port when one was typed after a colon. */
        internal data class Parsed(val host: String, val port: Int?)

        /**
         * The box's page. [hint] is what pairing stored. Anything that is not
         * on the home network becomes `http://ftw.local:8080`.
         */
        internal fun pageOf(hint: String?): String {
            val fallback = "http://ftw.local:8080"
            var raw = hint?.trim().orEmpty()
            if (raw.isEmpty() || "@" in raw) return fallback
            val lower = raw.lowercase()
            raw = when {
                lower.startsWith("http://") -> raw.drop(7)
                lower.startsWith("https://") -> raw.drop(8)
                "://" in lower -> return fallback
                else -> raw
            }
            val cut = raw.indexOfAny(charArrayOf('/', '?', '#'))
            if (cut >= 0) raw = raw.substring(0, cut)
            raw = raw.trim('/')
            val (host, port) = hostPort(raw) ?: return fallback
            if (!localName(host) || port !in 1..65535) return fallback
            return "http://${if (':' in host) "[$host]" else host}:$port"
        }

        /** A private or link-local IP the box will accept, and a port typed after it. */
        internal fun homeAddress(raw: String): Parsed? {
            var text = raw.trim()
            if (text.isEmpty() || text.any { it.isWhitespace() }) return null
            var written: Int? = null
            if (text.startsWith("[")) {
                val end = text.indexOf(']')
                if (end < 0) return null
                var host = text.substring(1, end).substringBefore('%')
                val rest = text.substring(end + 1)
                if (rest.isNotEmpty()) {
                    if (!rest.startsWith(":")) return null
                    written = rest.drop(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                }
                if (!isDeviceIP(host)) return null
                return Parsed(host.lowercase(), written)
            }
            val colon = text.lastIndexOf(':')
            if (colon > 0 && text.indexOf(':') == colon) {
                val tail = text.substring(colon + 1)
                val port = tail.toIntOrNull()
                if (tail.isNotEmpty() && tail.all { it.isDigit() } && port != null && port in 1..65535) {
                    written = port
                    text = text.substring(0, colon)
                }
            }
            if (!isDeviceIP(text)) return null
            return Parsed(canonical(text), written)
        }

        /** Modbus drivers from `GET /api/drivers/catalog`. */
        internal fun readCatalog(reply: JsonElement?): List<DriverChoice> {
            val seen = HashSet<String>()
            val out = mutableListOf<DriverChoice>()
            for (entry in reply?.get("entries")?.array ?: emptyList()) {
                val protocols = entry["protocols"]?.array?.mapNotNull { it.string } ?: emptyList()
                if ("modbus" !in protocols) continue
                val path = entry["path"]?.string ?: ""
                if (path.isEmpty() || !seen.add(path)) continue
                val filename = entry["filename"]?.string ?: ""
                val catalogID = entry["id"]?.string ?: ""
                val fromFile = if (filename.endsWith(".lua")) filename.dropLast(4) else filename
                val saved = catalogID.ifEmpty { fromFile }.ifEmpty { "device" }
                val defaults = entry["connection_defaults"]
                val hint = entry["setup_hint"]?.string?.takeIf { it.isNotEmpty() }
                out += DriverChoice(
                    catalogID = catalogID.ifEmpty { saved },
                    name = entry["name"]?.string?.takeIf { it.isNotEmpty() } ?: saved,
                    maker = entry["manufacturer"]?.string?.takeIf { it.isNotEmpty() },
                    setupHint = if (tailored(catalogID.ifEmpty { saved })) null else hint,
                    reads = entry["capabilities"]?.array?.mapNotNull { it.string } ?: emptyList(),
                    path = path,
                    readOnly = entry["read_only"]?.bool == true,
                    version = entry["version"]?.string ?: "",
                    unit = intValue(defaults?.get("unit_id")) ?: 1,
                    defaultPort = intValue(defaults?.get("port")) ?: 502,
                    mqtt = "mqtt" in protocols,
                    savedName = saved,
                )
            }
            return out
        }

        /** The Modbus block `POST /api/devices/add` accepts, built as the box's discovery builds one. */
        internal fun driverBlock(choice: DriverChoice, host: String, port: Int, unit: Int): JsonElement {
            val caps = linkedMapOf<String, JsonElement>(
                "modbus" to JsonObject(
                    mapOf(
                        "host" to JsonPrimitive(host),
                        "port" to JsonPrimitive(port),
                        "unit_id" to JsonPrimitive(unit),
                    ),
                ),
            )
            if (choice.mqtt) {
                caps["mqtt"] = JsonObject(mapOf("host" to JsonPrimitive(host), "port" to JsonPrimitive(1883)))
            }
            val fields = linkedMapOf<String, JsonElement>(
                "name" to JsonPrimitive(choice.savedName),
                "lua" to JsonPrimitive(choice.path),
                "capabilities" to JsonObject(caps),
            )
            if (choice.catalogID == "goodwe" && versionAtLeast(choice.version, "1.0.2")) {
                fields["config"] = JsonObject(mapOf("profile" to JsonPrimitive("community-v1")))
            }
            if (choice.readOnly && "battery" in choice.reads) fields["battery_telemetry_only"] = JsonPrimitive(true)
            return JsonObject(fields)
        }

        /** Huawei and Solis get the words an electrician needs. Everyone else gets the short form. */
        internal fun noteFor(catalogID: String): HandNote = when (catalogID) {
            "huawei" -> HandNote(
                listOf(
                    NodeWords.text("Huawei SUN2000 and its LUNA2000 battery are read through the Smart Dongle on the home Wi-Fi."),
                    NodeWords.text("In the FusionSolar app, open the dongle and set Modbus TCP to Enable (unrestricted)."),
                    NodeWords.text("The address is the dongle's address on the home Wi-Fi."),
                    NodeWords.text("Port 502 is usual. If it does not answer, try 6607. Unit ID is 1."),
                ),
                6607,
            )
            "solis", "solis_string" -> HandNote(
                listOf(
                    NodeWords.text("A Solis inverter is read through its Wi-Fi or LAN logger, plugged into the inverter."),
                    NodeWords.text("Connect the logger's network cable to the router. It answers on port 502. Unit ID is 1."),
                ),
                null,
            )
            else -> HandNote(
                listOf(NodeWords.text("The address is the device on the home network. Port 502 and unit ID 1 are usual. Modbus TCP has to be on at the device.")),
                null,
            )
        }

        internal fun tailored(catalogID: String): Boolean = catalogID == "huawei" || catalogID == "solis" || catalogID == "solis_string"

        private fun noAnswer(offer: Offer): String {
            if (!offer.byHand) {
                return NodeWords.format("%@ at %@ did not answer. Check that it is on and that Modbus TCP is turned on, then try again.", offer.name, offer.address)
            }
            return when (offer.handID) {
                "huawei" -> NodeWords.format(
                    "The Huawei dongle at %@ did not answer. In the FusionSolar app, set Modbus TCP on the dongle to Enable (unrestricted). Try port 502, then 6607. Unit ID is 1.",
                    offer.address,
                )
                "solis", "solis_string" -> NodeWords.format(
                    "The Solis logger at %@ did not answer. Plug its network cable into the router and check that the logger is on. Port 502, unit ID 1.",
                    offer.address,
                )
                else -> NodeWords.format("%@ at %@ did not answer. Check that it is on and that Modbus TCP is turned on, then try again.", offer.name, offer.address)
            }
        }

        /** Huawei and Solis first, then other inverter-and-battery devices, then the rest. */
        private fun rank(choice: DriverChoice): Int = when {
            choice.catalogID == "huawei" || choice.catalogID == "solis" || choice.catalogID == "solis_string" -> 0
            choice.hybrid -> 1
            else -> 2
        }

        private fun hostPort(raw: String): Pair<String, Int>? {
            if (raw.startsWith("[")) {
                val end = raw.indexOf(']')
                if (end < 0) return null
                var host = raw.substring(1, end).substringBefore('%')
                val rest = raw.substring(end + 1)
                if (rest.isEmpty()) return host.lowercase() to 8080
                if (!rest.startsWith(":")) return null
                val port = rest.drop(1).toIntOrNull() ?: return null
                return host.lowercase() to port
            }
            val colon = raw.lastIndexOf(':')
            if (colon > 0 && raw.indexOf(':') == colon && raw.substring(colon + 1).all { it.isDigit() }) {
                val host = raw.substring(0, colon)
                val port = raw.substring(colon + 1).toIntOrNull() ?: return null
                if (host.isEmpty()) return null
                return host.lowercase() to port
            }
            val host = raw.substringBefore('%')
            if (host.isEmpty()) return null
            return host.lowercase() to 8080
        }

        /** A name the phone may open: the home's own names, and a private or link-local address. */
        private fun localName(host: String): Boolean =
            host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost") || host.endsWith(".home.arpa") || isDeviceIP(host)

        /** A private, loopback or link-local address. A name is not one: the box refuses it. */
        private fun isDeviceIP(host: String): Boolean {
            if (LocalPairing.ipv4(host) == null && LocalPairing.ipv6(host.substringBefore('%')) == null) return false
            return LocalPairing.localHost(host.substringBefore('%'))
        }

        private fun canonical(host: String): String {
            val v4 = LocalPairing.ipv4(host)
            if (v4 != null) return v4.joinToString(".")
            return host.lowercase().substringBefore('%')
        }

        private fun intValue(json: JsonElement?): Int? {
            val n = json?.number
            if (n != null && n == kotlin.math.floor(n) && n <= Int.MAX_VALUE && n >= Int.MIN_VALUE) return n.toInt()
            return json?.string?.toIntOrNull()
        }

        /** The first three numbers of a version, compared with the catalog's Goodwe rule. */
        private fun versionAtLeast(version: String, minimum: String): Boolean {
            fun three(s: String): IntArray? {
                val parts = s.split('.')
                if (parts.size < 3) return null
                val out = IntArray(3)
                for (i in 0..2) {
                    val digits = parts[i].takeWhile { it.isDigit() }
                    out[i] = digits.toIntOrNull() ?: return null
                }
                return out
            }
            val got = three(version) ?: return false
            val want = three(minimum) ?: return false
            for (i in 0..2) if (got[i] != want[i]) return got[i] > want[i]
            return true
        }

        private val TYPE_CODE = Regex("^0[xX][0-9A-Fa-f]+$")
        private val SWEDEN: Locale = Locale.forLanguageTag("sv-SE")
    }
}

/** Waits [ms] on this clock, and ends at once when its caller is cancelled. */
internal suspend fun Scheduler.pause(ms: Double): Unit = suspendCancellableCoroutine { cont ->
    val timer = after(ms) { cont.resume(Unit) }
    cont.invokeOnCancellation { timer.cancel() }
}
