package energy.ftw.shared

/**
 * What a touch or an answer from the box is felt as, named for what it
 * means rather than how the platform plays it. `Haptics` in `:charts`
 * plays each with Android's constants; the iPhone's `Haptics` in
 * FTWCharts plays the same kinds.
 *
 * - [SELECTION]: a light tick for a step: a slot crossed on a chart, a
 *   chip or a period chosen, a dial's step.
 * - [SNAP]: a firmer, still light tap at a landmark: now, the day's high
 *   and low, the car's goal, a zoom that reaches its end.
 * - [SUCCESS], [WARNING], [ERROR]: the box's answer to a command, once it
 *   has given one; never the intent, never a data update.
 */
public enum class Haptic {
    SELECTION,
    SNAP,
    SUCCESS,
    WARNING,
    ERROR,
    ;

    public companion object {
        /**
         * A tick for a choice that moved: none on the first value, none
         * when it is taken away.
         */
        public fun <T> step(from: T?, to: T?): Haptic? = if (to == null || to == from) null else SELECTION
    }
}
