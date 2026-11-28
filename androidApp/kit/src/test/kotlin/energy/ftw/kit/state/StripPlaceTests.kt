package energy.ftw.kit.state

import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.support.ManualScheduler
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The plan's strip at one height and in one place on Now and on Plan
 * (Hannes, 21 Nov 2026), from the page and the home's shape alone. From
 * StripPlaceTests.swift.
 */
class StripPlaceTests {
    private fun close(a: Double, b: Double) = abs(a - b) < 0.001

    /** Now's own arithmetic: the plan block holds the column's foot at its least plus what `NowLayout` grows the price row by. */
    @Test
    fun nowsPlanHoldsTheFoot() {
        val axis = FlowPlan.least(listOf(EnergyNode.SOLAR, EnergyNode.BATTERY, EnergyNode.HOME, EnergyNode.GRID))
        var column = 150.0
        while (column <= 1_100) {
            for (plan in listOf(150.0, 218.0, 304.0)) {
                for (least in listOf(NowLayout.MIN_FLOW, axis)) {
                    val p = StripPlace(column, plan = plan, least = least)
                    val l = NowLayout.of(room = column - plan, least = least)
                    assertEquals(l, p.now)
                    assertEquals(l.price, p.price)
                    assertTrue(close(p.planTop + p.planHeight, column), "$column $plan")
                    assertTrue(close(p.planHeight, plan + l.grow))
                    assertTrue(p.top == p.planTop && p.height == p.planHeight)
                }
            }
            column += 13
        }
    }

    /** Plan measures the parts, Now the whole block: the same place. */
    @Test
    fun thePartsGiveNowsPlace() {
        var column = 150.0
        while (column <= 1_100) {
            for (car in listOf<Double?>(null, 48.0, 53.0)) {
                val over = car?.let { it + StripPlace.CAR_GAP } ?: 0.0
                val whole = StripPlace(column, plan = STRIP + over)
                val parts = StripPlace.parts(column, strip = STRIP, car = car)
                assertEquals(whole.now, parts.now)
                assertEquals(whole.planTop, parts.planTop)
                assertEquals(whole.planHeight, parts.planHeight)
                assertTrue(close(parts.top, whole.planTop + over))
                assertTrue(close(parts.top + parts.height, column))
                assertTrue(close(parts.height, STRIP + parts.now.grow))
            }
            column += 11
        }
    }

    /** The two phones the change was checked on, with the demo's home at the default text size. */
    @Test
    fun theTwoPhones() {
        val pro = StripPlace.parts(column = 659.0, strip = STRIP, car = CAR)
        assertTrue(close(pro.top + 116, 536.907))
        assertTrue(close(pro.height, 238.093))
        assertTrue(close(pro.price, 105.76))
        val e = StripPlace.parts(column = 644.0, strip = STRIP, car = CAR)
        assertTrue(close(e.top + 101, 510.507))
        assertTrue(close(e.height, 234.493))
        assertTrue(close(e.price, 102.16))
        // Both give the dial its full size.
        assertEquals(StripPlace.MOST_DIAL, pro.dial(width = 370.0, inset = 12.0)?.side)
        assertEquals(StripPlace.MOST_DIAL, e.dial(width = 358.0, inset = 12.0)?.side)
    }

    /** The dial takes the room over the strip: centred in it, at least the gap over the strip. */
    @Test
    fun theDialTakesTheRoomOverTheStrip() {
        val inset = 12.0
        var some = 0
        var none = 0
        var column = 150.0
        while (column <= 1_100) {
            for (width in listOf(280.0, 358.0, 370.0, 640.0)) {
                val p = StripPlace.parts(column, strip = STRIP, car = CAR)
                val d = p.dial(width = width, inset = inset)
                if (d == null) {
                    assertTrue(min(StripPlace.MOST_DIAL, min(width, p.top - inset - StripPlace.DIAL_GAP)) < StripPlace.LEAST_DIAL)
                    none += 1
                    continue
                }
                some += 1
                assertTrue(d.side >= StripPlace.LEAST_DIAL && d.side <= StripPlace.MOST_DIAL && d.side <= width)
                assertTrue(d.y >= inset - 0.001)
                val above = d.y - inset
                val below = p.top - (d.y + d.side)
                assertTrue(below >= StripPlace.DIAL_GAP - 0.001)
                assertTrue(close(above, below - StripPlace.DIAL_GAP), "$column $width")
            }
            column += 7
        }
        assertTrue(some > 0 && none > 0)
        // A narrow page: the width bounds the dial.
        assertEquals(300.0, StripPlace.parts(column = 900.0, strip = STRIP, car = CAR).dial(width = 300.0, inset = inset)?.side)
    }

    /** A window wider than high stands Now's flow and plan side by side. */
    @Test
    fun aWideWindowStandsSideBySide() {
        assertFalse(StripPlace.sideBySide(402.0, 675.0))
        assertFalse(StripPlace.sideBySide(600.0, 500.0))
        assertTrue(StripPlace.sideBySide(1_180.0, 700.0))
    }

    /** Plan reads the nodes Now draws: the bare shape before the box has ever answered, then the stream's. */
    @Test
    fun planReadsTheNodesNowDraws() = runTest {
        val site = SiteModel(siteId = "s1", build = "test", ua = "test", scheduler = ManualScheduler(CarTextTests.t), scope = backgroundScope, files = null)
        val chargers = LoadpointsModel(site, backgroundScope, null)
        assertEquals(NowFlow.skeleton, NowFlow.drawn(site, chargers))

        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        rig.run(1_500.0)
        assertTrue(home.site.session.fields.isNotEmpty())
        val drawn = NowFlow.drawn(home.site, home.loadpoints)
        assertEquals(NowFlow.readings(home.site, home.loadpoints), drawn)
        assertTrue(drawn.any { it.node == EnergyNode.CAR })
    }

    private companion object {
        /** The strip at its least at the default text size, as the simulator measured it: 457 px at 3x. */
        const val STRIP: Double = 457.0 / 3

        /** Now's car row at the default text size. */
        const val CAR: Double = 48.0
    }
}
