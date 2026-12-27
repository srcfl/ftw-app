package energy.ftw.app

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.HomeBar
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.HapticOn
import energy.ftw.charts.PlanStripLayout
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ControlWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.AwayModel
import energy.ftw.app.now.NowCarRowShape
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.FlowPlan
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.ModeModel
import energy.ftw.kit.state.ModeWords
import energy.ftw.kit.state.NodeModels
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.NowFlow
import energy.ftw.kit.state.StripPlace
import energy.ftw.kit.state.drawn
import energy.ftw.shared.Haptic
import energy.ftw.shared.PlanEntry
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.PriceShown
import energy.ftw.shared.PriceStrip
import energy.ftw.shared.PriceUnits
import energy.ftw.shared.Prices
import energy.ftw.shared.charts.PlanDial
import energy.ftw.shared.charts.PlanPass
import energy.ftw.shared.charts.PlanStrip
import java.time.Instant
import kotlin.math.ceil

/**
 * The plan, the second tab, and from Now's strip: the next twelve hours
 * round the plan dial, a clock that a finger winds on into the rest of the
 * plan, or the whole plan the box sent in lanes, then each thing the box
 * means to do, when, and why, in the box's own reasons. The dial is the
 * default; the lanes are one tap away in the bar, and the phone keeps the
 * viewer's choice. The mode and the planning style change here alone.
 *
 * On the dial the first screen is the dial over Now's strip, at Now's
 * height and in Now's place ([StripPlace], Hannes, 21 Nov 2026), so a
 * switch between the two tabs leaves the strip where it was. The rest
 * follows under it as the page scrolls.
 */
@Composable
internal fun PlanView(
    app: AppModel,
    home: HomeModels,
    back: (() -> Unit)? = null,
    openPrice: (() -> Unit)? = null,
    /** The car's view, once it is on Android; null keeps the car's row plain. */
    openCar: ((String) -> Unit)? = null,
) {
    val models = home.nodes
    val context = LocalContext.current
    var style by remember { mutableStateOf(PlanStyle.stored(context)) }
    var choosingMode by rememberSaveable { mutableStateOf(false) }
    var holds by remember { mutableStateOf(false) }
    DisposableEffect(home) {
        // The forecast gives the dial its sky: the same read the sun's and
        // the home's views make.
        models.plan.activate(forecast = true)
        models.mode.activate()
        // Home or Away, for the mode's row.
        home.away.activate()
        home.prices.activate()
        LaunchClock.mark(LaunchClock.FIRST_CONTENT)
        onDispose {
            models.plan.deactivate(forecast = true)
            models.mode.deactivate()
            home.away.deactivate()
            home.prices.deactivate()
        }
    }
    // A command answers once, when the box says what it did: here, so it
    // plays with the mode sheet open or closed, and only here.
    HapticOn(models.mode.outcome?.tone) { _, tone -> tone?.haptic }
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, PlanGlance.title, back = back, actions = {
            StylePicker(style) { next ->
                style = next
                PlanStyle.keep(context, next)
            }
        })
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val page = maxWidth.value.toDouble() to maxHeight.value.toDouble()
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState(), enabled = !holds)
                    .padding(horizontal = 16.dp, vertical = INSET.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    PlanBody(home, models, style, page, chooseMode = { choosingMode = true }, holds = { holds = it }, openPrice = openPrice, openCar = openCar)
                }
            }
        }
    }
    if (choosingMode) ModeSheet(models.mode, home.away, models.planShare) { choosingMode = false }
}

/** How far under the bar the page's content starts, in dp. */
private const val INSET = 12.0

/** Where the viewer's choice of dial or lanes is kept, as the iPhone's `FTWPlanStyle`. */
private const val PLAN_STYLE_KEY = "FTWPlanStyle"

/** How the plan view draws the plan: round on the dial, or straight in lanes. */
internal enum class PlanStyle(val raw: String) {
    DIAL("dial"),
    LANES("lanes"),
    ;

    val label: String get() = NodeWords.text(if (this == DIAL) "Dial" else "Lanes")

    val symbol: Symbol get() = if (this == DIAL) Symbol.DIAL else Symbol.LANES

