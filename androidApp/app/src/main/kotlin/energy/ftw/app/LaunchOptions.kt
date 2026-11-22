package energy.ftw.app

import energy.ftw.demo.DemoBatteryLimit
import energy.ftw.demo.DemoOptions
import energy.ftw.shared.Words

/**
 * What a launch asks for, from the intent's extras: the twin of the
 * iPhone's launch arguments, for screenshots, recordings and benchmarks.
 *
 * ```
 * adb shell am start -n energy.ftw.app/.MainActivity \
 *   --es appearance light --es language sv --ez demoCache true --ei demoQuiet 8
 * ```
 *
 * Every extra is optional; without them the app opens dark, in the phone's
 * language, on the simulated home with nothing kept.
 *
 * None of them points the app at a server or a key: two change the look,
 * and three change only the simulated home. So unlike the iPhone, which reads
 * its `-FTWDemo…` arguments in a debug build alone, a release build reads
 * them too, and that is where Android measures (Macrobenchmark runs the
 * release build).
 */
data class LaunchOptions(
    val appearance: Appearance = Appearance.DARK,
    /** Null: the phone's own language. */
    val language: Words.Language? = null,
    /**
     * As `-FTWDemoCache YES`: the demo keeps its sealed cache like a paired
     * home, so a cold start paints it and can be timed.
     */
    val demoCache: Boolean = false,
    /**
     * As `-FTWDemoQuiet 8`: the box goes quiet this many seconds in every
     * twice as many, so the ring's decay and ignite can be watched. Null
     * keeps it streaming.
     */
    val demoQuiet: Double? = null,
    /**
     * As `-FTWDemoBatteryLimit learned`: the simulated battery at its usual
     * limit (`learned`), at a limit it reports (`reported`) or on standby
     * (`standby`). Null keeps it following FTW.
     */
    val demoBatteryLimit: String? = null,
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

    /** The simulated home's options: [demoQuiet] and [demoBatteryLimit] map into them so far. */
    val demo: DemoOptions get() = DemoOptions(quiet = demoQuiet, batteryLimit = demoBatteryLimit)

    companion object {
        const val APPEARANCE: String = "appearance"
        const val LANGUAGE: String = "language"
        const val DEMO_CACHE: String = "demoCache"
        const val DEMO_QUIET: String = "demoQuiet"
        const val DEMO_BATTERY_LIMIT: String = "demoBatteryLimit"

        /**
         * The options from a launch's extras, each read through [extra] as
         * whatever type `am start` gave it. Anything unknown keeps the
         * default.
         */
        fun of(extra: (String) -> Any?): LaunchOptions = LaunchOptions(
            appearance = when (text(extra(APPEARANCE))) {
                "light" -> Appearance.LIGHT
                "system" -> Appearance.SYSTEM
                else -> Appearance.DARK
            },
            language = when (text(extra(LANGUAGE))) {
                "sv" -> Words.Language.SV
                "en" -> Words.Language.EN
                else -> null
            },
            demoCache = yes(extra(DEMO_CACHE)),
            demoQuiet = number(extra(DEMO_QUIET))?.takeIf { it > 0 && it.isFinite() },
            demoBatteryLimit = text(extra(DEMO_BATTERY_LIMIT))?.takeIf { DemoBatteryLimit.of(it) != null },
        )

        private fun text(v: Any?): String? = (v as? String)?.trim()?.lowercase()

        /** `--ez demoCache true`, or "YES", "true" or "1" as text, as `UserDefaults.bool` reads one. */
        private fun yes(v: Any?): Boolean = when (v) {
            is Boolean -> v
            is Number -> v.toDouble() != 0.0
            is String -> text(v) in setOf("yes", "true", "1")
            else -> false
        }

        /** `--ei`, `--ef` or `--es`: seconds as a number. */
        private fun number(v: Any?): Double? = when (v) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }
    }
}
