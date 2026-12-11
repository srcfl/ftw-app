package energy.ftw.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.ChartSurface
import energy.ftw.charts.Haptics
import energy.ftw.charts.PlanStripDrawing
import energy.ftw.charts.PlanStripLayout
import energy.ftw.charts.PlanStripOverlay
import energy.ftw.charts.ScrubHaptics
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.SiteModel
import energy.ftw.shared.Haptic
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.PlanPass
import energy.ftw.shared.charts.PlanStrip
import energy.ftw.shared.charts.RingIntent
import energy.ftw.shared.charts.LaneIntent
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The plan on Now: the next twelve hours in one strip, on the ground with
 * no card. A header with the price now, the battery's and the car's lanes,
 * the price from zero with its scale, the hours, and one sentence about
 * what comes next. Its height never depends on what the plan says; the
 * price row takes the height Now gives it ([priceHeight]), so on a tall
 * phone the bars read as a chart.
 *
 * Under the strip, the three figures of one pass (proposal 5, picked by
 * Fredrik on 1 Nov 2026): the battery's run under way or next, until a tap
 * on another run or car window chooses it. The chosen pass is drawn in
 * full colour with the bars under it in its colour.
 *
 * The price in the header opens the price; a tap on a pass chooses it; a
 * tap anywhere else opens the plan. A drag of 4 dp or more reads the
 * quarters one at a time: the quarter under the finger lights, and the
 * header over the strip names its time and price on the right and what the
 * plan does then on the left, where the thumb never covers it (xorath, 10
 * Nov 2026). What sits under the strip holds still. A tick per quarter and
 * a firmer one at now, the cheapest hours' edges and the car's goal. Only
 * the overlay and the header's two ends read the finger, so a drag redraws
 * those and nothing else.
 *
 * In the plan ([opensPlan] null) the strip sits in the page's scroll: it
 * scrubs once the finger moves mostly sideways or rests 0.1 s
 * ([LaneIntent]); up or down scrolls the page, which [holds] keeps still
 * while the strip scrubs.
 */
