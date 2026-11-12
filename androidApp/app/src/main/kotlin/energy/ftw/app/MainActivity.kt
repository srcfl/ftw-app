package energy.ftw.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import energy.ftw.charts.Palette

/** The one activity. Edge to edge, dark, and nothing that waits. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Light bar icons over the dark ground, in either system look.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent { FtwApp() }
    }
}

/**
 * The app opens dark (Fredrik, 26 Oct 2026, for iPhone). The light ground
 * exists in [Palette]; a choice under Settings comes with that screen. No
 * dynamic colour: colour means energy here, so the phone's wallpaper never
 * tints it.
 */
@Composable
fun FtwApp() {
    val scheme = darkColorScheme(
        background = Palette.groundDark,
        surface = Palette.groundDark,
        onBackground = Palette.inkDark,
        onSurface = Palette.inkDark,
    )
    MaterialTheme(colorScheme = scheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = scheme.background) {
            Box(contentAlignment = Alignment.Center) {
                Text(text = stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
