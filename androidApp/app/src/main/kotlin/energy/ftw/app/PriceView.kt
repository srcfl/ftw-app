package energy.ftw.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import energy.ftw.app.now.HomeBar
import energy.ftw.charts.ChartSurface
import energy.ftw.charts.ChartText
import energy.ftw.charts.PriceBarsDrawing
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.ScrubOverlay
import energy.ftw.charts.ScrubTrack
import energy.ftw.charts.Theme
import energy.ftw.kit.format.TimelineLabel
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PriceGlance
import energy.ftw.shared.PriceShown
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId

// The twin of appleApp/FTW/UI/PriceView.swift. The plan's colours on the
// bars and the lines under them read the plan as Now's strip draws it
// (`home.nodes.planShare.entry`).

/**
 * Which price the phone shows, kept in its preferences as the iPhone keeps
 * it in the App Group's defaults, and watched, so the price view, its menu
 * and Settings move together.
 */
internal class PriceChoice private constructor(private val prefs: SharedPreferences) : PriceShown.Defaults {
    override fun bool(key: String): Boolean? = if (prefs.contains(key)) runCatching { prefs.getBoolean(key, true) }.getOrNull() else null

    override fun set(key: String, value: Boolean) {
        prefs.edit { putBoolean(key, value) }
    }

    var shown: PriceShown by mutableStateOf(PriceShown.stored(this))
        private set

    fun choose(next: PriceShown) {
        shown = next
        next.store(this)
    }

    companion object {
        private var made: PriceChoice? = null

        fun of(context: Context): PriceChoice =
            made ?: PriceChoice(context.applicationContext.getSharedPreferences("ftw.price.shown", Context.MODE_PRIVATE)).also { made = it }
    }
}

/**
 * The price: what power costs now as the hero, the next 24 hours as a bar
 * per slot, the day's dearest and cheapest price marked, and what the
 * plan does in each. A finger on the bars gives the hero the slot's price
 * and time, and the lines over the chart what the plan does then. One
 * screen, no cards. The chart takes a little over half the screen's
 * height, or what the rest leaves, never under 240 dp.
 */
@Composable
internal fun PriceView(app: AppModel, home: HomeModels, route: HomeRoute.Price, back: () -> Unit) {
    val scrub = remember { ScrubModel() }
    val clock = ZoneClock.of(ZoneId.systemDefault())
    // The window a finger left; null leaves the chart where it opened.
    var window by remember { mutableStateOf<TimelineWindow?>(null) }
    // The window one move started from, so every event of it transforms that window.
    var panBase by remember { mutableStateOf<TimelineWindow?>(null) }
    val opened = route.dayMs?.let { TimelineWindow.day(it, home.site.nowMs, clock) }
    val shown = (window ?: opened)?.following(home.site.nowMs, clock)
    DisposableEffect(home) {
        home.prices.activate()
        // The days behind, for a chart dragged back off today.
        home.prices.activatePast()
        home.nodes.plan.activate()
        LaunchClock.mark(LaunchClock.FIRST_CONTENT)
        onDispose {
            home.prices.deactivate()
            home.prices.deactivatePast()
            home.nodes.plan.deactivate()
        }
    }
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, route.title, back = back, line = true) {
            // The way back, as a node's timeline has it: there only once the chart has moved off today.
            if (shown?.isToday == false) {
                TextButton(onClick = { window = TimelineWindow.today(home.site.nowMs, clock) }, modifier = Modifier.testTag("price.today")) {
                    Icon(Symbol.BACK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(L("Today"), style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
                }
            }
        }
        val large = LocalDensity.current.fontScale > 1.5f
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val chartMax = if (large) null else maxHeight * 0.55f
            val page = if (large) Modifier.fillMaxWidth().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
            Box(page.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp).widthIn(max = 640.dp)) {
                PriceBody(
                    home, scrub, chartMax?.value?.toDouble(), shown,
                    onPan = { anchor, destination, began, drawn ->
                        if (began || panBase == null) panBase = drawn
                        window = (panBase ?: drawn).transformed(anchor = anchor, destination = destination, magnification = 1.0, nowMs = home.site.nowMs)
                    },
                    onPanEnded = { panBase = null },
                )
            }
        }
    }
}

