package energy.ftw.shared.charts

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * What a finger on a chart means, decided before the chart moves. A touch
 * that lifts before it has moved 6 pt and before 150 ms is a tap: it opens
 * the chart and never moves the scrub, the hero or the haptics. Until one
 * of the two comes, the scrub waits; a second finger is a span at once.
 *
 * A value: [moved], [held] and [lifted] give the next intent, whose
 * [state] is what Swift's mutating methods return.
 */
@MustUseReturnValues
public data class TouchIntent(
    val start: CGPoint,
    val startMs: Double,
    /**
     * Whether a one-finger move moves this chart through time. A chart that
     * cannot be moved reads on the move, as every chart always has.
     */
    val pans: Boolean = false,
    val state: State = State.WAITING,
    /** How far the finger got from where it came down, the most so far. */
    val travel: Double = 0.0,
) {
    public enum class State {
        /** Down, not yet a scrub: nothing moves. */
        WAITING,
        SCRUB,

        /**
         * One finger moving across a chart that can be moved through time:
         * the window follows it and nothing is read. A finger that rested
         * first reads instead, and keeps reading as it runs on.
         */
        PAN,

        /** Lifted while waiting. */
        TAP,
    }

    /**
     * The finger is at [p], with [fingers] down. Once it has decided, it
     * keeps that decision until every finger lifts.
     */
    public fun moved(p: CGPoint, atMs: Double, fingers: Int = 1): TouchIntent {
        val far = max(travel, hypot(p.x - start.x, p.y - start.y))
        if (state != State.WAITING) return copy(travel = far)
        // A span, or a finger that rested, reads. Only a move that comes
        // first moves the window.
        val next = when {
            fingers >= 2 || atMs - startMs >= HOLD_MS -> State.SCRUB
            far >= SLOP -> if (pans) State.PAN else State.SCRUB
            else -> state
        }
        return copy(travel = far, state = next)
    }

    /** No event came, and the finger is still down at [atMs]. */
    public fun held(atMs: Double): TouchIntent = if (state == State.WAITING && atMs - startMs >= HOLD_MS) copy(state = State.SCRUB) else this

    /** Every finger lifted: a tap when the scrub never started. */
    public fun lifted(): TouchIntent = if (state == State.WAITING) copy(state = State.TAP) else this

    public companion object {
        /** How far a finger moves before it scrubs. */
        public const val SLOP: Double = 6.0

        /** How long a finger rests before it scrubs. */
        public const val HOLD_MS: Double = 150.0
    }
}

/**
 * The system's back gesture starts at the screen's leading edge. A chart,
 * the dial and the style scale take no touch that starts within 20 pt of
 * it, so the gesture goes back instead of scrubbing. A finger that starts
 * further in and slides past the end still has the first slot, clamped.
 */
public object EdgeRule {
    public const val EDGE: Double = 20.0

    /**
     * How much of a view whose leading side sits [minX] from the screen's
     * leading edge leaves its touches to the system.
     */
    public fun inset(minX: Double): Double {
        if (!minX.isFinite()) return 0.0
        return max(0.0, EDGE - minX)
    }
}

/**
 * A finger on a clock's ring. The ring scrubs on a move along it,
 * wherever on the ring it starts, or after the finger rests 0.1 s; a move
 * across the ring is the page's. The pages fit one screen and do not
 * scroll (Fredrik, 8 Dec 2026), so a move up or down on the ring's sides
 * is the ring's too.
 */
public object RingIntent {
    public const val HOLD_MS: Double = 100.0

    public enum class Decision {
        SCRUB,

        /** The page's: this touch never scrubs. */
        PASS,
    }

    /**
     * [start] and [now] are the finger's points, [centre] the ring's
     * centre, all in one space; [heldMs] the time since it came down.
     * Null while it is too soon to tell.
     */
    public fun decide(start: CGPoint, now: CGPoint, centre: CGPoint, heldMs: Double): Decision? {
        val dx = now.x - start.x
        val dy = now.y - start.y
        val travel = hypot(dx, dy)
        // A finger that rested scrubs, wherever it goes next.
        if (heldMs >= HOLD_MS) return Decision.SCRUB
        if (!(travel >= TouchIntent.SLOP)) return null
        val rx = start.x - centre.x
        val ry = start.y - centre.y
        val r = hypot(rx, ry)
        if (!(r > 0)) return Decision.PASS
        // Along the ring is across the radius.
        val along = abs((dx * -ry + dy * rx) / r)
        val across = abs((dx * rx + dy * ry) / r)
        return if (along >= across) Decision.SCRUB else Decision.PASS
    }
}

/**
 * A finger on the plan's lanes, inside the plan's scroll: the lanes run
 * left to right, so a move that is mostly sideways scrubs, and so does a
 * finger that rests 0.1 s; a move that is mostly up or down is the page's,
 * and it scrolls.
 */
public object LaneIntent {
    /**
     * A move decides first, so a swipe whose first event comes late, after
     * a stall, still scrolls when it runs up or down.
     */
    public fun decide(start: CGPoint, now: CGPoint, heldMs: Double): RingIntent.Decision? {
        val dx = now.x - start.x
        val dy = now.y - start.y
        if (hypot(dx, dy) >= TouchIntent.SLOP) return if (abs(dx) >= abs(dy)) RingIntent.Decision.SCRUB else RingIntent.Decision.PASS
        return if (heldMs >= RingIntent.HOLD_MS) RingIntent.Decision.SCRUB else null
    }
}
