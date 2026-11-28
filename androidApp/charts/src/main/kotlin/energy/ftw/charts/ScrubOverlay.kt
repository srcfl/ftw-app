package energy.ftw.charts

import android.annotation.SuppressLint
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.ChartPath
import energy.ftw.shared.charts.EdgeRule
import energy.ftw.shared.charts.ScrubStep
import energy.ftw.shared.charts.SlotGrid
import energy.ftw.shared.charts.TouchIntent
import energy.ftw.shared.charts.YDomain
import energy.ftw.shared.charts.YMap
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What the finger can land on in one chart, worked out with its data: the
 * slots, where each one's dot sits, the tag it shows and the slots that
 * earn a firmer haptic.
 */
@Immutable
public data class ScrubTrack(
    val grid: SlotGrid,
    val domain: YDomain,
    /** The dot's value per slot, in the domain's unit; null draws no dot. */
    val values: List<Double?>,
    /** Where each slot's dot sits in time; null puts it in the slot's middle. */
    val atMs: List<Double>? = null,
    /** "02:15  31,0 öre", per slot. */
    val tags: List<String>,
    val landmarks: Set<Int>,
    /** The dot's colour; unspecified is ink. Below zero, [downColor] when it differs, as on the live trace. */
    val color: Color = Color.Unspecified,
    val downColor: Color? = null,
    /**
     * A value that holds across its slot (a price, a plan quarter): the
     * slot under the finger lights up as its whole bar and the rest dims,
     * in place of a dot on a line.
     */
    val bars: Boolean = false,
    /**
     * How much of its slot a bar fills, centred, and its corner: a day's
     * bar stands apart from its neighbours, a quarter's touches them.
     */
    val barShare: Double = 1.0,
    val barRadius: Double = 1.25,
    /** The last slot a finger may reach: the slots after it have not happened yet. */
    val limit: Int? = null,
) {
    public fun x(i: Int, plot: CGRect): Double {
        val at = atMs
        if (at != null && i in at.indices) return plot.minX + grid.x(atMs = at[i], width = plot.width)
        return plot.minX + grid.midX(i, width = plot.width)
    }

    /** The slot under [x] points across the frame, clamped to [limit]; null off the grid. */
    public fun slot(x: Double, plot: CGRect): Int? {
        val i = grid.index(atX = x - plot.minX, width = plot.width) ?: return null
        return limit?.let { min(i, it) } ?: i
    }
}

/**
 * The finger on a chart, in one small layer over the surface. It owns the
 * gesture across the whole frame, so a finger past either end or above
 * and below the plot still has a slot, clamped, and the marker never
 * vanishes while it is down. It reads only the scrub model, in the draw
 * phase, and redraws once per slot change, however fast the finger moves.
 *
 * It owns the tap too ([FingerGate]): a touch that lifts before it moves
 * 6 pt and before 150 ms calls [onTap] and never moves the scrub, so the
 * marker, the hero and the haptics stay still. A touch that starts within
 * 20 pt of the screen's leading edge is the system's back swipe. Once it
 * scrubs or pans along the chart it consumes the touch, so a scrolling
 * page under it holds still; a touch that goes up or down is left to the
 * page, and a page that takes it ends the scrub ([FingerGate.keeps]).
 *
 * The marks are the lock-on ([LockOn]): a 1 px rule, a dot in the series
 * colour with a ring of the ground, corner brackets that close on it and
 * an inverse-video tag at the top of the rule. The position never
 * animates; the marker fades in over 80 ms and out over 150 ms.
 *
 * [onPan], where a chart can be moved through time: a one-finger drag
 * moves the window instead of reading it, and a finger that rests reads.
 * Given where the finger came down and where it is, each across the plot,
 * and whether this is the first event of that move.
 */
