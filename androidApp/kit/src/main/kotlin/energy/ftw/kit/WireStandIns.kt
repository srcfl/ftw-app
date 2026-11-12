package energy.ftw.kit

import energy.ftw.shared.SourceState

// Stand-ins for what the wire port (`:wire`, step A1) brings. Each carries
// only what Now's logic reads and keeps its iPhone name, so the wire's
// types can replace them one for one: delete the stand-in, fix the imports.

/**
 * Stand-in for FTWWire's `Contract`: only the frozen lane 0 field ids Now
 * reads. `ContractTests` holds them to protocol/registry.yaml, so none is
 * hand-written past the registry.
 */
public object Contract {
    /** Field ids frozen permanently as of v1. */
    public object FID {
        public const val MODE: Int = 1
        public const val GRID_W: Int = 2
        public const val PV_W: Int = 3
        public const val BATTERY_W: Int = 4
        public const val BATTERY_SOC: Int = 5
        public const val LOAD_W: Int = 6

        /** Present only on a site with a charger. */
        public const val EV_W: Int = 10
    }
}

/**
 * Stand-in for FTWWire's `JSON`: a parsed document, for the readings of
 * GET /api/status. It has no parser; the wire port brings one.
 */
public sealed interface Json {
    public data object Null : Json

    public data class Bool(val value: Boolean) : Json

    public data class Number(val value: Double) : Json

    public data class Str(val value: String) : Json

    public data class Arr(val items: List<Json>) : Json

    /** An object, its keys in the order they came. */
    public data class Obj(val entries: List<Pair<String, Json>>) : Json

    /** The value under [key] in an object, or null. */
    public operator fun get(key: String): Json? = (this as? Obj)?.entries?.firstOrNull { it.first == key }?.second

    /** A finite number, or null. */
    public val number: Double?
        get() = (this as? Number)?.value?.takeIf { it.isFinite() }

    public val string: String?
        get() = (this as? Str)?.value

    public val bool: Boolean?
        get() = (this as? Bool)?.value

    public val array: List<Json>?
        get() = (this as? Arr)?.items

    public val obj: List<Pair<String, Json>>?
        get() = (this as? Obj)?.entries
}

/** Stand-in for FTWWire's `FieldDef`: one field in the box's dictionary. */
public data class FieldDef(
    val name: String,
    val unit: String?,
    /** The source this field's freshness comes from; null for a field the box computes itself. */
    val srcId: String?,
)

/** Stand-in for FTWWire's `Source`: one device the box reads. */
public data class Source(
    val kind: String,
    val name: String,
    /** Box uptime at the last good reading. Not wall clock. */
    val lastOkMs: Double,
    val staleAfterMs: Double,
    val state: SourceState,
)
