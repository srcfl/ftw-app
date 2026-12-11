package energy.ftw.app.car

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import energy.ftw.app.GlassButton
import energy.ftw.app.Kicker
import energy.ftw.app.L
import energy.ftw.app.Symbol
import energy.ftw.app.Type
import energy.ftw.charts.HapticOn
import energy.ftw.charts.Haptics
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ChargeText
import energy.ftw.kit.format.ChargeWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.shared.Haptic
import energy.ftw.shared.ReceiptLog
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// The car view's three charging controls beside the bar, which a tester
// found only on the box's own page (xorath, 14 Nov 2026). "Only spare
// solar" stands with the goal; the speed Charge now runs at and the home
// battery's help close the page, just over the bar. Only an owner's phone
// shows them, and each is one command with its receipt, as the bar's are.
// The twin of appleApp/FTW/Car/ChargeControls.swift.

/** Charge now's speed and the home battery's help, while the car is on a charger, as the bar is. */
@Composable
internal fun ChargeControls(
    lp: Loadpoint,
    model: LoadpointsModel,
    /** Only spare solar as the goal's switch shows it: the battery waits while it is on. */
    surplusOnly: Boolean,
    /** The box reads a home battery. */
    hasBattery: Boolean,
    /** The clock the battery's time left counts by, by the minute. */
    nowMs: Double,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        SpeedBlock(lp, model, enabled)
        if (hasBattery) BatteryBlock(lp, model, surplusOnly, nowMs, enabled)
    }
}

/**
 * "Only spare solar", with the goal: the car charges only from solar the
 * home does not use. One switch, one command; the line under it gives way
 * to the receipt in room of its own.
 */
@Composable
internal fun SurplusSwitch(
    on: Boolean,
    sending: Boolean,
    receipt: ReceiptLog?,
    outcome: EVText.Outcome?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    set: (Boolean) -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("car.surplus"), verticalAlignment = Alignment.CenterVertically) {
            Text(ChargeWords.text("Only spare solar"), style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink, modifier = Modifier.weight(1f))
            // On shows the live green, as on iPhone (`OnSwitch`). Material's
            // switch plays nothing; the iPhone's plays the system's tap.
            val view = LocalView.current
            Switch(
                checked = on,
                onCheckedChange = {
                    Haptics.playToggle(view, it)
                    set(it)
                },
                enabled = enabled && !sending,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Theme.live, checkedThumbColor = Color.White, checkedBorderColor = Theme.live,
                    uncheckedTrackColor = Theme.hairline, uncheckedThumbColor = Theme.ink2, uncheckedBorderColor = Theme.ink3,
                ),
            )
        }
        ReceiptSlot(ChargeWords.text("It may miss its goal."), receipt, outcome)
    }
    HapticOn(outcome?.tone) { _, tone -> tone?.haptic }
}

/**
 * The speed Charge now runs at, in amps, from the charger's floor to its
 * ceiling. Charge now starts at it; while Charge now runs, letting go
 * sends the new speed as the same hold, and the bar's receipt follows it.
 */
@Composable
internal fun SpeedBlock(lp: Loadpoint, model: LoadpointsModel, enabled: Boolean) {
    val range = EVText.current(lp)
    // Where the finger left the slider, until the box has answered.
    var held by remember { mutableStateOf<Float?>(null) }
    val scope = rememberCoroutineScope()
    val amps = held?.roundToInt() ?: model.speed(lp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Kicker(ChargeWords.text("Charging speed"))
        Text(ChargeText.speed(lp, amps), style = Theme.percent(Type.title3), color = Theme.ink, modifier = Modifier.clearAndSetSemantics {})
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${range.minA} A", style = Theme.percent(Type.footnote, FontWeight.Normal), color = Theme.ink2)
            Slider(
                value = held ?: model.speed(lp).toFloat(),
                onValueChange = { held = it },
                onValueChangeFinished = {
                    val v = held ?: return@Slider
                    scope.launch {
                        model.setSpeed(lp, v.roundToInt())
                        held = null
                    }
                },
                valueRange = range.minA.toFloat()..range.maxA.toFloat(),
                steps = (range.maxA - range.minA - 1).coerceAtLeast(0),
                enabled = enabled && !model.holdSending(lp),
                colors = SliderDefaults.colors(
                    thumbColor = Theme.ink, activeTrackColor = Theme.ink, inactiveTrackColor = Theme.hairline,
                    activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).testTag("car.speed").semantics {
                    contentDescription = ChargeWords.text("Charging speed")
                    stateDescription = ChargeText.speed(lp, amps)
                },
            )
            Text("${range.maxA} A", style = Theme.percent(Type.footnote, FontWeight.Normal), color = Theme.ink2)
        }
    }
    HapticOn(amps, Haptic.SELECTION)
}

/**
 * The home battery's help for a while (`loadpoint.boost`): what it keeps
 * and for how long, then one button. While it runs the same rows say what
 * it keeps and the time left, and the button stops it, in the same place.
 * The line under it says why Start rests or why it stopped last, and gives
 * way to the receipt.
 */
