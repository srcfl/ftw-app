package energy.ftw.app

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.charts.Theme
import energy.ftw.kit.nearby.NearbyBox
import energy.ftw.kit.nearby.NearbyTrouble
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The pairing screen's one drawing: the phone looking for a new box beside
 * it, and the box from the moment it is found. Light gathers, a fine ring
 * draws itself closed, and the mark rises inside it. Slow and quiet on
 * purpose. Nothing bounces, nothing flashes.
 *
 * The mark keeps its place whatever the words under it say: the words of a
 * found box hold their room from the start, so a box that comes on show
 * moves nothing.
 *
 * The twin of appleApp/FTW/UI/NearbyStage.swift.
 */
@Composable
internal fun NearbyStage(
    /** The box on show, when one is. */
    box: NearbyBox?,
    /** The phone is looking. Before the owner asked it to, and after a look that saw no box, it is not: the stage is the start. */
    looking: Boolean,
    /** A box that was on show is being reached again. */
    reaching: Boolean,
    /** Something is under way that the owner waits for: a point of light travels the ring. */
    connecting: Boolean,
    /** Why Bluetooth cannot look, when it cannot. */
    trouble: NearbyTrouble?,
    /** The headline over the box's name: where the setup is now. */
    title: String,
    /** What happens now, under the box's name. */
    note: String?,
    /** Room is short, as while the owner types a network: the mark draws smaller and the words stay. */
    compact: Boolean,
    /** The start's one action, under the mark: the owner asks for a look. */
    discover: () -> Unit,
    /** What the start's action accepts, under it, and what opens where to read it. */
    terms: Pair<String, () -> Unit>?,
    modifier: Modifier = Modifier,
) {
    val still = rememberReduceMotion()
    // When the box came on show, on the frame clock. The mark draws from
    // this moment; long ago is a mark that has long settled.
    var born by remember { mutableStateOf<Long?>(null) }
    var worded by remember { mutableStateOf(false) }
    // The point of light was going round when the box came on show: it
    // fades where it stood.
    var wasSearching by remember { mutableStateOf(false) }
    val searching = looking && trouble == null
    val waiting = box == null && !looking && trouble == null
    val view = LocalView.current

    LaunchedEffect(searching, box) { if (box == null) wasSearching = searching }
    // The words follow the mark: they come as the ring is nearly round, and
    // one soft touch lands as it closes. A box that leaves takes them with it.
    LaunchedEffect(box) {
        if (box == null) {
            born = null
            worded = false
            return@LaunchedEffect
        }
        if (worded) return@LaunchedEffect
        if (still) {
            born = Long.MIN_VALUE
            worded = true
            return@LaunchedEffect
        }
        born = System.nanoTime()
        delay(950)
        worded = true
        delay(300)
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    // Small enough while the owner types that a reason of two lines and the
    // other ways still stand above the action and the keys.
    // (Android's keyboard stands taller than the iPhone's: 76 dp here.)
    val markSize by animateDpAsState(if (compact) 76.dp else 244.dp, if (still) tween(0) else Theme.spring(), label = "mark")
    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else if (waiting) 0.dp else 26.dp),
    ) {
        NearbyMark(
            born = born,
            // Between the box coming on show and its first frame the point
            // stays where it was.
            looking = if (box == null) searching else born == null && wasSearching,
            idle = waiting,
            handsOver = wasSearching,
            connecting = connecting,
            still = still,
            modifier = Modifier.size(markSize),
        )
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Found(box, title, note, worded, still)
            if (box == null) Quiet(looking, reaching, trouble, still, discover, terms)
        }
    }
}

/** The box, in the room its words hold from the start. */
@Composable
private fun Found(box: NearbyBox?, title: String, note: String?, worded: Boolean, still: Boolean) {
    val shown by animateFloatAsState(if (worded) 1f else 0f, tween(if (still) 0 else 900), label = "worded")
    val spoken = listOfNotNull(title, box?.name, note).joinToString(", ")
    Column(
        Modifier.fillMaxWidth().testTag("pair.nearby").then(
            if (box == null) Modifier.clearAndSetSemantics { } else Modifier.clearAndSetSemantics {
                contentDescription = spoken
                heading()
            },
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // One headline at a time: the last is gone before the next comes,
        // so two never read over each other.
        HandOver(title, still) { words ->
            Text(
                words,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (0.2f + 2.2f * (1 - shown)).sp),
                color = Theme.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.alpha(shown).blur((7 * (1 - shown)).dp),
            )
        }
        Text(
            box?.name ?: " ",
            style = Theme.mono(13.sp).copy(letterSpacing = 1.6.sp),
            color = Theme.ink3,
            modifier = Modifier.alpha(shown),
        )
        HandOver(note ?: " ", still) { words ->
            Text(words, style = MaterialTheme.typography.bodyLarge, color = Theme.ink2, textAlign = TextAlign.Center, modifier = Modifier.alpha(shown))
        }
    }
}

