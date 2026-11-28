package energy.ftw.app

import androidx.compose.runtime.Composable
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.HomeTab

/**
 * Plan, the second tab. A stand-in until the plan lands (step A6): its bar
 * with the status line, and one quiet line saying so. Replace this file
 * with the port of `appleApp/FTW/UI/PlanView.swift`; the tab calls
 * `PlanView(app, home)` and nothing else.
 */
@Composable
internal fun PlanView(app: AppModel, home: HomeModels) {
    TabStandIn(app, home, HomeTab.PLAN, en = "The plan comes to Android in a later step.", sv = "Planen kommer till Android i ett senare steg.")
}
