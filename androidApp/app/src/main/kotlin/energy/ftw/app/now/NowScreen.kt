package energy.ftw.app.now

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import energy.ftw.app.HomeRoute
import energy.ftw.app.OutcomeHaptic
import energy.ftw.app.Symbol
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.shownName
import energy.ftw.kit.state.CarsModel
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.NodeWords
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.floor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.OneShotPreDrawListener
import energy.ftw.app.LaunchClock
import energy.ftw.charts.FtwFonts
import energy.ftw.charts.Theme
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.FlowPlan
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.kit.state.NodeReading
import energy.ftw.kit.state.NowFlow
import energy.ftw.kit.state.NowLayout
import energy.ftw.kit.state.SiteModel
import energy.ftw.kit.state.StatusLine
import energy.ftw.kit.state.homeName
import kotlin.math.min

/**
 * Now, the first screen, read at a glance and never scrolled: the energy
 * flowing through the home right now. The title is the home's name, and
 * the status line under it says whether this is now and who controls the
 * home. The flow takes its height from the screen (`NowLayout`) and sits in
 * the middle of the room, so nothing moves when the box answers.
 *
 * The stream drives it. The models are snapshot state, so a reading
 * recomposes what read it, once: the readings are derived from the models
 * and recompose this screen only when they change. The ring's frames run
 * in its draw phase and never reach this function. While Now is on screen
 * it asks for the prices and the box's mode, as the iPhone's Now does.
 */
@Composable
internal fun NowScreen(app: AppModel, home: HomeModels, open: (HomeRoute) -> Unit = {}) {
    val site = home.site
    val readings by remember(home) { derivedStateOf { nowReadings(site, home.loadpoints) } }
    DisposableEffect(home) {
        home.prices.activate()
        home.nodes.mode.activate()
        onDispose {
            home.prices.deactivate()
            home.nodes.mode.deactivate()
        }
    }
    // The first content is the first reading on screen, from the cache or
    // the box, not the bare shape before it: marked as the frame that
    // shows it draws.
    val content by remember(home) { derivedStateOf { site.session.fields.isNotEmpty() } }
    if (content) {
        val view = LocalView.current
        val activity = LocalActivity.current
        DisposableEffect(view) {
            val drawn = OneShotPreDrawListener.add(view) {
                LaunchClock.mark(LaunchClock.FIRST_CONTENT)
                LaunchClock.reportFullyDrawn {
                    activity?.reportFullyDrawn()
                    activity != null
                }
            }
            onDispose { drawn.removeListener() }
        }
    }
    // The car row's place follows the ring's: the car's corner and its row
    // come and go together, from the same nodes.
    val hasCar = readings.any { it.node == EnergyNode.CAR }
    val loadpoints = home.loadpoints
    // The car on the ring opens the car itself, on the charger with a car on
    // it, so Charge now is one tap from Now (xorath, 6 Nov 2026).
    val openCar = { open(HomeRoute.Car(loadpoints.points.firstOrNull { it.pluggedIn }?.id)) }
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, app.homeName)
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val least = FlowPlan.least(readings.map { it.node })
                val layout = NowLayout.of(maxHeight.value.toDouble(), least)
                // A drawing with fixed places: its figures grow with the text to
                // the iPhone's largest standard size, then hold.
                TextCap(FLOW_MOST) {
                    FlowDiagram(
                        readings, site.lastFrameAtMs, Modifier.widthIn(max = READABLE).fillMaxWidth().height(layout.flow.dp),
                        onCar = openCar, car = carActions(site, loadpoints), onNode = { open(HomeRoute.Node(it)) },
                    )
                }
            }
            if (hasCar) NowCarRow(home, open, Modifier.widthIn(max = READABLE).fillMaxWidth())
        }
    }
    // The ring's car plays the outcome of a command from its menu, once.
    OutcomeHaptic((loadpoints.points.firstOrNull { it.pluggedIn } ?: loadpoints.points.firstOrNull())?.let { loadpoints.holdOutcome(it)?.tone })
}

/** The charger with a car in it, else the first, and what a long press on the car may do with it. */
@Composable
private fun carActions(site: SiteModel, loadpoints: LoadpointsModel): CarActions? {
    val scope = rememberCoroutineScope()
    val lp = loadpoints.points.firstOrNull { it.pluggedIn } ?: loadpoints.points.firstOrNull() ?: return null
    if (!site.canConfigure || !site.heardFromBox || !lp.pluggedIn || loadpoints.holdSending(lp)) return null
    val paused = EVText.isPaused(lp)
    val holding = EVText.isHolding(lp)
    return CarActions(
        chargeNow = if (holding) null else ({ scope.launch { loadpoints.chargeNow(lp) } }),
        pause = if (paused) null else ({ scope.launch { loadpoints.pause(lp) } }),
        backToPlan = if (holding || paused || lp.manualRestoreUnconfirmed) ({ scope.launch { loadpoints.backToPlan(lp) } }) else null,
    )
}

