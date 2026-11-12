package energy.ftw.app

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.core.view.OneShotPreDrawListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import energy.ftw.app.now.NowScreen
import energy.ftw.app.platform.KeystoreStore
import energy.ftw.charts.FtwTheme
import energy.ftw.charts.Theme
import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.carrier.WebSocketFactory
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeModels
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
        // The app's life as the iPhone's scene phase: resumed is active,
        // paused is inactive (a glance at the shade or the recents, or the
        // way back), and stopped is the background, which closes the
        // session. A rotation stops this activity without leaving the
        // screen, so it closes nothing.
        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> app.setVisible(true)
                    Lifecycle.Event.ON_PAUSE -> app.glance()
                    Lifecycle.Event.ON_STOP -> if (!isChangingConfigurations) {
                        app.setVisible(false)
                        app.suspend()
                    }
                    else -> Unit
                }
            },
        )
        setContent {
            val dark = options.dark(isSystemInDarkTheme())
            // Light bar icons over the dark ground, dark ones over the light.
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            FtwApp(app, dark)
        }
        OneShotPreDrawListener.add(window.decorView) { LaunchClock.mark(LaunchClock.FIRST_FRAME) }
    }
}

/**
 * The process's one app model, made by the first activity and kept across
 * a rotation, as the iPhone's `FTWApp` makes its own in `init`. Pairing,
 * passkeys and the real socket come with step A3; until then nothing is
 * paired, and the app opens the simulated home, as `-FTWDemo YES` does.
 */
internal object AppProcess {
    private var model: AppModel? = null

    fun model(context: Context, options: LaunchOptions): AppModel = model ?: make(context, options).also { model = it }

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
 * The app: the home's screens once a home is open. Only Now so far. The
 * app opens dark (Fredrik, 26 Oct 2026, for iPhone).
 */
@Composable
internal fun FtwApp(app: AppModel, dark: Boolean = true) {
    FtwTheme(dark = dark) {
        val home = app.home
        if (home == null) {
            // The pairing screen comes with A3.
            Box(Modifier.fillMaxSize().background(Theme.ground))
        } else {
            key(home) { RootView(home) { NowScreen(app, home) } }
        }
    }
}

/**
 * A home's root. Now and the car read the chargers from one model, so a
 * screen appearing asks the box once.
 */
@Composable
private fun RootView(home: HomeModels, content: @Composable () -> Unit) {
    DisposableEffect(home) {
        home.loadpoints.activate()
        onDispose { home.loadpoints.deactivate() }
    }
    content()
}
