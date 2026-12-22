package energy.ftw.app.car

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import energy.ftw.app.GlassButton
import energy.ftw.app.L
import energy.ftw.app.Symbol
import energy.ftw.app.Type
import energy.ftw.charts.HapticOn
import energy.ftw.charts.Haptics
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ChargeOrder
import energy.ftw.kit.format.ChargeText
import energy.ftw.kit.format.ChargeWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.Haptic
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Charge now in one place (xorath, 14 Dec 2026): its speed, for how long,
 * and whether the home battery helps, chosen before Start. There were two
 * "charge now", and the home battery's own started nothing. While Charge
 * now runs the same rows change it, each sent at once with its receipt, and
 * the button goes back to the plan. Only an owner's phone opens it, with a
 * car on the charger. The twin of appleApp/FTW/Car/ChargeNowSheet.swift.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChargeNowSheet(
    lp: Loadpoint,
    model: LoadpointsModel,
    /** Only spare solar as the goal's switch shows it: the battery waits while it is on. */
    surplusOnly: Boolean,
    /** The box reads a home battery. */
    hasBattery: Boolean,
    /** The clock the start's note counts from, by the minute. */
    nowMs: Double,
    /** The box answers: without it nothing here can be sent. */
    enabled: Boolean,
    dismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close() {
        scope.launch { state.hide() }.invokeOnCompletion { dismiss() }
    }
    // Where the finger left the slider, until the box has answered.
    var held by remember { mutableStateOf<Float?>(null) }
    // The time and the battery's help for the next Start.
    var durationS by rememberSaveable { mutableStateOf<Int?>(null) }
    var helps by rememberSaveable { mutableStateOf(false) }
    var reservePct by rememberSaveable { mutableIntStateOf(ChargeText.RESERVE_START) }

    val running = EVText.isHolding(lp)
    // The switch acts on the box rather than on the next Start, also when
    // the help began elsewhere.
    val live = running || lp.boostActive
    val helpsShown = if (live) lp.boostActive else helps
    val hint = ChargeText.batteryHint(lp, surplusOnly)
    val blocked = hint?.blocks == true
    val sending = model.holdSending(lp) || model.boostSending(lp)
    val amps = held?.roundToInt() ?: model.speed(lp)
    val order = ChargeOrder(amps, durationS, if (hasBattery && helpsShown && !blocked) reservePct else null)
    val can = enabled && !sending
    val stacked = LocalDensity.current.fontScale >= 1.8f

    // Nothing here means anything without a car on the charger.
    LaunchedEffect(lp.pluggedIn) { if (!lp.pluggedIn) close() }

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = state, containerColor = Theme.ground, contentColor = Theme.ink) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Text(
                    L("Charge now"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Theme.ink,
                    modifier = Modifier.align(Alignment.Center).semantics { heading() },
                )
                IconButton(onClick = ::close, modifier = Modifier.align(Alignment.CenterEnd).testTag("charge.close")) {
                    Icon(Symbol.XMARK.vector, contentDescription = NodeWords.text("Close"), tint = Theme.ink, modifier = Modifier.size(20.dp))
                }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).widthIn(max = 640.dp).fillMaxWidth()
                    .padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 16.dp).animateContentSize(Theme.spring()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // In amps, from the charger's floor to its ceiling. While
                // Charge now runs, letting go sends the new speed as the
                // same hold.
                Speed(lp, amps, held ?: model.speed(lp).toFloat(), can, move = { held = it }) {
                    val v = held ?: return@Speed
                    scope.launch {
                        model.setSpeed(lp, v.roundToInt())
                        held = null
                    }
                }
                val times = ChargeText.times(lp)
                if (times.isNotEmpty()) {
                    LabelRow(ChargeWords.text("For how long"), stacked) {
                        // Before Start a choice; while it runs the new time,
                        // sent at once.
                        Times(ChargeText.time(lp, durationS, model.zone), times, can) { s ->
                            if (running) scope.launch { model.setTime(lp, s) } else durationS = s
                        }
                    }
                }
                if (hasBattery) {
                    BatterySwitch(helpsShown && !blocked, can && !blocked) { on ->
                        // Off here is off for the next Start too.
                        helps = on
                        if (live) scope.launch { model.setHelp(lp, if (on) reservePct else null) }
                    }
                    if (hint != null) Text(hint.text, style = Type.footnote, color = Theme.ink2)
                    if (helpsShown && !blocked) {
                        LabelRow(ChargeWords.text(if (lp.boostActive) "Keeps at least" else "Keep at least"), stacked) {
                            if (lp.boostActive) {
                                Text(AppWords.percent(lp.boostReservePct ?: reservePct.toDouble()), style = value)
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(AppWords.percent(reservePct.toDouble()), style = value)
                                    ReserveSteps(reservePct, can) { reservePct = it }
                                }
                            }
                        }
                    }
                }
                // Before Start, what it will do; while it runs, what it does
                // and when it ends. The receipt of a change made here takes
                // the same room: the charge's while it travels, else the
                // battery's.
                val ofHold = running && (model.holdSending(lp) || model.boostStep[lp.id] == null)
                val receipt = if (ofHold) model.holdReceipt(lp) else model.boostReceipt(lp)
                val outcome = if (ofHold) model.holdOutcome(lp) else model.boostOutcome(lp)
                ReceiptSlot(if (running) ChargeText.runningNote(lp, model.zone) else ChargeText.startNote(order, nowMs, model.zone), receipt, outcome)
                HapticOn(outcome?.tone) { _, tone -> tone?.haptic }
                // Asked again while the car draws nothing: the box takes the
                // same Charge now once more.
                if (!running || EVText.tapSends(EVText.HoldChoice.CHARGE_NOW, lp)) {
                    GlassButton(
                        {
                            TapToSent.tapped()
                            scope.launch { if (running) model.startAgain(lp) else model.start(lp, order) }
                            close()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("charge.start"),
                        prominent = true,
                        enabled = can,
                    ) {
                        Icon(Symbol.BOLT_FILL.vector, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(ChargeWords.text(if (running) "Start again" else "Start"), style = Type.headline, maxLines = 1)
                    }
                }
                if (running) {
                    GlassButton(
                        {
                            scope.launch { model.backToPlan(lp) }
                            close()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("charge.back"),
                        enabled = can,
                    ) { Text(AppWords.text("Back to the plan"), style = Type.headline, maxLines = 1) }
                }
            }
        }
    }
}

