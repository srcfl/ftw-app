package energy.ftw.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One slot of the box's price answer. */
public data class PriceSlot(
    public val startMs: Double,
    public val durationMs: Double,
    /** Integer minor units per kWh. Money never crosses as a float. */
    public val spotMinor: Double,
    /** What the household pays, tariff and tax included, computed by the box. */
    public val totalMinor: Double,
) {
    /** A slot is known by its start, as Swift's `Identifiable` has it. */
    public val id: Double get() = startMs
}

public data class Prices(
    public val zone: String,
    public val currency: String,
    public val slots: List<PriceSlot>,
    /**
     * The answer does not cover the window asked for. Which of the three
     * shapes it is has to be read off the slots.
     */
    public val stale: Boolean,
    /**
     * The VAT rate the box taxed `totalMinor` at, in permille: 250 is 25 %.
     * Null from a box that does not say, and in a record from before it
     * was kept.
     */
    public val vatPermille: Int? = null,
) {
    internal companion object {
        /** As JSONEncoder writes the Swift value; a null rate is left out. */
        fun encode(p: Prices): String = buildJsonObject {
            put("zone", p.zone)
            put("currency", p.currency)
            put(
                "slots",
                JsonArray(
                    p.slots.map {
                        buildJsonObject {
                            put("startMs", it.startMs)
                            put("durationMs", it.durationMs)
                            put("spotMinor", it.spotMinor)
                            put("totalMinor", it.totalMinor)
                        }
                    },
                ),
            )
            put("stale", p.stale)
            p.vatPermille?.let { put("vatPermille", it) }
        }.toString()

        /** The value, or null for anything JSONDecoder would refuse. A record without the rate reads with none. */
        fun decode(json: String): Prices? = try {
            val m = parseJson(json) as? JsonObject ?: throw JsonShape("not an object")
            Prices(
                zone = m.string("zone"),
                currency = m.string("currency"),
                slots = (m.optArray("slots") ?: throw JsonShape("slots is missing")).map {
                    val s = it as? JsonObject ?: throw JsonShape("a slot is not an object")
                    PriceSlot(s.double("startMs"), s.double("durationMs"), s.double("spotMinor"), s.double("totalMinor"))
                },
                stale = m.bool("stale"),
                vatPermille = m.optLong("vatPermille")?.let {
                    if (it !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("vatPermille is past an Int")
                    it.toInt()
                },
            )
        } catch (_: JsonShape) {
            null
        }
    }
}
