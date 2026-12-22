package energy.ftw.app.car

import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.GlassButton
import energy.ftw.app.Hint
import energy.ftw.app.Kicker
import energy.ftw.app.L
import energy.ftw.app.LaunchClock
import energy.ftw.app.LevelRing
import energy.ftw.app.NodeHero
import energy.ftw.app.PeriodText
import energy.ftw.app.Symbol
import energy.ftw.app.TimelineChartArea
import energy.ftw.app.Type
import energy.ftw.app.now.TextCap
import energy.ftw.app.toneColor
import energy.ftw.charts.HapticOn
import energy.ftw.charts.Haptics
import energy.ftw.charts.ReceiptRow
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.Theme
import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.ChargeText
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Flow
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.format.TimelineLabel
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.CarsModel
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.kit.state.NowFlow
import energy.ftw.kit.state.PlanText
import energy.ftw.kit.state.SiteModel
import energy.ftw.shared.Haptic
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.ZoneClock
import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.CarSocSource
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor

/**
 * The car, in the node view's material: the twin of
 * appleApp/FTW/Car/CarView.swift. On a box that keeps cars, the car comes
 * first: its name and level in large type with where the level comes from
 * and how old it is, its limit, then the charger in one line while the car
 * is on it, the goal and the level. On a box without cars, or for a plug-in
 * the box cannot name, the charger's power is the hero, with the level
 * beside it, as before. Plan, Charge now and Pause sit in a bar at the
 * foot, where the thumb is and in the same places whatever the car does,
 * with the receipt log under them: SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED,
 * each slot lit on its own evidence. The screen shows intent at once and a
 * result only once the box has confirmed it. On an owner's phone "Only
 * spare solar" stands with the goal, and Charge now opens its own sheet
 * ([ChargeNowSheet]): speed, time and the home battery's help before Start.
 *
 * The car's day sits between the goal and the level ([CarPlan]), with
 * the plan in one sentence under it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CarView(app: AppModel, home: HomeModels, id: String?) {
    val model = home.loadpoints
    val cars = home.cars
    val site = home.site
    var editingGoal by rememberSaveable { mutableStateOf(false) }
    var chargingNow by rememberSaveable { mutableStateOf(false) }
    // A car picked by its name over the ring, also one that is away, so
    // every car's goal is a tap away.
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val car = shownCar(cars, model, picked, id)
    val lp = shownCharger(cars, model, car, id)
    val canEditGoal = if (car != null) cars.canControl else site.canConfigure
    val editGoal: (() -> Unit)? = if (canEditGoal) ({ editingGoal = true }) else null

    DisposableEffect(home) {
        model.activate()
        cars.activate()
        model.watchPlan()
        home.prices.activate()
        LaunchClock.mark(LaunchClock.FIRST_CONTENT)
        onDispose {
            model.unwatchPlan()
            model.deactivate()
            cars.deactivate()
            home.prices.deactivate()
        }
    }

    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                // Material's pull plays nothing as it lets go; the iPhone's does.
                Haptics.play(view, Haptic.SNAP)
                refreshing = true
                scope.launch {
                    runCatching { model.loadChargers() }
                    if (cars.keepsCars) runCatching { cars.load() }
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().animateContentSize(Theme.spring())) {
                    Page(app, home, car, lp, editGoal, editingGoal, pick = { picked = it })
                }
            }
        }
        if (lp != null && lp.pluggedIn && site.canConfigure) {
            ControlBar(lp, model, editGoal, chargeNow = { chargingNow = true }, enabled = site.heardFromBox)
        }
    }

    if (chargingNow) {
        if (lp != null && site.canConfigure) {
            ChargeNowSheet(lp, model, car?.let(cars::surplusOnly) ?: model.surplusOnly(lp), site.socPercent != null, site.minuteMs, site.heardFromBox) { chargingNow = false }
        } else {
            chargingNow = false
        }
    }

    if (editingGoal) {
        if (car != null) {
            GoalEditor(cars, car, model.zone) { editingGoal = false }
        } else if (lp != null) {
            GoalEditor(model, lp) { editingGoal = false }
        } else {
            editingGoal = false
        }
    }
}

/**
 * On a box that keeps cars, the car this view is about: the one picked,
 * the one named, the one on the charger named, or the first, unless a
 * charger asks which car is on it. Null for a plug-in the box cannot name.
 */
