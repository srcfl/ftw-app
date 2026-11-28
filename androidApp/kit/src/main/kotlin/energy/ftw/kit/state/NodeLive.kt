package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import kotlin.math.max

/**
 * A slice of the iPhone's `FTWKit/State/NodeLive.swift`: the energy words
 * the control journal reads. The live readouts behind a node's chart come
 * with the node views (A5).
 */
public object NodeLive {
    /**
     * Five minutes hold little energy: "42 Wh" under a kilowatt hour, so
     * the line never says 0.0 while the battery works.
     */
    public fun energy(wh: Double): String {
        val a = max(0.0, wh)
        return if (a < 1_000) "${Math.round(a)} Wh" else AppWords.energy(a)
    }
}
