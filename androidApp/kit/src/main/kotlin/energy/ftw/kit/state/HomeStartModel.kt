package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.support.Scheduler
import energy.ftw.wire.protocol.ApiMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.resume

/**
 * What the home's setup asks the box. A home answers through the box's own
 * API ([SiteModel.callBox], which runs the step-up when the box asks for
 * it); a test answers by itself.
 */
public fun interface SetupBox {
    public suspend fun call(method: ApiMethod, path: String, body: JsonElement?): JsonElement?
}

/** This home's box, as the setup asks it. */
public fun SiteModel.asSetupBox(): SetupBox = SetupBox { method, path, body -> callBox(method, path, body = body) }

/**
 * What a home's owner has left to do before FTW shows and runs it: add its
 * devices, then turn on the plan. Pairing ends at the home, also for a new
 * box, which has no device yet. The app adds no device: the home says where
 * they are added, on the box's own page or by an assistant, and shows the
 * home once the box reads one.
 *
 * The box says both (srcfl/ftw): `GET /api/drivers` names each device it
 * reads, `GET /api/devices` each one it has ever known, and
 * `/api/setup/plan` whether a plan waits to be turned on. Only an owner can
 * turn the plan on, so only an owner is asked for either.
 *
 * The twin of HomeStartModel.swift. [owner] says whether this phone may
 * set the home up at all.
 */
public class HomeStartModel(
    private val box: SetupBox,
    private val owner: () -> Boolean,
    scope: CoroutineScope,
    tick: suspend () -> Unit,
    /** The phone's country in English, for [plan]. */
    country: String = "",
) {
    /** A home's own: its box, its owner's scope, and a tick on its clock. */
    public constructor(site: SiteModel, country: String) : this(
        site.asSetupBox(),
        { !site.isDemo && site.canConfigure && site.hasPassthrough },
        site.scope,
        { site.scheduler.pause(PlanSetupModel.TICK_MS) },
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
     * This phone is an owner's, in a real home: Settings says where a new
     * device is added. The home says it too while [addsDevices].
     */
    public val pointsToBoxPage: Boolean get() = owner()

    /**
     * The home has no device to show: its owner is told where to add the
     * first. Only an owner's phone, in a real home, ever learns the count.
     */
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

/** Waits [ms] on this clock, and ends at once when its caller is cancelled. */
internal suspend fun Scheduler.pause(ms: Double): Unit = suspendCancellableCoroutine { cont ->
    val timer = after(ms) { cont.resume(Unit) }
    cont.invokeOnCancellation { timer.cancel() }
}
