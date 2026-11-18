package energy.ftw.app

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.OneShotPreDrawListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import energy.ftw.app.platform.KeystoreStore
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.FtwTheme
import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.carrier.WebSocketFactory
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.LiveScheduler
import energy.ftw.shared.Words
import kotlinx.coroutines.MainScope

/** The one activity. Edge to edge, dark by default, and nothing that waits. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val options = LaunchOptions.of { key -> intent.extras?.let { @Suppress("DEPRECATION") it.get(key) } }
        options.language?.let { Words.preferred = it }
        // Light bar icons over the dark ground until the first frame says otherwise.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val app = AppProcess.model(applicationContext, options)
        // The app's life as the iPhone's scene phase, one for the process.
        val phase = AppProcess.phase
        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> phase.started()
                    Lifecycle.Event.ON_RESUME -> phase.resumed()
                    Lifecycle.Event.ON_PAUSE -> phase.paused()
                    Lifecycle.Event.ON_STOP -> phase.stopped(isChangingConfigurations)
                    else -> Unit
                }
            },
        )
        // What the launch asks for, once per process: the look kept on this
        // phone, which the extra overrides until someone picks, and the
        // screen a home opens on.
        val launch = Launch.once(options, PreferencesDefaults.of(this))
        val appearance = launch.appearance
        setContent {
            val dark = appearance.value.dark(isSystemInDarkTheme())
            // Light bar icons over the dark ground, dark ones over the light.
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            CompositionLocalProvider(LocalAppearance provides appearance) { FtwApp(app, launch, dark) }
        }
        OneShotPreDrawListener.add(window.decorView) { LaunchClock.mark(LaunchClock.FIRST_FRAME) }
    }
}

/**
 * The process's one app model, made by the first activity and kept across
 * a rotation, as the iPhone's `FTWApp` makes its own in `init`, and the
 * one scene phase every activity reports to. Pairing, passkeys and the
 * real socket come with step A3; until then nothing is paired, and the
 * app opens the simulated home, as `-FTWDemo YES` does.
 *
 * The launch extras that shape the model (`demoCache`, `demoQuiet`) are
 * read once per process, from the launch that made it, as the iPhone
 * reads its arguments once per process. A later launch into the same
 * process changes the look and the language, which each activity reads,
 * but not the demo.
 */
internal object AppProcess {
    private var model: AppModel? = null
    private var made: AppPhase? = null

    fun model(context: Context, options: LaunchOptions): AppModel = model ?: make(context, options).also { app ->
        model = app
        made = AppPhase(visible = app::setVisible, glance = app::glance, background = app::suspend)
    }

    /** The scene phase; there once [model] has made the model. */
    val phase: AppPhase get() = checkNotNull(made) { "the app model comes first" }

    private fun make(context: Context, options: LaunchOptions): AppModel {
        LaunchClock.install()
        val scope = MainScope()
        val scheduler = LiveScheduler(scope)
        val store = KeystoreStore(context)
        val app = AppModel(
            store = store,
            files = SealedFiles(context.noBackupFilesDir, store),
            passkeys = null,
            scope = scope,
            scheduler = scheduler,
            build = "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}",
            ua = "FTW Android ${BuildConfig.VERSION_NAME}",
            makeSocket = noSocket,
            // Anyone without a box can try a simulated home.
            demo = { SimulatedBox.loopback(it, options.demo) },
        )
        // A paired phone paints its cached home before anything else runs.
        app.launch()
        // `demoCache` lets the demo keep its sealed cache like a paired
        // home, to time a cold start.
        app.demoKeepsCache = options.demoCache
        if (app.home == null) app.startDemo()
        return app
    }

    /** FTW Cloud's socket comes with pairing (A3); nothing in this build dials one. */
    private val noSocket = WebSocketFactory { _, _ -> throw UnsupportedOperationException("FTW Cloud's socket comes with pairing (step A3)") }
}

/**
 * The app: the home's four tabs once a home is open (`RootView`). The app
 * opens dark (Fredrik, 26 Oct 2026, for iPhone) until the person picks
 * another look in Settings.
 */
@Composable
internal fun FtwApp(app: AppModel, launch: Launch, dark: Boolean = true) {
    FtwTheme(dark = dark) { RootView(app, launch) }
}
