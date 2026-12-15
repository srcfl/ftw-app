package energy.ftw.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import energy.ftw.charts.ChartAxes
import energy.ftw.charts.ChartFrame
import energy.ftw.charts.ChartLabels
import energy.ftw.charts.ChartSurface
import energy.ftw.charts.ChartText
import energy.ftw.charts.FingerGate
import energy.ftw.charts.Haptics
import energy.ftw.charts.LockOn
import energy.ftw.charts.ScaleMotion
import energy.ftw.charts.ScrubHaptics
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.Theme
import energy.ftw.charts.TimelineDrawing
import energy.ftw.charts.TraceLook
import energy.ftw.charts.rememberChartContext
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.TimelineLabel
import energy.ftw.kit.state.DayWords
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.HistoryModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.LiveTrace
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.Readouts
import energy.ftw.kit.state.freshness
import energy.ftw.shared.charts.AheadPicture
import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartSample
import energy.ftw.shared.charts.EdgeRule
import energy.ftw.shared.charts.HistoryPicture
import energy.ftw.shared.charts.LiveSample
import energy.ftw.shared.charts.LiveSeries
import energy.ftw.shared.charts.ReadoutWords
import energy.ftw.shared.charts.ScrubStep
import energy.ftw.shared.charts.TimelineEnergy
import energy.ftw.shared.charts.TimelineReading
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.YDomain
import energy.ftw.shared.charts.YMap
import energy.ftw.shared.charts.ZoneClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// The twin of appleApp/FTW/UI/NodeTimeline.swift: one timeline, shared by
// the compact and the full-screen chart, its touch layer, the two lines
// under it and the full screen.

/** One series of the timeline, made once per reading. */
private data class TimelineInput(
    val node: EnergyNode,
    val history: List<ChartSample>,
    val observations: List<LiveSample>,
    val stepMs: Double,
    val gapMs: Double,
    val ahead: TimelineReading.Ahead?,
)

/** The household's clock: the phone's, as on iPhone. */
private val clockHere: ZoneClock get() = ZoneClock.of(ZoneId.systemDefault())

/**
 * One timeline. Histories are already cached by the home: a gesture sends
 * no network request. The window as drawn is the stored one while a finger
 * is on it, else the stored one carried along with now; nothing here
 * writes it back, so a reading redraws once.
 */