@Composable
public fun ScrubOverlay(
    track: ScrubTrack,
    frame: ChartFrame,
    model: ScrubModel,
    modifier: Modifier = Modifier,
    /** The tag's mono size in points, scaled with the text. */
    tagSize: Double = 11.0,
    /** The tag over two fingers' span: "02:00–04:00  51,9 öre". */
    spanTag: (IntRange) -> String = { "" },
    /** A touch that lifted before it scrubbed: the node view opens the chart on the whole screen. */
    onTap: (() -> Unit)? = null,
    onPan: ((Double, Double, Boolean) -> Unit)? = null,
    onPanEnded: (() -> Unit)? = null,
) {
    val chart = rememberChartContext()
    val view = LocalView.current
    val current by rememberUpdatedState(track)
    val currentFrame by rememberUpdatedState(frame)
    val tap by rememberUpdatedState(onTap)
    val pan by rememberUpdatedState(onPan)
    val panEnded by rememberUpdatedState(onPanEnded)
    val tagFor by rememberUpdatedState(spanTag)
    val place = remember { Place() }
    val gate = remember { FingerGate() }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(model) {
        snapshotFlow { model.isDown }.collect { down ->
            alpha.animateTo(if (down) 1f else 0f, tween(if (down) 80 else 150, easing = LinearOutSlowInEasing))
        }
    }
    Spacer(
        modifier
            .onGloballyPositioned { place.minX = it.positionInWindow().x / chart.density.toDouble() }
            .pointerInput(model, chart) {
                fun plot(): CGRect = currentFrame.plot(chart.size(size.width.toFloat(), size.height.toFloat()))
                fun follow(down: List<PointerInputChange>) {
                    val t = current
                    val plot = plot()
                    if (down.size >= 2) {
                        val a = t.slot(down.minOf { it.position.x } / chart.density.toDouble(), plot)
                        val b = t.slot(down.maxOf { it.position.x } / chart.density.toDouble(), plot)
                        if (a != null && b != null) ScrubHaptics.play(view, model) { model.spread(a, b) }
                    } else if (down.size == 1) {
                        val i = t.slot(down[0].position.x / chart.density.toDouble(), plot) ?: return
                        ScrubHaptics.play(view, model) { model.move(i, landmark = i in t.landmarks) }
                    } else {
                        model.lift()
                    }
                }
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val d = chart.density.toDouble()
                    // The system's back swipe keeps the screen's leading edge.
                    if (first.position.x / d < EdgeRule.inset(place.minX)) return@awaitEachGesture
                    gate.begin(CGPoint(first.position.x / d, first.position.y / d), ScrubStep.monotonicMs(), pans = pan != null)
                    var last: List<PointerInputChange> = listOf(first)
                    // A parent took the touch (a scrolling page): no tap, no
                    // scrub, as the iPhone stops when its scroll view takes
                    // the drag.
                    fun taken() {
                        gate.cancelled()
                        model.lift()
                        panEnded?.invoke()
                    }
                    try {
                        while (true) {
                            val wait = gate.waitMs(ScrubStep.monotonicMs())
                            val event = if (wait != null) withTimeoutOrNull(wait) { awaitPointerEvent() } else awaitPointerEvent()
                            if (event == null) {
                                // The finger rested where it came down: it reads.
                                if (gate.rested(ScrubStep.monotonicMs())) follow(last)
                                continue
                            }
                            // Taken before this layer saw it.
                            if (event.changes.any { it.isConsumed }) {
                                taken()
                                break
                            }
                            val down = event.changes.filter { it.pressed }
                            if (down.isEmpty()) {
                                if (gate.ended()) tap?.invoke()
                                model.lift()
                                panEnded?.invoke()
                                break
                            }
                            last = down
                            val lead = down[0]
                            val at = CGPoint(lead.position.x / d, lead.position.y / d)
                            when (gate.changed(at, ScrubStep.monotonicMs(), down.size)) {
                                FingerGate.Act.WAIT -> Unit
                                FingerGate.Act.PAN -> {
                                    val plot = plot()
                                    val start = gate.startX ?: at.x
                                    if (plot.width > 0) pan?.invoke((start - plot.minX) / plot.width, (at.x - plot.minX) / plot.width, gate.began)
                                }
                                FingerGate.Act.SCRUB -> follow(down)
                            }
                            // Along the chart, or with two fingers, the touch is
                            // the chart's. Up and down it is left to the page: a
                            // scroll that takes it (its pass comes after this
                            // one) ends the scrub.
                            if (gate.keeps(at, down.size)) {
                                event.changes.forEach { it.consume() }
                            } else if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) {
                                taken()
                                break
                            }
                        }
                    } catch (e: CancellationException) {
                        // The system took the touch: no tap, no scrub.
                        taken()
                        throw e
                    }
                }
            }
            .graphicsLayer { this.alpha = alpha.value }
            .drawBehind {
                val shown = model.shown ?: return@drawBehind
                val t = current
                when (shown) {
                    is ScrubModel.Shown.Slot -> if (shown.index < t.grid.count) drawSlot(chart, t, frame, shown.index, tagSize)
                    is ScrubModel.Shown.Span -> if (shown.range.last < t.grid.count) drawSpan(chart, t, frame, shown.range, tagFor(shown.range), tagSize)
                }
            },
    )
}

