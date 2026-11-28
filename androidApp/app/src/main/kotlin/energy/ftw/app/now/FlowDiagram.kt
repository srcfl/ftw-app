package energy.ftw.app.now

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.Symbol
import energy.ftw.charts.FtwFonts
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Flow
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.FlowPlan
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.NodeReading
import energy.ftw.kit.state.RingGeometry
import energy.ftw.shared.PowerFormat
import kotlin.math.max
import kotlin.math.min

/**
 * The home and what flows through it, as the box's own dashboard lays it
 * out: the sun top left, the battery top right, the grid bottom left, the
 * car bottom right, and the home's own use in the middle of the ring. A
 * node whose partner across the middle is missing moves onto the middle
 * axis (`FlowPlan`). Each node is text on the ground, with no box.
 *
 * A reading recomposes the labels whose reading changed and hands the ring
 * its new targets; the ring's frames never come back here.
 *
 * The car is a door: a tap opens the car view ([onCar]), with Charge now
 * at its foot (xorath, 6 Nov 2026), and a long press offers each of
 * Charge now, Pause and Back to the plan that is not what the charger
 * does already ([car]). Every other node, the home's use in the middle
 * too, opens its own view ([onNode]).
 */
@Composable
internal fun FlowDiagram(
    readings: List<NodeReading>,
    readingAt: Double?,
    modifier: Modifier = Modifier,
    onCar: (() -> Unit)? = null,
    car: CarActions? = null,
    onNode: ((EnergyNode) -> Unit)? = null,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val width = maxWidth.value.toDouble()
        val height = maxHeight.value.toDouble()
        val nodes = remember(readings) { readings.map { it.node } }
        val labelWidth = nodeWidth(width)
        val label = with(density) { RingGeometry.labelHeight(NAME.toDp().value.toDouble(), FIGURE.toDp().value.toDouble(), WORD.toDp().value.toDouble()) }
        val axis = nodes.any { FlowPlan.spot(it, nodes).let { s -> s == FlowPlan.Spot.TOP || s == FlowPlan.Spot.BOTTOM } }
        val ring = remember(width, height, label, labelWidth, axis) { RingGeometry.of(width, height, label, labelWidth, axis) }
        val palette = Theme.palette
        val arcs = remember(readings, palette) {
            readings.filter { it.node != EnergyNode.HOME }.map { r ->
                RingArcSpec(Flow.BeamTarget(r), FlowPlan.spot(r.node, nodes), NodeLook.hue(r, palette).toArgb())
            }
        }
        // The ring's Canvas holds the ring and the room its glow spreads into.
        FlowRing(arcs, readingAt, ring, Modifier.align(Alignment.Center).size((ring.diameter + 10 * ring.thickness).dp))
        // The labels sit in the corners of a box just tall enough that none
        // of them touches the ring. Each has a fixed frame, so nothing moves
        // when a word or a figure changes width.
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(ring.box.dp)) {
            for (r in readings) {
                if (r.node == EnergyNode.HOME) continue
                key(r.node) {
                    val spot = FlowPlan.spot(r.node, nodes)
                    val place = Modifier.align(spot.alignment()).width(labelWidth.dp)
                    if (r.node == EnergyNode.CAR && onCar != null) {
                        CarDoor(onCar, car, place) { NodeLabel(r, spot, ring.labelScale.toFloat(), Modifier.fillMaxWidth()) }
                    } else if (onNode != null) {
                        NodeDoor(r.node, onNode, place) { NodeLabel(r, spot, ring.labelScale.toFloat(), Modifier.fillMaxWidth()) }
                    } else {
                        NodeLabel(r, spot, ring.labelScale.toFloat(), place)
                    }
                }
            }
        }
        readings.firstOrNull { it.node == EnergyNode.HOME }?.let { home ->
            if (onNode != null) {
                NodeDoor(EnergyNode.HOME, onNode, Modifier.align(Alignment.Center)) { HubLabel(home, ring.hub.dp, Modifier) }
            } else {
                HubLabel(home, ring.hub.dp, Modifier.align(Alignment.Center))
            }
        }
    }
}

/**
 * What a long press on the car can do: each of Charge now, Pause and Back
 * to the plan that is not what the charger does already. Null when there
 * is no car plugged in or this phone may not command it.
 */
internal class CarActions(
    val chargeNow: (() -> Unit)?,
    val pause: (() -> Unit)?,
    val backToPlan: (() -> Unit)?,
)