/** How one line hands over to the next: out quickly, then in. */
@Composable
private fun HandOver(words: String, still: Boolean, line: @Composable (String) -> Unit) {
    if (still) return line(words)
    AnimatedContent(
        targetState = words,
        transitionSpec = { fadeIn(tween(280, delayMillis = 140)) togetherWith fadeOut(tween(120)) },
        contentAlignment = Alignment.Center,
        label = "line",
    ) { line(it) }
}

/** What the screen says while there is no box: the start, a look under way, or why Bluetooth cannot look. */
@Composable
private fun Quiet(looking: Boolean, reaching: Boolean, trouble: NearbyTrouble?, still: Boolean, discover: () -> Unit, terms: Pair<String, () -> Unit>?) {
    val wait = when {
        trouble != null -> "trouble:${trouble.name}"
        looking -> if (reaching) "reaching" else "looking"
        else -> "start"
    }
    AnimatedContent(
        targetState = wait,
        transitionSpec = { fadeIn(tween(if (still) 0 else 450)) togetherWith fadeOut(tween(if (still) 0 else 200)) },
        contentAlignment = Alignment.TopCenter,
        label = "wait",
    ) { now ->
        when {
            now.startsWith("trouble") -> Line(trouble?.help ?: "", "pair.trouble")
            now == "reaching" -> Line(L("Connecting to your box…"), "pair.looking")
            now == "looking" -> Line(L("Looking for your box. Keep this phone close to it."), "pair.looking")
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = discover,
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = ButtonDefaults.buttonColors(containerColor = Theme.ink, contentColor = Theme.ground),
                    modifier = Modifier.heightIn(min = 50.dp).testTag("pair.discover"),
                ) {
                    Text(L("Discover FTW box"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp))
                }
                if (terms != null) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        terms.first,
                        style = MaterialTheme.typography.bodySmall,
                        color = Theme.ink2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.clickable(onClick = terms.second).padding(vertical = 6.dp).testTag("pair.terms"),
                    )
                }
            }
        }
    }
}

@Composable
private fun Line(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = Theme.ink2,
        textAlign = TextAlign.Center,
        // Level with the headline it stands in for.
        modifier = Modifier.padding(top = 6.dp).testTag(tag),
    )
}

/**
 * The mark. At the start it waits: a soft light breathes behind the ring
 * and the bolt rests in it. While the phone looks it is the ring alone,
 * faint, and a point of light goes round it. A box draws it by its age in
 * seconds:
 *
 *     0.0  light gathers behind it
 *     0.15 a hairline ring starts at the top and draws itself round
 *     0.7  the disc rises inside the ring, then the bolt on it
 *     1.25 the ring closes
 *     1.35 one glint crosses the disc
 *     1.6  it rests: the light breathes, and a faint ring leaves now and then
 *
 * While the box hands over its link, a point of light travels the ring.
 * The frame clock writes one state that only the draw phase reads, so a
 * frame redraws the canvas and recomposes nothing.
 */
@Composable
private fun NearbyMark(
    born: Long?,
    looking: Boolean,
    idle: Boolean,
    handsOver: Boolean,
    connecting: Boolean,
    still: Boolean,
    modifier: Modifier = Modifier,
) {
    var frame by remember { mutableLongStateOf(System.nanoTime()) }
    // When the start ended: what it drew fades as the look begins.
    var left by remember { mutableStateOf<Long?>(null) }
    var wasIdle by remember { mutableStateOf(idle) }
    LaunchedEffect(idle) {
        left = if (wasIdle && !idle) System.nanoTime() else null
        wasIdle = idle
    }
    // With no box, no look under way and nothing waiting nothing moves, so
    // nothing is drawn again.
    val resting = born == null && !looking && !idle
    LaunchedEffect(still, resting) {
        if (still || resting) return@LaunchedEffect
        while (true) withFrameNanos { frame = it }
    }
    val colours = MarkColours(solar = Theme.solar, ink = Theme.ink, ink2 = Theme.ink2, ground = Theme.ground, hairline = Theme.hairline)
    Canvas(modifier.clearAndSetSemantics { }) {
        val now = frame
        val clock = now / 1e9
        val drawing = MarkDrawing(colours, connecting, handsOver, still)
        val rest = if (idle) 1.0 else left?.let { max(0.0, 1 - (now - it) / 1e9 / 0.5) } ?: 0.0
        if (born == null) {
            with(drawing) { search(looking, rest, clock) }
        } else {
            val age = if (still || born == Long.MIN_VALUE) 60.0 else max(0.0, (now - born) / 1e9)
            with(drawing) { draw(age, clock) }
        }
    }
}