internal fun shownCar(cars: CarsModel, model: LoadpointsModel, picked: String?, id: String?): Car? {
    if (!cars.keepsCars) return null
    cars.car(picked)?.let { return it }
    cars.car(id)?.let { return it }
    if (id != null) {
        val lp = model.points.firstOrNull { it.id == id }
        if (lp != null) return cars.car(on = lp)
    }
    if (id != null || cars.asking.isNotEmpty()) return null
    return cars.ordered.firstOrNull()
}

/** The charger: the car's while it is on one; else the one named or the first, as before cars. */
internal fun shownCharger(cars: CarsModel, model: LoadpointsModel, car: Car?, id: String?): Loadpoint? {
    if (car != null) return cars.charger(of = car)
    if (cars.keepsCars && id == null) cars.asking.firstOrNull()?.let { return it }
    return id?.let { want -> model.points.firstOrNull { it.id == want } } ?: model.points.firstOrNull()
}

@Composable
private fun ColumnScope.Page(
    app: AppModel,
    home: HomeModels,
    car: Car?,
    lp: Loadpoint?,
    editGoal: (() -> Unit)?,
    editing: Boolean,
    pick: (String) -> Unit,
) {
    val model = home.loadpoints
    val cars = home.cars
    val site = home.site
    val side = Modifier.padding(horizontal = 20.dp)
    val scrub = remember { ScrubModel() }
    val text = remember { PeriodText() }
    if (lp != null && cars.keepsCars && lp.chargerCar?.asking == true) {
        WhichCar(lp, cars, canChoose = cars.canControl, modifier = side.padding(bottom = 28.dp))
    }
    if (car != null) {
        val asks = asksLevel(
            car.id,
            guessed = lp?.pluggedIn == true && cars.canControl && (cars.level(car)?.source ?: CarSocSource.ASSUMED) == CarSocSource.ASSUMED,
            answered = cars.levelReceipt(car) != null,
        )
        CarHero(car, cars, site, model.zone, editGoal, pick, side)
        if (asks) CarLevelBlock(car, cars, cars.canControl, side.padding(top = 20.dp))
        // What the car does now, and when it is ready or why not.
        ChargerLine(car, lp, model, cars, site, side.padding(top = 20.dp))
        CarGoalBlock(car, cars, site, editGoal, editing, side.padding(top = 28.dp))
        if (lp != null) CarPlan(home, lp, scrub, text, Modifier.padding(top = 28.dp))
        if (!asks) CarLevelBlock(car, cars, cars.canControl, side.padding(top = 28.dp))
        val demo = lp ?: model.points.firstOrNull()
        if (app.isDemo && demo != null) DemoBlock(demo, model, side.padding(top = 28.dp))
    } else if (lp != null) {
        if (cars.keepsCars && cars.unnamed(lp) && lp.chargerCar?.asking != true) VisitorLine(side.padding(bottom = 20.dp))
        // The hours ahead are a plan, not a reading: a finger on the plan
        // leaves the hero on now.
        TextCap(2f) { NodeHero(home, EnergyNode.CAR, scrub, text, side, followsChart = false) }
        val asks = asksLevel(
            lp.id,
            guessed = lp.pluggedIn && !cars.keepsCars && site.canConfigure && model.level(lp)?.origin == EVText.Level.Origin.ASSUMED,
            answered = model.levelReceipt(lp) != null,
        )
        if (asks) LevelBlock(lp, model, site.canConfigure, site.heardFromBox, side.padding(top = 20.dp))
        // The status line under the title is the only one.
        StatusLines(lp, model, site, side.padding(top = 16.dp))
        // The goal and the level are drawn from what the last launch kept;
        // inert until the box has spoken in this session.
        GoalBlock(lp, model, site, site.canConfigure, editGoal, editing, site.heardFromBox, side.padding(top = 28.dp))
        CarPlan(home, lp, scrub, text, Modifier.padding(top = 28.dp))
        if (!asks) LevelBlock(lp, model, site.canConfigure, site.heardFromBox, side.padding(top = 28.dp))
        if (app.isDemo) DemoBlock(lp, model, side.padding(top = 28.dp))
    } else if (model.loaded) {
        Text(L("This box has no charger."), style = Type.body, color = Theme.ink2, modifier = Modifier.padding(20.dp))
    } else {
        Placeholder(side)
    }
}

