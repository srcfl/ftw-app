package energy.ftw.shared

/**
 * What to call the number on a price, from the box's price-units.js. Every
 * price is minor units per kWh; only the label and the decimals differ.
 */
public object PriceUnits {
    public data class Unit(val label: String, val perKwh: String, val scale: Double, val decimals: Int)

    internal val units: Map<String, Unit> = mapOf(
        "SEK" to Unit(label = "öre", perKwh = "öre/kWh", scale = 1.0, decimals = 1),
        "NOK" to Unit(label = "øre", perKwh = "øre/kWh", scale = 1.0, decimals = 1),
        "DKK" to Unit(label = "øre", perKwh = "øre/kWh", scale = 1.0, decimals = 1),
        "EUR" to Unit(label = "cent", perKwh = "cent/kWh", scale = 1.0, decimals = 1),
        "PLN" to Unit(label = "gr", perKwh = "gr/kWh", scale = 1.0, decimals = 1),
        "CHF" to Unit(label = "Rp.", perKwh = "Rp./kWh", scale = 1.0, decimals = 1),
        "CZK" to Unit(label = "Kč", perKwh = "Kč/kWh", scale = 0.01, decimals = 2),
        "HUF" to Unit(label = "Ft", perKwh = "Ft/kWh", scale = 0.01, decimals = 1),
        "RON" to Unit(label = "lei", perKwh = "lei/kWh", scale = 0.01, decimals = 2),
    )

    public fun unit(currency: String?): Unit {
        val given = currency ?: "SEK"
        val code = if (given.isEmpty()) "SEK" else given.uppercase(java.util.Locale.ROOT)
        return units[code] ?: Unit(label = code, perKwh = "$code/kWh", scale = 0.01, decimals = 3)
    }

    public fun display(minor: Double, currency: String?): Double = minor * unit(currency).scale

    /** "17.4", in the chart's unit and precision. */
    public fun text(minor: Double?, currency: String?): String? {
        if (minor == null || !minor.isFinite()) return null
        return PowerFormat.fixed(display(minor, currency), unit(currency).decimals)
    }

    /**
     * Whether a price window misses hours rather than ending early: a head
     * that starts after the window asked for, or a hole in the middle.
     */
    public fun hasHole(slots: List<PriceSlot>, fromMs: Double): Boolean {
        val first = slots.firstOrNull() ?: return false
        if (first.startMs > fromMs) return true
        for (i in 1 until slots.size) {
            if (slots[i - 1].startMs + slots[i - 1].durationMs < slots[i].startMs) return true
        }
        return false
    }
}
