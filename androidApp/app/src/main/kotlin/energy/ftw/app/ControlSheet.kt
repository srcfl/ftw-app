package energy.ftw.app

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.platform.NetworkState
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ControlFeedback
import energy.ftw.kit.format.ControlRow
import energy.ftw.kit.format.ControlWords
import energy.ftw.kit.format.JournalEntry
import energy.ftw.kit.format.PlanNow
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.ControlJournal
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.InControl
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.StatusLine
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * What the status line opens: the box's own answer to "Are we in
 * control?", as plain rows, with the same words as the box's page. First
 * the home as a whole and how its readings reach this phone, then one
 * section per device function: what it does, how FTW knows, and the
 * numbers behind it. Under what needs a look now, what happened: the box's
 * own record of the last day's warnings, kept after they passed. When the
 * box is out of reach, it opens on what to do. Android's own sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ControlSheet(app: AppModel, home: HomeModels, dismiss: () -> Unit) {
    val check = home.control
    val journal = home.journal
    val site = home.site
    val zone = site.session.box?.let { runCatching { ZoneId.of(it.tz) }.getOrNull() } ?: ZoneId.systemDefault()
    val state = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    fun needsLook(row: ControlRow) = row.severity == "warning" || row.severity == "alarm"
    // Asked when the sheet opens, and again when the stream says something
    // that changes the answer. Never on a timer. The journal is read after
    // the answer, so the answer comes first.
    LaunchedEffect(check.key) {
        check.read()
        journal.read()
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = state, containerColor = Theme.ground, contentColor = Theme.ink) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Text(
                ControlWords.text("Are we in control?"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Theme.ink,
                modifier = Modifier.align(Alignment.Center).semantics { heading() },
            )
            IconButton(
                onClick = { scope.launch { state.hide() }.invokeOnCompletion { dismiss() } },
                modifier = Modifier.align(Alignment.CenterEnd).testTag("control.close"),
            ) {
                Icon(Symbol.XMARK.vector, contentDescription = NodeWords.text("Close"), tint = Theme.ink, modifier = Modifier.size(20.dp))
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().animateContentSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item("home") { HomeSection(app, home, zone) }
            // What needs a look comes straight under the answer, before the
            // legend, so the sheet opens on why.
            for (row in check.rows.filter(::needsLook)) item("device:${row.id}") { DeviceSection(row, check.live, zone) }
            check.planWords?.let { words ->
                item("plan-now") {
                    SheetGroup(header = ControlWords.text("Plan and now")) { Box(Modifier.padding(16.dp)) { PlanNowBlock(words) } }
                }
            }
            // A warning that has passed stays here, as the box kept it.
            if (journal.shown) item("journal") { HappenedSection(journal) }
            item("legend") { Legend() }
            app.connectHelp?.let { help ->
                item("help") {
                    SheetGroup {
                        TextRow(help)
                        Divider()
                        ListRow(NodeWords.text("Try again")) { scope.launch { app.connect() } }
                        Divider()
                        ListRow(NodeWords.text("Get this phone back in")) {
                            dismiss()
                            app.recovering = true
                        }
                    }
                }
            }
            // Out of reach with no sentence of help: the three things to check.
            val reach = StatusLine.facts(site, home.nodes.mode, demo = app.isDemo, online = NetworkState.online, noCarrier = app.connectHelp != null, receipt = null).reach
            val steps = StatusLine.whatToTry(reach, app.connectHelp)
            if (steps.isNotEmpty()) {
                item("whatToTry") {
                    SheetGroup {
                        steps.forEachIndexed { i, step ->
                            if (i > 0) Divider()
                            TextRow(step)
                        }
                    }
                }
            }
            for (row in check.rows.filterNot(::needsLook)) item("device:${row.id}") { DeviceSection(row, check.live, zone) }
        }
    }
}

