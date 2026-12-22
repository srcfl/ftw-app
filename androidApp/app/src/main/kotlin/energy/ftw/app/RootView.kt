package energy.ftw.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import energy.ftw.app.about.AboutView
import energy.ftw.app.car.C
import energy.ftw.app.car.CarSettingsView
import energy.ftw.app.car.CarView
import energy.ftw.app.car.CarsSettingsView
import energy.ftw.app.about.LicenseView
import energy.ftw.app.about.RemovePhoneView
import energy.ftw.app.cloud.CloudConsentView
import energy.ftw.app.cloud.CloudGate
import energy.ftw.app.cloud.CloudSettingsView
import energy.ftw.app.cloud.rememberConsent
import energy.ftw.app.now.HomeBar
import energy.ftw.app.now.NowScreen
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.charts.Theme
import energy.ftw.shared.PlanGlance
import energy.ftw.kit.format.shownName
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.LicenseText
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.HomeTab
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.state.UpdateWords
import kotlinx.coroutines.delay

/**
 * The shell: pairing when there is nothing to show, a link arrived or a
 * home lost its way in, else one home, behind FTW Cloud's terms. Paints from what is on the phone and never waits on
 * the network. The launch's screen applies to the first home alone.
 */
@Composable
internal fun RootView(app: AppModel, launch: Launch) {
    // A debug build's device setup alone, on a pretend box.
    AppProcess.pretendDeviceSetup()?.let { pretend ->
        DeviceSetupView(pretend) { AppProcess.pretendDeviceSetupEnded() }
        return
    }
    CloudGate(app) {
        val home = app.home
        if (app.needsPairing) {
            // A phone with no home starts with Discover, and pairs by QR
            // from there; one with a home or a link in hand has a screen of
            // its own.
            val context = androidx.compose.ui.platform.LocalContext.current
            // A link nobody can read is told on the start, as on iPhone.
            val broken = app.offeredLink?.takeUnless(PairModel::reads)
            val firstSetup = if ((app.offeredLink == null || broken != null) && !app.recovering) AppProcess.firstSetup(app, context) else null
            if (firstSetup != null) {
                if (broken != null) androidx.compose.runtime.LaunchedEffect(broken) { firstSetup.letGoOfBrokenLink() }
                // The camera, the typed code and the passkey they lead to
                // come over the start, and the start comes back under them.
                val still = rememberReduceMotion()
                Crossfade(firstSetup.byCode, animationSpec = tween(if (still) 0 else 220), label = "start") { byCode ->
                    if (byCode) PairView(app, firstSetup, AppProcess.work) else NearbyPairView(firstSetup, AppProcess.work)
                }
            } else {
                // A new link is a new offer, and gets a fresh screen.
                androidx.compose.runtime.key(app.offeredLink) { PairView(app) }
            }
        } else if (home != null) {
            androidx.compose.runtime.LaunchedEffect(home) { AppProcess.firstSetupEnded() }
            // A new home is a new set of tabs: no route, tab or model count
            // carries over from the last one.
            androidx.compose.runtime.key(home) {
                // A part of the home's setup stands over the home while it
                // is open, and the back gesture closes it. The home under
                // it asks its box again what is left when it comes back, and
                // comes back as it was left: the same tab, at the same page.
                val setup = app.setup
                val kept = rememberSaveableStateHolder()
                val start = remember { launch.takeStart() }
                val close = {
                    app.doneSettingUp()
                    AppProcess.deviceSetupEnded()
                }
                BackHandler(enabled = setup != null, onBack = close)
                when (setup) {
                    AppModel.HomeSetup.DEVICES -> DeviceSetupView(AppProcess.deviceSetup(home), onDone = close)
                    AppModel.HomeSetup.PLAN -> PlanSetupView(AppProcess.homeStart(home).plan, close)
                    null -> kept.SaveableStateProvider("home") {
                        HomeView(app, home, start, launch::takeOpenVersion)
                    }
                }
            }
        }
    }
    AssistantLater(app)
}

/**
 * An assistant's consent link, opened or scanned. Access comes to Android
 * with A7; until then the app says so plainly and grants nothing. The
 * iPhone opens the offer's own sheet here.
 */
@Composable
private fun AssistantLater(app: AppModel) {
    if (app.accessLink == null) return
    AlertDialog(
        onDismissRequest = { app.accessLink = null },
        confirmButton = {
            TextButton(onClick = { app.accessLink = null }, modifier = Modifier.testTag("access.later.ok")) {
                Text(NodeWords.text("OK"), color = Theme.ink)
            }
        },
        text = { Text(NodeWords.text("Assistants come in a later build of FTW for Android."), color = Theme.ink) },
        containerColor = Theme.raised,
        modifier = Modifier.testTag("access.later"),
    )
}

