package energy.ftw.app

import energy.ftw.charts.Palette
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The window the system draws before Compose's first frame is the dark
 * ground, so the app opens dark without a flash, and the launcher icon is
 * the iPhone app icon: FTW's mark, Planbandet, the word over the plan's band
 * on that ground. The colours live in res/values/colors.xml, the only
 * colours outside Palette.kt; this holds the grounds to the palette and the
 * mark to the iPhone icon's word.svg and band.svg, read in place. The
 * ground's twin is ThemeTests' `theTintIsInkAndTheLaunchIsTheDarkGround` on
 * iPhone.
 */
class LaunchColorsTest {
    private fun hex(name: String): String {
        val xml = File("src/main/res/values/colors.xml").readText()
        return assertNotNull(Regex("""<color name="$name">#([0-9A-Fa-f]{6})</color>""").find(xml), "no $name in colors.xml").groupValues[1].uppercase()
    }

    private fun hex(c: androidx.compose.ui.graphics.Color): String =
        listOf(c.red, c.green, c.blue).joinToString("") { "%02X".format((it * 255).roundToInt()) }

    /** The fills of one of the iPhone icon's layers, in the order they come, each once. */
    private fun fills(layer: String): List<String> =
        Regex("""fill="#([0-9A-Fa-f]{6})"""")
            .findAll(File("../../appleApp/FTW/AppIcon.icon/Assets/$layer").readText())
            .map { it.groupValues[1].uppercase() }
            .distinct()
            .toList()

    @Test
    fun theLaunchIsTheDarkGround() {
        assertEquals(hex(Palette.Dark.ground), hex("ground"))
        assertEquals(hex(Palette.Dark.ground), hex("mark_ground"))
    }

    @Test
    fun theLauncherMarkIsTheIPhoneIconsMark() {
        assertEquals(listOf(hex("mark_word")), fills("word.svg"))
        assertEquals(listOf(hex("mark_gives"), hex("mark_stores")), fills("band.svg"))
    }
}
