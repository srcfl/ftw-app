package energy.ftw.charts

import energy.ftw.shared.PriceSlot
import energy.ftw.shared.charts.BarRun
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.PriceChart
import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The price chart's shapes and figures with no prices, one, a zero and a
 * price that is not a number: nothing drawn that is not a number, and no
 * bar for a slot without a price.
 */
class PriceBarsTests {
    private val clock = ZoneClock.of(ZoneId.of("UTC"))
    private val hour = 3_600_000.0
    private val now = 1_800_000_000_000.0 - (1_800_000_000_000.0 % hour)
    private val plot = CGRect(8.0, 20.0, 300.0, 160.0)
    private val width: (String) -> Double = { it.length * 6.0 }

    private fun chart(prices: List<Double>): PriceChart = PriceChart.build(
        prices.mapIndexed { i, p -> PriceSlot(startMs = now + i * hour, durationMs = hour, spotMinor = p, totalMinor = p) },
        currency = "SEK", nowMs = now, clock = clock,
    )

    private fun all(s: PriceShapes): List<BarRun> = s.cheap + s.middle + s.dear + s.now + s.planned.flatMap { it.second }

    private fun finite(s: PriceShapes) {
        for (r in all(s)) {
            assertTrue(listOf(r.rect.minX, r.rect.minY, r.rect.width, r.rect.height).all { it.isFinite() }, "$r")
            assertTrue(r.rect.width > 0 && r.rect.height > 0, "$r")
        }
        assertTrue(s.baseline.isFinite())
        s.averageY?.let { assertTrue(it.isFinite()) }
        s.nowX?.let { assertTrue(it.isFinite()) }
    }

    @Test
    fun noPricesDrawNoBarsNoFiguresAndNoAverage() {
        val c = chart(emptyList())
        val s = PriceShapes.of(c, plot, 2.625)
        finite(s)
        assertEquals(emptyList(), all(s))
        assertNull(s.averageY)
        assertEquals(emptyList(), PriceBarsDrawing.figures(c, plot, 2.625, width))
    }

    @Test
    fun onePriceIsOneBarWithOneFigure() {
        val c = chart(listOf(80.0)).copy(high = 0, low = 0)
        val s = PriceShapes.of(c, plot, 2.625)
        finite(s)
        assertEquals(1, all(s).size)
        val figures = PriceBarsDrawing.figures(c, plot, 2.625, width)
        assertEquals(1, figures.size, "the dearest and the cheapest are the same slot")
        assertTrue(figures.single().y.isFinite() && figures.single().x.isFinite())
    }

    @Test
    fun aZeroPriceDrawsNoBarAndItsFigureStandsOnZero() {
        val c = chart(listOf(50.0, 0.0, 70.0))
        val s = PriceShapes.of(c, plot, 2.625)
        finite(s)
        assertEquals(2, all(s).size)
        val zero = PriceBarsDrawing.figures(c, plot, 2.625, width).single { it.index == 1 }
        assertTrue(!zero.below && zero.y <= s.baseline)
    }

    @Test
    fun aPriceThatIsNotANumberDrawsNothing() {
        val base = chart(listOf(50.0, 90.0, 70.0))
        val c = base.copy(shown = base.shown.mapIndexed { i, v -> if (i == 1) Double.NaN else v }, meanShown = Double.NaN)
        val s = PriceShapes.of(c, plot, 2.625)
        finite(s)
        assertEquals(2, all(s).size)
        assertNull(s.averageY)
        val figures = PriceBarsDrawing.figures(c, plot, 2.625, width)
        assertTrue(figures.none { it.index == 1 }, "$figures")
        assertTrue(figures.all { it.x.isFinite() && it.y.isFinite() })
    }

    @Test
    fun aPlotWithNoWidthDrawsNoBarsAndNoNumbersThatAreNot() {
        val c = chart(listOf(50.0, 90.0, 70.0))
        val s = PriceShapes.of(c, CGRect(8.0, 20.0, 0.0, 160.0), 2.625)
        finite(s)
        assertEquals(emptyList(), all(s))
        assertTrue(PriceBarsDrawing.figures(c, CGRect(8.0, 20.0, 0.0, 160.0), 2.625, width).all { it.x.isFinite() && it.y.isFinite() })
    }
}
