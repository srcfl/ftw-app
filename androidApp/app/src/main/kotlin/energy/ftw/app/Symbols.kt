package energy.ftw.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The tabs' and Settings' symbols, drawn for FTW on a 24 unit grid, as
 * `NodeSymbols` draws Now's. SF Symbols do not ship on Android; each of
 * these keeps the iPhone's symbol of the same name plain, and takes the
 * tint of the text beside it. Each is built once.
 */
internal enum class Symbol(val sfName: String) {
    BOLT("bolt"),
    BOLT_FILL("bolt.fill"),
    CALENDAR("calendar"),
    CALENDAR_FILL("calendar.fill"),
    CHART_BAR("chart.bar"),
    CHART_BAR_FILL("chart.bar.fill"),
    GEAR("gearshape"),
    GEAR_FILL("gearshape.fill"),
    BOX("shippingbox"),
    CLOUD("cloud"),
    CLOUD_FILL("cloud.fill"),
    CLOUD_SLASH("cloud.slash"),
    INFO("info.circle"),
    PRIVACY("hand.raised"),
    EXIT("xmark.circle"),
    HALF("circle.lefthalf.filled"),
    CHECK("checkmark"),
    ARCHIVE("archivebox"),
    QUESTION("questionmark.circle"),
    WAVES("dot.radiowaves.left.and.right"),
    HOURGLASS("hourglass"),
    SEAL("checkmark.seal"),
    OPEN("arrow.up.right.square"),
    PERSON("person.crop.circle.badge.questionmark"),
    DOWN("arrow.down.circle"),
    BACK("chevron.backward"),
    CHEVRON("chevron.forward"),
    UP_DOWN("chevron.up.chevron.down"),
    SHARE("square.and.arrow.up"),
    QR("qrcode.viewfinder"),
    PAUSE_FILL("pause.fill"),
    PLAN_CLOCK("calendar.badge.clock"),
    DOTTED("circle.dotted"),
    STOP_FILL("stop.fill"),
    PLUS("plus"),
    MINUS("minus"),
    CHEVRON_DOWN("chevron.down"),
    ENLARGE("arrow.up.left.and.arrow.down.right"),
    CAR_SIDE("car.side"),
    WARNING_FILL("exclamationmark.triangle.fill"),
    CHECK_CIRCLE("checkmark.circle"),
    DIAL("circle.dashed"),
    LANES("chart.bar.xaxis"),
    CIRCLE("circle"),
    CIRCLE_FILL("circle.fill"),
    CHECK_CIRCLE_FILL("checkmark.circle.fill"),
    ALARM("exclamationmark.octagon.fill"),
    ELLIPSIS("ellipsis.circle"),
    BELL("bell"),
    BELL_SLASH("bell.slash"),
    XMARK("xmark"),
    SPARKLES("sparkles"),
    BUBBLES("bubble.left.and.bubble.right"),
    KEYBOARD("keyboard"),
    PICTURE("photo"),
    CAMERA_OFF("video.slash"),
    ;

    val vector: ImageVector get() = built.getOrPut(this) { build(this) }

