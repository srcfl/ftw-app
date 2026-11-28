package energy.ftw.app.car

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import energy.ftw.app.GlassButton
import energy.ftw.app.Hint
import energy.ftw.app.Kicker
import energy.ftw.app.L
import energy.ftw.app.LevelRing
import energy.ftw.app.OutcomeHaptic
import energy.ftw.app.SelectionHaptic
import energy.ftw.app.Symbol
import energy.ftw.app.Type
import energy.ftw.app.now.TextCap
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.format.shownName
import energy.ftw.kit.state.CarsModel
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.kit.state.SiteModel
import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.CarSocSource
import kotlinx.coroutines.launch
import java.time.ZoneId

// The car first, on a box that keeps cars (docs/cars.md in srcfl/ftw): its
// name and level in large type with where the level comes from and how old
// it is, its charge limit, its goal and plan. The charger is one line under
// it, only while the car is on it. A car that is not plugged in still shows,
// with its last level and its age. The twin of appleApp/FTW/Car/CarFirst.swift.

/** The car's own words; Swedish beside them in `CarWords`. */
internal fun C(en: String): String = CarWords.text(en)

/**
 * The car's name over its level in a ring, the goal marked on it, where
 * the level comes from and how old it is, and the limit the car reported.
 * The level is a reading, never live: violet without glow, held still, ink
 * when FTW assumes it. A tap on it opens the goal, where a tester first
 * looked for it. With more than one car the name is a menu of them all, so
 * a car that is away is one tap from its goal (xorath, 14 Nov 2026).
 */
@Composable
internal fun CarHero(
    car: Car,
    cars: CarsModel,
    site: SiteModel,
    zone: ZoneId,
    editGoal: (() -> Unit)?,
    pick: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    TextCap(2.0f) {
        Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CarName(car, cars, pick)
            val hero = Modifier.then(
                if (editGoal != null) {
                    Modifier.clickable(role = Role.Button, onClickLabel = C("Change the goal"), onClick = editGoal).testTag("car.ring")
                } else {
                    Modifier
                },
            )
            Box(hero) { Hero(car, cars, site, zone, editGoal != null) }
        }
    }
}

/** The name, or with more than one car a menu of them all, the one shown ticked. */
@Composable
private fun CarName(car: Car, cars: CarsModel, pick: ((String) -> Unit)?) {
    val title: @Composable () -> Unit = {
        Text(car.shownName, style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink, textAlign = TextAlign.Center, maxLines = 2)
    }
    if (pick == null || cars.cars.size <= 1) {
        Box(Modifier.testTag("car.name")) { title() }
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clickable(role = Role.Button, onClickLabel = C("Show another car")) { open = true }.testTag("car.pick").padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            title()
            Icon(Symbol.CHEVRON_DOWN.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Theme.raised) {
            for (other in cars.ordered) {
                DropdownMenuItem(
                    text = { Text(other.shownName, style = Type.body, color = Theme.ink) },
                    onClick = {
                        open = false
                        pick(other.id)
                    },
                    leadingIcon = {
                        if (other.id == car.id) Icon(Symbol.CHECK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(18.dp)) else Spacer(Modifier.size(18.dp))
                    },
                    modifier = Modifier.testTag("car.pick.${other.id}"),
                )
            }
        }
    }
}

@Composable
private fun Hero(car: Car, cars: CarsModel, site: SiteModel, zone: ZoneId, canEdit: Boolean) {
    val level = cars.level(car)
    val faint = level?.guessed ?: true
    val goal = car.goal?.let { CarsModel.schedule(it, site.minuteMs, zone) }
    val goalPct = goal?.let(CarText::goalPct)
    // The ring takes at most 260 dp, so a large text size grows the words,
    // not the ring past the screen.
    val scale = LocalDensity.current.fontScale
    val ring = min(196.dp * scale, 260.dp)
    val figure = minOf(52f * scale, ring.value * 0.27f)
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LevelRing(
            level?.pct ?: 0.0, Theme.car, lit = !faint, thickness = maxOf(9.dp, ring * 0.06f), goalPct = goalPct, goalLabel = goalPct?.let(AppWords::percent),
            glows = false, modifier = Modifier.size(ring),
        ) {
            Column(Modifier.padding(horizontal = ring * 0.14f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // Figures are fixed sizes inside the ring: the ring grows with the text instead.
                val size = (figure / scale).sp
                // iOS's minimumScaleFactor(0.5): "≈ 22 %" shrinks to fit the ring.
                BasicText(
                    level?.let(CarText::percent) ?: "—",
                    style = Theme.figure(size).copy(letterSpacing = (-1).sp, color = if (faint) Theme.ink3 else Theme.ink),
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = size * 0.5f, maxFontSize = size, stepSize = 1.sp),
                    modifier = Modifier.testTag("car.level"),
                )
                // The goal's figure stands by its mark on the ring.
                if (goalPct == null && canEdit) Text(C("Set a goal"), style = Type.subheadline, color = Theme.ink2, maxLines = 1)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                level?.let { CarText.origin(it, site.minuteMs, zone) } ?: C("Level unknown"),
                style = Type.subheadline,
                color = Theme.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("car.origin"),
            )
            CarText.limit(car, goalPct)?.let { Text(it, style = Type.subheadline, color = Theme.ink2, textAlign = TextAlign.Center) }
            // The list from the cache or a read that failed says so: the
            // level is the box's last word, dated.
            cars.staleNote?.let { Text(it, style = Type.footnote, color = Theme.alarm, textAlign = TextAlign.Center) }
        }
    }
}

