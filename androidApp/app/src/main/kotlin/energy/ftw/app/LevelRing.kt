package energy.ftw.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.Theme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A level as a ring, the detail views' half of Ring / Quiet: a faint track
 * all round, and the level lit clockwise from twelve o'clock. The lit arc
 * takes the node's colour only for a reading that is live, or for a level
 * that is a fact though not a live reading, such as the car's ([glows]
 * false); a level FTW assumes is ink. It glows only while live, in the
 * dark. A goal, such as the car's, is a short mark across the ring, with
 * its figure beside it when the caller gives one. What sits in the middle
 * is the caller's. A new level turns the arc with the app's spring.
 */
@Composable
internal fun LevelRing(
    pct: Double,
    tint: Color,
    lit: Boolean,
    thickness: Dp,
    modifier: Modifier = Modifier,
    goalPct: Double? = null,
    goalLabel: String? = null,
    glows: Boolean = true,
    middle: @Composable BoxScope.() -> Unit = {},
) {
    val fraction by animateFloatAsState((pct / 100).toFloat().coerceIn(0f, 1f), Theme.spring(), label = "level")
    val goal by animateFloatAsState(((goalPct ?: 0.0) / 100).toFloat().coerceIn(0f, 1f), Theme.spring(), label = "goal")
    val dark = Theme.dark
    val track = Theme.ink.copy(alpha = if (dark) 0.13f else 0.09f)
    val arc = if (lit) tint else Theme.ink3
    val ink = Theme.ink
    BoxWithConstraints(modifier) {
        // The stroke and a goal's mark stay inside the frame it is given,
        // and the ring keeps its size whether a goal comes or goes.
        Box(Modifier.fillMaxSize().padding(thickness + 1.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val t = thickness.toPx()
                val r = min(size.width, size.height) / 2
                val c = Offset(size.width / 2, size.height / 2)
                val box = Size(2 * r, 2 * r)
                val topLeft = Offset(c.x - r, c.y - r)
                drawCircle(track, radius = r, center = c, style = Stroke(t))
                if (fraction > 0.001f) {
                    if (lit && glows && dark) {
                        drawArc(tint.copy(alpha = 0.12f), -90f, 360f * fraction, false, topLeft, box, style = Stroke(t * 2.8f, cap = StrokeCap.Round))
                        drawArc(tint.copy(alpha = 0.25f), -90f, 360f * fraction, false, topLeft, box, style = Stroke(t * 1.8f, cap = StrokeCap.Round))
                    }
                    drawArc(arc, -90f, 360f * fraction, false, topLeft, box, style = Stroke(t, cap = StrokeCap.Round))
                }
                if (goalPct != null) {
                    val a = (-90 + 360 * goal) * PI.toFloat() / 180
                    drawLine(
                        ink,
                        Offset(c.x + (r - t) * cos(a), c.y + (r - t) * sin(a)),
                        Offset(c.x + (r + t) * cos(a), c.y + (r + t) * sin(a)),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
            middle()
        }
        if (goalPct != null && goalLabel != null) {
            // "80 %" beside the goal's mark, outside the ring.
            val a = 2 * PI * (goal.toDouble())
            val r = min(maxWidth.value, maxHeight.value) / 2 + 14
            Text(
                goalLabel,
                style = Theme.mono(13.sp, FontWeight.Medium),
                color = Theme.ink2,
                softWrap = false,
                modifier = Modifier.align(Alignment.Center).wrapContentSize(unbounded = true).offset {
                    IntOffset((r * sin(a)).dp.roundToPx(), (-r * cos(a)).dp.roundToPx())
                },
            )
        }
    }
}
