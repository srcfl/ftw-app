package energy.ftw.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import energy.ftw.charts.Theme
import energy.ftw.kit.format.EVText

// The twin of appleApp/FTW/UI/ReceiptView.swift: the three marks, sent,
// received and done, and one sentence, under the mode sheet's and the
// control sheet's commands. The car's commands use the receipt log
// (`CommandReceipt` in car/CarView.kt). The mode and control sheets come
// with their steps (A6, A7).

/**
 * The room a receipt takes, its marks and two lines of text, laid out as
 * [ReceiptView] lays them out and left empty, so a receipt that arrives
 * moves nothing.
 */
@Composable
internal fun ReceiptRoom(modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 4.dp).alpha(0f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Marks(EVText.Outcome(EVText.Outcome.Mark.DONE, EVText.Outcome.Mark.DONE, EVText.Outcome.Mark.DONE, "", EVText.Outcome.Tone.DONE))
        Text("\n", style = Type.footnote.copy(fontWeight = FontWeight.Medium))
    }
}

/** The receipt under a control: sent, received, done, and one sentence. */
@Composable
internal fun ReceiptView(outcome: EVText.Outcome, modifier: Modifier = Modifier) {
    val color by animateColorAsState(
        when (outcome.tone) {
            EVText.Outcome.Tone.WORKING -> Theme.ink2
            EVText.Outcome.Tone.DONE -> Theme.live
            EVText.Outcome.Tone.WARNING, EVText.Outcome.Tone.FAILED -> Theme.alarm
        },
        Theme.spring(),
        label = "receipt",
    )
    Column(modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Marks(outcome)
        Text(outcome.text, style = Type.footnote.copy(fontWeight = FontWeight.Medium), color = color)
    }
}

/** Side by side, or one under the other when they do not fit: SwiftUI's `ViewThatFits`. */
@Composable
private fun Marks(outcome: EVText.Outcome) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Mark(L("Sent"), outcome.sent)
        Mark(L("Received"), outcome.received)
        Mark(L("Done"), outcome.done)
    }
}

@Composable
private fun Mark(label: String, state: EVText.Outcome.Mark) {
    val tint = when (state) {
        EVText.Outcome.Mark.DONE -> Theme.live
        EVText.Outcome.Mark.ACTIVE -> Theme.ink
        EVText.Outcome.Mark.WAITING -> Theme.ink3
        EVText.Outcome.Mark.FAILED -> Theme.alarm
    }
    val symbol = when (state) {
        EVText.Outcome.Mark.DONE -> Symbol.CHECK_CIRCLE
        EVText.Outcome.Mark.ACTIVE -> Symbol.DOTTED
        EVText.Outcome.Mark.WAITING -> Symbol.DOTTED
        EVText.Outcome.Mark.FAILED -> Symbol.EXIT
    }
    Row(Modifier.semantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(symbol.vector, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(label, style = Type.caption.copy(fontWeight = FontWeight.SemiBold), color = if (state == EVText.Outcome.Mark.WAITING) Theme.ink3 else Theme.ink)
    }
}

/** The colour a tone takes in a sentence. */
@Composable
internal fun toneColor(tone: EVText.Outcome.Tone): Color = when (tone) {
    EVText.Outcome.Tone.WORKING -> Theme.ink2
    EVText.Outcome.Tone.DONE -> Theme.live
    EVText.Outcome.Tone.WARNING, EVText.Outcome.Tone.FAILED -> Theme.alarm
}