/** One group of the sheet: a header, rows on the raised colour in one rounded block, a footer. */
@Composable
private fun SheetGroup(header: String? = null, footer: String? = null, rows: @Composable () -> Unit) {
    Column(Modifier.widthIn(max = READABLE).fillMaxWidth().padding(bottom = 28.dp)) {
        if (header != null) {
            Text(header, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Theme.ink2, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp).semantics { heading() })
        }
        Column(Modifier.fillMaxWidth().background(Theme.raised, RoundedCornerShape(22.dp))) { rows() }
        if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Theme.ink2, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
}

/** The whole home in one answer, how the readings reach this phone, the mode and its receipt. */
@Composable
private fun HomeSection(app: AppModel, home: HomeModels, zone: ZoneId) {
    val check = home.control
    val site = home.site
    val mode = home.nodes.mode
    val answer = summary(home, zone)
    val footer = when {
        check.readAtMs != null && check.rows.isNotEmpty() -> NodeWords.format("Read from your box at %@.", AppWords.clock(check.readAtMs ?: 0.0, zone))
        check.problem != null -> check.problem
        !check.canRead && site.session.phase == energy.ftw.shared.SessionPhase.STREAMING -> NodeWords.text("Your box sends no more detail to this phone.")
        else -> null
    }
    SheetGroup(footer = footer) {
        Row(Modifier.fillMaxWidth().padding(16.dp).testTag("control.summary"), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ToneMark(answer.third)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(answer.first, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
                answer.second?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Theme.ink2) }
            }
        }
        Divider()
        ListRow(NodeWords.text("Readings"), value = if (app.isDemo) NodeWords.text("Simulated on this phone") else site.freshness(noCarrier = app.connectHelp != null).message)
        mode.label?.let {
            Divider()
            ListRow(NodeWords.text("Mode"), value = it)
        }
        val outcome = mode.outcome
        val doubt = mode.doubt
        if (outcome != null) {
            Divider()
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { ReceiptView(outcome) }
        } else if (doubt != null) {
            Divider()
            TextRow(doubt)
        }
        if (site.session.needsUpdate) {
            Divider()
            TextRow(NodeWords.text("This app is older than your box. Some things are hidden until it updates."), color = Theme.ink2)
        }
    }
}

/** The box's own summary once it has answered, else what the stream says. */
private fun summary(home: HomeModels, zone: ZoneId): Triple<String, String?, ControlFeedback.Tone> {
    val check = home.control
    val site = home.site
    if (check.readAtMs != null && check.rows.isNotEmpty()) {
        val s = ControlFeedback.summary(check.rows, live = check.live)
        return Triple(s.title, null, s.tone)
    }
    val a = InControl.answer(
        streaming = site.isLive,
        lastKnownMs = site.cachedAtMs ?: site.lastFrameAtMs,
        dispatchBlockedBy = site.session.dispatchBlockedBy,
        sources = site.session.sources,
        zone = zone,
    )
    val tone = when (a.tone) {
        InControl.Tone.OK -> ControlFeedback.Tone.OK
        InControl.Tone.WARNING -> ControlFeedback.Tone.ALARM
        InControl.Tone.NEUTRAL -> ControlFeedback.Tone.NEUTRAL
        InControl.Tone.STALE -> ControlFeedback.Tone.STALE
    }
    return Triple(a.title, a.detail, tone)
}