@Composable
internal fun TimelineChartArea(
    home: HomeModels,
    node: EnergyNode,
    scrub: ScrubModel,
    window: TimelineWindow,
    setWindow: (TimelineWindow) -> Unit,
    series: List<EnergyNode>,
    text: PeriodText,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
) {
    val site = home.site
    val fontScale = LocalDensity.current.fontScale
    val axis = ChartText.size(10.0, fontScale)
    val tag = ChartText.size(11.0, fontScale)
    var interacting by remember { mutableStateOf(false) }
    var shownDomain by remember { mutableStateOf<YDomain?>(null) }
    val motion = remember { ScaleMotion() }
    var scaleChanges by remember { mutableIntStateOf(0) }
    var scaleSettled by remember { mutableIntStateOf(0) }
    var frameTick by remember { mutableLongStateOf(0L) }
    val reduceMotion = rememberReduceMotion()
    val clock = clockHere
    val nowMs = site.nowMs
    val shownWindow = if (interacting) window else window.following(nowMs, clock)
    // Each reading moves the trace's revision: the inputs are made again,
    // once per reading and never per frame of a drag, since they hold the
    // whole stored past and the picture cuts the window from it. Only the
    // stand-in for history not here yet follows the window.
    val revision = home.nodes.live.revision
    val waiting = !home.nodes.history.loaded && home.nodes.history.problem == null
    val inputs = remember(revision, nowMs, series, home.nodes.history.frame, home.nodes.carEnergy.hours, home.nodes.history.loaded, if (waiting) shownWindow else null) {
        timelineInputs(home, series, shownWindow, nowMs)
    }
    val looks = series.associate { it.raw to NodeChartLook.look(it) }
    BoxWithConstraints(modifier) {
        val size = CGSize(maxWidth.value.toDouble(), maxHeight.value.toDouble())
        fun frame(domain: YDomain?) = ChartFrame(top = tag * 1.35 + 8, bottom = axis * 1.4 + 4, trailing = ChartAxes.gutter(domain, axis))
        val initial = frame(shownDomain)
        val first = remember(inputs, size, initial, shownWindow) { timelinePicture(inputs, shownWindow, nowMs, node, initial.plot(size).let { CGSize(it.width, it.height) }, shownDomain, clock) }
        val chartFrame = frame(first.domain)
        val plot = chartFrame.plot(size)
        val picture = if (chartFrame == initial) first else remember(inputs, size, chartFrame, shownWindow) { timelinePicture(inputs, shownWindow, nowMs, node, CGSize(plot.width, plot.height), shownDomain, clock) }
        val traces = remember(inputs, plot, shownWindow) {
            inputs.mapNotNull { input ->
                val points = input.observations.filter { it.t <= nowMs }
                if (points.isEmpty()) return@mapNotNull null
                val trace = LiveSeries.build(points, sourceGapMs = input.gapMs, windowMs = shownWindow.spanMs, nowMs = shownWindow.toMs, size = CGSize(plot.width, plot.height), inset = 0.0)
                if (trace.readings.isEmpty()) null else input.node.raw to trace
            }.toMap()
        }
        val live = inputs.filter { site.freshness(it.node).live }.map { it.node.raw }.toSet()
        // Only a scale that moves runs the frames: the first, and any under
        // Reduce Motion, are there at once.
        LaunchedEffect(picture.domain) {
            shownDomain = picture.domain
            if (motion.target(picture.domain, ScrubStep.monotonicMs() / 1000, still = reduceMotion)) scaleChanges += 1
        }
        LaunchedEffect(scaleChanges) {
            while (scaleSettled != scaleChanges) {
                withFrameNanos { frameTick = it }
                if (motion.resting) scaleSettled = scaleChanges
            }
        }
        // Read so a moving scale redraws each frame; at rest it does not move.
        if (frameTick < 0) return@BoxWithConstraints
        val scale = motion.shown(ScrubStep.monotonicMs() / 1000) ?: picture.domain
        val words = ChartLabels(fetching = L("Waiting for history"), now = L("NOW"))
        ChartSurface(
            TimelineDrawing(picture, traces, looks, chartFrame, liveKeys = live, nowMs = nowMs, shown = scale, axis = axis, words = words),
            Modifier.fillMaxSize(),
        )
        val own = inputs.firstOrNull { it.node == node } ?: inputs.firstOrNull()
        TimelineTouchOverlay(
            window = window,
            shown = shownWindow,
            nowMs = nowMs,
            frame = chartFrame,
            domain = scale,
            scrub = scrub,
            text = text,
            node = node,
            setWindow = setWindow,
            reading = { ms ->
                // The own series, or the first chosen when its chip is off;
                // the words and the colour are that series'.
                if (own == null) {
                    node to TimelineReading.Missing
                } else {
                    own.node to TimelineReading.at(ms, history = own.history, sampleMs = own.stepMs, observations = own.observations, gapMs = own.gapMs, nowMs = nowMs, ahead = own.ahead)
                }
            },
            onTap = onTap,
            touchingChanged = { interacting = it },
            tagSize = tag,
            modifier = Modifier.fillMaxSize().semantics {
                contentDescription = node.title + ". " + L("History and live readings")
                stateDescription = TimelineLabel.window(shownWindow, nowMs, clock)
            }.testTag("node.timeline.chart"),
        )
        val empty = emptyMessage(home, node, inputs, shownWindow, nowMs)
        if (empty != null) {
            Text(
                empty,
                style = Type.footnote,
                color = Theme.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
            )
        }
    }
}

private fun timelineInputs(home: HomeModels, series: List<EnergyNode>, shownWindow: TimelineWindow, nowMs: Double): List<TimelineInput> {
    val site = home.site
    val history = home.nodes.history
    return series.map { n ->
        val points = home.nodes.live.samples(n, sinceMs = nowMs - LiveTrace.WINDOW_MS)
        val period = LiveSeries.period(points) ?: 1_000.0
        val step = if (n == EnergyNode.CAR) 3_600_000.0 else (history.frame?.stepMs ?: 300_000.0)
        var samples = NodeHistory.samples(n, home, fromMs = min(shownWindow.fromMs, nowMs - HistoryModel.SPAN_MS) - 3_600_000)
        if (samples.isEmpty() && n != EnergyNode.CAR && !history.loaded && history.problem == null) {
            val first = floor(shownWindow.fromMs / 300_000) * 300_000
            val until = min(shownWindow.toMs, nowMs)
            samples = generateSequence(first) { it + 300_000 }.takeWhile { it < until }.map { ChartSample(it, null, fetching = true) }.toList()
        }
        samples = samples.map { s -> if (s.startMs + step <= nowMs) s else ChartSample(s.startMs, null, fetching = true) }
        TimelineInput(
            node = n,
            history = samples,
            observations = points,
            stepMs = step,
            gapMs = max(site.readingGapMs, LiveSeries.JOIN_PERIODS * period),
            ahead = NodeHistory.ahead(n, home, nowMs),
        )
    }
}

