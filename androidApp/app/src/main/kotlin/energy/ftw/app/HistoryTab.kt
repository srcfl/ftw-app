package energy.ftw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.HomeBar
import energy.ftw.app.now.NodeSymbols
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.Theme
import energy.ftw.charts.TraceLook
import energy.ftw.kit.format.HistorySpan
import energy.ftw.kit.format.SavingsGlance
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.CarEnergyModel
import energy.ftw.kit.state.DayWords
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.HistoryModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.NowFlow
import energy.ftw.kit.state.PeriodEnergyModel
import energy.ftw.kit.state.PeriodRow
import energy.ftw.app.now.NodeLook
import energy.ftw.shared.PriceDay
import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * History, the third tab: what the home did, as the box recorded it. A
 * header picks Today, the last seven days or a calendar month (HannesB,
 * 21 Nov 2026; Fredrik chose these three first). What it saved first, as
 * the savings view's hero; then a row per node with the period's energy in
 * its own words, each a door into that node's day. Today draws the day's
 * line from the five-minute tiles the node views draw; Week and Month a bar
 * per day from the box's daily ledger. Dated, never live: the foot says
 * where the figures end. Nothing here asks the box on a timer. The twin of
 * appleApp/FTW/UI/HistoryTab.swift.
 */
@Composable
internal fun HistoryTabView(app: AppModel, home: HomeModels, open: (HomeRoute) -> Unit) {
    val context = LocalContext.current
    val periods = home.nodes.periods
    val hasCharger = home.loadpoints.points.isNotEmpty()
    // The last choice on this phone; the launch's `historySpan` and
    // `monthsBack` open elsewhere, for pictures.
    LaunchedEffect(periods) {
        val launch = Launch.current
        periods.span = launch?.historySpan ?: HistorySpan.of(PreferencesDefaults.of(context).string(SPAN_KEY)) ?: HistorySpan.TODAY
        repeat(launch?.monthsBack ?: 0) { periods.step(-1) }
    }
    DisposableEffect(home) {
        home.nodes.history.activate()
        home.savings.activate()
        home.prices.activate()
        periods.activate()
        LaunchClock.mark(LaunchClock.FIRST_CONTENT)
        onDispose {
            home.nodes.history.deactivate()
            home.savings.deactivate()
            home.prices.deactivate()
            periods.deactivate()
        }
    }
    // The car's ledger, once the box has said the home has a charger: the
    // chargers can arrive after the tab appears.
    DisposableEffect(hasCharger) {
        periods.withCar = hasCharger
        if (hasCharger) home.nodes.carEnergy.activate()
        onDispose { if (hasCharger) home.nodes.carEnergy.deactivate() }
    }
    // The month so far's savings, while Month shows this month.
    val month = periods.span == HistorySpan.MONTH
    DisposableEffect(month) {
        if (month) home.savings.activate(month = true)
        onDispose { if (month) home.savings.deactivate(month = true) }
    }
    Column(Modifier.fillMaxSize().background(Theme.ground)) {
        HomeBar(app, home, energy.ftw.kit.state.HomeTab.HISTORY.title)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 640.dp),
        ) {
            SpanPicker(periods) { span ->
                periods.span = span
                PreferencesDefaults.of(context).set(SPAN_KEY, span.raw)
            }
            Spacer(Modifier.height(20.dp))
            HistorySavings(home, open)
            Spacer(Modifier.height(20.dp))
            PeriodHeader(periods, home.site.minuteMs)
            if (periods.span == HistorySpan.TODAY) {
                DayRows(home, open)
                DayFoot(home.nodes.history, home.site.minuteMs, Modifier.padding(top = 10.dp))
            } else {
                PeriodRowsView(home, open)
                PeriodFoot(periods, home.site.minuteMs, Modifier.padding(top = 10.dp))
            }
        }
    }
}

private const val SPAN_KEY = "ftw.history.span"

/** Today · Week · Month, in the thumb's reach over everything it changes. */
@Composable
private fun SpanPicker(periods: PeriodEnergyModel, choose: (HistorySpan) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("history.span")) {
        for ((i, span) in HistorySpan.entries.withIndex()) {
            SegmentedButton(
                selected = periods.span == span,
                onClick = { choose(span) },
                shape = SegmentedButtonDefaults.itemShape(i, HistorySpan.entries.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = Theme.raised, activeContentColor = Theme.ink, activeBorderColor = Theme.hairline,
                    inactiveContainerColor = Theme.ground, inactiveContentColor = Theme.ink2, inactiveBorderColor = Theme.hairline,
                ),
                icon = {},
                label = { Text(span.label, style = Type.subheadline) },
            )
        }
    }
}

