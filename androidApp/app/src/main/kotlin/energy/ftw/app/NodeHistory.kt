package energy.ftw.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.ScrubHaptics
import energy.ftw.charts.ScrubModel
import energy.ftw.charts.Theme
import energy.ftw.charts.TraceLook
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.SeriesPick
import energy.ftw.shared.charts.AheadPicture
import energy.ftw.shared.charts.ChartSample
import energy.ftw.shared.charts.TimelineReading
import kotlin.math.max

// The twin of appleApp/FTW/UI/NodeHistory.swift: which series a chart
// shows, the chips that choose them, each node's colours on a chart, the
// words a finger reads, and the stored past and the plan the timeline
// draws.

/** The series a node's history shows, per chart kind, kept per viewer. The node's own series first; at least one always stays. */
internal object SeriesChoice {
    fun key(node: EnergyNode): String = "ftw.chart.series.${node.raw}"

    fun load(context: Context, node: EnergyNode): List<EnergyNode> = SeriesPick.read(PreferencesDefaults.of(context).string(key(node)), own = node)

    fun save(context: Context, series: List<EnergyNode>, node: EnergyNode) {
        PreferencesDefaults.of(context).set(key(node), series.joinToString(",") { it.raw })
    }
}

/**
 * Quiet chips for the series a history can show: on, a series speaks in
 * its colour with a short stroke, the line it draws; off, it is ink with
 * an empty stroke. Never a dot: a filled or hollow dot is the status
 * line's word for live and not live. A tap adds or takes away a series,
 * and the last one stays.
 */
@Composable
internal fun SeriesChips(own: EnergyNode, available: List<EnergyNode>, chosen: List<EnergyNode>, choose: (List<EnergyNode>) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (node in available) {
            val on = node in chosen
            val color = NodeChartLook.color(node)
            Row(
                Modifier
                    .defaultMinSize(minHeight = 28.dp)
                    .clickable(role = Role.Button) {
                        val next = SeriesPick.toggled(chosen, node, own)
                        if (next == chosen) return@clickable
                        choose(next)
                        SeriesChoice.save(context, next, own)
                        view.performHapticFeedback(ScrubHaptics.constant(ScrubHaptics.Kind.SELECTION))
                    }
                    .semantics {
                        contentDescription = node.title
                        selected = on
                    }
                    .testTag("chart.series.${node.raw}")
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(width = 10.dp, height = 3.dp)
                        .then(if (on) Modifier.background(color, CircleShape) else Modifier.border(1.dp, Theme.ink3, CircleShape)),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    node.caps,
                    style = Theme.mono(10.5.sp, FontWeight.Medium).copy(letterSpacing = 0.5.sp),
                    color = if (on) color else Theme.ink3,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * One colour pair per node, for every chart of it.
 *
 * On a chart gold is the sun's, as it is on the dial. The sun's curve and
 * the battery giving power are both warm, and a tester read one as the
 * other, so the battery runs in cyan both ways here, as the grid runs in
 * magenta both ways: the side of zero and the word say which way it goes.
 * Now's ring and strip keep gold, where no sun curve is drawn beside it.
 */
internal object NodeChartLook {
    @Composable
    fun color(node: EnergyNode): Color = when (node) {
        EnergyNode.SOLAR -> Theme.solar
        EnergyNode.BATTERY -> Theme.stores
        EnergyNode.HOME -> Theme.ink
        EnergyNode.GRID -> Theme.grid
        EnergyNode.CAR -> Theme.car
    }

    @Composable
    fun look(node: EnergyNode): TraceLook {
        val words = node.directions
        return when (node) {
            EnergyNode.BATTERY, EnergyNode.GRID -> {
                val c = color(node)
                TraceLook(c, c, words?.let { "↑ " + it.up.uppercase() }, words?.let { "↓ " + it.down.uppercase() })
            }
            else -> TraceLook(color(node), color(node))
        }
    }
}

/**
 * The words for the slot under a finger, made once per change of data,
 * so the line under the chart and the hero cost a lookup per slot.
 */
@Stable
internal class PeriodText {
    /**
     * What the hero says under a finger, as on the live trace: the node's
     * own value and "14:30–15:00 · charging". No watts over a hole.
     */
    data class Hero(
        val watts: Double?,
        val signed: Double,
        val word: String,
        /** The series the value came from, when it is not the view's own. */
        val node: EnergyNode? = null,
    )

    var slots: List<String> by mutableStateOf(emptyList())
        private set
    var heroes: List<Hero> by mutableStateOf(emptyList())
        private set

    fun set(slots: List<String>, heroes: List<Hero> = emptyList()) {
        this.slots = slots
        this.heroes = heroes
    }

    fun text(scrub: ScrubModel): String? = scrub.index?.let { slots.getOrNull(it) }

    fun hero(scrub: ScrubModel): Hero? = scrub.index?.let { heroes.getOrNull(it) }
}

/** Shared inputs for the continuous node timeline. */
internal object NodeHistory {
    /** What comes after now: the box's plan for the battery and the grid, its forecast for the sun and the home, each charger's windows for the car. */
    fun ahead(node: EnergyNode, home: HomeModels, nowMs: Double): TimelineReading.Ahead? {
        val plan = home.nodes.plan
        val marks: List<AheadPicture.Mark>
        var kind = AheadPicture.Kind.PLAN
        when (node) {
            EnergyNode.BATTERY, EnergyNode.GRID ->
                marks = (plan.plan?.slots ?: emptyList()).filter { it.endMs > nowMs }.map {
                    AheadPicture.Mark(it.startMs, it.endMs, if (node == EnergyNode.BATTERY) it.batteryW else it.gridW)
                }
            EnergyNode.SOLAR, EnergyNode.HOME -> {
                kind = AheadPicture.Kind.FORECAST
                marks = plan.forecast.filter { it.startMs + it.durationMs > nowMs }.map {
                    AheadPicture.Mark(it.startMs, it.startMs + it.durationMs, if (node == EnergyNode.SOLAR) it.pvW else it.loadW)
                }
            }
            EnergyNode.CAR -> {
                val lps = home.loadpoints
                marks = lps.points.flatMap { lp ->
                    (lps.windows[lp.id] ?: lp.planWindows).filter { it.toMs > nowMs }.map { w ->
                        AheadPicture.Mark(w.fromMs, w.toMs, w.peakW ?: ((w.energyWh ?: 0.0) * 3_600_000 / max(1.0, w.toMs - w.fromMs)))
                    }
                }
            }
        }
        return if (marks.isEmpty()) null else TimelineReading.Ahead(kind, marks)
    }

    /**
     * The box's power means at their stored step. The car's ledger is
     * hourly; those means stay hourly, including while zoomed in.
     */
    fun samples(node: EnergyNode, home: HomeModels, fromMs: Double): List<ChartSample> {
        if (node == EnergyNode.CAR) {
            val car = home.nodes.carEnergy
            if (!car.loaded) return emptyList()
            return car.hours.filter { it.startMs + it.lenMs > fromMs }.map { h -> ChartSample(h.startMs, h.wh * 3_600_000 / max(1.0, h.lenMs)) }
        }
        return home.nodes.history.samples(node, fromMs).map { ChartSample(it.startMs, it.watts, fetching = it.fetching) }
    }
}
