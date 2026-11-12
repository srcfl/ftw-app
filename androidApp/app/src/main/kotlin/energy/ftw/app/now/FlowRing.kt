package energy.ftw.app.now

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import energy.ftw.charts.Theme
import energy.ftw.kit.format.Flow
import energy.ftw.kit.state.FlowPlan
import energy.ftw.kit.state.RingGeometry
import kotlinx.coroutines.delay

/**
 * The ring, in one Canvas. Each node has the quarter that faces its corner;
 * its arc lights from the quarter's middle out, longer with more power, and
 * lines of light run between the arc and the home (`Flow.RingMotion`).
 *
 * A frame clock drives it, and only the draw phase reads the clock: a
 * frame redraws this Canvas and neither recomposes nor lays out anything.
 * The light runs at the display's rate while an arc is live and flowing,
 * the app is resumed and motion is not removed, and for
 * [Flow.RING_SETTLE] seconds after the arcs change so an arc can grow,
 * ignite or cool; at 20 frames a second under Battery Saver; otherwise
 * nothing ticks and the ring draws only when a reading changes it. Under
 * "Remove animations" nothing runs or swells, ignite and decay are
 * instant, and a still chevron says which way the power flows. In the
 * dark the arcs and lines glow in two blurred passes for the whole ring.
 */
@Composable
internal fun FlowRing(arcs: List<RingArcSpec>, readingAt: Double?, ring: RingGeometry, modifier: Modifier = Modifier) {
    val reduceMotion = rememberReduceMotion()
    val powerSave = rememberPowerSave()
    val resumed = rememberResumed()
    val dark = Theme.dark
    val ink = Theme.ink
    val inkArgb = ink.toArgb()
    val ink2 = Theme.ink2.toArgb()
    val track = ink.copy(alpha = if (dark) 0.13f else 0.09f)

    val targets = remember(arcs) { arcs.map { it.target } }
    var settling by remember { mutableStateOf(true) }
    LaunchedEffect(targets) {
        settling = true
        delay((Flow.RING_SETTLE * 1_000).toLong())
        settling = false
    }
    val running = Flow.ringRuns(targets, onScreen = resumed, reduceMotion = reduceMotion, settling = settling)

    // The frame clock: written once a frame while the light runs, read in
    // the draw phase alone.
    val frame = remember { mutableLongStateOf(0L) }
    val frameMs = Flow.ringFrameMs(powerSave)
    LaunchedEffect(running, frameMs) {
        if (!running) return@LaunchedEffect
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (frameMs == 0L || now - last >= (frameMs - HALF_FRAME_MS) * 1_000_000) {
                frame.longValue = now
                last = now
                if (frameMs > 0) delay(frameMs - FRAME_MS)
            }
        }
    }

    val painter = remember { RingPainter() }
    val reading = readingAt ?: Double.NaN
    Spacer(
        modifier.drawWithCache {
            val px = density
            val size = RingSize(ring.radius, ring.thickness, ring.hub, px)
            val center = Offset(this.size.width / 2, this.size.height / 2)
            val trackStroke = Stroke(width = (ring.thickness * px).toFloat(), cap = StrokeCap.Round)
            val trackSize = Size((ring.diameter * px).toFloat(), (ring.diameter * px).toFloat())
            val trackAt = center - Offset(trackSize.width / 2, trackSize.height / 2)
            // The two glows, each blurred once for the whole ring and added
            // to the light under them.
            val halo = obtainGraphicsLayer().apply {
                val blur = (ring.thickness * HALO_BLUR * px).toFloat()
                renderEffect = BlurEffect(blur, blur, TileMode.Decal)
                blendMode = BlendMode.Plus
            }
            val near = obtainGraphicsLayer().apply {
                val blur = (ring.thickness * NEAR_BLUR * px).toFloat()
                renderEffect = BlurEffect(blur, blur, TileMode.Decal)
                blendMode = BlendMode.Plus
            }
            onDrawBehind {
                val nanos = frame.longValue
                val at = (if (running && nanos != 0L) nanos else System.nanoTime()) / 1e9
                painter.frame(arcs, reading, at, still = reduceMotion, running = running, dark = dark, ink2 = ink2, ring = size)
                // Each node's quarter, the track its arc lights.
                for (i in arcs.indices) {
                    val mid = FlowPlan.ringAngle(arcs[i].spot)
                    drawArc(
                        color = track, startAngle = (mid - FlowPlan.RING_HALF).toFloat(), sweepAngle = (2 * FlowPlan.RING_HALF).toFloat(),
                        useCenter = false, topLeft = trackAt, size = trackSize, style = trackStroke,
                    )
                }
                if (painter.halo.count > 0) {
                    halo.record { translate(center.x, center.y) { drawIntoCanvas { painter.draw(it.nativeCanvas, painter.halo) } } }
                    drawLayer(halo)
                }
                if (painter.near.count > 0) {
                    near.record { translate(center.x, center.y) { drawIntoCanvas { painter.draw(it.nativeCanvas, painter.near) } } }
                    drawLayer(near)
                }
                translate(center.x, center.y) {
                    drawIntoCanvas {
                        painter.draw(it.nativeCanvas, painter.cores)
                        painter.drawChevrons(it.nativeCanvas, inkArgb)
                    }
                }
            }
        },
    )
}

/** The halo's blur, in strokes of the ring: SwiftUI's 1.3 radius as Android's blur radius. */
private const val HALO_BLUR = 1.3

/** The near glow's blur, in strokes of the ring. */
private const val NEAR_BLUR = 0.5

private const val FRAME_MS = 20L
private const val HALF_FRAME_MS = 4L