@Composable
internal fun PlanStripView(
    strip: PlanStrip,
    sentence: String,
    placeholder: Boolean,
    /** "103", the price now in whole öre. Null when there is none. */
    priceNow: String?,
    /** "ÖRE", after a price. */
    unit: String,
    /** The pass a tap chose, by id, so it holds while the plan stands. */
    chosenID: String?,
    onChoose: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** The sentence one clause shorter each, for a width with no room for it in two lines. */
    shorter: List<String> = emptyList(),
    /** The strip before the person's last change, while its plan stands. */
    fade: StripFade? = null,
    /** On Now the strip opens the plan; in the plan it is the plan. */
    opensPlan: (() -> Unit)? = null,
    /** The price over the strip opens the price view. */
    opensPrice: (() -> Unit)? = null,
    /** The sentence stands in for the opening pass's figures. */
    sentenceFirst: Boolean = false,
    /** The battery level's row: none on Now, room for it in the lanes. */
    levelHeight: Double = 0.0,
    /** The price row's height: what Now gives it, or the plan's own. */
    priceHeight: Double = PlanStripLayout.LEAST_PRICE,
    /** Which price the bars are, "SPOT EXCL. VAT", after the kicker. */
    priceLabel: String? = null,
    /** True while a finger scrubs the strip in the plan: the page holds still. */
    holds: ((Boolean) -> Unit)? = null,
    /** The battery's level now, read by the figures alone. */
    site: SiteModel? = null,
) {
    val scrub = remember { ScrubModel() }
    val layout = stripLayout(levelHeight).copy(priceHeight = min(PlanStripLayout.MOST_PRICE, max(PlanStripLayout.LEAST_PRICE, priceHeight)))
    val chosen = strip.passes.firstOrNull { it.id == chosenID } ?: PlanPass.opening(strip.passes)
    val mono = Theme.mono(10.5.sp).copy(letterSpacing = 0.5.sp)
    val figure = Theme.figure(13.sp)
    val view = LocalView.current
    val inScroll = opensPlan == null
    Column(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = false) {}
            .testTag(if (inScroll) "plan.strip" else "now.plan"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The kicker, and the price, which sits over the strip as a link
        // of its own with the header's one chevron: the price opens the
        // price, and the strip under it the plan (xorath, 11 Nov 2026).
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                val label = priceLabel?.let { strip.kicker + " · " + it } ?: strip.kicker
                StripKicker(strip, label, scrub, mono)
            }
            if (priceNow != null) {
                Spacer(Modifier.width(8.dp))
                StripPrice(
                    strip, priceNow, unit, scrub, figure, mono,
                    Modifier
                        .then(if (opensPrice != null) Modifier.clickable(role = Role.Button, onClick = opensPrice) else Modifier)
                        .padding(vertical = 4.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = NodeWords.text("Price now")
                            stateDescription = "$priceNow ${unit.lowercase()}"
                        }
                        .testTag("now.price"),
                )
            }
        }
        val height = layout.height
        Box(
            Modifier
                .fillMaxWidth()
                .height(height.dp)
                .clearAndSetSemantics {
                    contentDescription = PlanGlance.title
                    stateDescription = sentence
                    if (opensPlan != null) {
                        role = Role.Button
                        onClick(NodeWords.text("Opens the plan.")) {
                            opensPlan()
                            true
                        }
                    }
                }
                .stripGesture(strip, layout, scrub, inScroll, opensPlan, holds) { i, landmark ->
                    ScrubHaptics.play(view, scrub) { scrub.move(i, landmark) }
                },
        ) {
            ChartSurface(PlanStripDrawing(strip, layout, chosen), Modifier.fillMaxSize())
            if (fade != null) {
                MovedFade(fade.atMs, fade.fresh, QuarterColumns(fade.old.grid, fade.moved, trailing = layout.gutter)) {
                    ChartSurface(PlanStripDrawing(fade.old, layout, fade.old.passes.firstOrNull { it.id == chosen?.id }), Modifier.fillMaxSize())
                }
            }
            PlanStripOverlay(strip, scrub, layout, Modifier.fillMaxSize())
            PassTargets(strip, layout, chosenID, onChoose)
        }
        StripSentence(
            sentence = sentence,
            shorter = shorter,
            placeholder = placeholder,
            grey = strip.grey,
            pass = if (sentenceFirst) strip.passes.firstOrNull { it.id == chosenID } else chosen,
            site = site,
        )
    }
}

/** The strip's layout at this font scale: mono stops growing at accessibility1. */
@Composable
internal fun stripLayout(levelHeight: Double = 0.0): PlanStripLayout {
    val scale = LocalDensity.current.fontScale
    return PlanStripLayout(axis = min(10.0 * scale, 15.0), levelHeight = levelHeight)
}

/**
 * The strip's touches: a tap on its drawing opens the plan on Now; a move
 * of 4 dp scrubs there. In the plan's scroll a touch scrubs once it moves
 * mostly sideways or rests 0.1 s; up or down is the page's, which then
 * takes the touch.
 */
