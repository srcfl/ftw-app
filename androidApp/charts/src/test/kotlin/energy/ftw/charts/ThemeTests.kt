package energy.ftw.charts

import androidx.compose.ui.graphics.colorspace.ColorSpaces
import java.io.File
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The app's palette as it draws. Text reaches 4.5:1 on every surface it
 * sits on, in light and dark; an energy colour reads as a word in light and
 * as a stroke without its glow in dark; increased contrast only ever raises
 * it; and no orange is left. Ported from FTWKitTests/ThemeTests.swift.
 */
class ThemeTests {
    private val energy = listOf("solar", "gives", "stores", "grid", "car")

    private fun ratio(role: String, surface: String, look: Look): Double {
        val roles = look.palette().roles()
        return contrast(roles.getValue(role), roles.getValue(surface))
    }

    /** Display P3, with a light and a dark colour, for every role. */
    @Test
    fun everyRoleIsDisplayP3InLightAndDark() {
        val light = Palette.Light.roles()
        val dark = Palette.Dark.roles()
        for (role in light.keys) {
            assertTrue(light.getValue(role).colorSpace == ColorSpaces.DisplayP3 && dark.getValue(role).colorSpace == ColorSpaces.DisplayP3, role)
            assertNotEquals(light.getValue(role), dark.getValue(role), "$role has no dark variant")
        }
    }

    /** Ink, ink2 and ink3 are text: 4.5:1 on the ground and on raised rows, in every look. */
    @Test
    fun textReadsOnEverySurface() {
        for (role in listOf("ink", "ink2", "ink3")) {
            for (look in Look.entries) {
                for (surface in listOf("ground", "raised")) {
                    val r = ratio(role, surface, look)
                    assertTrue(r >= 4.5, "$role on $surface, $look: ${"%.2f".format(r)}:1")
                }
            }
        }
    }

    /**
     * An energy colour reads as a word, 4.5:1 on the ground in light and in
     * dark (HannesB's drawing sets the dark hues). Live, alarm and the price
     * levels read as words in both.
     */
    @Test
    fun energyAndStatesRead() {
        for (role in energy + listOf("live", "alarm", "priceCheap", "priceNormal", "priceDear", "warn")) {
            val light = ratio(role, "ground", Look.LIGHT)
            val dark = ratio(role, "ground", Look.DARK)
            assertTrue(light >= 4.5, "$role in light: ${"%.2f".format(light)}:1")
            assertTrue(dark >= 4.5, "$role in dark: ${"%.2f".format(dark)}:1")
        }
    }

    /** Increased contrast turns ink3 into ink2, and raises it on every surface. */
    @Test
    fun increaseContrastMakesInk3Ink2() {
        for ((normal, high) in listOf(Look.LIGHT to Look.LIGHT_HIGH, Look.DARK to Look.DARK_HIGH)) {
            assertEquals(normal.palette().ink2, high.palette().ink3)
            for (surface in listOf("ground", "raised")) {
                assertTrue(ratio("ink3", surface, high) > ratio("ink3", surface, normal))
            }
        }
    }

    /**
     * The system tint is ink, with the ground for its words. The launch
     * window is the dark ground, which colors.xml in :app holds and
     * LaunchColorsTest there checks.
     */
    @Test
    fun theTintIsInk() {
        for (dark in listOf(true, false)) {
            val p = Palette.of(dark)
            val scheme = p.colorScheme(dark)
            assertEquals(p.ink, scheme.primary)
            assertEquals(p.ground, scheme.onPrimary)
            assertEquals(p.ground, scheme.background)
            assertEquals(p.alarm, scheme.error)
        }
    }

    /**
     * No 0.3 orange in any source or resource of the Android app, and no
     * colour written in code outside Palette.kt. Colours live in the
     * catalog; Palette.kt holds its copy, which PaletteTests checks.
     */
    @Test
    fun noOrangeAndNoColourInCode() {
        val repo = File(assertNotNull(System.getProperty("ftw.repoRoot")), "androidApp")
        val orange = listOf("DA7F00", "FFAC41")
        val code = listOf(Regex("""Color\(\s*0x"""), Regex("""Color\(\s*red"""), Regex("""Color\.rgb\("""), Regex("""Color\.parseColor\("""))
        val files = repo.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension in setOf("kt", "kts", "xml") && "/src/main/" in it.path }
            .toList()
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val shown = f.relativeTo(repo).path
            val text = f.readText()
            for (hex in orange) assertFalse(text.uppercase().contains(hex), "$shown holds #$hex")
            if (f.extension == "kt" && f.name != "Palette.kt") {
                for (r in code) assertFalse(r.containsMatchIn(text), "$shown writes a colour in code")
            }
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