/**
 * Over the rows: what they tell. "TODAY", "15–21 NOV · SO FAR", or the
 * month with the arrows that step it, as a calendar's month header does:
 * back no further than the box serves, on no further than this month. One
 * height for all three, so the rows never move when the span does.
 */
@Composable
private fun PeriodHeader(periods: PeriodEnergyModel, nowMs: Double) {
    val title = periods.period(nowMs)?.title(nowMs, periods.zone) ?: L("Today")
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Kicker(title, Modifier.weight(1f).semantics { heading() })
        if (periods.span == HistorySpan.MONTH) {
            val steps = periods.steps
            StepButton(Symbol.BACK, L("Previous month"), steps.back, "history.month.back") { periods.step(-1) }
            StepButton(Symbol.CHEVRON, L("Next month"), steps.forward, "history.month.forward") { periods.step(1) }
        }
    }
}

@Composable
private fun StepButton(symbol: Symbol, label: String, enabled: Boolean, id: String, action: () -> Unit) {
    Box(
        Modifier.size(width = 44.dp, height = 36.dp).clickable(enabled = enabled, onClick = action).semantics { contentDescription = label }.testTag(id),
        contentAlignment = Alignment.Center,
    ) {
        Icon(symbol.vector, contentDescription = null, tint = if (enabled) Theme.ink else Theme.ink3.copy(alpha = 0.5f), modifier = Modifier.size(17.dp))
    }
}

/**
 * "18,40 kr", "Saved yesterday", into the savings view. A day's saving is
 * said once the day is over; Week says the last seven days and Month the
 * month so far, as the savings view does.
 */
@Composable
private fun HistorySavings(home: HomeModels, open: (HomeRoute) -> Unit) {
    val periods = home.nodes.periods
    val glance = SavingsGlance.history(
        periods.span, month = periods.shownMonth, current = periods.currentMonth, week = home.savings.week, monthSoFar = home.savings.month,
        problem = home.savings.problem, nowMs = home.site.minuteMs, currency = home.prices.currency,
    )
    val r = glance.reading
    val shape = glance.placeholder
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { open(HomeRoute.Savings) }
            .semantics(mergeDescendants = true) { if (shape) stateDescription = L("Not read yet") }
            .testTag("history.savings"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    r.figure,
                    style = Theme.figure(44.sp).copy(letterSpacing = (-1).sp),
                    color = if (r.known) Theme.ink else Theme.ink3,
                    maxLines = 1,
                    modifier = Modifier.redacted(shape),
                )
                Spacer(Modifier.width(6.dp))
                Text(r.unit, style = Type.title3.copy(fontWeight = FontWeight.Medium), color = Theme.ink2, maxLines = 1, modifier = Modifier.padding(bottom = 7.dp))
            }
            Text(r.word, style = Type.headline, color = Theme.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.redacted(shape))
            // `AS OF 14:32`, or saved on this phone: the figure is the box's last word, dated.
            Text(
                glance.footer.ifEmpty { " " },
                style = Theme.mono().copy(letterSpacing = 0.5.sp),
                color = Theme.ink3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(13.dp))
    }
}

/** The shape of what will come, while nothing is known: a quiet bar in place of the words, as `.redacted(reason: .placeholder)`. */
internal fun Modifier.redacted(on: Boolean): Modifier = if (!on) {
    this
} else {
    this.drawWithContent { drawRoundRect(Color.Gray.copy(alpha = 0.22f), cornerRadius = CornerRadius(4.dp.toPx())) }
}

/**
 * A row per node of the home, in the order a day is told: what the sun
 * made, what the home used, what the battery charged and discharged,
 * what the grid bought and sold, what the car took.
 */