/** A node's corner, or the home in the middle, as a door into its own view. */
@Composable
private fun NodeDoor(node: EnergyNode, open: (EnergyNode) -> Unit, modifier: Modifier, label: @Composable () -> Unit) {
    Box(modifier.testTag("now.ring.${node.raw}").clickable(role = Role.Button, onClickLabel = node.title) { open(node) }) { label() }
}

/** The car's corner as a door, with its long-press menu where there is something to offer. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CarDoor(open: () -> Unit, actions: CarActions?, modifier: Modifier, label: @Composable () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(
        modifier.testTag("now.ring.car").combinedClickable(
            role = Role.Button,
            onClickLabel = NodeWords.text("Car"),
            onLongClick = if (actions != null) ({ menu = true }) else null,
            onClick = open,
        ),
    ) {
        label()
        if (actions != null) {
            DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = Theme.raised) {
                for ((title, symbol, run) in listOf(
                    Triple(NodeWords.text("Charge now"), Symbol.BOLT_FILL, actions.chargeNow),
                    Triple(NodeWords.text("Pause"), Symbol.PAUSE_FILL, actions.pause),
                    Triple(NodeWords.text("Back to the plan"), Symbol.PLAN_CLOCK, actions.backToPlan),
                )) {
                    if (run == null) continue
                    DropdownMenuItem(
                        text = { Text(title, color = Theme.ink) },
                        leadingIcon = { Icon(symbol.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menu = false
                            run()
                        },
                    )
                }
            }
        }
    }
}

/** A corner label's width: 38 % of the flow, from 92 dp to 140 dp. */
internal fun nodeWidth(width: Double): Double = min(140.0, max(92.0, width * 0.38))

/** The label's type sizes at the default font scale, as on iPhone. */
private val NAME = 15.sp
private val FIGURE = 30.sp
private val UNIT = 15.sp
private val WORD = 14.sp

/** The name stops growing here, as on iPhone; the figure grows on. */
private val NAME_MOST = 18.dp

private fun FlowPlan.Spot.alignment(): Alignment = when (this) {
    FlowPlan.Spot.TOP_LEADING -> Alignment.TopStart
    FlowPlan.Spot.TOP_TRAILING -> Alignment.TopEnd
    FlowPlan.Spot.BOTTOM_LEADING -> Alignment.BottomStart
    FlowPlan.Spot.BOTTOM_TRAILING -> Alignment.BottomEnd
    FlowPlan.Spot.TOP -> Alignment.TopCenter
    FlowPlan.Spot.BOTTOM -> Alignment.BottomCenter
    FlowPlan.Spot.CENTER -> Alignment.Center
}

private fun FlowPlan.Spot.horizontal(): Alignment.Horizontal =
    if (leading) Alignment.Start else if (trailing) Alignment.End else Alignment.CenterHorizontally

private fun FlowPlan.Spot.textAlign(): TextAlign = if (leading) TextAlign.Start else if (trailing) TextAlign.End else TextAlign.Center

/**
 * One node of the flow in three fixed rows: the symbol and name in its
 * energy's colour, the figure, and what it does with the battery's or the
 * car's level beside it. Every row is kept, filled or not, so nothing moves
 * when a word or a level arrives. Light means live: a node the box has not
 * confirmed live is ink, its name and symbol too, and the status line says
 * how old. The colours cross over on the app's spring.
 */
@Composable
private fun NodeLabel(r: NodeReading, spot: FlowPlan.Spot, scale: Float, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val live = r.freshness.live
    val nameColor by animateColorAsState(if (live) NodeLook.hue(r, Theme.palette) else Theme.ink2, Theme.spring(), label = "name")
    val figureColor by animateColorAsState(if (r.watts == null || !live) Theme.ink2 else Theme.ink, Theme.spring(), label = "figure")
    val wordColor by animateColorAsState(if (live) Theme.ink2 else Theme.ink3, Theme.spring(), label = "word")
    val name = with(density) { minOf(NAME.toDp(), NAME_MOST).toSp() } * scale
    val symbol = NodeLook.symbol(r.node, r.levelPct, r.flowing)
    Column(
        modifier.clearAndSetSemantics { contentDescription = "${r.node.title}, ${NodeLook.spoken(r)}" },
        horizontalAlignment = spot.horizontal(),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val icon = with(density) { name.toDp() }
            // The symbol on the outer side: before the name on the left,
            // after it on the right.
            if (!spot.trailing) {
                Icon(NodeSymbols.of(symbol), contentDescription = null, tint = nameColor, modifier = Modifier.size(icon))
                Spacer(Modifier.width(5.dp))
            }
            BasicText(
                r.node.title,
                style = TextStyle(fontFamily = FtwFonts.figure, fontSize = name, fontWeight = FontWeight.SemiBold, color = nameColor),
                maxLines = 1,
            )
            if (spot.trailing) {
                Spacer(Modifier.width(5.dp))
                Icon(NodeSymbols.of(symbol), contentDescription = null, tint = nameColor, modifier = Modifier.size(icon))
            }
        }
        NodeValue(r.watts, FIGURE * scale, UNIT * scale, figureColor)
        val word = WORD * scale
        BasicText(
            NodeLook.doing(r),
            style = TextStyle(fontFamily = FtwFonts.figure, fontSize = word, color = wordColor, textAlign = spot.textAlign(), fontFeatureSettings = "tnum"),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = word * 0.8f, maxFontSize = word, stepSize = 0.5.sp),
        )
    }
}

