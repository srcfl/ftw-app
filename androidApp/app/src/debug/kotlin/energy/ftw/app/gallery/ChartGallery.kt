package energy.ftw.app.gallery

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import energy.ftw.app.chartPinchGuard
import energy.ftw.charts.ChartAxes
import energy.ftw.charts.ChartContext
import energy.ftw.charts.ChartDrawing
import energy.ftw.charts.ChartFrame
import energy.ftw.charts.ChartSurface
import energy.ftw.charts.ChartText
import energy.ftw.charts.HistoryDrawing
import energy.ftw.charts.LiveTraceSurface
import energy.ftw.charts.PriceBarsDrawing
import energy.ftw.charts.ScrubHaptics
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.ScrubOverlay
import energy.ftw.charts.ScrubTrack
import energy.ftw.charts.Theme
import energy.ftw.charts.TimelineDrawing
import energy.ftw.charts.TraceFrame
import energy.ftw.charts.TraceLook
import energy.ftw.demo.SimulatedHouse
import energy.ftw.kit.state.EnergyNode
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.charts.AheadPicture
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartSample
import energy.ftw.shared.charts.HistoryPicture
import energy.ftw.shared.charts.LiveSample
import energy.ftw.shared.charts.LiveSeries
import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.ReadoutWords
import energy.ftw.shared.charts.ScrubStep
import energy.ftw.shared.charts.TimelineReading
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.YDomain
import energy.ftw.shared.charts.ZoneClock
import kotlinx.coroutines.delay
import java.time.ZoneId
import kotlin.math.hypot
import kotlin.math.max

/**
 * Every piece of the chart layer on one page, from the simulated house of
 * `:demo` stepped through today: a live trace with a silence and the
 * readings from before this launch in ink, the same trace once it is not
 * live, today's history with a hole on its way, a hole with no record and
 * the plan and forecast after now, a pinch on the timeline, and the price
 * standing on zero with two night prices below it. A debug build only:
 *
 * ```
 * adb shell am start -n energy.ftw.app/.MainActivity --es chartGallery slot --es appearance light
 * ```
 *
 * `on` leaves the fingers to you; `slot` holds one finger on the price and
 * on today, `span` holds two, and `auto` runs a fast thumb back and forth
 * over the price for ten seconds, then holds a span for three, over and
 * over, through the same path a touch takes, as the iPhone's
 * `-FTWAutoScrub`. Every mode but `on` pinches the timeline in on the
 * three hours around now once.
 */
@Composable
internal fun ChartGallery(mode: String) {
    val clock = remember { ZoneClock.of(ZoneId.systemDefault()) }
    val day = remember { GalleryDay.make(System.currentTimeMillis().toDouble(), clock) }
    val p = Theme.palette
    val fontScale = LocalDensity.current.fontScale
    val axis = ChartText.size(10.0, fontScale)
    val tag = ChartText.size(11.0, fontScale)
    val battery = TraceLook(p.stores, p.stores, "↑ CHARGING", "↓ DISCHARGING")
    val looks = mapOf("battery" to battery, "solar" to TraceLook(p.solar, p.solar))

    Column(
        Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Kicker("LIVE · BATTERY · 5 MIN")
        LiveSection(day, battery, live = true, axis = axis, tag = tag)
        Kicker("THE SAME, NO LONGER LIVE")
        LiveSection(day, battery, live = false, axis = axis, tag = tag)
        Kicker("TODAY · BATTERY AND SUN")
        TodaySection(day, looks, clock, axis, tag, mode)
        Kicker("PINCH · THE TIMELINE")
        PinchSection(day, looks, clock, axis, tag, mode)
        Kicker("PRICE · ÖRE/KWH")
        PriceSection(day, clock, axis, tag, mode)
    }
    DrawLog()
}

@Composable
private fun Kicker(text: String) {
    Text(text, style = Theme.mono(), color = Theme.ink3, modifier = Modifier.padding(top = 14.dp))
}

