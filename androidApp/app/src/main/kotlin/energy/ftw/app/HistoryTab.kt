package energy.ftw.app

import androidx.compose.runtime.Composable
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.HomeTab

/**
 * History, the third tab. A stand-in until the timeline lands (step A5):
 * its bar with the status line, and one quiet line saying so. Replace this
 * file with the port of `appleApp/FTW/UI/HistoryTab.swift`; the tab calls
 * `HistoryTabView(app, home)` and nothing else.
 */
@Composable
internal fun HistoryTabView(app: AppModel, home: HomeModels) {
    TabStandIn(app, home, HomeTab.HISTORY, en = "History comes to Android in a later step.", sv = "Historiken kommer till Android i ett senare steg.")
}