@Composable
private fun DayRows(home: HomeModels, open: (HomeRoute) -> Unit) {
    val site = home.site
    val nodes = NowFlow.nodes(site.session.fields, hasCar = home.loadpoints.points.isNotEmpty(), known = site.kept?.nodes ?: emptyList())
    if (home.nodes.history.available) {
        DayList(ORDER.filter { it in nodes }, home, open)
    } else {
        // A box that keeps no history can still serve prices: the market's
        // day is not the home's record.
        Column {
            Hint(L("Your box keeps no history."), Modifier.padding(vertical = 12.dp))
            if (home.prices.available) {
                RowDivider()
                PriceDayLink(home, open)
                DayAxis(Modifier.padding(start = INDENT))
            }
        }
    }
}

private val ORDER = listOf(EnergyNode.SOLAR, EnergyNode.HOME, EnergyNode.BATTERY, EnergyNode.GRID, EnergyNode.CAR)
private val INDENT = 40.dp

@Composable
private fun RowDivider() {
    HorizontalDivider(Modifier.padding(start = INDENT), thickness = 1.dp, color = Theme.hairline)
}

@Composable
private fun DayList(nodes: List<EnergyNode>, home: HomeModels, open: (HomeRoute) -> Unit) {
    val history = home.nodes.history
    val midnight = history.midnightMs
    val now = home.site.minuteMs
    Column {
        for ((i, node) in nodes.withIndex()) {
            if (i > 0) RowDivider()
            DayRow(dayOf(node, history, home.nodes.carEnergy, midnight, now), Modifier.clickable { open(HomeRoute.Day(node)) }.testTag("history.node.${node.raw}"))
        }
        // What the day cost, last: the nodes tell what the home did, the
        // price what it did it at.
        if (home.prices.available) {
            RowDivider()
            PriceDayLink(home, open)
        }
        DayAxis(Modifier.padding(start = INDENT))
    }
}

/** One row's values: the box said, or the row holds its shape. */
private data class Day(
    val node: EnergyNode,
    val line: String,
    val note: String?,
    val known: Boolean,
    val spark: Spark,
    /** How far the day has got, 0 to 1. */
    val elapsed: Double,
    /** A week's or a month's row: it opens the node's view on today. */
    val period: Boolean = false,
) {
    companion object {
        fun waiting(node: EnergyNode) = Day(node, DayWords.shape(node), null, known = false, spark = Spark.None, elapsed = 0.0)
    }
}

private sealed interface Spark {
    data object None : Spark

    /** Five-minute means at their place in the day; null is a hole the box has no record for. */
    data class Line(val points: List<Pair<Double, Double>?>) : Spark

    /** The car's hours from the box's energy ledger: where, how wide, how much. */
    data class Bars(val bars: List<Triple<Double, Double, Double>>) : Spark

    /** A bar per day of a week or a month, from the box's daily ledger, on a scale of [topWh]. */
    data class Days(val days: List<PeriodRow.Bar>, val topWh: Double) : Spark
}

/**
 * One row's values, made once per change of tiles or minute. A row is
 * known once something since midnight is: until then it holds its shape,
 * redacted, and a tile on its way never counts as missing, so a day the
 * phone has not been told yet never reads as zero.
 */
private fun dayOf(node: EnergyNode, history: HistoryModel, car: CarEnergyModel, midnight: Double, nowMs: Double): Day {
    val elapsed = min(1.0, max(0.0, (nowMs - midnight) / 86_400_000))
    if (node == EnergyNode.CAR) {
        if (!car.loaded) return car.problem?.let { Day(node, it, null, true, Spark.None, elapsed) } ?: Day.waiting(node)
        val hours = car.hours.filter { it.startMs + it.lenMs > midnight }
        val bars = hours.map { Triple((it.startMs - midnight) / 86_400_000, it.lenMs / 86_400_000, it.wh) }
        return Day(node, DayWords.car(wh = car.wh(sinceMs = midnight)), null, true, Spark.Bars(bars), elapsed)
    }
    // Nothing told since midnight: the box has not been asked, or its
    // answer is on its way.
    val e = history.today(node) ?: return history.problem?.let { Day(node, it, null, true, Spark.None, elapsed) } ?: Day.waiting(node)
    val samples = history.samples(node, fromMs = midnight)
    val line = samples.map { s -> s.watts?.let { ((s.startMs - midnight) / 86_400_000) to it } }
    return Day(node, DayWords.line(node, e), DayWords.missing(e), true, Spark.Line(line), elapsed)
}

/**
 * One node's day: its name in its colour, what it did in words, and the
 * day so far drawn small on the right, midnight to midnight, so the line
 * ends where the day has got to.
 */
