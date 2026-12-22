package energy.ftw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.ChartContext
import energy.ftw.charts.ChartDrawing
import energy.ftw.charts.ChartFrame
import energy.ftw.charts.ChartSurface
import energy.ftw.charts.ChartText
import energy.ftw.charts.HapticOn
import energy.ftw.charts.LabelAnchor
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.ScrubOverlay
import energy.ftw.charts.ScrubTrack
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Savings
import energy.ftw.kit.format.SavingsChart
import energy.ftw.kit.format.SavingsGlance
import energy.ftw.kit.state.HomeModels
import energy.ftw.shared.Haptic
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.YMap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight.Companion.SemiBold
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What the home saved, as the box counted it: the money saved against a
 * home with no solar and no battery as the hero, a bar per day, and Day ·
 * Week · Month in the thumb's reach. A finger on a bar gives the hero that
 * day, and the two lines over the chart what it cost. One screen, no
 * cards. Every figure is the box's; the app adds nothing up. It opens on
 * the last answer, dated, and asks the box only when the quarter hour has
 * moved on. The twin of appleApp/FTW/UI/SavingsView.swift.
 */
@Composable
internal fun SavingsView(home: HomeModels) {
    val context = LocalContext.current
    val scrub = remember { ScrubModel() }
    var period by remember {
        mutableStateOf(
            Launch.current?.savingsPeriod
                ?: Savings.Period.entries.firstOrNull { it.raw == PreferencesDefaults.of(context).string(PERIOD_KEY) }
                ?: Savings.Period.DAY,
        )
    }
    DisposableEffect(home) {
        home.savings.activate(month = true)
        LaunchClock.mark(LaunchClock.FIRST_CONTENT)
        onDispose { home.savings.deactivate(month = true) }
    }
    val savings = home.savings
    val answer = if (period == Savings.Period.MONTH) savings.month else savings.week
    val glance = SavingsGlance.make(period, answer, savings.problem, nowMs = home.site.minuteMs, currency = home.prices.currency)
    val large = LocalDensity.current.fontScale > 1.5f
    val hidden = glance.placeholder
    Box(Modifier.fillMaxSize().background(Theme.ground)) {
        // The accessibility sizes scroll; every other size is one fixed page.
        val page = if (large) Modifier.fillMaxWidth().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
        Column(page.widthIn(max = 640.dp).padding(top = 8.dp).align(Alignment.TopCenter)) {
            SavingsHero(glance, scrub, Modifier.padding(horizontal = 20.dp).redacted(hidden))
            // Over the chart, where a thumb on it never covers the words (xorath, 10 Nov 2026).
            SavingsReadout(glance, scrub, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).redacted(hidden))
            Box(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)
                    .then(if (large) Modifier.height(220.dp) else Modifier.weight(1f).heightIn(min = 170.dp, max = 340.dp)),
            ) {
                SavingsBarsChart(glance.chart, scrub, Modifier.fillMaxSize().redacted(hidden))
            }
            HapticOn(period, Haptic.SELECTION)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp).testTag("savings.period")) {
                for ((i, p) in Savings.Period.entries.withIndex()) {
                    SegmentedButton(
                        selected = period == p,
                        onClick = {
                            period = p
                            PreferencesDefaults.of(context).set(PERIOD_KEY, p.raw)
                            scrub.lift()
                        },
                        shape = SegmentedButtonDefaults.itemShape(i, Savings.Period.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Theme.raised, activeContentColor = Theme.ink, activeBorderColor = Theme.hairline,
                            inactiveContainerColor = Theme.ground, inactiveContentColor = Theme.ink2, inactiveBorderColor = Theme.hairline,
                        ),
                        icon = {},
                        label = { Text(p.label, style = Type.subheadline) },
                    )
                }
            }
            // The foot's room, held so the picker stays over it.
            if (!large) Spacer(Modifier.height(48.dp))
            if (large) SavingsFoot(glance.footer, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp))
        }
        // At the foot of the fixed page; what is left sits between it and the picker.
        if (!large) SavingsFoot(glance.footer, Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
    }
}

private const val PERIOD_KEY = "ftw.savings.period"