// What it does now

/**
 * Under the hero: what the charger does in words, this plug-in's energy,
 * and when the box last said so once that is old.
 */
@Composable
internal fun StatusLines(lp: Loadpoint, model: LoadpointsModel, site: SiteModel, modifier: Modifier = Modifier) {
    val at = model.readAtMs
    val note: Pair<String, Boolean>? = when {
        at == null -> if (model.stale) L("Waiting for your box.") to true else null
        model.stale -> (model.error ?: AppWords.format("Last known %@.", AppWords.clock(at, model.zone))) to true
        site.minuteMs - at > 60_000 -> AppWords.format("Read at %@", AppWords.clock(at, model.zone)) to false
        else -> null
    }
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(EVText.status(lp, model.zone), style = Type.subheadline.copy(fontWeight = FontWeight.Medium), color = Theme.ink)
        EVText.session(lp)?.let { Text(it, style = Type.subheadline, color = Theme.ink2) }
        note?.let { (text, warn) -> Text(text, style = Type.footnote, color = if (warn) Theme.alarm else Theme.ink2) }
    }
}

/**
 * The car on the same timeline as its node: what it charged, from the
 * box's hourly ledger, the live charge at now, and the plan's charging
 * after it as ghost bars. It opens on the six hours behind and the
 * eighteen ahead, following now, since the night's charge is what the car
 * view is for; drag, pinch and hold read across all three. Under it, the
 * plan in one sentence.
 */
@Composable
private fun CarPlan(home: HomeModels, lp: Loadpoint, scrub: ScrubModel, text: PeriodText, modifier: Modifier = Modifier) {
    var window by remember { mutableStateOf(carOpening(home.site.nowMs)) }
    // The window as the view opened, following now.
    val atOpening = window.nowFraction == 0.25 && window.spanMs == 24 * 3_600_000.0
    val clock = ZoneClock.of(ZoneId.systemDefault())
    DisposableEffect(home) {
        home.nodes.carEnergy.activate()
        onDispose { home.nodes.carEnergy.deactivate() }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Kicker(TimelineLabel.window(window.following(home.site.nowMs, clock), home.site.minuteMs, clock), Modifier.weight(1f))
            if (!atOpening) {
                Text(
                    L("Now"),
                    style = Type.footnote.copy(fontWeight = FontWeight.SemiBold),
                    color = Theme.ink,
                    modifier = Modifier.clickable { window = carOpening(home.site.nowMs) }.padding(vertical = 4.dp).testTag("car.timeline.today"),
                )
            }
        }
        TimelineChartArea(home, EnergyNode.CAR, scrub, window, { window = it }, listOf(EnergyNode.CAR), text, Modifier.fillMaxWidth().height(190.dp).padding(horizontal = 4.dp))
        val model = home.loadpoints
        Text(
            PlanText.car(model.windows[lp.id] ?: lp.planWindows, nowMs = home.site.minuteMs, zone = model.zone),
            style = Type.subheadline,
            color = Theme.ink2,
            minLines = 2,
            maxLines = if (LocalDensity.current.fontScale > 1.5f) 5 else 2,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("car.plan.line"),
        )
    }
}

private fun carOpening(nowMs: Double): TimelineWindow = TimelineWindow.around(nowMs, spanMs = 24 * 3_600_000.0, nowAt = 0.25)

// How full is it?

/**
 * Whether the page asks how full the car is right under its level: it is
 * plugged in and the box only guesses (iPhone's LevelAskCard). After an
 * answer the question holds its place until its receipt has gone.
 */
