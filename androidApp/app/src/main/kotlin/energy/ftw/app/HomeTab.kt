package energy.ftw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.about.HelpSection
import energy.ftw.app.about.bundledSource
import energy.ftw.app.about.canRemove
import energy.ftw.app.now.HomeBar
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.app.car.C
import energy.ftw.kit.format.shownName
import energy.ftw.kit.state.HomeName
import energy.ftw.kit.state.HomeTab
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.homeName
import energy.ftw.kit.state.homes
import energy.ftw.shared.PriceShown
import energy.ftw.shared.SessionPhase

/**
 * Settings, the fourth tab: the home itself, in the system's grouped list.
 * The box's version under the home's name, and the switch for sharing
 * with FTW research (its one-time ask stands on Now); help; then the homes on
 * this phone, this phone's own settings, the look and what FTW is. The twin of
 * `HomeTabView` in appleApp/FTW/UI/HomeTab.swift.
 *
 * Left out until their steps land, with no empty row: assistants and
 * support (A7), notifications (A8), and the watch, which is the
 * iPhone's alone. A later step adds its group to the list below, in the
 * iPhone's order: access and notifications between [ThisHome] and [Homes].
 */
@Composable
internal fun HomeTabView(app: AppModel, home: HomeModels, open: (HomeRoute) -> Unit) {
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, HomeTab.HOME.title)
        GroupedList {
            item { ThisHome(app, home, open) }
            if (home.research.rowShown) item { ResearchRow(home.research) }
            item { HelpSection() }
            item { Homes(app) }
            item { ThisPhone(app, open) }
            item { PriceGroup(home) }
            item { Look() }
            item { AboutGroup(app, open) }
        }
    }
    // The research choice paints from the phone's copy; the box's answer,
    // asked at most every five minutes, corrects it.
    val streaming = home.site.session.phase == SessionPhase.STREAMING
    LaunchedEffect(home, streaming) { home.research.load(maxAgeMs = 300_000.0) }
    // Whether a plan waits to be turned on, for its row.
    LaunchedEffect(home, streaming, home.site.canConfigure && home.site.hasPassthrough) { AppProcess.homeStart(home).load() }
}

/**
 * The home's name over the box's version. How the home is run is changed
 * in Plan, the one place for the mode and the planning style.
 */
@Composable
private fun ThisHome(app: AppModel, home: HomeModels, open: (HomeRoute) -> Unit) {
    val start = AppProcess.homeStart(home)
    val uri = LocalUriHandler.current
    Group(
        header = app.homeName,
        rows = listOf(
            if (home.cars.keepsCars) {
                {
                    ListRow(
                        C("Cars"),
                        symbol = Symbol.CAR_SIDE,
                        value = home.cars.cars.joinToString(", ") { it.shownName },
                        chevron = true,
                        modifier = Modifier.testTag("settings.cars"),
                    ) { open(HomeRoute.Cars) }
                }
            } else {
                null
            },
            { BoxVersionRow(home.version) { open(HomeRoute.Version) } },
            // An owner's, in a real home, while a battery waits for its
            // plan: the simulated home and a phone that may only look never
            // have the row.
            if (start.turnsOnPlan) {
                { ListRow(L("Turn on the plan"), symbol = Symbol.BOLT, modifier = Modifier.testTag("settings.plan")) { app.setUp(AppModel.HomeSetup.PLAN) } }
            } else {
                null
            },
            // Where a device is added, whenever one is new: the box's own
            // page, which the app opens and never stands in for.
            if (start.pointsToBoxPage) {
                {
                    ListRow(L("Open the box's page"), symbol = Symbol.OPEN, modifier = Modifier.testTag("settings.page")) {
                        runCatching { uri.openUri(AppProcess.boxDevicesPage(home)) }
                    }
                }
            } else {
                null
            },
        ),
        footer = if (start.pointsToBoxPage) {
            { FooterText(L("New devices are added on the box's page, on your home Wi-Fi.")) }
        } else {
            null
        },
    )
}

/**
 * The homes this phone holds, the open one ticked. Tap one to open it;
 * "Pair a home" opens pairing over the home.
 */
@Composable
private fun Homes(app: AppModel) {
    // The store is read once per home that opens, not on every frame.
    val homes = remember(app.home) { runCatching { app.homes }.getOrDefault(emptyList()) }
    Group(
        header = NodeWords.text("Homes"),
        rows = homes.map { h ->
            @Composable {
                val current = !app.isDemo && app.site?.siteId == h.siteId
                ListRow(HomeName.title(h.label), trailing = if (current) {
                    { Icon(Symbol.CHECK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(20.dp)) }
                } else {
                    null
                }) { app.open(h.siteId) }
            }
        } + listOf<@Composable () -> Unit> {
            ListRow(CloudWords.text("Pair a home"), symbol = Symbol.QR, modifier = Modifier.testTag("homes.pair")) { app.pairingAnother = true }
        },
    )
}

