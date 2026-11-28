package energy.ftw.app

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.charts.Theme
import energy.ftw.kit.state.ModeModel
import energy.ftw.kit.state.ModeWords
import energy.ftw.kit.state.NodeWords
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The planning style as one control with five stops, very careful at the
 * left and very bold at the right. A finger moves the thumb from stop to
 * stop with a tick at each; the style's name and help under it follow the
 * thumb; one command goes on release, and only when the stop changed. The
 * status line carries the receipt.
 *
 * Drawn from the cache it shows the box's style and rests until the box
 * has spoken; before the box has said a style it has no thumb. It rests
 * too while a manual mode runs and while a change is on its way.
 * TalkBack steps it a style at a time, and each step goes to the box.
 * With "Remove animations" the thumb jumps. The iPhone keeps a second
 * shape, an arc, behind a debug switch to compare the two; Android draws
 * the straight scale it uses.
 */
@Composable
internal fun StyleScale(mode: ModeModel, modifier: Modifier = Modifier, moved: String? = null, tag: String = "style.scale") {
    val styles = ModeModel.styles
    var held by remember { mutableStateOf<Int?>(null) }
    var asked by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val boxStop = mode.shownStyle?.let { s -> styles.indexOf(s).takeIf { it >= 0 } }
    val stop = held ?: asked ?: boxStop
    // A change can go: the box has spoken, the plan runs, and nothing else
    // is on its way.
    val live = mode.canControl && mode.connected && !mode.sending && mode.prefs != null && ModeWords.isPlan(mode.shown ?: "")
    fun send(i: Int) {
        asked = i
        scope.launch {
            mode.setStyle(styles[i])
            asked = null
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(
            Modifier
                .alpha(if (live || mode.sending) 1f else 0.55f)
                .testTag(tag)
                .clearAndSetSemantics {
                    contentDescription = NodeWords.text("Planning style")
                    stop?.let { stateDescription = NodeWords.text(styles[it].name) + ". " + NodeWords.text(styles[it].help) }
                    progressBarRangeInfo = ProgressBarRangeInfo((stop ?: 2).toFloat(), 0f..(styles.size - 1).toFloat(), steps = styles.size - 2)
                    if (live) {
                        setProgress { v ->
                            val to = v.roundToInt().coerceIn(0, styles.size - 1)
                            if (to != stop) send(to)
                            true
                        }
                    }
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // "CAREFUL" at one end and "BOLD" at the other, in the kickers' mono.
            Row(Modifier.fillMaxWidth()) {
                val style = Theme.mono(10.5.sp).copy(letterSpacing = 0.5.sp)
                Text("← " + NodeWords.text("Careful").uppercase(), style = style, color = Theme.ink3, maxLines = 1)
                Spacer(Modifier.weight(1f).height(1.dp))
                Text(NodeWords.text("Bold").uppercase() + " →", style = style, color = Theme.ink3, maxLines = 1)
            }
            Track(stop, live, reduceMotion, onHeld = { next ->
                if (next != held && next != (held ?: boxStop)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                held = next
            }, onRelease = {
                val h = held ?: return@Track
                held = null
                if (h != boxStop) send(h)
            })
            Caption(stop)
        }
        AnimatedVisibility(moved != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            Text(moved ?: "", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = Theme.ink, modifier = Modifier.testTag("style.moved"))
        }
    }
}

/** The groove, its five stops and the thumb. The stop the thumb is on is ink. */
@Composable
private fun Track(stop: Int?, live: Boolean, reduceMotion: Boolean, onHeld: (Int) -> Unit, onRelease: () -> Unit) {
    val styles = ModeModel.styles
    val ink = Theme.ink
    val ink3 = Theme.ink3
    BoxWithConstraints(Modifier.fillMaxWidth().height(32.dp)) {
        val width = maxWidth.value.toDouble()
        val inset = THUMB / 2 + 2
        fun x(f: Double) = inset + (width - 2 * inset) * f
        val thumbX = remember { Animatable((stop?.let { x(ModeModel.fraction(it)) } ?: x(0.5)).toFloat()) }
        LaunchedEffect(stop, width) {
            val target = (stop?.let { x(ModeModel.fraction(it)) } ?: return@LaunchedEffect).toFloat()
            if (reduceMotion) thumbX.snapTo(target) else thumbX.animateTo(target, Theme.spring())
        }
        Canvas(
            Modifier.fillMaxWidth().height(32.dp).then(
                if (!live) {
                    Modifier
                } else {
                    Modifier.pointerInput(width) {
                        fun at(px: Float): Int {
                            val f = if (width > 2 * inset) min(1.0, max(0.0, (px / density - inset) / (width - 2 * inset))) else 0.5
                            return ModeModel.stop(f)
                        }
                        awaitEachGesture {
                            // The screen's edges are the system's back gesture's, which
                            // Android takes before the app sees the touch.
                            val down = awaitFirstDown()
                            down.consume()
                            onHeld(at(down.position.x))
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                c.consume()
                                onHeld(at(c.position.x))
                            }
                            onRelease()
                        }
                    }
                },
            ),
        ) {
            val d = density
            val y = size.height / 2
            drawLine(ink3.copy(alpha = 0.35f), Offset((inset * d).toFloat(), y), Offset(((width - inset) * d).toFloat(), y), strokeWidth = 4 * d, cap = StrokeCap.Round)
            for (i in styles.indices) {
                drawCircle(if (i == stop) ink else ink3, radius = 3 * d, center = Offset((x(ModeModel.fraction(i)) * d).toFloat(), y))
            }
        }
        if (stop != null) {
            Box(
                Modifier
                    .padding(start = (thumbX.value - THUMB / 2).dp.coerceAtLeast(0.dp), top = 2.dp)
                    .shadow(3.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
                    .size(THUMB.dp)
                    .background(ink, CircleShape),
            )
        }
    }
}

/**
 * The style's name and its help in one line, which change as the thumb
 * moves: the old words fade out before the new fade in. The room they
 * take is the largest of the five, so nothing below moves.
 */
@Composable
private fun Caption(stop: Int?) {
    val styles = ModeModel.styles
    Box {
        for (s in styles) Describe(s, Modifier.alpha(0f))
        if (stop != null) {
            AnimatedContent(stop, transitionSpec = { fadeIn(tween(100, delayMillis = 80)) togetherWith fadeOut(tween(80)) }, label = "style") { i ->
                Describe(styles[i])
            }
        }
    }
}

@Composable
private fun Describe(s: ModeModel.Style, modifier: Modifier = Modifier) {
    val ink = Theme.ink
    val ink2 = Theme.ink2
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ink)) { append(NodeWords.text(s.name)) }
            withStyle(SpanStyle(color = ink2)) { append(" · " + NodeWords.text(s.brief)) }
        },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth(),
    )
}

/** The thumb's side, in dp. */
private const val THUMB = 28.0