private fun nodeFrame(axis: Double, tag: Double, domain: YDomain?): ChartFrame =
    ChartFrame(top = tag * 1.35 + 8, bottom = axis * 1.4 + 4, trailing = ChartAxes.gutter(domain, axis))

/** The live trace: a reading a second from the house, built into a frame that slides. */
@Composable
private fun LiveSection(day: GalleryDay, look: TraceLook, live: Boolean, axis: Double, tag: Double) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(150.dp)) {
        val size = CGSize(maxWidth.value.toDouble(), maxHeight.value.toDouble())
        val frame = nodeFrame(axis, tag, YDomain(-5_000.0, 5_000.0))
        val plot = frame.plot(size)
        var trace by remember(plot.width) { mutableStateOf(TraceFrame(day.series(plot, null), null, ScrubStep.monotonicMs())) }
        LaunchedEffect(plot.width, live) {
            if (!live) return@LaunchedEffect
            while (true) {
                delay(1_000)
                day.tick()
                trace = TraceFrame.after(trace, day.series(plot, trace.series.domain), ScrubStep.monotonicMs())
            }
        }
        // Not live, it still scrolls with the clock, in ink, and no reading comes.
        LiveTraceSurface(trace, look, live, frame, Modifier.fillMaxSize(), axisSize = axis)
    }
}

/** Today: the stored means, the holes and the plan after now, with a finger on them. */
@Composable
private fun TodaySection(day: GalleryDay, looks: Map<String, TraceLook>, clock: ZoneClock, axis: Double, tag: Double, mode: String) {
    val model = remember { ScrubModel() }
    BoxWithConstraints(Modifier.fillMaxWidth().height(200.dp)) {
        val size = CGSize(maxWidth.value.toDouble(), maxHeight.value.toDouble())
        val frame = nodeFrame(axis, tag, YDomain(-5_000.0, 5_000.0))
        val plot = frame.plot(size)
        val (from, to) = HistoryPicture.day(day.nowMs, clock)
        val picture = remember(plot) { day.picture(from, to, plot, clock, null) }
        val track = remember(picture) { day.track(picture) }
        ChartSurface(HistoryDrawing(picture, looks, frame, axis = axis, live = true), Modifier.fillMaxSize())
        ScrubOverlay(track, frame, model, Modifier.fillMaxSize(), tagSize = tag)
        LaunchedEffect(mode, track) {
            delay(600)
            val now = track.limit ?: return@LaunchedEffect
            when (mode) {
                "slot" -> model.move(max(0, now - max(1, now / 5)), landmark = false)
                "span" -> model.spread(max(0, now / 3), max(0, now - max(1, now / 6)))
            }
        }
    }
}

/**
 * The timeline under two fingers: a pinch zooms time around them through
 * `TimelineWindow.transformed`, as the node timeline will, and the page
 * under it holds still (`chartPinchGuard`).
 */