/** Where the overlay sits on the screen, in points: a plain holder, so a move redraws nothing. */
private class Place {
    var minX: Double = 0.0
}

private fun ChartContext.size(width: Float, height: Float) = energy.ftw.shared.charts.CGSize(width / density.toDouble(), height / density.toDouble())

private fun DrawScope.drawSlot(chart: ChartContext, track: ScrubTrack, frame: ChartFrame, i: Int, tagSize: Double) {
    val plot = frame.plot(chart.size(this))
    val px = chart.px
    val x = (track.x(i, plot) / px).roundedHalfUp() * px + px / 2
    val tag = if (i in track.tags.indices) track.tags[i] else ""
    if (track.bars) {
        lit(chart, track, i..i, plot)
        LockOn.rule(this, chart, x, plot)
        LockOn.tag(this, chart, tag, x, plot, tagSize)
        return
    }
    LockOn.rule(this, chart, x, plot)
    val v = track.values.getOrNull(i)
    if (v != null) {
        val y = plot.minY + YMap(track.domain, plot.height).y(v)
        val ink = chart.palette.ink
        val up = if (track.color == Color.Unspecified) ink else track.color
        LockOn.dot(this, chart, CGPoint(x, y), if (v < 0) track.downColor ?: up else up)
    }
    LockOn.tag(this, chart, tag, x, plot, tagSize)
}

/** Two fingers: the slots between them under a faint wash, a rule at each end, and the span's tag over its middle. */
private fun DrawScope.drawSpan(chart: ChartContext, track: ScrubTrack, frame: ChartFrame, r: IntRange, text: String, tagSize: Double) {
    val plot = frame.plot(chart.size(this))
    val px = chart.px
    fun snap(v: Double) = (v / px).roundedHalfUp() * px + px / 2
    val grid = track.grid
    val x0 = snap(plot.minX + grid.x(atMs = max(grid.startMs(r.first), grid.fromMs), width = plot.width))
    val x1 = snap(plot.minX + grid.x(atMs = min(grid.endMs(r.last), grid.toMs), width = plot.width))
    if (track.bars) {
        lit(chart, track, r, plot)
    } else {
        drawRect(chart.palette.ink.copy(alpha = 0.08f), topLeft = chart.at(x0, plot.minY), size = Size(chart.f(max(px, x1 - x0)), chart.f(plot.height)))
    }
    LockOn.rule(this, chart, x0, plot)
    LockOn.rule(this, chart, x1, plot)
    LockOn.tag(this, chart, text, (x0 + x1) / 2, plot, tagSize)
}

/**
 * Bars: the slots in [r] light up. Everything else in the plot dims under
 * the ground at half strength, each lit slot's column takes a faint wash
 * from top to bottom, and its bar is drawn again in full ink, its whole
 * width and height. A slot with no value keeps its wash, so the finger
 * still sees where it is.
 */
