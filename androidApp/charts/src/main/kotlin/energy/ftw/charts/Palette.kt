package energy.ftw.charts

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces

/**
 * The Phosphor roles, in Display P3 as on iPhone. The source is
 * `appleApp/FTWCharts/Theme.xcassets`; a script will write this file from
 * it and a test will hold the two equal (plan, K3). Until then it carries
 * only the roles the empty app draws.
 */
object Palette {
    /** The ground, dark: `ftw.ground` 0x05 0x08 0x0F. The app opens dark. */
    val groundDark: Color = p3(0x05, 0x08, 0x0F)

    /** The ground, light: `ftw.ground` 0xF5 0xF6 0xF8. */
    val groundLight: Color = p3(0xF5, 0xF6, 0xF8)

    /** Ink, dark: `ftw.ink` 0xEE 0xF3 0xFF. */
    val inkDark: Color = p3(0xEE, 0xF3, 0xFF)

    /** Ink, light: `ftw.ink` 0x0A 0x0F 0x1A. */
    val inkLight: Color = p3(0x0A, 0x0F, 0x1A)

    private fun p3(red: Int, green: Int, blue: Int): Color =
        Color(red / 255f, green / 255f, blue / 255f, 1f, ColorSpaces.DisplayP3)
}
