package energy.ftw.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.UriHandler
import energy.ftw.app.about.annotated
import energy.ftw.app.cloud.GateShows
import energy.ftw.demo.DemoOptions
import energy.ftw.kit.format.InlineMarkdown
import energy.ftw.kit.state.NodeWords
import java.io.File
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.LicenseText
import energy.ftw.kit.state.HomeTab
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.shared.Words
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Android's own: the look kept on this phone, and the launch extras that
 * open a tab or a page, as the iPhone's `-appearance`, `-FTWTab`,
 * `-FTWAbout`, `-FTWOpenVersion` and `-FTWDemoUpdate` do.
 */
class ShellTest {
    private fun options(vararg pairs: Pair<String, Any>): LaunchOptions {
        val m = mapOf(*pairs)
        return LaunchOptions.of { m[it] }
    }

    /** Dark until the person picks; the pick is kept and applies at once. */
    @Test
    fun theLookIsDarkUntilSomeonePicks() {
        val kept = MemoryDefaults()
        val choice = AppearanceChoice(kept, launched = null)
        assertEquals(Appearance.DARK, choice.value)
        assertTrue(choice.value.dark(systemDark = false))
        choice.pick(Appearance.LIGHT)
        assertEquals(Appearance.LIGHT, choice.value)
        assertEquals("light", kept.string(Appearance.KEY))
        // The next launch opens in it.
        assertEquals(Appearance.LIGHT, AppearanceChoice(kept, launched = null).value)
        // The launch extra wins until someone picks again.
        assertEquals(Appearance.SYSTEM, AppearanceChoice(kept, launched = Appearance.SYSTEM).value)
        assertEquals(false, Appearance.SYSTEM.dark(systemDark = false))
        assertEquals(true, options().dark(systemDark = false, kept = Appearance.DARK))
        assertEquals(false, options().dark(systemDark = true, kept = Appearance.LIGHT))
        assertEquals(true, options(LaunchOptions.APPEARANCE to "dark").dark(systemDark = false, kept = Appearance.LIGHT))
    }

    @Test
    fun theLooksInBothLanguages() {
        AppWords.withLanguage(Words.Language.EN) {
            assertEquals(listOf("Dark", "Light", "Match the phone"), Appearance.entries.map { it.title })
        }
        AppWords.withLanguage(Words.Language.SV) {
            assertEquals(listOf("Mörkt", "Ljust", "Som telefonen"), Appearance.entries.map { it.title })
        }
    }

    @Test
    fun theExtrasOpenATabOrAPage() {
        assertEquals(HomeStart(HomeTab.NOW, emptyList()), HomeRoute.initial(options()))
        assertEquals(HomeStart(HomeTab.PLAN, emptyList()), HomeRoute.initial(options(LaunchOptions.TAB to "plan")))
        assertEquals(HomeStart(HomeTab.HISTORY, emptyList()), HomeRoute.initial(options(LaunchOptions.TAB to "history")))
        assertEquals(HomeStart(HomeTab.HOME, emptyList()), HomeRoute.initial(options(LaunchOptions.TAB to "home")))
        assertEquals(HomeStart(HomeTab.HOME, listOf(HomeRoute.Version)), HomeRoute.initial(options(LaunchOptions.TAB to "version")))
        assertEquals(HomeStart(HomeTab.HOME, listOf(HomeRoute.About)), HomeRoute.initial(options(LaunchOptions.ABOUT to "about")))
        assertEquals(
            HomeStart(HomeTab.HOME, listOf(HomeRoute.About, HomeRoute.Document(LicenseText.Document.LICENSING))),
            HomeRoute.initial(options(LaunchOptions.ABOUT to "LICENSING.md")),
        )
        assertEquals(HomeStart(HomeTab.HOME, listOf(HomeRoute.About, HomeRoute.RemovePhone)), HomeRoute.initial(options(LaunchOptions.ABOUT to "remove")))
        // An unknown page leaves the tab's choice.
        assertEquals(HomeStart(HomeTab.PLAN, emptyList()), HomeRoute.initial(options(LaunchOptions.ABOUT to "nothing", LaunchOptions.TAB to "plan")))
        assertTrue(options(LaunchOptions.OPEN_VERSION to "YES").openVersion)
        assertEquals(DemoOptions(update = "fails"), options(LaunchOptions.DEMO_UPDATE to "fails").demo)
    }

