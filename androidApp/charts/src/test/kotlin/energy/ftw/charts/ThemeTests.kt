package energy.ftw.charts

import androidx.compose.ui.graphics.colorspace.ColorSpaces
import java.io.File
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The app's palette as it draws. The hues are HannesB's drawing
 * (hannesb90/ftw-design); these tests hold only what keeps the app working:
 * every role is Display P3, text can be read, and no colour is written in
 * code. Ported from FTWKitTests/ThemeTests.swift.
 */
class ThemeTests {
    private fun ratio(role: String, surface: String, look: Look): Double {
        val roles = look.palette().roles()
        return contrast(roles.getValue(role), roles.getValue(surface))
    }

    /** Every role has a colour in Display P3, in light and in dark. */
    @Test
    fun everyRoleHasAColour() {
        val light = Palette.Light.roles()
        val dark = Palette.Dark.roles()
        for (role in light.keys) {
            assertTrue(light.getValue(role).colorSpace == ColorSpaces.DisplayP3 && dark.getValue(role).colorSpace == ColorSpaces.DisplayP3, role)
        }
    }

    /** Ink, ink2 and ink3 are text: 4.5:1 on the ground and on raised rows. */
    @Test
    fun textReadsOnEverySurface() {
        for (role in listOf("ink", "ink2", "ink3")) {
            for (look in listOf(Look.LIGHT, Look.DARK)) {
                for (surface in listOf("ground", "raised")) {
                    val r = ratio(role, surface, look)
                    assertTrue(r >= 4.5, "$role on $surface, $look: ${"%.2f".format(r)}:1")
                }
            }
        }
    }

    /**
     * No colour written in code outside Palette.kt. Colours live in the
     * catalog; Palette.kt holds its copy, which PaletteTests checks.
     */
    @Test
    fun noColourInCode() {
        val repo = File(assertNotNull(System.getProperty("ftw.repoRoot")), "androidApp")
        val code = listOf(Regex("""Color\(\s*0x"""), Regex("""Color\(\s*red"""), Regex("""Color\.rgb\("""), Regex("""Color\.parseColor\("""))
        val files = repo.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension == "kt" && "/src/main/" in it.path && it.name != "Palette.kt" }
            .toList()
        assertTrue(files.isNotEmpty())
        for (f in files) {
            for (r in code) assertFalse(r.containsMatchIn(f.readText()), "${f.relativeTo(repo).path} writes a colour in code")
        }
    }

    /** Theme.spring is SwiftUI's spring(duration: 0.35, bounce: 0.15) on Compose's unit mass. */
    @Test
    fun theSpringIsTheIPhones() {
        assertEquals(0.85f, Theme.SPRING_DAMPING_RATIO)
        assertEquals((2 * PI / 0.35) * (2 * PI / 0.35), Theme.SPRING_STIFFNESS.toDouble(), 0.01)
        val spec = Theme.spring<Float>()
        assertEquals(Theme.SPRING_DAMPING_RATIO, spec.dampingRatio)
        assertEquals(Theme.SPRING_STIFFNESS, spec.stiffness)
    }
}