@Composable
private fun PriceBody(
    home: HomeModels,
    scrub: ScrubModel,
    chartMax: Double?,
    window: TimelineWindow?,
    onPan: (Double, Double, Boolean, TimelineWindow) -> Unit,
    onPanEnded: () -> Unit,
) {
    val context = LocalContext.current
    val choice = remember { PriceChoice.of(context) }
    val site = home.site
    val prices = home.prices
    val held = prices.prices
    if (held == null) {
        Text(L("Reading the prices from your box…"), style = Type.subheadline, color = Theme.ink2, modifier = Modifier.fillMaxWidth())
        return
    }
    // Every slot the phone holds in the window: the days behind and the
    // days ahead as one series, with a slot either side so the first and
    // last bars are whole.
    val from = (window?.fromMs ?: site.nowMs) - 3_600_000
    val to = (window?.toMs ?: (site.nowMs + 24 * 3_600_000)) + 3_600_000
    val shown = choice.shown
    val kind = shown.kind(held.vatPermille)
    val slots = shown.apply(prices.slots(from, to), held.vatPermille)
    PricePage(
        slots = slots,
        vatPermille = held.vatPermille,
        shownWords = if (kind == PriceShown.Kind.TOTAL_WITH_VAT) null else PriceShown.words(kind),
        zone = held.zone,
        currency = held.currency,
        window = window,
        minuteMs = site.minuteMs,
        plan = home.nodes.planShare.entry,
        problem = prices.pastProblem,
        scrub = scrub,
        chartMax = chartMax,
        choice = choice,
        onPan = onPan,
        onPanEnded = onPanEnded,
    )
}

@Composable
private fun PricePage(
    slots: List<PriceSlot>,
    vatPermille: Int?,
    shownWords: String?,
    zone: String,
    currency: String,
    window: TimelineWindow?,
    minuteMs: Double,
    plan: PlanEntry?,
    problem: String?,
    scrub: ScrubModel,
    chartMax: Double?,
    choice: PriceChoice,
    onPan: (Double, Double, Boolean, TimelineWindow) -> Unit,
    onPanEnded: () -> Unit,
) {
    val clock = ZoneClock.of(ZoneId.systemDefault())
    val span = window?.spanMs ?: (24 * 3_600_000.0)
    // Built once per minute or change of prices, window or plan.
    val chart = remember(slots, currency, minuteMs, window, plan) {
        PriceChart.build(
            slots, currency = currency, nowMs = minuteMs, fromMs = window?.fromMs, spanMs = span,
            everyHours = if (span <= 30 * 3_600_000) 3 else if (span <= 60 * 3_600_000) 6 else 12, plan = plan, clock = clock,
        )
    }
    val included = shownWords ?: PriceGlance.text(PriceGlance.included(slots))
    // The window as the chart draws it, so a finger takes it from exactly there.
    val drawn = window ?: TimelineWindow.drawn(chart.grid.fromMs, chart.grid.toMs, minuteMs)
    val behind = drawn.toMs <= minuteMs
    Column(Modifier.fillMaxWidth().then(if (chartMax != null) Modifier.fillMaxSize() else Modifier)) {
        PriceHero(chart, zone, TimelineLabel.window(drawn, minuteMs, clock), scrub)
        // Over the chart, where a thumb on it never covers the words (xorath, 10 Nov 2026).
        if (!chart.isEmpty) PriceReadout(chart, included, plan != null, scrub, vatPermille, choice, Modifier.padding(top = 8.dp))
        // The chart stays whether the window is priced or not: it is what
        // the finger moves through time, so a window with no prices can
        // still be dragged out of.
        // What the rest leaves, up to 0.55 of the screen; what is left after
        // that sits between the chart and the lines under it.
        Box(Modifier.fillMaxWidth().padding(top = 16.dp).then(if (chartMax != null) Modifier.weight(1f) else Modifier)) { Box(
            Modifier
                .fillMaxWidth()
                .then(if (chartMax != null) Modifier.heightIn(min = 240.dp, max = chartMax.dp).fillMaxHeight() else Modifier.height(240.dp))
                .semantics {
                    contentDescription = L("Electricity price")
                    stateDescription = chart.cheapestText
                }
                .testTag("price.chart"),
        ) {
            PriceBarsChart(chart, scrub, onPan = { a, b, began -> onPan(a, b, began, drawn) }, onPanEnded = onPanEnded)
            if (chart.isEmpty) {
                // What the box has, or what stopped it saying: a day it never
                // fetched is empty, and a wire that failed says so.
                Text(
                    if (behind) problem ?: L("No prices for this time.") else L("No prices ahead yet."),
                    style = Type.subheadline,
                    color = Theme.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                )
            }
        } }
        if (!chart.isEmpty) PlanAtThesePrices(chart, " " + PriceUnits.unit(currency).label.uppercase(), Modifier.padding(top = 16.dp))
    }
}

