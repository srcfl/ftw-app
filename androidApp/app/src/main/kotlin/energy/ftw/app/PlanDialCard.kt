package energy.ftw.app

import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.charts.PlanDialFace
import energy.ftw.charts.PlanDialHand
import energy.ftw.charts.ScrubHaptics
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.Theme
import energy.ftw.kit.state.StripPlace
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.PlanDial
import energy.ftw.shared.charts.RingIntent
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The plan dial at the top of the plan view: the next twelve hours as one
 * turn of a clock, the time and the price in the middle. A finger dragged
 * round the ring reads the plan a quarter at a time: the hand follows,
 * brackets close on its tick, the middle shows that quarter, a tick per
 * quarter and a firmer one at now, the cheapest hours' edges and the car's
 * goal. A finger that runs on past the twelve hours turns the face to the
 * next twelve, the one melting into the other, and back across the seam
 * the same way (Fredrik, 4 Nov 2026). On lift the face and the hand go
 * back to now. TalkBack steps it an hour at a time, as far as the plan
 * reaches.
 *
 * The dial sits in the plan's scroll, so a finger on the ring scrubs only
 * once it moves along the ring or rests 0.1 s ([RingIntent]); a move up or
 * down, or across the ring, is the page's. While it scrubs, the page holds
 * still ([holds]). Android's system back gesture owns the screen's edges.
 *
 * The face never sees the finger: it reads only which turn the scrub
 * model is on, so a drag redraws the hand and the middle alone, once per
 * quarter, and the face only when the finger crosses the seam.
 */
@Composable
internal fun PlanDialCard(
    dial: PlanDial,
    grey: Boolean,
    modifier: Modifier = Modifier,
    fade: DialFade? = null,
    lit: ClosedFloatingPointRange<Double>? = null,
    side: Dp? = null,
    holds: (Boolean) -> Unit = {},
) {
    val scrub = remember { ScrubModel() }
    var spoken by remember { mutableStateOf<Int?>(null) }
    // The dial is made again each minute, and loses a quarter at each
    // quarter hour when the plan reaches past twelve hours: a step
    // TalkBack took that no longer fits goes back to now.
    if ((spoken ?: 0) >= dial.quarters.size) spoken = null
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val current = remember { DialRef() }
    current.dial = dial
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .widthIn(max = side ?: StripPlace.MOST_DIAL.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .testTag("plan.dial")
                .clearAndSetSemantics {
                    contentDescription = PlanDial.title
                    val i = DialIndex.shown(null, spoken, dial.quarters.size)
                    stateDescription = listOf(dial.`when`(i), dial.price(i), dial.what(i)).joinToString(", ")
                    val hours = (dial.quarters.size - 1) / 4
                    progressBarRangeInfo = ProgressBarRangeInfo(i / 4f, 0f..hours.toFloat(), steps = max(0, hours - 1))
                    setProgress { v ->
                        spoken = min(dial.quarters.size - 1, max(0, v.roundToInt() * 4))
                        true
                    }
                }
                .pointerInput(Unit) { dialGesture(current, scrub, holds) { i, landmark -> ScrubHaptics.play(view, scrub) { scrub.move(i, landmark) } } },
        ) {
            WoundFace(dial, scrub, spoken, grey, lit, reduceMotion)
            if (fade != null) {
                MovedFade(fade.atMs, fade.fresh, QuarterWedges(fade.old, fade.moved)) {
                    PlanDialFace(fade.old, Modifier.fillMaxSize(), grey = grey, lit = lit)
                }
            }
            // The hand and the lock-on, the only marks that move with a
            // finger, on the face as far as it is wound.
            val held = scrub.index?.let { DialIndex.shown(it, null, dial.quarters.size) }
            PlanDialHand(dial.wound(dial.offset(keeping = held ?: 0)), held, Modifier.fillMaxSize(), reduceMotion = reduceMotion)
            DialCentre(dial, scrub, spoken)
        }
    }
}

/** The dial on screen: the gesture outlives a minute's dial. */
private class DialRef {
    var dial: PlanDial? = null
}