@Composable
internal fun BatteryBlock(lp: Loadpoint, model: LoadpointsModel, surplusOnly: Boolean, nowMs: Double, enabled: Boolean) {
    var reservePct by rememberSaveable { mutableIntStateOf(ChargeText.RESERVE_START) }
    var durationS by rememberSaveable { mutableIntStateOf(ChargeText.DURATION_START) }
    val on = lp.boostActive
    val sending = model.boostSending(lp)
    val hint = ChargeText.batteryHint(lp, surplusOnly)
    val scope = rememberCoroutineScope()
    val stacked = LocalDensity.current.fontScale >= 1.8f
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Kicker(ChargeWords.text("Home battery"))
        Text(
            ChargeWords.text(if (on) "The home battery may charge the car now." else "Let the home battery charge the car for a while."),
            style = Type.subheadline.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal),
            color = Theme.ink,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        LabelRow(ChargeWords.text(if (on) "Keeps at least" else "Keep at least"), stacked) {
            if (on) {
                Text(AppWords.percent(lp.boostReservePct ?: reservePct.toDouble()), style = value)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(AppWords.percent(reservePct.toDouble()), style = value)
                    ReserveSteps(reservePct, enabled) { reservePct = it }
                }
            }
        }
        LabelRow(ChargeWords.text(if (on) "Time left" else "For how long"), stacked) {
            val until = lp.boostExpiresAtMs
            if (on && until != null) {
                Text(ChargeText.left(untilMs = until, nowMs = nowMs), style = value)
            } else {
                Durations(durationS, enabled) { durationS = it }
            }
        }
        val spin = rememberInfiniteTransition(label = "sending")
        val turn by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1_200, easing = LinearEasing), RepeatMode.Restart), label = "turn")
        GlassButton(
            {
                scope.launch {
                    if (on) model.stopBoost(lp) else model.startBoost(lp, reservePct = reservePct, durationS = durationS)
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("car.battery.button").semantics {
                if (sending) stateDescription = L("Sending to your box…")
            },
            enabled = enabled && !sending && (on || !hint.blocks),
        ) {
            Icon(
                (if (sending) Symbol.DOTTED else if (on) Symbol.STOP_FILL else Symbol.BOLT_FILL).vector,
                contentDescription = null,
                modifier = Modifier.size(18.dp).then(if (sending) Modifier.rotate(turn) else Modifier),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (on) ChargeWords.text("Stop") else ChargeWords.format("Start for %@", ChargeText.duration(durationS)),
                style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
        ReceiptSlot(hint.text, model.boostReceipt(lp), model.boostOutcome(lp), Modifier.padding(top = 4.dp).testTag("car.battery.slot"))
    }
    HapticOn(model.boostOutcome(lp)?.tone) { _, tone -> tone?.haptic }
}

private val value get() = Theme.percent(Type.subheadline)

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

/** How long, as a menu of Core's lengths: the iPhone's menu picker. */
@Composable
private fun Durations(durationS: Int, enabled: Boolean, choose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, enabled = enabled, modifier = Modifier.testTag("car.battery.duration")) {
            Text(ChargeText.duration(durationS), style = value, color = Theme.ink)
            Spacer(Modifier.width(4.dp))
            Icon(Symbol.UP_DOWN.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Theme.raised) {
            for (d in ChargeText.durations) {
                DropdownMenuItem(
                    text = { Text(ChargeText.duration(d), style = Type.body, color = Theme.ink) },
                    onClick = {
                        open = false
                        choose(d)
                    },
                    leadingIcon = {
                        if (d == durationS) Icon(Symbol.CHECK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(18.dp)) else Spacer(Modifier.size(18.dp))
                    },
                )
            }
        }
    }
}

/**
 * Five down or five up from what the battery keeps: two buttons on one
 * capsule, as on iPhone, where the system's Stepper lost its touches to the
 * car view's page-wide drag (xorath, 21 Nov 2026).
 */
@Composable
private fun ReserveSteps(pct: Int, enabled: Boolean, set: (Int) -> Unit) {
    Row(
        Modifier.background(Theme.raised, CircleShape).testTag("car.battery.reserve"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Step(Symbol.MINUS, ChargeText.reserve(pct, up = false), pct, enabled, set)
        VerticalDivider(Modifier.height(18.dp), color = Theme.hairline)
        Step(Symbol.PLUS, ChargeText.reserve(pct, up = true), pct, enabled, set)
    }
}

@Composable
private fun Step(symbol: Symbol, next: Int, pct: Int, enabled: Boolean, set: (Int) -> Unit) {
    IconButton(
        { set(next) },
        enabled = enabled && next != pct,
        modifier = Modifier.size(width = 46.dp, height = 32.dp).semantics { contentDescription = AppWords.percent(next.toDouble()) },
    ) {
        Icon(symbol.vector, contentDescription = null, tint = if (next == pct) Theme.ink3 else Theme.ink, modifier = Modifier.size(18.dp))
    }
}

/**
 * Under a control: one quiet line, which gives way to the command's
 * receipt while one stands. Both keep their room, so nothing under them
 * moves when a receipt comes or goes.
 */
@Composable
internal fun ReceiptSlot(hint: String, receipt: ReceiptLog?, outcome: EVText.Outcome?, modifier: Modifier = Modifier) {
    val shown = receipt != null && outcome != null
    Box(modifier.fillMaxWidth()) {
        ReceiptSpace()
        Text(hint, style = Type.footnote, color = Theme.ink2, modifier = Modifier.alpha(if (shown) 0f else 1f))
        CommandReceipt(
            receipt ?: ReceiptLog(slots = listOf(ReceiptLog.Slot.SENT, ReceiptLog.Slot.ACCEPTED, ReceiptLog.Slot.CONFIRMED)),
            outcome?.text ?: " ",
            outcome?.tone ?: EVText.Outcome.Tone.WORKING,
            Modifier.alpha(if (shown) 1f else 0f),
        )
    }
}