@Composable
private fun PinchSection(day: GalleryDay, looks: Map<String, TraceLook>, clock: ZoneClock, axis: Double, tag: Double, mode: String) {
    var window by remember { mutableStateOf(TimelineWindow.today(day.nowMs, clock)) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(180.dp)) {
        val size = CGSize(maxWidth.value.toDouble(), maxHeight.value.toDouble())
        val frame = nodeFrame(axis, tag, YDomain(-5_000.0, 5_000.0))
        val plot = frame.plot(size)
        val picture = remember(plot, window) { day.picture(window.fromMs, window.toMs, plot, clock, null, everyHours = max(1, (window.spanMs / (4 * 3_600_000.0)).toInt())) }
        val traces = remember(plot, window) { mapOf("battery" to day.windowSeries(window, plot)) }
        val density = LocalDensity.current.density
        Box(
            Modifier.fillMaxSize().chartPinchGuard().pointerInput(plot) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var start: TimelineWindow? = null
                    var anchor = 0.0
                    var spread = 0.0
                    do {
                        val event = awaitPointerEvent()
                        val down = event.changes.filter { it.pressed }
                        if (down.size >= 2) {
                            val cx = (down[0].position.x + down[1].position.x) / 2 / density
                            val d = hypot((down[0].position.x - down[1].position.x).toDouble(), (down[0].position.y - down[1].position.y).toDouble())
                            val at = (cx - plot.minX) / plot.width
                            if (start == null) {
                                start = window
                                anchor = at
                                spread = max(1.0, d)
                            } else {
                                window = start.transformed(anchor = anchor, destination = at, magnification = d / spread, nowMs = day.nowMs)
                            }
                        }
                    } while (down.isNotEmpty())
                }
            },
        ) {
            ChartSurface(TimelineDrawing(picture, traces, looks, frame, liveKeys = setOf("battery"), nowMs = day.nowMs, axis = axis), Modifier.fillMaxSize())
        }
        LaunchedEffect(mode) {
            if (mode == "on") return@LaunchedEffect
            delay(1_500)
            val start = TimelineWindow.today(day.nowMs, clock)
            val at = (day.nowMs - start.fromMs) / start.spanMs
            // Eight times in, around now, over 1.2 s.
            val began = ScrubStep.monotonicMs()
            while (true) {
                val k = minOf(1.0, (ScrubStep.monotonicMs() - began) / 1_200)
                window = start.transformed(anchor = at, destination = at, magnification = 1 + 7 * k, nowMs = day.nowMs)
                if (k >= 1) break
                delay(16)
            }
        }
    }
}

/** The price view's chart: bars standing on zero, a finger or two on them. */
@Composable
private fun PriceSection(day: GalleryDay, clock: ZoneClock, axis: Double, tag: Double, mode: String) {
    val model = remember { ScrubModel() }
    val view = LocalView.current
    val chart = remember { PriceChart.build(day.prices, currency = "SEK", nowMs = day.nowMs, everyHours = 3, clock = clock) }
    val kicker = ChartText.size(10.5, LocalDensity.current.fontScale)
    val frame = PriceBarsDrawing.frame(axis, kicker, tag, listOf(PriceChart.averageWord, chart.meanText) + chart.lines.map { it.label })
    val track = remember(chart) { ScrubTrack(chart.grid, chart.domain, chart.shown, tags = chart.tag, landmarks = chart.landmarks, bars = true) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(230.dp)) {
        val plot = frame.plot(CGSize(maxWidth.value.toDouble(), maxHeight.value.toDouble()))
        ChartSurface(remember(chart, frame, axis, kicker) { Counted(PriceBarsDrawing(chart, frame, axis, kicker), PriceDraws) }, Modifier.fillMaxSize())
        ScrubOverlay(
            track, frame, model, Modifier.fillMaxSize(), tagSize = tag,
            spanTag = { r -> chart.`when`(r) + "  " + (chart.mean(r)?.let { "avg " + chart.figure(it) } ?: "—") },
        )
        LaunchedEffect(mode, plot) {
            delay(600)
            val now = chart.nowIndex ?: 0
            when (mode) {
                "slot" -> model.move(minOf(chart.grid.count - 1, now + 30), landmark = false)
                "span" -> model.spread(now + 20, now + 44)
                "auto" -> autoScrub(model, track, plot) { change -> ScrubHaptics.play(view, model, change) }
            }
        }
    }
}

/** How often the price surface drew: a live trace beside it must not redraw it. */
private val PriceDraws = IntArray(1)

/** A drawing that counts its draws and is equal to the drawing it wraps. */
@Stable
private class Counted(val drawing: ChartDrawing, val count: IntArray) : ChartDrawing {
    override fun DrawScope.draw(chart: ChartContext) {
        count[0] += 1
        with(drawing) { draw(chart) }
    }

    override fun equals(other: Any?): Boolean = other is Counted && other.drawing == drawing