/** Now on the plot's own grain, one point of time: the picture holds still between readings that move now by less than a point. */
private fun drawNow(nowMs: Double, window: TimelineWindow, width: Double): Double {
    val q = max(1_000.0, window.spanMs / max(1.0, width))
    return floor(nowMs / q) * q
}

private fun timelinePicture(
    inputs: List<TimelineInput>,
    shownWindow: TimelineWindow,
    nowMs: Double,
    node: EnergyNode,
    size: CGSize,
    previous: YDomain?,
    clock: ZoneClock,
): HistoryPicture {
    val values = inputs.flatMap { i -> i.observations.filter { it.t >= shownWindow.fromMs && it.t <= min(shownWindow.toMs, nowMs) }.map { it.v } }
    val extent = values.minOrNull()?.let { lo -> lo..(values.maxOrNull() ?: lo) }
    val words = ReadoutWords(value = { AppWords.power(abs(it)) }, range = { a, b -> "${AppWords.power(abs(a))}–${AppWords.power(abs(b))}" }, none = L("no data"))
    val now = drawNow(nowMs, shownWindow, size.width)
    val picture = HistoryPicture.build(
        inputs.map { HistoryPicture.Input(it.node.raw, it.history) },
        ahead = inputs.mapNotNull { i -> i.ahead?.let { i.node.raw to it } }.toMap(),
        fromMs = shownWindow.fromMs, toMs = shownWindow.toMs, nowMs = now, size = size, previous = previous,
        floor = node.scaleFloorW(), clock = clock,
        everyHours = if (shownWindow.spanMs > 24 * 3_600_000) 12 else max(1, (shownWindow.spanMs / (4 * 3_600_000)).toInt()),
        observationExtent = extent, sampleSteps = inputs.associate { it.node.raw to it.stepMs }, words = words,
    )
    // At short scales labels need minutes, and at long ones the date.
    val span = shownWindow.spanMs
    val step = when {
        span <= 10 * 60_000 -> 60_000.0
        span <= 30 * 60_000 -> 300_000.0
        span <= 3_600_000 -> 900_000.0
        span <= 6 * 3_600_000 -> 3_600_000.0
        span <= 24 * 3_600_000 -> 6 * 3_600_000.0
        else -> 12 * 3_600_000.0
    }
    val ticks = ArrayList<HistoryPicture.Tick>()
    var at = clock.alignDown(shownWindow.fromMs + step, step)
    while (at < shownWindow.toMs - span * 0.04) {
        val label = if (span >= 24 * 3_600_000 && clock.minuteOfDay(at) == 0) dayMonth(at, clock.zone) else clock.label(at)
        ticks.add(HistoryPicture.Tick(at, label))
        // The next tick on the clock, not a fixed step of elapsed time, so
        // 06:00 stays 06:00 the night the clock turns.
        at = clock.alignDown(at + step * 1.5, step)
    }
    val layers = picture.layers.map { layer ->
        val ghost = layer.ghost
        val ahead = inputs.firstOrNull { it.node.raw == layer.key }?.ahead
        if (ghost == null || ghost.kind != AheadPicture.Kind.FORECAST || ahead == null) {
            layer
        } else {
            layer.copy(ghost = ghost.copy(line = AheadPicture.forecastLine(ahead.slots, fromMs = shownWindow.fromMs, toMs = shownWindow.toMs, domain = picture.domain, size = size, intervalMeans = true, notBeforeMs = now)))
        }
    }
    return picture.copy(ticks = ticks, layers = layers)
}

