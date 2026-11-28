package energy.ftw.kit.state

import energy.ftw.kit.protocol.Plan
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.long
import energy.ftw.kit.support.optArray
import energy.ftw.kit.support.optObject
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.present
import energy.ftw.kit.support.string
import energy.ftw.kit.support.texts
import energy.ftw.shared.PriceEntry
import energy.ftw.wire.protocol.BoxInfo
import energy.ftw.wire.protocol.ModeInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What the app keeps of a home between launches beside its readings
 * (`snapshot-<site>`): what the box said at hello, the planner's
 * preferences, the plan, the forecast, the prices, the chargers and which
 * nodes Now draws. Sealed like the readings, in `home-<site>`.
 *
 * Every screen opens on it in its final shape, dated, and the box corrects
 * it. A household's habits live here, in the sealed app cache, and never
 * in the files the widgets read; removing the phone erases them with the
 * rest.
 *
 * Stored as the JSON Swift's `Codable` writes for it. Left out until its
 * type is ported, with the model that fills it: `cars` (`CarsModel`, A4).
 * A file with that key reads without it.
 */
public data class HomeCache(
    val siteId: String,
    val version: Int = VERSION,
    val hello: Hello? = null,
    /** The planner's preferences, which [ModeModel] keeps. */
    val prefs: Stamped<ModeModel.Prefs>? = null,
    /** The price window, which [PriceModel] keeps. */
    val prices: Stamped<PriceEntry>? = null,
    /** The chargers as last read, which [LoadpointsModel] keeps. */
    val chargers: Stamped<LoadpointsModel.Chargers>? = null,
    /** The nodes Now drew, in its order. */
    val nodes: List<EnergyNode>? = null,
    /** The plan, which [PlanModel] keeps. */
    val plan: Stamped<Plan>? = null,
    /** The planner's forecast, which [PlanModel] keeps. */
    val forecast: Stamped<List<PlanModel.Forecast>>? = null,
) {
    /**
     * What the box said at hello. Applied at start without `heardFromBox`:
     * until the box has spoken, none of it unlocks a control, and hello
     * replaces all of it.
     */
    public data class Hello(
        val caps: List<String>,
        val modes: List<ModeInfo>,
        val box: BoxInfo?,
        val role: String,
        val scopes: List<String>,
    ) {
        public constructor(s: SessionState) : this(s.caps.sorted(), s.modes, s.box, s.role, s.scopes.sorted())

        internal fun apply(s: SessionState): SessionState =
            s.copy(caps = caps.toSet(), modes = modes, box = box, role = role, scopes = scopes.toSet())

        internal val json: JsonElement
            get() = buildJsonObject {
                put("caps", JsonArray(caps.map { JsonPrimitive(it) }))
                put(
                    "modes",
                    JsonArray(
                        modes.map {
                            buildJsonObject {
                                put("key", it.key)
                                put("label", it.label)
                                put("tooltip", it.tooltip)
                                put("tier", it.tier)
                            }
                        },
                    ),
                )
                box?.let { b ->
                    put(
                        "box",
                        buildJsonObject {
                            put("id", b.id)
                            put("build", b.build)
                            put("tz", b.tz)
                        },
                    )
                }
                put("role", role)
                put("scopes", JsonArray(scopes.map { JsonPrimitive(it) }))
            }

        internal companion object {
            fun decode(m: JsonObject): Hello = Hello(
                caps = (m.optArray("caps") ?: throw JsonShape("caps is missing")).texts("caps"),
                modes = (m.optArray("modes") ?: throw JsonShape("modes is missing")).map {
                    val o = it as? JsonObject ?: throw JsonShape("a mode is not an object")
                    ModeInfo(o.string("key"), o.string("label"), o.string("tooltip"), o.string("tier"))
                },
                box = m.optObject("box")?.let { BoxInfo(it.string("id"), it.string("build"), it.string("tz")) },
                role = m.string("role"),
                scopes = (m.optArray("scopes") ?: throw JsonShape("scopes is missing")).texts("scopes"),
            )
        }
    }

    /**
     * As a later launch reads it: every stamp from the cache. Two files
     * that read back the same say the same thing.
     */
    internal val asRead: HomeCache get() = copy(prefs = prefs?.cached, prices = prices?.cached, chargers = chargers?.cached, plan = plan?.cached, forecast = forecast?.cached)

    internal val json: JsonElement
        get() = buildJsonObject {
            put("version", version)
            put("siteId", siteId)
            hello?.let { put("hello", it.json) }
            prefs?.let { put("prefs", it.json(ModeModel.Prefs::json)) }
            prices?.let { put("prices", it.json(PriceEntry::json)) }
            chargers?.let { put("chargers", it.json { c -> c.json }) }
            nodes?.let { n -> put("nodes", JsonArray(n.map { JsonPrimitive(it.raw) })) }
            plan?.let { put("plan", it.json(Plan::json)) }
            forecast?.let { put("forecast", it.json { f -> JsonArray(f.map(PlanModel.Forecast::json)) }) }
        }

    public companion object {
        internal const val VERSION: Int = 1

        /** The file, or null for anything JSONDecoder would refuse. */
        internal fun decode(e: JsonElement): HomeCache? = try {
            val m = e as? JsonObject ?: throw JsonShape("the home is not an object")
            val version = m.long("version")
            if (version !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("version is past an Int")
            HomeCache(
                siteId = m.string("siteId"),
                version = version.toInt(),
                hello = m.optObject("hello")?.let(Hello::decode),
                prefs = m.present("prefs")?.let { Stamped.decode(it, ModeModel.Prefs::decode) },
                prices = m.present("prices")?.let { Stamped.decode(it) { v -> PriceEntry.decode(v) ?: throw JsonShape("prices is not a window") } },
                chargers = m.present("chargers")?.let { Stamped.decode(it, LoadpointsModel.Chargers::decode) },
                nodes = m.optArray("nodes")?.texts("nodes")?.map { raw ->
                    EnergyNode.entries.firstOrNull { it.raw == raw } ?: throw JsonShape("$raw is not a node")
                },
                plan = m.present("plan")?.let { Stamped.decode(it, Plan::decode) },
                forecast = m.present("forecast")?.let {
                    Stamped.decode(it) { v -> (v as? JsonArray ?: throw JsonShape("the forecast is not a list")).map(PlanModel.Forecast::decode) }
                },
            )
        } catch (_: JsonShape) {
            null
        }
    }
}
