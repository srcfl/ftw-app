package energy.ftw.app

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
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.FtwTheme
import energy.ftw.kit.state.AppModel
import energy.ftw.shared.Words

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
        val app = AppProcess.model(this, options)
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
 * The app: pairing, or the home's four tabs once a home is open
 * (`RootView`). The app opens dark (Fredrik, 26 Oct 2026, for iPhone)
 * until the person picks another look in Settings.
 */
@Composable
internal fun FtwApp(app: AppModel, launch: Launch, dark: Boolean = true) {
    FtwTheme(dark = dark) { RootView(app, launch) }
}
