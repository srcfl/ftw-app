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
import energy.ftw.app.HomeRoute
import energy.ftw.app.WithStripShape
import energy.ftw.app.PlanStripView
import energy.ftw.app.StripFade
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.StripPlace
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PriceShown
import energy.ftw.shared.PriceStrip
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.charts.PlanStrip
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
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, app.homeName)
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = 16.dp, bottom = StripPlace.FOOT.dp),
        ) {
            val w = maxWidth.value.toDouble()
            val h = maxHeight.value.toDouble()
            WithStripShape(Modifier.fillMaxSize()) { strip -> NowColumn(w, h, strip, readings, home, open) }
        }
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
private fun NowColumn(width: Double, height: Double, strip: Double, readings: List<NodeReading>, home: HomeModels, open: (HomeRoute) -> Unit) {
    val flowLeast = FlowPlan.least(readings.map { it.node })
    val hasCar = readings.any { it.node == EnergyNode.CAR }
    // The car's row under the ring comes with the car view's port; until
    // then its slot is empty and the strip stands where the iPhone's would
    // with no car. Both Now and the plan read the same height from here.
    val car = nowCarRowHeight(hasCar)
    if (StripPlace.sideBySide(width, height)) {
        val column = min(READABLE.value.toDouble(), (width - SIDE_GAP) / 2)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(SIDE_GAP.dp, Alignment.CenterHorizontally)) {
            Box(Modifier.width(column.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val layout = NowLayout.of(height, flowLeast)
                TextCap(FLOW_MOST) { FlowDiagram(readings, home.site.lastFrameAtMs, Modifier.fillMaxWidth().height(layout.flow.dp)) }
            }
            Box(Modifier.width(column.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                // The plan's own column: its price row takes the height
                // the column leaves it, up to the most it grows to.
                val over = car?.let { it + StripPlace.CAR_GAP } ?: 0.0
                val price = (PlanStripLayout.LEAST_PRICE + height - strip - over).coerceIn(PlanStripLayout.LEAST_PRICE, PlanStripLayout.MOST_PRICE)
                PlanSlot(home, price, open)
            }
        }
        return
    }
    val place = StripPlace.parts(column = height, strip = strip, car = car, least = flowLeast)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = READABLE).fillMaxWidth().offset(y = place.now.above.dp).height(place.now.flow.dp)) {
            // A drawing with fixed places: its figures grow with the text to
            // the iPhone's largest standard size, then hold.
            TextCap(FLOW_MOST) { FlowDiagram(readings, home.site.lastFrameAtMs, Modifier.fillMaxSize()) }
        }
        Box(Modifier.widthIn(max = READABLE).fillMaxWidth().offset(y = place.planTop.dp).height(place.planHeight.dp)) {
            PlanSlot(home, place.price, open)
        }
    }
}

/**
 * The height of Now's car row under the ring, where the home has a car,
 * or null where it has none. Null until the car view's port brings the row
 * (`CarRowFace` on iPhone); Plan reads the same height from here.
 */
internal fun nowCarRowHeight(hasCar: Boolean): Double? = if (hasCar) CAR_ROW_HEIGHT else null

/** No car row on Android's Now yet: it comes with the car view's port, which sets its height. */
private val CAR_ROW_HEIGHT: Double? = null

/**
 * The foot of Now: the car's row where the home has a car (its slot, for
 * the car view's port), then the plan with its price row at [price].
 */
@Composable
private fun PlanSlot(home: HomeModels, price: Double, open: (HomeRoute) -> Unit) {
    // The car's row goes first in this column: its goal and its level, a
    // door into the car's view, [StripPlace.CAR_GAP] over the strip.
    Column(verticalArrangement = Arrangement.spacedBy(StripPlace.CAR_GAP.dp)) {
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
    // The price this phone shows: the iPhone's default until Android has
    // Settings › Price shown.
    val choice = PriceShown()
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
        opensPrice = { open(HomeRoute.Price) },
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