/** "23 Oct" / "23 okt.", as Foundation writes a day and a short month. */
private fun dayMonth(ms: Double, zone: ZoneId): String {
    val sv = AppWords.language == energy.ftw.shared.Words.Language.SV
    val f = if (sv) DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("sv-SE")) else DateTimeFormatter.ofPattern("MMM d", Locale.US)
    return Instant.ofEpochMilli(ms.toLong()).atZone(zone).format(f)
}

private fun emptyMessage(home: HomeModels, node: EnergyNode, inputs: List<TimelineInput>, shownWindow: TimelineWindow, nowMs: Double): String? {
    val own = inputs.firstOrNull { it.node == node } ?: return null
    val end = min(shownWindow.toMs, nowMs)
    if (shownWindow.fromMs >= nowMs) {
        val has = own.ahead?.slots?.any { it.startMs < shownWindow.toMs && it.endMs > shownWindow.fromMs } == true
        return if (has) null else if (TimelineWords.planned(own.node)) L("No plan for this time.") else L("No forecast for this time.")
    }
    val hasHistory = own.history.any { it.value != null && it.startMs < end && it.startMs + own.stepMs > shownWindow.fromMs }
    val hasObservation = own.observations.any { it.t >= shownWindow.fromMs && it.t <= end }
    if (hasHistory || hasObservation) return null
    val problem = if (node == EnergyNode.CAR) home.nodes.carEnergy.problem else home.nodes.history.problem
    val loaded = if (node == EnergyNode.CAR) home.nodes.carEnergy.loaded else home.nodes.history.loaded
    if (problem != null) return problem
    if (!loaded) return L("Fetching history…")
    if (own.history.any { it.fetching && it.startMs < end && it.startMs + own.stepMs > shownWindow.fromMs }) return L("Waiting for history")
    return L("No recorded history in this window.")
}

/** Where the overlay sits on the screen, in points: a plain holder, so a move redraws nothing. */
private class TouchPlace {
    var minX: Double = 0.0
}

/**
 * Touches redraw this small layer, not the chart. A quick drag pans; a
 * finger that rests reads, and runs on across now into the plan. Two
 * fingers move and zoom around their own centre. A tap opens the chart on
 * the whole screen. Starting at the leading edge leaves the system's back
 * gesture; a swipe that starts up or down is the page's. The lock-on
 * ([LockOn]) marks what the finger is on.
 */