/**
 * "18,40 kr", and under it "Saved yesterday". Under a finger it gives way
 * to that day. "PARTIAL" sits beside the words when the box had prices for
 * less of the time than counts as whole.
 */
@Composable
private fun SavingsHero(glance: SavingsGlance, scrub: ScrubModel, modifier: Modifier = Modifier) {
    val r = scrub.index?.let { glance.chart.readings.getOrNull(it) } ?: glance.reading
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("savings.hero"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(r.figure, style = Theme.figure(60.sp).copy(letterSpacing = (-1).sp), color = if (r.known) Theme.ink else Theme.ink3, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            Text(r.unit, style = Type.title3.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium), color = Theme.ink2, maxLines = 1, modifier = Modifier.padding(bottom = 10.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.word, style = Type.headline, color = Theme.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            r.kicker?.let {
                Spacer(Modifier.width(8.dp))
                Text(it, style = Theme.mono(11.sp, FontWeight.SemiBold).copy(letterSpacing = 0.5.sp), color = Theme.ink2)
            }
        }
    }
}

/** Two reserved lines over the chart: what the period cost against a home with no solar or battery, and what was bought and sold. The page never moves. */
@Composable
private fun SavingsReadout(glance: SavingsGlance, scrub: ScrubModel, modifier: Modifier = Modifier) {
    val r = scrub.index?.let { glance.chart.readings.getOrNull(it) } ?: glance.reading
    val reserved = when {
        LocalDensity.current.fontScale > 1.5f -> 6
        LocalDensity.current.fontScale > 1.3f -> 4
        else -> 2
    }
    Text(
        r.lines.joinToString("\n"),
        style = Type.subheadline,
        color = Theme.ink2,
        minLines = reserved,
        maxLines = reserved,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().testTag("savings.readout"),
    )
}

/** The surface and the finger's layer on the same frame. Mono labels are sized with the text and stop growing at the most the mono layer grows. */
@Composable
private fun SavingsBarsChart(chart: SavingsChart, scrub: ScrubModel, modifier: Modifier = Modifier) {
    val fontScale = LocalDensity.current.fontScale
    val axis = ChartText.size(10.0, fontScale)
    val tag = ChartText.size(11.0, fontScale)
    val frame = SavingsBarsDrawing.frame(axis, tag)
    Box(modifier.semantics { contentDescription = L("Savings by day") }.testTag("savings.chart")) {
        ChartSurface(remember(chart, frame, axis) { SavingsBarsDrawing(chart, frame, axis) }, Modifier.fillMaxSize())
        if (!chart.isEmpty) {
            ScrubOverlay(
                ScrubTrack(
                    grid = chart.grid, domain = chart.domain, values = chart.values, tags = chart.tags, landmarks = chart.landmarks,
                    bars = true, barShare = SavingsBarsDrawing.share(chart.count), barRadius = SavingsBarsDrawing.RADIUS,
                ),
                frame, scrub, Modifier.fillMaxSize(), tagSize = tag,
                spanTag = { r -> AppWords.format("%@ DAYS", r.count().toString()) },
            )
        }
    }
}

/**
 * A bar per day in ink: a saving above zero, a day that cost more below
 * it. Today has no bar until it is over. A day the box priced only in part
 * is fainter; a day it had no price for is a dotted stub on zero. In the
 * Day view the day stands in full ink and the week behind it dims. The top
 * of the scale sits in the right gutter, the days under the plot.
 */
@Immutable
internal data class SavingsBarsDrawing(val chart: SavingsChart, val frame: ChartFrame, val axis: Double = 10.0) : ChartDrawing {
    override fun DrawScope.draw(chart: ChartContext) {
        val c = this@SavingsBarsDrawing.chart
        val size = chart.size(this)
        val plot = frame.plot(size)
        val px = chart.px
        fun snap(v: Double) = floor(v / px + 0.5) * px
        val map = YMap(c.domain, plot.height)
        val base = plot.minY + snap(map.baseline)
        val grid = c.grid
        val share = share(c.count)
        val p = chart.palette

        // The top of the scale, and the bottom when a day cost more: a dotted rule and its figure in the gutter.
        for ((y, text) in listOf(plot.minY to c.top, plot.maxY to (c.bottom ?: ""))) {
            if (text.isEmpty()) continue
            drawLine(p.ink.copy(alpha = 0.25f), chart.at(plot.minX, snap(y) + px / 2), chart.at(plot.maxX, snap(y) + px / 2), strokeWidth = 1f, pathEffect = chart.dotted.pathEffect)
            chart.draw(this, chart.label(text, axis), plot.maxX + 4, y, LabelAnchor.LEADING)
        }
        drawLine(p.ink.copy(alpha = 0.35f), chart.at(plot.minX, base + px / 2), chart.at(plot.maxX, base + px / 2), strokeWidth = 1f)

        for (i in 0 until c.count) {
            val a0 = snap(plot.minX + grid.x(atMs = grid.startMs(i), width = plot.width))
            val b0 = snap(plot.minX + grid.x(atMs = grid.endMs(i), width = plot.width)) - px
            val inset = snap((b0 - a0) * (1 - share) / 2)
            val a = a0 + inset
            val b = b0 - inset
            // Today has no bar until it is over.
            if (i == c.today) continue
            val v = c.values[i]
            if (v == null) {
                // The box had no price: it confirms no money that day.
                drawLine(p.ink.copy(alpha = 0.5f), chart.at(a, base - px), chart.at(b, base - px), strokeWidth = 2f, pathEffect = chart.dotted.pathEffect)
                continue
            }
            val y = plot.minY + snap(map.y(v))
            val rect = CGRect(a, min(y, base), max(px, b - a), max(px, abs(y - base)))
            val r = min(min(RADIUS, rect.width / 2), rect.height)
            val alpha = c.focus?.let { if (i == it) 1f else 0.2f } ?: if (i in c.partial) 0.3f else 0.55f
            val cr = CornerRadius(chart.f(r))
            val rr = RoundRect(
                chart.f(rect.minX), chart.f(rect.minY), chart.f(rect.maxX), chart.f(rect.maxY),
                topLeftCornerRadius = if (v >= 0) cr else CornerRadius.Zero, topRightCornerRadius = if (v >= 0) cr else CornerRadius.Zero,
                bottomRightCornerRadius = if (v >= 0) CornerRadius.Zero else cr, bottomLeftCornerRadius = if (v >= 0) CornerRadius.Zero else cr,
            )
            drawPath(Path().apply { addRoundRect(rr) }, p.ink.copy(alpha = alpha))
        }

        // TODAY first, then each day that has room.
        val taken = ArrayList<ClosedFloatingPointRange<Double>>()
        for (label in c.labels.sortedByDescending { it.first }) {
            val text = chart.label(label.text, axis, if (label.first) SemiBold else FontWeight.Normal, if (label.first) p.ink2 else p.ink3)
            val w = chart.width(text)
            val x = plot.minX + grid.midX(label.index, width = plot.width)
            val left = min(max(plot.minX, x - w / 2), max(plot.minX, plot.maxX - w))
            val span = (left - 4)..(left + w + 4)
            if (taken.any { it.start <= span.endInclusive && span.start <= it.endInclusive }) continue
            taken.add(span)
            chart.draw(this, text, left, size.height, LabelAnchor.BOTTOM_LEADING)
        }
    }

    companion object {
        /** Rounded away from zero: never angular. */
        const val RADIUS: Double = 3.0

        /** A week's bars stand apart with air between them; a month's are narrower and fill more of their day. */
        fun share(count: Int): Double = if (count <= 7) 0.56 else 0.7

        fun frame(axis: Double, tag: Double): ChartFrame = ChartFrame(top = tag * 1.35 + 8, bottom = 8 + axis * 1.35, trailing = axis * 4.4)
    }
}

/** `AS OF 14:32`, or `SAVED ON THIS PHONE · AS OF TUE 23:10`. */
@Composable
private fun SavingsFoot(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Theme.mono(10.sp).copy(letterSpacing = 0.5.sp), color = Theme.ink3, maxLines = 2, modifier = modifier.testTag("savings.footer"))
}
