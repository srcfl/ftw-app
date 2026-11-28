package energy.ftw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.about.annotated
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.InlineMarkdown
import energy.ftw.kit.state.BoxVersion
import energy.ftw.kit.state.ReleaseNotes
import energy.ftw.kit.state.UpdateOffer
import energy.ftw.kit.state.UpdateStep
import energy.ftw.kit.state.UpdateWords
import kotlinx.coroutines.launch

/** The update page's words, as the iPhone's `U`. */
internal fun U(en: String): String = UpdateWords.text(en)

/**
 * Settings' row for the box's version: what runs, and a newer one when the
 * box offers it. It opens the version page.
 */
@Composable
internal fun BoxVersionRow(version: BoxVersion, open: () -> Unit) {
    val target = version.offer?.target?.takeIf { version.run == null }
    ListRow(
        U("FTW on your box"),
        symbol = Symbol.BOX,
        subtitle = target?.let { UpdateWords.format("%@ is ready", it) },
        trailing = { Version(version.running) },
        chevron = true,
        modifier = Modifier.testTag("settings.version"),
        onClick = open,
    )
    // Settings asks at most every five minutes; the page asks sooner.
    LaunchedEffect(version, version.streaming) { version.load(maxAgeMs = 300_000.0) }
}

/** A version on one line, or its shape while the box has not said. */
@Composable
private fun Version(running: String?) {
    val text = UpdateWords.whole(running ?: "v0.000.0")
    Box {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Theme.ink2, maxLines = 1, modifier = Modifier.alpha(if (running == null) 0f else 1f))
        if (running == null) Box(Modifier.matchParentSize().padding(vertical = 3.dp).background(Theme.hairline, RoundedCornerShape(6.dp)))
    }
}

/**
 * Settings › FTW on your box: the version that runs and, on a box that
 * updates itself, the newer one with its notes and one button. The box
 * downloads, checks and restarts; this page follows each step and says
 * what runs when it is back.
 */
@Composable
internal fun BoxVersionView(version: BoxVersion) {
    val scope = rememberCoroutineScope()
    GroupedList {
        item { Runs(version) }
        version.run?.let { run -> item { Progress(version, run) } }
        item { Action(version) { work -> scope.launch { work() } } }
        item { Notes(version) }
    }
    LaunchedEffect(version, version.streaming) { version.load(maxAgeMs = 60_000.0) }
}

/** What runs, the newer version, and in a sentence what the box offers or who updates FTW. */
@Composable
private fun Runs(version: BoxVersion) {
    val newer = version.offer?.newer?.takeIf { version.run?.outcome == null }
    Group(
        footer = {
            sentence(version)?.let { FooterText(it) }
            val phase = version.phase
            if (phase is BoxVersion.Phase.Hosted) {
                val host = phase.host
                if (host is BoxVersion.Host.HomeAssistant && host.version != null) {
                    FooterText(UpdateWords.format("Home Assistant app %@", host.version!!), color = Theme.ink3)
                }
            }
            version.problem?.let { FooterText(it, color = Theme.alarm) }
        },
        rows = listOf(
            { ListRow(U("Runs now"), trailing = { Version(version.running) }) },
            newer?.let { { ListRow(U("Newer version"), value = UpdateWords.whole(it)) } },
        ),
    )
}

private fun sentence(version: BoxVersion): String? {
    if (!version.heardFromBox) return null
    if (!version.canChange) return U("Updates are chosen by this home's owner.")
    return when (val phase = version.phase) {
        BoxVersion.Phase.Unknown -> if (version.streaming) U("Reading your box…") else U("Shown when your box is in reach.")
        BoxVersion.Phase.AskFirst -> U("Your box wants to know it is you before it says whether a newer version exists.")
        is BoxVersion.Phase.Native -> {
            val offer = version.offer
            if (version.run != null || offer == null) null else BoxVersion.sentence(offer, version.running ?: "")
        }
        is BoxVersion.Phase.Hosted -> BoxVersion.sentence(phase.host)
        BoxVersion.Phase.OldBox -> AppWords.text("Your box doesn't have that yet — it may be running older software.")
    }
}

/**
 * The one button: check with the passkey on an older box, update, or try
 * a version that failed here again. None while a run is under way.
 */
@Composable
private fun Action(version: BoxVersion, launch: (suspend () -> Unit) -> Unit) {
    val run = version.run
    if (!version.canChange || (run != null && run.outcome == null)) return
    val enabled = !version.busy && version.streaming
    if (version.phase == BoxVersion.Phase.AskFirst) {
        Group(rows = listOf { ListRow(U("Check for a newer version"), enabled = enabled, modifier = Modifier.testTag("version.check")) { launch { version.checkWithProof() } } })
        return
    }
    val offer = version.offer ?: return
    val target = offer.target ?: return
    val title = if (offer == UpdateOffer.Retry(target)) U("Try this version again") else U("Update FTW")
    Group(
        rows = listOf {
            ListRow(title, enabled = enabled, bold = true, modifier = Modifier.testTag("version.update")) { launch { version.update() } }
        },
    )
}