private val value get() = Theme.percent(Type.subheadline)

@Composable
private fun Speed(lp: Loadpoint, amps: Int, at: Float, enabled: Boolean, move: (Float) -> Unit, letGo: () -> Unit) {
    val range = EVText.current(lp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(ChargeText.speed(lp, amps), style = Theme.percent(Type.title3), color = Theme.ink, modifier = Modifier.clearAndSetSemantics {})
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${range.minA}\u00a0A", style = Theme.percent(Type.footnote, FontWeight.Normal), color = Theme.ink2)
            Slider(
                value = at,
                onValueChange = move,
                onValueChangeFinished = letGo,
                valueRange = range.minA.toFloat()..range.maxA.toFloat(),
                steps = (range.maxA - range.minA - 1).coerceAtLeast(0),
                enabled = enabled,
                colors = SliderDefaults.colors(
                    thumbColor = Theme.ink, activeTrackColor = Theme.ink, inactiveTrackColor = Theme.hairline,
                    activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).testTag("car.speed").semantics {
                    contentDescription = ChargeWords.text("Charging speed")
                    stateDescription = ChargeText.speed(lp, amps)
                },
            )
            Text("${range.maxA}\u00a0A", style = Theme.percent(Type.footnote, FontWeight.Normal), color = Theme.ink2)
        }
    }
    HapticOn(amps, Haptic.SELECTION)
}

/** How long, as a menu: until the owner stops it, or one of the box's times. */
@Composable
private fun Times(shown: String, times: List<Int>, enabled: Boolean, choose: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        // Flush with the switch under it.
        TextButton({ open = true }, enabled = enabled, contentPadding = PaddingValues(0.dp), modifier = Modifier.testTag("charge.time")) {
            Text(shown, style = value, color = Theme.ink)
            Spacer(Modifier.width(4.dp))
            Icon(Symbol.UP_DOWN.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Theme.raised) {
            for (s in listOf<Int?>(null) + times) {
                DropdownMenuItem(
                    text = { Text(s?.let(ChargeText::duration) ?: ChargeWords.text("Until I stop it"), style = Type.body, color = Theme.ink) },
                    onClick = {
                        open = false
                        choose(s)
                    },
                )
            }
        }
    }
}

@Composable
private fun BatterySwitch(on: Boolean, enabled: Boolean, set: (Boolean) -> Unit) {
    val view = LocalView.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(ChargeWords.text("Use the home battery"), style = Type.subheadline, color = Theme.ink2, modifier = Modifier.weight(1f))
        Switch(
            checked = on,
            onCheckedChange = {
                Haptics.playToggle(view, it)
                set(it)
            },
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Theme.live, checkedThumbColor = Color.White, checkedBorderColor = Theme.live,
                uncheckedTrackColor = Theme.hairline, uncheckedThumbColor = Theme.ink2, uncheckedBorderColor = Theme.ink3,
            ),
            modifier = Modifier.testTag("car.battery").semantics { contentDescription = ChargeWords.text("Use the home battery") },
        )
    }
}

/**
 * A label and its value or control, the same height either way; at the
 * largest sizes the label stands over it, so neither wraps.
 */
@Composable
private fun LabelRow(label: String, stacked: Boolean, content: @Composable () -> Unit) {
    val text: @Composable () -> Unit = { Text(label, style = Type.subheadline, color = Theme.ink2) }
    if (stacked) {
        Column(Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            text()
            content()
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            text()
            Spacer(Modifier.weight(1f))
            content()
        }
    }
}