@Composable
private fun DayRow(day: Day, modifier: Modifier = Modifier) {
    val color = NodeChartLook.color(day.node)
    val look = NodeChartLook.look(day.node)
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = day.node.title
                stateDescription = if (day.known) listOfNotNull(day.line, day.note).joinToString(", ") else L("Not read yet")
            },
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(INDENT - 12.dp).height(24.dp), contentAlignment = Alignment.Center) {
            Icon(NodeSymbols.of(NodeLook.symbol(day.node)), contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(day.node.title, style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink, modifier = Modifier.weight(1f))
                Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(13.dp))
            }
            Text(day.line, style = Type.subheadline, color = Theme.ink2, maxLines = 2, modifier = Modifier.redacted(!day.known))
            day.note?.let { Text(it, style = Type.footnote, color = Theme.ink3) }
            val dark = Theme.dark
            val ink = Theme.ink
            val ink3 = Theme.ink3
            Canvas(Modifier.fillMaxWidth().height(30.dp).padding(top = 4.dp)) {
                drawSpark(day.node, day.spark, day.elapsed, look, ink, ink3, dark)
            }
        }
    }
}

/**
 * The day so far, small: a hairline from midnight to midnight, and the
 * node's power on it in its colour, the battery's discharging and the
 * grid's selling under the line. No glow: history is never live.
 */