    companion object {
        /**
         * The viewer's own choice, kept on this phone. The launch extra
         * `planStyle` opens the first plan on it, for screenshots; a choice
         * made after that holds.
         */
        fun stored(context: Context): PlanStyle {
            val held = LaunchSheet.takePlanStyle()?.let { raw -> entries.firstOrNull { it.raw == raw } }
            if (held != null) return held
            val kept = PreferencesDefaults.of(context).string(PLAN_STYLE_KEY)
            return entries.firstOrNull { it.raw == kept } ?: DIAL
        }

        fun keep(context: Context, style: PlanStyle) {
            PreferencesDefaults.of(context).set(PLAN_STYLE_KEY, style.raw)
        }
    }
}

/** Show the plan as: the dial or the lanes, one tap away in the bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StylePicker(style: PlanStyle, pick: (PlanStyle) -> Unit) {
    HapticOn(style, Haptic.SELECTION)
    SingleChoiceSegmentedButtonRow(Modifier.padding(end = 8.dp).semantics { contentDescription = NodeWords.text("Show the plan as") }.testTag("plan.style")) {
        PlanStyle.entries.forEachIndexed { i, s ->
            SegmentedButton(
                selected = s == style,
                onClick = { pick(s) },
                shape = SegmentedButtonDefaults.itemShape(i, PlanStyle.entries.size),
                icon = {},
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = Theme.raised, activeContentColor = Theme.ink, activeBorderColor = Theme.hairline,
                    inactiveContainerColor = Theme.ground, inactiveContentColor = Theme.ink2, inactiveBorderColor = Theme.hairline,
                ),
                modifier = Modifier.heightIn(min = 36.dp),
            ) {
                Icon(s.symbol.vector, contentDescription = s.label, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun PlanBody(
    home: HomeModels,
    models: NodeModels,
    style: PlanStyle,
    page: Pair<Double, Double>,
    chooseMode: () -> Unit,
    holds: (Boolean) -> Unit,
    openPrice: (() -> Unit)?,
    openCar: ((String) -> Unit)?,
) {
    val site = home.site
    val control = home.control
    val loadpoints = home.loadpoints
    val prices = home.prices
    var chosenID by rememberSaveable { mutableStateOf<String?>(null) }
    val accessibility = LocalDensity.current.fontScale >= ACCESSIBILITY
    // The plan marks the minute: it redraws once a minute, not a second.
    // The lanes show the whole plan the box sent; the dial twelve hours,
    // as on a clock, and a finger winds it on through the rest.
    val minute = site.minuteMs
    val moment = models.planShare.moment(nowMs = minute, whole = style == PlanStyle.LANES)
    val entry = models.planShare.entry
    val quarters = ceil((moment.toMs - minute) / PlanDial.QUARTER_MS).toInt() + 1
    // The price this phone chose to show, in the strip and its header.
    val choice = PriceChoice.of(LocalContext.current).shown
    val window = prices.prices?.let(choice::apply)
    val reach = PlanGlance.reach(entry, fromMs = minute, zone = moment.timeZone)
    val dial = if (style == PlanStyle.DIAL) remember(entry, minute, reach) { PlanDial(plan = entry, prices = null, nowMs = minute, untilMs = reach) } else null
    val hasCar = loadpoints.points.isNotEmpty()
    val stripQuarters = if (style == PlanStyle.LANES) quarters else PlanStrip.COUNT
    val strip = remember(entry, moment, hasCar, stripQuarters, window?.slots) { PlanStrip.build(entry, moment, hasCar = hasCar, quarters = stripQuarters, prices = window?.slots) }
    val chosen = strip.passes.firstOrNull { it.id == chosenID } ?: PlanPass.opening(strip.passes)
    // Under the block below, the strip's line says it is the plan rather
    // than show "Charges" as a figure.
    val offPlan = moment.state == PlanGlance.State.PLAN && control.planWords != null
    // On the dial, where Now is a page with the plan under the flow, the
    // strip stands where Now has it and the dial over it. The lanes, the
    // accessibility sizes and a window wider than high scroll from the
    // top, as before.
    val placed = style == PlanStyle.DIAL && !accessibility && !StripPlace.sideBySide(page.first, page.second)
    val lit = chosen?.let { it.startMs..it.endMs }
    val levelHeight = if (style == PlanStyle.LANES) 50.0 else 0.0
    val stripView: @Composable (Double) -> Unit = { price ->
        PlanStripView(
            strip = strip,
            sentence = if (offPlan) ControlWords.format("The plan: %@", moment.nextText) else moment.nextText,
            shorter = if (offPlan) moment.nextShorter.map { ControlWords.format("The plan: %@", it) } else moment.nextShorter,
            placeholder = moment.placeholder,
            priceNow = priceNow(window, minute),
            unit = PriceUnits.unit(prices.prices?.currency).label.uppercase(),
            chosenID = chosenID,
            onChoose = { chosenID = it },
            sentenceFirst = offPlan,
            levelHeight = levelHeight,
            priceHeight = price,
            priceLabel = window?.let { PriceShown.label(choice.kind(it.vatPermille)) },
            holds = holds,
            site = site,
        )
    }
    if (placed && dial != null) {
        // The strip measures as Now's does and takes the height Now gives it.
        val nodes = NowFlow.drawn(site, loadpoints).map { it.node }
        PlanTop(
            column = page.second - StripPlace.FOOT,
            least = FlowPlan.least(nodes),
            hasCar = nodes.contains(EnergyNode.CAR),
            dial = { side -> PlanDialCard(dial, grey = moment.isGrey, fade = DialFade.make(models.planShare.before, dial, minute), lit = lit, side = side.dp, holds = holds) },
            strip = stripView,
        )
        NowBlock(moment, control.planWords)
        Notes(models, dial, strip, moment, entry, minute, style)
    } else {
        when (style) {
            PlanStyle.DIAL -> if (dial != null) PlanDialCard(dial, grey = moment.isGrey, fade = DialFade.make(models.planShare.before, dial, minute), lit = lit, holds = holds)
            PlanStyle.LANES -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    moment.summary,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (moment.isGrey) Theme.ink2 else Theme.ink,
                    modifier = if (moment.placeholder) Modifier.background(Theme.ink3.copy(alpha = 0.18f), RoundedCornerShape(4.dp)) else Modifier,
                )
                stateLine(models, moment, entry)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (moment.state == PlanGlance.State.BOX_STALE) Theme.alarm else Theme.ink2) }
            }
        }
        NowBlock(moment, control.planWords)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            stripView(56.0)
            Notes(models, dial, strip, moment, entry, minute, style)
        }
    }
    PriceRow(prices.prices, minute, openPrice)
    Levers(models.mode, home.away, loadpoints.points.firstOrNull(), loadpoints.zone, minute, chooseMode, openCar)
}

/** About iOS's first accessibility size. */
private const val ACCESSIBILITY = 1.6f

