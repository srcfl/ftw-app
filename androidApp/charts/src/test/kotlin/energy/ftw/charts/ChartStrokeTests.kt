package energy.ftw.charts

import energy.ftw.kit.state.EnergyNode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Every stroke in `:charts` joins round. Compose joins with a miter by
 * default, and on a polyline a sharp turn then draws a point past the
 * data: 4.8 pt beyond the vertex for a 2.5 pt stroke turning 30°.
 * Ported from FTWKitTests/ChartStrokeTests.swift.
 */
class ChartStrokeTests {
    private fun sources(): List<Pair<String, String>> {
        val dir = File(assertNotNull(System.getProperty("ftw.repoRoot")), "androidApp/charts/src/main/kotlin/energy/ftw/charts")
        return dir.listFiles { f -> f.name.endsWith(".kt") }.orEmpty().sortedBy { it.name }.map { it.name to it.readText() }
    }

    /** The text of each call that opens at [open], up to its closing parenthesis. */
    private fun calls(open: String, text: String): List<String> {
        val out = ArrayList<String>()
        var at = text.indexOf(open)
        while (at >= 0) {
            var depth = 1
            var i = at + open.length
            while (i < text.length && depth > 0) {
                if (text[i] == '(') depth += 1 else if (text[i] == ')') depth -= 1
                i += 1
            }
            out.add(text.substring(at, i))
            at = text.indexOf(open, i)
        }
        return out
    }

    @Test
    fun everyStrokeStyleJoinsRound() {
        var styles = 0
        for ((name, text) in sources()) {
            // A Stroke( made anywhere but as a word inside another name.
            for (call in calls("Stroke(", text).filter { !it.startsWith("Stroke(val") }) {
                val before = text.indexOf(call).let { if (it > 0) text[it - 1] else ' ' }
                if (before.isLetterOrDigit()) continue
                styles += 1
                assertTrue(call.contains("join = StrokeJoin.Round"), "$name: $call")
            }
            // No other join, anywhere.
            assertTrue(!text.contains("StrokeJoin.Miter") && !text.contains("StrokeJoin.Bevel"), "$name joins with a corner")
        }
        assertTrue(styles > 0, "no Stroke found in :charts")
    }

    @Test
    fun eachNodeHasAScaleFloorAndARatingTakesItsPlace() {
        assertEquals(2_000.0, EnergyNode.HOME.scaleFloorW())
        assertEquals(3_000.0, EnergyNode.GRID.scaleFloorW())
        assertTrue(EnergyNode.entries.all { it.scaleFloorW() >= 2_000 })
        assertEquals(11_000.0, EnergyNode.CAR.scaleFloorW(rating = 11_000.0))
        assertEquals(3_000.0, EnergyNode.BATTERY.scaleFloorW(rating = Double.NaN))
    }
}
