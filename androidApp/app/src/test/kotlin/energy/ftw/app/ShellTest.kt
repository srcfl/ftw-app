package energy.ftw.app

import energy.ftw.demo.DemoOptions
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.LicenseText
import energy.ftw.kit.state.HomeTab
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.shared.Words
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
