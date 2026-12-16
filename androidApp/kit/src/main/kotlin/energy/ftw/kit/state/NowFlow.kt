package energy.ftw.kit.state

import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Flow
import energy.ftw.kit.rounded
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SourceState
import energy.ftw.shared.charts.PlanStrip
import energy.ftw.wire.protocol.Contract
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What Now draws for each node: the reading as a magnitude with a word for
 * its direction, its colour by role and direction, and whether it is live.
 * From lane 0 alone, so it moves with the stream and asks nothing.
 */
public data class NodeReading(
    val node: EnergyNode,
    /**
     * Watts as shown: never signed, the direction is in [word]. Null when
     * the box sends no such field.
     */
    val watts: Double?,
    val word: String,
    val tone: Flow.Tone,
    /** Power flows toward the home. Decides which way the light runs. */
    val towardHome: Boolean,
    /** The battery's charge, or the car's level, in percent. */
    val levelPct: Double?,
    /** The car's level is FTW's assumption, not a reading. */
    val levelAssumed: Boolean,
    val freshness: NodeFreshness,
) {
    public val id: EnergyNode get() = node

    /** Above the idle line: worth a beam of light. */
    public val flowing: Boolean get() = (watts ?: 0.0) > Flow.IDLE_W
}

/** Now's nodes from the stream. */
public object NowFlow {
    /** The car's level as Now shows it: the figure and whether FTW assumes it. */
    public data class CarLevel(val pct: Double, val assumed: Boolean)

    /**
     * The nodes Now draws, in its order. Grid and home stay visible so a
     * missing meter or qualified load reads as unknown. Any other node the
     * box sends no field for is left out rather than drawn at zero, unless
     * the home is [known] to have it.
     */
    public fun nodes(fields: Map<Int, Double>, hasCar: Boolean, known: List<EnergyNode> = emptyList()): List<EnergyNode> =
        EnergyNode.entries.filter { node ->
            node == EnergyNode.GRID || node == EnergyNode.HOME || fields[node.fid] != null ||
                (node == EnergyNode.CAR && hasCar) || node in known
        }

    /**
     * Whether [value] is the 0 the box sends for a device it has not read
     * once since it started, as one just added: no reading, not 0 W.
     */
    internal fun isPlaceholder(value: Double, f: NodeFreshness): Boolean = value == 0.0 && f.srcState == SourceState.NEVER

    /**
     * The box answers and has not read one of its devices yet, as for the
     * first seconds after the first was added.
     */
    public fun nothingReadYet(site: SiteModel): Boolean = nothingReadYet(site.session.fields) { site.freshness(it) }

    internal fun nothingReadYet(fields: Map<Int, Double>, freshness: (Int) -> NodeFreshness): Boolean {
        val nodes = EnergyNode.entries.filter { it != EnergyNode.HOME && fields[it.fid] != null }
        return nodes.isNotEmpty() && nodes.all { isPlaceholder(fields[it.fid] ?: 0.0, freshness(it.fid)) }
    }

    /** One reading per node the home has. A node with no reading says so. */
    public fun readings(
        fields: Map<Int, Double>,
        freshness: (Int) -> NodeFreshness,
        carLevel: CarLevel? = null,
        hasCar: Boolean = false,
        known: List<EnergyNode> = emptyList(),
    ): List<NodeReading> = nodes(fields, hasCar, known).map { node ->
        val fresh = freshness(node.fid)
        // The home's use is calculated and has no device of its own.
        val unread = node != EnergyNode.HOME && fields[node.fid]?.let { isPlaceholder(it, fresh) } == true
        val raw = if (unread) null else fields[node.fid]
        val w = raw ?: 0.0
        val shown = abs(node.shown(w))
        val idle = abs(w) <= Flow.IDLE_W
        var toward = true
        var level: Double? = null
        val word: String
        val tone: Flow.Tone
        when (node) {
            EnergyNode.SOLAR -> {
                word = if (idle) NodeWords.text("resting") else NodeWords.text("producing")
                tone = Flow.tone(Flow.Role.PV, w)
            }
            EnergyNode.BATTERY -> {
                word = if (idle) {
                    NodeWords.text("resting")
                } else if (w > 0) {
                    NodeWords.text("charging")
                } else {
                    NodeWords.text("discharging")
                }
                tone = Flow.tone(Flow.Role.BATTERY, w)
                toward = w < 0
                level = if (unread) null else fields[Contract.FID.BATTERY_SOC]?.let { (it / 10).rounded() }
            }
            EnergyNode.HOME -> {
                word = NodeWords.text("using")
                tone = Flow.Tone.HOUSE
                toward = false
            }
            EnergyNode.GRID -> {
                word = if (raw == null) {
                    NodeWords.text("no reading")
                } else if (idle) {
                    NodeWords.text("balanced")
                } else if (w > 0) {
                    NodeWords.text("buying")
                } else {
                    NodeWords.text("selling")
                }
                tone = Flow.tone(Flow.Role.GRID, raw)
                toward = w >= 0
            }
            EnergyNode.CAR -> {
                word = if (idle) NodeWords.text("resting") else NodeWords.text("charging")
                // The car keeps its colour; the word and the light say it
                // charges.
                tone = Flow.Tone.EV
                toward = false
                level = carLevel?.pct
            }
        }
        NodeReading(
            node = node,
            watts = if (raw == null) null else shown,
            word = if (raw == null) NodeWords.text("no reading") else word,
            tone = tone,
            towardHome = toward,
            levelPct = level,
            levelAssumed = node == EnergyNode.CAR && (carLevel?.assumed ?: false),
            freshness = fresh,
        )
    }

