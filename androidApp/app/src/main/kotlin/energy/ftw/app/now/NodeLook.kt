package energy.ftw.app.now

import androidx.compose.ui.graphics.Color
import energy.ftw.charts.Palette
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Flow
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.NodeReading
import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.PowerFormat

/**
 * How each node looks and is named on Now, in one place, as `NodeLook` on
 * iPhone, so the ring, its labels and later the node views never call one
 * thing two names. Plain functions, so a test reads them.
 */
internal object NodeLook {
    /** The symbols a node can show. */
    enum class Symbol { SUN, BATTERY_0, BATTERY_25, BATTERY_50, BATTERY_75, BATTERY_100, HOME, BOLT, CAR, CAR_CHARGING }

    /** The node's symbol: the battery's shows its level in quarters, the car's whether it charges. */
    fun symbol(node: EnergyNode, levelPct: Double? = null, flowing: Boolean = false): Symbol = when (node) {
        EnergyNode.SOLAR -> Symbol.SUN
        EnergyNode.BATTERY -> {
            val pct = levelPct ?: 50.0
            when {
                pct >= 88 -> Symbol.BATTERY_100
                pct >= 63 -> Symbol.BATTERY_75
                pct >= 38 -> Symbol.BATTERY_50
                pct >= 13 -> Symbol.BATTERY_25
                else -> Symbol.BATTERY_0
            }
        }
        EnergyNode.HOME -> Symbol.HOME
        EnergyNode.GRID -> Symbol.BOLT
        EnergyNode.CAR -> if (flowing) Symbol.CAR_CHARGING else Symbol.CAR
    }

    /**
     * The node's own colour: its kind, and for the battery which way it
     * runs. At rest it keeps its kind's colour; only its arc goes still.
     */
    fun hue(r: NodeReading, palette: Palette): Color = when (r.node) {
        EnergyNode.SOLAR -> palette.solar
        EnergyNode.BATTERY -> if (r.tone == Flow.Tone.DISCHARGING) palette.gives else palette.stores
        EnergyNode.HOME -> palette.ink
        EnergyNode.GRID -> palette.grid
        EnergyNode.CAR -> palette.car
    }

    /**
     * What a node does, under its figure: the word with a capital, and the
     * battery's or the car's level after it, "Charging · 68 %", or
     * "≈ 20 %" for a car level FTW assumes. A space when there is nothing
     * yet, so the row keeps its height.
     */
    fun doing(r: NodeReading): String {
        val word = r.word.replaceFirstChar { it.uppercase() }
        val level = r.levelPct ?: return word.ifEmpty { " " }
        val pct = (if (r.levelAssumed) "≈ " else "") + AppWords.percent(level)
        return if (word.isEmpty()) pct else "$word · $pct"
    }

    /** What TalkBack reads for a node: the figure, the direction, how full, and whether it is live. */
    fun spoken(r: NodeReading): String {
        val parts = ArrayList<String>()
        r.watts?.let { parts += AppWords.decimal(PowerFormat.text(it)) }
        if (r.word.isNotEmpty()) parts += r.word
        r.levelPct?.let { parts += if (r.levelAssumed) NodeWords.format("about %@", AppWords.percent(it)) else AppWords.percent(it) }
        parts += if (r.freshness.live) NodeWords.text("live") else NodeWords.text("not live")
        return parts.joinToString(", ")
    }
}
