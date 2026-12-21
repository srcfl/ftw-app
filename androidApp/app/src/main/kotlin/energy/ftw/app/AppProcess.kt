package energy.ftw.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.state.DeviceSetupModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.HomeStartModel
import kotlinx.coroutines.delay
import energy.ftw.app.platform.BluetoothRadio
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.kit.nearby.NearbyFinder
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.support.Scheduler
import kotlinx.coroutines.CoroutineScope
import android.app.Activity
import android.app.Application
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.os.Bundle
import energy.ftw.app.access.ApprovalKeychain
import energy.ftw.app.platform.KeystoreStore
import energy.ftw.app.platform.NetworkWatch
import energy.ftw.app.platform.OkHttpWebSocket
import energy.ftw.app.platform.Passkeys
import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.access.AccessWords
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.LiveScheduler
import kotlinx.coroutines.MainScope
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * The process's one app model, made by the first activity and kept across
 * a rotation, as the iPhone's `FTWApp` makes its own in `init`, and the
 * one scene phase every activity reports to.
 *
 * The model is the iPhone's: the Keystore store and sealed files, passkeys
 * through Credential Manager, FTW Cloud's WebSocket over OkHttp with every
 * event on the main thread, the approval keys in the Keystore and the
 * network watch. A paired phone paints its cached home first and connects
 * behind it. A phone with nothing paired opens on the pairing screen; the
 * launch extra `demo` opens the simulated home, as `-FTWDemo YES` does.
 *
 * [BuildOverrides] is the one place a build may differ: a debug build may
 * point at a local FTW Cloud and pair with a fixed passkey, from values
 * the build carries (`src/debug`); a release build takes the pinned
 * endpoint and Credential Manager (`src/release`).
 *
 * The launch extras that shape the model (`demo`, `demoCache`, `demoQuiet`) are
 * read once per process, from the launch that made it, as the iPhone
 * reads its arguments once per process. A later launch into the same
 * process changes the look and the language, which each activity reads,
 * but not the demo.
 */
internal object AppProcess {
    private var model: AppModel? = null
    private var made: AppPhase? = null
    private var network: NetworkWatch? = null

    /** The models' scope and clock, which the search for a new box works in too. */
    private var scope: CoroutineScope? = null
    private var scheduler: Scheduler? = null
    private var launched: LaunchOptions = LaunchOptions()

    /** The first setup under way, kept across a rotation with its link to the box. */
    private var firstSetup: PairModel? = null

    /** The scope the first setup's steps run in: the process's, so turning the phone ends nothing. */
    val work: CoroutineScope get() = checkNotNull(scope) { "the app model comes first" }

    /**
     * The first setup of a phone with no home. It looks for a new box over
     * Bluetooth, or in a debug build for a pretend box a launch asked for;
     * one without Bluetooth has the QR alone. Null when this phone has a
     * home ([PairView]).
     */
    fun firstSetup(app: AppModel, context: Context): PairModel? {
        firstSetup?.let { return it.takeIf { kept -> kept.noBoxYet } }
        val scope = scope ?: return null
        val scheduler = scheduler ?: return null
        val application = context.applicationContext
        val radio = BuildOverrides.pretendRadio(launched)
            ?: (if (BluetoothRadio.canLook(application)) BluetoothRadio(application) else null)
        // A scan takes its time to hear a box across a room, and no system
        // card looks on the app's behalf: a look lasts twenty seconds here.
        val finder = NearbyFinder(radio, scope, scheduler, patience = { delay(LOOK_MS) })
        val model = PairModel(app, PreferencesDefaults.of(application), nearby = finder)
        if (!model.noBoxYet) return null
        firstSetup = model
        return model
    }

    private const val LOOK_MS = 20_000L

    /** The phone has a home: the first setup is over, and its search with it. */
    fun firstSetupEnded() {
        firstSetup?.nearby?.stop()
        firstSetup = null
    }

    /** A home's devices while their page is open, kept across a rotation with what it found and added. */
    private var devices: Pair<HomeModels, DeviceSetupModel>? = null

    /** Where the phone is, by its clock: its language may be another country's. */
    private val country: String
        get() = Locale.Builder().setRegion(android.icu.util.TimeZone.getRegion(java.util.TimeZone.getDefault().id)).build().getDisplayCountry(Locale.ENGLISH)

    fun deviceSetup(home: HomeModels): DeviceSetupModel =
        devices?.takeIf { it.first === home }?.second ?: DeviceSetupModel(
            home.site,
            country,
            home.site.siteId?.let { model?.sites?.get(it)?.lanHint },
        ).also { devices = home to it }