/**
 * The top of the plan on the dial: the strip at Now's height and in Now's
 * place, and the dial centred in the room over it ([StripPlace]). It ends
 * where Now's strip ends, so what follows starts under the fold. Where the
 * room over the strip holds no dial worth the name, the dial stands at its
 * own size over the strip and the page scrolls. Where the home has a car,
 * Now's car row stands over the strip, and the plan measures it as Now's.
 */
@Composable
private fun PlanTop(column: Double, least: Double, hasCar: Boolean, dial: @Composable (Double) -> Unit, strip: @Composable (Double) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth.value.toDouble()
        WithStripShape(hasCar = hasCar) { shape, car -> PlanTopParts(width, column, least, car, shape, dial, strip) }
    }
}

@Composable
private fun PlanTopParts(width: Double, column: Double, least: Double, car: Double?, shape: Double, dial: @Composable (Double) -> Unit, strip: @Composable (Double) -> Unit) {
    run {
        val place = StripPlace.parts(column = column, strip = shape, car = car, least = least)
        val d = place.dial(width = width, inset = INSET)
        if (d != null) {
            Box(Modifier.fillMaxWidth().requiredHeight((place.top - INSET + place.height).dp)) {
                Box(Modifier.offset(y = (d.y - INSET).dp).fillMaxWidth()) { dial(d.side) }
                Box(Modifier.offset(y = (place.top - INSET).dp).fillMaxWidth()) { strip(place.price) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(StripPlace.DIAL_GAP.dp)) {
                dial(StripPlace.MOST_DIAL)
                strip(place.price)
            }
        }
    }
}

/**
 * Lays out [content] with the strip's least height at this width, in dp,
 * and Now's car row's where [hasCar], measured in the same pass
 * ([PlanStripShape], [NowCarRowShape]), so the first frame already has the
 * strip's place and nothing moves after it.
 */
@Composable
internal fun WithStripShape(modifier: Modifier = Modifier, hasCar: Boolean, content: @Composable (strip: Double, car: Double?) -> Unit) {
    SubcomposeLayout(modifier) { constraints ->
        val loose = Constraints(maxWidth = constraints.maxWidth)
        val shape = subcompose("shape") { PlanStripShape() }.maxOfOrNull { it.measure(loose).height } ?: 0
        val strip = shape / density.toDouble()
        // Now's car row, where the home has a car: Plan measures it as Now's.
        val car = if (hasCar) (subcompose("car") { NowCarRowShape() }.maxOfOrNull { it.measure(loose).height } ?: 0) / density.toDouble() else null
        val placeables = subcompose("content") { content(strip, car) }.map { it.measure(constraints) }
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth else placeables.maxOfOrNull { it.width } ?: 0
        val h = placeables.maxOfOrNull { it.height } ?: 0
        layout(w, h) { placeables.forEach { it.place(0, 0) } }
    }
}

/**
 * What the batteries do now, when it is not what the plan said. On the
 * dial it stands under the strip, so the strip never moves when it comes
 * or goes.
 */
@Composable
private fun NowBlock(moment: PlanGlance.Moment, words: energy.ftw.kit.format.PlanNow.Words?) {
    AnimatedVisibility(moment.state == PlanGlance.State.PLAN && words != null, enter = fadeIn(), exit = fadeOut()) {
        if (words != null) PlanNowBlock(words, Modifier.background(Theme.raised, RoundedCornerShape(12.dp)).padding(12.dp))
    }
}

/**
 * Under the strip: what each colour means, the moved line, and the mono
 * lines on the cheapest hours, the saving, when the box planned and the
 * style.
 */
@Composable
private fun Notes(models: NodeModels, dial: PlanDial?, strip: PlanStrip, moment: PlanGlance.Moment, entry: PlanEntry, minute: Double, style: PlanStyle) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Legend(
            sun = dial?.sun?.isNotEmpty() ?: false,
            sells = dial?.quarters?.any { it.soldW > 0 } == true || strip.battery.contains(PlanStrip.Battery.SELLS),
            level = style == PlanStyle.LANES && strip.levelPct.any { it != null },
        )
        MovedLine(models.planShare.moved)
        val mono = Theme.mono().copy(letterSpacing = 0.5.sp)
        dial?.cheapestText?.let { Text(it, style = mono, color = Theme.ink2) }
        // What the planner reckons the plan saves, only where it compares honestly.
        models.plan.saving?.text(currency = entry.currency, nowMs = minute, zone = moment.timeZone)?.let { Text(it, style = mono, color = Theme.ink2) }
        if (style == PlanStyle.DIAL) {
            plannedLine(models, moment, entry)?.let { Text(it, style = mono, color = if (moment.state == PlanGlance.State.BOX_STALE) Theme.alarm else Theme.ink3) }
        }
        // What the plan rests on: a style other than balanced leans on the
        // forecast less or more.
        styleLine(models.mode)?.let { Text(it, style = mono, color = Theme.ink3) }
    }
}