@Composable
private fun asksLevel(id: String, guessed: Boolean, answered: Boolean): Boolean {
    val held = remember(id) { mutableStateOf(false) }
    val asks = guessed || (held.value && answered)
    SideEffect { held.value = asks }
    return asks
}

/**
 * How full the car is, told by tap. The level itself is the hero's; here
 * is where it comes from, the chips that tell FTW, and the level's
 * receipt.
 */
@Composable
internal fun LevelBlock(lp: Loadpoint, model: LoadpointsModel, canControl: Boolean, enabled: Boolean, modifier: Modifier = Modifier) {
    var correcting by rememberSaveable { mutableStateOf(false) }
    val level = model.level(lp)
    val assumed = level?.origin == EVText.Level.Origin.ASSUMED || level?.origin == EVText.Level.Origin.UNCONFIRMED
    val receipt = model.levelReceipt(lp)
    val outcome = model.levelOutcome(lp)
    val scope = rememberCoroutineScope()
    Column(modifier.animateContentSize(Theme.spring()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Kicker(L("How full is the car?"))
        if (level != null) {
            // The hero says FTW assumes; the line says what to do.
            Text(
                if (level.origin == EVText.Level.Origin.ASSUMED && canControl) L("Level unknown. Choose it below.") else EVText.origin(level, model.zone),
                style = Type.subheadline,
                color = if (assumed) Theme.ink else Theme.ink2,
            )
            if (canControl) {
                if (level.origin == EVText.Level.Origin.CAR && !correcting) {
                    GlassButton({ correcting = true }, enabled = enabled) { Text(L("Correct the level"), style = Type.body) }
                } else {
                    LevelChips(model.chosenLevel(lp) ?: level.pct, enabled) { pct -> scope.launch { model.setLevel(lp, pct) } }
                }
            }
        } else if (!lp.pluggedIn) {
            Text(L("Plug in the car to tell FTW its level."), style = Type.subheadline, color = Theme.ink)
        } else {
            Text(L("Level unknown"), style = Type.headline, color = Theme.ink)
        }
        AnimatedVisibility(receipt != null && outcome != null, enter = fadeIn(), exit = fadeOut()) {
            if (receipt != null && outcome != null) CommandReceipt(receipt, outcome.text, outcome.tone)
        }
    }
    HapticOn(model.chosenLevel(lp), Haptic.SELECTION)
    HapticOn(outcome?.tone) { _, tone -> tone?.haptic }
}

/**
 * 20, 40, 60, 80 and a step of five either way. Each tap goes to the box
 * at once; there is no Save.
 */
@Composable
internal fun LevelChips(current: Double, enabled: Boolean, choose: (Double) -> Unit) {
    // Four across, two at the largest sizes: a chip never wraps.
    val across = if (LocalDensity.current.fontScale >= 1.8f) 2 else 4
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in EVText.levelPresets.chunked(across)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pct in row) {
                    Chip(AppWords.percent(pct), selected = Math.round(current).toDouble() == pct, label = AppWords.percent(pct), enabled = enabled, modifier = Modifier.weight(1f)) { choose(pct) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val down = EVText.stepped(current, up = false)
            val up = EVText.stepped(current, up = true)
            Chip("−5", selected = false, label = AppWords.format("Set %@", AppWords.percent(down)), enabled = enabled, modifier = Modifier.weight(1f)) { choose(down) }
            Chip("+5", selected = false, label = AppWords.format("Set %@", AppWords.percent(up)), enabled = enabled, modifier = Modifier.weight(1f)) { choose(up) }
        }
    }
}

/** One chip: the chosen one prominent, in ink; the others raised. */
@Composable
internal fun Chip(text: String, selected: Boolean, label: String, enabled: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    GlassButton(
        action,
        modifier = modifier.semantics {
            this.selected = selected
            stateDescription = label
        },
        prominent = selected,
        enabled = enabled,
    ) {
        Text(text, style = Theme.percent(Type.body), maxLines = 1, softWrap = false)
    }
}

// The goal