    override fun hashCode(): Int = drawing.hashCode()
}

/** Logs the price surface's draws every two seconds: `adb logcat -s ChartGallery`. */
@Composable
private fun DrawLog() {
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            Log.i("ChartGallery", "price surface draws in 2 s: ${PriceDraws[0]}")
            PriceDraws[0] = 0
        }
    }
}

/**
 * Ten seconds of a fast thumb, back and forth past both edges, then a
 * two-finger span for three, over and over: the iPhone's `-FTWAutoScrub`.
 */
private suspend fun autoScrub(model: ScrubModel, track: ScrubTrack, plot: CGRect, play: (() -> Unit) -> Unit) {
    while (true) {
        val began = ScrubStep.monotonicMs()
        while (ScrubStep.monotonicMs() - began < 10_000) {
            val t = (ScrubStep.monotonicMs() - began) / 800
            val phase = t % 2
            val along = if (phase < 1) phase else 2 - phase
            val x = plot.minX + (-0.05 + 1.1 * along) * plot.width
            val i = track.slot(x, plot) ?: continue
            play { model.move(i, landmark = i in track.landmarks) }
            delay(8)
        }
        val a = track.slot(plot.minX + 0.3 * plot.width, plot)
        val b = track.slot(plot.minX + 0.55 * plot.width, plot)
        if (a != null && b != null) play { model.spread(a, b) }
        delay(3_000)
        model.lift()
        delay(1_000)
    }
}

/**
 * The simulated house stepped through today: five-minute means of the
 * battery and the sun up to now, a reading a second for the last five
 * minutes, what it goes on to do after now, and the price.
 */
