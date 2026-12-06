package energy.ftw.charts

import energy.ftw.shared.charts.YDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Light means live: only a live trace glows, and only in the dark; the
 * cache never does, and what is not live is ink. Lines have volume.
 */
class TraceInkTests {
    private val dark = Palette.Dark
    private val light = Palette.Light
    private val battery = TraceLook(dark.stores, dark.stores, "↑ CHARGING", "↓ DISCHARGING")

    @Test
    fun aCacheNeverGlows() {
        for (isDark in listOf(true, false)) {
            for (keeps in listOf(true, false)) {
                for (strength in listOf(0.0, 0.5, 1.0)) {
                    val s = TraceInk.strokes(battery, isLive = false, dark = isDark, ink = dark.ink2, keepsColour = keeps, strength = strength)
                    assertFalse(s.glows, "dark $isDark keeps $keeps strength $strength")
                    assertEquals(1, s.up.size)
                    assertEquals(1, s.down.size)
                }
            }
        }
    }

    @Test
    fun lightModeHasNoGlow() {
        val s = TraceInk.strokes(battery.copy(up = light.stores, down = light.stores), isLive = true, dark = false, ink = light.ink2)
        assertFalse(s.glows)
        assertEquals(listOf(TraceStrokes.Pass(light.stores, TraceInk.LINE)), s.up)
        assertFalse(TraceInk.glows(live = true, dark = false))
    }

    @Test
    fun aLiveTraceGlowsInItsColourUnderTheLine() {
        val s = TraceInk.strokes(battery, isLive = true, dark = true, ink = dark.ink2)
        assertTrue(s.glows)
        assertEquals(listOf(TraceInk.LINE * 2.8, TraceInk.LINE * 1.8, TraceInk.LINE), s.up.map { it.width })
        assertEquals(listOf(0.12f, 0.25f, 1f), s.up.map { it.color.alpha / dark.stores.alpha }.map { Math.round(it * 100) / 100f })
        assertTrue(s.up.all { it.color.copy(alpha = 1f) == dark.stores.copy(alpha = 1f) })
    }

    @Test
    fun aTraceThatIsNotLiveIsInkAndAStoredMeanKeepsItsColour() {
        val quiet = TraceInk.strokes(battery, isLive = false, dark = true, ink = dark.ink2)
        assertEquals(dark.ink2, quiet.up.single().color)
        val stored = TraceInk.strokes(battery, isLive = false, dark = true, ink = dark.ink2, keepsColour = true)
        assertEquals(dark.stores, stored.up.single().color)
    }

    @Test
    fun aDecayingGlowFadesAndThenGoes() {
        val half = TraceInk.strokes(battery, isLive = true, dark = true, ink = dark.ink2, strength = 0.5)
        // An sRGB colour keeps its alpha in eight bits.
        assertEquals(0.06f, half.up[0].color.alpha / dark.stores.alpha, 1f / 255)
        assertFalse(TraceInk.strokes(battery, isLive = true, dark = true, ink = dark.ink2, strength = 0.0).glows)
    }

    @Test
    fun linesHaveVolume() {
        assertTrue(TraceInk.LINE >= 2.0)
        assertTrue(TraceInk.OTHER_LINE >= 2.0)
    }

    @Test
    fun theEaseRunsFromNothingToWholeAndStopsThere() {
        assertEquals(0.0, TraceInk.ease(0.0, 0.25))
        assertEquals(1.0, TraceInk.ease(0.25, 0.25))
        assertEquals(1.0, TraceInk.ease(9.0, 0.25))
        val mid = TraceInk.ease(0.125, 0.25)
        assertTrue(mid > 0.75 && mid < 0.85, "$mid")
        assertEquals(0.0, TraceInk.ease(-1.0, 0.25))
    }

    @Test
    fun aRescaleMovesAValueFromOneScaleToTheSamePlaceOnTheOther() {
        val a = YDomain(-1_000.0, 3_000.0)
        val b = YDomain(-2_000.0, 2_000.0)
        val h = 200.0
        val r = TraceInk.rescale(a, b, h)
        fun y(d: YDomain, v: Double) = (1 - (v - d.lower) / d.span) * h
        for (v in listOf(-1_000.0, 0.0, 1_500.0, 3_000.0)) assertEquals(y(b, v), r.y(y(a, v)), 1e-9)
        assertTrue(TraceInk.rescale(a, a, h).isIdentity)
        assertTrue(TraceInk.rescale(a, YDomain(0.0, 0.0), h).isIdentity)
    }

    @Test
    fun aScaleOnItsWayLiesBetweenItsEnds() {
        val a = YDomain(0.0, 1_000.0)
        val b = YDomain(-500.0, 3_000.0)
        assertEquals(YDomain(-250.0, 2_000.0), TraceInk.between(a, b, 0.5))
        assertEquals(b, TraceInk.between(a, b, 1.0))
    }
}
