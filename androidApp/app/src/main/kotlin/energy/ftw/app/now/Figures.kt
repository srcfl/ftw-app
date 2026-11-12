package energy.ftw.app.now

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import energy.ftw.charts.Theme
import energy.ftw.kit.format.Flow

/**
 * A figure whose digits roll when they change, as `.numericText` on
 * iPhone: each character that changes slides out and the new one in, up
 * when the value grows and down when it falls, on the app's one spring.
 * The characters are kept from the right, so "980" to "1.0" rolls each
 * place rather than sliding the figure. Only a character that changed
 * moves, inside its own place.
 */
@Composable
internal fun RollingText(text: String, value: Double, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val before = remember { Held() }
    val up = value >= (before.value ?: value)
    SideEffect { before.value = value }
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        for (i in text.indices) {
            // Places counted from the right, so the ones stay the ones.
            key(text.length - i) {
                AnimatedContent(
                    targetState = text[i],
                    // Each digit rolls inside its own place, as on a counter.
                    modifier = Modifier.clipToBounds(),
                    transitionSpec = {
                        val dir = if (up) 1 else -1
                        (slideInVertically(Theme.spring(IntOffset.VisibilityThreshold)) { dir * it } + fadeIn(Theme.spring())) togetherWith
                            (slideOutVertically(Theme.spring(IntOffset.VisibilityThreshold)) { -dir * it } + fadeOut(Theme.spring())) using
                            SizeTransform(clip = true) { _, _ -> Theme.spring(IntSize.VisibilityThreshold) }
                    },
                    label = "digit",
                ) { c -> Text(c.toString(), style = style, color = color, maxLines = 1, softWrap = false) }
            }
        }
    }
}

/**
 * The watts a node shows, quantised ([Flow.quantised]) so a figure rolls
 * when its digits change and not every second, and held on a rounding
 * edge, so 1.45 kW does not wobble between 1.4 and 1.5. Remembered per
 * place on screen.
 */
@Composable
internal fun rememberShownWatts(watts: Double?): Double? {
    val held = remember { Held() }
    val shown = watts?.let { Flow.quantised(it, held.value) }
    SideEffect { held.value = shown }
    return shown
}

/** A value kept between compositions that redraws nothing when it changes. */
private class Held {
    var value: Double? = null
}