    companion object {
        private val built = HashMap<Symbol, ImageVector>()

        /** A tab's symbol by the iPhone's name; the chosen tab fills it. */
        fun tab(sfName: String, selected: Boolean): Symbol = when (sfName) {
            "bolt" -> if (selected) BOLT_FILL else BOLT
            "calendar" -> if (selected) CALENDAR_FILL else CALENDAR
            "chart.bar" -> if (selected) CHART_BAR_FILL else CHART_BAR
            else -> if (selected) GEAR_FILL else GEAR
        }

        private fun build(symbol: Symbol): ImageVector = when (symbol) {
            BOLT -> vector(stroke = listOf(BOLT_PATH))
            BOLT_FILL -> vector(fill = listOf(BOLT_PATH))
            CALENDAR -> vector(stroke = listOf(CALENDAR_BODY, "M3,10h18", CALENDAR_RINGS))
            CALENDAR_FILL -> vector(fill = listOf(CALENDAR_TOP), stroke = listOf(CALENDAR_BODY, CALENDAR_RINGS, CALENDAR_DOTS))
            CHART_BAR -> vector(stroke = listOf(BARS))
            CHART_BAR_FILL -> vector(fill = listOf(BARS), stroke = listOf(BARS))
            GEAR -> vector(stroke = listOf(gear(), circle(12.0, 12.0, 3.0)))
            GEAR_FILL -> vector(fill = listOf(gear() + circle(12.0, 12.0, 3.2)))
            BOX -> vector(stroke = listOf("M12,2.8l8.5,4.4v9.6L12,21.2l-8.5,-4.4V7.2Z", "M3.5,7.2L12,11.6l8.5,-4.4", "M12,11.6v9.6", "M7.8,5l8.5,4.4"))
            CLOUD -> vector(stroke = listOf(CLOUD_PATH))
            CLOUD_FILL -> vector(fill = listOf(CLOUD_PATH), stroke = listOf(CLOUD_PATH))
            CLOUD_SLASH -> vector(stroke = listOf(CLOUD_PATH, "M4,4l16,16"))
            INFO -> vector(fill = listOf(circle(12.0, 7.8, 1.2)), stroke = listOf(RING, "M12,11v6.2"))
            PRIVACY -> vector(stroke = listOf("M12,2.8l7.5,3v5.4c0,4.6 -3.1,8.5 -7.5,10.2c-4.4,-1.7 -7.5,-5.6 -7.5,-10.2V5.8Z"))
            EXIT -> vector(stroke = listOf(RING, "M9,9l6,6M15,9l-6,6"))
            HALF -> vector(fill = listOf("M12,3a9,9 0 0 0 0,18Z"), stroke = listOf(RING))
            CHECK -> vector(stroke = listOf("M4.5,12.5l4.8,4.8L19.5,7"))
            ARCHIVE -> vector(stroke = listOf("M3,4.5h18v4.5H3Z", "M4.8,9v10.5h14.4V9", "M9.8,13h4.4"))
            QUESTION -> vector(
                fill = listOf(circle(12.0, 16.9, 1.2)),
                stroke = listOf(RING, "M9.4,9.4a2.6,2.6 0 1 1 3.8,2.3c-0.8,0.4 -1.2,1 -1.2,1.8v0.6"),
            )
            WAVES -> vector(
                fill = listOf(circle(12.0, 12.0, 1.8)),
                stroke = listOf("M8.2,8.2a5.4,5.4 0 0 0 0,7.6M15.8,8.2a5.4,5.4 0 0 1 0,7.6M5.4,5.4a9.3,9.3 0 0 0 0,13.2M18.6,5.4a9.3,9.3 0 0 1 0,13.2"),
            )
            HOURGLASS -> vector(stroke = listOf("M6.5,3h11M6.5,21h11", "M8,3c0,5 8,5 8,9s-8,4 -8,9M16,3c0,5 -8,5 -8,9s8,4 8,9"))
            SEAL -> vector(stroke = listOf(RING, "M8,12.3l2.7,2.7L16.2,9.5"))
            OPEN -> vector(stroke = listOf("M10,4H6a2,2 0 0 0 -2,2v12a2,2 0 0 0 2,2h12a2,2 0 0 0 2,-2v-4", "M13.5,4H20v6.5", "M20,4l-9,9"))
            PERSON -> vector(fill = listOf(circle(12.0, 9.4, 3.2)), stroke = listOf(RING, "M6.6,18.4c1.3,-2.4 3.2,-3.6 5.4,-3.6s4.1,1.2 5.4,3.6"))
            DOWN -> vector(stroke = listOf(RING, "M12,7v9.5", "M8.2,12.8L12,16.6l3.8,-3.8"))
            BACK -> vector(stroke = listOf("M15,4.5L7.5,12L15,19.5"), mirrored = true)
            CHEVRON -> vector(stroke = listOf("M9.5,6l6,6l-6,6"), mirrored = true, width = 2f)
            UP_DOWN -> vector(stroke = listOf("M8,9.5l4,-4l4,4", "M8,14.5l4,4l4,-4"), width = 2f)
            QR -> vector(
                // A QR's three eyes and some of its dots, in the finder.
                fill = listOf("M6.6,6.6h4.6v4.6h-4.6Z M7.6,7.6h2.6v2.6h-2.6Z M8.3,8.3h1.2v1.2h-1.2Z", "M12.8,6.6h4.6v4.6h-4.6Z M13.8,7.6h2.6v2.6h-2.6Z M14.5,8.3h1.2v1.2h-1.2Z", "M6.6,12.8h4.6v4.6h-4.6Z M7.6,13.8h2.6v2.6h-2.6Z M8.3,14.5h1.2v1.2h-1.2Z", "M12.8,12.8h1.3v1.3h-1.3Z M15.6,12.8h1.3v1.3h-1.3Z M14.2,14.2h1.3v1.3h-1.3Z M12.8,15.6h1.3v1.3h-1.3Z M16.1,15.6h1.3v1.3h-1.3Z"),
                stroke = listOf("M2.8,7.6V5.3a2.5,2.5 0 0 1 2.5,-2.5h2.3M16.4,2.8h2.3a2.5,2.5 0 0 1 2.5,2.5v2.3M21.2,16.4v2.3a2.5,2.5 0 0 1 -2.5,2.5h-2.3M7.6,21.2H5.3a2.5,2.5 0 0 1 -2.5,-2.5v-2.3"),
            )
            PAUSE_FILL -> vector(fill = listOf("M6.5,4.5h3.6v15H6.5Z", "M13.9,4.5h3.6v15h-3.6Z"))
            PLAN_CLOCK -> vector(stroke = listOf("M13,20.5H5.5A2.5,2.5 0 0 1 3,18v-10.5A2.5,2.5 0 0 1 5.5,5h13A2.5,2.5 0 0 1 21,7.5V11", "M3,10h18", CALENDAR_RINGS, "M17.5,13.2a4,4 0 1 0 0.01,0Z", "M17.5,15.2v2l1.4,0.9"))
            DOTTED -> vector(stroke = listOf(dots()), width = 2.2f)
            STOP_FILL -> vector(fill = listOf("M7,5h10a2,2 0 0 1 2,2v10a2,2 0 0 1 -2,2H7a2,2 0 0 1 -2,-2V7a2,2 0 0 1 2,-2Z"))
            PLUS -> vector(stroke = listOf("M12,5v14M5,12h14"), width = 2f)
            MINUS -> vector(stroke = listOf("M5,12h14"), width = 2f)
            CHEVRON_DOWN -> vector(stroke = listOf("M6,9.5l6,6l6,-6"), width = 2f)
            ENLARGE -> vector(stroke = listOf("M4,10V4h6", "M4,4l6.5,6.5", "M20,14v6h-6", "M20,20l-6.5,-6.5"), width = 2f)
            CAR_SIDE -> vector(stroke = listOf("M3,15.5v-3.2l2.3,-4.3a2,2 0 0 1 1.8,-1h7.6a2,2 0 0 1 1.6,0.8L19.5,11.5l1.5,0.6v3.4", "M3,15.5h1.6M9.4,15.5h5.2M19.4,15.5H21", circle(7.0, 15.8, 2.2), circle(17.0, 15.8, 2.2)))
            WARNING_FILL -> vector(fill = listOf("M10.3,4.1a2,2 0 0 1 3.4,0l7.4,12.8a2,2 0 0 1 -1.7,3H4.6a2,2 0 0 1 -1.7,-3Z M11,9h2v5.5h-2Z M12,15.9a1.2,1.2 0 1 0 0.01,0Z"))
            CHECK_CIRCLE -> vector(stroke = listOf(RING, "M8,12.3l2.7,2.7L16.2,9.5"))
            DIAL -> vector(stroke = listOf(dashes(12, 9.0, 0.16)))
            LANES -> vector(stroke = listOf("M3,20.5h18", "M6,17v-5", "M10,17v-9", "M14,17v-3", "M18,17v-7"))
            CIRCLE -> vector(stroke = listOf(RING))
            CIRCLE_FILL -> vector(fill = listOf(circle(12.0, 12.0, 9.0)))
            CHECK_CIRCLE_FILL -> vector(fill = listOf(circle(12.0, 12.0, 9.5) + " M7.2,12.4l1.4,-1.4l2.3,2.3l4.6,-4.6l1.4,1.4l-6,6Z"))
            ALARM -> vector(fill = listOf("M8.3,2.5h7.4l5.3,5.3v8.4l-5.3,5.3H8.3L3,16.2V7.8Z M11,7h2v7h-2Z " + circle(12.0, 16.8, 1.15)))
            ELLIPSIS -> vector(fill = listOf(circle(7.8, 12.0, 1.2), circle(12.0, 12.0, 1.2), circle(16.2, 12.0, 1.2)), stroke = listOf(RING))
            BELL -> vector(stroke = listOf(BELL_PATH, "M10,20.5a2,2 0 0 0 4,0"))
            BELL_SLASH -> vector(stroke = listOf(BELL_PATH, "M10,20.5a2,2 0 0 0 4,0", "M4,3.5l16,17"))
            KEYBOARD -> vector(stroke = listOf("M4.5,6h15a2,2 0 0 1 2,2v8a2,2 0 0 1 -2,2h-15a2,2 0 0 1 -2,-2V8a2,2 0 0 1 2,-2Z", "M6.2,9.6h0.01M9.1,9.6h0.01M12,9.6h0.01M14.9,9.6h0.01M17.8,9.6h0.01M6.2,12.4h0.01M9.1,12.4h0.01M12,12.4h0.01M14.9,12.4h0.01M17.8,12.4h0.01", "M8.5,15.2h7"))
            PICTURE -> vector(stroke = listOf("M5,4.5h14a2,2 0 0 1 2,2v11a2,2 0 0 1 -2,2H5a2,2 0 0 1 -2,-2v-11a2,2 0 0 1 2,-2Z", "M3.4,17l4.8,-4.8a1.4,1.4 0 0 1 2,0l3.2,3.2l1.9,-1.9a1.4,1.4 0 0 1 2,0l3.4,3.4", circle(15.6, 9.0, 1.5)))
            CAMERA_OFF -> vector(stroke = listOf("M4.5,6.5h9a2,2 0 0 1 2,2v7a2,2 0 0 1 -2,2h-9a2,2 0 0 1 -2,-2v-7a2,2 0 0 1 2,-2Z", "M15.5,11l5.5,-3.2v8.4L15.5,13", "M4,3.5l16,17"))
            XMARK -> vector(stroke = listOf("M6.5,6.5l11,11M17.5,6.5l-11,11"), width = 2f)
            SPARKLES -> vector(
                stroke = listOf(
                    "M10,5.5c0.6,3.6 1.9,4.9 5.5,5.5c-3.6,0.6 -4.9,1.9 -5.5,5.5c-0.6,-3.6 -1.9,-4.9 -5.5,-5.5c3.6,-0.6 4.9,-1.9 5.5,-5.5Z",
                    "M17.5,2.5c0.3,1.6 0.9,2.2 2.5,2.5c-1.6,0.3 -2.2,0.9 -2.5,2.5c-0.3,-1.6 -0.9,-2.2 -2.5,-2.5c1.6,-0.3 2.2,-0.9 2.5,-2.5Z",
                    "M17.5,16c0.25,1.3 0.7,1.75 2,2c-1.3,0.25 -1.75,0.7 -2,2c-0.25,-1.3 -0.7,-1.75 -2,-2c1.3,-0.25 1.75,-0.7 2,-2Z",
                ),
            )
            BUBBLES -> vector(
                stroke = listOf(
                    "M9,9V5.5a2,2 0 0 1 2,-2h8a2,2 0 0 1 2,2v5a2,2 0 0 1 -2,2h-0.5V15l-3,-2.5H15",
                    "M5,9h8a2,2 0 0 1 2,2v5a2,2 0 0 1 -2,2H8.5l-3,2.5V18H5a2,2 0 0 1 -2,-2v-5a2,2 0 0 1 2,-2Z",
                ),
            )
            SHARE -> vector(stroke = listOf("M8,9H6.5a1.5,1.5 0 0 0 -1.5,1.5v9a1.5,1.5 0 0 0 1.5,1.5h11a1.5,1.5 0 0 0 1.5,-1.5v-9A1.5,1.5 0 0 0 17.5,9H16", "M12,15V3", "M8.3,6.7L12,3l3.7,3.7"))
        }

        private fun vector(fill: List<String> = emptyList(), stroke: List<String> = emptyList(), mirrored: Boolean = false, width: Float = 1.7f): ImageVector {
            val b = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirrored)
            // The tint replaces the colour; black only gives the shape.
            for (d in fill) b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd)
            for (d in stroke) {
                b.addPath(
                    pathData = addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
            return b.build()
        }

        /** Eight short arcs round the middle: something on its way. */
        private fun dots(): String {
            val out = StringBuilder()
            for (i in 0 until 8) {
                val a = 2 * PI * i / 8
                val b = a + PI / 10
                out.append("M").append(f(12 + 8 * cos(a))).append(',').append(f(12 + 8 * sin(a)))
                out.append("L").append(f(12 + 8 * cos(b))).append(',').append(f(12 + 8 * sin(b)))
            }
            return out.toString()
        }

        /** A circle as path text, for a hole or a dot. */
        private fun circle(cx: Double, cy: Double, r: Double): String =
            "M${f(cx - r)},${f(cy)}a${f(r)},${f(r)} 0 1 0 ${f(2 * r)},0a${f(r)},${f(r)} 0 1 0 ${f(-2 * r)},0Z"

        /** A cog of eight teeth round the middle. */
        private fun gear(): String {
            val out = StringBuilder()
            val teeth = 8
            for (i in 0 until teeth) {
                val a = 2 * PI * i / teeth
                val half = PI / teeth
                val points = listOf(
                    a - half * 0.55 to 7.4, a - half * 0.32 to 10.0, a + half * 0.32 to 10.0, a + half * 0.55 to 7.4,
                    a + half * 1.45 to 7.4,
                )
                for ((j, p) in points.withIndex()) {
                    val x = 12 + p.second * cos(p.first)
                    val y = 12 + p.second * sin(p.first)
                    out.append(if (i == 0 && j == 0) "M" else "L").append(f(x)).append(',').append(f(y))
                }
            }
            return out.append("Z").toString()
        }

        private fun f(v: Double): String = "%.2f".format(java.util.Locale.ROOT, v)

        private const val BOLT_PATH = "M13.6,1.8L4.6,13.7h6.3l-1.3,8.5l9.6,-12.4h-6.6Z"
        /** [n] short strokes round a circle of radius [r], each [share] of a turn's [n]th: "circle.dashed". */
        private fun dashes(n: Int, r: Double, share: Double): String = (0 until n).joinToString(" ") { k ->
            val a0 = (k + 0.5 - share * 3) * 2 * Math.PI / n
            val a1 = (k + 0.5 + share * 3) * 2 * Math.PI / n
            fun pt(a: Double) = "%.2f,%.2f".format(java.util.Locale.ROOT, 12 + r * Math.sin(a), 12 - r * Math.cos(a))
            "M${pt(a0)}A$r,$r 0 0 1 ${pt(a1)}"
        }

        private const val BELL_PATH = "M6,17V11a6,6 0 0 1 12,0v6l1.5,1.5h-15Z"
        private const val RING = "M3,12a9,9 0 1 0 18,0a9,9 0 1 0 -18,0Z"
        private const val CALENDAR_BODY = "M5.5,5h13a2.5,2.5 0 0 1 2.5,2.5v11a2.5,2.5 0 0 1 -2.5,2.5h-13A2.5,2.5 0 0 1 3,18.5v-11A2.5,2.5 0 0 1 5.5,5Z"
        private const val CALENDAR_TOP = "M5.5,5h13a2.5,2.5 0 0 1 2.5,2.5V10H3V7.5A2.5,2.5 0 0 1 5.5,5Z"
        private const val CALENDAR_RINGS = "M8,3v3.5M16,3v3.5"
        private const val CALENDAR_DOTS = "M7.5,13.5h0.01M12,13.5h0.01M16.5,13.5h0.01M7.5,17h0.01M12,17h0.01"
        private const val BARS = "M4.5,13h3v7h-3Z M10.5,8h3v12h-3Z M16.5,3.5h3V20h-3Z"
        private const val CLOUD_PATH = "M7,19h10.5a4.2,4.2 0 0 0 0.5,-8.4A6.2,6.2 0 0 0 6.2,9.2A4.9,4.9 0 0 0 7,19Z"
    }
}