internal class GalleryDay private constructor(
    var nowMs: Double,
    private val house: SimulatedHouse,
    private val battery: List<ChartSample>,
    private val solar: List<ChartSample>,
    private val plan: List<AheadPicture.Mark>,
    private val sun: List<AheadPicture.Mark>,
    private val live: ArrayList<LiveSample>,
    val prices: List<PriceSlot>,
) {
    private val words = ReadoutWords(value = { PowerFormat.scale(it) }, range = { a, b -> PowerFormat.scale(a) + "–" + PowerFormat.scale(b) }, none = "no data")

    /** One more second of the house, and its reading. */
    fun tick() {
        nowMs += 1_000
        house.step(nowMs, 1_000.0)
        live.add(LiveSample(nowMs, house.batteryW))
    }

    fun series(plot: CGRect, previous: YDomain?): LiveSeries =
        LiveSeries.build(live, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = nowMs, size = CGSize(plot.width, plot.height), previous = previous, floor = EnergyNode.BATTERY.scaleFloorW())

    fun windowSeries(window: TimelineWindow, plot: CGRect): LiveSeries =
        LiveSeries.build(live, sourceGapMs = 3_500.0, windowMs = window.spanMs, nowMs = window.toMs, size = CGSize(plot.width, plot.height), inset = 0.0)

    fun picture(from: Double, to: Double, plot: CGRect, clock: ZoneClock, previous: YDomain?, everyHours: Int = 6): HistoryPicture = HistoryPicture.build(
        listOf(HistoryPicture.Input("battery", battery), HistoryPicture.Input("solar", solar)),
        ahead = mapOf("battery" to TimelineReading.Ahead(AheadPicture.Kind.PLAN, plan), "solar" to TimelineReading.Ahead(AheadPicture.Kind.FORECAST, sun)),
        fromMs = from, toMs = to, nowMs = nowMs, size = CGSize(plot.width, plot.height), previous = previous,
        floor = EnergyNode.BATTERY.scaleFloorW(), clock = clock, everyHours = everyHours, words = words,
    )

    /** The finger on today: a slot per bucket of the battery, up to now. */
    fun track(picture: HistoryPicture): ScrubTrack {
        val series = picture.layers.first().series
        val values = series.buckets.map { it.mean }
        val clock = ZoneClock.of(ZoneId.systemDefault())
        val tags = series.buckets.map { b -> clock.label(b.startMs) + "  " + (b.mean?.let { PowerFormat.scale(it) } ?: "—") }
        val known = values.indices.filter { values[it] != null }
        val marks = setOfNotNull(known.maxByOrNull { values[it]!! }, known.minByOrNull { values[it]!! }, series.grid.index(atMs = nowMs))
        return ScrubTrack(series.grid, picture.domain, values, tags = tags, landmarks = marks, limit = series.grid.index(atMs = nowMs))
    }

    companion object {
        private const val MIN = 60_000.0
        private const val QUARTER = 15 * MIN

        fun make(nowMs: Double, clock: ZoneClock): GalleryDay {
            val start = clock.startOfDayMs(nowMs)
            val end = clock.plusDaysMs(start, 1)
            val house = SimulatedHouse()
            val battery = ArrayList<ChartSample>()
            val solar = ArrayList<ChartSample>()
            // Five-minute means from midnight to five minutes ago.
            var t = start
            val liveFrom = nowMs - 300_000
            while (t + 5 * MIN <= liveFrom) {
                var b = 0.0
                var s = 0.0
                for (k in 0 until 5) {
                    house.step(t + k * MIN, MIN)
                    b += house.batteryW
                    s += house.pvW
                }
                // Whole hours, as the day's chart shows them.
                val h = kotlin.math.floor((t - start) / 3_600_000) - kotlin.math.floor((nowMs - start) / 3_600_000)
                when (h) {
                    // No record five hours back: a dotted baseline.
                    -5.0 -> {
                        battery.add(ChartSample(t, null))
                        solar.add(ChartSample(t, null))
                    }
                    // On its way two hours back: a hatch.
                    -2.0 -> {
                        battery.add(ChartSample(t, null, fetching = true))
                        solar.add(ChartSample(t, null, fetching = true))
                    }
                    else -> {
                        battery.add(ChartSample(t, b / 5))
                        solar.add(ChartSample(t, s / 5))
                    }
                }
                t += 5 * MIN
            }
            // A reading a second for the last five minutes: the first minute
            // from before this launch, and a silence of 40 s the line does
            // not join.
            val live = ArrayList<LiveSample>()
            while (t < nowMs) {
                house.step(t, 1_000.0)
                val ago = nowMs - t
                if (ago !in 150_000.0..190_000.0) live.add(LiveSample(t, house.batteryW, seen = ago < 240_000))
                t += 1_000
            }
            // What the same house goes on to do after now, by the quarter.
            val ahead = SimulatedHouse()
            val plan = ArrayList<AheadPicture.Mark>()
            val sun = ArrayList<AheadPicture.Mark>()
            var a = start
            while (a < end) {
                var b = 0.0
                var s = 0.0
                for (k in 0 until 15) {
                    ahead.step(a + k * MIN, MIN)
                    b += ahead.batteryW
                    s += ahead.pvW
                }
                if (a + QUARTER > nowMs) {
                    plan.add(AheadPicture.Mark(a, a + QUARTER, (b / 15 / 100).let { kotlin.math.round(it) * 100 }))
                    sun.add(AheadPicture.Mark(a, a + QUARTER, s / 15))
                }
                a += QUARTER
            }
            // The price by the quarter, today and tomorrow; from one to half
            // past two at night it is below zero, as a windy night can be.
            val prices = (0 until 2 * 96).map { i ->
                val at = start + i * QUARTER
                val h = ((at - clock.startOfDayMs(at)) / 3_600_000)
                val minor = if (h >= 1 && h < 2.5) -4.0 - (i % 3) else house.priceAt(at + QUARTER / 2)
                PriceSlot(startMs = at, durationMs = QUARTER, spotMinor = minor, totalMinor = minor)
            }
            return GalleryDay(nowMs, house, battery, solar, plan, sun, live, prices)
        }
    }
}