private fun Modifier.stripGesture(
    strip: PlanStrip,
    layout: PlanStripLayout,
    scrub: ScrubModel,
    inScroll: Boolean,
    opensPlan: (() -> Unit)?,
    holds: ((Boolean) -> Unit)?,
    move: (Int, Boolean) -> Unit,
): Modifier = pointerInput(strip, layout, inScroll) {
    val d = density.toDouble()
    fun follow(x: Float) {
        val w = layout.plotWidth(size.width / d)
        if (w <= 0) return
        val at = min(max(x / d, 0.0), w - 0.5)
        val i = strip.grid.index(atX = at, width = w) ?: return
        if (i == scrub.index) return
        move(i, strip.landmarks.contains(i))
    }
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = CGPoint(down.position.x / d, down.position.y / d)
        val startMs = down.uptimeMillis
        var scrubbing = false
        var moved = false
        var lastX = down.position.x
        while (true) {
            // In the plan, a finger that rests 0.1 s on the strip scrubs.
            val waitMs = if (inScroll && !scrubbing) RingIntent.HOLD_MS.toLong() - (currentEventUptime() - startMs) else Long.MAX_VALUE
            val e = if (waitMs == Long.MAX_VALUE) awaitPointerEvent() else withTimeoutOrNull(max(1L, waitMs)) { awaitPointerEvent() }
            if (e == null) {
                scrubbing = true
                holds?.invoke(true)
                follow(lastX)
                continue
            }
            val c = e.changes.firstOrNull { it.id == down.id } ?: break
            if (!c.pressed) {
                // A tap the pass targets did not take opens the plan.
                if (!scrubbing && !moved && !c.isConsumed && opensPlan != null) opensPlan()
                break
            }
            lastX = c.position.x
            if (!scrubbing) {
                // The page, or a pass, took it.
                if (c.isConsumed) break
                if (inScroll) {
                    val now = CGPoint(c.position.x / d, c.position.y / d)
                    when (LaneIntent.decide(start, now, heldMs = (c.uptimeMillis - startMs).toDouble())) {
                        RingIntent.Decision.SCRUB -> {
                            scrubbing = true
                            holds?.invoke(true)
                        }
                        // Up or down is the page's.
                        RingIntent.Decision.PASS -> break
                        null -> {}
                    }
                } else if (abs(c.position.x - down.position.x) >= 4 * d || abs(c.position.y - down.position.y) >= 4 * d) {
                    moved = true
                    scrubbing = true
                }
            }
            if (scrubbing) {
                c.consume()
                follow(c.position.x)
            }
        }
        if (scrubbing) holds?.invoke(false)
        scrub.lift()
    }
}

/** The uptime of the gesture's latest event, as the events carry it. */
private fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.currentEventUptime(): Long = currentEvent.changes.firstOrNull()?.uptimeMillis ?: 0L

/**
 * The header's price: now, `156 ÖRE NOW`, and under a finger the
 * quarter's, `10:00 · 87 ÖRE`, in whole öre as the quarter's line says it.
 * It swaps in place with the quarter, with no animation.
 */
@Composable
private fun StripPrice(strip: PlanStrip, now: String, unit: String, model: ScrubModel, figure: TextStyle, mono: TextStyle, modifier: Modifier = Modifier) {
    val quarter = model.index?.let { strip.quarters.getOrNull(it) }
    val ink = Theme.ink
    val ink2 = Theme.ink2
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val text = buildAnnotatedString {
            if (quarter != null) {
                withStyle(mono.toSpanStyle().copy(color = ink2)) { append("${quarter.time} · ") }
                withStyle(figure.toSpanStyle().copy(color = ink)) { append(AppWords.decimal(quarter.price ?: "—")) }
                withStyle(mono.toSpanStyle().copy(color = ink2)) { append(" $unit") }
            } else {
                withStyle(figure.toSpanStyle().copy(color = ink)) { append(AppWords.decimal(now)) }
                withStyle(mono.toSpanStyle().copy(color = ink2)) { append(" $unit ${PlanGlance.nowWord}") }
            }
        }
        Text(text, maxLines = 1, overflow = TextOverflow.Clip)
        // It stays under a finger, so the header never moves.
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(12.dp))
    }
}

/**
 * The kicker, or under a finger what the plan does in its quarter, in the
 * same place over the strip. The kicker keeps its room, so the header
 * never changes its layout under the finger.
 */
