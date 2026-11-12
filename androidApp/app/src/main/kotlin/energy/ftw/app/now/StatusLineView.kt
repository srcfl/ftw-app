package energy.ftw.app.now

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.Theme
import energy.ftw.kit.state.StatusLine
import kotlin.math.max

/**
 * `● LIVE · FTW IN CONTROL` in the terminal's mono, under Now's title. The
 * dot is lit only while live, with a small glow in the dark; anything else
 * is a hollow ring. Each part keeps its place while it stays: a new part
 * fades in from faint, so the line is never blank, and an old one goes at
 * once. A line too long for its room leaves out its spare parts first,
 * then shrinks as one, to three quarters at most.
 */
@Composable
internal fun StatusLineView(line: StatusLine, modifier: Modifier = Modifier) {
    val style = Theme.mono(SIZE).copy(letterSpacing = 0.5.sp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = line.text }) {
        val room = with(density) { maxWidth.toPx() }
        val fixed = with(density) { (DOT + GAP).toPx() }
        fun natural(l: StatusLine): Float = fixed + measurer.measure(l.text, style, softWrap = false, maxLines = 1).size.width
        fun fit(natural: Float): Float = if (natural > room) (room - fixed - 1) / max(1f, natural - fixed) else 1f
        val full = natural(line)
        val short = line.shorter
        val shown = if (short != null && fit(full) < KEEPS_SPARE) short else line
        val scale = max(LEAST, fit(if (shown === line) full else natural(shown)))
        val sized = style.copy(fontSize = style.fontSize * scale, letterSpacing = style.letterSpacing * scale)
        // Parts that were on the line before keep their look; a new one
        // arrives faint. On the first frame every part is simply there.
        val shownBefore = remember { Shown() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(lit = shown.dot == StatusLine.Dot.LIT)
            Spacer(Modifier.width(GAP))
            shown.parts.forEachIndexed { i, part ->
                key(shown.dot, part.text) {
                    val alpha = remember { Animatable(if (shownBefore.any) FAINT else 1f) }
                    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(ARRIVE_MS, easing = EaseIn)) }
                    Text(
                        buildAnnotatedString {
                            if (i > 0) withStyle(SpanStyle(color = Theme.ink2)) { append(part.joiner) }
                            withStyle(SpanStyle(color = color(part.tone))) { append(part.text) }
                        },
                        style = sized,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.graphicsLayer { this.alpha = alpha.value },
                    )
                }
            }
            if (shown.opens == StatusLine.Opens.HELP) Text(" ›", style = sized, color = Theme.ink2, maxLines = 1)
        }
        SideEffect { shownBefore.any = true }
    }
}

@Composable
private fun color(tone: StatusLine.Tone): Color = when (tone) {
    StatusLine.Tone.INK -> Theme.ink2
    StatusLine.Tone.LIVE -> Theme.live
    StatusLine.Tone.ALARM -> Theme.alarm
}

private class Shown {
    var any = false
}

/**
 * The status dot: lit while live, a hollow ring otherwise. Only its fill
 * changes, never its place: it lights on the app's spring and cools over
 * 0.4 s, as the phosphor does; it never pulses.
 */
@Composable
private fun StatusDot(lit: Boolean) {
    val dark = Theme.dark
    val live = Theme.live
    val ink3 = Theme.ink3
    val on by animateFloatAsState(
        targetValue = if (lit) 1f else 0f,
        animationSpec = if (lit) Theme.spring() else tween(COOL_MS, easing = EaseOut),
        label = "dot",
    )
    Canvas(Modifier.size(DOT)) {
        val c = Offset(size.width / 2, size.height / 2)
        val d = 1.dp.toPx()
        // Glow only in the dark, only while live: two circles, no blur.
        if (dark) {
            drawCircle(live.copy(alpha = 0.10f * on), radius = 5.5f * d, center = c)
            drawCircle(live.copy(alpha = 0.22f * on), radius = 4f * d, center = c)
        }
        drawCircle(ink3.copy(alpha = 1 - on), radius = 2.5f * d, center = c, style = Stroke(width = d))
        drawCircle(live.copy(alpha = on), radius = 3f * d, center = c)
    }
}

private val SIZE = 10.5.sp
private val DOT = 11.dp
private val GAP = 6.dp
private const val LEAST = 0.75f

/** Below this the whole line gives way to the shorter one: small letters to keep a spare word are the worse trade. */
private const val KEEPS_SPARE = 0.9f
private const val FAINT = 0.35f
private const val ARRIVE_MS = 180
private const val COOL_MS = 400
