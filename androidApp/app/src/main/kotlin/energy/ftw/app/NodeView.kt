package energy.ftw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.NodeLook
import energy.ftw.app.now.RollingText
import energy.ftw.app.now.TextCap
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Flow
import energy.ftw.kit.format.SavingsGlance
import energy.ftw.kit.format.shownName
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.CarsModel
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.LiveTrace
import energy.ftw.kit.state.NodeLive
import energy.ftw.kit.state.NodeReading
import energy.ftw.kit.state.NowFlow
import energy.ftw.kit.state.Readouts
import energy.ftw.kit.state.freshness
import energy.ftw.kit.state.gridPhases
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.charts.LiveSample
import energy.ftw.shared.charts.LiveSeries
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.ZoneClock
import energy.ftw.wire.protocol.Contract
import java.time.ZoneId
import kotlin.math.max
import kotlinx.coroutines.delay

// The twin of appleApp/FTW/UI/NodeView.swift.

/** Which series a node's history can show: the box's tiles, and the car on its own view, from its hours. */
internal object NodeViewRules {
    fun chartable(node: EnergyNode): List<EnergyNode> = EnergyNode.entries.filter { it != EnergyNode.CAR || node == EnergyNode.CAR }
}

/**
 * One continuous timeline: the box's stored means, the live readings
 * built on them, and its plan or forecast after now. It opens on today;
 * drag through time, pinch to zoom, hold to read across the past, now and
 * what is planned. The same window opens on the whole screen.
 */
@Composable
internal fun NodeView(app: AppModel, home: HomeModels, node: EnergyNode, open: (HomeRoute) -> Unit) {
    val context = LocalContext.current
    val scrub = remember { ScrubModel() }
    val text = remember { PeriodText() }
    val clock = ZoneClock.of(ZoneId.systemDefault())
    // Every node opens on today; a drag or a pinch moves from there. The
    // launch's `timelineHours` and `timelineBackHours` open it elsewhere,
    // for pictures, as the iPhone's `-FTWTimelineHours`.
    var window by remember { mutableStateOf(Launch.current?.timeline(home.site.nowMs) ?: TimelineWindow.today(home.site.nowMs, clock)) }
    var series by remember { mutableStateOf(SeriesChoice.load(context, node)) }
    var enlarged by rememberSaveable { mutableStateOf(false) }
    val models = home.nodes
    DisposableEffect(node) {
        models.history.activate()
        // The same window can pan from stored history into the box's plan or forecast.
        models.plan.activate(forecast = true)
        models.sources.activate(node)
        home.prices.activate()
        if (node == EnergyNode.CAR) models.carEnergy.activate()
        if (node == EnergyNode.HOME) home.savings.activate()
        LaunchClock.mark(LaunchClock.FIRST_CONTENT)
        onDispose {
            models.history.deactivate()
            models.plan.deactivate(forecast = true)
            models.sources.deactivate(node)
            home.prices.deactivate()
            if (node == EnergyNode.CAR) models.carEnergy.deactivate()
            if (node == EnergyNode.HOME) home.savings.deactivate()
        }
    }
    LaunchedEffect(Unit) {
        // The launch's `enlarge` opens the chart on the whole screen, for pictures.
        if (Launch.current?.enlarge == true) {
            delay(1_000)
            enlarged = true
        }
    }
    val large = LocalDensity.current.fontScale > 1.5f
    BoxWithConstraints(Modifier.fillMaxSize().background(Theme.ground)) {
        // The accessibility sizes scroll; every other size is one fixed
        // page, the chart growing to half the screen's height, never more.
        val chartMax = if (large) null else maxHeight / 2
        val page = if (large) Modifier.fillMaxWidth().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
        Column(page.widthIn(max = 640.dp).padding(top = 8.dp).align(Alignment.TopCenter)) {
            TextCap(2f) { NodeHero(home, node, scrub, text, modifier = Modifier.padding(horizontal = 20.dp)) }
            // Series choices keep their room while time moves.
            SeriesChips(node, NodeViewRules.chartable(node), series, { series = it }, Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp))
            // On the fixed page the chart takes the height the rest leaves,
            // from 200 dp up to half the screen; what is left after that
            // sits between the chart and the lines under it, never at the foot.
            Box(Modifier.fillMaxWidth().then(if (chartMax != null) Modifier.weight(1f) else Modifier)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .then(if (chartMax != null) Modifier.heightIn(min = 200.dp, max = chartMax).fillMaxHeight() else Modifier.height(200.dp))
                        .padding(horizontal = 4.dp),
                ) {
                    // A tap opens it on the whole screen; the chart's own layer tells a tap from a scrub.
                    TimelineChartArea(home, node, scrub, window, { window = it }, series, text, Modifier.fillMaxSize(), onTap = { enlarged = true })
                    EnlargeButton(scrub, Modifier.align(Alignment.TopEnd)) { enlarged = true }
                }
            }
            Column {
                TimelineControls(home, node, window, { window = it }, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
                when (node) {
                    EnergyNode.CAR -> CarRow(home, open, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
                    EnergyNode.HOME -> SavingsRow(home, open, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
                    EnergyNode.GRID -> home.site.gridPhases?.let { GridPhasesRow(it, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)) }
                    else -> Unit
                }
                NodeFooter(home, node, titleSaysAge = !home.site.isLive, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp))
            }
        }
    }
    if (enlarged) {
        TimelineFullScreen(home, node, window, { window = it }, series, { series = it }, close = { enlarged = false })
    }
}

