package energy.ftw.shared.watch

import energy.ftw.shared.Words

/**
 * A slice of the iPhone's `FTWShared/Watch/WatchWords.swift`: only the
 * words `PlanDial.what` reads, which the watch and a screen reader say
 * under a finger. The rest comes with the watch. The Swedish is
 * `Resources/sv.lproj/Watch.strings` on iPhone, and `WordTablesTest` holds
 * these equal to it.
 */
public enum class WatchWord(public val raw: String) {
    SELLING("selling"),
    BATTERY_STORES("Battery charges"),
    BATTERY_GIVES("Battery discharges"),
    BATTERY_WAITS("Battery waits"),
    NO_PLAN("No plan"),
    CAR_CHARGES("car charges"),
    CAR_GOAL("car %@"),
    CHEAPEST_MARK("cheapest"),
    NO_PRICE_YET("No price yet"),
    ;

    public val text: String get() = Words.text(raw, sv)

    public fun format(vararg args: String): String = Words.fill(text, args)

    public companion object {
        /** The slice of `Watch.strings` these words read, keyed by the English. */
        internal val sv: Map<String, String> = mapOf(
            "selling" to "säljer",
            "Battery charges" to "Batteriet laddar",
            "Battery discharges" to "Batteriet laddar ur",
            "Battery waits" to "Batteriet vilar",
            "No plan" to "Ingen plan",
            "car charges" to "bilen laddar",
            "car %@" to "bilen %@",
            "cheapest" to "billigast",
            "No price yet" to "Inget pris än",
        )
    }
}
