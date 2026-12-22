package energy.ftw.app.now

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import energy.ftw.app.AppProcess
import energy.ftw.app.HomeRoute
import energy.ftw.app.WithStripShape
import energy.ftw.app.PlanStripView
import energy.ftw.app.StripFade
import energy.ftw.charts.HapticOn
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.StripPlace
import energy.ftw.shared.Haptic
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PriceShown
import energy.ftw.shared.PriceStrip
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.charts.PlanStrip
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import energy.ftw.app.ResearchCard
import energy.ftw.shared.SessionPhase
import androidx.compose.runtime.LaunchedEffect
import energy.ftw.app.Symbol
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.shownName
import energy.ftw.kit.state.CarsModel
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
import androidx.compose.ui.platform.LocalContext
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
import energy.ftw.app.PriceChoice
import energy.ftw.charts.FtwFonts
import energy.ftw.charts.PlanStripLayout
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
import kotlinx.coroutines.delay

/**
 * Now, the first screen, read at a glance and never scrolled: the energy
 * flowing through the home right now, and what comes next. The title is
 * the home's name, and the status line under it says whether this is now
 * and who controls the home; the mode changes in Plan. The plan opens the
 * plan, and its price the price.
 *
 * One fixed page, laid out from the height of the screen ([StripPlace]):
 * the plan holds the foot, the flow gets a share of the room above it, and
 * the plan's price row takes a share of what the flow leaves. Each part
 * keeps its size whatever arrives, so nothing moves when the box answers.
 * One exception, once: the research ask ([ResearchCard]) stands over both
 * until the owner answers it, and the page then takes its room back.
 * The strip keeps that height and place on Plan too. In a window wider
 * than it is high the flow and the plan stand side by side instead.
 *
 * The stream drives it. The models are snapshot state, so a reading
 * recomposes what read it, once: the readings are derived from the models
 * and recompose this screen only when they change. The ring's frames run
 * in its draw phase and never reach this function. While Now is on screen
 * it asks for the prices, the box's mode and the plan, as the iPhone's
 * Now does.
 */
@Composable
internal fun NowScreen(app: AppModel, home: HomeModels, open: (HomeRoute) -> Unit = {}) {
    val site = home.site
    val readings by remember(home) { derivedStateOf { nowReadings(site, home.loadpoints) } }
    DisposableEffect(home) {
        home.prices.activate()
        home.nodes.mode.activate()
        home.nodes.plan.activate()
        onDispose {
            home.prices.deactivate()
            home.nodes.mode.deactivate()
            home.nodes.plan.deactivate()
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
    val start = AppProcess.homeStart(home)
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, app.homeName)
        // Asked once, and only of an owner (`ResearchShare.asks`): the flow
        // and the plan share the room under it while it stands. It waits
        // until the home has its devices.
        if (!start.addsDevices) ResearchCard(home.research)
        val actions = carActions(site, loadpoints)
        if (start.addsDevices) {
            // Nothing to draw a flow from yet: the home says where its
            // devices are added, in the flow's place.
            AddDevices(
                Modifier.fillMaxWidth().weight(1f).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = StripPlace.FOOT.dp),
                page = AppProcess.boxSetupPage(home),
            )
            // A device is added outside the app, and nothing tells the app
            // when: while the home asks, the box is asked again every few
            // seconds. The first device ends it.
            LaunchedEffect(home) {
                while (true) {
                    delay(5_000)
                    start.load()
                }
            }
        } else {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 16.dp, end = 16.dp, bottom = StripPlace.FOOT.dp),
            ) {
                val w = maxWidth.value.toDouble()
                val h = maxHeight.value.toDouble()
                WithStripShape(Modifier.fillMaxSize(), hasCar) { strip, car ->
                    NowColumn(w, h, strip, car, readings, home, open, NowCar(openCar, actions))
                }
            }
        }
    }
    // The research choice paints from the phone's copy; the box's answer,
    // asked at most every five minutes, corrects it. The answer plays once.
    val streaming = site.session.phase == SessionPhase.STREAMING
    LaunchedEffect(home, streaming) { home.research.load(maxAgeMs = 300_000.0) }
    // What the home still lacks, asked when the box is there, when it knows
    // this phone as an owner's, and when its first reading comes: a device
    // added from another phone ends the asking here.
    LaunchedEffect(home, streaming, site.canConfigure && site.hasPassthrough, content) { start.load() }
    HapticOn(home.research.answered) { _, answered -> if (answered) Haptic.SUCCESS else null }
    // The ring's car plays the outcome of a command from its menu, once.
    HapticOn((loadpoints.points.firstOrNull { it.pluggedIn } ?: loadpoints.points.firstOrNull())?.let { loadpoints.holdOutcome(it)?.tone }) { _, tone -> tone?.haptic }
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

/**
 * Places Now's two parts by [StripPlace], which Plan reads too: the plan at
 * the foot, at its least height plus what its price row grows by
 * ([NowLayout]), and the flow in the room above. The plan's least height
 * is the same whatever it says, so the places come from the screen and the
 * home's shape alone. A window wider than it is high gets two columns: the
 * flow on the left at the window's height, the plan on the right, centred.
 * Each column, and the single one, is at most [READABLE] wide.
 */