/**
 * "1,8 kW" at 60 pt, the way it flows under it in its colour, and the
 * node's second fact on the right. The figure steps as Now's does
 * ([Flow.quantised]), so it rolls only when its digits change. Under a
 * finger on the timeline it gives the exact reading there and its time.
 * The word keeps one size and one line in every state, so nothing under
 * the hero moves. The car view opens on it too, with [followsChart] off.
 */
@Composable
internal fun NodeHero(home: HomeModels, node: EnergyNode, scrub: ScrubModel, text: PeriodText, modifier: Modifier = Modifier, followsChart: Boolean = true) {
    val site = home.site
    val reading = NowFlow.readings(site, home.loadpoints).firstOrNull { it.node == node }
    val live = reading?.freshness?.live ?: false
    // A held point names its evidence: interval mean, observation, plan,
    // forecast or a gap. The separate car plan keeps now here.
    val under = if (followsChart) text.hero(scrub) else null
    val watts = if (under != null) under.watts else reading?.watts?.let { Flow.quantised(it) }
    val word = under?.word ?: reading?.word ?: L("Your box sends no reading for this.")
    val tone = under?.let { Readouts.tone(it.node ?: node, it.signed) } ?: reading?.tone ?: Flow.Tone.MUTED
    val lit = live || under != null
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("node.hero"), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val parts = watts?.let { PowerFormat.parts(it) }
            Row(verticalAlignment = Alignment.Bottom) {
                RollingText(
                    parts?.let { AppWords.decimal(it.text) } ?: "—",
                    value = watts ?: 0.0,
                    style = Theme.figure(60.sp).copy(letterSpacing = (-1).sp),
                    color = if (lit) Theme.ink else Theme.ink3,
                )
                Spacer(Modifier.width(4.dp))
                Text(parts?.unit ?: "", style = Type.title3.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium), color = Theme.ink2, modifier = Modifier.padding(bottom = 10.dp))
            }
            Text(word, style = Type.headline, color = if (lit) Theme.color(tone) else Theme.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        SecondFact(home, node, reading, live)
    }
}

/**
 * The fact beside the figure that only this node has: the battery's level
 * as a ring, the car's level as a ring with its goal and where the level
 * comes from, what the grid costs an hour, or the home's sources.
 */
@Composable
private fun SecondFact(home: HomeModels, node: EnergyNode, reading: NodeReading?, live: Boolean) {
    val site = home.site
    val ringSize = 84.dp * LocalDensity.current.fontScale.coerceAtMost(1.5f)
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (node) {
            EnergyNode.BATTERY -> reading?.levelPct?.let { pct ->
                LevelRing(pct, NodeLook.hue(reading, Theme.palette), lit = live, thickness = 6.dp, glows = true, modifier = Modifier.size(ringSize)) {
                    Text(AppWords.percent(pct), style = Theme.figure(22.sp), color = if (live) Theme.ink else Theme.ink3, maxLines = 1)
                }
            }
            EnergyNode.CAR -> CarFact(home, ringSize)
            EnergyNode.GRID -> {
                val window = home.prices.prices
                val now = site.nowMs
                val slot = window?.slots?.firstOrNull { it.startMs <= now && now < it.startMs + it.durationMs }
                NodeLive.gridCost(site.session.fields[node.fid] ?: 0.0, slot?.totalMinor, window?.currency ?: "SEK")?.let {
                    Text(it, style = Type.headline, color = Theme.ink2)
                }
            }
            EnergyNode.SOLAR -> {
                // This hour against its forecast while the sun is up, and
                // what the rest of today should bring under it; while the
                // sun is down, when it comes back.
                val plan = home.nodes.plan
                val now = site.nowMs
                val forecast = plan.forecastAhead(now).firstOrNull { it.startMs <= now && now < it.startMs + it.durationMs }?.pvW
                val share = NodeLive.solarShare(madeW = reading?.watts ?: 0.0, forecastW = forecast)
                val outlook = NodeLive.solarOutlook(plan.forecast, nowMs = site.minuteMs, zone = ZoneId.systemDefault())
                (share ?: outlook)?.let { Text(it, style = Type.headline, color = Theme.ink2) }
                if (share != null && outlook != null) Text(outlook, style = Type.footnote, color = Theme.ink2)
            }
            EnergyNode.HOME -> {
                Text(L("calculated"), style = Type.headline, color = Theme.ink2)
                val f = site.session.fields
                NodeLive.homeShares(f[Contract.FID.PV_W] ?: 0.0, f[Contract.FID.BATTERY_W] ?: 0.0, f[Contract.FID.GRID_W] ?: 0.0)?.let {
                    ShareBar(it, live, Modifier.size(width = 74.dp, height = 4.dp))
                }
            }
        }
    }
}