@Composable
private fun StripKicker(strip: PlanStrip, label: String, model: ScrubModel, mono: TextStyle) {
    val doing = model.index?.let { strip.quarters.getOrNull(it)?.doing }
    Box {
        Text(label, style = mono, color = Theme.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(if (doing == null) 1f else 0f))
        if (doing != null) Text(doing.uppercase(), style = mono, color = Theme.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A tap target over each pass on the strip's lanes, as wide as its run and
 * at least 28 dp, from just above the battery's lane to the top of the
 * bars. Where a battery run and a car window share the same minutes, each
 * takes its own lane's half. A tap chooses the pass; TalkBack reads each as
 * a button that says the pass.
 */
@Composable
private fun PassTargets(strip: PlanStrip, layout: PlanStripLayout, chosenID: String?, onChoose: (String) -> Unit) {
    if (strip.passes.isEmpty()) return
    val view = LocalView.current
    val choose by rememberUpdatedState(onChoose)
    val chosen = strip.passes.firstOrNull { it.id == chosenID } ?: PlanPass.opening(strip.passes)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = layout.plotWidth(maxWidth.value.toDouble())
        for (pass in strip.passes) {
            val x0 = strip.grid.x(atMs = strip.grid.startMs(pass.first), width = width)
            val x1 = strip.grid.x(atMs = strip.grid.endMs(pass.last), width = width)
            val w = max(28.0, x1 - x0)
            val x = min(max(0.0, (x0 + x1) / 2 - w / 2), max(0.0, width - w))
            val shared = strip.passes.any { it.isBattery != pass.isBattery && it.first <= pass.last && it.last >= pass.first }
            val split = PlanStripLayout.CAR_Y - 2
            val top = 0.0
            val bottom = PlanStripLayout.LANES_BOTTOM
            val y0 = if (shared && !pass.isBattery) split else top
            val y1 = if (shared && pass.isBattery) split else bottom
            Box(
                Modifier
                    .offset(x.dp, y0.dp)
                    .size(w.dp, (y1 - y0).dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                        Haptics.play(view, Haptic.step(chosen?.id, pass.id))
                        choose(pass.id)
                    }
                    .semantics {
                        contentDescription = pass.spoken
                        selected = pass.id == chosen?.id
                    },
            )
        }
    }
}

/**
 * Under the strip: the chosen pass's figures, or with no pass the next
 * thing the box will do in two reserved lines. When the sentence needs a
 * third line at this width, it drops its later clauses rather than end in
 * "…". It holds still under a finger; the quarter's words are over the
 * strip.
 */
@Composable
private fun StripSentence(sentence: String, shorter: List<String>, placeholder: Boolean, grey: Boolean, pass: PlanPass?, site: SiteModel?) {
    if (pass != null && !placeholder) {
        LevelNowFigures(pass, grey, site)
        return
    }
    val style = MaterialTheme.typography.bodyMedium
    val scale = LocalDensity.current.fontScale
    val color = if (grey) Theme.ink3 else Theme.ink2
    if (scale >= ACCESSIBILITY) {
        Text(sentence, style = style, color = color)
        return
    }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val form = remember(sentence, shorter, width, style) {
            (listOf(sentence) + shorter).firstOrNull { measurer.measure(it, style, constraints = Constraints(maxWidth = width)).lineCount <= 2 } ?: (shorter.lastOrNull() ?: sentence)
        }
        AnimatedContent(form, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) }, label = "sentence") { shown ->
            if (placeholder) {
                // The shape of the sentence while the box answers.
                Text(shown, style = style, color = Theme.ink3.copy(alpha = 0f), minLines = 2, maxLines = 2, modifier = Modifier.background(Theme.ink3.copy(alpha = 0.18f), RoundedCornerShape(4.dp)))
            } else {
                Text(shown, style = style, color = color, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The strip's shape at its least, with no words: Now and the plan both
 * measure it to place the strip (`StripPlace`). The header's line, the
 * drawing with a 20 dp price row, and the sentence's two lines or a
 * pass's three figures, whichever stands taller.
 */
@Composable
internal fun PlanStripShape(levelHeight: Double = 0.0) {
    val layout = stripLayout(levelHeight)
    Column(Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // The header as the strip lays it out: the kicker, and the price's
        // line with its padding and chevron.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(" ", style = Theme.mono(10.5.sp))
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    buildAnnotatedString {
                        withStyle(Theme.figure(13.sp).toSpanStyle()) { append("0") }
                        withStyle(Theme.mono(10.5.sp).toSpanStyle()) { append(" ") }
                    },
                    maxLines = 1,
                )
                Spacer(Modifier.size(12.dp))
            }
        }
        Spacer(Modifier.fillMaxWidth().height(layout.height.dp))
        // The sentence's two lines, or a pass's figures where they stand
        // taller, so neither is ever cut.
        Box {
            Text(" ", style = MaterialTheme.typography.bodyMedium, minLines = 2, maxLines = 2)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(" ", style = Theme.mono())
                Text(" ", style = Theme.figure(21.sp))
                Text(" ", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** About iOS's first accessibility size. */
private const val ACCESSIBILITY = 1.6f