private fun DrawScope.drawSpark(node: EnergyNode, spark: Spark, elapsed: Double, look: TraceLook, ink: Color, ink3: Color, dark: Boolean) {
    val twoWay = node == EnergyNode.BATTERY || node == EnergyNode.GRID
    val w = size.width
    val h = size.height
    val one = 1.dp.toPx()
    val base = if (twoWay) h / 2 else h - one
    drawLine(ink.copy(alpha = if (dark) 0.16f else 0.12f), Offset(0f, base), Offset(w, base), strokeWidth = one)
    if (spark !is Spark.Days) {
        for (q in 1..3) {
            val x = w * q / 4
            drawLine(ink.copy(alpha = if (dark) 0.08f else 0.06f), Offset(x, 0f), Offset(x, h), strokeWidth = one, pathEffect = PathEffect.dashPathEffect(floatArrayOf(one, 3 * one)))
        }
    }
    when (spark) {
        Spark.None -> Unit
        is Spark.Days -> drawDays(spark.days, spark.topWh, base, twoWay, look, ink, ink3, dark)
        is Spark.Bars -> {
            val top = max(1_000.0, spark.bars.maxOfOrNull { it.third } ?: 0.0)
            for ((at, width, wh) in spark.bars) {
                if (wh <= 0) continue
                val bh = max(1.5f * one, ((h - 2 * one) * wh / top).toFloat())
                val left = (at * w).toFloat() + 0.5f * one
                drawRoundRect(look.up.copy(alpha = 0.85f), Offset(left, base - bh), Size(max(one, (width * w).toFloat() - one), bh), CornerRadius(one))
            }
        }
        is Spark.Line -> {
            val top = max(200.0, spark.points.mapNotNull { it?.second?.let(::abs) }.maxOrNull() ?: 0.0)
            val reach = if (twoWay) h / 2 - one else h - 2 * one
            fun y(watts: Double): Float = base - (watts / top).toFloat() * reach
            val line = Path()
            val body = Path()
            var open = false
            var firstX = 0f
            var lastX = 0f
            fun close() {
                if (!open) return
                body.lineTo(lastX, base)
                body.lineTo(firstX, base)
                body.close()
                open = false
            }
            for (p in spark.points) {
                if (p == null) {
                    close()
                    continue
                }
                val x = (p.first * w).toFloat()
                val yy = y(p.second)
                if (open) {
                    line.lineTo(x, yy)
                    body.lineTo(x, yy)
                } else {
                    line.moveTo(x, yy)
                    body.moveTo(x, base)
                    body.lineTo(x, yy)
                    firstX = x
                    open = true
                }
                lastX = x
            }
            close()
            for ((side, color) in listOf(Rect(0f, 0f, w, base) to look.up, Rect(0f, base, w, h) to look.down)) {
                clipRect(side.left, side.top, side.right, side.bottom) {
                    drawPath(body, color.copy(alpha = if (dark) 0.22f else 0.14f))
                    drawPath(line, color, style = Stroke(width = 1.5f * one, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
    // Where the day has got to.
    if (elapsed > 0 && elapsed < 1) {
        val x = (elapsed * w).toFloat()
        drawLine(ink3, Offset(x, base - 3 * one), Offset(x, base + 3 * one), strokeWidth = one)
    }
}

/**
 * A bar per day, in the three tenses' grammar: a day that is over is the
 * box's measure, solid; one it recorded in part is fainter; today is
 * hatched, energy on its way to a whole day; a day the box has no record
 * of is a dotted baseline; a day still to come is empty. The battery's
 * charging and the grid's buying stand over the line, their other way
 * hangs under it. Never a glow: a day is never live.
 */
private fun DrawScope.drawDays(days: List<PeriodRow.Bar>, top: Double, base: Float, twoWay: Boolean, look: TraceLook, ink: Color, ink3: Color, dark: Boolean) {
    if (days.isEmpty()) return
    val one = 1.dp.toPx()
    val slot = size.width / days.size
    val gap = if (slot > 8 * one) 2 * one else one
    // A week's few days stand apart as bars; a month's sit close.
    val bw = max(one, if (slot > 12 * one) min(22 * one, slot * 0.6f) else slot - gap)
    val reach = if (twoWay) size.height / 2 - 1.5f * one else size.height - 2 * one
    for ((i, d) in days.withIndex()) {
        val x = i * slot + (slot - bw) / 2
        when (d.kind) {
            PeriodRow.Bar.Kind.AHEAD -> continue
            PeriodRow.Bar.Kind.UNRECORDED ->
                drawLine(ink3, Offset(x, base), Offset(x + bw, base), strokeWidth = 1.5f * one, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.5f * one, 3 * one)))
            PeriodRow.Bar.Kind.WAITING -> drawRect(ink.copy(alpha = if (dark) 0.035f else 0.025f), Offset(x, 0f), Size(bw, size.height))
            PeriodRow.Bar.Kind.MEASURED, PeriodRow.Bar.Kind.GAPS, PeriodRow.Bar.Kind.SO_FAR -> {
                for ((wh, up) in listOf(d.inWh to true, d.outWh to false)) {
                    if (wh <= 0) continue
                    val bh = max(1.5f * one, reach * min(1.0, wh / top).toFloat())
                    // The two ways part at the line, so one never reads as the other.
                    val rect = Rect(Offset(x, if (up) base - bh - 0.5f * one else base + 0.5f * one), Size(bw, bh))
                    val color = if (up) look.up else look.down
                    val bar = Path().apply { addRoundRect(RoundRect(rect, CornerRadius(min(1.5f * one, bw / 3)))) }
                    when (d.kind) {
                        PeriodRow.Bar.Kind.SO_FAR -> {
                            drawPath(bar, color.copy(alpha = if (dark) 0.22f else 0.16f))
                            clipPath(bar) {
                                var t = -rect.height
                                while (t < rect.width) {
                                    drawLine(color.copy(alpha = 0.9f), Offset(rect.left + t, rect.bottom), Offset(rect.left + t + rect.height, rect.top), strokeWidth = one)
                                    t += 3.5f * one
                                }
                            }
                        }
                        PeriodRow.Bar.Kind.GAPS -> drawPath(bar, color.copy(alpha = 0.4f))
                        else -> drawPath(bar, color.copy(alpha = 0.85f))
                    }
                }
            }
        }
    }
}

/** Week's and Month's rows: one per node, in Today's order, from the box's daily ledger. */
@Composable
private fun PeriodRowsView(home: HomeModels, open: (HomeRoute) -> Unit) {
    val site = home.site
    val nodes = NowFlow.nodes(site.session.fields, hasCar = home.loadpoints.points.isNotEmpty(), known = site.kept?.nodes ?: emptyList())
    val periods = home.nodes.periods
    val now = site.minuteMs
    val period = periods.period(now) ?: return
    Column {
        for ((i, node) in ORDER.filter { it in nodes }.withIndex()) {
            if (i > 0) RowDivider()
            val row = periods.row(node, period, now)
            DayRow(
                Day(row.node, row.line, row.note, row.known, Spark.Days(row.bars, row.topWh), 0.0, period = true),
                Modifier.clickable { open(HomeRoute.Day(node)) }.testTag("history.node.${node.raw}"),
            )
        }
        PeriodAxis(period.axis(periods.zone), period.days.size, Modifier.padding(start = INDENT))
    }
}

/** The days under the strips, each label under its own bar. */
@Composable
private fun PeriodAxis(labels: List<energy.ftw.kit.format.HistoryPeriod.AxisLabel>, count: Int, modifier: Modifier = Modifier) {
    val style = Theme.mono()
    val ink3 = Theme.ink3
    Layout(
        content = { for (l in labels) Text(l.text, style = style, color = ink3, maxLines = 1) },
        modifier = modifier.fillMaxWidth().height(16.dp),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, maxWidth = Int.MAX_VALUE)) }
        val width = constraints.maxWidth
        val slot = width.toFloat() / max(count, 1)
        layout(width, constraints.maxHeight) {
            for ((p, l) in placeables.zip(labels)) {
                val cx = (l.index + 0.5f) * slot
                p.place((cx - p.width / 2).toInt().coerceIn(0, max(0, width - p.width)), (constraints.maxHeight - p.height) / 2)
            }
        }
    }
}

/** `AS OF 14:35` for today's figures, or what happens now. A period that is over says nothing: its days never change. */
@Composable
private fun PeriodFoot(periods: PeriodEnergyModel, minuteMs: Double, modifier: Modifier = Modifier) {
    val text = periods.problem(minuteMs) ?: periods.period(minuteMs)?.let { periods.asOf(it, minuteMs) }
    Text(text ?: " ", style = Theme.mono().copy(letterSpacing = 0.5.sp), color = Theme.ink3, modifier = modifier)
}

/**
 * History's price row and the door it opens: the price screen on this
 * same day. Today's prices are in the window Now already asked for; the
 * days behind are the price screen's own read.
 */
@Composable
private fun PriceDayLink(home: HomeModels, open: (HomeRoute) -> Unit) {
    val clock = ZoneClock.of(ZoneId.systemDefault())
    val today = TimelineWindow.today(home.site.minuteMs, clock)
    val prices = home.prices
    val elapsed = min(1.0, max(0.0, (home.site.minuteMs - today.fromMs) / today.spanMs))
    val day = if (prices.window == null) null else prices.day(today.fromMs, today.toMs, clock)
    PriceDayRow(
        line = day?.line ?: PriceDay.shape(prices.currency),
        note = day?.note,
        bars = day?.bars ?: emptyList(),
        known = day != null,
        elapsed = elapsed,
        modifier = Modifier.clickable { open(HomeRoute.Price(today.fromMs)) }.testTag("history.price"),
    )
}

/**
 * What power cost today, in the nodes' own shape and on their axis: the
 * price tag in ink, the day's average and its cheapest slot in words, and
 * the day drawn midnight to midnight as bars by level.
 */
@Composable
private fun PriceDayRow(line: String, note: String?, bars: List<PriceDay.Bar>, known: Boolean, elapsed: Double, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {
            contentDescription = L("Electricity price")
            stateDescription = if (known) listOfNotNull(line, note).joinToString(", ") else L("Not read yet")
        },
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(INDENT - 12.dp).height(24.dp), contentAlignment = Alignment.Center) {
            Icon(Symbol.TAG_FILL.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L("Electricity price"), style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink, modifier = Modifier.weight(1f))
                Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(13.dp))
            }
            Text(line, style = Type.subheadline, color = Theme.ink2, maxLines = 2, modifier = Modifier.redacted(!known))
            note?.let { Text(it, style = Type.footnote, color = Theme.ink3) }
            val ink = Theme.ink
            val ink3 = Theme.ink3
            val dark = Theme.dark
            Canvas(Modifier.fillMaxWidth().height(30.dp).padding(top = 4.dp)) { drawPriceSpark(bars, elapsed, ink, ink3, dark) }
        }
    }
}

