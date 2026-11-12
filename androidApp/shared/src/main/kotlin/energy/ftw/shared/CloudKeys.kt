package energy.ftw.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What this phone holds about one home for FTW Cloud's pushes: the key the
 * box signs events with, which paired home it is, the names behind the
 * opaque ids an event uses, and rule U's anchor. The app writes it when
 * the box describes its FTW Cloud link over Noise; the push check reads it.
 *
 * Nothing here is a secret. A public key checks signatures and cannot make
 * one, and the names are what the box's own page shows. Byte fields are
 * copied in and out.
 */
public class CloudHome(
    /** The home's id at FTW Cloud: 26 characters of lowercase base32. */
    public val home: String,
    /** The paired home on this phone that it belongs to. */
    public val siteId: String,
    boxKey: ByteArray,
    /** Opaque loadpoint id → the loadpoint's id at the box. */
    loadpoints: Map<String, String> = emptyMap(),
    /** Opaque source id → the name the box shows for the device. */
    sources: Map<String, String> = emptyMap(),
    /**
     * Rule U's anchor, so an event from a box without a synced clock can
     * still be dated. Null until the phone has learned one over Noise.
     */
    public val offset: Offset? = null,
    /**
     * The owner's cars, in the order the app lists them, with their opaque
     * ids: the buttons of a `car.which`. Null from a box without cars, and
     * in a row an older build wrote.
     */
    cars: List<Car>? = null,
) {
    private val key = boxKey.copyOf()

    /** The box's cloud key, a 65-byte uncompressed P-256 point; a copy. */
    public val boxKey: ByteArray get() = key.copyOf()
    public val loadpoints: Map<String, String> = loadpoints.toMap()
    public val sources: Map<String, String> = sources.toMap()
    public val cars: List<Car>? = cars?.toList()

    public data class Car(public val opaque: String, public val id: String, public val name: String)

    /**
     * Rule U's anchor: phone time minus box uptime, the smallest the phone
     * learned over Noise for [boot], and when it last learned it.
     */
    public class Offset(boot: ByteArray, public val offsetMs: Long, public val learnedAtMs: Long) {
        private val bootBytes = boot.copyOf()

        public val boot: ByteArray get() = bootBytes.copyOf()

        internal fun bootIs(other: ByteArray): Boolean = bootBytes.contentEquals(other)

        override fun equals(other: Any?): Boolean =
            other is Offset && bootBytes.contentEquals(other.bootBytes) && offsetMs == other.offsetMs && learnedAtMs == other.learnedAtMs

        override fun hashCode(): Int = (bootBytes.contentHashCode() * 31 + offsetMs.hashCode()) * 31 + learnedAtMs.hashCode()

        override fun toString(): String = "Offset(offsetMs=$offsetMs, learnedAtMs=$learnedAtMs)"
    }

    /** The same row with some fields changed, as Swift's `var` fields allow. */
    public fun copy(
        home: String = this.home,
        siteId: String = this.siteId,
        boxKey: ByteArray = key,
        loadpoints: Map<String, String> = this.loadpoints,
        sources: Map<String, String> = this.sources,
        offset: Offset? = this.offset,
        cars: List<Car>? = this.cars,
    ): CloudHome = CloudHome(home, siteId, boxKey, loadpoints, sources, offset, cars)

    /**
     * The charger an event means. An event that names none means the only
     * one, if the home has one. An id the table does not know is not
     * guessed at: the table may predate a second charger.
     */
    public fun loadpointID(opaque: String?): String? {
        if (opaque == null) return if (loadpoints.size == 1) loadpoints.values.first() else null
        return loadpoints[opaque]
    }

    public fun sourceName(opaque: String?): String? = opaque?.let { sources[it] }

    override fun equals(other: Any?): Boolean =
        other is CloudHome && home == other.home && siteId == other.siteId && key.contentEquals(other.key) &&
            loadpoints == other.loadpoints && sources == other.sources && offset == other.offset && cars == other.cars

    override fun hashCode(): Int = listOf(home, siteId, key.contentHashCode(), loadpoints, sources, offset, cars).hashCode()

    override fun toString(): String = "CloudHome(home=$home, siteId=$siteId)"

    internal companion object {
        /** As JSONEncoder writes the Swift row: Data as base64, `[UInt8]` as numbers, nil left out. */
        fun encode(row: CloudHome): ByteArray = buildJsonObject {
            put("home", row.home)
            put("siteId", row.siteId)
            put("boxKey", base64(row.key))
            put("loadpoints", JsonObject(row.loadpoints.mapValues { JsonPrimitive(it.value) }))
            put("sources", JsonObject(row.sources.mapValues { JsonPrimitive(it.value) }))
            row.offset?.let { o ->
                put(
                    "offset",
                    buildJsonObject {
                        put("boot", JsonArray(o.boot.map { JsonPrimitive(it.toInt() and 0xff) }))
                        put("offsetMs", o.offsetMs)
                        put("learnedAtMs", o.learnedAtMs)
                    },
                )
            }
            row.cars?.let { cars ->
                put(
                    "cars",
                    JsonArray(
                        cars.map { c ->
                            buildJsonObject {
                                put("opaque", c.opaque)
                                put("id", c.id)
                                put("name", c.name)
                            }
                        },
                    ),
                )
            }
        }.toString().encodeToByteArray()

        /** The row, or null for anything JSONDecoder would refuse. */
        fun decode(bytes: ByteArray): CloudHome? = try {
            val m = parseJson(bytes) as? JsonObject ?: throw JsonShape("not an object")
            CloudHome(
                home = m.string("home"),
                siteId = m.string("siteId"),
                boxKey = m.optData("boxKey") ?: throw JsonShape("boxKey is missing"),
                loadpoints = m.textMap("loadpoints") ?: throw JsonShape("loadpoints is missing"),
                sources = m.textMap("sources") ?: throw JsonShape("sources is missing"),
                offset = m.optObject("offset")?.let { o ->
                    val boot = (o.optArray("boot") ?: throw JsonShape("boot is missing")).map {
                        val p = it as? JsonPrimitive
                        p?.content?.toIntOrNull()?.takeIf { b -> !p.isString && b in 0..255 }?.toByte() ?: throw JsonShape("boot is not bytes")
                    }
                    Offset(boot.toByteArray(), o.long("offsetMs"), o.long("learnedAtMs"))
                },
                cars = m.optArray("cars")?.map {
                    val c = it as? JsonObject ?: throw JsonShape("a car is not an object")
                    Car(c.string("opaque"), c.string("id"), c.string("name"))
                },
            )
        } catch (_: JsonShape) {
            null
        }
    }
}