/** The charger the car is on, in one line, and what it does; or that the car is not plugged in. */
@Composable
internal fun ChargerLine(car: Car, lp: Loadpoint?, model: LoadpointsModel, cars: CarsModel, site: SiteModel, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().animateContentSize(Theme.spring()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (lp != null) {
            // Which charger, only where there is more than one.
            if (model.points.size > 1) Text(CarText.charger(lp), style = Type.footnote, color = Theme.ink2, modifier = Modifier.testTag("car.charger"))
            StatusLines(lp, model, site)
            model.readiness(lp)?.let { r -> Readiness(r, EVText.readiness(r, model.level(lp), site.minuteMs, model.zone)) }
            lp.chargerCar?.let { c -> CarText.identified(c) { cars.car(it)?.shownName } }?.let { Text(it, style = Type.footnote, color = Theme.ink2) }
            // The tap that named this car, until its receipt fades.
            val step = cars.choice[lp.id]
            AnimatedVisibility(step != null && step.carId == car.id, enter = fadeIn(), exit = fadeOut()) {
                if (step != null) {
                    val said = cars.choiceText(step)
                    CommandReceipt(cars.choiceReceipt(step), said.text, said.tone, Modifier.padding(top = 6.dp))
                }
            }
        } else {
            Text(C("Not plugged in"), style = Type.subheadline.copy(fontWeight = FontWeight.Medium), color = Theme.ink, modifier = Modifier.testTag("car.charger"))
            // When it will be ready, so a car away from home reads as one FTW
            // will look after, not as a screen with parts gone.
            val goal = car.goal?.let { CarsModel.schedule(it, site.minuteMs, model.zone) }
            CarText.unplugged(goal, cars.level(car)?.pct, site.minuteMs, model.zone)?.let { Text(it, style = Type.subheadline, color = Theme.ink2) }
        }
    }
}

/**
 * "Which car?" with one button per car the box offers, and "None of
 * these". One tap names the plug-in's car; the receipt under it says how
 * far the box has confirmed it.
 */
@Composable
internal fun WhichCar(lp: Loadpoint, cars: CarsModel, canChoose: Boolean, modifier: Modifier = Modifier) {
    val choices = cars.choices(lp)
    val step = cars.choice[lp.id]
    val scope = rememberCoroutineScope()
    val busy = step != null && !step.settled
    Column(modifier.fillMaxWidth().animateContentSize(Theme.spring()).testTag("car.which"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Kicker(C("Which car?"))
        Text(CarWords.format("Which car is on %@?", CarText.chargerName(lp)), style = Type.headline, color = Theme.ink)
        if (canChoose) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (car in choices) {
                    WhichChip(car.shownName, chosen = step?.carId == car.id, enabled = !busy, tag = car.id) { scope.launch { cars.choose(lp, carId = car.id) } }
                }
                WhichChip(C("None of these"), chosen = step?.carId == "", enabled = !busy, tag = "none") { scope.launch { cars.choose(lp, carId = null) } }
            }
            Hint(C("Until you choose, FTW charges it as a visitor's car, from spare solar."))
        } else {
            Hint(C("Tap the car so FTW plans for its level and goal."))
        }
        if (step != null) {
            val said = cars.choiceText(step)
            CommandReceipt(cars.choiceReceipt(step), said.text, said.tone)
        }
    }
    OutcomeHaptic(
        when (step?.result) {
            CarsModel.Choice.Result.Applied -> EVText.Outcome.Tone.DONE
            CarsModel.Choice.Result.Unconfirmed -> EVText.Outcome.Tone.WARNING
            is CarsModel.Choice.Result.Refused -> EVText.Outcome.Tone.FAILED
            null -> null
        },
    )
}

