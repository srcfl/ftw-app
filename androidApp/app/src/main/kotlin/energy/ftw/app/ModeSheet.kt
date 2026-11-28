package energy.ftw.app

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.Theme
import energy.ftw.kit.format.EVText
import energy.ftw.kit.state.ModeModel
import energy.ftw.kit.state.ModeWords
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.PlanShare
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How the home is run: the plan, with its planning style and whether the
 * battery may sell, or one of the manual modes. Each choice goes to the
 * box at once; there is no Save. A tap answers with a haptic, the row
 * waits with a turning mark while the box's mode keeps its tick, and the
 * receipt sits in a bar of fixed height at the foot, so no row moves under
 * the finger. A mode the box applied closes the sheet. The style is a
 * scale with five stops, sent when the finger lets go; the sheet stays,
 * and says what the new plan moved. Android's own sheet, as iPhone's.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModeSheet(mode: ModeModel, plan: PlanShare?, dismiss: () -> Unit) {
    // The change the sheet opened on, which is not its own to close for: a
    // sheet opened again just after a mode was applied stays open.
    val openedOn = remember { mode.change }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close() {
        scope.launch { state.hide() }.invokeOnCompletion { dismiss() }
    }
    DisposableEffect(mode) {
        mode.activate()
        onDispose { mode.deactivate() }
    }
    // A mode the box applied: the tick has moved and the haptic said so; a
    // moment later the sheet goes. A style or a sale stays, since the
    // reader may change the other too.
    val change = mode.change
    LaunchedEffect(change?.result) {
        if (change == null || change == openedOn || change.result != ModeModel.Change.Result.Applied || change.ask !is ModeModel.Ask.Mode) return@LaunchedEffect
        delay(900)
        close()
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = state, containerColor = Theme.ground, contentColor = Theme.ink) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Text(
                    NodeWords.text("Mode"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Theme.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                IconButton(onClick = ::close, modifier = Modifier.align(Alignment.CenterEnd).testTag("mode.close")) {
                    Icon(Symbol.XMARK.vector, contentDescription = NodeWords.text("Close"), tint = Theme.ink, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                PlanSection(mode, plan)
                ManualSection(mode)
            }
            ReceiptBar(mode)
        }
    }
}

/** Whether the plan runs, as the box has it until it answers, so the plan's settings hold still while a change waits. */
private fun onPlan(mode: ModeModel): Boolean = ModeWords.isPlan(if (mode.pending == null) mode.shown else mode.actual)

/** The box's mode keeps its tick until the box answers; the row asked for waits beside it. */
private fun ticked(mode: ModeModel, isRow: (String?) -> Boolean): Boolean = if (mode.pending == null) isRow(mode.shown) else isRow(mode.actual)

/** A change can go: the stream is up and nothing else is on its way. */
private fun canSet(mode: ModeModel): Boolean = mode.connected && !mode.sending

@Composable
private fun PlanSection(mode: ModeModel, plan: PlanShare?) {
    val scope = rememberCoroutineScope()
    SheetSection(header = NodeWords.text("How your home is run")) {
        Choice(
            mode,
            title = NodeWords.text("Plan"),
            help = ModeWords.help(mode.info(mode.prefs?.mappedMode ?: ModeModel.planFallback)),
            selected = ticked(mode) { ModeWords.isPlan(it) },
            waiting = mode.pending?.let { ModeWords.isPlan(it) } ?: false,
            id = "plan",
        ) { scope.launch { mode.usePlan() } }
        Divider()
        // The plan's own settings stay in place whatever runs, so the list
        // never changes length under the finger. The scale rests by itself
        // while a manual mode runs.
        StyleScale(mode, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), moved = plan?.moved)
        Divider()
        // On is a state: lime, where the ink tint would hide the knob.
        SwitchRow(
            NodeWords.text("Let the battery sell to the grid when it pays"),
            checked = mode.shownExport ?: false,
            enabled = canSet(mode) && mode.prefs != null && onPlan(mode),
        ) { on -> scope.launch { mode.setExport(on) } }
    }
}

@Composable
private fun ManualSection(mode: ModeModel) {
    val manual = mode.manualModes
    if (manual.isEmpty()) return
    val scope = rememberCoroutineScope()
    SheetSection(header = NodeWords.text("Manual"), footer = NodeWords.text("A manual mode runs until you choose another.")) {
        manual.forEachIndexed { i, m ->
            if (i > 0) Divider()
            Choice(
                mode,
                title = ModeWords.name(m),
                help = ModeWords.help(m),
                selected = ticked(mode) { it == m.key },
                waiting = mode.pending == m.key,
                id = m.key,
            ) { scope.launch { mode.set(m.key) } }
        }
    }
}

@Composable
private fun SheetSection(header: String, footer: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(header, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Theme.ink2, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().background(Theme.raised, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))) { content() }
        if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Theme.ink2, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
}

@Composable
private fun Choice(mode: ModeModel, title: String, help: String, selected: Boolean, waiting: Boolean, id: String, run: () -> Unit) {
    // The running mode never greys out; the others rest while a change is
    // on its way or the box is out of reach, and the bar says why.
    val enabled = selected || waiting || canSet(mode)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.RadioButton) { if (!selected && canSet(mode)) run() }
            .alpha(if (enabled) 1f else 0.45f)
            .semantics {
                this.selected = selected
                if (waiting) stateDescription = NodeWords.text("Sending to your box…")
            }
            .testTag("mode.choice.$id")
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
            if (help.isNotEmpty()) Text(help, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Theme.ink2)
        }
        val symbol = when {
            waiting -> Symbol.WAITING
            selected -> Symbol.CHECK_CIRCLE
            else -> Symbol.CIRCLE
        }
        AnimatedContent(symbol, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "mark") { s ->
            Icon(s.vector, contentDescription = null, tint = if (selected || waiting) Theme.ink else Theme.ink3, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * The foot of the sheet: why the choices rest, or the receipt of the last
 * change. Its height is held for the longest receipt, so nothing above it
 * moves when one arrives.
 */
@Composable
private fun ReceiptBar(mode: ModeModel) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp).testTag("mode.receipt")) {
        ReceiptRoom()
        val outcome = mode.outcome
        if (outcome != null) {
            ReceiptView(outcome, Modifier.fillMaxWidth())
        } else if (!mode.connected) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Symbol.CLOUD_SLASH.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.size(18.dp))
                Text(
                    NodeWords.text("Waiting for your box. You can choose when it answers."),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = Theme.ink2,
                    textAlign = TextAlign.Start,
                )
            }
        }
    }
}

/** The haptic for the box's answer, once, as iPhone's `.success`, `.warning` and `.error`. */
internal object ModeFeedback {
    fun play(view: View, tone: EVText.Outcome.Tone?) {
        val constant = when (tone) {
            EVText.Outcome.Tone.DONE -> HapticFeedbackConstants.CONFIRM
            EVText.Outcome.Tone.WARNING, EVText.Outcome.Tone.FAILED -> HapticFeedbackConstants.REJECT
            else -> return
        }
        view.performHapticFeedback(constant)
    }
}