/** A charger's goal, on a box without cars or for a car it cannot name. */
@Composable
private fun GoalBlock(
    lp: Loadpoint,
    model: LoadpointsModel,
    site: SiteModel,
    canControl: Boolean,
    editGoal: (() -> Unit)?,
    editing: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val save = model.goalSave[lp.id]
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Kicker(L("Goal"))
        val s = lp.schedule
        if (model.fromCache) {
            // The cache keeps no goal; say nothing rather than "none".
            Text(EVText.suggestedGoalText(), style = Type.headline, color = Theme.ink3, modifier = Modifier.alpha(0.35f).clearAndSetSemantics {})
        } else if (s != null) {
            Text(EVText.goal(s, instant(site.minuteMs), model.zone), style = Type.headline, color = Theme.ink)
            EVText.nextGoal(lp, site.minuteMs, model.zone)?.let { Hint(it) }
            val r = if (lp.pluggedIn) model.readiness(lp) else null
            if (r != null) Readiness(r, EVText.readiness(r, model.level(lp), site.minuteMs, model.zone))
            if (canControl) {
                GlassButton({ editGoal?.invoke() }, enabled = enabled) { Text(L("Change"), style = Type.body) }
                SurplusSwitch(model.surplusOnly(lp), model.surplusSending(lp), model.surplusReceipt(lp), model.surplusOutcome(lp), enabled, Modifier.padding(top = 8.dp)) { on ->
                    scope.launch { model.setSurplusOnly(lp, on) }
                }
            }
        } else {
            Text(L("No goal yet. Without one, FTW only charges from spare solar."), style = Type.subheadline, color = Theme.ink)
            if (canControl) {
                SuggestedGoal(enabled, onUse = {
                    val g = EVText.suggestedGoal
                    scope.launch { model.saveGoal(lp, socPct = g.socPct, clock = g.clock, recurring = true, days = g.days, zone = model.zone) }
                }, onChange = { editGoal?.invoke() })
            }
        }
        if (save != null && !editing) Hint(LoadpointsModel.goalText(save), tone = if (save is LoadpointsModel.GoalSave.Failed) Theme.alarm else Theme.ink2)
    }
    HapticOn(save) { _, s -> s?.haptic }
}

/** "Use 80 % by 07:00 on weekdays" and "Change", side by side. */
@Composable
internal fun SuggestedGoal(enabled: Boolean, onUse: () -> Unit, onChange: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        // Ground on ink, as every ink button: the system's white vanished
        // on dark mode's light ink.
        GlassButton(onUse, modifier = Modifier.weight(1f).heightIn(min = 52.dp), prominent = true, enabled = enabled) {
            Text(AppWords.format("Use %@", EVText.suggestedGoalText()), style = Type.body, maxLines = 2)
        }
        GlassButton(onChange, modifier = Modifier.heightIn(min = 52.dp), enabled = enabled) { Text(L("Change"), style = Type.body) }
    }
}

/** Whether the car makes its goal, in the plan's own numbers. */
@Composable
internal fun Readiness(readiness: EVText.Readiness, text: String) {
    val short = readiness is EVText.Readiness.Short
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        // A plan is not a confirmation: in ink when it makes it, alarm when
        // it does not.
        Icon(
            (if (short) Symbol.WARNING_FILL else Symbol.CHECK_CIRCLE).vector,
            contentDescription = null,
            tint = if (short) Theme.alarm else Theme.ink2,
            modifier = Modifier.padding(top = 1.dp).size(18.dp),
        )
        Text(text, style = Type.subheadline.copy(fontWeight = FontWeight.Medium), color = Theme.ink)
    }
}

// Charge now, Pause, Back to the plan

/**
 * Plan · Charge now · Pause, always in these places, in one group. The one
 * the box reports is chosen, and none while it waits for the owner to
 * choose; the one asked for turns while it travels. A tap on Plan while
 * the car is on its plan opens the goal the plan works to. A tap on Charge
 * now opens its sheet, where Start stands; while it runs the sheet changes
 * it. Under them the receipt log has room of its own, reserved, so nothing
 * moves when it arrives.
 */
