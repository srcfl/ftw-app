package energy.ftw.shared.charts

import energy.ftw.shared.Words
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The price axis from zero: a round top just over the dearest, so a bar's
 * height is its price. Erik's morning, 438 to 556 öre, is the case that
 * started it. Ported from FTWSharedTests/PriceScaleTests.swift.
 */
class PriceScaleTests {
    @Test
    fun theTopIsTheFirstRoundFigureOverTheDearest() {
        assertEquals(600.0, PriceScale.round(556.0))
        assertEquals(200.0, PriceScale.round(182.0))
        assertEquals(150.0, PriceScale.round(142.0))
        assertEquals(50.0, PriceScale.round(50.0))
        assertEquals(1_500.0, PriceScale.round(1_250.0))
        assertEquals(2.5, PriceScale.round(2.3))
    }

    /**
     * 438 öre stands at 73 % of the strip and 556 at 93 %: a fifth apart,
     * as the prices are, not the floor against the top.
     */
    @Test
    fun ericsMorningReadsAsAFifthDearer() = Words.withLanguage(Words.Language.EN) {
        val s = PriceScale(listOf(462.0, 438.0, 556.0, 528.0), currency = "SEK")
        assertTrue(s.top == 600.0 && s.bottom == 0.0)
        assertEquals(listOf(300.0, 600.0), s.lines)
        assertTrue(abs(s.fraction(438.0) - 0.73) < 0.001)
        assertTrue(abs(s.fraction(556.0) - 0.9267) < 0.001)
        assertEquals(0.0, s.zero)
        assertEquals("300", s.label(300.0))
    }

    /** A price below zero hangs under the zero line, on a round figure. */
    @Test
    fun aPriceBelowZeroHangsUnderTheLine() {
        val s = PriceScale(listOf(-12.0, 40.0, 96.0), currency = "SEK")
        assertTrue(s.top == 100.0 && s.bottom == -15.0)
        assertTrue(abs(s.zero - 15.0 / 115) < 1e-9)
        assertTrue(s.fraction(-12.0) < s.zero)
    }

    /**
     * Nothing priced, or a window of zeros, still has a top, so a strip
     * keeps its shape and draws nothing taller than the floor.
     */
    @Test
    fun anEmptyWindowKeepsItsShape() {
        val empty = PriceScale(emptyList(), currency = "SEK")
        assertTrue(empty.top == 1.0 && empty.bottom == 0.0)
        assertEquals(0.0, PriceScale(listOf(0.0, 0.0), currency = "SEK").fraction(0.0))
    }

    /**
     * The top rounds in the unit drawn: crowns for a Czech home, where a
     * minor unit is a haléř.
     */
    @Test
    fun theTopRoundsInTheUnitDrawn() {
        val s = PriceScale(listOf(230.0), currency = "CZK")
        assertEquals(250.0, s.top)
        val label = s.label(250.0)
        assertTrue(label == "2,5" || label == "2.5", label)
    }

    /**
     * A tick stands on zero like every other price bar: half the top is the
     * fourth step, and a price under zero the lowest. From the dial's part
     * of FTWSharedTests/WatchTests.swift.
     */
    @Test
    fun aTickStandsOnZero() {
        val scale = PriceScale(listOf(0.0, 100.0))
        assertEquals(3, scale.step(50.0) - 1)
        assertEquals(7, scale.step(100.0) - 1)
        assertEquals(0, scale.step(-5.0) - 1)
    }
}