/** The price now in whole units, for the strip's header. */
private fun priceNow(window: Prices?, minute: Double): String? {
    window ?: return null
    val current = window.slots.firstOrNull { minute >= it.startMs && minute < it.startMs + it.durationMs }
    return current?.let { PriceStrip.whole(it.totalMinor, window.currency) }
}

/** "PLANNED 16:51", or that the box could not; null where there is no plan. */
private fun plannedLine(models: NodeModels, m: PlanGlance.Moment, entry: PlanEntry): String? {
    if (m.state == PlanGlance.State.BOX_STALE) return NodeWords.text("Your box couldn't plan ahead just now, so it runs on safe defaults.")
    val at = models.plan.receivedAtMs ?: m.readAtMs ?: return NodeWords.text("Reading the plan from your box…")
    if (entry.isUnplanned) return null
    return PlanDial.planned(atMs = at, old = m.state == PlanGlance.State.OLD, zone = m.timeZone)
}

/** "CAREFUL WITH THE FORECAST", when the planning style is not balanced. */
private fun styleLine(mode: ModeModel): String? {
    val style = mode.shownStyle ?: return null
    if (style.key == "balanced") return null
    return NodeWords.format("%@ with the forecast", NodeWords.text(style.name)).uppercase()
}

/** When the box made it, or that it could not; null where there is no plan. */
private fun stateLine(models: NodeModels, m: PlanGlance.Moment, entry: PlanEntry): String? {
    if (m.state == PlanGlance.State.BOX_STALE) return NodeWords.text("Your box couldn't plan ahead just now, so it runs on safe defaults.")
    val at = models.plan.receivedAtMs ?: m.readAtMs ?: return NodeWords.text("Reading the plan from your box…")
    if (entry.isUnplanned) return null
    return NodeWords.format("Planned %@", AppWords.clock(at, m.timeZone))
}