@Composable
private fun TimelineTouchOverlay(
    window: TimelineWindow,
    shown: TimelineWindow,
    nowMs: Double,
    frame: ChartFrame,
    domain: YDomain,
    scrub: ScrubModel,
    text: PeriodText,
    node: EnergyNode,
    setWindow: (TimelineWindow) -> Unit,
    reading: (Double) -> Pair<EnergyNode, TimelineReading>,
    onTap: (() -> Unit)?,
    touchingChanged: (Boolean) -> Unit,
    tagSize: Double,
    modifier: Modifier = Modifier,
) {
    val chart = rememberChartContext()
    val view = LocalView.current
    val place = remember { TouchPlace() }
    val gate = remember { FingerGate() }
    var selectedMs by remember { mutableStateOf<Double?>(null) }
    val alpha = remember { Animatable(0f) }
    val currentShown by rememberUpdatedState(shown)
    val currentWindow by rememberUpdatedState(window)
    val currentFrame by rememberUpdatedState(frame)
    val currentNow by rememberUpdatedState(nowMs)
    val read by rememberUpdatedState(reading)
    val tap by rememberUpdatedState(onTap)
    val set by rememberUpdatedState(setWindow)
    val touching by rememberUpdatedState(touchingChanged)
    val palette = Theme.palette
    val colors = EnergyNode.entries.associateWith { NodeChartLook.color(it) }
    LaunchedEffect(scrub) {
        androidx.compose.runtime.snapshotFlow { scrub.isDown }.collect { down ->
            alpha.animateTo(if (down) 1f else 0f, tween(if (down) 80 else 150, easing = LinearOutSlowInEasing))
        }
    }

    fun readAt(x: Double, width: Double, plotMinX: Double) {
        val fraction = min(max((x - plotMinX) / max(1.0, width), 0.0), 1.0)
        val ms = currentWindow.time(fraction)
        selectedMs = ms
        val (from, value) = read(ms)
        // Another series than the view's own says whose it is, so the
        // battery's plan never reads as the home's under "Usage".
        val whose = if (from == node) "" else from.title + " · "
        val words = whose + TimelineWords.reading(value, ms)
        val watts = value.watts
        // The hero's one line: a series of the view's own gives its time,
        // another its name instead, the time being on the tag.
        val hero = if (from == node) TimelineWords.`when`(value, from, ms) else from.title + TimelineWords.kind(value, from)
        text.set(listOf(words), heroes = listOf(PeriodText.Hero(watts?.let(::abs), watts ?: 0.0, hero, from)))
        ScrubHaptics.play(view, scrub) { scrub.move(0, landmark = false) }
    }

    Box(
        modifier
            .onGloballyPositioned { place.minX = it.positionInWindow().x / chart.density.toDouble() }
            .chartPinchGuard()
            .pointerInput(scrub, chart) {
                val d = chart.density.toDouble()
                fun plot(): CGRect = currentFrame.plot(CGSize(size.width / d, size.height / d))
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    if (first.position.x / d < EdgeRule.inset(place.minX)) return@awaitEachGesture
                    gate.begin(CGPoint(first.position.x / d, first.position.y / d), ScrubStep.monotonicMs(), pans = true)
                    // Held from where it was drawn, so nothing moves under the finger.
                    var start = currentShown
                    set(start)
                    touching(true)
                    var last: List<PointerInputChange> = listOf(first)
                    var pinch: Triple<TimelineWindow, Double, Double>? = null
                    // The end of the zoom the pinch last reached; reaching one snaps.
                    var zoomEnd: TimelineWindow.ZoomEnd? = null
                    var acted = false
                    fun end() {
                        selectedMs = null
                        scrub.lift()
                        touching(false)
                    }
                    try {
                        while (true) {
                            val wait = gate.waitMs(ScrubStep.monotonicMs())
                            val event = if (wait != null) withTimeoutOrNull(wait) { awaitPointerEvent() } else awaitPointerEvent()
                            if (event == null) {
                                // The finger rested where it came down: it reads.
                                if (gate.rested(ScrubStep.monotonicMs())) {
                                    acted = true
                                    val p = plot()
                                    readAt(last[0].position.x / d, p.width, p.minX)
                                }
                                continue
                            }
                            if (event.changes.any { it.isConsumed }) {
                                gate.cancelled()
                                break
                            }
                            val down = event.changes.filter { it.pressed }.sortedBy { it.position.x }
                            if (down.isEmpty()) {
                                if (gate.ended() && !acted) tap?.invoke()
                                break
                            }
                            val p = plot()
                            if (down.size >= 2) {
                                // Two fingers zoom time around their centre.
                                acted = true
                                scrub.lift()
                                selectedMs = null
                                val x0 = down.first().position.x / d
                                val x1 = down.last().position.x / d
                                val centre = ((x0 + x1) / 2 - p.minX) / max(1.0, p.width)
                                val spread = max(1.0, x1 - x0)
                                val from = pinch ?: Triple(currentWindow, centre, spread).also {
                                    pinch = it
                                    zoomEnd = currentWindow.zoomEnd
                                }
                                val next = from.first.transformed(anchor = from.second, destination = centre, magnification = spread / from.third, nowMs = currentNow)
                                Haptics.play(view, TimelineWindow.zoomHaptic(zoomEnd, next.zoomEnd))
                                zoomEnd = next.zoomEnd
                                set(next)
                                event.changes.forEach { it.consume() }
                                last = down
                                continue
                            }
                            if (pinch != null) {
                                // Back to one finger: a new start, never a tap.
                                pinch = null
                                start = currentWindow
                                gate.begin(CGPoint(down[0].position.x / d, down[0].position.y / d), ScrubStep.monotonicMs(), pans = true)
                            }
                            last = down
                            val lead = down[0]
                            val at = CGPoint(lead.position.x / d, lead.position.y / d)
                            when (gate.changed(at, ScrubStep.monotonicMs(), down.size)) {
                                FingerGate.Act.WAIT -> Unit
                                FingerGate.Act.PAN -> {
                                    acted = true
                                    val startX = gate.startX ?: at.x
                                    if (p.width > 0) {
                                        set(start.transformed(anchor = (startX - p.minX) / p.width, destination = (at.x - p.minX) / p.width, magnification = 1.0, nowMs = currentNow))
                                    }
                                }
                                FingerGate.Act.SCRUB -> {
                                    acted = true
                                    readAt(at.x, p.width, p.minX)
                                }
                            }
                            if (gate.keeps(at, down.size)) {
                                event.changes.forEach { it.consume() }
                            } else if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) {
                                gate.cancelled()
                                break
                            }
                        }
                    } catch (e: CancellationException) {
                        gate.cancelled()
                        end()
                        throw e
                    }
                    end()
                }
            }
            .graphicsLayer { this.alpha = alpha.value }
            .drawBehind {
                val ms = selectedMs ?: return@drawBehind
                if (!scrub.isDown) return@drawBehind
                val p = frame.plot(chart.size(this))
                val x = p.minX + (ms - window.fromMs) / window.spanMs * p.width
                LockOn.rule(this, chart, x, p)
                val (from, value) = reading(ms)
                val watts = value.watts
                if (watts != null) {
                    val y = p.minY + YMap(domain, p.height).y(watts)
                    LockOn.dot(this, chart, CGPoint(x, y), colors[from] ?: palette.ink)
                }
                val whose = if (from == node) "" else from.title + " · "
                LockOn.tag(this, chart, whose + TimelineWords.reading(value, ms), x, p, tagSize)
            },
    )
}

