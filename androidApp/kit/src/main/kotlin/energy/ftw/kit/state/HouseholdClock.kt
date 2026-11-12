package energy.ftw.kit.state

/**
 * The zone the phone offers its box as the household clock.
 *
 * A Docker box runs on UTC whatever house it is in, so a car goal of 17:00
 * was met at 18:00 in a Stockholm winter. The phone offers its own zone to a
 * box that says UTC; the box decides, and takes it only while it keeps none.
 */
public object HouseholdClock {
    /**
     * Names that mean UTC. A box that says one keeps no household clock; a
     * phone that says one knows nothing about the house.
     */
    internal val utcNames: Set<String> = setOf("UTC", "UCT", "GMT", "GMT0", "GMT+0", "GMT-0", "Greenwich", "Universal", "Zulu")

    /**
     * `AccessWire.scopeSetup`, the scope that may change setup. The iPhone
     * names it in AccessWire.swift; that file comes with access (A7).
     */
    private const val SCOPE_SETUP = "ftw.setup.write"

    public fun isUTC(zone: String): Boolean {
        // Foundation's `.whitespaces`: tab and the space separators.
        val name = zone.trim { it == '\t' || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }
        return (if (name.startsWith("Etc/")) name.drop(4) else name) in utcNames
    }

    /**
     * The zone to offer, or null: only to a box on UTC, from a phone on a
     * zone of its own that may change setup.
     */
    public fun zoneToOffer(boxTZ: String?, phoneTZ: String?, scopes: Set<String>): String? {
        if (boxTZ == null || !isUTC(boxTZ) || phoneTZ == null || phoneTZ.isEmpty() || isUTC(phoneTZ) || SCOPE_SETUP !in scopes) return null
        return phoneTZ
    }
}
