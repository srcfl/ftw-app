package energy.ftw.app.car

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import energy.ftw.app.GlassButton
import energy.ftw.app.L
import energy.ftw.app.Type
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.HapticOn
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.shownName
import energy.ftw.kit.state.HomeModels
import energy.ftw.shared.Haptic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

// "How full is the car?" over the home, for a plugged-in car nothing on the
// box reads: the twin of LevelAskSheet in appleApp/FTW/Car/LevelAsk.swift.
// The car's own page asks under its level (CarView).

/** The plug-ins whose car's level was asked for, on this phone; the iPhone's `FTWLevelAsked`. */
private const val ASKED_KEY = "FTWLevelAsked"

/**
 * Asks over any page of the home but the car's own ([onCarPage]), once per
 * plug-in. The models are read in a flow, so a reading a second draws
 * nothing here.
 */
@Composable
internal fun LevelAsk(home: HomeModels, onCarPage: Boolean) {
    val context = LocalContext.current
    var carId by rememberSaveable { mutableStateOf<String?>(null) }
    val onCarPageNow by rememberUpdatedState(onCarPage)
    LaunchedEffect(home) {
        var asked by mutableStateOf(askedOn(context))
        snapshotFlow { if (carId == null) home.cars.levelAsk(asked) else null }.filterNotNull().collect { ask ->
            asked = ask.addedTo(asked)
            PreferencesDefaults.of(context).set(ASKED_KEY, asked)
            if (!onCarPageNow) carId = ask.carId
        }
    }
    carId?.let { id -> LevelAskSheet(home, id) { carId = null } }
}

private fun askedOn(context: Context): String = PreferencesDefaults.of(context).string(ASKED_KEY) ?: ""

/** The question, the car's battery to drag, Set and Not now. It closes once the box has the level. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LevelAskSheet(home: HomeModels, carId: String, dismiss: () -> Unit) {
    val cars = home.cars
    val car = cars.car(carId)
    val needed = car != null && cars.needsLevel(car)
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close() {
        scope.launch { state.hide() }.invokeOnCompletion { dismiss() }
    }
    // Told here or by the car itself, or the cable is out.
    LaunchedEffect(needed) {
        if (needed) return@LaunchedEffect
        delay(1_200)
        close()
    }
    // Where a finger left the level; null while it is the box's guess.
    var chosen by rememberSaveable { mutableStateOf<Double?>(null) }
    val pct = chosen ?: car?.let(cars::level)?.pct ?: EVText.ASSUMED_PCT
    val receipt = car?.let(cars::levelReceipt)
    val outcome = car?.let(cars::levelOutcome)
    val enabled = car != null && home.site.heardFromBox
    val set = {
        // Nothing is sent until Set, so the guess it opens on can be
        // confirmed as it stands.
        chosen = pct
        if (car != null) scope.launch { cars.setLevel(car, pct) }
        Unit
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = state, containerColor = Theme.ground, contentColor = Theme.ink) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 8.dp).animateContentSize(Theme.spring()).testTag("car.level.ask"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val words = @Composable { modifier: Modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(L("How full is the car?"), style = Type.headline, color = Theme.ink, modifier = Modifier.semantics { heading() })
                    Text(CarWords.format("%@ has not told FTW. Drag to its level.", car?.shownName ?: C("The car")), style = Type.footnote, color = Theme.ink2)
                }
            }
            val button = @Composable {
                GlassButton(set, modifier = Modifier.testTag("car.level.set"), prominent = true, enabled = enabled) {
                    Text(AppWords.format("Set %@", AppWords.percent(pct)), style = Theme.percent(Type.subheadline), maxLines = 1, softWrap = false)
                }
            }
            if (LocalDensity.current.fontScale >= 1.8f) {
                words(Modifier.fillMaxWidth())
                button()
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    words(Modifier.weight(1f))
                    button()
                }
            }
            LevelDrag(pct, guessed = chosen == null, enabled = enabled) { chosen = it }
            AnimatedVisibility(receipt != null && outcome != null, enter = fadeIn(), exit = fadeOut()) {
                if (receipt != null && outcome != null) CommandReceipt(receipt, outcome.text, outcome.tone)
            }
            TextButton(onClick = ::close, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("car.level.later")) {
                Text(L("Not now"), style = Type.body, color = Theme.ink2)
            }
        }
    }
    HapticOn(outcome?.tone) { _, tone -> tone?.haptic }
}

/**
 * The car's battery on its side, in the car's colour: a finger anywhere on
 * it sets the level, by fives. Faint while it is the box's guess.
 */
@Composable
private fun LevelDrag(pct: Double, guessed: Boolean, enabled: Boolean, set: (Double) -> Unit) {
    val setNow by rememberUpdatedState(set)
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(56.dp).clip(shape).background(Theme.raised).border(1.dp, Theme.hairline, shape)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // Taken at the touch, so the sheet does not follow the finger.
                    down.consume()
                    setNow(EVText.draggedLevel(down.position.x.toDouble(), size.width.toDouble()))
                    horizontalDrag(down.id) { change ->
                        change.consume()
                        setNow(EVText.draggedLevel(change.position.x.toDouble(), size.width.toDouble()))
                    }
                }
            }
            .clearAndSetSemantics {
                testTag = "car.level.drag"
                contentDescription = C("Charge level")
                stateDescription = AppWords.percent(pct)
                progressBarRangeInfo = ProgressBarRangeInfo(pct.toFloat(), 0f..100f, steps = 19)
                if (enabled) {
                    setProgress { to ->
                        setNow(EVText.draggedLevel(to.toDouble(), 100.0))
                        true
                    }
                } else {
                    disabled()
                }
            },
    ) {
        val filled = maxWidth * (pct / 100).coerceIn(0.0, 1.0).toFloat()
        Box(Modifier.width(filled).fillMaxHeight().background(Theme.car.copy(alpha = if (guessed) 0.35f else 0.85f)))
        Box(
            Modifier.align(Alignment.CenterStart).offset(x = (filled - 10.dp).coerceAtLeast(8.dp).coerceAtMost(maxWidth - 12.dp))
                .size(width = 4.dp, height = 24.dp).background(Theme.ink, CircleShape),
        )
    }
    HapticOn(pct, Haptic.SELECTION)
}
