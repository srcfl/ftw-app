package energy.ftw.app.now

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The nodes' symbols, drawn for FTW on a 24 unit grid: the sun, the battery
 * by quarters, the home, the grid's bolt and the car. SF Symbols do not
 * ship on Android; these keep the iPhone's shapes plain and take the tint
 * of the text beside them. Each is built once.
 */
internal object NodeSymbols {
    private val all = HashMap<NodeLook.Symbol, ImageVector>()

    fun of(symbol: NodeLook.Symbol): ImageVector = all.getOrPut(symbol) { build(symbol) }

    private fun build(symbol: NodeLook.Symbol): ImageVector = when (symbol) {
        NodeLook.Symbol.SUN -> vector(fill = listOf(SUN_DISC), stroke = listOf(SUN_RAYS))
        NodeLook.Symbol.BATTERY_0 -> battery(0.0)
        NodeLook.Symbol.BATTERY_25 -> battery(0.25)
        NodeLook.Symbol.BATTERY_50 -> battery(0.5)
        NodeLook.Symbol.BATTERY_75 -> battery(0.75)
        NodeLook.Symbol.BATTERY_100 -> battery(1.0)
        NodeLook.Symbol.HOME -> vector(fill = listOf(HOME))
        NodeLook.Symbol.BOLT -> vector(fill = listOf(BOLT))
        NodeLook.Symbol.CAR -> vector(fill = listOf(CAR_BODY, FRONT_WHEEL, BACK_WHEEL))
        NodeLook.Symbol.CAR_CHARGING -> vector(fill = listOf(CAR_BODY + BOLT_GAP, FRONT_WHEEL, BACK_WHEEL))
    }

    private fun battery(level: Double): ImageVector {
        val fill = if (level <= 0) emptyList() else listOf("M4,9.2h${"%.2f".format(java.util.Locale.ROOT, 12.6 * level)}v5.6H4Z")
        return vector(fill = fill + BATTERY_NUB, stroke = listOf(BATTERY_BODY))
    }

    private fun vector(fill: List<String>, stroke: List<String> = emptyList()): ImageVector {
        val b = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        // The tint replaces the colour; black only gives the shape.
        for (d in fill) b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd)
        for (d in stroke) {
            b.addPath(
                pathData = addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    private const val SUN_DISC = "M12,7.6a4.4,4.4 0,1 0,0.01 0Z"
    private const val SUN_RAYS =
        "M12,1.9V4.1M12,19.9V22.1M1.9,12H4.1M19.9,12H22.1M4.9,4.9L6.5,6.5M17.5,17.5L19.1,19.1M4.9,19.1L6.5,17.5M17.5,6.5L19.1,4.9"
    private const val BATTERY_BODY = "M4.2,6.6h12.2a2.2,2.2 0,0 1,2.2 2.2v6.4a2.2,2.2 0,0 1,-2.2 2.2H4.2a2.2,2.2 0,0 1,-2.2 -2.2V8.8a2.2,2.2 0,0 1,2.2 -2.2Z"
    private const val BATTERY_NUB = "M20.2,10h0.6a1,1 0,0 1,1 1v2a1,1 0,0 1,-1 1h-0.6Z"
    private const val HOME = "M12,3.1L2.4,11.6h2.7v8.9h5.3v-5.7h3.2v5.7h5.3v-8.9h2.7Z"
    private const val BOLT = "M13.6,1.8L4.6,13.7h6.3l-1.3,8.5l9.6,-12.4h-6.6Z"

    /** A car from the side: its body, then two wheels, each a path of its own. */
    private const val CAR_BODY =
        "M2,16.2V13.3c0,-1 0.7,-1.8 1.6,-2l3.1,-0.7 2.5,-3c0.4,-0.5 1,-0.8 1.7,-0.8h4.4c0.6,0 1.2,0.3 1.6,0.7l3.2,3.1 1.9,0.4c1,0.2 1.7,1 1.7,2v3.2Z"
    private const val FRONT_WHEEL = "M4.6,16.9a2.4,2.4 0,1 0,4.8 0a2.4,2.4 0,1 0,-4.8 0Z"
    private const val BACK_WHEEL = "M14.6,16.9a2.4,2.4 0,1 0,4.8 0a2.4,2.4 0,1 0,-4.8 0Z"

    /** A bolt cut out of the body, for the car that charges. */
    private const val BOLT_GAP = "M12.9,8.4L10.2,12.3h1.9l-0.6,3l2.9,-4h-2Z"
}