/** What the car row under the ring says, and where it goes. */
internal data class CarLine(
    val title: String,
    val detail: String,
    /** The level is FTW's assumption or estimate, not the car's. */
    val guessed: Boolean,
    val plugged: Boolean,
    val route: HomeRoute,
)

/**
 * The car under the ring: on a box that keeps cars, the car by name with
 * its goal and level; on one that does not, the charger's car. Null before
 * there is a charger or a car.
 */
internal fun carLine(home: HomeModels): CarLine? {
    val cars = home.cars
    val chargers = home.loadpoints
    val now = home.site.minuteMs
    val zone = chargers.zone
    val at = Instant.ofEpochMilli(floor(now).toLong())
    val car = if (cars.keepsCars) cars.ordered.firstOrNull() else null
    if (car != null) {
        val level = cars.level(car)
        val goal = car.goal?.let { CarsModel.schedule(it, now, zone) }
        return CarLine(
            title = goal?.let { "${car.shownName} · ${EVText.goal(it, at, zone)}" } ?: car.shownName,
            detail = level?.let { "${CarText.percent(it)} · ${CarText.origin(it, now, zone)}" } ?: CarWords.text("Level unknown"),
            guessed = level?.guessed == true,
            plugged = cars.charger(of = car)?.pluggedIn == true,
            route = HomeRoute.Car(car.id),
        )
    }
    val lp = chargers.points.firstOrNull { it.pluggedIn } ?: chargers.points.firstOrNull() ?: return null
    val level = chargers.carLevel
    val guessed = level?.origin in setOf(EVText.Level.Origin.ASSUMED, EVText.Level.Origin.ESTIMATED, EVText.Level.Origin.UNCONFIRMED)
    val goal = lp.schedule?.let { EVText.goal(it, at, zone) } ?: NodeWords.text("No goal")
    return CarLine(
        title = "${NodeWords.text("Car")} · $goal",
        detail = level?.let { "${if (guessed) "≈\u00A0" else ""}${AppWords.percent(it.pct)} · ${EVText.originShort(it, zone)}" }
            ?: if (lp.pluggedIn) CarWords.text("Level unknown") else NodeWords.text("Not plugged in"),
        guessed = guessed,
        plugged = lp.pluggedIn,
        route = HomeRoute.Car(lp.id),
    )
}

/**
 * The car under the ring: its goal and its level, and a door into the
 * car's view. The row is there whenever the ring has a car, from the cache
 * on frame one, and holds the shape of its two lines until the box has
 * said, so the page never moves when the cars arrive.
 */
@Composable
private fun NowCarRow(home: HomeModels, open: (HomeRoute) -> Unit, modifier: Modifier = Modifier) {
    val line = carLine(home)
    val shown = line ?: CarLine(NodeWords.text("Car"), CarWords.text("Level unknown"), guessed = false, plugged = false, route = HomeRoute.Car(null))
    val live = home.site.isLive
    val tint by animateColorAsState(if (live) Theme.car else Theme.ink3, Theme.spring(), label = "car")
    Row(
        modifier
            .padding(top = 8.dp)
            .heightIn(min = 48.dp)
            .clickable(enabled = line != null, role = Role.Button) { open(shown.route) }
            .semantics(mergeDescendants = true) {}
            .testTag("now.car"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            NodeSymbols.of(if (shown.plugged) NodeLook.Symbol.CAR_CHARGING else NodeLook.Symbol.CAR),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.width(32.dp).height(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).alpha(if (line == null) 0.35f else 1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // One line each; at the largest sizes the words wrap rather than end in "…".
            val wrap = LocalDensity.current.fontScale >= 1.8f
            Text(
                shown.title,
                style = TextStyle(fontFamily = FtwFonts.figure, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                color = Theme.ink,
                maxLines = if (wrap) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                shown.detail,
                style = TextStyle(fontFamily = FtwFonts.figure, fontSize = 13.sp, fontFeatureSettings = "tnum"),
                color = if (shown.guessed) Theme.ink3 else Theme.ink2,
                maxLines = if (wrap) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(14.dp))
    }
}

/** What the drawing shows: the stream's readings, or the bare shape of a home before the first one. */
internal fun nowReadings(site: SiteModel, loadpoints: LoadpointsModel): List<NodeReading> =
    if (site.session.fields.isEmpty() && site.kept?.nodes.isNullOrEmpty()) NowFlow.skeleton else NowFlow.readings(site, loadpoints)

/**
 * Lets the text in [content] follow the font scale up to [most] times,
 * then hold: the flow has fixed places and the bar a fixed height, as the
 * iPhone caps them at its largest standard sizes.
 */
@Composable
internal fun TextCap(most: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= most) {
        content()
    } else {
        CompositionLocalProvider(LocalDensity provides Density(density.density, min(density.fontScale, most)), content = content)
    }
}

/** The widest Now gets, as on iPhone. */
private val READABLE = 640.dp

/** The flow's text grows to about the iPhone's xxxLarge: 1.35 times. */
private const val FLOW_MOST = 1.35f

/** The bar's to about xxLarge: 1.25 times. */
internal const val BAR_MOST = 1.25f
