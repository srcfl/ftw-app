package energy.ftw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import energy.ftw.app.now.HomeBar
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.HomeTab
import energy.ftw.shared.Words

/**
 * A tab whose screens are not ported yet: its bar, as every tab has it,
 * and one line in the app's language. Its words live here and nowhere
 * else, with no test, so the step that brings the tab deletes them with
 * its stand-in. Delete this file with the last stand-in.
 */
@Composable
internal fun TabStandIn(app: AppModel, home: HomeModels, tab: HomeTab, en: String, sv: String) {
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, tab.title)
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                if (AppWords.language == Words.Language.SV) sv else en,
                style = MaterialTheme.typography.bodyLarge,
                color = Theme.ink2,
                textAlign = TextAlign.Center,
            )
        }
    }
}
