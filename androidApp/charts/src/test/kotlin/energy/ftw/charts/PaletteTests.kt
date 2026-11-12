package energy.ftw.charts

import androidx.compose.ui.graphics.colorspace.ColorSpaces
import energy.ftw.kit.format.Flow.Tone
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One palette source: every role in Palette.kt is the catalog's, in every
 * look, to the byte, in Display P3. A colour changed on one side and not
 * the other fails here.
 */
class PaletteTests {
    @Test
    fun theCatalogAndKotlinHoldTheSameRoles() {
        assertEquals(13, Catalog.roles.size, "${Catalog.roles}")
        assertEquals(Catalog.roles.toSet(), Palette.Dark.roles().keys)
    }

    @Test
    fun everyRoleMatchesTheCatalogInEveryLook() {
        for (look in Look.entries) {
            val kotlin = look.palette().roles()
            for (role in Catalog.roles) {
                val want = Catalog.color(role, look)
                val have = kotlin.getValue(role)
                assertTrue(want.p3, "$role is not authored in Display P3 in the catalog")
                assertEquals(ColorSpaces.DisplayP3, have.colorSpace, "$role in $look")
                assertEquals(
                    want.bytes,
                    listOf(have.red, have.green, have.blue).map { (it * 255).roundToInt() },
                    "$role in $look",
                )
                assertEquals(want.alpha, have.alpha.toDouble(), 0.001, "$role's alpha in $look")
            }
        }
    }

    /** The flow's tones map to the energy roles, as on iPhone: the grid magenta both ways, the home ink. */
    @Test
    fun eachFlowToneHasItsRole() {
        val p = Palette.Dark
        assertEquals(p.ink3, p.color(Tone.MUTED))
        assertEquals(p.grid, p.color(Tone.IMPORTING))
        assertEquals(p.grid, p.color(Tone.EXPORTING))
        assertEquals(p.solar, p.color(Tone.SOLAR))
        assertEquals(p.stores, p.color(Tone.BATTERY))
        assertEquals(p.stores, p.color(Tone.CHARGING))
        assertEquals(p.gives, p.color(Tone.DISCHARGING))
        assertEquals(p.car, p.color(Tone.EV))
        assertEquals(p.ink, p.color(Tone.HOUSE))
    }
}
