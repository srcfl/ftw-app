package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words

// HomeTab.swift. Left out until History lands (A5): `DayWords`, the words
// of History's rows, which read the history model's `EnergyToday`.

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
                NOW -> if (sv) "Nu" else "Now"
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