private fun DrawScope.lit(chart: ChartContext, track: ScrubTrack, r: IntRange, plot: CGRect) {
    val px = chart.px
    fun snap(v: Double) = (v / px).roundedHalfUp() * px
    val grid = track.grid
    val p = chart.palette
    val x0 = snap(plot.minX + grid.x(atMs = max(grid.startMs(r.first), grid.fromMs), width = plot.width))
    val x1 = snap(plot.minX + grid.x(atMs = min(grid.endMs(r.last), grid.toMs), width = plot.width))
    drawRect(p.ground.copy(alpha = 0.5f), topLeft = chart.at(plot.minX, plot.minY), size = Size(chart.f(max(0.0, x0 - plot.minX)), chart.f(plot.height)))
    drawRect(p.ground.copy(alpha = 0.5f), topLeft = chart.at(x1, plot.minY), size = Size(chart.f(max(0.0, plot.maxX - x1)), chart.f(plot.height)))
    drawRect(p.ink.copy(alpha = 0.16f), topLeft = chart.at(x0, plot.minY), size = Size(chart.f(max(px, x1 - x0 - px)), chart.f(plot.height)))
    val map = YMap(track.domain, plot.height)
    val base = plot.minY + snap(map.baseline)
    for (i in r) {
        val v = track.values.getOrNull(i) ?: continue
        if (v == 0.0) continue
        var a = snap(plot.minX + grid.x(atMs = max(grid.startMs(i), grid.fromMs), width = plot.width))
        var b = snap(plot.minX + grid.x(atMs = min(grid.endMs(i), grid.toMs), width = plot.width)) - px
        if (track.barShare < 1) {
            val inset = snap((b - a) * (1 - track.barShare) / 2)
            a += inset
            b -= inset
        }
        val y = plot.minY + snap(map.y(v))
        val bar = CGRect(a, min(y, base), max(px, b - a), abs(y - base))
        val radius = min(min(track.barRadius, bar.width / 2), bar.height)
        drawPath(chart.bar(bar, radius, up = v > 0), p.ink)
    }
}

/**
 * The haptics a scrub plays: a tick per slot, a firmer one at a landmark,
 * each when its counter on the model moves, both when both move, as the
 * iPhone's two `sensoryFeedback` triggers do.
 */
public object ScrubHaptics {
    public enum class Kind {
        /** Per slot crossed, at most about 25 a second (`ScrubStep`). */
        SELECTION,

        /** Now, the cheapest window's edges, the day's high and low, the car's goal and a span's ends. */
        IMPACT,
    }