/**
 * Where a home can go inside a tab. Each tab's step adds its own routes
 * here (the car, a node, the plan's price) with a [title] and a line in
 * [TabStack]'s `screen`. Settings' pages are here now: the box's version,
 * and what the iPhone shows in About's sheet, which Android pushes onto
 * Settings' own stack.
 */
internal sealed interface HomeRoute {
    /** A tab's own first screen. */
    data object Root : HomeRoute

    /** The box's version, from Settings' row or "A newer FTW is ready". */
    data object Version : HomeRoute

    data object About : HomeRoute

    data class Document(val document: LicenseText.Document) : HomeRoute

    data object RemovePhone : HomeRoute

    data object CloudSettings : HomeRoute

    /** FTW Cloud's terms, to read again from About. */
    data object CloudTerms : HomeRoute

    /** The plan ahead, from Now's strip. */
    data object Plan : HomeRoute


    /** The car view: the car or the charger named by [id], or the first. */
    data class Car(val id: String?) : HomeRoute

    /** Settings › Cars. */
    data object Cars : HomeRoute

    /** One car's page under Settings › Cars. */
    data class CarSettings(val id: String) : HomeRoute

    /** Live, history and the plan for one node of the flow, from the ring. */
    data class Node(val node: EnergyNode) : HomeRoute

    /** One node's view from History's row. */
    data class Day(val node: EnergyNode) : HomeRoute

    /** The price, from the price over Now's strip, the plan or History's row: the day it opens on, midnight to midnight, or null to open where now is. */
    data class Price(val dayMs: Double?) : HomeRoute

    /** What the home saved, from History and the home's node. */
    data object Savings : HomeRoute

    /** The name in the bar, the same as the screen's own title. */
    val title: String
        get() = when (this) {
            Root -> ""
            Version -> UpdateWords.text("Version")
            About -> AboutWords.text("About FTW")
            is Document -> document.title
            RemovePhone -> AboutWords.text("Remove this phone")
            CloudSettings, CloudTerms -> CloudWords.text("FTW Cloud")
            Plan -> PlanGlance.title
            is Car -> L("Car")
            Cars -> C("Cars")
            // The car's own name, which its page reads from the model.
            is CarSettings -> C("Car")
            is Node -> node.title
            is Day -> node.title
            is Price -> L("Electricity price")
            Savings -> L("Savings")
        }

    /**
     * Whether the bar carries the status line. The iPhone shows About and
     * what it opens in a sheet of their own, with a plain title.
     */
    val statusLine: Boolean get() = this == Version || this == Plan || this is Price || this is Car || this is Node || this is Day || this == Savings

    /** A name to keep the stack by across a rotation. */
    val raw: String
        get() = when (this) {
            Root -> "root"
            Version -> "version"
            About -> "about"
            is Document -> "document:${document.rawValue}"
            RemovePhone -> "remove"
            CloudSettings -> "statistics"
            CloudTerms -> "cloud-terms"
            Plan -> "plan"
            is Car -> "car:${id ?: ""}"
            Cars -> "cars"
            is CarSettings -> "car-settings:$id"
            is Node -> "node:${node.raw}"
            is Day -> "day:${node.raw}"
            is Price -> "price:${dayMs?.toLong() ?: ""}"
            Savings -> "savings"
        }

