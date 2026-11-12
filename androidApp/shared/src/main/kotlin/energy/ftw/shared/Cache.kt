package energy.ftw.shared

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Cache.swift: what the app leaves on disk for its widgets. Only
// `PriceEntry` is here, since the price model keeps its window as one.
// The rest comes with the widgets (A9): `CacheValue`, `CacheRecord`,
// `CacheOrigin`, `CacheSource`, `CacheRead`, `CacheReader`,
// `AppGroupFiles`, `CarEntry` and `Calendar.household`.

/** One home's prices across today and tomorrow, as the box served them. */
public data class PriceEntry(
    /** Local midnight the window starts at. */
    val fromMs: Double,
    val prices: Prices,
    /**
     * The household's time zone, as the box names it, so a widget reads
     * the clock the way the home does. Null in a record from before it was
     * kept.
     */
    val timeZone: String? = null,
) {
    /** The JSON Swift's `Codable` writes for it: a null zone is left out. */
    public val json: JsonObject
        get() = buildJsonObject {
            put("fromMs", fromMs)
            put("prices", Prices.json(prices))
            timeZone?.let { put("timeZone", it) }
        }

    public companion object {
        /** The record lives at "prices-<siteId>". */
        public const val NAME: String = "prices"

        /** Bumped when the shape changes. A record of another shape is not read. */
        public const val VERSION: Int = 1

        /** The entry, or null for anything JSONDecoder would refuse. */
        public fun decode(e: JsonElement): PriceEntry? = try {
            val m = e as? JsonObject ?: throw JsonShape("the entry is not an object")
            PriceEntry(
                fromMs = m.double("fromMs"),
                prices = Prices.from(m.present("prices") ?: throw JsonShape("prices is missing")),
                timeZone = m.optString("timeZone"),
            )
        } catch (_: JsonShape) {
            null
        }
    }
}
