package energy.ftw.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.TextCap
import energy.ftw.charts.Theme
import energy.ftw.kit.state.GridPhases

/**
 * The grid's one extra row: L1, L2 and L3 as 10-cell meters against the
 * main fuse, each with its current, and the phase nearest the fuse a
 * weight heavier. The inverse tag stays the finger's. Absent when the box
 * sends no phases. While they are not live the row keeps its room and
 * shows no number. On iPhone it stands in the grid's node view, which
 * comes to Android with the node views (A5).
 */
@Composable
internal fun GridPhasesRow(phases: GridPhases, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.fontScale
    val accessibility = scale >= ACCESSIBILITY_SCALE
    TextCap(MONO_CAP) {
        Column(
            modifier.fillMaxWidth().clearAndSetSemantics {
                contentDescription = phases.kicker
                stateDescription = phases.spoken
            },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(phases.kicker, style = Theme.mono(11.sp).copy(letterSpacing = 0.5.sp), color = Theme.ink3)
            // Three on one line at the largest standard size: the decimal
            // goes, never the figure.
            val decimals = if (scale >= XXX_LARGE && !accessibility) 0 else 1
            val meters: @Composable (Modifier) -> Unit = { m ->
                phases.phases.forEachIndexed { i, phase ->
                    PhaseMeter(phase, phases.reading(phase, decimals), nearest = i == phases.nearest, live = phases.live, modifier = m)
                }
            }
            if (accessibility) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { meters(Modifier.fillMaxWidth()) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { RowMeters(phases, decimals) }
            }
        }
    }
}

@Composable
private fun RowScope.RowMeters(phases: GridPhases, decimals: Int) {
    phases.phases.forEachIndexed { i, phase ->
        PhaseMeter(phase, phases.reading(phase, decimals), nearest = i == phases.nearest, live = phases.live, modifier = Modifier.weight(1f))
    }
}

/** One phase: `L2 6,0 A` over its meter, a cell for each tenth of the fuse. */
@Composable
private fun PhaseMeter(phase: GridPhases.Phase, reading: String, nearest: Boolean, live: Boolean, modifier: Modifier = Modifier) {
    val weight by animateFloatAsState(if (nearest) 1f else 0f, Theme.spring(), label = "nearest")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                phase.name,
                style = Theme.mono(13.sp, if (weight > 0.5f) FontWeight.Bold else FontWeight.Normal),
                color = if (nearest) Theme.ink else Theme.ink2,
                maxLines = 1,
            )
            Text(reading, style = Theme.figure(13.sp, if (nearest) FontWeight.SemiBold else FontWeight.Normal), color = if (live) Theme.ink else Theme.ink3, maxLines = 1)
        }
        CellMeter(pct = (phase.ofFuse ?: 0.0) * 100, tint = Theme.grid, live = live, modifier = Modifier.widthIn(max = 96.dp).fillMaxWidth().height(4.dp))
    }
}

/** About iOS's xxxLarge, where the decimal goes. */
private const val XXX_LARGE = 1.35f

/** About iOS's first accessibility size, where the row stacks. */
private const val ACCESSIBILITY_SCALE = 1.6f

/** The row stops growing at accessibility1, as the iPhone caps it. */
private const val MONO_CAP = 1.8f
