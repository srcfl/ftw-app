package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words

// HomeTab.swift.

/**
 * The four places of a home, in the tab bar's order: what flows now, the
 * plan ahead, what the home did, and the home itself with its cars,
 * assistants and this phone (Ring / Quiet, 24 October 2026).
 */
public enum class HomeTab {
    NOW,
    PLAN,
    HISTORY,
    HOME,
    ;

    /**
     * The tab's name. The last one holds the cars, access, notifications,
     * the price shown and the look: settings. Named "Home" it read as the
     * start page, and a tester never opened it in days (xorath, 11 Nov
     * 2026), so it says what it holds, with a cog.
     */
    public val title: String
        get() {
            val sv = AppWords.language == Words.Language.SV
            return when (this) {
                NOW -> if (sv) "Hem" else "Home"
                PLAN -> "Plan"
                HISTORY -> if (sv) "Historik" else "History"
                HOME -> if (sv) "Inställningar" else "Settings"
            }
        }

    /**
     * The iPhone's symbol for the tab, by its SF Symbols name. SF Symbols
     * do not ship on Android; `:app` draws a symbol of its own for each
     * name. The tab bar fills the chosen one's symbol itself.
     */
    public val symbol: String
        get() = when (this) {
            NOW -> "bolt"
            PLAN -> "calendar"
            HISTORY -> "chart.bar"
            HOME -> "gearshape"
        }
}

/** The words of History's rows: what a node did over a day or a span. */
public object DayWords {
    /** "Made 12.4 kWh", "Charged 5.0 kWh · discharged 4.2 kWh". */
    public fun line(node: EnergyNode, e: EnergyToday): String {
        val a = AppWords.energy(e.inWh)
        val b = AppWords.energy(e.outWh)
        return when (node) {
            EnergyNode.SOLAR -> NodeWords.format("Made %@", a)
            EnergyNode.BATTERY -> NodeWords.format("Charged %@ · discharged %@", a, b)
            EnergyNode.HOME -> NodeWords.format("Used %@", a)
            EnergyNode.GRID -> NodeWords.format("Bought %@ · sold %@", a, b)
            EnergyNode.CAR -> NodeWords.format("Charged %@", a)
        }
    }

    /**
     * A stretch of a timeline in its node's words, "Charged 1.9 kWh ·
     * discharged 0.3 kWh", from what the box recorded in it. The extension
     * in TimelineLabel.swift.
     */
    public fun line(node: EnergyNode, inWh: Double, outWh: Double): String = line(node, EnergyToday(inWh, outWh, 0.0))

    /** The row's words at zero: the shape a row holds, redacted, until the box has said. */
    public fun shape(node: EnergyNode): String = line(node, EnergyToday(0.0, 0.0, 0.0))

    /** The car from the box's energy ledger, which counts it apart. */
    public fun car(wh: Double): String = NodeWords.format("Charged %@", AppWords.energy(wh))

    /** "40 min not recorded", once ten minutes or more are missing. */
    public fun missing(e: EnergyToday): String? {
        if (e.missingMs < 600_000) return null
        val minutes = kotlin.math.floor(e.missingMs / 60_000 + 0.5).toLong()
        return NodeWords.format("%@ not recorded", if (minutes < 120) "$minutes min" else "${minutes / 60} h")
    }
}
