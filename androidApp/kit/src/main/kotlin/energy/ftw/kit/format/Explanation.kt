package energy.ftw.kit.format

import energy.ftw.shared.PowerFormat
import energy.ftw.wire.protocol.Contract
import kotlin.math.abs
import kotlin.math.max

/**
 * Why, not just what.
 *
 * "Battery: -4.2 kW" is a number. "The battery is covering the house, so
 * nothing is coming from the grid" is an answer, and a glance has room for
 * one sentence. Where the readings cannot tell, this says less rather than
 * guessing: a confident wrong sentence is worse than a plain one.
 */
public object Explanation {
    public enum class Situation(
        /** Swift's raw value. */
        public val raw: String,
    ) {
        NO_DATA("noData"),
        EXPORTING_SURPLUS("exportingSurplus"),
        CHARGING_FROM_SURPLUS("chargingFromSurplus"),
        BATTERY_COVERING("batteryCovering"),
        BATTERY_SHAVING("batteryShaving"),
        SOLAR_COVERING("solarCovering"),
        SOLAR_PARTIAL("solarPartial"),
        IMPORTING("importing"),
        DISPATCH_BLOCKED("dispatchBlocked"),
    }

    public data class Result(val situation: Situation, val headline: String)

    internal fun kw(watts: Double): String = PowerFormat.text(abs(watts))

    public fun explain(fields: Map<Int, Double>, dispatchBlockedBy: List<String>, ceilingW: Double?): Result {
        val noise = PowerFormat.NOISE_W
        val grid = fields[Contract.FID.GRID_W]
        val load = fields[Contract.FID.LOAD_W]
        if (grid == null || load == null) {
            return Result(Situation.NO_DATA, "Waiting for the first reading.")
        }
        // The box's own safety rule outranks everything else it might do.
        if (dispatchBlockedBy.isNotEmpty()) {
            return Result(
                Situation.DISPATCH_BLOCKED,
                "Control is paused because a meter stopped reporting. Your home is running normally on grid power.",
            )
        }
        // PV is never positive: -3000 means making 3 kW.
        val generating = max(0.0, -(fields[Contract.FID.PV_W] ?: 0.0))
        val bat = fields[Contract.FID.BATTERY_W] ?: 0.0
        val ev = fields[Contract.FID.EV_W] ?: 0.0
        val carCharging = ev > noise
        val covered = if (carCharging) "the house and the car" else "the house"

        if (grid < -noise) {
            return Result(Situation.EXPORTING_SURPLUS, "Solar is covering the house and sending ${kw(grid)} back to the grid.")
        }
        if (bat > noise && generating > noise && grid < noise) {
            return Result(Situation.CHARGING_FROM_SURPLUS, "Spare solar is charging the battery at ${kw(bat)}.")
        }
        if (bat < -noise) {
            if (ceilingW != null && grid > noise) {
                return Result(Situation.BATTERY_SHAVING, "The battery is supplying ${kw(bat)} to keep grid import below ${kw(ceilingW)}.")
            }
            if (grid < noise) {
                return Result(Situation.BATTERY_COVERING, "The battery is covering $covered, so nothing is coming from the grid.")
            }
            return Result(
                Situation.BATTERY_SHAVING,
                if (carCharging) {
                    "The car is charging at ${kw(ev)}, with the battery supplying ${kw(bat)}."
                } else {
                    "The battery is supplying ${kw(bat)}, with ${kw(grid)} from the grid."
                },
            )
        }
        if (generating > noise) {
            if (grid < noise) {
                return Result(Situation.SOLAR_COVERING, "Solar is covering everything the house is using.")
            }
            return Result(Situation.SOLAR_PARTIAL, "Solar is covering ${kw(generating)} of the ${kw(load)} the house is using.")
        }
        if (grid > noise) {
            return Result(Situation.IMPORTING, "The house is drawing ${kw(grid)} from the grid.")
        }
        return Result(Situation.IMPORTING, "The house is drawing almost nothing right now.")
    }
}
