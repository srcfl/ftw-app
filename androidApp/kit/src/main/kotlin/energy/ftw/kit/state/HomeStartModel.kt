package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.wire.protocol.ApiMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * What a home's owner has left to do before FTW shows and runs it: add its
 * devices, then turn on the plan. Pairing ends at the home, also for a new
 * box, which has no device yet: the home asks for them, and Settings has
 * the same two doors whenever a device is new.
 *
 * The box says both (srcfl/ftw): `GET /api/drivers` names each device it
 * reads, and `/api/setup/plan` whether a plan waits to be turned on. Only
 * an owner can do either, so only an owner is asked.
 *
 * The twin of HomeStartModel.swift. [owner] says whether this phone may
 * set the home up at all.
 */
public class HomeStartModel(
    private val box: DeviceSetupBox,
    private val owner: () -> Boolean,
    scope: CoroutineScope,
    tick: suspend () -> Unit,
    /** The phone's country in English, for [plan]. */
    country: String = "",
) {
    /** A home's own: its box, its owner's scope, and a tick on its clock. */
    public constructor(site: SiteModel, country: String) : this(
        site.asDeviceSetupBox(),
        { !site.isDemo && site.canConfigure && site.hasPassthrough },
        site.scope,
        { site.scheduler.pause(DeviceSetupModel.LOOK_TICK_MS) },
        country,
    )

    /**
     * How many devices the home has: those the box reads, or failing any,
     * those it has known. Null until the box has said.
     */
    public var devices: Int? by mutableStateOf(null)
        private set

    /** Turning on the plan, where there is one to turn on. */
    public val plan: PlanSetupModel = PlanSetupModel(box, scope, tick, country)

    /**
     * This phone may add a device to this home: an owner's, and a real
     * home. Settings offers it on this alone; the home also needs
     * [addsDevices].
     */
    public val offersDevices: Boolean get() = owner()

    /** The home has no device to show: the owner adds the first. */
    public val addsDevices: Boolean get() = devices == 0

    /** The home's battery waits for its plan. */
    public val turnsOnPlan: Boolean get() = (devices ?: 0) > 0 && plan.offered && !plan.isOn

    /**
     * Asks the box what it reads, and whether a plan waits. A box that does
     * not answer leaves what is known as it is: the home never asks for
     * devices on a guess.
     */
    public suspend fun load() {
        if (!owner()) {
            devices = null
            return
        }
        val read = try {
            box.call(ApiMethod.GET, "/api/drivers", null) as? JsonObject
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return
        var known = read.size
        if (known == 0) {
            // A driver that did not start is not among those the box reads,
            // yet its device is the home's. The box remembers each device
            // it has known: the home asks only when it has none of those
            // either.
            val seen = try {
                (box.call(ApiMethod.GET, "/api/devices", null) as? JsonObject)?.get("devices") as? JsonArray
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return
            known = seen.size
        }
        devices = known
        if (read.isNotEmpty()) plan.load()
    }
}
