package energy.ftw.app.now

import androidx.activity.compose.LocalActivity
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
internal fun NowScreen(app: AppModel, home: HomeModels) {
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
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        TextCap(BAR_MOST) { NowBar(app.homeName) { HomeStatusLine(app, home) } }
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val least = FlowPlan.least(readings.map { it.node })
            val layout = NowLayout.of(maxHeight.value.toDouble(), least)
            // A drawing with fixed places: its figures grow with the text to
            // the iPhone's largest standard size, then hold.
            TextCap(FLOW_MOST) {
                FlowDiagram(readings, site.lastFrameAtMs, Modifier.widthIn(max = READABLE).fillMaxWidth().height(layout.flow.dp))
            }
        }
    }
}

/**
 * The line itself, in its own scope so a change of the line recomposes
 * the line and not the screen under it. It reads the clock only to know
 * whether a receipt still holds; nothing on it counts. While it is on
 * screen the home asks its box whether every device does what it was told.
 */
@Composable
private fun HomeStatusLine(app: AppModel, home: HomeModels) {
    DisposableEffect(home) {
        home.control.activate()
        onDispose { home.control.deactivate() }
    }
    val line by remember(app, home) {
        derivedStateOf {
            val site = home.site
            val mode = home.nodes.mode
            StatusLine.make(
                StatusLine.facts(
                    site = site,
                    mode = mode,
                    check = home.control,
                    demo = app.isDemo,
                    // The phone's network watch comes with the real socket (A3).
                    online = true,
                    noCarrier = app.connectHelp != null,
                    receipt = StatusLine.receipt(mode, site.nowMs),
                ),
            )
        }
    }
    StatusLineView(line)
}

/** What the drawing shows: the stream's readings, or the bare shape of a home before the first one. */
internal fun nowReadings(site: SiteModel, loadpoints: LoadpointsModel): List<NodeReading> =
    if (site.session.fields.isEmpty() && site.kept?.nodes.isNullOrEmpty()) NowFlow.skeleton else NowFlow.readings(site, loadpoints)

/** The bar: the home's name over the status line, at the leading edge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NowBar(title: String, line: @Composable () -> Unit) {
    TopAppBar(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    title,
                    style = TextStyle(fontFamily = FtwFonts.figure, fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                    color = Theme.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                line()
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Theme.ground, titleContentColor = Theme.ink),
    )
}

/**
 * Lets the text in [content] follow the font scale up to [most] times,
 * then hold: the flow has fixed places and the bar a fixed height, as the
 * iPhone caps them at its largest standard sizes.
 */
@Composable
private fun TextCap(most: Float, content: @Composable () -> Unit) {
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
private const val BAR_MOST = 1.25f