    /** A stack is kept by its routes' names across a rotation. */
    @Test
    fun everyRouteIsKeptByItsName() {
        val routes = listOf(HomeRoute.Root, HomeRoute.Version, HomeRoute.About, HomeRoute.RemovePhone, HomeRoute.CloudSettings, HomeRoute.CloudTerms) +
            LicenseText.Document.entries.map(HomeRoute::Document)
        for (r in routes) assertEquals(r, HomeRoute.of(r.raw))
        assertEquals(routes.size, routes.map { it.raw }.toSet().size)
        assertNull(HomeRoute.of("document:README"))
        // Only the version page carries the status line, as on iPhone.
        assertEquals(listOf(HomeRoute.Version), routes.filter { it.statusLine })
    }

    /**
     * A box's release notes may name anything. Only an `https` address
     * with a host opens; anything else is plain text and a tap does
     * nothing, as SwiftUI's `Link` does.
     */
    @Test
    fun onlyAnHttpsAddressOpens() {
        assertTrue(openable("https://github.com/srcfl/ftw/releases/tag/v0.165.0"))
        assertTrue(openable("HTTPS://ftw.energy/privacy"))
        for (bad in listOf("x", "", "https://", "http://example.org", "javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/a", "ftw.local:8080", "https://exa mple.org")) {
            assertFalse(openable(bad), bad)
        }
        val runs = listOf(
            InlineMarkdown.Run("notes", link = "https://example.org/notes"),
            InlineMarkdown.Run(" and "),
            InlineMarkdown.Run("this", link = "x"),
        )
        val text = annotated(runs, Color.Unspecified)
        assertEquals("notes and this", text.text)
        assertEquals(listOf(0 to 5), text.getLinkAnnotations(0, text.length).map { it.start to it.end })
        // A phone that cannot open it does nothing, and nothing throws.
        var opened = 0
        val refusing = object : UriHandler {
            override fun openUri(uri: String) {
                opened += 1
                throw IllegalArgumentException("no app opens $uri")
            }
        }
        open(refusing, "https://example.org")
        open(refusing, "x")
        assertEquals(1, opened)
    }

    /** A launch's screen and look apply once: a rotation, a new home or a later pick are the person's. */
    @Test
    fun theLaunchExtrasApplyOnce() {
        val kept = MemoryDefaults()
        val launch = Launch(options(LaunchOptions.TAB to "version", LaunchOptions.OPEN_VERSION to true, LaunchOptions.APPEARANCE to "dark"), kept)
        assertEquals(HomeStart(HomeTab.HOME, listOf(HomeRoute.Version)), launch.takeStart())
        assertEquals(HomeStart(HomeTab.NOW, emptyList()), launch.takeStart())
        assertTrue(launch.takeOpenVersion())
        assertFalse(launch.takeOpenVersion())
        assertEquals(Appearance.DARK, launch.appearance.value)
        launch.appearance.pick(Appearance.LIGHT)
        assertEquals(Appearance.LIGHT, launch.appearance.value)
        // The process keeps one, so a rotation's new activity reads the same.
        assertSame(Launch.once(LaunchOptions(), kept), Launch.once(options(LaunchOptions.TAB to "plan"), kept))
    }

    /** The terms stand over the home, as the iPhone's sheet does; only a paused phone replaces it. */
    @Test
    fun theTermsStandOverTheHome() {
        assertEquals(GateShows(paused = false, terms = true), GateShows.of(paused = false, needsPairing = false, reviewing = false) { true })
        assertEquals(GateShows(paused = false, terms = false), GateShows.of(paused = false, needsPairing = false, reviewing = false) { false })
        assertEquals(GateShows(paused = true, terms = false), GateShows.of(paused = true, needsPairing = false, reviewing = false) { error("not asked while paused") })
        assertEquals(GateShows(paused = true, terms = true), GateShows.of(paused = true, needsPairing = false, reviewing = true) { false })
        assertEquals(GateShows(paused = false, terms = false), GateShows.of(paused = true, needsPairing = true, reviewing = false) { true })
    }

    /** A phone with no home hears the pairing screen in the iPhone's words, in both languages. */
    @Test
    fun aPhoneWithNoHomeHearsBothLanguages() {
        val source = listOf("PairView", "PairByCode", "NearbyPairView", "NearbyStage").joinToString("\n") { File("src/main/kotlin/energy/ftw/app/$it.kt").readText() }
        val said = Regex("""(?:\bL|NodeWords\.(?:text|format))\("((?:[^"\\]|\\.)*)"""").findAll(source).map { it.groupValues[1].replace("\\n", "\n") }.toList()
        // The screens' own words, so one added without its Swedish fails
        // below. The iPhone's say the same, but for what differs: this
        // iPhone, sharing its Wi-Fi, the App Store and a Paste button.
        assertEquals(68, said.toSet().size, "$said")
        for (en in said) {
            AppWords.withLanguage(Words.Language.SV) { assertNotEquals(en, NodeWords.text(en), en) }
        }
    }
}
