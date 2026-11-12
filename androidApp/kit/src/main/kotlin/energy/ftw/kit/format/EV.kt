package energy.ftw.kit.format

// Stand-ins for the car's types in the iPhone's FTWKit/Format/EV.swift,
// which the car port (step A4) brings whole. Each carries only what Now
// reads and keeps its iPhone name.

/**
 * Stand-in for the iPhone's `Loadpoint`: one charger as the box's HTTP API
 * reports it. Now reads only its power.
 */
public data class Loadpoint(
    /** What the charger draws now, in watts. */
    val powerW: Double,
) {
    /**
     * One window the plan charges in, as the iPhone's `Loadpoint.Window`.
     * The plan's chargers carry it (PlanCharger).
     */
    public data class Window(
        val fromMs: Double,
        val toMs: Double,
        val peakW: Double?,
        val energyWh: Double?,
    ) {
        /** A window is known by its start, as Swift's `Identifiable` has it. */
        val id: Double get() = fromMs
    }
}

/** Stand-in for the iPhone's `EVText`: only the car's level. */
public object EVText {
    /** The car's level and where it comes from. */
    public data class Level(
        val pct: Double,
        val origin: Origin,
        /** When the car reported it, or when it was set here. */
        val atMs: Double? = null,
        /** What was set here, once the estimate has moved on from it. */
        val setPct: Double? = null,
    ) {
        /** Who says the level is what it is. */
        public enum class Origin {
            /** The car reported it within the last five minutes. */
            CAR,

            /** The car reported it, longer ago than that. */
            CAR_EARLIER,

            /** Someone set it in this app for this plug-in. */
            YOU,

            /** The box's estimate from energy delivered. */
            ESTIMATED,

            /** The box assumes it; nobody has said. */
            ASSUMED,

            /** The car stopped charging; the level is a guess pinned to the goal. */
            UNCONFIRMED,
        }
    }
}
