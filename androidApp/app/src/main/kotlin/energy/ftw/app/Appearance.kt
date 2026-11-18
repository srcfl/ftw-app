package energy.ftw.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.store.Defaults

/**
 * How the app looks: dark unless the person picks light or the phone's own
 * setting. Dark is the default because light means live: the glow on a
 * live reading only shows on the dark ground (Fredrik, 26 October 2026).
 */
enum class Appearance(val rawValue: String) {
    DARK("dark"),
    LIGHT("light"),

    /** The phone's look. */
    SYSTEM("system"),
    ;

    /** Whether to draw dark, given whether the phone is dark now. */
    fun dark(systemDark: Boolean): Boolean = when (this) {
        DARK -> true
        LIGHT -> false
        SYSTEM -> systemDark
    }

    /**
     * The choice in the picker. The iPhone says "Match iPhone"; Android
     * names the phone.
     */
    val title: String
        get() = when (this) {
            DARK -> NodeWords.text("Dark")
            LIGHT -> NodeWords.text("Light")
            SYSTEM -> NodeWords.text("Match the phone")
        }

    companion object {
        /**
         * Where the choice is kept, on this phone only. A launch extra
         * `appearance` stands in for it, for screenshots and tests.
         */
        const val KEY: String = "appearance"

        /** What the app opens in until the person picks. */
        val STANDARD: Appearance = DARK

        fun of(rawValue: String?): Appearance? = entries.firstOrNull { it.rawValue == rawValue?.trim()?.lowercase() }
    }
}

/**
 * The person's choice, kept in [defaults] and read by the whole tree, so a
 * pick in Settings applies at once. [launched] is the launch extra's, which
 * wins until the person picks.
 */
class AppearanceChoice(private val defaults: Defaults, launched: Appearance?) {
    var value: Appearance by mutableStateOf(launched ?: Appearance.of(defaults.string(Appearance.KEY)) ?: Appearance.STANDARD)
        private set

    fun pick(appearance: Appearance) {
        defaults.set(Appearance.KEY, appearance.rawValue)
        value = appearance
    }
}

/** The tree's [AppearanceChoice]; [FtwApp] provides it. */
val LocalAppearance = staticCompositionLocalOf<AppearanceChoice?> { null }
