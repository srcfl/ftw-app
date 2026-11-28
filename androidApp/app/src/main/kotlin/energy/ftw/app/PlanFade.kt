package energy.ftw.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import energy.ftw.charts.Theme
import energy.ftw.kit.state.PlanShare
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.charts.PlanDial
import energy.ftw.shared.charts.PlanStrip
import energy.ftw.shared.charts.SlotGrid
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The quarters a change moved, as the old plan drew them, over the new
 * plan: on the ground's colour, clipped to those quarters, and faded out
 * in 0.2 s. Only the moved quarters cross-fade; the rest never change.
 * Drawn once, as the new plan arrives; a view opened later shows the new
 * plan at once. [key] is the change's time, so a newer change fades anew.
 */
@Composable
internal fun MovedFade(key: Double, fresh: Boolean, mask: Shape, content: @Composable () -> Unit) {
    val shown = remember(key) { Animatable(if (fresh) 1f else 0f) }
    LaunchedEffect(key) { if (shown.value > 0f) shown.animateTo(0f, tween(200)) }
    if (shown.value <= 0f) return
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.clip(mask).background(Theme.ground).clearAndSetSemantics {},
    ) { content() }
}

/** The strip before a change, and the quarters the change moved. */
internal data class StripFade(val old: PlanStrip, val moved: List<Int>, val atMs: Double, val fresh: Boolean) {
    companion object {
        /** Null when the change moved nothing the strip draws. */
        fun make(before: PlanShare.Before?, strip: PlanStrip, nowMs: Double, hasCar: Boolean): StripFade? {
            if (before == null) return null
            val old = PlanStrip.build(before.entry, PlanGlance.live(before.entry, nowMs = nowMs), hasCar = hasCar)
            val moved = strip.moved(old)
            return if (moved.isEmpty()) null else StripFade(old, moved, before.atMs, before.fresh)
        }
    }
}

/** The dial before a change, and the quarters the change moved. */
internal data class DialFade(val old: PlanDial, val moved: List<Int>, val atMs: Double, val fresh: Boolean) {
    companion object {
        fun make(before: PlanShare.Before?, dial: PlanDial, nowMs: Double): DialFade? {
            if (before == null) return null
            val old = PlanDial(plan = before.entry, prices = null, nowMs = nowMs, untilMs = dial.grid.toMs)
            val moved = dial.moved(old)
            return if (moved.isEmpty()) null else DialFade(old, moved, before.atMs, before.fresh)
        }
    }
}

/** The strip's columns for some quarters, top to bottom. [trailing] is the scale's room on the right, in dp. */
internal class QuarterColumns(private val grid: SlotGrid, private val quarters: List<Int>, private val trailing: Double = 0.0) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val d = density.density
        val width = max(0.0, size.width / d - trailing)
        val p = Path()
        for (i in quarters) {
            val x0 = grid.x(atMs = grid.startMs(i), width = width)
            val x1 = grid.x(atMs = grid.endMs(i), width = width)
            p.addRect(Rect(((x0 - 0.5) * d).toFloat(), 0f, ((x1 + 0.5) * d).toFloat(), size.height))
        }
        return Outline.Generic(p)
    }
}

/** The dial's wedges for some quarters, from the middle out past the rim. */
internal class QuarterWedges(private val dial: PlanDial, private val quarters: List<Int>) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val cx = size.width / 2
        val cy = size.height / 2
        val r = max(size.width, size.height)
        fun x(a: Double) = (cx + r * sin(a)).toFloat()
        fun y(a: Double) = (cy - r * cos(a)).toFloat()
        val p = Path()
        for (i in quarters) {
            // One quarter wide from its start: on the night the clocks go
            // back, a quarter's end on the wall clock comes before its start.
            val a0 = dial.angle(dial.grid.startMs(i))
            val a1 = a0 + 2 * PI / PlanDial.COUNT
            // A hair wider, so two wedges side by side leave no seam.
            p.moveTo(cx, cy)
            p.lineTo(x(a0 - 0.004), y(a0 - 0.004))
            p.lineTo(x((a0 + a1) / 2), y((a0 + a1) / 2))
            p.lineTo(x(a1 + 0.004), y(a1 + 0.004))
            p.close()
        }
        return Outline.Generic(p)
    }
}
