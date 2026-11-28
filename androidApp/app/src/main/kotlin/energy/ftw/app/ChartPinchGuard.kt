package energy.ftw.app

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Keeps a pinch on a chart for the chart.
 *
 * On iPhone a view that zooms in from its source could be pinched closed
 * by the system, and on a chart that pinch closed the whole view instead
 * of zooming time (Fredrik, 26 October 2026). On Android the gesture that
 * takes a two-finger move from a chart is a parent's: a scrolling page or
 * a pager reads the fingers' drag as its own. This modifier only watches.
 * Put it before the chart's own gesture, so the chart sees every event
 * first; once a second finger is down it consumes each change after the
 * chart has read it, and a parent's drag, which reads consumed changes as
 * taken, holds still or stops. One finger keeps its way, and the system's
 * back gesture from the edge is the system's.
 */
fun Modifier.chartPinchGuard(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        do {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.changes.count { it.pressed } >= 2) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
