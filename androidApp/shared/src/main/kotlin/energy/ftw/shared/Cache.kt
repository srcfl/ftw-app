package energy.ftw.shared

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.DateTimeException
import java.time.ZoneId
import java.time.ZoneOffset

// Cache.swift: what the app leaves on disk for its widgets. Here are the
// values the widgets' timelines read (`PriceGlance`, `PlanGlance`,
// `GridGlance`): `PriceEntry`, a record and a read of one, and the
// household's zone. The files themselves come with the widgets (A9):
// `CacheSource`, `CacheReader`, `AppGroupFiles`, the records' JSON and
// `CarEntry`.

/**
 * The shape of something kept in the cache. Swift names its version on the
 * type (`static var version`); Kotlin has no such member, so a value says
 * it.
 */
public interface CacheValue {
    /** Bumped when the shape changes. A record of another shape is not read. */
    public val cacheVersion: Int
}

/**
 * One cached reading of one home.
 *
 * Freshness is two fields here as everywhere. [carrier] is how the reading
 * reached the phone when it was taken, [srcState] whether the box's own
 * source was answering then. Read back, a record is always
 * [CarrierKind.CACHE] (`CacheRead.carrier`), so old data never looks live.
 */
public data class CacheRecord<V : CacheValue>(
    val siteId: String,
    val carrier: CarrierKind,
    val srcState: SourceState,
    /** Wall clock on the phone when the reading arrived. */
    val readAtMs: Double,
    val value: V,
    val version: Int = value.cacheVersion,
)

/** Which source a record came from. */
public enum class CacheOrigin(public val raw: String) {
    /** Written by the app, from its own session with the box. */
    APP("app"),
}

/** A record as a reader hands it out. */
public data class CacheRead<V : CacheValue>(val record: CacheRecord<V>, val origin: CacheOrigin) {
    public val value: V get() = record.value

    /** Always [CarrierKind.CACHE]. A file on this phone is not a connection to the box. */
    public val carrier: CarrierKind get() = CarrierKind.CACHE

    /** As it was when the reading arrived. Never better. */
    public val srcState: SourceState get() = record.srcState

    public fun ageMs(nowMs: Double): Double = maxOf(0.0, nowMs - record.readAtMs)
}

/**
 * The household's zone: the box's when a record names one the phone knows,
 * else the phone's. The twin of Swift's `Calendar.household`.
 */
public fun householdZone(identifier: String?, phone: ZoneId = ZoneId.systemDefault()): ZoneId =
    identifier?.let { timeZone(it) } ?: phone

/**
 * The zone a name gives, read as the iPhone's `TimeZone(identifier:)`
 * reads it: a tz database name, one of the old three-letter names ("PST",
 * "ECT"), or GMT or UTC with an offset of at most 18 hours ("GMT+1",
 * "UTC+1:30", "GMT+0130"). java.time also takes a bare offset ("+01:00"),
 * "Z", "UT" and "UT+1"; the iPhone does not, so neither does this. Null
 * when the iPhone would give nil. The same reading as `:kit`'s `EV.zone`.
 */
public fun timeZone(identifier: String): ZoneId? {
    val id = identifier
    if (id.length > 3 && (id.startsWith("GMT") || id.startsWith("UTC")) && (id[3] == '+' || id[3] == '-')) return gmtOffset(id)
    if (id.startsWith("+") || id.startsWith("-") || id == "Z" || id == "UT" || id.startsWith("UT+") || id.startsWith("UT-")) return null
    return try {
        ZoneId.of(id, ZoneId.SHORT_IDS)
    } catch (_: DateTimeException) {
        null
    }
}

/** `GMT+h`, `GMT+hh`, `GMT+h:mm`, `GMT+hh:mm` or `GMT+hhmm`, and the same after UTC. */
private val gmtName = Regex("""(?:GMT|UTC)([+-])(?:(\d{1,2}):(\d{2})|(\d{2})(\d{2})|(\d{1,2}))""")

private fun gmtOffset(id: String): ZoneId? {
    val g = gmtName.matchEntire(id)?.groupValues ?: return null
    val hours = g[2].ifEmpty { g[4] }.ifEmpty { g[6] }.toInt()
    val minutes = g[3].ifEmpty { g[5] }.ifEmpty { "0" }.toInt()
    val seconds = hours * 3_600 + minutes * 60
    if (minutes > 59 || seconds > 18 * 3_600) return null
    if (seconds == 0) return ZoneId.of("GMT")
    return ZoneId.ofOffset("GMT", ZoneOffset.ofTotalSeconds(if (g[1] == "-") -seconds else seconds))
}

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
) : CacheValue {
    override val cacheVersion: Int get() = VERSION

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
