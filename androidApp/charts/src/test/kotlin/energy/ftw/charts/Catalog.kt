package energy.ftw.charts

import androidx.compose.ui.graphics.Color
import java.io.File
import kotlin.test.assertNotNull
import kotlin.test.fail

/** The four looks a colour set can name. */
enum class Look(val dark: Boolean, val high: Boolean) {
    LIGHT(false, false),
    DARK(true, false),
    LIGHT_HIGH(false, true),
    DARK_HIGH(true, true),
}

/** One colour as the catalog writes it: 0 to 1 per channel. */
data class Rgb(val r: Double, val g: Double, val b: Double, val alpha: Double, val srgb: Boolean) {
    /** The channels as the 0–255 bytes the catalog writes. */
    val bytes: List<Int> get() = listOf(r, g, b).map { Math.round(it * 255).toInt() }
}

/**
 * `appleApp/FTWCharts/Theme.xcassets`, read in place: the one palette
 * source the iPhone, its widgets and this app all draw with.
 */
object Catalog {
    val root: File by lazy {
        val repo = assertNotNull(System.getProperty("ftw.repoRoot"), "Gradle passes ftw.repoRoot")
        File(repo, "appleApp/FTWCharts/Theme.xcassets")
    }

    /** Every role the catalog holds, by its name without `ftw.`. */
    val roles: List<String> by lazy {
        (root.listFiles() ?: emptyArray()).map { it.name }.filter { it.endsWith(".colorset") }
            .map { it.removePrefix("ftw.").removeSuffix(".colorset") }.sorted()
    }

    /**
     * One role's colour in one look. A look the set does not name falls back
     * the way the asset catalog does: high contrast to normal, dark to light.
     */
    fun color(role: String, look: Look): Rgb {
        @Suppress("UNCHECKED_CAST")
        val json = MiniJson.parse(File(root, "ftw.$role.colorset/Contents.json").readText()) as Map<String, Any?>
        val byLook = HashMap<Set<String>, Rgb>()

        @Suppress("UNCHECKED_CAST")
        for (c in json["colors"] as List<Map<String, Any?>>) {
            if ((c["idiom"] as? String ?: "universal") != "universal") continue
            val marks = ((c["appearances"] as? List<Map<String, String>>) ?: emptyList()).mapNotNull { it["value"] }.toSet()
            val color = c["color"] as Map<String, Any?>
            val comps = color["components"] as Map<String, String>
            fun channel(k: String): Double {
                val v = comps[k] ?: fail("$role has no $k")
                return if (v.startsWith("0x")) v.drop(2).toInt(16) / 255.0 else v.toDouble()
            }
            byLook[marks] = Rgb(channel("red"), channel("green"), channel("blue"), channel("alpha"), color["color-space"] == "srgb")
        }
        val wanted = when (look) {
            Look.LIGHT -> listOf(emptySet())
            Look.DARK -> listOf(setOf("dark"), emptySet())
            Look.LIGHT_HIGH -> listOf(setOf("high"), emptySet())
            Look.DARK_HIGH -> listOf(setOf("dark", "high"), setOf("dark"), emptySet())
        }
        return wanted.firstNotNullOfOrNull { byLook[it] } ?: fail("$role has no colour for $look")
    }
}

/** Kotlin's palette for a look. */
fun Look.palette(): Palette = Palette.of(dark, high)

/** A palette's roles by their catalog names. */
fun Palette.roles(): Map<String, Color> = mapOf(
    "ground" to ground, "raised" to raised, "hairline" to hairline,
    "ink" to ink, "ink2" to ink2, "ink3" to ink3,
    "solar" to solar, "gives" to gives, "stores" to stores, "grid" to grid, "car" to car,
    "live" to live, "alarm" to alarm,
    "priceCheap" to priceCheap, "priceNormal" to priceNormal, "priceDear" to priceDear, "warn" to warn, "amber" to amber, "control" to control, "controlEdge" to controlEdge, "dayLow" to dayLow, "dayHigh" to dayHigh, "nightCar" to nightCar, "batteryNode" to batteryNode, "peak" to peak, "savings" to savings, "gridSold" to gridSold, "planCarLow" to planCarLow, "planSunLow" to planSunLow, "planSunHigh" to planSunHigh, "planSunRise" to planSunRise, "planChargeLow" to planChargeLow, "planChargeHigh" to planChargeHigh, "planGiveLow" to planGiveLow, "planGiveHigh" to planGiveHigh,
)

/** Relative luminance, with the primaries of sRGB. */
fun luminance(c: Color): Double {
    fun lin(x: Double): Double = if (x <= 0.040_45) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
    return 0.2126 * lin(c.red.toDouble()) + 0.7152 * lin(c.green.toDouble()) + 0.0722 * lin(c.blue.toDouble())
}

/** The contrast ratio of two colours, 1 to 21. */
fun contrast(a: Color, b: Color): Double {
    val x = luminance(a)
    val y = luminance(b)
    return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
}

/** Just enough JSON for an asset catalog's Contents.json. */
object MiniJson {
    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.space()
        check(p.i == text.length) { "trailing text at ${p.i}" }
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun space() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            space()
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> num()
            }
        }

        fun word(w: String, v: Any?): Any? {
            check(s.startsWith(w, i)) { "bad literal at $i" }
            i += w.length
            return v
        }

        fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }

        fun str(): String {
            val out = StringBuilder()
            i++
            while (s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    out.append(
                        when (s[i]) {
                            'n' -> '\n'
                            't' -> '\t'
                            'u' -> s.substring(i + 1, i + 5).toInt(16).toChar().also { i += 4 }
                            else -> s[i]
                        },
                    )
                } else {
                    out.append(s[i])
                }
                i++
            }
            i++
            return out.toString()
        }

        fun arr(): List<Any?> {
            val out = ArrayList<Any?>()
            i++
            space()
            if (s[i] == ']') return out.also { i++ }
            while (true) {
                out += value()
                space()
                if (s[i++] == ']') return out
            }
        }

        fun obj(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            i++
            space()
            if (s[i] == '}') return out.also { i++ }
            while (true) {
                space()
                val k = str()
                space()
                check(s[i++] == ':') { "expected : at $i" }
                out[k] = value()
                space()
                if (s[i++] == '}') return out
            }
        }
    }
}