private class MarkColours(val solar: Color, val ink: Color, val ink2: Color, val ground: Color, val hairline: Color)

/** What the mark looks like at one age. A plain value, drawn from wherever the canvas draws. */
private class MarkDrawing(private val c: MarkColours, private val connecting: Boolean, private val handsOver: Boolean, private val still: Boolean) {
    fun DrawScope.draw(age: Double, clock: Double) {
        val reach = min(size.width, size.height) / 2
        val ringRadius = reach * 0.52f
        val discRadius = reach * 0.37f
        light(reach, age, clock)
        if (age > 1.6 && !still) leaving(ringRadius, reach, age)
        track(ringRadius)
        // The point that was looking fades where it stood.
        if (handsOver && age < HANDOVER && !still) traveller(ringRadius, searchTurn(clock), 1 - age / HANDOVER)
        ring(ringRadius, age, clock)
        disc(discRadius, age)
    }

    /**
     * No box yet: the ring the mark will draw on, and while the phone looks
     * a point of light going round it with a short tail.
     */
    fun DrawScope.search(looking: Boolean, rest: Double, clock: Double) {
        val reach = min(size.width, size.height) / 2
        val radius = reach * 0.52f
        if (rest > 0) waiting(reach, radius, rest, clock)
        track(radius)
        if (looking && !still) traveller(radius, searchTurn(clock), 1.0)
    }

    /**
     * Before a look: the mark waits, alive. A soft light breathes behind
     * the ring, the ring glows with it, and the bolt rests inside, dim.
     */
    private fun DrawScope.waiting(reach: Float, radius: Float, shown: Double, clock: Double) {
        val breath = if (still) 0.5 else (sin(clock * 2 * PI / 4.6) + 1) / 2
        drawCircle(
            Brush.radialGradient(
                0f to c.solar.faded((0.10 + 0.10 * breath) * shown),
                0.5f to c.solar.faded((0.04 + 0.03 * breath) * shown),
                1f to c.solar.faded(0.0),
                center = center, radius = reach,
            ),
            reach, center,
        )
        drawCircle(c.solar.faded((0.26 + 0.32 * breath) * shown), radius, center, style = Stroke(1.25.dp.toPx()))
        bolt(radius * 0.56f, 0f, c.ink.faded((0.55 + 0.25 * breath) * shown))
    }

    /** The ring at rest, a hairline. */
    private fun DrawScope.track(radius: Float) {
        drawCircle(c.hairline, radius, center, style = Stroke(1.dp.toPx()))
    }

