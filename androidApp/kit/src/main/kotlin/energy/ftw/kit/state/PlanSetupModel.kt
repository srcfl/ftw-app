package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * "Turn on the plan": the end of a home's first setup, when the box has a
 * battery it can control. Until then the box only measures.
 *
 * The owner gives what no device can say: the price area, the main fuse and
 * how much the battery holds. The box does the rest (srcfl/ftw,
 * `/api/setup/plan`): it saves them, waits for its meter, turns control on
 * and restarts. The phone asks how it goes.
 *
 * The twin of PlanSetupModel.swift.
 */
public class PlanSetupModel(
    private val box: DeviceSetupBox,
    private val scope: CoroutineScope,
    private val tick: suspend () -> Unit,
    /** The phone's country in English, which comes first among the price areas. */
    private val country: String,
) {
    /** A price area; [code] is empty for a home outside them all. */
    public data class Area(val code: String, val country: String, val place: String) {
        /** "SE3 · Stockholm", or "Finland" where the country is one area. */
        public val label: String
            get() = when {
                code.isEmpty() -> NodeWords.text("Not in the list")
                place.isEmpty() -> country
                else -> "$code · $place"
            }
    }

    /** A main fuse as the network contract names it. */
    public data class Fuse(val amps: Int, val phases: Int) {
        public val label: String
            get() = NodeWords.format(if (phases == 3) "%@ A, 3 phases" else "%@ A, 1 phase", "$amps")
    }

    /** A battery FTW can control. [size] is what the owner typed, in kWh. */
    public data class Battery(val driver: String, val name: String, val size: String) {
        internal val wh: Double?
            get() = size.trim().replace(',', '.').toDoubleOrNull()?.times(1_000)?.takeIf { it in 500.0..1_000_000.0 }
    }

    /** The home has something to plan, and its plan is not on. */
    public var offered: Boolean by mutableStateOf(false)
        private set
    public var turningOn: Boolean by mutableStateOf(false)
        private set
    public var isOn: Boolean by mutableStateOf(false)
        private set

    /** What went wrong, in a sentence. */
    public var message: String? by mutableStateOf(null)
        private set

    /**
     * Why the box still only measures when there is no plan to offer, so a
     * setup does not end looking done while nothing is controlled.
     */
    public var onlyMeasures: String? by mutableStateOf(null)
        private set

    /** The areas of the phone's country, then every other. */
    public var homeAreas: List<Area> by mutableStateOf(emptyList())
        private set
    public var otherAreas: List<Area> by mutableStateOf(emptyList())
        private set
    public var area: Area? by mutableStateOf(null)
    public var fuse: Fuse? by mutableStateOf(null)
    public var batteries: List<Battery> by mutableStateOf(emptyList())
        private set

    public fun size(driver: String, kWh: String) {
        batteries = batteries.map { if (it.driver == driver) it.copy(size = kWh) else it }
    }

    /** Every answer is given. */
    public val ready: Boolean
        get() = area != null && fuse != null && batteries.isNotEmpty() && batteries.all { it.wh != null }

    /**
     * Asks the box whether there is a plan to turn on. A box that cannot
     * say has none to offer at first, and the setup ends as it did before.
     * Asked again, the newest answer counts: a plan turned on elsewhere is
     * no longer offered. A box that does not answer leaves the offer as it
     * was.
     */
    public suspend fun load() {
        val now = ask("/api/setup/plan") ?: return
        val state = now["state"]?.string
        val found = now["devices"]?.array ?: emptyList()
        if (state != "off" && state != "failed") {
            offered = false
            onlyMeasures = null
            return
        }
        // Why the box still only measures when there is no plan to offer, so
        // a setup does not end looking done while nothing is controlled.
        if (now["site_meter"]?.bool != true) {
            offered = false
            onlyMeasures = NodeWords.text("FTW only measures for now: none of your devices measures the whole home at the grid. Choose the device that does on the box's page, and FTW can run the plan.")
            return
        }
        if (found.isEmpty()) {
            offered = false
            onlyMeasures = NodeWords.text("FTW only measures for now: it found no battery it can control.")
            return
        }
        onlyMeasures = null
        val zones = ask("/api/prices/zones")?.get("zones")?.array ?: return
        val areas = zones.map {
            val name = it["name"]?.string ?: ""
            Area(it["code"]?.string ?: "", it["country"]?.string ?: "", name.substringAfter(" — ", ""))
        }
        homeAreas = areas.filter { it.country == country }
        otherAreas = areas.filter { it.country != country } + Area("", "", "")
        // What an earlier try saved is not asked again. A country that is
        // one area is chosen; of several, the owner chooses.
        area = areas.firstOrNull { it.code == now["price_zone"]?.string } ?: homeAreas.singleOrNull()
        val amps = now["fuse_a"]?.number?.toInt() ?: 0
        if (amps > 0) fuse = Fuse(amps, now["phases"]?.number?.toInt() ?: 3)
        batteries = found.map {
            val wh = it["capacity_wh"]?.number ?: 0.0
            Battery(it["driver"]?.string ?: "", it["name"]?.string ?: "", if (wh > 0) "${wh / 1_000}".removeSuffix(".0") else "")
        }
        offered = true
    }

    /** Gives the box the answers and waits until the plan is on. */
    public suspend fun turnOn(): Unit = scope.runToEnd on@{
        val area = area
        val fuse = fuse
        if (!ready || turningOn || area == null || fuse == null) return@on
        message = null
        turningOn = true
        try {
            box.call(
                ApiMethod.POST, "/api/setup/plan",
                JsonObject(
                    mapOf(
                        "price_zone" to JsonPrimitive(area.code),
                        "fuse_a" to JsonPrimitive(fuse.amps),
                        "phases" to JsonPrimitive(fuse.phases),
                        "batteries" to JsonObject(batteries.associate { it.driver to JsonPrimitive(it.wh) }),
                        "confirmed" to JsonPrimitive(true),
                    ),
                ),
            )
            follow()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            message = DeviceSetupModel.words(e)
        }
        turningOn = false
    }

    /** The box restarts on the way, so one that does not answer is asked again. */
    private suspend fun follow() {
        repeat(TICKS) {
            tick()
            when (ask("/api/setup/plan")?.get("state")?.string) {
                "on" -> {
                    isOn = true
                    return
                }
                "failed" -> {
                    message = NodeWords.text("The box could not read your meter, so it only measures for now. Try again.")
                    return
                }
            }
        }
        message = NodeWords.text("Your box took too long. Try again.")
    }

    private suspend fun ask(path: String) = try {
        box.call(ApiMethod.GET, path, null)
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    public companion object {
        /** The fuses homes have, three phases first. */
        public val FUSES: List<Fuse> = listOf(16, 20, 25, 35, 50, 63).map { Fuse(it, 3) } + listOf(16, 20, 25, 35, 50, 63).map { Fuse(it, 1) }

        /** The meter's 90 s, a restart and some air, at [DeviceSetupModel.LOOK_TICK_MS]. */
        internal const val TICKS: Int = 90
    }
}