    /**
     * The shape of Now before the box has ever answered: every corner and
     * the home, with no figure and no word, so the first reading fills the
     * drawing in place rather than building it.
     */
    public val skeleton: List<NodeReading> = EnergyNode.entries.map { node ->
        NodeReading(
            node = node, watts = null, word = "", tone = Flow.Tone.MUTED, towardHome = true, levelPct = null, levelAssumed = false,
            freshness = NodeFreshness(CarrierKind.NONE, SourceState.NEVER, null, null),
        )
    }

    /**
     * Now's nodes from the stream, with the car's charger watts where the
     * stream leaves them out: the last the box said, dated by its read and
     * never an invented 0 W. Before this run's first reading, the nodes the
     * last launch drew keep their places.
     */
    public fun readings(site: SiteModel, loadpoints: LoadpointsModel): List<NodeReading> {
        val points = loadpoints.points
        val chargeW = Flow.loadpointChargeW(points)
        var fields = site.session.fields
        val wire = fields[Contract.FID.EV_W]
        // The charger can supply its own display reading when fresh, or
        // alongside a cached stream. It never changes Core's house load.
        if (!loadpoints.stale || site.lastFrameAtMs == null) {
            fields = Flow.withLoadpointEV(fields, chargeW)
        }
        if (fields[Contract.FID.EV_W] == null && points.isNotEmpty()) fields = fields + (Contract.FID.EV_W to chargeW)
        val fromCharger = fields[Contract.FID.EV_W] != wire
        val car = loadpoints.carLevel
        return readings(
            fields = fields,
            freshness = { fid -> if (fid == Contract.FID.EV_W && fromCharger) loadpoints.freshness else site.freshness(fid) },
            carLevel = car?.let {
                CarLevel(it.pct, it.origin == EVText.Level.Origin.ASSUMED || it.origin == EVText.Level.Origin.UNCONFIRMED)
            },
            hasCar = points.isNotEmpty(),
            known = if (site.lastFrameAtMs == null) site.kept?.nodes ?: emptyList() else emptyList(),
        )
    }
}

/**
 * Where the flow goes on Now, from the height there is: 60 % of the room
 * between the bar and the plan, never less than 232 dp and never more than
 * 420 dp, centred in that room so the ground above and below it match. The
 * price row of the plan's strip takes 60 % of the ground the flow leaves,
 * from 20 dp up to 140 dp, so a day's prices read as a chart (xorath,
 * 20 Nov 2026: at about 50 dp the bars were too low to get a feeling for
 * the day). Then the flow takes the ground past 32 dp above it and below
 * it, up to its cap, so the ring grows into room that would stand empty
 * (Fredrik, 21 Nov 2026: with the taller price row the ring could be a
 * little bigger). A function of the screen and the home's shape alone, so
 * nothing on the page moves when data arrives. All lengths in dp.
 */
