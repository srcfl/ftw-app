package energy.ftw.shared

import energy.ftw.shared.charts.DialWord
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/**
 * What the plan is worth, as the box's planner reckons it: its own cost for
 * the hours it covers against the cost of the same hours with no battery.
 * Said only when the plan ends about where it starts, because a plan that
 * ends emptier has spent stored energy and the plain difference would
 * flatter it. Never against self-consumption, whose baseline drains the
 * battery and so reads cheaper than it is.
 */
public data class PlanSaving(
    /** The plan's cost and the no-battery cost, minor units. */
    val costMinor: Double,
    val noBatteryMinor: Double,
    /** The battery's level when the plan starts and where it leaves it, 0 to 1. */
    val startLevel: Double,
    val endLevel: Double,
    /** Where the plan's hours end. */
    val endMs: Double,
) {
    /**
     * The saving in minor units, or null when it cannot be said honestly:
     * the levels at either end differ, a number is missing, or there is no
     * saving to speak of.
     */
    public val savedMinor: Double?
        get() {
            if (!listOf(costMinor, noBatteryMinor, startLevel, endLevel).all { it.isFinite() } || !(abs(endLevel - startLevel) <= LEVEL_SLACK + 1e-9)) return null
            val saved = noBatteryMinor - costMinor
            return if (saved >= 100) saved else null
        }

    /** "ABOUT 28 KR LESS THAN NO BATTERY · TO THU 24:00", or null. */
    public fun text(currency: String, nowMs: Double, zone: ZoneId): String? {
        val saved = savedMinor ?: return null
        val amount = "${(saved / 100).rounded().toLong()} ${major(currency)}"
        val until = Clock(zone).at(endMs, asEnd = true, from = nowMs).uppercase(Words.locale)
        return DialWord.SAVING.format(amount, until)
    }

    public companion object {
        /** How far the end may sit from the start and still compare honestly. */
        public const val LEVEL_SLACK: Double = 0.05

        /** The major unit a hundred minor units make. */
        internal fun major(currency: String): String = when (val code = currency.uppercase(Locale.ROOT)) {
            "SEK", "NOK", "DKK" -> "KR"
            "EUR" -> "€"
            "PLN" -> "ZŁ"
            "CZK" -> "KČ"
            "HUF" -> "FT"
            "RON" -> "LEI"
            else -> code
        }
    }
}