/**
 * What each colour means, in short words: the figures under the strip say
 * the rest. Magenta, the grid's colour, is what the battery gives that the
 * home sells, named while the plan sells.
 */
@Composable
private fun Legend(sun: Boolean, sells: Boolean, level: Boolean) {
    val plan = Theme.plan(increasedContrast = false)
    val sunPlan = Theme.planSun(increasedContrast = false)
    val items: @Composable () -> Unit = {
        LegendItem(Theme.gives.copy(alpha = plan), NodeWords.text("discharging"))
        if (sells) LegendItem(Theme.grid.copy(alpha = plan), NodeWords.text("selling"))
        LegendItem(Theme.stores.copy(alpha = plan), NodeWords.text("charging"))
        LegendItem(Theme.car.copy(alpha = plan), NodeWords.text("Car"))
        if (sun) {
            // The dial's sun in small: a ghost area under a dashed edge.
            val solar = Theme.solar
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                androidx.compose.foundation.Canvas(Modifier.size(14.dp, 6.dp)) {
                    drawRoundRect(solar.copy(alpha = 0.2f * sunPlan), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                    drawLine(
                        solar.copy(alpha = sunPlan), androidx.compose.ui.geometry.Offset(0f, 0.75.dp.toPx()), androidx.compose.ui.geometry.Offset(size.width, 0.75.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                    )
                }
                Text(NodeWords.text("sun forecast"), style = MaterialTheme.typography.labelSmall, color = Theme.ink2, maxLines = 1)
            }
        }
        if (level) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(12.dp, 1.75.dp).background(Theme.ink2, RoundedCornerShape(1.dp)))
                Text(NodeWords.text("battery level"), style = MaterialTheme.typography.labelSmall, color = Theme.ink2, maxLines = 1)
            }
        }
    }
    Fits(
        wide = { Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { items() } },
        narrow = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { items() } },
    )
}

@Composable
private fun LegendItem(color: androidx.compose.ui.graphics.Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(10.dp, 6.dp).background(color, RoundedCornerShape(2.dp)))
        Text(text, style = MaterialTheme.typography.labelSmall, color = Theme.ink2, maxLines = 1)
    }
}

/** "New plan 16:53: stores 22:45 instead of 03:45.", after a change of the person's own, until the next plan. */
@Composable
private fun MovedLine(text: String?) {
    AnimatedVisibility(text != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Text(text ?: "", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = Theme.ink, modifier = Modifier.testTag("plan.moved"))
    }
}

/** The kicker over a row: mono, upper case, never louder than what it labels. */
@Composable
internal fun Kicker(text: String) {
    Text(text.uppercase(), style = Theme.mono().copy(letterSpacing = 0.5.sp), color = Theme.ink3)
}

