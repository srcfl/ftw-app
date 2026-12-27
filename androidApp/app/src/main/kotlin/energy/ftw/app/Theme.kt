package energy.ftw.app

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.FtwFonts
import energy.ftw.charts.Theme
import energy.ftw.kit.state.NodeWords

// The twin of appleApp/FTW/UI/Theme.swift's helpers the car view reads:
// `L`, `Kicker`, `Hint`, the system's text styles at their default sizes,
// and the glass buttons, in Android's own parts. The palette and the
// figures are `:charts`' `Theme`.

/** The app's words in the language it speaks: `L` on iPhone. */
internal fun L(en: String): String = NodeWords.text(en)

/** iOS's text styles at the default size, in sp, so a screen reads at the iPhone's sizes and follows the font scale. */
internal object Type {
    val title3: TextStyle = style(20, FontWeight.Normal)
    val headline: TextStyle = style(17, FontWeight.SemiBold)
    val body: TextStyle = style(17, FontWeight.Normal)
    val subheadline: TextStyle = style(15, FontWeight.Normal)
    val footnote: TextStyle = style(13, FontWeight.Normal)
    val caption: TextStyle = style(12, FontWeight.Normal)

    private fun style(size: Int, weight: FontWeight): TextStyle = TextStyle(fontFamily = FtwFonts.figure, fontSize = size.sp, fontWeight = weight)
}

/** A label over a group, in the terminal layer, never louder than what it labels. */
@Composable
internal fun Kicker(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Theme.mono().copy(letterSpacing = 0.5.sp), color = Theme.ink3, modifier = modifier)
}

/** A sentence under a control: what happened, or what to do. */
@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier, tone: Color = Theme.ink2) {
    Text(text, style = Type.footnote, color = tone, modifier = modifier)
}

/**
 * The system's clock in FTW's colours: its face on the ground and the
 * chosen hour in ink, on a raised sheet or dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun clockColors(): TimePickerColors = TimePickerDefaults.colors(
    clockDialColor = Theme.ground, selectorColor = Theme.ink, containerColor = Theme.raised,
    timeSelectorSelectedContainerColor = Theme.ink, timeSelectorSelectedContentColor = Theme.ground,
    timeSelectorUnselectedContainerColor = Theme.ground, timeSelectorUnselectedContentColor = Theme.ink,
    clockDialSelectedContentColor = Theme.ground, clockDialUnselectedContentColor = Theme.ink,
)

/**
 * The iPhone's `.glass` and `.glassProminent` buttons in Android's own
 * button: a raised one, or the chosen one in ink with the ground on it,
 * as every ink button is on iPhone.
 */
@Composable
internal fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    prominent: Boolean = false,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        enabled = enabled,
        contentPadding = contentPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (prominent) Theme.ink else Theme.raised,
            contentColor = if (prominent) Theme.ground else Theme.ink,
            disabledContainerColor = if (prominent) Theme.ink.copy(alpha = 0.5f) else Theme.raised.copy(alpha = 0.6f),
            disabledContentColor = (if (prominent) Theme.ground else Theme.ink).copy(alpha = 0.45f),
        ),
        content = content,
    )
}