@Composable
private fun WhichChip(title: String, chosen: Boolean, enabled: Boolean, tag: String, action: () -> Unit) {
    GlassButton(action, modifier = Modifier.testTag("car.which.$tag"), prominent = chosen, enabled = enabled) {
        Text(title, style = Type.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
    }
}

/**
 * How full the car is, told by tap, as the car's own level (`car.soc.set`).
 * A level the car reported is corrected only on purpose.
 */
@Composable
internal fun CarLevelBlock(car: Car, cars: CarsModel, canControl: Boolean, modifier: Modifier = Modifier) {
    var correcting by rememberSaveable(car.id) { mutableStateOf(false) }
    val level = cars.level(car)
    val fromCar = level?.source == CarSocSource.VEHICLE && !level.estimate
    val scope = rememberCoroutineScope()
    // The ring already says how full a car is that reports its own level,
    // so its correction is one quiet button, not a question.
    if (fromCar && !correcting) {
        if (canControl) {
            // A borderless button, flush with the page's edge, as on iPhone.
            Text(
                L("Correct the level"),
                style = Type.footnote,
                color = Theme.ink2,
                modifier = modifier.clickable(role = Role.Button) { correcting = true }.padding(vertical = 12.dp),
            )
        }
        return
    }
    val receipt = cars.levelReceipt(car)
    val outcome = cars.levelOutcome(car)
    Column(modifier.fillMaxWidth().animateContentSize(Theme.spring()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Kicker(L("How full is the car?"))
        if (level == null || level.source == CarSocSource.ASSUMED) {
            Text(if (canControl) L("Level unknown. Choose it below.") else C("Level unknown"), style = Type.subheadline, color = Theme.ink)
        }
        if (canControl) {
            LevelChips(cars.chosenLevel(car) ?: level?.pct ?: EVText.ASSUMED_PCT, enabled = true) { pct -> scope.launch { cars.setLevel(car, pct) } }
        }
        AnimatedVisibility(receipt != null && outcome != null, enter = fadeIn(), exit = fadeOut()) {
            if (receipt != null && outcome != null) CommandReceipt(receipt, outcome.text, outcome.tone)
        }
    }
    SelectionHaptic(cars.chosenLevel(car))
    OutcomeHaptic(outcome?.tone)
}

/**
 * The car's goal, one per car, used wherever it is plugged in; on a
 * charger, whether the plan makes it.
 */
@Composable
internal fun CarGoalBlock(car: Car, cars: CarsModel, site: SiteModel, editGoal: (() -> Unit)?, editing: Boolean, modifier: Modifier = Modifier) {
    val zone = cars.zone
    val scope = rememberCoroutineScope()
    val save = cars.goalSave[car.id]
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Kicker(L("Goal"))
        val goal = car.goal
        if (goal != null) {
            val s = CarsModel.schedule(goal, site.minuteMs, zone)
            // One row: the goal, and a tap to change it. When it is reached,
            // or why not, stands with what the car does now.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp)
                    .clickable(enabled = cars.canControl, role = Role.Button, onClickLabel = C("Change the goal")) { editGoal?.invoke() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(EVText.goal(s, instant(site.minuteMs), zone), style = Type.headline, color = Theme.ink, modifier = Modifier.weight(1f).testTag("car.goal"))
                if (cars.canControl) {
                    Spacer(Modifier.width(8.dp))
                    Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(14.dp))
                }
            }
            val at = cars.readAtMs
            if (cars.fromCache && at != null) Hint(AppWords.format("Last known %@.", AppWords.clock(at, zone)))
            // The car's own choice, with its goal, wherever it is plugged in.
            // Without a goal FTW charges from spare solar anyway, so the
            // switch stands only beside one.
            if (site.canConfigure) {
                SurplusSwitch(cars.surplusOnly(car), cars.surplusSending(car), cars.surplusReceipt(car), cars.surplusOutcome(car), site.heardFromBox) { on ->
                    scope.launch { cars.setSurplusOnly(car, on) }
                }
            }
        } else {
            Text(L("No goal yet. Without one, FTW only charges from spare solar."), style = Type.subheadline, color = Theme.ink)
            if (cars.canControl) {
                SuggestedGoal(true, onUse = {
                    val g = EVText.suggestedGoal
                    scope.launch { cars.saveGoal(car, socPct = g.socPct, clock = g.clock, recurring = true, days = g.days) }
                }, onChange = { editGoal?.invoke() })
            }
        }
        if (save != null && !editing) Hint(LoadpointsModel.goalText(save), tone = if (save is LoadpointsModel.GoalSave.Failed) Theme.alarm else Theme.ink2)
    }
    GoalHaptic(save)
}

/** A plug-in the box cannot name and no longer asks about: a visitor's. */
@Composable
internal fun VisitorLine(modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(C("A visitor's car"), style = Type.subheadline.copy(fontWeight = FontWeight.Medium), color = Theme.ink)
        Text(C("FTW does not know this car, so it shows no level."), style = Type.footnote, color = Theme.ink2)
    }
}
