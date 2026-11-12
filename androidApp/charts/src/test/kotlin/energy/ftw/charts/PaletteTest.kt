package energy.ftw.charts

import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

class PaletteTest {
    @Test
    fun theGroundMatchesThePhone() {
        val ground = Palette.groundDark
        assertEquals(ColorSpaces.DisplayP3, ground.colorSpace)
        assertEquals(listOf(0x05, 0x08, 0x0F), listOf(ground.red, ground.green, ground.blue).map { (it * 255).roundToInt() })
    }
}
