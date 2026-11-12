package energy.ftw.app

import energy.ftw.shared.Words

/**
 * What a launch asks for, from the intent's extras: the twin of the
 * iPhone's launch arguments, for screenshots, recordings and benchmarks.
 *
 * ```
 * adb shell am start -n energy.ftw.app/.MainActivity \
 *   --es appearance light --es language sv --ei demoAt 54
 * ```
 *
 * Every extra is optional; without them the app opens dark, in the phone's
 * language, at the start of the demo's loop.
 */
data class LaunchOptions(
    val appearance: Appearance = Appearance.DARK,
    /** Null: the phone's own language. */
    val language: Words.Language? = null,
    /** The second of the demo's loop to open on. */
    val demoAt: Int = 0,
) {
    /** The look, as `-appearance` on iPhone. */
    enum class Appearance {
        /** The app's own default (Fredrik, 26 Oct 2026). */
        DARK,
        LIGHT,

        /** The phone's look. */
        SYSTEM,
    }

    /** Whether to draw dark, given whether the phone is dark now. */
    fun dark(systemDark: Boolean): Boolean = when (appearance) {
        Appearance.DARK -> true
        Appearance.LIGHT -> false
        Appearance.SYSTEM -> systemDark
    }

    companion object {
        const val APPEARANCE: String = "appearance"
        const val LANGUAGE: String = "language"
        const val DEMO_AT: String = "demoAt"

        /**
         * The options from a launch's extras, read through [string] and
         * [int]. Anything unknown keeps the default.
         */
        fun of(string: (String) -> String?, int: (String) -> Int?): LaunchOptions = LaunchOptions(
            appearance = when (string(APPEARANCE)?.lowercase()) {
                "light" -> Appearance.LIGHT
                "system" -> Appearance.SYSTEM
                else -> Appearance.DARK
            },
            language = when (string(LANGUAGE)?.lowercase()) {
                "sv" -> Words.Language.SV
                "en" -> Words.Language.EN
                else -> null
            },
            demoAt = int(DEMO_AT)?.coerceAtLeast(0) ?: 0,
        )
    }
}