/**
 * The files that hold each home's [CloudHome], beside the widgets' cache,
 * so signing out clears them with it. The app writes, the push check
 * reads. On iPhone they carry `completeUntilFirstUserAuthentication`: a
 * push that arrives while the phone is locked can be checked, one before
 * the first unlock cannot. Android's credential-encrypted storage, where
 * an app's own files live, holds the same rule.
 */
public class CloudKeys(public val files: SharedFiles) {
    public class Refused(public val reason: String) : Exception(reason)

    public companion object {
        /**
         * A home id as FTW Cloud cuts it. Anything else never becomes a file
         * name: the id arrives in a push, and a push is not trusted.
         */
        public fun isHomeID(s: String): Boolean = s.length == 26 && s.all { it in 'a'..'z' || it in '2'..'7' }

        private const val PREFIX = "cloud-"
    }

    public fun read(home: String): CloudHome? {
        if (!isHomeID(home)) return null
        val row = files.read(PREFIX + home)?.let { CloudHome.decode(it) } ?: return null
        return row.takeIf { it.home == home }
    }

    /**
     * The owner's cars from the row written last: what the app registers
     * "Which car?" buttons for at launch, before any home opens. A launch in
     * the background for a push has no session to ask.
     */
    public fun lastCars(): List<CloudHome.Car> =
        files.list()
            .filter { it.name.startsWith(PREFIX) }
            .mapNotNull { f -> read(f.name.removePrefix(PREFIX))?.takeIf { !it.cars.isNullOrEmpty() }?.let { it to f.modifiedMs } }
            .maxByOrNull { it.second }
            ?.first?.cars.orEmpty()

    /** The box key for a home, for [PushAlert.read]. */
    public fun boxKey(home: String): ByteArray? = read(home)?.boxKey

    /** Rule U's anchor for a home, for [PushAlert.read]. */
    public fun offset(home: String): CloudHome.Offset? = read(home)?.offset

    /** Only the app writes. Atomic, so the push check never reads half a file. */
    public fun write(row: CloudHome) {
        if (!isHomeID(row.home)) throw Refused("not a home id")
        val key = row.boxKey
        if (key.size != 65 || key[0] != 0x04.toByte()) throw Refused("not an uncompressed P-256 key")
        files.write(PREFIX + row.home, CloudHome.encode(row))
    }

    /** FTW Cloud was turned off for this home, or the phone left it. */
    public fun remove(home: String) {
        if (!isHomeID(home)) return
        files.remove(PREFIX + home)
    }
}