/**
 * The car's level as a ring with its goal and where the level comes from:
 * never worked out from power. On a box that keeps cars, the car's own,
 * plugged in or not. The ring and its line are there whether a level is
 * known or not, so the hero keeps its height when one comes.
 */
@Composable
private fun CarFact(home: HomeModels, ringSize: androidx.compose.ui.unit.Dp) {
    val site = home.site
    val zone = home.loadpoints.zone
    val cars = home.cars
    val car = cars.shownCar
    val carLevel = car?.let { cars.level(it) }
    val text: String
    val pct: Double
    val lit: Boolean
    val goal: Double?
    val line: String
    if (cars.keepsCars && car != null && carLevel != null) {
        goal = car.goal?.let { CarsModel.schedule(it, site.minuteMs, zone) }?.let(CarText::goalPct)
        pct = carLevel.pct
        text = CarText.percent(carLevel)
        lit = !carLevel.guessed
        line = CarText.originAndGoal(CarText.origin(carLevel, site.minuteMs, zone), goal)
    } else {
        val level = home.loadpoints.carLevel
        val lp = home.loadpoints.points.firstOrNull { it.pluggedIn } ?: home.loadpoints.points.firstOrNull()
        if (level != null) {
            val guessed = level.origin == EVText.Level.Origin.ASSUMED || level.origin == EVText.Level.Origin.UNCONFIRMED
            goal = lp?.schedule?.let(CarText::goalPct)
            pct = level.pct
            text = (if (guessed) "≈ " else "") + AppWords.percent(level.pct)
            lit = !guessed
            line = CarText.originAndGoal(EVText.originAged(level, site.minuteMs, zone), goal)
        } else {
            goal = null
            pct = 0.0
            text = "—"
            lit = false
            line = CarWords.text("Level unknown")
        }
    }
    LevelRing(pct, Theme.car, lit = lit, thickness = 6.dp, goalPct = goal, glows = false, modifier = Modifier.size(ringSize)) {
        Text(text, style = Theme.figure(22.sp), color = if (lit) Theme.ink else Theme.ink3, maxLines = 1)
    }
    Text(line, style = Type.footnote, color = Theme.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 240.dp))
}

/** The home's power by source, as one 4 pt bar: sun, battery, grid. */
@Composable
private fun ShareBar(shares: NodeLive.Shares, live: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val total = maxWidth.value
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            for ((part, color) in listOf(shares.sun to Theme.solar, shares.battery to Theme.gives, shares.grid to Theme.grid)) {
                if (part > 0.01) {
                    Box(Modifier.width(max(2.0, (total - 2) * part).dp).fillMaxHeight().background(if (live) color else Theme.ink3, CircleShape))
                }
            }
        }
    }
}

/**
 * The way to the chart on the whole screen, in the plot's top right
 * corner, clear of the axis labels in the gutter beside it. It steps aside
 * while a finger is on the chart, so the tag can read.
 */
@Composable
private fun EnlargeButton(scrub: ScrubModel, modifier: Modifier = Modifier, action: () -> Unit) {
    val axis = 10.0 * LocalDensity.current.fontScale.coerceAtMost(Theme.MONO_MOST_SCALE)
    val down = scrub.isDown
    Box(
        modifier
            .padding(end = (4 + axis * 3.8).dp)
            .size(width = 44.dp, height = 20.dp)
            .graphicsLayer { alpha = if (down) 0f else 1f }
            .clickable(enabled = !down, onClick = action)
            .semantics { contentDescription = L("Enlarge the chart") }
            .testTag("node.chart.enlarge"),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Icon(Symbol.ENLARGE.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(14.dp))
    }
}

