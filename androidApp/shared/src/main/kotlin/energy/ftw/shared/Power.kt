package energy.ftw.shared

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

/**
 * Power in words and figures.
 *
 * FTW's convention is right for the wire and wrong for a person: nobody
 * reads "-4200 W" and thinks "the battery is covering the house". So the
 * UI never shows a raw minus sign. It shows a direction word and a
 * magnitude, and each screen supplies its own words.
 */
public object PowerFormat {
    /** Which way power flows, by the site convention. */
    public enum class Direction { INTO, OUT, IDLE }

    /**
     * Below this a reading is sensor noise. One threshold for the headline
     * and the cards, or they contradict each other on the same screen.
     */
    public const val NOISE_W: Double = 50.0

    /** A reading split for display. */
    public data class Parts(
        /** Magnitude in [unit], never negative. */
        val value: Double,
        val unit: String,
        val direction: Direction,
        /** Ready to show: "4.2", with decimals that keep digits from jumping. */
        val text: String,
    ) {
        /** "4.2 kW". */
        val joined: String get() = "$text $unit"
    }

    /** The direction of a reading: idle under [NOISE_W]. */
    public fun direction(watts: Double): Direction {
        if (!watts.isFinite() || abs(watts) < NOISE_W) return Direction.IDLE
        return if (watts > 0) Direction.INTO else Direction.OUT
    }

    /** A reading as a magnitude, a unit and a direction. */
    public fun parts(watts: Double): Parts {
        val dir = direction(watts)
        val a = if (watts.isFinite()) abs(watts) else 0.0
        if (a < 1000) {
            val w = a.rounded()
            return Parts(w, "W", dir, w.toInt().toString())
        }
        if (a < 1_000_000) {
            val kw = a / 1000
            return Parts(kw, "kW", dir, fixed(kw, if (kw < 10) 1 else 0))
        }
        val mw = a / 1_000_000
        return Parts(mw, "MW", dir, fixed(mw, if (mw < 10) 2 else 1))
    }

    /** "4.2 kW", magnitude only. */
    public fun text(watts: Double): String = parts(watts).joined

    /**
     * A chart rung: round by construction, so no forced decimal, and in the
     * language's own decimal mark ("7,5 kW" in Swedish).
     */
    public fun scale(watts: Double): String {
        if (!watts.isFinite()) return ""
        val a = abs(watts)
        if (a < 1000) return "${a.rounded().toInt()} W"
        if (a < 1_000_000) return Words.decimal("${trim(a / 1000)} kW")
        return Words.decimal("${trim(a / 1_000_000)} MW")
    }

    /** Permille on the wire, whole percent on screen. */
    public fun soc(permille: Double): String {
        if (!permille.isFinite()) return "—"
        return (permille / 10).rounded().toInt().toString()
    }

    /**
     * How old a reading is, coarse on purpose: a number ticking up every
     * second draws the eye to the staleness rather than the reading.
     */
    public fun age(ms: Double?): String {
        if (ms == null || !ms.isFinite() || ms < 0) return Words.text("unknown")
        val s = (ms / 1000).toInt()
        if (s < 5) return Words.text("just now")
        if (s < 60) return Words.format("%lds ago", s)
        val m = s / 60
        if (m < 60) return Words.format("%ld min ago", m)
        val h = m / 60
        if (h < 24) return Words.format("%ld h ago", h)
        return Words.format("%ld d ago", h / 24)
    }

    /**
     * JavaScript's toFixed, which rounds half away from zero on the decimal
     * digits it keeps.
     */
    public fun fixed(v: Double, digits: Int): String {
        val scale = 10.0.pow(digits)
        val r = (v * scale).rounded() / scale
        return String.format(Locale.ROOT, "%.${digits}f", r)
    }

    internal fun trim(v: Double): String {
        val r = (v * 10).rounded() / 10
        return if (r.rounded() == r) r.toInt().toString() else r.toString()
    }
}

/**
 * Energy in words. Watt-hours cross the wire and kilowatt-hours go on
 * screen, converted here and nowhere else, so the bars and the total over
 * them always add up.
 */
public object EnergyFormat {
    /** Figure and unit, apart. */
    public data class Parts(val text: String, val unit: String)

    /**
     * Whole watt-hours from whatever the box sent. Every daily figure is a
     * magnitude, so a negative is a counter fault and reads as zero.
     */
    public fun wholeWh(value: Double?): Double {
        if (value == null || !value.isFinite() || value <= 0) return 0.0
        return value.rounded()
    }

    /** "12.3" and "kWh": one decimal below ten, none above, as the box's page. */
    public fun parts(wh: Double): Parts {
        val kwh = wh / 1000
        return Parts(PowerFormat.fixed(kwh, if (kwh < 10) 1 else 0), "kWh")
    }

    /** "12.3 kWh". */
    public fun label(wh: Double): String {
        val p = parts(wh)
        return "${p.text} ${p.unit}"
    }

    /** Compact kWh for a bubble line, the dashboard's fmtKwhShort. */
    public fun short(kwh: Double): String {
        val v = abs(kwh)
        if (v >= 100) return PowerFormat.fixed(kwh, 0)
        if (v >= 10) return PowerFormat.fixed(kwh, 1)
        return PowerFormat.fixed(kwh, 2)
    }
}
