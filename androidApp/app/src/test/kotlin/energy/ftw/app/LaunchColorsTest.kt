package energy.ftw.app

import energy.ftw.charts.Palette
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The window the system draws before Compose's first frame is the dark
 * ground, with ink for its icon, so the app opens dark without a flash. The
 * two live in res/values/colors.xml, the only colours outside Palette.kt;
 * this holds them to the palette. The twin of ThemeTests'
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
        assertEquals(hex(Palette.Dark.ink), hex("ink"))
    }
}