/**
 * `ENCRYPTED VIA FTW CLOUD · SUNGROW · READS EVERY 1 S`: how the reading reaches the
 * phone, the device behind it, and how often the device itself reads,
 * from its readings. When this node is not live and the title does not
 * already give an age, it starts `○ AS OF 14:05`. One line, so the
 * controls over it never move.
 */
@Composable
internal fun NodeFooter(home: HomeModels, node: EnergyNode, titleSaysAge: Boolean, modifier: Modifier = Modifier) {
    val site = home.site
    val live = home.nodes.live
    val points = live.points(node.fid, sinceMs = site.nowMs - LiveTrace.WINDOW_MS)
    // A value that never changed in the window says nothing of how often
    // the device reads, so the footer does not guess.
    val period = LiveSeries.period(points.map { LiveSample(it.t, it.v) })
    val text = NodeLive.footer(node, site.freshness(node), site.carrier, period, titleSaysAge, site.minuteMs, ZoneId.systemDefault())
    Text(
        text,
        style = Theme.mono(10.sp).copy(letterSpacing = 0.5.sp),
        color = Theme.ink3,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.testTag("node.footer"),
    )
}

/** A row that opens a page: its words, a chevron, and 44 dp to tap. */
@Composable
private fun DoorRow(id: String, open: () -> Unit, modifier: Modifier = Modifier, label: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).clickable(onClick = open).testTag(id),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        label()
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(13.dp))
    }
}

/**
 * The car's one extra row: what it does now, into the car view. On a box
 * that keeps cars, a row per car, the one on a charger first, each with
 * its level, and "Which car?" while a charger asks.
 */
@Composable
private fun CarRow(home: HomeModels, open: (HomeRoute) -> Unit, modifier: Modifier = Modifier) {
    val cars = home.cars
    val loadpoints = home.loadpoints
    val zone = loadpoints.zone
    val style = Type.subheadline
    if (cars.keepsCars && (cars.cars.isNotEmpty() || cars.asking.isNotEmpty() || cars.visitors.isNotEmpty())) {
        Column(modifier) {
            cars.asking.firstOrNull()?.let { asking ->
                DoorRow("node.car.which", { open(HomeRoute.Car(asking.id)) }) {
                    Text(CarWords.text("Which car?") + " · ", style = style, color = Theme.ink)
                    Text(CarText.chargerName(asking), style = style, color = Theme.ink2, maxLines = 1)
                }
            }
            // A visitor's charger, or one whose car the box no longer asks
            // about: still a way into its controls.
            for (lp in cars.visitors) {
                DoorRow("node.car.visitor", { open(HomeRoute.Car(lp.id)) }) {
                    Text(CarWords.text("A visitor's car") + " · ", style = style, color = Theme.ink)
                    Text(EVText.status(lp, zone), style = style, color = Theme.ink2, maxLines = 1)
                }
            }
            for (car in cars.ordered.take(if (cars.asking.isEmpty() && cars.visitors.isEmpty()) 2 else 1)) {
                DoorRow("node.car.open", { open(HomeRoute.Car(car.id)) }) {
                    Text(car.shownName, style = style, color = Theme.ink, maxLines = 1)
                    cars.level(car)?.let { level ->
                        Text("·", style = style, color = Theme.ink3)
                        Text(CarText.percent(level), style = style, color = if (level.guessed) Theme.ink3 else Theme.ink)
                    }
                    Text("·", style = style, color = Theme.ink3)
                    Text(cars.charger(of = car)?.let { EVText.status(it, zone) } ?: CarWords.text("Not plugged in"), style = style, color = Theme.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    } else {
        loadpoints.points.firstOrNull()?.let { lp ->
            DoorRow("node.car.open", { open(HomeRoute.Car(lp.id)) }, modifier) {
                Text(EVText.status(lp, zone), style = style, color = Theme.ink, maxLines = 1)
            }
        }
    }
}

/** The home's one extra row: what it saved yesterday, into the savings view. The row is there before the box answers, so nothing moves when it does. */
@Composable
private fun SavingsRow(home: HomeModels, open: (HomeRoute) -> Unit, modifier: Modifier = Modifier) {
    val style = Type.subheadline
    DoorRow("node.savings.open", { open(HomeRoute.Savings) }, modifier) {
        Text(L("Savings"), style = style, color = Theme.ink2)
        SavingsGlance.row(home.savings.week, home.site.minuteMs, home.prices.currency)?.let {
            Text("·", style = style, color = Theme.ink3)
            Text(it, style = style, color = Theme.ink)
        }
    }
}