    companion object {
        fun of(raw: String): HomeRoute? = when {
            raw == "root" -> Root
            raw == "version" -> Version
            raw == "about" -> About
            raw.startsWith("document:") -> LicenseText.Document.of(raw.removePrefix("document:"))?.let(::Document)
            raw == "remove" -> RemovePhone
            raw == "statistics" -> CloudSettings
            raw == "cloud-terms" -> CloudTerms
            raw == "plan" -> Plan
            raw.startsWith("car:") -> Car(raw.removePrefix("car:").ifEmpty { null })
            raw == "cars" -> Cars
            raw.startsWith("car-settings:") -> CarSettings(raw.removePrefix("car-settings:"))
            raw.startsWith("node:") -> EnergyNode.entries.firstOrNull { it.raw == raw.removePrefix("node:") }?.let(::Node)
            raw.startsWith("day:") -> EnergyNode.entries.firstOrNull { it.raw == raw.removePrefix("day:") }?.let(::Day)
            raw.startsWith("price:") -> Price(raw.removePrefix("price:").toLongOrNull()?.toDouble())
            raw == "savings" -> Savings
            else -> null
        }

        /**
         * Where a home opens: Now, at its root. The launch extras `tab` and
         * `about` open a tab and a page, as the iPhone's `-FTWTab` and
         * `-FTWAbout` do, so every screen of the demo can be photographed.
         */
        fun initial(options: LaunchOptions): HomeStart {
            val about = options.about?.let { name ->
                when (name) {
                    "about" -> listOf(About)
                    "remove" -> listOf(About, RemovePhone)
                    "statistics" -> listOf(About, CloudSettings)
                    "cloud-terms" -> listOf(About, CloudTerms)
                    else -> LicenseText.Document.of(name)?.let { listOf(About, Document(it)) }
                }
            }
            if (about != null) return HomeStart(HomeTab.HOME, about)
            // A node over Now, as `-FTWNode`: the car is the car's day, as History opens it.
            EnergyNode.entries.firstOrNull { it.raw == options.node }?.let { node ->
                return HomeStart(HomeTab.NOW, listOf(if (node == EnergyNode.CAR) Day(node) else Node(node)))
            }
            return when (options.tab) {
                "price" -> HomeStart(HomeTab.PLAN, listOf(Price(null)))
                "savings" -> HomeStart(HomeTab.HISTORY, listOf(Savings))
                "plan" -> HomeStart(HomeTab.PLAN, emptyList())
                "history" -> HomeStart(HomeTab.HISTORY, emptyList())
                "home", "settings" -> HomeStart(HomeTab.HOME, emptyList())
                "car" -> HomeStart(HomeTab.NOW, listOf(Car(null)))
                "cars" -> HomeStart(HomeTab.HOME, listOf(Cars))
                "version" -> HomeStart(HomeTab.HOME, listOf(Version))
                else -> HomeStart(HomeTab.NOW, emptyList())
            }
        }
    }
}

/** The tab a home opens on and what is open in it. */
internal data class HomeStart(val tab: HomeTab, val path: List<HomeRoute>)

/**
 * One home in four tabs: Now, the plan, History and Settings, with one
 * Material navigation bar. Each tab keeps its own stack, so a page opened
 * in Settings is still open after a look at Now, and a second tap on a tab
 * takes it back to its top. The system's back gesture leaves a page, and
 * at a tab's top goes back to Now, as Android's own apps do; at Now's top
 * it leaves the app. Every model is the home's, built once, so a tab
 * paints at once.
 */
@Composable
internal fun HomeView(app: AppModel, home: HomeModels, start: HomeStart, openVersion: () -> Boolean = { false }) {
    var tab by rememberSaveable { mutableStateOf(start.tab) }
    val stacks = HomeTab.entries.associateWith { t ->
        rememberSaveable(t, saver = stackSaver) { stack(if (t == start.tab) start.path else emptyList()) }
    }
    val tabs = rememberSaveableStateHolder()

    Scaffold(
        containerColor = Theme.ground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            TabBar(tab) { chosen ->
                // A second tap on the open tab takes it back to its top.
                if (chosen == tab) stacks.getValue(chosen).toTop() else tab = chosen
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            tabs.SaveableStateProvider(tab.name) {
                TabStack(app, home, tab, stacks.getValue(tab))
            }
        }
    }
    // At a tab's top the back gesture goes to Now first.
    BackHandler(enabled = tab != HomeTab.NOW && stacks.getValue(tab).size == 1) { tab = HomeTab.NOW }

    // A tap on "A newer FTW is ready" opens the box's version under
    // Settings, over anything open there. Notifications come with A8; the
    // launch extra `openVersion` does the same, once the home is up.
    LaunchedEffect(app.versionAsked) {
        if (!app.versionAsked) return@LaunchedEffect
        app.versionAsked = false
        stacks.getValue(HomeTab.HOME).apply {
            toTop()
            add(HomeRoute.Version)
        }
        tab = HomeTab.HOME
    }
    LaunchedEffect(Unit) {
        if (!openVersion()) return@LaunchedEffect
        delay(1_000)
        app.versionAsked = true
    }
    // Now and the car read the chargers from one model, so a screen
    // appearing asks the box once; the cars after each hello.
    DisposableEffect(home) {
        home.loadpoints.activate()
        home.cars.activate()
        onDispose {
            home.loadpoints.deactivate()
            home.cars.deactivate()
        }
    }
}

