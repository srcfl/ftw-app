package energy.ftw.app

import android.content.Intent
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
    private lateinit var app: AppModel

    override fun onCreate(savedInstanceState: Bundle?) {
        val options = LaunchOptions.of { key -> intent.extras?.let { @Suppress("DEPRECATION") it.get(key) } }
        options.language?.let { Words.preferred = it }
        // Light bar icons over the dark ground until the first frame says otherwise.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // A debug build's chart gallery, in place of the app (a release has none).
        val galleryMode = options.chartGallery
        val gallery = BuildOverrides.chartGallery
        if (galleryMode != null && gallery != null) {
            setContent {
                val dark = options.dark(isSystemInDarkTheme())
                LaunchedEffect(dark) { bars(dark) }
                FtwTheme(dark = dark) { gallery(galleryMode) }
            }
            return
        }
        app = AppProcess.model(this, options)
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
            LaunchedEffect(dark) { bars(dark) }
            CompositionLocalProvider(LocalAppearance provides appearance) { FtwApp(app, launch, dark) }
        }
        OneShotPreDrawListener.add(window.decorView) { LaunchClock.mark(LaunchClock.FIRST_FRAME) }
        // A link that opened the app, once: not again after a rotation, and
        // not when the app is reopened from the recent screens.
        if (savedInstanceState == null) {
            offerLink(app, intent.action, intent.dataString, fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0)
        }
    }

    /** Light bar icons over the dark ground, dark ones over the light. */
    private fun bars(dark: Boolean) {
        val bars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    /** A link that arrives while the app runs. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!::app.isInitialized) return
        offerLink(app, intent.action, intent.dataString)
    }
}

/**
 * A pairing link (https://app.ftw.energy/p#…) or an assistant's consent
 * link (…/a#…), from the camera, a browser or a message, as the iPhone's
 * universal links arrive (`onOpenURL` in FTWApp.swift). It is an offer,
 * never an instruction: the pairing screen shows the box it names first.
 * Only a link someone opened counts: not a launch from the app's icon, and
 * not the same link again when the app is reopened from the recent screens.
 */
internal fun offerLink(app: AppModel, action: String?, link: String?, fromHistory: Boolean = false) {
    if (action != Intent.ACTION_VIEW || fromHistory) return
    app.offer(link ?: return)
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
