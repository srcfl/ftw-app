package energy.ftw.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import energy.ftw.app.demo.DemoHome
import energy.ftw.app.now.NowScreen
import energy.ftw.charts.FtwTheme
import energy.ftw.shared.Words

/** The one activity. Edge to edge, dark by default, and nothing that waits. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val options = LaunchOptions.of(
            string = { intent.getStringExtra(it) },
            int = { key -> if (intent.hasExtra(key)) intent.getIntExtra(key, 0) else null },
        )
        options.language?.let { Words.preferred = it }
        // Light bar icons over the dark ground until the first frame says otherwise.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            val dark = options.dark(isSystemInDarkTheme())
            // Light bar icons over the dark ground, dark ones over the light.
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            FtwApp(dark, options.demoAt)
        }
    }
}

/**
 * The app: Now, fed by the scripted demo home until the simulated box and
 * pairing arrive. The app opens dark (Fredrik, 26 Oct 2026, for iPhone).
 */
@Composable
fun FtwApp(dark: Boolean = true, demoAt: Int = 0) {
    // Kept across a rotation, so the demo goes on where it was.
    val launchMs = rememberSaveable { System.currentTimeMillis().toDouble() }
    val feed = remember(launchMs, demoAt) { DemoHome.feed(demoAt, launchMs) }
    val home by feed.collectAsStateWithLifecycle(initialValue = remember(launchMs, demoAt) { DemoHome.at(0, demoAt, launchMs) })
    FtwTheme(dark = dark) {
        NowScreen(title = DemoHome.name, site = home.site, loadpoints = home.loadpoints, mode = home.mode, demo = true)
    }
}