/** FTW Cloud and removing this phone, for a paired home. The demo has neither. */
@Composable
private fun ThisPhone(app: AppModel, open: (HomeRoute) -> Unit) {
    if (app.isDemo) return
    // The store is read once per home that opens, not on every frame.
    val removable = remember(app.home) { canRemove(app) }
    Group(
        header = AboutWords.text("This phone"),
        rows = listOf(
            { ListRow(CloudWords.text("FTW Cloud"), symbol = Symbol.CLOUD, chevron = true) { open(HomeRoute.CloudSettings) } },
            if (removable) {
                { ListRow(AboutWords.text("Remove this phone"), titleColor = Theme.alarm, chevron = true) { open(HomeRoute.RemovePhone) } }
            } else {
                null
            },
        ),
    )
}

/**
 * Dark, light or the phone's own setting, for this app on this phone. The
 * iPhone's footer, "Widgets and the watch follow the iPhone.", waits for
 * Android's widgets (A9); Android has no watch yet.
 */
/**
 * Which price the app shows, on this phone: the total the household pays,
 * or the spot price without the grid fee and tax, each with or without
 * VAT. The footer names what is shown, so a price is never read under the
 * wrong name. The strip, the plan and the price view read the same choice
 * ([PriceChoice]). The iPhone's footer also says the widgets and the watch
 * show it; Android's widgets come with A9.
 */
@Composable
private fun PriceGroup(home: HomeModels) {
    val choice = PriceChoice.of(LocalContext.current)
    val shown = choice.shown
    // Before the box's prices are read, the label names the choice; once
    // they are, it names what they allow.
    val held = home.prices.prices
    val unsaid = held != null && held.vatPermille == null
    val kind = shown.kind(if (unsaid) null else held?.vatPermille ?: 0)
    Group(
        header = L("Price shown"),
        footer = {
            Text(PriceShown.label(kind), style = Theme.mono().copy(letterSpacing = 0.5.sp), color = Theme.ink2)
            if (unsaid && kind != shown.kind(250)) FooterText(L("Your box does not say its VAT rate yet, so FTW shows the price it has and says which."))
        },
        rows = listOf(
            { Box(Modifier.testTag("settings.price.fees")) { SwitchRow(L("With grid fee and tax"), shown.fees) { choice.choose(shown.copy(fees = it)) } } },
            { Box(Modifier.testTag("settings.price.vat")) { SwitchRow(L("With VAT"), shown.vat) { choice.choose(shown.copy(vat = it)) } } },
        ),
    )
}

@Composable
private fun Look() {
    val choice = LocalAppearance.current ?: return
    var picking by remember { mutableStateOf(false) }
    Group(
        rows = listOf {
            Box {
                ListRow(
                    NodeWords.text("Appearance"),
                    symbol = Symbol.HALF,
                    value = choice.value.title,
                    trailing = { Icon(Symbol.UP_DOWN.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("settings.appearance"),
                ) { picking = true }
                DropdownMenu(expanded = picking, onDismissRequest = { picking = false }, containerColor = Theme.raised) {
                    for (a in Appearance.entries) {
                        DropdownMenuItem(
                            text = { Text(a.title, color = Theme.ink) },
                            leadingIcon = {
                                Box(Modifier.size(20.dp)) {
                                    if (a == choice.value) Icon(Symbol.CHECK.vector, contentDescription = null, tint = Theme.ink)
                                }
                            },
                            onClick = {
                                picking = false
                                choice.pick(a)
                            },
                        )
                    }
                }
            }
        },
    )
}

/** What FTW is and how it treats your data, the way out of the demo, and the build. */
@Composable
private fun AboutGroup(app: AppModel, open: (HomeRoute) -> Unit) {
    Group(
        footer = { FooterText("FTW ${bundledSource().versionText}") },
        rows = listOf(
            { ListRow(NodeWords.text("About FTW"), symbol = Symbol.INFO, chevron = true, modifier = Modifier.testTag("menu.about")) { open(HomeRoute.About) } },
            { LinkRow(AboutWords.text("Privacy"), Origin.privacyURL(), symbol = Symbol.PRIVACY) },
            if (app.isDemo) {
                { LinkRow(NodeWords.text("See how to start"), Origin.START_URL, symbol = Symbol.BOX) }
            } else {
                null
            },
            if (app.isDemo) {
                { ListRow(AppWords.text("Exit demo"), symbol = Symbol.EXIT, modifier = Modifier.testTag("demo.exit")) { app.exitDemo() } }
            } else {
                null
            },
        ),
    )
}
