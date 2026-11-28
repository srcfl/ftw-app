package energy.ftw.charts

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import energy.ftw.shared.ReceiptLog

/**
 * The receipt log, `SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED`, in the
 * terminal layer: one line of mono caps with every slot always there, so
 * lighting one never moves another. A lit slot is ink, a waiting one ink3;
 * CONFIRMED is the live green, and REFUSED takes its place in alarm red.
 *
 * [dimmed] draws every slot in ink3 and keeps the lit ones a little
 * stronger: a card the phone can no longer vouch for still says how far
 * the command came, without the colour of a state.
 */
@Composable
public fun ReceiptRow(receipt: ReceiptLog, modifier: Modifier = Modifier, dimmed: Boolean = false, size: TextUnit = 10.5.sp) {
    val palette = Theme.palette
    val text = buildAnnotatedString {
        receipt.marks.forEachIndexed { i, mark ->
            if (i > 0) withStyle(SpanStyle(color = palette.ink3)) { append(ReceiptLog.ARROW) }
            withStyle(SpanStyle(color = color(mark, dimmed, palette))) { append(mark.text) }
        }
    }
    val style = Theme.mono(size, FontWeight.SemiBold)
    BasicText(
        text,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        // iOS's minimumScaleFactor(0.6): the line shrinks before it wraps.
        autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.6f, maxFontSize = style.fontSize, stepSize = 0.25.sp),
        modifier = modifier.semantics { contentDescription = receipt.line },
    )
}

private fun color(mark: ReceiptLog.Mark, dimmed: Boolean, p: Palette): Color = when (mark.state) {
    ReceiptLog.Mark.State.WAITING -> p.ink3.copy(alpha = if (dimmed) 0.6f else 1f)
    ReceiptLog.Mark.State.LIT -> if (dimmed) p.ink3 else if (mark.slot == ReceiptLog.Slot.CONFIRMED) p.live else p.ink
    ReceiptLog.Mark.State.REFUSED -> if (dimmed) p.ink3 else p.alarm
}
