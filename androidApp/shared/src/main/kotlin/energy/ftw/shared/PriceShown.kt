package energy.ftw.shared

import energy.ftw.shared.charts.PriceWord

/**
 * Which price the app shows, a choice on this phone. Fredrik, 1 Nov 2026:
 * he wants it without grid fees, and wants to know whether it is with or
 * without VAT. The box sends the spot price (no fee, no VAT) and the total
 * it bills (fee, tax and VAT), and since `vatPermille` the rate it taxed
 * at, so the phone can show either with or without VAT. A box that does not
 * say its rate gets the price the phone has, and the label says which that
 * is: a price is never shown under the wrong name.
 */
public data class PriceShown(
    /** With the grid fee and energy tax: the total, not the spot price. */
    val fees: Boolean = true,
    val vat: Boolean = true,
) {
    /**
     * Where the choice is kept. On iPhone that is the App Group's
     * `UserDefaults`; the app fills this with what it keeps it in (A9).
     */
    public interface Defaults {
        /** The Boolean kept at [key], or null when nothing, or something else, is. */
        public fun bool(key: String): Boolean?

        public fun set(key: String, value: Boolean)
    }

    /** What is shown, which the label names. */
    public enum class Kind { TOTAL_WITH_VAT, TOTAL_WITHOUT_VAT, SPOT_WITH_VAT, SPOT_WITHOUT_VAT }

    /**
     * What this choice can show at the box's rate: without it, the total
     * keeps its VAT and the spot price goes without.
     */
    public fun kind(vatPermille: Int?): Kind = when {
        fees && vat -> Kind.TOTAL_WITH_VAT
        fees && vatPermille == null -> Kind.TOTAL_WITH_VAT
        fees -> Kind.TOTAL_WITHOUT_VAT
        vat && vatPermille != null -> Kind.SPOT_WITH_VAT
        else -> Kind.SPOT_WITHOUT_VAT
    }

    /** The price shown for one slot, in minor units per kWh. */
    public fun minor(slot: PriceSlot, vatPermille: Int?): Double {
        val rate = 1 + (vatPermille ?: 0).toDouble() / 1000
        return when (kind(vatPermille)) {
            Kind.TOTAL_WITH_VAT -> slot.totalMinor
            Kind.TOTAL_WITHOUT_VAT -> slot.totalMinor / rate
            Kind.SPOT_WITH_VAT -> slot.spotMinor * rate
            Kind.SPOT_WITHOUT_VAT -> slot.spotMinor
        }
    }

    /**
     * The slots with the shown price in `totalMinor`, so every chart that
     * draws the total draws what this phone chose.
     */
    public fun apply(slots: List<PriceSlot>, vatPermille: Int?): List<PriceSlot> {
        if (kind(vatPermille) == Kind.TOTAL_WITH_VAT) return slots
        return slots.map { it.copy(totalMinor = minor(it, vatPermille)) }
    }

    /** The same for a whole answer. */
    public fun apply(prices: Prices): Prices = prices.copy(slots = apply(prices.slots, prices.vatPermille))

    /** The same for a kept day of prices. */
    public fun apply(entry: PriceEntry): PriceEntry = entry.copy(prices = apply(entry.prices))

    /** The same for a record, which keeps its age and source. */
    public fun apply(record: CacheRecord<PriceEntry>): CacheRecord<PriceEntry> {
        if (kind(record.value.prices.vatPermille) == Kind.TOTAL_WITH_VAT) return record
        return record.copy(value = apply(record.value))
    }

    /** The same for what a widget read. */
    public fun apply(read: CacheRead<PriceEntry>): CacheRead<PriceEntry> = CacheRead(apply(read.record), read.origin)

    /** Keep this choice in [defaults]. The watch keeps the phone's there, so its complications show what its pages show. */
    public fun store(defaults: Defaults) {
        defaults.set(FEES_KEY, fees)
        defaults.set(VAT_KEY, vat)
    }

    public companion object {
        /** Where the two choices are kept, on this phone. */
        public const val FEES_KEY: String = "FTWPriceFees"
        public const val VAT_KEY: String = "FTWPriceVAT"

        /** The choice as kept in [defaults]: the total with VAT until someone changes it. */
        public fun stored(defaults: Defaults): PriceShown = PriceShown(fees = defaults.bool(FEES_KEY) ?: true, vat = defaults.bool(VAT_KEY) ?: true)

        /**
         * Up to 0.6.13 the choice sat in the app's own defaults, where no
         * widget sees it. Copy it to the group once, so nobody's choice is
         * lost.
         */
        public fun carryOver(old: Defaults, new: Defaults) {
            if (old === new) return
            for (key in listOf(FEES_KEY, VAT_KEY)) {
                if (new.bool(key) != null) continue
                old.bool(key)?.let { new.set(key, it) }
            }
        }

        /** The same in a line's words: "spot price only", "incl. VAT". */
        public fun words(kind: Kind): String = when (kind) {
            Kind.TOTAL_WITH_VAT -> GlanceWord.INCL_GRID_FEE_AND_VAT.text
            Kind.TOTAL_WITHOUT_VAT -> GlanceWord.INCL_GRID_FEE.text
            Kind.SPOT_WITH_VAT -> GlanceWord.INCL_VAT.text
            Kind.SPOT_WITHOUT_VAT -> GlanceWord.SPOT_ONLY.text
        }

        /** "SPOT INCL. VAT", over a chart. */
        public fun label(kind: Kind): String = when (kind) {
            Kind.TOTAL_WITH_VAT -> PriceWord.TOTAL_WITH_VAT.text
            Kind.TOTAL_WITHOUT_VAT -> PriceWord.TOTAL_WITHOUT_VAT.text
            Kind.SPOT_WITH_VAT -> PriceWord.SPOT_WITH_VAT.text
            Kind.SPOT_WITHOUT_VAT -> PriceWord.SPOT_WITHOUT_VAT.text
        }
    }
}