/** One device function: Core's verdict in words, how FTW knows, and the numbers for experts and support. */
@Composable
private fun DeviceSection(row: ControlRow, live: Boolean, zone: ZoneId) {
    val status = ControlFeedback.status(row, live = live, zone = zone)
    var steps by remember { mutableStateOf(false) }
    var figures by remember { mutableStateOf(false) }
    Column(Modifier.widthIn(max = READABLE).fillMaxWidth().padding(bottom = 28.dp).testTag("control.device.${row.id}")) {
        Text("${row.driver} · ${ControlFeedback.kind(row)}", style = Theme.mono(13.sp), color = Theme.ink2, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().background(Theme.raised, RoundedCornerShape(22.dp))) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ToneMark(status.tone)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(status.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
                    Text(status.text, style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
                    if (status.proof.isNotEmpty()) Text(status.proof, style = MaterialTheme.typography.bodyMedium, color = Theme.ink2)
                    if (status.next.isNotEmpty()) Text(status.next, style = MaterialTheme.typography.bodyMedium, color = Theme.ink2)
                }
            }
            Divider()
            Disclosure(ControlWords.text("How FTW knows"), steps, { steps = !steps }) {
                for (step in ControlFeedback.receipt(row, live = live, zone = zone)) StepRow(step)
            }
            val numbers = ControlFeedback.numbers(row, live = live)
            if (numbers.isNotEmpty()) {
                Divider()
                Disclosure(ControlWords.text("Numbers"), figures, { figures = !figures }) {
                    for ((label, value) in numbers) ListRow(label, value = value)
                }
            }
        }
    }
}

/** A row that opens what is under it, as the iPhone's DisclosureGroup. */
@Composable
private fun Disclosure(title: String, open: Boolean, toggle: () -> Unit, content: @Composable () -> Unit) {
    ListRow(title, trailing = {
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(16.dp).rotate(if (open) 90f else 0f))
    }, onClick = toggle)
    if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { content() }
}

/** One step of how FTW knows: sent, accepted, measured, confirmed. */
@Composable
private fun StepRow(step: ControlFeedback.Step) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        val (symbol, color) = when (step.state) {
            ControlFeedback.StepState.DONE -> Symbol.CHECK to Theme.live
            ControlFeedback.StepState.WAIT -> Symbol.DOTTED to Theme.ink3
            ControlFeedback.StepState.FAIL -> Symbol.XMARK to Theme.alarm
            ControlFeedback.StepState.NONE -> Symbol.MINUS to Theme.ink3
        }
        Icon(symbol.vector, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(step.step.uppercase(), style = Theme.mono(12.sp, FontWeight.SemiBold), color = Theme.ink2, modifier = Modifier.widthIn(min = 92.dp))
        Text(step.value, style = MaterialTheme.typography.bodyMedium, color = if (step.state == ControlFeedback.StepState.NONE) Theme.ink3 else Theme.ink)
    }
}

/**
 * What happened: the journal's warnings and alarms of the last day and
 * the notices the box sent, newest first, in the live rows' words. The
 * newest few show; the rest are a tap away.
 */
@Composable
private fun HappenedSection(journal: ControlJournal) {
    var all by remember { mutableStateOf(false) }
    val entries = journal.entries()
    val answer = journal.answer
    val footer = answer?.let {
        if (it.more || it.noticesMore) ControlWords.text("The last 24 hours, newest only.") else ControlWords.text("The last 24 hours.")
    }
    Box(Modifier.testTag("control.journal")) {
        SheetGroup(header = ControlWords.text("What happened"), footer = footer) {
            when {
                answer == null && journal.canRead && journal.problem == null -> {
                    // The shape of the list while the box answers.
                    repeat(2) { i ->
                        if (i > 0) Divider()
                        HappenedRow(PLACEHOLDER, placeholder = true)
                    }
                }
                answer == null -> journal.problem?.let { TextRow(it, color = Theme.ink2) }
                entries.isEmpty() -> TextRow(ControlWords.text("Nothing needed a look in the last 24 hours."), color = Theme.ink2)
                else -> {
                    val shown = if (all) entries else entries.take(FIRST)
                    shown.forEachIndexed { i, e ->
                        if (i > 0) Divider()
                        HappenedRow(e)
                    }
                    if (!all && entries.size > FIRST) {
                        Divider()
                        ListRow(ControlWords.format("Show %@ more", (entries.size - FIRST).toString()), modifier = Modifier.testTag("control.journal.more")) { all = true }
                    }
                }
            }
        }
    }
}

private const val FIRST = 6
private val PLACEHOLDER = JournalEntry(
    "placeholder", JournalEntry.Mark.Tone(ControlFeedback.Tone.NEUTRAL), "Not following", null,
    "Asked for 4.2 kW charge, delivered 1.2 kW on average.", "06:14–06:29", 0.0,
)