    /**
     * The platform's constant for [kind] on [sdk]. The segment ticks
     * arrived in API 34; on API 33 an unknown constant plays nothing, so
     * the clock tick and the context click stand in for them.
     */
    // Lint cannot read [sdk] as the version check it is.
    @SuppressLint("InlinedApi")
    public fun constant(kind: Kind, sdk: Int = Build.VERSION.SDK_INT): Int = when (kind) {
        Kind.SELECTION -> if (sdk >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        Kind.IMPACT -> if (sdk >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CONTEXT_CLICK
    }

    /** What to play after a change moved the counters from ([ticks], [bumps]) to the model's. */
    public fun after(ticks: Long, bumps: Long, model: ScrubModel): List<Kind> = buildList {
        if (model.bumps != bumps) add(Kind.IMPACT)
        if (model.ticks != ticks) add(Kind.SELECTION)
    }

    /** Runs [change] on [model] and plays what its counters say moved, in the same event. */
    public inline fun play(view: View, model: ScrubModel, change: () -> Unit) {
        val ticks = model.ticks
        val bumps = model.bumps
        change()
        for (kind in after(ticks, bumps, model)) view.performHapticFeedback(constant(kind))
    }
}

/**
 * A touch on a chart, held until [TouchIntent] says it is a scrub, a pan
 * or a tap. Nothing that draws reads it, so a touch costs no redraw while
 * it waits. A finger that rests is a scrub after 150 ms with no event to
 * say so: the overlay waits for the next event at most [waitMs].
 */
public class FingerGate {
    public enum class Act { WAIT, SCRUB, PAN }

    private var intent: TouchIntent? = null

    /** True when the last [changed] turned the touch into a scrub or a pan. */
    public var began: Boolean = false
        private set

    /** Where the finger came down, across the frame in points. */
    public val startX: Double? get() = intent?.start?.x

    /** A finger came down at [at]. */
    public fun begin(at: CGPoint, atMs: Double, pans: Boolean) {
        intent = TouchIntent(start = at, startMs = atMs, pans = pans)
        began = false
    }

    /** How long to wait for the next event before the finger counts as resting; null once decided. */
    public fun waitMs(atMs: Double): Long? {
        val touch = intent ?: return null
        if (touch.state != TouchIntent.State.WAITING) return null
        return max(1L, (TouchIntent.HOLD_MS - (atMs - touch.startMs)).toLong() + 1)
    }

    /** The lead finger is at [at], with [fingers] down. Says what the touch is now. */
    public fun changed(at: CGPoint, atMs: Double, fingers: Int): Act {
        val touch = intent ?: return Act.WAIT
        val was = touch.state
        val next = touch.moved(at, atMs, fingers)
        intent = next
        began = was == TouchIntent.State.WAITING && next.state != TouchIntent.State.WAITING
        return when (next.state) {
            TouchIntent.State.PAN -> Act.PAN
            TouchIntent.State.SCRUB -> Act.SCRUB
            TouchIntent.State.WAITING, TouchIntent.State.TAP -> Act.WAIT
        }
    }

    /**
     * Whether the chart keeps the touch from the page under it: once it
     * scrubs or pans, while the lead finger has gone at least as far along
     * the chart as up or down from where it came down, or two fingers are
     * down. A touch that goes more up or down is left to a scrolling page.
     */
    public fun keeps(at: CGPoint, fingers: Int): Boolean {
        val touch = intent ?: return false
        if (touch.state != TouchIntent.State.SCRUB && touch.state != TouchIntent.State.PAN) return false
        return fingers >= 2 || abs(at.x - touch.start.x) >= abs(at.y - touch.start.y)
    }

    /** The finger rested; true when it now scrubs. */
    public fun rested(atMs: Double): Boolean {
        val touch = intent ?: return false
        if (touch.state != TouchIntent.State.WAITING) return false
        val next = touch.held(atMs)
        intent = next
        began = next.state == TouchIntent.State.SCRUB
        return began
    }

    /** Every finger lifted. True when the touch never scrubbed: a tap. */
    public fun ended(): Boolean {
        val touch = intent ?: return false
        intent = null
        return touch.lifted().state == TouchIntent.State.TAP
    }

    /** The system took the touch: no tap, no scrub. */
    public fun cancelled() {
        intent = null
        began = false
    }
}

/**
 * The lock-on, one of the six TUI details: what the finger is on, drawn the
 * same on every chart. A 1 px rule, a dot in the series colour with a ring
 * of the ground and corner brackets closing on it, and an inverse-video
 * tag at the top of the rule. Positions are in points.
 */
public object LockOn {
    public fun rule(scope: DrawScope, chart: ChartContext, x: Double, plot: CGRect) {
        scope.drawLine(chart.palette.ink.copy(alpha = 0.5f), chart.at(x, plot.minY), chart.at(x, plot.maxY), strokeWidth = 1f, cap = chart.hairRound.cap)
    }

    public fun dot(scope: DrawScope, chart: ChartContext, p: CGPoint, color: Color) {
        val at = chart.at(p.x, p.y)
        scope.drawCircle(chart.palette.ground, radius = chart.f(6.0), center = at)
        scope.drawCircle(color, radius = chart.f(4.0), center = at)
        scope.drawPath(brackets(p, half = 11.0, arm = 5.0).toPath(chart.density, chart.scratch(1)), chart.palette.ink.copy(alpha = 0.8f), style = chart.stroke(1.25))
    }

    /**
     * The tag rides the top of the rule, clear of the thumb, kept inside
     * the canvas: an ink capsule with the ground for words.
     */
    public fun tag(scope: DrawScope, chart: ChartContext, text: String, x: Double, plot: CGRect, size: Double) {
        if (text.isEmpty()) return
        val label = chart.label(text, size, FontWeight.SemiBold, chart.palette.ground)
        val canvas = chart.size(scope)
        val w = chart.width(label) + 8
        val h = chart.height(label) + 3
        val left = min(max(x - w / 2, 0.0), max(0.0, canvas.width - w))
        val top = max(0.0, plot.minY - h - 2)
        scope.drawRoundRect(chart.palette.ink, topLeft = chart.at(left, top), size = Size(chart.f(w), chart.f(h)), cornerRadius = CornerRadius(chart.f(3.0)))
        chart.draw(scope, label, left + w / 2, top + h / 2, LabelAnchor.CENTER)
    }

    /** Four corners of a square around [p], each an arm long. */
    public fun brackets(p: CGPoint, half: Double, arm: Double): ChartPath = ChartPath.build {
        for ((sx, sy) in CORNERS) {
            val cx = p.x + sx * half
            val cy = p.y + sy * half
            add(ChartPath.Element.Move(CGPoint(cx, cy - sy * arm)))
            add(ChartPath.Element.Line(CGPoint(cx, cy)))
            add(ChartPath.Element.Line(CGPoint(cx - sx * arm, cy)))
        }
    }

    private val CORNERS = listOf(-1.0 to -1.0, 1.0 to -1.0, 1.0 to 1.0, -1.0 to 1.0)
}