    /**
     * A point of light on the ring, a quarter turn of fading light behind
     * it. [turn] is its place, 0 to 1 clockwise from the top.
     */
    private fun DrawScope.traveller(radius: Float, turn: Double, lit: Double) {
        val tail = 0.24f
        val headAngle = (-90 + 360 * turn).toFloat()
        val tailAngle = headAngle - 360 * tail
        rotate(tailAngle, center) {
            drawArc(
                Brush.sweepGradient(0f to c.solar.faded(0.0), tail to c.solar.faded(0.9 * lit), 1f to c.solar.faded(0.9 * lit), center = center),
                startAngle = 0f, sweepAngle = 360 * tail, useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius), size = Size(radius * 2, radius * 2),
                style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Butt),
            )
        }
        point(headAngle, radius, lit)
    }

    /** The point of light itself: a soft glow and a bright core. */
    private fun DrawScope.point(degrees: Float, radius: Float, lit: Double) {
        val angle = degrees * PI / 180
        val head = Offset(center.x + radius * cos(angle).toFloat(), center.y + radius * sin(angle).toFloat())
        val glow = 10.dp.toPx()
        drawCircle(Brush.radialGradient(0f to c.solar.faded(0.9 * lit), 1f to c.solar.faded(0.0), center = head, radius = glow), glow, head)
        drawCircle(c.ink.faded(lit), 1.8.dp.toPx(), head)
    }

    /** Light gathers behind the mark, then breathes. */
    private fun DrawScope.light(reach: Float, age: Double, clock: Double) {
        val dawn = easeOut(age / 1.2)
        val breath = if (still) 0.0 else sin(clock * 2 * PI / 5.2) * 0.07
        drawCircle(
            Brush.radialGradient(
                0f to c.solar.faded(0.30 * dawn * (1 + breath)),
                0.48f to c.solar.faded(0.11 * dawn),
                1f to c.solar.faded(0.0),
                center = center, radius = reach,
            ),
            reach, center,
        )
    }

    /** Now and then one faint ring leaves the mark and fades on its way. */
    private fun DrawScope.leaving(inner: Float, outer: Float, age: Double) {
        val out = ((age - 1.6) / 4.4) % 1
        val radius = inner + (outer - inner) * easeOut(out).toFloat()
        drawCircle(c.solar.faded(0.22 * (1 - out)), radius, center, style = Stroke(1.dp.toPx()))
    }

    /**
     * The ring draws itself from the top, clockwise, behind a point of
     * light. Closed, the point fades; while connecting it travels the ring.
     */
    private fun DrawScope.ring(radius: Float, age: Double, clock: Double) {
        val drawn = easeInOut((age - 0.15) / 1.1)
        if (drawn <= 0) return
        drawArc(
            c.solar.faded(0.92), startAngle = -90f, sweepAngle = (360 * drawn).toFloat(), useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius), size = Size(radius * 2, radius * 2),
            style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round),
        )
        val travelling = connecting && drawn >= 1 && !still
        val turn = if (travelling) (clock / 1.7) % 1 else drawn
        val lit = if (travelling) 1.0 else if (drawn < 1) 1.0 else max(0.0, 1 - (age - 1.25) / 0.6)
        if (lit <= 0 || still) return
        point((-90 + 360 * turn).toFloat(), radius, lit)
    }

    /** The disc rises inside the ring, the bolt on it, and one glint crosses. */
    private fun DrawScope.disc(full: Float, age: Double) {
        val risen = easeOut((age - 0.7) / 0.85)
        if (risen <= 0) return
        val radius = full * (0.93f + 0.07f * risen.toFloat())
        val halo = radius * 1.5f
        drawCircle(Brush.radialGradient(0f to c.solar.faded(0.32 * risen), 0.62f to c.solar.faded(0.16 * risen), 1f to c.solar.faded(0.0), center = center, radius = halo), halo, center)
        // A pearl: the ink, a little deeper toward the lower right.
        drawCircle(
            Brush.linearGradient(
                listOf(c.ink.faded(risen), c.ink2.faded(risen)),
                start = Offset(center.x - radius * 0.6f, center.y - radius), end = Offset(center.x + radius, center.y + radius * 1.3f),
            ),
            radius, center,
        )
        val inked = easeOut((age - 0.95) / 0.7)
        if (inked > 0) bolt(radius * 0.94f, (5 * (1 - inked)).toFloat().dp.toPx(), c.ground.faded(inked))

        val sweep = (age - 1.35) / 0.95
        if (sweep > 0 && sweep < 1 && !still) {
            val face = Path().apply { addOval(Rect(center, radius)) }
            clipPath(face) {
                val x = center.x - radius * 1.7f + radius * 3.4f * easeInOut(sweep).toFloat()
                val half = radius * 0.34f
                val lean = radius * 0.5f
                val band = Path().apply {
                    moveTo(x - half + lean, center.y - radius)
                    lineTo(x + half + lean, center.y - radius)
                    lineTo(x + half - lean, center.y + radius)
                    lineTo(x - half - lean, center.y + radius)
                    close()
                }
                drawPath(band, Brush.horizontalGradient(listOf(c.solar.faded(0.0), c.solar.faded(0.42), c.solar.faded(0.0)), startX = x - half, endX = x + half))
            }
        }
    }

    /** The bolt, [height] tall, about the centre, lowered by [rise]. */
    private fun DrawScope.bolt(height: Float, rise: Float, colour: Color) {
        val scale = height / BOLT_HEIGHT
        val path = Path().apply { addPath(BOLT) }
        path.transform(
            Matrix().apply {
                translate(center.x - (BOLT_LEFT + BOLT_WIDTH / 2) * scale, center.y - (BOLT_TOP + BOLT_HEIGHT / 2) * scale + rise)
                scale(scale, scale)
            },
        )
        drawPath(path, colour)
    }

    private fun Color.faded(by: Double): Color = copy(alpha = alpha * by.coerceIn(0.0, 1.0).toFloat())

    private companion object {
        /** How long the looking point takes to fade once a box is found. */
        const val HANDOVER = 0.35

        /** The grid's bolt of `NodeSymbols`, on its 24 unit grid, and its bounds there. */
        val BOLT: Path = PathParser().parsePathString("M13.6,1.8L4.6,13.7h6.3l-1.3,8.5l9.6,-12.4h-6.6Z").toPath()
        const val BOLT_LEFT = 4.6f
        const val BOLT_TOP = 1.8f
        const val BOLT_WIDTH = 14.6f
        const val BOLT_HEIGHT = 20.4f

        /** Where the looking point is on its round: one turn in 2.6 s. */
        fun searchTurn(clock: Double): Double = (clock / 2.6) % 1

        /** How a part of the mark moves from 0 to 1: it slows into place. */
        fun easeOut(x: Double): Double {
            val t = x.coerceIn(0.0, 1.0)
            return 1 - (1 - t).pow(3)
        }

        fun easeInOut(x: Double): Double {
            val t = x.coerceIn(0.0, 1.0)
            return if (t < 0.5) 4 * t * t * t else 1 - (-2 * t + 2).pow(3) / 2
        }
    }
}