/** Where the update is: a sentence, then the box's three steps. */
@Composable
private fun Progress(version: BoxVersion, run: BoxVersion.Run) {
    val failed = run.outcome as? BoxVersion.Outcome.Failed
    Group(
        header = null,
        footer = if (failed != null && failed.message.isNotEmpty()) {
            { FooterText(U("The box said") + ": " + failed.message, color = Theme.ink3, style = Theme.mono(11.sp)) }
        } else {
            null
        },
        rows = listOf<(@Composable () -> Unit)?>({
            Text(
                version.headline ?: "",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = Theme.ink,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }) + version.steps.map { step -> { StepRow(step) } },
    )
}

@Composable
private fun StepRow(step: UpdateStep) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clearAndSetSemantics {
            contentDescription = listOfNotNull(step.title, step.detail).joinToString(", ")
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        StepMark(step.mark)
        Spacer(Modifier.width(12.dp))
        Text(step.title, style = MaterialTheme.typography.bodyLarge, color = if (step.mark == UpdateStep.Mark.WAITING) Theme.ink2 else Theme.ink, modifier = Modifier.weight(1f))
        step.detail?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = Theme.figure(14.sp, FontWeight.Normal), color = Theme.ink2)
        }
    }
}

/** The iPhone's circle, circle in circle, filled check and filled cross. */
@Composable
private fun StepMark(mark: UpdateStep.Mark) {
    val color = when (mark) {
        UpdateStep.Mark.FAILED -> Theme.alarm
        UpdateStep.Mark.WAITING -> Theme.ink3
        else -> Theme.ink
    }
    val ground = Theme.raised
    Canvas(Modifier.size(22.dp)) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension / 2 - 1.dp.toPx()
        val w = 1.6.dp.toPx()
        when (mark) {
            UpdateStep.Mark.WAITING -> drawCircle(color, r, c, style = Stroke(w))
            UpdateStep.Mark.NOW -> {
                drawCircle(color, r, c, style = Stroke(w))
                drawCircle(color, r * 0.45f, c)
            }
            UpdateStep.Mark.DONE -> {
                drawCircle(color, r, c)
                drawLine(ground, Offset(c.x - r * 0.45f, c.y + r * 0.02f), Offset(c.x - r * 0.1f, c.y + r * 0.38f), w * 1.2f, StrokeCap.Round)
                drawLine(ground, Offset(c.x - r * 0.1f, c.y + r * 0.38f), Offset(c.x + r * 0.48f, c.y - r * 0.35f), w * 1.2f, StrokeCap.Round)
            }
            UpdateStep.Mark.FAILED -> {
                drawCircle(color, r, c)
                val d = r * 0.38f
                drawLine(ground, Offset(c.x - d, c.y - d), Offset(c.x + d, c.y + d), w * 1.2f, StrokeCap.Round)
                drawLine(ground, Offset(c.x + d, c.y - d), Offset(c.x - d, c.y + d), w * 1.2f, StrokeCap.Round)
            }
        }
    }
}

/** The newer version's notes, as the box read them. */
@Composable
private fun Notes(version: BoxVersion) {
    val native = version.phase as? BoxVersion.Phase.Native ?: return
    val newer = version.offer?.newer ?: return
    if (native.check.notes.isEmpty()) return
    val url = native.check.notesURL
    Group(
        header = UpdateWords.format("What's new in %@", newer),
        rows = ReleaseNotes.blocks(native.check.notes).map<ReleaseNotes.Block, (@Composable () -> Unit)?> { block -> { Line(block) } } +
            listOf<(@Composable () -> Unit)?>(url?.let { { LinkRow(U("Full release notes"), it) } }),
    )
}

@Composable
private fun Line(block: ReleaseNotes.Block) {
    val m = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
    val body = MaterialTheme.typography.bodyMedium
    when (block) {
        is ReleaseNotes.Block.Heading -> Text(block.text.uppercase(), style = Theme.mono(11.sp).copy(letterSpacing = 0.5.sp), color = Theme.ink2, modifier = m)
        is ReleaseNotes.Block.Item -> Row(m) {
            Text("•", style = body, color = Theme.ink3)
            Spacer(Modifier.width(8.dp))
            Text(annotated(InlineMarkdown.runs(block.text), Theme.ink, LocalUriHandler.current), style = body, color = Theme.ink)
        }
        is ReleaseNotes.Block.Paragraph -> Text(annotated(InlineMarkdown.runs(block.text), Theme.ink, LocalUriHandler.current), style = body, color = Theme.ink, modifier = m)
    }
}
