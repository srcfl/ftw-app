package energy.ftw.app.car

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import energy.ftw.app.Symbol
import energy.ftw.app.Type
import energy.ftw.charts.HapticOn
import energy.ftw.charts.Haptics
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ChargeText
import energy.ftw.kit.format.ChargeWords
import energy.ftw.kit.format.EVText
import energy.ftw.shared.ReceiptLog

// The small controls the car view and the Charge now sheet share. Each is
// one command with its receipt, as the bar's are, and only an owner's phone
// shows them. The twin of appleApp/FTW/Car/ChargeControls.swift.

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
 * Five down or five up from what the battery keeps: two buttons on one
 * capsule, as on iPhone, where the system's Stepper lost its touches to the
 * car view's page-wide drag (xorath, 21 Nov 2026).
 */
@Composable
internal fun ReserveSteps(pct: Int, enabled: Boolean, set: (Int) -> Unit) {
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
