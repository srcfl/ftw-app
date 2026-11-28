package energy.ftw.app

import energy.ftw.demo.DemoOptions
import energy.ftw.kit.state.HomeTab
import energy.ftw.kit.store.Defaults
import energy.ftw.shared.Words

/**
 * What a launch asks for, from the intent's extras: the twin of the
 * iPhone's launch arguments, for screenshots, recordings and benchmarks.
 *
 * ```
 * adb shell am start -n energy.ftw.app/.MainActivity \
 *   --es appearance light --es language sv --ez demo true --ez demoCache true --ei demoQuiet 8 \
 *   --es tab home --es about LICENSE --ez openVersion true --es demoUpdate fails \
 *   --es demoCar charging --es demoCars two
 * ```
 *
 * Every extra is optional; without them the app opens in the look kept on
 * this phone (dark until someone picks), in the phone's language, on the
 * home paired on this phone, or on pairing when there is none.
 *
 * None of them points the app at a server or a key: two change the look,
 * three open a screen, one opens the simulated home and five change only
 * it. So unlike
 * the iPhone, which reads its `-FTWDemo…`, `-FTWTab` and `-FTWAbout`
 * arguments in a debug build alone, a release build reads them too, and
 * that is where Android measures (Macrobenchmark runs the release build).
 */
data class LaunchOptions(
    /** Null: the look kept on this phone. */
    val appearance: Appearance? = null,
    /** Null: the phone's own language. */
    val language: Words.Language? = null,
    /** As `-FTWDemo YES`: the simulated home opens, whatever is paired. */
    val openDemo: Boolean = false,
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
     * As `-FTWTab`: the tab and screen a home opens on, by the iPhone's
     * names ("plan", "history", "home", "version", "car", "cars").
     */
    val tab: String? = null,
    /**
     * As `-FTWAbout`: "about", "remove", "statistics", "cloud-terms" or a
     * license file's name opens that page under Settings.
     */
    val about: String? = null,
    /** As `-FTWOpenVersion YES`: what a tap on "A newer FTW is ready" does, once the home is up. */
    val openVersion: Boolean = false,
    /** As `-FTWDemoUpdate`: what the simulated box's updater knows ("fails", "docker" and the rest). */
    val demoUpdate: String? = null,
    /** As `-FTWDemoCar`: the car situation the simulated home opens in ("charging", "unplugged" and the rest). */
    val demoCar: String? = null,
    /** As `-FTWDemoCars`: the simulated box's cars ("two", "away", "asking", "old"); one car when not set. */
    val demoCars: String? = null,
    /**
     * A debug build only: the chart gallery instead of the app, with the
     * finger held still ("slot", "span"), driven ("auto") or off ("on").
     * A release build has no gallery and opens as usual.
     */
    val chartGallery: String? = null,
    /** As `-FTWSheet control`: the control sheet, open from the start. */
    val sheet: String? = null,
    /** As `-FTWPlanStyle lanes`: the plan's look, held there for this launch. */
    val planStyle: String? = null,
) {
    /** Whether to draw dark, given whether the phone is dark now and the look kept on it. */
    fun dark(systemDark: Boolean, kept: Appearance = Appearance.STANDARD): Boolean = (appearance ?: kept).dark(systemDark)

    /** The simulated home's options: [demoQuiet], [demoUpdate], [demoCar] and [demoCars] map into them so far. */
    val demo: DemoOptions get() = DemoOptions(quiet = demoQuiet, update = demoUpdate, car = demoCar, cars = demoCars)

    companion object {
        const val APPEARANCE: String = "appearance"
        const val LANGUAGE: String = "language"
        const val DEMO: String = "demo"
        const val DEMO_CACHE: String = "demoCache"
        const val DEMO_QUIET: String = "demoQuiet"
        const val TAB: String = "tab"
        const val ABOUT: String = "about"
        const val OPEN_VERSION: String = "openVersion"
        const val DEMO_UPDATE: String = "demoUpdate"
        const val DEMO_CAR: String = "demoCar"
        const val DEMO_CARS: String = "demoCars"
        const val CHART_GALLERY: String = "chartGallery"
        const val SHEET: String = "sheet"
        const val PLAN_STYLE: String = "planStyle"

        /**
         * The options from a launch's extras, each read through [extra] as
         * whatever type `am start` gave it. Anything unknown keeps the
         * default.
         */
        fun of(extra: (String) -> Any?): LaunchOptions = LaunchOptions(
            appearance = Appearance.of(text(extra(APPEARANCE))),
            language = when (text(extra(LANGUAGE))) {
                "sv" -> Words.Language.SV
                "en" -> Words.Language.EN
                else -> null
            },
            openDemo = yes(extra(DEMO)),
            demoCache = yes(extra(DEMO_CACHE)),
            demoQuiet = number(extra(DEMO_QUIET))?.takeIf { it > 0 && it.isFinite() },
            tab = (extra(TAB) as? String)?.trim(),
            about = (extra(ABOUT) as? String)?.trim(),
            openVersion = yes(extra(OPEN_VERSION)),
            demoUpdate = (extra(DEMO_UPDATE) as? String)?.trim(),
            demoCar = (extra(DEMO_CAR) as? String)?.trim(),
            demoCars = (extra(DEMO_CARS) as? String)?.trim(),
            chartGallery = text(extra(CHART_GALLERY)),
            sheet = text(extra(SHEET)),
            planStyle = text(extra(PLAN_STYLE)),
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

/**
 * What a launch asks for, applied once per process, as the iPhone reads
 * its arguments once per process: the look until the person picks one,
 * the tab and page a home opens on, and the version page. A rotation, a
 * new home and a return from a paused FTW Cloud open where the person
 * left things, not where the launch pointed.
 */
internal class Launch(options: LaunchOptions, defaults: Defaults) {
    /** The look: the extra's until the person picks, then theirs. */
    val appearance: AppearanceChoice = AppearanceChoice(defaults, options.appearance)
    private var start: HomeStart? = HomeRoute.initial(options)
    private var openVersion = options.openVersion

    init {
        LaunchSheet.pending = options.sheet
        LaunchSheet.planStyle = options.planStyle
    }

    /** Where the first home opens; every later one opens on Now. */
    fun takeStart(): HomeStart = start?.also { start = null } ?: HomeStart(HomeTab.NOW, emptyList())

    /** Whether to open the version page, true once at most. */
    fun takeOpenVersion(): Boolean = openVersion.also { openVersion = false }

    companion object {
        private var made: Launch? = null

        /** The process's one, made by the first activity from its launch. */
        fun once(options: LaunchOptions, defaults: Defaults): Launch = made ?: Launch(options, defaults).also { made = it }
    }
}

/**
 * What a launch asked to show over its first screen: a sheet by name, and
 * the plan's look. Read once, as the iPhone reads `-FTWSheet`.
 */
internal object LaunchSheet {
    var pending: String? = null
    var planStyle: String? = null

    /** Whether the launch asked for [name]; true once at most. */
    fun take(name: String): Boolean = (pending == name).also { if (it) pending = null }

    /** The plan's look the launch asked for, once: after it, the viewer's own choice holds. */
    fun takePlanStyle(): String? = planStyle.also { planStyle = null }
}
