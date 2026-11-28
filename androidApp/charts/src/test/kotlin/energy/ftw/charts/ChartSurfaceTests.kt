package energy.ftw.charts

import energy.ftw.shared.charts.CGPoint
import energy.ftw.shared.charts.CGRect
import energy.ftw.shared.charts.CGSize
import energy.ftw.shared.charts.ChartPath
import kotlin.test.Test
import kotlin.test.assertEquals

/** A `:shared` path into Compose's commands, and the frame around a plot. */
class ChartSurfaceTests {
    private class Recording : PathSink {
        val calls = ArrayList<String>()

        override fun moveTo(x: Float, y: Float) {
            calls.add("move $x $y")
        }

        override fun lineTo(x: Float, y: Float) {
            calls.add("line $x $y")
        }

        override fun quadraticTo(x1: Float, y1: Float, x2: Float, y2: Float) {
            calls.add("quad $x1 $y1 $x2 $y2")
        }

        override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            calls.add("cubic $x1 $y1 $x2 $y2 $x3 $y3")
        }

        override fun close() {
            calls.add("close")
        }
    }

    @Test
    fun aPathTakesEachCommandInPixelsAtTheDensity() {
        val path = ChartPath(
            listOf(
                ChartPath.Element.Move(CGPoint(1.0, 2.0)),
                ChartPath.Element.Line(CGPoint(3.0, 4.0)),
                ChartPath.Element.Quad(to = CGPoint(5.0, 6.0), control = CGPoint(7.0, 8.0)),
                ChartPath.Element.Curve(to = CGPoint(9.0, 10.0), control1 = CGPoint(11.0, 12.0), control2 = CGPoint(13.0, 14.0)),
                ChartPath.Element.Close,
            ),
        )
        val sink = Recording()
        path.emit(2.625f, sink)
        assertEquals(
            listOf(
                "move 2.625 5.25",
                "line 7.875 10.5",
                // Compose takes the control first, as CoreGraphics names it second.
                "quad 18.375 21.0 13.125 15.75",
                "cubic 28.875 31.5 34.125 36.75 23.625 26.25",
                "close",
            ),
            sink.calls,
        )
    }

    @Test
    fun anEmptyPathDrawsNothing() {
        val sink = Recording()
        ChartPath().emit(3f, sink)
        assertEquals(emptyList(), sink.calls)
    }

    @Test
    fun thePlotLeavesTheFramesRoomAndNeverGoesNegative() {
        val frame = ChartFrame(top = 20.0, bottom = 18.0, trailing = 40.0, leading = 8.0)
        assertEquals(CGRect(8.0, 20.0, 352.0, 162.0), frame.plot(CGSize(400.0, 200.0)))
        assertEquals(CGRect(8.0, 20.0, 0.0, 0.0), frame.plot(CGSize(10.0, 10.0)))
    }

    @Test
    fun aMonoLabelGrowsWithTheTextAndStopsWhereMonoStops() {
        assertEquals(10.0, ChartText.size(10.0, 1f))
        assertEquals(13.0, ChartText.size(10.0, 1.3f), 1e-6)
        assertEquals(10.0 * Theme.MONO_MOST_SCALE, ChartText.size(10.0, 2f), 1e-6)
    }
}
