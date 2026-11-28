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
 * the iPhone app icon: its gold bolt on that ground. The two colours live in
 * res/values/colors.xml, the only colours outside Palette.kt; this holds the
 * ground to the palette and the bolt to the iPhone icon's bolt.svg, read in
 * place. The ground's twin is ThemeTests'
 * `theTintIsInkAndTheLaunchIsTheDarkGround` on iPhone.
 */
class LaunchColorsTest {
    private fun hex(name: String): String {
        val xml = File("src/main/res/values/colors.xml").readText()
        return assertNotNull(Regex("""<color name="$name">#([0-9A-Fa-f]{6})</color>""").find(xml), "no $name in colors.xml").groupValues[1].uppercase()
    }

    private fun hex(c: androidx.compose.ui.graphics.Color): String =
        listOf(c.red, c.green, c.blue).joinToString("") { "%02X".format((it * 255).roundToInt()) }

    @Test
    fun theLaunchIsTheDarkGround() {
        assertEquals(hex(Palette.Dark.ground), hex("ground"))
    }

    @Test
    fun theLauncherBoltIsTheIPhoneIconsBolt() {
        val svg = File("../../appleApp/FTW/AppIcon.icon/Assets/bolt.svg").readText()
        val fill = assertNotNull(Regex("""fill="#([0-9A-Fa-f]{6})"""").find(svg), "no fill in bolt.svg").groupValues[1].uppercase()
        assertEquals(fill, hex("mark"))
    }
}