@Composable
internal fun ControlBar(lp: Loadpoint, model: LoadpointsModel, editGoal: (() -> Unit)?, chargeNow: () -> Unit, enabled: Boolean) {
    val current = EVText.holdChoice(lp)
    val step = model.holdStep[lp.id]
    // The choice on its way to the box.
    val asked = if (step != null && !step.settled) {
        when (step.ask) {
            EVText.Step.Ask.ChargeNow -> EVText.HoldChoice.CHARGE_NOW
            EVText.Step.Ask.Pause -> EVText.HoldChoice.PAUSE
            EVText.Step.Ask.Resume -> EVText.HoldChoice.PLAN
            else -> null
        }
    } else {
        null
    }
    // A battery that would not help says why here, since the sheet that
    // asked has closed.
    val refused = !model.holdSending(lp) && model.boostOutcome(lp)?.tone == EVText.Outcome.Tone.FAILED
    val receipt = if (refused) model.boostReceipt(lp) else model.holdReceipt(lp)
    val outcome = if (refused) model.boostOutcome(lp) else model.holdOutcome(lp)
    val shown = receipt != null && outcome != null
    val scope = rememberCoroutineScope()
    // Side by side; at the largest sizes one under the other, so no name is
    // cut. A window wider than it is high gives each button one line, its
    // icon beside its name, so the bar leaves the car in view.
    val stacked = LocalDensity.current.fontScale >= 1.8f
    val window = LocalWindowInfo.current.containerSize
    val low = window.width > window.height
    TextCap(2.0f) {
        Column(Modifier.fillMaxWidth().background(Theme.ground)) {
            HorizontalDivider(thickness = 0.5.dp, color = Theme.hairline)
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 10.dp)) {
                val buttons: @Composable (Modifier) -> Unit = { m ->
                    for (c in EVText.HoldChoice.entries) {
                        val chosen = asked == null && c == current
                        val waiting = asked == c
                        BarButton(c, chosen, waiting, oneLine = stacked || low, enabled = enabled, modifier = m) {
                            if (chosen && c == EVText.HoldChoice.PLAN) editGoal?.invoke()
                            if (c == EVText.HoldChoice.CHARGE_NOW) {
                                chargeNow()
                                return@BarButton
                            }
                            if (!EVText.tapSends(c, lp) || model.holdSending(lp)) return@BarButton
                            TapToSent.tapped()
                            scope.launch {
                                if (c == EVText.HoldChoice.PLAN) model.backToPlan(lp) else model.pause(lp)
                            }
                        }
                    }
                }
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { buttons(Modifier.fillMaxWidth()) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.weight(1f)) }
                }
                // Both stay in place and only fade, so a receipt that changes
                // four times in a few seconds never leaves a half-removed hint.
                Box(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 10.dp)) {
                    ReceiptSpace()
                    // What ends by itself, and when.
                    Text(
                        ChargeText.endsNote(lp, model.zone) ?: if (EVText.isHolding(lp)) L("Runs until you go back to the plan or unplug.") else "",
                        style = Type.footnote,
                        color = Theme.ink2,
                        modifier = Modifier.alpha(if (shown) 0f else 1f),
                    )
                    CommandReceipt(
                        receipt ?: ReceiptLog(),
                        outcome?.text ?: " ",
                        outcome?.tone ?: EVText.Outcome.Tone.WORKING,
                        Modifier.alpha(if (shown) 1f else 0f),
                        timed = true,
                    )
                }
            }
        }
    }
    // Commands answer once, when the box says what it did.
    HapticOn(outcome?.tone) { _, tone -> tone?.haptic }
}

@Composable
private fun BarButton(c: EVText.HoldChoice, chosen: Boolean, waiting: Boolean, oneLine: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val spin = rememberInfiniteTransition(label = "waiting")
    val turn by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1_200, easing = LinearEasing), RepeatMode.Restart), label = "turn")
    GlassButton(
        onClick,
        modifier = modifier.heightIn(min = 52.dp).testTag("car.control.${c.name.lowercase()}").semantics {
            selected = chosen
            if (waiting) stateDescription = L("Sending to your box…")
        },
        prominent = chosen,
        enabled = enabled && !waiting,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 6.dp),
    ) {
        val icon: @Composable () -> Unit = {
            Icon(
                (if (waiting) Symbol.DOTTED else c.symbol).vector,
                contentDescription = null,
                modifier = Modifier.size(20.dp).then(if (waiting) Modifier.rotate(turn) else Modifier),
            )
        }
        // One line in every state, so the chosen button is no taller than the others.
        val title: @Composable () -> Unit = {
            Text(c.title, style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        if (oneLine) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                icon()
                title()
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                icon()
                title()
            }
        }
    }
}