@Composable
private fun NowColumn(width: Double, height: Double, strip: Double, car: Double?, readings: List<NodeReading>, home: HomeModels, open: (HomeRoute) -> Unit, ring: NowCar) {
    val flowLeast = FlowPlan.least(readings.map { it.node })
    if (StripPlace.sideBySide(width, height)) {
        val column = min(READABLE.value.toDouble(), (width - SIDE_GAP) / 2)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(SIDE_GAP.dp, Alignment.CenterHorizontally)) {
            Box(Modifier.width(column.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val layout = NowLayout.of(height, flowLeast)
                TextCap(FLOW_MOST) { FlowDiagram(readings, home.site.lastFrameAtMs, Modifier.fillMaxWidth().height(layout.flow.dp), onCar = ring.open, car = ring.actions, onNode = { open(HomeRoute.Node(it)) }) }
            }
            Box(Modifier.width(column.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                // The plan's own column: its price row takes the height
                // the column leaves it, up to the most it grows to.
                val over = car?.let { it + StripPlace.CAR_GAP } ?: 0.0
                val price = (PlanStripLayout.LEAST_PRICE + height - strip - over).coerceIn(PlanStripLayout.LEAST_PRICE, PlanStripLayout.MOST_PRICE)
                PlanSlot(home, car != null, price, open)
            }
        }
        return
    }
    val place = StripPlace.parts(column = height, strip = strip, car = car, least = flowLeast)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = READABLE).fillMaxWidth().offset(y = place.now.above.dp).height(place.now.flow.dp)) {
            // A drawing with fixed places: its figures grow with the text to
            // the iPhone's largest standard size, then hold.
            TextCap(FLOW_MOST) { FlowDiagram(readings, home.site.lastFrameAtMs, Modifier.fillMaxSize(), onCar = ring.open, car = ring.actions, onNode = { open(HomeRoute.Node(it)) }) }
        }
        Box(Modifier.widthIn(max = READABLE).fillMaxWidth().offset(y = place.planTop.dp).height(place.planHeight.dp)) {
            PlanSlot(home, car != null, place.price, open)
        }
    }
}

/** The ring's car: what a tap opens, and what a long press may do. */
private class NowCar(val open: () -> Unit, val actions: CarActions?)

/**
 * The car row's shape and no words, for Now and the plan to measure where
 * the strip stands under it ([StripPlace]), as the iPhone's
 * `CarRowFace.shape`.
 */
@Composable
internal fun NowCarRowShape() {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).alpha(0f), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(32.dp).height(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(" ", style = TextStyle(fontFamily = FtwFonts.figure, fontSize = 15.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
            Text(" ", style = TextStyle(fontFamily = FtwFonts.figure, fontSize = 13.sp), maxLines = 1)
        }
        Spacer(Modifier.size(14.dp))
    }
}

/**
 * The foot of Now: the car's row where the home has a car, then the plan
 * with its price row at [price]. The car row's place follows the ring's:
 * the car's corner and its row come and go together, from the same nodes.
 */
@Composable
private fun PlanSlot(home: HomeModels, hasCar: Boolean, price: Double, open: (HomeRoute) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(StripPlace.CAR_GAP.dp)) {
        if (hasCar) NowCarRow(home, open, Modifier.fillMaxWidth())
        PlanSection(home, price, open)
    }
}

/** The plan with the price over it, as the iPhone's PlanSection. */
@Composable
private fun PlanSection(home: HomeModels, price: Double, open: (HomeRoute) -> Unit) {
    val site = home.site
    var chosenID by rememberSaveable { mutableStateOf<String?>(null) }
    // The plan marks the minute, not the second: it redraws once a minute
    // however often the clock ticks.
    val minute = site.minuteMs
    // The price this phone shows (Settings › Price shown).
    val choice = PriceChoice.of(LocalContext.current).shown
    val window = home.prices.prices?.let(choice::apply)
    val current = window?.slots?.firstOrNull { minute >= it.startMs && minute < it.startMs + it.durationMs }
    val shown = home.nodes.planShare.shown(nowMs = minute)
    val hasCar = home.loadpoints.points.isNotEmpty()
    val strip = remember(shown.entry, shown.moment, hasCar, window?.slots) { PlanStrip.build(shown.entry, shown.moment, hasCar = hasCar, prices = window?.slots) }
    // The strip stays the plan. Its line says what happens now when that
    // is not the plan.
    val offPlan = if (shown.moment.state == PlanGlance.State.PLAN) home.control.planWords else null
    PlanStripView(
        strip = strip,
        sentence = offPlan?.sentence ?: shown.moment.nextText,
        shorter = offPlan?.shorter ?: shown.moment.nextShorter,
        placeholder = shown.moment.placeholder,
        priceNow = current?.let { PriceStrip.whole(it.totalMinor, window.currency) },
        unit = PriceUnits.unit(window?.currency).label.uppercase(),
        chosenID = chosenID,
        onChoose = { chosenID = it },
        fade = StripFade.make(home.nodes.planShare.before, strip, minute, hasCar),
        opensPlan = { open(HomeRoute.Plan) },
        opensPrice = { open(HomeRoute.Price(null)) },
        sentenceFirst = offPlan != null,
        priceHeight = price,
        priceLabel = window?.let { PriceShown.label(choice.kind(it.vatPermille)) },
        site = site,
    )
}

/** Between the two columns of a wide window, in dp. */
private const val SIDE_GAP = 24.0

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
internal val READABLE = 640.dp

/** The flow's text grows to about the iPhone's xxxLarge: 1.35 times. */
private const val FLOW_MOST = 1.35f

/** The bar's to about xxLarge: 1.25 times. */
internal const val BAR_MOST = 1.25f