/** The four tabs, each with its symbol, filled while chosen. */
@Composable
private fun TabBar(tab: HomeTab, choose: (HomeTab) -> Unit) {
    NavigationBar(containerColor = Theme.ground, contentColor = Theme.ink) {
        for (t in HomeTab.entries) {
            val selected = t == tab
            NavigationBarItem(
                selected = selected,
                onClick = { choose(t) },
                icon = { Icon(Symbol.tab(t.symbol, selected).vector, contentDescription = null) },
                label = { Text(t.title) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Theme.ink, selectedTextColor = Theme.ink, indicatorColor = Theme.raised,
                    unselectedIconColor = Theme.ink2, unselectedTextColor = Theme.ink2,
                ),
                modifier = Modifier.testTag("tab.${t.name.lowercase()}"),
            )
        }
    }
}

/**
 * One tab's stack: its root, and every route a home's screens open. The
 * system's back gesture pops it, with Android's predictive animation.
 */
@Composable
private fun TabStack(app: AppModel, home: HomeModels, tab: HomeTab, stack: SnapshotStateList<HomeRoute>) {
    val open: (HomeRoute) -> Unit = { route -> stack.open(route) }
    val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    NavDisplay(
        backStack = stack,
        onBack = back,
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
        entryProvider = { route ->
            NavEntry(route, contentKey = route.raw) { r ->
                when (r) {
                    HomeRoute.Root -> when (tab) {
                        HomeTab.NOW -> NowScreen(app, home, open)
                        HomeTab.PLAN -> PlanView(app, home, openPrice = { open(HomeRoute.Price(null)) }, openCar = { open(HomeRoute.Car(it)) })
                        HomeTab.HISTORY -> HistoryTabView(app, home, open)
                        HomeTab.HOME -> HomeTabView(app, home, open)
                    }
                    HomeRoute.Version -> Page(app, home, r, back) { BoxVersionView(home.version) }
                    HomeRoute.About -> Page(app, home, r, back) { AboutView(app, open) }
                    is HomeRoute.Document -> LicenseView(app, home, r.document, back)
                    // Removing this phone ends at the tab's top, as on iPhone.
                    HomeRoute.RemovePhone -> Page(app, home, r, back) { RemovePhoneView(app) { stack.toTop() } }
                    HomeRoute.CloudSettings -> Page(app, home, r, back) { CloudSettingsView(app) }
                    HomeRoute.CloudTerms -> Page(app, home, r, back) { CloudConsentView(app, rememberConsent()) }
                    HomeRoute.Plan -> PlanView(app, home, back = back, openPrice = { open(HomeRoute.Price(null)) }, openCar = { open(HomeRoute.Car(it)) })
                    is HomeRoute.Car -> Page(app, home, r, back) { CarView(app, home, r.id) }
                    // The car on the ring opens the car itself; History's row opens its day.
                    is HomeRoute.Node -> if (r.node == EnergyNode.CAR) {
                        Page(app, home, r, back) { CarView(app, home, home.loadpoints.points.firstOrNull { it.pluggedIn }?.id) }
                    } else {
                        Page(app, home, r, back) { NodeView(app, home, r.node, open) }
                    }
                    is HomeRoute.Day -> Page(app, home, r, back) { NodeView(app, home, r.node, open) }
                    is HomeRoute.Price -> PriceView(app, home, r, back)
                    HomeRoute.Savings -> Page(app, home, r, back) { SavingsView(home) }
                    HomeRoute.Cars -> Page(app, home, r, back) { CarsSettingsView(home.cars) { id -> open(HomeRoute.CarSettings(id)) } }
                    is HomeRoute.CarSettings -> Column(Modifier.fillMaxSize().background(Theme.ground)) {
                        HomeBar(app, home, home.cars.car(r.id)?.shownName ?: C("Car"), back = back, line = false)
                        CarSettingsView(home.cars, r.id, back)
                    }
                }
            }
        },
    )
}

/** A pushed page: its bar with the way back, then the page. */
@Composable
internal fun Page(
    app: AppModel,
    home: HomeModels,
    route: HomeRoute,
    back: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, route.title, back = back, line = route.statusLine, actions = actions)
        content()
    }
}

private fun stack(path: List<HomeRoute>): SnapshotStateList<HomeRoute> = mutableStateListOf<HomeRoute>(HomeRoute.Root).apply { addAll(path) }

/** Back to the tab's own first screen. */
private fun SnapshotStateList<HomeRoute>.toTop() {
    if (size > 1) removeRange(1, size)
}

/** Open [route], or go back to it when it is already open: each page once. */
private fun SnapshotStateList<HomeRoute>.open(route: HomeRoute) {
    val at = indexOf(route)
    if (at >= 0) removeRange(at + 1, size) else add(route)
}

private val stackSaver = listSaver<SnapshotStateList<HomeRoute>, String>(
    save = { s -> s.map { it.raw } },
    restore = { raws -> stack(raws.mapNotNull(HomeRoute::of).filter { it != HomeRoute.Root }) },
)