private val EVText.HoldChoice.title: String
    get() = when (this) {
        EVText.HoldChoice.PLAN -> L("Plan")
        EVText.HoldChoice.CHARGE_NOW -> L("Charge now")
        EVText.HoldChoice.PAUSE -> L("Pause")
    }

private val EVText.HoldChoice.symbol: Symbol
    get() = when (this) {
        EVText.HoldChoice.PLAN -> Symbol.PLAN_CLOCK
        EVText.HoldChoice.CHARGE_NOW -> Symbol.BOLT_FILL
        EVText.HoldChoice.PAUSE -> Symbol.PAUSE_FILL
    }

/**
 * The receipt log and one sentence under it: what the box did, or, in
 * alarm red, why not. [timed] marks the bar's, whose first frame with SENT
 * lit after a tap is logged as the tap's time to "Sent".
 */
@Composable
internal fun CommandReceipt(receipt: ReceiptLog, text: String, tone: EVText.Outcome.Tone, modifier: Modifier = Modifier, timed: Boolean = false) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReceiptRow(
            receipt,
            Modifier.testTag("car.receipt").then(
                if (timed) {
                    Modifier.drawWithContent {
                        drawContent()
                        if (receipt.lit(ReceiptLog.Slot.SENT) && text.isNotBlank()) TapToSent.drawn()
                    }
                } else {
                    Modifier
                },
            ),
        )
        Text(text, style = Type.footnote.copy(fontWeight = FontWeight.Medium), color = toneColor(tone))
    }
}

/**
 * The room a receipt takes, its line and two lines of text, laid out as
 * [CommandReceipt] lays them out and left empty.
 */
@Composable
internal fun ReceiptSpace() {
    Column(Modifier.alpha(0f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReceiptRow(ReceiptLog())
        Text("\n", style = Type.footnote.copy(fontWeight = FontWeight.Medium))
    }
}

/**
 * Tap to "Sent", the bar's own trace point (androidApp/AGENTS.md's target:
 * 100 ms): from the tap to the first frame that draws SENT for it, logged
 * under [TAG].
 */
internal object TapToSent {
    const val TAG: String = "FTWCommand"
    private var tapAtNs = 0L

    fun tapped() {
        tapAtNs = SystemClock.elapsedRealtimeNanos()
    }

    fun drawn() {
        val at = tapAtNs
        if (at == 0L) return
        tapAtNs = 0L
        val ms = (SystemClock.elapsedRealtimeNanos() - at) / 1e6
        Log.i(TAG, "tap to Sent ${floor(ms * 10) / 10} ms")
    }
}

// The demo's own cable

@Composable
private fun DemoBlock(lp: Loadpoint, model: LoadpointsModel, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Kicker(L("Demo"))
        GlassButton({
            SimulatedBox.current?.setCarPluggedIn(!lp.pluggedIn)
            model.reread()
        }) { Text(L(if (lp.pluggedIn) "Unplug the car" else "Plug in the car"), style = Type.body) }
        Text(L("The demo plugs in a car FTW cannot read, so FTW assumes 20 %."), style = Type.footnote, color = Theme.ink3)
    }
}

/**
 * Before the first answer and with nothing cached: the shape of the
 * screen, not a spinner.
 */
@Composable
private fun Placeholder(modifier: Modifier = Modifier) {
    Column(modifier.alpha(0.35f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("0,0 kW", style = Theme.figure(60.sp), color = Theme.ink3)
        Text("Plugged in · charges at 01:00", style = Type.subheadline, color = Theme.ink3)
        Text("80 % by 07:00 on weekdays", style = Type.headline, color = Theme.ink3)
    }
}

internal fun instant(ms: Double): Instant = Instant.ofEpochMilli(floor(ms).toLong())