/** The price the plan stands on, in one row, and the way to its chart. */
@Composable
private fun PriceRow(prices: Prices?, minute: Double, open: (() -> Unit)?) {
    prices ?: return
    val current = prices.slots.firstOrNull { minute >= it.startMs && minute < it.startMs + it.durationMs }
    val ink = Theme.ink
    val ink3 = Theme.ink3
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .then(if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier)
            .padding(vertical = 10.dp)
            .testTag("plan.price"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Kicker(NodeWords.text("Electricity price"))
        Spacer(Modifier.weight(1f))
        if (current != null) {
            Text(
                buildAnnotatedString {
                    withStyle(Theme.figure(15.sp).toSpanStyle().copy(color = ink)) { append(AppWords.decimal(PriceStrip.text(current.totalMinor, prices.currency))) }
                    withStyle(SpanStyle(fontSize = 11.sp, color = ink3)) { append(" " + PriceUnits.unit(prices.currency).perKwh) }
                },
                maxLines = 1,
            )
            Spacer(Modifier.size(6.dp))
        }
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(14.dp))
    }
}

/**
 * What the person can change, at the foot of the plan: the car's goal,
 * the mode, and while the plan runs its style as a scale with five stops.
 * While the house stands empty the mode's row says so under the mode:
 * "Away until Fri 16:00".
 */
@Composable
private fun Levers(mode: ModeModel, away: AwayModel, lp: Loadpoint?, zone: java.time.ZoneId, minute: Double, choose: () -> Unit, openCar: ((String) -> Unit)?) {
    Column(Modifier.fillMaxWidth()) {
        if (lp != null) {
            val goal = lp.schedule?.let { EVText.goal(it, at = Instant.ofEpochMilli(minute.toLong()), zone = zone) } ?: NodeWords.text("No goal")
            LeverRow(NodeWords.text("Car"), goal, tint = Theme.ink, symbol = if (openCar != null) Symbol.CHEVRON else null, tag = "plan.car", onClick = openCar?.let { { it(lp.id) } })
            HorizontalDivider(thickness = 0.5.dp, color = Theme.hairline)
        }
        // The scale stands in for the style while the plan runs and this
        // phone may change it; else the row names it.
        val showsScale = mode.mayControl && mode.shownStyle != null && ModeWords.isPlan(mode.shown ?: "")
        val label = mode.shown?.let { key -> if (showsScale && ModeWords.isPlan(key)) NodeWords.text("Plan") else mode.label } ?: mode.label
        if (label != null) {
            // The one place the mode changes. While a change is on its way
            // the row says what the box answered, a refusal's reason too;
            // a phone that may not change the mode reads a plain row.
            val value = mode.outcome?.text ?: label
            if (mode.mayControl) {
                LeverRow(NodeWords.text("Mode"), value, tint = Theme.ink, symbol = Symbol.UP_DOWN, tag = "plan.mode", enabled = mode.canControl, line = away.line, lineTag = "plan.away", onClick = choose)
            } else {
                LeverRow(NodeWords.text("Mode"), value, tint = Theme.ink, symbol = null, tag = "plan.mode", line = away.line, lineTag = "plan.away", onClick = null)
            }
        }
        if (showsScale) StyleScale(mode, Modifier.padding(top = 6.dp, bottom = 12.dp), tag = "plan.style.scale")
    }
}

/** One lever: its kicker, its value, and a quieter [line] under the value when there is one. */
@Composable
private fun LeverRow(
    kicker: String,
    value: String,
    tint: androidx.compose.ui.graphics.Color,
    symbol: Symbol?,
    tag: String,
    enabled: Boolean = true,
    line: String? = null,
    lineTag: String? = null,
    onClick: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClickLabel = if (tag == "plan.mode") NodeWords.text("Change mode") else null, onClick = onClick) else Modifier)
            .padding(vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Kicker(kicker)
        Spacer(Modifier.size(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.End) {
            Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = tint, textAlign = TextAlign.End)
            if (line != null) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = Theme.ink3,
                    textAlign = TextAlign.End,
                    modifier = if (lineTag != null) Modifier.testTag(lineTag) else Modifier,
                )
            }
        }
        if (symbol != null) {
            Spacer(Modifier.size(6.dp))
            Icon(symbol.vector, contentDescription = null, tint = if (symbol == Symbol.UP_DOWN) tint else Theme.ink3, modifier = Modifier.size(12.dp))
        }
    }
}
