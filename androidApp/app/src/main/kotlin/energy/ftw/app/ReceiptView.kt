package energy.ftw.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import energy.ftw.charts.Theme
import energy.ftw.kit.format.EVText.Outcome
import energy.ftw.kit.state.NodeWords

/**
 * The room a receipt needs, never drawn, so a bar that holds one keeps its
 * height before the first receipt comes.
 */
@Composable
internal fun ReceiptRoom() {
    Column(Modifier.padding(vertical = 4.dp).alpha(0f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Fits(
            wide = { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { RoomMarks() } },
            narrow = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { RoomMarks() } },
        )
        Text("\n", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium))
    }
}

@Composable
private fun RoomMarks() {
    for (label in listOf("Sent", "Received", "Done")) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Symbol.CHECK_CIRCLE.vector, null, Modifier.size(16.dp))
            Text(NodeWords.text(label), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * Sent, Received, Done: how far a change has come, then the box's words.
 * Only what the box confirmed is ticked; the outcome takes the colour of
 * its tone.
 */
@Composable
internal fun ReceiptView(outcome: Outcome, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(vertical = 4.dp).clearAndSetSemantics { contentDescription = outcome.text },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Fits(
            wide = { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Marks(outcome) } },
            narrow = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Marks(outcome) } },
        )
        AnimatedContent(outcome.text, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "receipt") { text ->
            Text(text, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = color(outcome.tone))
        }
    }
}

@Composable
private fun Marks(outcome: Outcome) {
    Mark(NodeWords.text("Sent"), outcome.sent)
    Mark(NodeWords.text("Received"), outcome.received)
    Mark(NodeWords.text("Done"), outcome.done)
}

@Composable
private fun Mark(label: String, state: Outcome.Mark) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(symbol(state).vector, contentDescription = null, tint = tint(state), modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = if (state == Outcome.Mark.WAITING) Theme.ink3 else Theme.ink)
    }
}

private fun symbol(state: Outcome.Mark): Symbol = when (state) {
    Outcome.Mark.DONE -> Symbol.CHECK_CIRCLE
    Outcome.Mark.ACTIVE -> Symbol.WAITING
    Outcome.Mark.WAITING -> Symbol.CIRCLE
    Outcome.Mark.FAILED -> Symbol.EXIT
}

@Composable
private fun tint(state: Outcome.Mark): Color = when (state) {
    Outcome.Mark.DONE -> Theme.live
    Outcome.Mark.ACTIVE -> Theme.ink
    Outcome.Mark.WAITING -> Theme.ink3
    Outcome.Mark.FAILED -> Theme.alarm
}

@Composable
private fun color(tone: Outcome.Tone): Color = when (tone) {
    Outcome.Tone.WORKING -> Theme.ink2
    Outcome.Tone.DONE -> Theme.live
    Outcome.Tone.WARNING, Outcome.Tone.FAILED -> Theme.alarm
}