public data class NowLayout(
    val flow: Double,
    /** From the top of the room to the top of the flow. */
    val above: Double,
    /** The height of the strip's price row. */
    val price: Double,
) {
    /** What the price row adds to the strip at its least. */
    public val grow: Double get() = price - MIN_PRICE

    public companion object {
        public const val MIN_FLOW: Double = 232.0

        /**
         * The ring and the four corners around it need the height of the
         * ring plus a label above and below it (Ring / Quiet, 24 October
         * 2026).
         */
        public const val MAX_FLOW: Double = 420.0
        public const val SHARE: Double = 0.6

        /** The least ground between the flow and the plan. */
        public const val GAP: Double = 16.0
        public const val MIN_PRICE: Double = PlanStrip.LEAST_PRICE

        /**
         * The strip takes most of the ground the flow leaves, so on a phone
         * with room the plan and its prices read as a chart.
         */
        public const val MAX_PRICE: Double = PlanStrip.MOST_PRICE
        public const val PRICE_SHARE: Double = 0.6

        /**
         * The most ground above the flow, and below it: past this the flow
         * takes it, so the ring is as large as the page allows.
         */
        public const val AIR: Double = 32.0

        /**
         * The layout for [room], the height between the bar and the plan's
         * strip at its least, with a 20 dp price row; [least] is the height
         * the home's shape needs ([FlowPlan.least]): a node on the middle
         * axis needs more than the four corners do.
         */
        public fun of(room: Double, least: Double = MIN_FLOW): NowLayout {
            val free = max(0.0, room)
            val share = min(max(0.0, free - GAP), max(least, min(MAX_FLOW, max(MIN_FLOW, free * SHARE))))
            val wanted = min(MAX_PRICE, max(MIN_PRICE, (free - share) * PRICE_SHARE))
            val price = MIN_PRICE + max(0.0, min(wanted - MIN_PRICE, free - share - GAP))
            val flow = max(share, min(MAX_FLOW, free - (price - MIN_PRICE) - 2 * AIR))
            val ground = free - flow - (price - MIN_PRICE)
            val above = max(0.0, min(ground / 2, ground - GAP))
            return NowLayout(flow, above, price)
        }
    }
}

/**
 * The ring's size and place in the flow's frame: the largest ring, up to
 * 62 % of the width, whose four corner labels clear it by 10 dp, with the
 * labels in the corners of a box ([box]) just tall enough for that. A label
 * on the axis above or below needs the most room; a corner label beside the
 * ring needs less, since the circle leaves the corners free. Where even the
 * least ring leaves the labels too little height, on the smallest phones at
 * the largest text, the labels shrink ([labelScale]) rather than touch it.
 * All lengths in dp.
 */
public data class RingGeometry(
    val centerX: Double,
    val centerY: Double,
    /** Through the middle of the arcs. */
    val diameter: Double,
    val thickness: Double,
    /** The hub's circle inside it. */
    val hub: Double,
    /** The height of the box whose corners hold the labels. */
    val box: Double,
    /** What the labels are drawn at, of their size: 1 unless they would touch the least ring. */
    val labelScale: Double,
) {
    public val radius: Double get() = diameter / 2

    public companion object {
        /** The least ring: below it the home's figure has no room. */
        public const val LEAST: Double = 120.0

        /** The least the labels shrink to; past it they may come closer. */
        public const val LEAST_SCALE: Double = 0.7

        /**
         * The ring for a flow [width] by [height], with labels [label] high
         * and [labelWidth] wide, on the middle axis when [axis].
         */
        public fun of(width: Double, height: Double, label: Double, labelWidth: Double, axis: Boolean): RingGeometry {
            // How far a label's inner edge sits from the middle, sideways:
            // none for one centred on the axis.
            val dx = if (axis) 0.0 else max(0.0, width / 2 - labelWidth)

            fun thick(d: Double): Double = max(7.0, (d * 0.042).rounded())

            fun dy(d: Double): Double {
                val reach = d / 2 + thick(d) / 2 + 10
                return if (dx < reach) sqrt(reach * reach - dx * dx) else 0.0
            }

            fun box(d: Double): Double = 2 * (dy(d) + label)
            var d = min(width * 0.62, 300.0)
            while (d > LEAST && box(d) > height) d = max(LEAST, d - 2)
            // The labels take what height the least ring leaves them.
            val room = height / 2 - dy(d)
            val labelScale = if (box(d) > height && label > 0) min(1.0, max(LEAST_SCALE, room / label)) else 1.0
            return RingGeometry(
                centerX = width / 2,
                centerY = height / 2,
                diameter = d,
                thickness = thick(d),
                hub = d * 0.62,
                box = min(height, 2 * (dy(d) + label * labelScale)),
                labelScale = labelScale,
            )
        }

        /**
         * A corner label's height for its three rows' type sizes, as the
         * label lays them out: the name stops at 18.
         */
        public fun labelHeight(name: Double, figure: Double, word: Double): Double = min(name, 18.0) * 1.3 + figure * 1.2 + word * 1.3 + 2
    }
}

/**
 * Where each part of the flow sits, by the box's own rules: the sun top
 * left, the battery top right, the grid bottom left, the car bottom right,
 * the home in the middle. A node whose partner across the middle is
 * missing moves onto the middle axis, so a home with no car is a Y and a
 * home with only the sun and the grid is a straight line.
 */