/**
 * The day's prices, small: a hairline day, the same quarter marks as the
 * nodes' strips, and a bar per slot in ink by its level, the dearer the
 * stronger, as the price chart draws them. A slot with no price leaves a
 * gap. No glow: a price is never live.
 */
private fun DrawScope.drawPriceSpark(bars: List<PriceDay.Bar>, elapsed: Double, ink: Color, ink3: Color, dark: Boolean) {
    val one = 1.dp.toPx()
    // Below zero exists in this market: the day's bars hang from where
    // nothing costs anything.
    val lo = min(0.0, bars.minOfOrNull { it.minor } ?: 0.0)
    val hi = max(0.0, bars.maxOfOrNull { it.minor } ?: 0.0)
    val reach = size.height - 2 * one
    val base = if (hi > lo) (one + reach * hi / (hi - lo)).toFloat() else size.height - one
    drawLine(ink.copy(alpha = if (dark) 0.16f else 0.12f), Offset(0f, base), Offset(size.width, base), strokeWidth = one)
    for (q in 1..3) {
        val x = size.width * q / 4
        drawLine(ink.copy(alpha = if (dark) 0.08f else 0.06f), Offset(x, 0f), Offset(x, size.height), strokeWidth = one, pathEffect = PathEffect.dashPathEffect(floatArrayOf(one, 3 * one)))
    }
    val span = hi - lo
    for (bar in bars) {
        if (bar.minor == 0.0) continue
        val height = if (span > 0) reach * abs(bar.minor) / span else 0.0
        if (height <= 0) continue
        val h = max(1.5f * one, height.toFloat())
        val alpha = when (bar.third) {
            PriceChart.Third.CHEAP -> 0.32f
            PriceChart.Third.MIDDLE -> 0.5f
            PriceChart.Third.DEAR -> 0.8f
        }
        drawRoundRect(
            ink.copy(alpha = alpha),
            Offset((bar.at * size.width).toFloat(), if (bar.minor > 0) base - h else base),
            Size(max(one, (bar.width * size.width).toFloat() - 0.5f * one), h),
            CornerRadius(one),
        )
    }
    // Where the day has got to.
    if (elapsed > 0 && elapsed < 1) {
        val x = (elapsed * size.width).toFloat()
        drawLine(ink3, Offset(x, base - 3 * one), Offset(x, base + 3 * one), strokeWidth = one)
    }
}