/** One line of what happened: when and what, as a mono kicker, then the title and the sentence. */
@Composable
private fun HappenedRow(entry: JournalEntry, placeholder: Boolean = false) {
    val ink = if (placeholder) Color.Transparent else Theme.ink
    val ink2 = if (placeholder) Color.Transparent else Theme.ink2
    val bar = if (placeholder) Modifier.background(Theme.ink3.copy(alpha = 0.18f), RoundedCornerShape(4.dp)) else Modifier
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        when (val mark = entry.mark) {
            is JournalEntry.Mark.Tone -> ToneMark(mark.tone, past = !entry.ongoing)
            JournalEntry.Mark.NoticeSent -> Icon(Symbol.BELL.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(22.dp))
            JournalEntry.Mark.NoticeFailed -> Icon(Symbol.BELL_SLASH.vector, contentDescription = null, tint = Theme.alarm, modifier = Modifier.size(22.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text((listOf(entry.`when`) + listOfNotNull(entry.name)).joinToString(" · "), style = Theme.mono(12.sp), color = ink2, modifier = bar)
            Text(entry.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = ink, modifier = bar)
            if (entry.text.isNotEmpty()) Text(entry.text, style = MaterialTheme.typography.bodyMedium, color = ink, modifier = bar)
        }
    }
}

/**
 * The box's marks for a verdict, as symbols: a tick when following, a
 * triangle for a warning, a stop for an alarm. What has passed keeps its
 * mark in ink.
 */
@Composable
private fun ToneMark(tone: ControlFeedback.Tone, past: Boolean = false) {
    val symbol = when (tone) {
        ControlFeedback.Tone.OK -> Symbol.CHECK_CIRCLE_FILL
        ControlFeedback.Tone.NEUTRAL -> Symbol.CIRCLE_FILL
        ControlFeedback.Tone.WARNING -> Symbol.WARNING_FILL
        ControlFeedback.Tone.ALARM -> Symbol.ALARM
        ControlFeedback.Tone.STALE -> Symbol.ELLIPSIS
    }
    val color = when {
        past -> Theme.ink2
        tone == ControlFeedback.Tone.OK -> Theme.live
        tone == ControlFeedback.Tone.WARNING || tone == ControlFeedback.Tone.ALARM -> Theme.alarm
        else -> Theme.ink3
    }
    Icon(symbol.vector, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
}

/** What light, grey and pale mean, said once near the top, with the status line's own dots. */
@Composable
private fun Legend() {
    val plan = Theme.plan(increasedContrast = false)
    SheetGroup(header = NodeWords.text("Light means live")) {
        LegendRow(NodeWords.text("Lit: read just now.")) { energy.ftw.app.now.StatusDot(lit = true) }
        Divider()
        LegendRow(NodeWords.text("Grey: the last reading.")) { energy.ftw.app.now.StatusDot(lit = false) }
        Divider()
        LegendRow(NodeWords.text("Pale: the plan.")) {
            Box(Modifier.size(11.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 10.dp, height = 4.dp).background(Theme.stores.copy(alpha = plan), RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
private fun LegendRow(text: String, icon: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        icon()
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Theme.ink2)
    }
}

/**
 * What the batteries do now beside what the plan said, and why. Not a
 * fault: FTW is in control, and the plan met a different day.
 */
@Composable
internal fun PlanNowBlock(words: PlanNow.Words, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag("plan.now"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(words.nowLine, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
        Text(words.plan, style = MaterialTheme.typography.bodyMedium, color = Theme.ink2)
        Text(words.why, style = MaterialTheme.typography.bodyMedium, color = Theme.ink, modifier = Modifier.padding(top = 2.dp))
        if (words.then.isNotEmpty()) Text(words.then, style = MaterialTheme.typography.bodyMedium, color = Theme.ink)
    }
}
