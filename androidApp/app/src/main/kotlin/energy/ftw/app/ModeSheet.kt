package energy.ftw.app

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
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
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
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.state.AwayModel
import energy.ftw.kit.state.AwayWords
import energy.ftw.kit.state.ModeModel
import energy.ftw.kit.state.ModeWords
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.PlanShare
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * How the home is run: the plan, with its planning style and whether the
 * battery may sell, or one of the manual modes. Each choice goes to the
 * box at once; there is no Save. A tap answers with a haptic, the row
 * waits with a turning mark while the box's mode keeps its tick, and the
 * receipt sits in a bar of fixed height at the foot, so no row moves under
 * the finger. A mode the box applied closes the sheet. The style is a
 * scale with five stops, sent when the finger lets go; the sheet stays,
 * and says what the new plan moved. Android's own sheet, as iPhone's.
 *
 * Under the modes, where the box plans for an empty house: Home or Away,
 * with a return time (srcfl/ftw-app#374). The box's choice keeps its tick
 * until the box answers, as a mode does; a viewer sees it and cannot
 * change it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModeSheet(mode: ModeModel, away: AwayModel, plan: PlanShare?, dismiss: () -> Unit) {
    // The change the sheet opened on, which is not its own to close for: a
    // sheet opened again just after a mode was applied stays open.
    val openedOn = remember { mode.change }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close() {
        scope.launch { state.hide() }.invokeOnCompletion { dismiss() }
    }
    DisposableEffect(mode, away) {
        mode.activate()
        away.activate()
        onDispose {
            mode.deactivate()
            away.deactivate()
        }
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
                AwaySection(mode, away)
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

/**
 * Home or Away, where the box plans for an empty house. Away goes at once,
 * with no end; the return time is set under it.
 */
@Composable
private fun AwaySection(mode: ModeModel, away: AwayModel) {
    if (!away.offered) return
    val scope = rememberCoroutineScope()
    SheetSection(
        header = AwayWords.text("Home or away"),
        footer = away.foot,
        footerColor = if (away.problem == null) Theme.ink2 else Theme.alarm,
        footerTag = "mode.away.foot",
    ) {
        Choice(
            mode,
            title = AwayWords.text("Home"),
            help = AwayWords.text("FTW plans for your usual use."),
            selected = !away.isAway,
            waiting = away.pending == AwayModel.Ask.Home,
            id = "home",
            enabled = away.canChange,
        ) { scope.launch { away.set(AwayModel.Ask.Home) } }
        Divider()
        Choice(
            mode,
            title = AwayWords.text("Away"),
            help = AwayWords.text("FTW plans for an empty house. Heating and car charging stay as they are."),
            selected = away.isAway,
            waiting = leaving(away),
            id = "away",
            enabled = away.canChange,
        ) { scope.launch { away.set(AwayModel.Ask.Away(untilMs = null)) } }
        if (away.isAway) AwayReturn(away)
    }
}

/** Away was asked for from Home and is on its way. */
private fun leaving(away: AwayModel): Boolean = away.pending is AwayModel.Ask.Away && !away.isAway

/**
 * The return time under Away: a switch for a set time, and the time, in
 * the household's own zone. The time's row opens the system's calendar and
 * then its clock; the time goes to the box once both are confirmed, and
 * what the box answers is what stays.
 */
@Composable
private fun AwayReturn(away: AwayModel) {
    val scope = rememberCoroutineScope()
    var choosingDate by remember { mutableStateOf(false) }
    // The date chosen, while the clock for it is open.
    var date by remember { mutableStateOf<LocalDate?>(null) }
    Divider()
    // On asks for this hour tomorrow, which the owner then moves; off asks
    // for Away with no end.
    SwitchRow(
        AwayWords.text("Back at a set time"),
        checked = away.shownUntilMs != null,
        modifier = Modifier.testTag("mode.away.timed"),
        enabled = away.canChange,
    ) { on -> scope.launch { away.set(AwayModel.Ask.Away(if (on) AwayModel.suggestedUntilMs(away.nowMs) else null)) } }
    val shown = away.shownUntilMs ?: return
    Divider()
    ListRow(
        AwayWords.text("Back"),
        modifier = Modifier.testTag("mode.away.until"),
        value = AppWords.day(shown, away.nowMs, away.zone),
        enabled = away.canChange,
    ) { choosingDate = true }
    if (choosingDate) {
        ReturnDate(shown, away.nowMs, away.zone, dismiss = { choosingDate = false }) {
            choosingDate = false
            date = it
        }
    }
    date?.let { day ->
        ReturnClock(shown, away.zone, dismiss = { date = null }) { clock ->
            date = null
            scope.launch { away.set(AwayModel.Ask.Away(returnMs(day, clock, away.zone, away.nowMs))) }
        }
    }
}

private const val DAY_MS = 86_400_000L

/** The day a moment falls on in [zone], as days since 1970. */
private fun epochDay(ms: Double, zone: ZoneId): Long = Instant.ofEpochMilli(ms.toLong()).atZone(zone).toLocalDate().toEpochDay()

/**
 * The days the calendar offers, as days since 1970: from the nearest
 * return time to the farthest, in the household's zone.
 */
internal fun returnDays(nowMs: Double, zone: ZoneId): LongRange =
    epochDay(nowMs + AwayModel.SOONEST_MS, zone)..epochDay(nowMs + AwayModel.LONGEST_MS, zone)

/**
 * A date and a clock in [zone] as a return time, held between the nearest
 * and the farthest the box is asked for.
 */
internal fun returnMs(date: LocalDate, clock: LocalTime, zone: ZoneId, nowMs: Double): Double =
    LocalDateTime.of(date, clock).atZone(zone).toInstant().toEpochMilli().toDouble()
        .coerceIn(nowMs + AwayModel.SOONEST_MS, nowMs + AwayModel.LONGEST_MS)

/**
 * The day of the return, on the system's calendar, which counts its days
 * in UTC.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReturnDate(shown: Double, nowMs: Double, zone: ZoneId, dismiss: () -> Unit, choose: (LocalDate) -> Unit) {
    val days = remember { returnDays(nowMs, zone) }
    val years = remember { LocalDate.ofEpochDay(days.first).year..LocalDate.ofEpochDay(days.last).year }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = epochDay(shown, zone).coerceIn(days) * DAY_MS,
        yearRange = years,
        selectableDates = remember {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = Math.floorDiv(utcTimeMillis, DAY_MS) in days

                override fun isSelectableYear(year: Int): Boolean = year in years
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let { choose(LocalDate.ofEpochDay(Math.floorDiv(it, DAY_MS))) } }) {
                Text(NodeWords.text("OK"), color = Theme.ink)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(NodeWords.text("Cancel"), color = Theme.ink) } },
    ) { DatePicker(state) }
}

/** The clock of the return, on the household's 24-hour clock. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReturnClock(shown: Double, zone: ZoneId, dismiss: () -> Unit, choose: (LocalTime) -> Unit) {
    val at = remember { Instant.ofEpochMilli(shown.toLong()).atZone(zone) }
    val state = rememberTimePickerState(initialHour = at.hour, initialMinute = at.minute, is24Hour = true)
    TimePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = {
            TextButton(onClick = { choose(LocalTime.of(state.hour, state.minute)) }) { Text(NodeWords.text("OK"), color = Theme.ink) }
        },
        title = { TimePickerDialogDefaults.Title(TimePickerDisplayMode.Picker) },
        dismissButton = { TextButton(onClick = dismiss) { Text(NodeWords.text("Cancel"), color = Theme.ink) } },
    ) { TimePicker(state, colors = clockColors()) }
}

@Composable
private fun SheetSection(
    header: String,
    footer: String? = null,
    footerColor: Color = Theme.ink2,
    footerTag: String? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(header, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Theme.ink2, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().background(Theme.raised, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))) { content() }
        if (footer != null) {
            Text(
                footer,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = footerColor,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp).then(if (footerTag != null) Modifier.testTag(footerTag) else Modifier),
            )
        }
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
}

/** A row to choose. [enabled] stands in for the mode's own rule, for a row that is not a mode. */
@Composable
private fun Choice(mode: ModeModel, title: String, help: String, selected: Boolean, waiting: Boolean, id: String, enabled: Boolean? = null, run: () -> Unit) {
    val canSet = enabled ?: canSet(mode)
    // The running mode never greys out; the others rest while a change is
    // on its way or the box is out of reach, and the bar says why.
    val live = selected || waiting || canSet
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = live, role = Role.RadioButton) { if (!selected && canSet) run() }
            .alpha(if (live) 1f else 0.45f)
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
            waiting -> Symbol.DOTTED
            selected -> Symbol.CHECK_CIRCLE_FILL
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
