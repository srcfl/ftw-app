package energy.ftw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.Theme
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.NodeWords

/**
 * A phone with no home: a stand-in for the pairing screen until it is
 * ported (the step after A3's platform half). It shows what the iPhone's
 * pairing screen offers besides the QR, in its words: the live demo, or,
 * in a build without one, that the person connects their own box. Removing
 * this phone and leaving the demo with no home paired end here, never on
 * an empty screen. Replace this file with the port of
 * `appleApp/FTW/UI/PairView.swift`; `RootView` calls `PairView(app)`.
 */
@Composable
internal fun PairView(app: AppModel) {
    Column(
        Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.Start,
    ) {
        if (!app.canDemo) {
            Text(NodeWords.text("Connect your own box."), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
            return@Column
        }
        Text(NodeWords.text("Interactive demo").uppercase(), style = Theme.mono(11.sp).copy(letterSpacing = 0.5.sp), color = Theme.ink2)
        Text(NodeWords.text("See a home running"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
        Text(
            NodeWords.text("Explore live solar, battery, grid, prices and EV charging. The data is simulated and nothing is saved."),
            style = MaterialTheme.typography.bodyLarge,
            color = Theme.ink2,
        )
        Button(
            onClick = { app.startDemo() },
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(containerColor = Theme.ink, contentColor = Theme.ground),
            modifier = Modifier.widthIn(max = READABLE).fillMaxWidth().heightIn(min = 48.dp).testTag("pair.demo"),
        ) { Text(NodeWords.text("Try the live demo"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
    }
}
