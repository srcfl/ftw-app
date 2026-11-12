package energy.ftw.app.demo

import energy.ftw.wire.protocol.Contract.FID
import kotlin.math.floor
import kotlin.math.sin

/**
 * A scripted home for Now until the simulated box arrives: a loop of 64
 * seconds with a reading each second. Night first, the battery covering the
 * home so the grid rests; the sun rises and the battery charges; the car
 * plugs in and charges; the sun sets, the battery discharges, and the
 * stream goes quiet for eight seconds, long enough for live to end, then
 * comes back. Watts by the site convention: positive into the site.
 *
 * Shown as a demo, never as a real home. All of it lives in this package,
 * so the next step deletes it in one go.
 */
internal object DemoScript {
    /** Seconds in one loop. */
    const val PERIOD: Int = 64

    /** The seconds the stream sends nothing. */
    val SILENCE: IntRange = 52..59

    /** Seconds without a reading before the demo's stream counts as quiet and live ends. */
    const val QUIET_AFTER: Int = 3

    /** One second's reading, in watts by the site convention, and the battery's level. */
    data class Reading(
        /** The sun: never positive. */
        val pvW: Double,
        /** Positive while it charges. */
        val batteryW: Double,
        /** The battery's level in permille, as on the wire. */
        val socPermille: Double,
        /** The home's own use, without the car. */
        val loadW: Double,
        /** The car's charger. */
        val evW: Double,
        /** Positive while the home buys. */
        val gridW: Double,
        /** A car is in the charger. */
        val plugged: Boolean,
    ) {
        /** The reading as lane 0's fields. */
        val fields: Map<Int, Double>
            get() = mapOf(
                FID.GRID_W to gridW,
                FID.PV_W to pvW,
                FID.BATTERY_W to batteryW,
                FID.BATTERY_SOC to socPermille,
                FID.LOAD_W to loadW,
                FID.EV_W to evW,
            )
    }

    /** The reading at [second] of the loop, or null while the stream is silent. */
    fun at(second: Int): Reading? {
        val s = Math.floorMod(second, PERIOD)
        if (s in SILENCE) return null
        val t = s.toDouble()
        val sun = curve(t, SUN)
        // A small wobble, so the home's use reads as a home's.
        val load = round10(curve(t, LOAD) + 25 * sin(t * 1.7))
        val plugged = s >= 14
        val ev = if (plugged) curve(t, CAR) else 0.0
        val battery = when {
            // The battery covers the home and the grid rests, within the
            // meter's noise.
            s <= 5 || s >= 46 -> -(load + ev - sun) + 15 * sin(t * 2.3)
            s in 6..9 -> 25.0
            s in 40..45 -> -18.0
            else -> curve(t, CHARGE)
        }
        val grid = load + ev + battery - sun
        return Reading(
            pvW = -round10(sun),
            batteryW = round10(battery),
            socPermille = curve(t, SOC).let { floor(it) },
            loadW = load,
            evW = round10(ev),
            gridW = round10(grid),
            plugged = plugged,
        )
    }

    /** The last second with a reading at or before [second], and how many seconds before it. */
    fun lastReading(second: Int): Pair<Int, Int> {
        var back = 0
        while (at(second - back) == null) back++
        return Math.floorMod(second - back, PERIOD) to back
    }

    // Keyframes: (second, watts), straight between them.

    private val SUN = listOf(0.0 to 0.0, 4.0 to 0.0, 10.0 to 1_500.0, 18.0 to 4_200.0, 24.0 to 5_200.0, 30.0 to 4_300.0, 38.0 to 1_800.0, 46.0 to 200.0, 48.0 to 0.0, 64.0 to 0.0)
    private val LOAD = listOf(0.0 to 700.0, 8.0 to 900.0, 16.0 to 650.0, 26.0 to 1_100.0, 34.0 to 800.0, 44.0 to 1_300.0, 52.0 to 900.0, 64.0 to 700.0)
    private val CAR = listOf(0.0 to 0.0, 15.0 to 0.0, 17.0 to 3_700.0, 34.0 to 3_700.0, 36.0 to 0.0, 64.0 to 0.0)
    private val CHARGE = listOf(0.0 to 0.0, 10.0 to 600.0, 14.0 to 1_500.0, 20.0 to 2_500.0, 28.0 to 2_400.0, 34.0 to 1_200.0, 39.0 to 400.0, 64.0 to 0.0)
    private val SOC = listOf(0.0 to 520.0, 10.0 to 500.0, 34.0 to 780.0, 44.0 to 800.0, 64.0 to 520.0)

    private fun curve(t: Double, keys: List<Pair<Double, Double>>): Double {
        for ((a, b) in keys.zipWithNext()) {
            if (t <= b.first) return a.second + (b.second - a.second) * (t - a.first) / (b.first - a.first)
        }
        return keys.last().second
    }

    private fun round10(w: Double): Double = Math.round(w / 10) * 10.0
}
