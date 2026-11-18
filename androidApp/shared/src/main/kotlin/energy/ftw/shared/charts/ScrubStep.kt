package energy.ftw.shared.charts

/**
 * The rules for a finger on a chart, kept apart from the view so they can
 * be tested. Work happens only when the finger crosses into another slot.
 * A crossing ticks (selection), at most one tick per 40 ms; a landmark
 * (now, the cheapest window's edges, the day's high and low, the car's
 * goal, the ends of a span) gives a light impact every time. The view
 * bumps its haptic triggers from [ticks] and [bumps] in the same update as
 * the index.
 *
 * A value: [move] and [lift] give the next step and leave this one as it
 * was, where Swift mutates the struct in place. Times are milliseconds on
 * a monotonic clock, where Swift takes a `ContinuousClock.Instant`.
 */
@MustUseReturnValues
public data class ScrubStep(
    val index: Int? = null,
    val ticks: Long = 0,
    val bumps: Long = 0,
    private val lastHapticMs: Double? = null,
) {
    public enum class Haptic { NONE, SELECTION, IMPACT }

    /** A move's next step and what to play. */
    public data class Moved(val step: ScrubStep, val haptic: Haptic)

    /** The finger is over slot [next]. Says what to play, if anything. */
    public fun move(next: Int, landmark: Boolean, atMs: Double = monotonicMs()): Moved {
        if (next == index) return Moved(this, Haptic.NONE)
        if (landmark) return Moved(copy(index = next, bumps = bumps + 1, lastHapticMs = atMs), Haptic.IMPACT)
        if (lastHapticMs != null && atMs - lastHapticMs < FLOOR_MS) return Moved(copy(index = next), Haptic.NONE)
        return Moved(copy(index = next, ticks = ticks + 1, lastHapticMs = atMs), Haptic.SELECTION)
    }

    /**
     * The finger lifted. The counters keep counting, so the next touch's
     * first tick still changes them.
     */
    public fun lift(): ScrubStep = copy(index = null)

    public companion object {
        /** The least time between two ticks: about 25 a second at most. */
        public const val FLOOR_MS: Double = 40.0

        /** Now on a clock that never goes back, in milliseconds. */
        public fun monotonicMs(): Double = System.nanoTime() / 1e6
    }
}