/**
 * Under the chart, two lines: what the window shows ("Today",
 * "Yesterday 18:00 – Today 06:00") with the way back to today once it has
 * moved, and what the past in it adds up to.
 */
@Composable
internal fun TimelineControls(home: HomeModels, node: EnergyNode, window: TimelineWindow, setWindow: (TimelineWindow) -> Unit, modifier: Modifier = Modifier) {
    val site = home.site
    val clock = clockHere
    val shown = window.following(site.nowMs, clock)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                TimelineLabel.window(shown, site.minuteMs, clock),
                style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold),
                color = Theme.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            val away = !window.isToday
            Row(
                Modifier
                    .graphicsLayer { alpha = if (away) 1f else 0f }
                    .clickable(enabled = away) { setWindow(window.returnToToday(site.nowMs, clock)) }
                    .padding(vertical = 4.dp)
                    .testTag("timeline.today"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Symbol.BACK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(L("Today"), style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
            }
        }
        // Two lines held open, so a longer summary pushes nothing.
        Text(
            summary(home, node, shown),
            style = Type.subheadline,
            color = Theme.ink2,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().testTag("chart.readout"),
        )
    }
}

/**
 * What the box recorded in the window's past, in the node's words, and
 * what is missing from it. A window wholly ahead says it is the plan.
 */
private fun summary(home: HomeModels, node: EnergyNode, window: TimelineWindow): String {
    val site = home.site
    val problem = if (node == EnergyNode.CAR) home.nodes.carEnergy.problem else home.nodes.history.problem
    val loaded = if (node == EnergyNode.CAR) home.nodes.carEnergy.loaded else home.nodes.history.loaded
    if (problem != null) return problem
    if (window.fromMs >= site.nowMs) return if (TimelineWords.planned(node)) L("What FTW plans, not measured.") else L("What FTW forecasts, not measured.")
    val samples = NodeHistory.samples(node, home, fromMs = window.fromMs - 3_600_000)
    val step = if (node == EnergyNode.CAR) 3_600_000.0 else (home.nodes.history.frame?.stepMs ?: 300_000.0)
    val energy = TimelineEnergy.recorded(samples, sampleMs = step, fromMs = window.fromMs, toMs = window.toMs, nowMs = site.nowMs)
    if (energy.knownMs <= 0) return if (loaded) L("No recorded energy in this window.") else L("Fetching history…")
    val line = DayWords.line(node, inWh = energy.inWh, outWh = energy.outWh)
    val about = if (energy.prorated) "≈ " else ""
    var words = about + line
    // "So far: charged …", the sentence's own first word in lower case.
    if (window.toMs > site.nowMs) words = NodeWords.format("So far: %@", about + line.take(1).lowercase() + line.drop(1))
    if (energy.missingMs >= 600_000) {
        val minutes = floor(energy.missingMs / 60_000 + 0.5).toLong()
        words += " · " + NodeWords.format("%@ not recorded", if (minutes < 120) "$minutes min" else "${minutes / 60} h")
    }
    return words
}