/** The hours under the strips, at the strips' own quarter lines. */
@Composable
private fun DayAxis(modifier: Modifier = Modifier) {
    val style = Theme.mono()
    val ink3 = Theme.ink3
    Layout(
        content = { for (q in 0 until 4) Text("%02d".format(q * 6), style = style, color = ink3, maxLines = 1) },
        modifier = modifier.fillMaxWidth().height(16.dp),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, maxWidth = Int.MAX_VALUE)) }
        val width = constraints.maxWidth
        layout(width, constraints.maxHeight) {
            for ((q, p) in placeables.withIndex()) {
                val cx = if (q == 0) 8.dp.toPx() else width * q / 4f
                p.place((cx - p.width / 2).toInt().coerceAtLeast(0), (constraints.maxHeight - p.height) / 2)
            }
        }
    }
}

/** `AS OF 14:35`: where the tiles end, or FTW Cloud's dated copy, or why there is nothing. */
@Composable
private fun DayFoot(history: HistoryModel, minuteMs: Double, modifier: Modifier = Modifier) {
    // The five minutes still filling end after now; the tiles reach no
    // further than the clock.
    val end = history.frame?.let { frame ->
        (frame.points - 1 downTo 0).firstOrNull { i -> HistoryModel.SERIES.any { frame.value(it, i) != null } }?.let { frame.time(it) + frame.stepMs }
    }
    val zone = ZoneId.systemDefault()
    val text = history.cloudNote(minuteMs) ?: history.problem ?: end?.let { at ->
        val t = min(at, minuteMs)
        NodeWords.format("AS OF %@", if (t < history.midnightMs) dayAndTime(t, zone).uppercase() else energy.ftw.kit.format.AppWords.clock(t, zone))
    }
    Text(text ?: " ", style = Theme.mono().copy(letterSpacing = 0.5.sp), color = Theme.ink3, modifier = modifier)
}

/** "23 Oct 14:05", as Foundation writes a day, a short month and a time. */
private fun dayAndTime(ms: Double, zone: ZoneId): String {
    val sv = energy.ftw.kit.format.AppWords.language == energy.ftw.shared.Words.Language.SV
    val f = java.time.format.DateTimeFormatter.ofPattern(if (sv) "d MMM HH:mm" else "MMM d, HH:mm", if (sv) java.util.Locale.forLanguageTag("sv-SE") else java.util.Locale.US)
    return java.time.Instant.ofEpochMilli(ms.toLong()).atZone(zone).format(f)
}
