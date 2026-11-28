package energy.ftw.app

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import energy.ftw.charts.Theme
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A level in tenths, one of the six TUI details: ten cells with 1.2 dp
 * gaps, as many lit as the level has tenths, readable at 4 dp. Lit cells
 * glow only while live, and only in the dark. A level that is a fact but
 * not a live reading, such as the car's, takes its colour without glow.
 */
@Composable
internal fun CellMeter(pct: Double, tint: Color, live: Boolean, modifier: Modifier = Modifier, glows: Boolean = true, reduceTransparency: Boolean = false) {
    val dark = Theme.dark
    val ink3 = Theme.ink3
    val off = Theme.ink.copy(alpha = 0.12f)
    val lit = (min(max(pct, 0.0), 100.0) / 10).roundToInt()
    Canvas(modifier) {
        val d = density
        val gap = 1.2f * d
        val w = (size.width - 9 * gap) / 10
        for (i in 0 until 10) {
            val x = i * (w + gap)
            if (i < lit) {
                if (live && glows && dark && !reduceTransparency) {
                    drawRoundRect(tint.copy(alpha = 0.25f), topLeft = Offset(x - d, -1.5f * d), size = Size(w + 2 * d, size.height + 3 * d), cornerRadius = CornerRadius(1.5f * d))
                }
                drawRoundRect(if (live) tint else ink3, topLeft = Offset(x, 0f), size = Size(w, size.height), cornerRadius = CornerRadius(0.75f * d))
            } else {
                drawRoundRect(off, topLeft = Offset(x, 0f), size = Size(w, size.height), cornerRadius = CornerRadius(0.75f * d))
            }
        }
    }
}