public object FlowPlan {
    /** A node's place in the flow. */
    public enum class Spot {
        TOP_LEADING,
        TOP_TRAILING,
        BOTTOM_LEADING,
        BOTTOM_TRAILING,
        TOP,
        BOTTOM,
        CENTER,
        ;

        /** Which way the node's text lines up: with the edge it sits on, or centred on the axis. */
        public val leading: Boolean get() = this == TOP_LEADING || this == BOTTOM_LEADING
        public val trailing: Boolean get() = this == TOP_TRAILING || this == BOTTOM_TRAILING
        public val onTop: Boolean get() = this == TOP_LEADING || this == TOP_TRAILING || this == TOP
    }

    /** From the ring to a node on the axis, in dp. */
    public const val HUB_GAP: Double = 8.0

    /** From a node's text to the room it needs, in the axis's least height, in dp. */
    public const val NODE_GAP: Double = 4.0

    /** Where [node] sits among the home's [nodes]. */
    public fun spot(node: EnergyNode, nodes: List<EnergyNode>): Spot = when (node) {
        EnergyNode.HOME -> Spot.CENTER
        EnergyNode.SOLAR -> if (EnergyNode.BATTERY in nodes) Spot.TOP_LEADING else Spot.TOP
        EnergyNode.BATTERY -> if (EnergyNode.SOLAR in nodes) Spot.TOP_TRAILING else Spot.TOP
        EnergyNode.GRID -> if (EnergyNode.CAR in nodes) Spot.BOTTOM_LEADING else Spot.BOTTOM
        EnergyNode.CAR -> if (EnergyNode.GRID in nodes) Spot.BOTTOM_TRAILING else Spot.BOTTOM
    }

    /**
     * The height a home's shape needs: the four corners fit the floor, while
     * a node on the axis stacks over or under the ring.
     */
    public fun least(nodes: List<EnergyNode>, nodeHeight: Double = 72.0, hub: Double = 92.0): Double {
        val axis = nodes.any { spot(it, nodes) == Spot.TOP || spot(it, nodes) == Spot.BOTTOM }
        if (!axis) return NowLayout.MIN_FLOW
        return 2 * (nodeHeight + NODE_GAP + 24 + HUB_GAP + hub / 2)
    }

    // The ring

    /** Degrees left open between two quarters of the ring. */
    public const val RING_GAP: Double = 14.0

    /**
     * The middle of a node's arc, in degrees clockwise from three o'clock
     * (y down, as Compose's angles): the quarter facing the node's corner,
     * or straight up or down for a node on the axis.
     */
    public fun ringAngle(spot: Spot): Double = when (spot) {
        Spot.TOP_LEADING -> 225.0
        Spot.TOP_TRAILING -> 315.0
        Spot.BOTTOM_TRAILING -> 45.0
        Spot.BOTTOM_LEADING -> 135.0
        Spot.TOP -> 270.0
        Spot.BOTTOM -> 90.0
        Spot.CENTER -> 0.0
    }

    /** A span of degrees, from [lower] to [upper], both inside. */
    public data class Degrees(val lower: Double, val upper: Double) {
        public operator fun contains(angle: Double): Boolean = angle in lower..upper

        /** Whether the two spans share any angle. */
        public fun overlaps(other: Degrees): Boolean = lower <= other.upper && other.lower <= upper
    }

    /**
     * A node's arc: the whole quarter it may light ([track]), and the part it
     * lights at its fill, centred in it, so a stronger flow grows both ways
     * and the quarter's middle always faces the node.
     */
    public data class RingArc(val track: Degrees, val lit: Degrees?)

    /** Half a quarter's track, in degrees: what its arc lights at full fill on each side of its middle. */
    public const val RING_HALF: Double = (90 - RING_GAP) / 2

    /**
     * How far an arc lit to [fill] reaches each side of its middle, in
     * degrees; 0 when it lights nothing. [ringArc] without the objects, for
     * a draw loop.
     */
    public fun ringLitHalf(fill: Double): Double {
        val f = min(1.0, max(0.0, fill))
        return if (f <= 0.001) 0.0 else RING_HALF * f
    }

    /** The arc for [spot] lit to [fill], 0 to 1. */
    public fun ringArc(spot: Spot, fill: Double): RingArc {
        val mid = ringAngle(spot)
        val track = Degrees(mid - RING_HALF, mid + RING_HALF)
        val half = ringLitHalf(fill)
        if (half <= 0) return RingArc(track, null)
        return RingArc(track, Degrees(mid - half, mid + half))
    }
}
