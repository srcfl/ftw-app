package energy.ftw.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.Theme
import energy.ftw.kit.state.SiteModel
import energy.ftw.shared.charts.PlanPass

/**
 * The three figures for the pass a tap chose, under Now's strip and under
 * the plan: when it runs, what it does to the level, and the price it
 * meets. Each a mono title, a figure and a line, with space between them
 * and no borders. The first title takes the pass's colour; a plan that is
 * old reads in ink3. It swaps with the pass, with no animation, so a tap
 * answers at once. Where the three do not fit side by side, as at the
 * largest text sizes, they stand one under another rather than end in "…".
 */
@Composable
internal fun PassFigures(pass: PlanPass, grey: Boolean = false, levelNow: Double? = null) {
    val figures = remember(pass, levelNow) { pass.figures(levelNow) }
    Fits(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = pass.spoken },
        probe = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { figures.forEach { Column(it, grey, trailing = false, oneLine = true) } }
        },
        wide = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                figures.forEachIndexed { i, f ->
                    Column(Modifier.weight(1f), horizontalAlignment = if (i == 2) Alignment.End else Alignment.Start) { Column(f, grey, trailing = i == 2, oneLine = true) }
                }
            }
        },
        narrow = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                figures.forEach { Column(it, grey, trailing = false, oneLine = false) }
            }
        },
    )
}

@Composable
private fun Column(f: PlanPass.Figure, grey: Boolean, trailing: Boolean, oneLine: Boolean) {
    Column(horizontalAlignment = if (trailing) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        val lines = if (oneLine) 1 else Int.MAX_VALUE
        Text(f.title, style = Theme.mono().copy(letterSpacing = 0.5.sp), color = if (grey) Theme.ink3 else tint(f.tint), maxLines = lines, overflow = TextOverflow.Clip)
        Text(f.value, style = Theme.figure(21.sp), color = if (grey) Theme.ink3 else Theme.ink, maxLines = lines, overflow = TextOverflow.Clip)
        Text(f.sub, style = MaterialTheme.typography.bodySmall, color = if (grey) Theme.ink3 else Theme.ink2, maxLines = lines, overflow = TextOverflow.Clip)
    }
}

@Composable
private fun tint(t: PlanPass.Figure.Tint): Color = when (t) {
    PlanPass.Figure.Tint.GIVES -> Theme.gives
    PlanPass.Figure.Tint.STORES -> Theme.stores
    PlanPass.Figure.Tint.CAR -> Theme.car
    PlanPass.Figure.Tint.INK -> Theme.ink2
}

/**
 * The figures with the battery's level now. Only this reads the site, so
 * a reading recomposes the figures, and only when the whole percent moves.
 */
@Composable
internal fun LevelNowFigures(pass: PlanPass, grey: Boolean = false, site: SiteModel? = null) {
    val level by remember(site) { derivedStateOf { site?.socPercent } }
    PassFigures(pass, grey, level)
}

/**
 * SwiftUI's `ViewThatFits(in: .horizontal)` of two: [wide] when [probe],
 * its content at its own width, fits, else [narrow].
 */
@Composable
internal fun Fits(modifier: Modifier = Modifier, probe: (@Composable () -> Unit)? = null, wide: @Composable () -> Unit, narrow: @Composable () -> Unit) {
    SubcomposeLayout(modifier) { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val probe = subcompose("probe", probe ?: wide).map { it.measure(Constraints()) }
        val needed = probe.maxOfOrNull { it.width } ?: 0
        val chosen = if (needed <= constraints.maxWidth) subcompose("wide", wide) else subcompose("narrow", narrow)
        val placeables = chosen.map { it.measure(loose) }
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth else placeables.maxOfOrNull { it.width } ?: 0
        val h = placeables.maxOfOrNull { it.height } ?: 0
        layout(w, h) { placeables.forEach { it.place(0, 0) } }
    }
}