/** "630 W", "7.2 kW": the figure rolls when its digits change, the unit beside it in ink2. */
@Composable
private fun NodeValue(watts: Double?, size: androidx.compose.ui.unit.TextUnit, unit: androidx.compose.ui.unit.TextUnit, color: Color) {
    val shown = rememberShownWatts(watts)
    val figure = Theme.figure(size)
    val unitStyle = TextStyle(fontFamily = FtwFonts.figure, fontSize = unit, fontWeight = FontWeight.Medium)
    // The unit stands on the figure's baseline. Rolling digits have no
    // steady baseline of their own, so the row aligns the bottoms and lifts
    // the unit by the difference in what hangs under each baseline.
    val measurer = rememberTextMeasurer()
    val lift = remember(figure, unitStyle) {
        val f = measurer.measure("0", figure)
        val u = measurer.measure("W", unitStyle)
        max(0f, (f.size.height - f.lastBaseline) - (u.size.height - u.lastBaseline))
    }
    Row(verticalAlignment = Alignment.Bottom) {
        if (shown == null) {
            Text("—", style = figure, color = color, maxLines = 1)
        } else {
            val parts = PowerFormat.parts(shown)
            RollingText(AppWords.decimal(parts.text), shown, figure, color)
            Crossfade(parts.unit, Modifier.padding(bottom = with(LocalDensity.current) { lift.toDp() }), animationSpec = Theme.spring(), label = "unit") { u ->
                Text(" $u", style = unitStyle, color = Theme.ink2, maxLines = 1)
            }
        }
    }
}

/**
 * The home in the middle of the ring, everything it uses right now: its
 * symbol, the figure, its unit and its name, inside a thin circle of ink.
 * The type grows with the text up to what the circle holds, and a small
 * circle leaves the symbol out, so the figure is never cut.
 */
@Composable
private fun HubLabel(r: NodeReading, diameter: Dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val live = r.freshness.live
    val figure = with(density) { minOf(44.sp.toDp(), diameter * 0.38f).toSp() }
    val word = with(density) { minOf(13.sp.toDp(), diameter * 0.12f).toSp() }
    val shown = rememberShownWatts(r.watts)
    val figureColor by animateColorAsState(if (r.watts == null || !live) Theme.ink2 else Theme.ink, Theme.spring(), label = "hub")
    val parts = shown?.let { PowerFormat.parts(it) }
    Column(
        modifier
            .size(diameter)
            .border(1.dp, Theme.ink.copy(alpha = 0.16f), CircleShape)
            .padding(horizontal = 10.dp)
            .clearAndSetSemantics { contentDescription = "${EnergyNode.HOME.title}, ${NodeLook.spoken(r)}" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (diameter >= 110.dp) {
            val icon = with(density) { (word * 1.25f).toDp() }
            Icon(NodeSymbols.of(NodeLook.Symbol.HOME), contentDescription = null, tint = Theme.ink2, modifier = Modifier.padding(bottom = 2.dp).size(icon))
        }
        val style = Theme.figure(figure).copy(letterSpacing = (-1).sp)
        if (parts == null) {
            Text("—", style = style, color = figureColor, maxLines = 1)
        } else {
            RollingText(AppWords.decimal(parts.text), shown, style, figureColor)
        }
        Crossfade(parts?.unit ?: "W", animationSpec = Theme.spring(), label = "unit") { u ->
            Text(u, style = TextStyle(fontFamily = FtwFonts.figure, fontSize = word, fontWeight = FontWeight.Medium), color = Theme.ink2, maxLines = 1)
        }
        Text(EnergyNode.HOME.title, style = TextStyle(fontFamily = FtwFonts.figure, fontSize = word), color = Theme.ink2, maxLines = 1)
    }
}