/** The chart on the whole screen: the same window, the hero, the chips, the two lines and the footer. */
@Composable
internal fun TimelineFullScreen(
    home: HomeModels,
    node: EnergyNode,
    window: TimelineWindow,
    setWindow: (TimelineWindow) -> Unit,
    series: List<EnergyNode>,
    setSeries: (List<EnergyNode>) -> Unit,
    close: () -> Unit,
) {
    val scrub = remember { ScrubModel() }
    val text = remember { PeriodText() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(node.title, style = Type.headline, color = Theme.ink, modifier = Modifier.weight(1f))
                IconButton(onClick = close, modifier = Modifier.testTag("node.chart.close")) {
                    Icon(Symbol.EXIT.vector, contentDescription = L("Close"), tint = Theme.ink2)
                }
            }
            NodeHero(home, node, scrub, text, modifier = Modifier.padding(horizontal = 20.dp))
            SeriesChips(node, NodeViewRules.chartable(node), series, setSeries, Modifier.padding(horizontal = 14.dp))
            TimelineChartArea(home, node, scrub, window, setWindow, series, text, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp).heightIn(min = 200.dp))
            TimelineControls(home, node, window, setWindow, Modifier.padding(horizontal = 20.dp))
            NodeFooter(home, node, titleSaysAge = false, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
        }
    }
}

/** The timeline's words under a finger. */
internal object TimelineWords {
    /**
     * What FTW decides is planned: the battery, the car, and the grid,
     * which is what those plans leave over. The home's use and the sun
     * cannot be planned, only forecast (Fredrik, 24 October 2026).
     */
    fun planned(node: EnergyNode): Boolean = when (node) {
        EnergyNode.BATTERY, EnergyNode.CAR, EnergyNode.GRID -> true
        EnergyNode.HOME, EnergyNode.SOLAR -> false
    }

    /**
     * The hero's word under a finger: when, what kind if it is not
     * measured, and which way it ran, "21:30–21:45 · plan · charging". The
     * figure says the power.
     */
    fun `when`(value: TimelineReading, node: EnergyNode, atMs: Double): String {
        val way = value.watts?.let { " · " + Readouts.word(node, it) } ?: ""
        return when (value) {
            is TimelineReading.Observation -> Readouts.seconds(value.atMs) + (if (value.seen) "" else " · " + L("saved")) + way
            is TimelineReading.Mean -> Readouts.span(value.startMs, value.endMs) + way
            is TimelineReading.Forecast -> Readouts.span(value.startMs, value.endMs) + " · " + L("forecast") + way
            is TimelineReading.Plan -> Readouts.span(value.startMs, value.endMs) + " · " + L("plan") + way
            TimelineReading.Fetching -> Readouts.clock(atMs) + " · " + L("Waiting for history")
            TimelineReading.Missing -> Readouts.clock(atMs) + " · " + L("no data")
        }
    }

    /** What kind and which way, without the time: " · plan · charging". */
    fun kind(value: TimelineReading, node: EnergyNode): String {
        val way = value.watts?.let { " · " + Readouts.word(node, it) } ?: ""
        return when (value) {
            is TimelineReading.Observation -> (if (value.seen) "" else " · " + L("saved")) + way
            is TimelineReading.Mean -> way
            is TimelineReading.Forecast -> " · " + L("forecast") + way
            is TimelineReading.Plan -> " · " + L("plan") + way
            TimelineReading.Fetching -> " · " + L("Waiting for history")
            TimelineReading.Missing -> " · " + L("no data")
        }
    }

    fun reading(value: TimelineReading, atMs: Double): String = when (value) {
        is TimelineReading.Observation -> Readouts.seconds(value.atMs) + " · " + (if (value.seen) "" else L("saved") + " ") + AppWords.power(abs(value.watts))
        is TimelineReading.Mean -> Readouts.span(value.startMs, value.endMs) + " · " + AppWords.power(abs(value.watts))
        is TimelineReading.Forecast -> Readouts.span(value.startMs, value.endMs) + " · " + L("forecast") + " " + AppWords.power(abs(value.watts))
        is TimelineReading.Plan -> Readouts.span(value.startMs, value.endMs) + " · " + L("plan") + " " + AppWords.power(abs(value.watts))
        TimelineReading.Fetching -> Readouts.clock(atMs) + " · " + L("Waiting for history")
        TimelineReading.Missing -> Readouts.clock(atMs) + " · " + L("no data")
    }
}