/**
 * "128 öre/kWh", and under it "Now · SE3". Under a finger it gives way to
 * the slot's price and time with no animation.
 */
@Composable
private fun PriceHero(chart: PriceChart, zone: String, dayName: String, scrub: ScrubModel) {
    val span = scrub.span
    val i = scrub.index ?: if (span == null) chart.nowIndex else null
    val spanMean = span?.let { chart.mean(it) }
    // A window behind now has no price "now": at rest it gives that
    // window's own average, and says so.
    val dayMean = if (i == null && span == null) chart.meanShown?.let { chart.meanText } else null
    // A slot with no price yet says so in quiet ink, never a figure.
    val priced = spanMean != null || dayMean != null || (i?.let { chart.minor.getOrNull(it) != null } ?: false)
    val figure = spanMean?.let { chart.figure(it) } ?: i?.let { chart.figure.getOrNull(it) } ?: dayMean ?: "—"
    val resting = if (dayMean != null) NodeWords.format("%@ · average", dayName) else if (zone.isEmpty()) L("Now") else NodeWords.format("Now · %@", zone)
    val word = span?.let { chart.`when`(it) } ?: scrub.index?.let { chart.`when`.getOrNull(it) } ?: resting
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(figure, style = Theme.figure(60.sp).copy(letterSpacing = (-1).sp), color = if (priced) Theme.ink else Theme.ink3, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            Text(chart.unit, style = Type.title3.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium), color = Theme.ink2, maxLines = 1, modifier = Modifier.padding(bottom = 10.dp))
        }
        Text(word, style = Type.headline, color = Theme.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The surface and the finger's layer on the same frame. Mono labels are sized with the text and stop growing where the mono layer stops. */
@Composable
private fun PriceBarsChart(chart: PriceChart, scrub: ScrubModel, onPan: (Double, Double, Boolean) -> Unit, onPanEnded: () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val axis = ChartText.size(10.0, fontScale)
    val kicker = ChartText.size(10.5, fontScale)
    val tag = ChartText.size(11.0, fontScale)
    val frame = PriceBarsDrawing.frame(axis, kicker, tag, listOf(PriceChart.averageWord, chart.meanText) + chart.lines.map { it.label })
    ChartSurface(remember(chart, frame, axis, kicker) { PriceBarsDrawing(chart, frame, axis, kicker) }, Modifier.fillMaxSize())
    ScrubOverlay(
        remember(chart) { ScrubTrack(chart.grid, chart.domain, chart.shown, tags = chart.tag, landmarks = chart.landmarks, bars = true) },
        frame,
        scrub,
        Modifier.fillMaxSize(),
        tagSize = tag,
        spanTag = { r -> chart.`when`(r) + "  " + (chart.mean(r)?.let { NodeWords.format("avg %@", chart.figure(it)) } ?: "—") },
        onPan = onPan,
        onPanEnded = onPanEnded,
    )
}

/**
 * What the plan already read does at these prices, a line per run in the
 * kickers' mono and in the colour of the bars it names, so it is the
 * chart's legend too. Nothing when there is no plan.
 */
@Composable
private fun PlanAtThesePrices(chart: PriceChart, unit: String, modifier: Modifier = Modifier) {
    if (chart.planParts.isEmpty()) return
    val palette = Theme.palette
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = chart.planLine }.testTag("price.plan"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (part in chart.planParts) {
            Text(
                part.text + unit,
                style = Theme.mono(10.5.sp, FontWeight.Medium).copy(letterSpacing = 0.5.sp),
                color = PriceBarsDrawing.hue(part.kind, palette),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Two reserved lines over the chart: at rest the choice of which price it
 * shows, under a finger what the plan does in that slot. The page never
 * moves.
 */
@Composable
private fun PriceReadout(chart: PriceChart, included: String, planned: Boolean, scrub: ScrubModel, vatPermille: Int?, choice: PriceChoice, modifier: Modifier = Modifier) {
    val resting = scrub.span == null && scrub.index == null
    val text = run {
        val r = scrub.span
        if (r != null) {
            val mean = chart.mean(r) ?: return@run included
            val average = NodeWords.format("average %@", chart.figure(mean) + " " + chart.unit)
            return@run if (mean < 0) PriceChart.paidWord + " · " + average else average
        }
        val i = scrub.index ?: return@run included
        val doing = chart.doing.getOrNull(i) ?: ""
        if (doing.isNotEmpty()) doing else if (planned) L("Nothing planned then") else included
    }
    Box(modifier.fillMaxWidth()) {
        Text(
            if (resting) " " else text,
            style = Type.subheadline,
            color = Theme.ink2,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().testTag("chart.readout"),
        )
        PriceChoiceMenu(vatPermille, choice, Modifier.graphicsLayer { alpha = if (resting) 1f else 0f }, enabled = resting)
    }
}

/**
 * Which price the chart shows, chosen over the chart itself as well as in
 * Settings: one choice for the whole phone (xorath, 11 Nov 2026). A menu
 * of its two switches, named by what it shows.
 */
@Composable
private fun PriceChoiceMenu(vatPermille: Int?, choice: PriceChoice, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val shown = choice.shown
    val kind = shown.kind(vatPermille)
    Box(modifier) {
        Row(
            Modifier
                .clickable(enabled = enabled) { open = true }
                .padding(vertical = 6.dp)
                .semantics {
                    contentDescription = L("Price shown")
                    stateDescription = PriceShown.label(kind)
                }
                .testTag("price.choice"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(PriceShown.label(kind), style = Theme.mono().copy(letterSpacing = 0.5.sp), color = Theme.ink)
            Spacer(Modifier.width(6.dp))
            Icon(Symbol.UP_DOWN.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(12.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Theme.raised) {
            for ((label, on, next) in listOf(
                Triple(L("With grid fee and tax"), shown.fees, shown.copy(fees = !shown.fees)),
                Triple(L("With VAT"), shown.vat, shown.copy(vat = !shown.vat)),
            )) {
                DropdownMenuItem(
                    text = { Text(label, color = Theme.ink) },
                    trailingIcon = {
                        // The menu's own checkmarks, not the app's switches.
                        Checkbox(on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = Theme.ink, checkmarkColor = Theme.ground, uncheckedColor = Theme.ink3))
                    },
                    onClick = { choice.choose(next) },
                )
            }
        }
    }
}
