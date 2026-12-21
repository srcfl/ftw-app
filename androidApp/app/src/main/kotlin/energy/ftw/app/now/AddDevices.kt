package energy.ftw.app.now

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.L
import energy.ftw.app.SetupProminent
import energy.ftw.app.SetupQuiet
import energy.ftw.app.Symbol
import energy.ftw.app.Type
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.Origin

/**
 * A paired home with no device yet, as a new box's is: what FTW needs, and
 * where it is given. The app adds no device. The box's own page does, on
 * the home's network, and so does an assistant the owner has let in. [page]
 * is the box's guide, on its own page. The twin of `AddDevices` in
 * appleApp/FTW/UI/NowView.swift.
 */
@Composable
internal fun AddDevices(modifier: Modifier, page: String) {
    val uri = LocalUriHandler.current
    BoxWithConstraints(modifier.testTag("start.devices")) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 480.dp)
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(88.dp).background(Theme.solar.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Symbol.WAVES.vector, contentDescription = null, tint = Theme.solar, modifier = Modifier.size(40.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(L("Add your devices"), style = Type.title3.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold), color = Theme.ink, textAlign = TextAlign.Center)
                Text(
                    L("FTW shows your home once it reads your inverter, battery, meter or charger."),
                    style = Type.body,
                    color = Theme.ink2,
                    textAlign = TextAlign.Center,
                )
                Text(
                    L("Add them on the box's page, on your home Wi-Fi, or ask your AI assistant."),
                    style = Type.body,
                    color = Theme.ink2,
                    textAlign = TextAlign.Center,
                )
            }
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // A phone with no browser has nowhere to open it: the tap
                // is then nothing, not a crash.
                SetupProminent(L("Open the box's page"), "start.page") { runCatching { uri.openUri(page) } }
                SetupQuiet(AboutWords.text("Ask your AI assistant"), "start.assistant") { runCatching { uri.openUri(Origin.assistantURL()) } }
            }
        }
    }
}