/**
 * A finger on the dial. It takes the touch only on the ring, scrubs once
 * the touch moves along the ring or rests, and lets every other touch go
 * to the page. Each event costs one lookup; only a change of quarter
 * reaches the scrub model.
 */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.dialGesture(
    current: DialRef,
    scrub: ScrubModel,
    holds: (Boolean) -> Unit,
    move: (Int, Boolean) -> Unit,
) {
    val d = density.toDouble()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val w = size.width / d
        val h = size.height / d
        val centre = CGPoint(w / 2, h / 2)
        val start = CGPoint(down.position.x / d, down.position.y / d)
        if (!DialRing.contains(start, w, h)) return@awaitEachGesture
        val startMs = down.uptimeMillis
        var scrubbing = false
        var previous: Int? = null
        var last = start
        fun follow(p: CGPoint) {
            val base = current.dial ?: return
            val now = base.wound(base.offset(keeping = previous ?: 0))
            val i = now.index(x = p.x - centre.x, y = p.y - centre.y, previous = previous)
            previous = i
            if (i == scrub.index) return
            move(i, now.landmarks.contains(i))
        }
        while (true) {
            val waitMs = if (!scrubbing) RingIntent.HOLD_MS.toLong() - (currentEvent.changes.firstOrNull()?.uptimeMillis ?: startMs).minus(startMs) else Long.MAX_VALUE
            val e = if (scrubbing) awaitPointerEvent() else withTimeoutOrNull(max(1L, waitMs)) { awaitPointerEvent() }
            if (e == null) {
                // No move came, and the finger rests on the ring: it scrubs.
                if (LOG) Log.d(TAG, "dial rested ${RingIntent.HOLD_MS.toInt()} ms")
                scrubbing = true
                holds(true)
                follow(last)
                continue
            }
            val c = e.changes.firstOrNull { it.id == down.id } ?: break
            if (!c.pressed) break
            last = CGPoint(c.position.x / d, c.position.y / d)
            if (!scrubbing) {
                if (c.isConsumed) break
                when (RingIntent.decide(start, last, centre, heldMs = (c.uptimeMillis - startMs).toDouble())) {
                    RingIntent.Decision.SCRUB -> {
                        scrubbing = true
                        holds(true)
                    }
                    RingIntent.Decision.PASS -> break
                    null -> {}
                }
            }
            if (scrubbing) {
                c.consume()
                follow(last)
            }
        }
        if (scrubbing) holds(false)
        scrub.lift()
    }
}

/**
 * The face of the twelve hours that hold the quarter under the finger, or
 * the one TalkBack has stepped to. Within one turn it is the same face;
 * across the seam the one melts into the other, blurring as it fades, or
 * with animations removed simply fades.
 */
@Composable
private fun WoundFace(dial: PlanDial, scrub: ScrubModel, spoken: Int?, grey: Boolean, lit: ClosedFloatingPointRange<Double>?, reduceMotion: Boolean) {
    val shown = dial.wound(dial.offset(keeping = DialIndex.shown(scrub.index, spoken, dial.quarters.size)))
    AnimatedContent(
        shown,
        contentKey = { it.offset },
        transitionSpec = { fadeIn(Theme.spring()) togetherWith fadeOut(Theme.spring()) },
        label = "wound face",
    ) { face ->
        val blur by transition.animateFloat(transitionSpec = { Theme.spring() }, label = "blur") { if (it == EnterExitState.Visible || reduceMotion) 0f else BLUR }
        PlanDialFace(face, Modifier.fillMaxSize().then(if (blur > 0.01f) Modifier.blur(blur.dp) else Modifier), grey = grey, lit = lit)
    }
}

/**
 * The middle: the time large, the price in mono, and a third line kept
 * for what the plan does in the quarter under the finger. Over the time, a
 * line kept for the day, so tomorrow's "04:15" is never cut to fit beside
 * it. Sized by the dial, never by the font scale, as on iPhone.
 */
@Composable
private fun DialCentre(dial: PlanDial, scrub: ScrubModel, spoken: Int?) {
    val i = DialIndex.shown(scrub.index, spoken, dial.quarters.size)
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val side = min(maxWidth.value, maxHeight.value)
        fun sp(points: Float) = with(density) { points.dp.toSp() }
        val small = sp(max(9f, side * 0.031f))
        Column(Modifier.widthIn(max = (side * 0.5f).dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((side * 0.008f).dp)) {
            // Kept whether or not the time is tomorrow's, so nothing moves.
            Line(dial.day(i) ?: " ", Theme.mono(small).copy(fontSize = small, letterSpacing = 0.5.sp), Theme.ink2)
            Line(dial.time(i), Theme.figure(sp(side * 0.118f)).copy(letterSpacing = (-1).sp), Theme.ink)
            Line(dial.prices[i], Theme.mono(small).copy(fontSize = small, letterSpacing = 0.5.sp), Theme.ink2)
            // Kept whether or not a finger is down, so nothing moves.
            Line(if (scrub.index == null) " " else dial.doing[i], Theme.mono(small, FontWeight.SemiBold).copy(fontSize = small, letterSpacing = 0.5.sp), Theme.ink)
        }
    }
}

@Composable
private fun Line(text: String, style: androidx.compose.ui.text.TextStyle, color: androidx.compose.ui.graphics.Color) {
    Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Clip, textAlign = TextAlign.Center, softWrap = false)
}

/**
 * The quarter the dial shows: the finger's, else the one TalkBack stepped
 * to, else now, always one the dial has. A finger held while the minute
 * turns, or a step on the plan's last hour, can name a quarter the new
 * dial no longer holds.
 */
internal object DialIndex {
    fun shown(finger: Int?, spoken: Int?, count: Int): Int = (finger ?: spoken ?: 0).coerceIn(0, max(0, count - 1))
}

/** Where a finger scrubs: the ring of ticks and the rim, not the middle. */
private object DialRing {
    fun contains(p: CGPoint, width: Double, height: Double): Boolean {
        val side = min(width, height)
        val r = hypot(p.x - width / 2, p.y - height / 2)
        return r >= side * 0.26 && r <= side / 2
    }
}

/** How far a face blurs as it melts into the next, in dp. */
private const val BLUR = 6f
private const val TAG = "FTWScrub"
private val LOG = Log.isLoggable(TAG, Log.DEBUG)