    fun deviceSetupEnded() {
        devices = null
    }

    /** What is left of a home's setup, kept with the home it is about. */
    private var start: Pair<HomeModels, HomeStartModel>? = null

    fun homeStart(home: HomeModels): HomeStartModel =
        start?.takeIf { it.first === home }?.second ?: HomeStartModel(home.site, country).also { start = home to it }

    /**
     * A debug build's device setup alone, on a pretend box, for a launch
     * that asked for it; null once the owner is done with it.
     */
    private var pretendDevices: DeviceSetupModel? = null
    private var pretendDevicesDone by mutableStateOf(false)

    fun pretendDeviceSetup(): DeviceSetupModel? {
        if (pretendDevicesDone) return null
        pretendDevices?.let { return it }
        val scope = scope ?: return null
        val box = BuildOverrides.pretendDevices(launched) ?: return null
        return DeviceSetupModel(box, scope, { delay(DeviceSetupModel.LOOK_TICK_MS.toLong()) }, country).also { pretendDevices = it }
    }

    fun pretendDeviceSetupEnded() {
        pretendDevices = null
        pretendDevicesDone = true
    }
    private val screens = Screens()

    fun model(activity: Activity, options: LaunchOptions): AppModel = model ?: make(activity, options).also { app ->
        model = app
        made = AppPhase(visible = app::setVisible, glance = app::glance, background = app::suspend)
    }

    /** The scene phase; there once [model] has made the model. */
    val phase: AppPhase get() = checkNotNull(made) { "the app model comes first" }

    private fun make(activity: Activity, options: LaunchOptions): AppModel {
        LaunchClock.install()
        val context = activity.applicationContext
        // The sheets of a ceremony rise over whichever screen is up. This
        // activity is already past its own creation, so it is the first.
        activity.application.registerActivityLifecycleCallbacks(screens)
        screens.seen(activity)
        val scope = MainScope()
        // Ages count from elapsedRealtime, which never steps and counts sleep.
        val scheduler = LiveScheduler(scope, mono = { android.os.SystemClock.elapsedRealtime().toDouble() })
        this.scope = scope
        this.scheduler = scheduler
        launched = options
        val store = KeystoreStore(context)
        val app = AppModel(
            store = store,
            files = SealedFiles(context.noBackupFilesDir, store),
            passkeys = BuildOverrides.passkeys(Passkeys(screens::current)),
            scope = scope,
            scheduler = scheduler,
            build = "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}",
            ua = "FTW Android ${BuildConfig.VERSION_NAME}",
            cloudEndpoint = BuildOverrides.cloudEndpoint,
            // FTW Cloud's WebSocket; the iPhone races QUIC beside it.
            makeSocket = OkHttpWebSocket.factory(BuildOverrides.cloudClient(), context.mainExecutor),
            // Anyone without a box can try a simulated home.
            demo = { SimulatedBox.loopback(it, options.demo) },
        )
        // Approving an assistant or support signs with this phone's key in
        // the Keystore, behind a fingerprint or face.
        app.approvalKeys = ApprovalKeychain(context, store, screens::current)
        AccessWords.biometry = biometricName(context) ?: AccessWords.biometry
        // A paired phone paints its cached home before anything else runs.
        app.launch()
        // `demoCache` lets the demo keep its sealed cache like a paired
        // home, to time a cold start.
        app.demoKeepsCache = options.demoCache
        // `demo` opens the simulated home, as `-FTWDemo YES` does; else a
        // phone with nothing paired opens on pairing, which offers it.
        if (options.openDemo) app.startDemo()
        network = NetworkWatch(context) { app.networkOnline() }
        return app
    }

    /** The name of the phone's own strong biometric setting, as the system words it. */
    private fun biometricName(context: Context): String? = runCatching {
        context.getSystemService(BiometricManager::class.java)
            ?.getStrings(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            ?.settingName
            ?.toString()
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** The newest activity that is still alive, held weakly. */
    private class Screens : Application.ActivityLifecycleCallbacks {
        private var newest: WeakReference<Activity>? = null

        fun current(): Activity? = newest?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

        fun seen(activity: Activity) {
            newest = WeakReference(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = seen(activity)

        override fun onActivityStarted(activity: Activity) = seen(activity)

        override fun onActivityResumed(activity: Activity) = seen(activity)

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) {
            if (newest?.get() === activity) newest = null
        }
    }
}
