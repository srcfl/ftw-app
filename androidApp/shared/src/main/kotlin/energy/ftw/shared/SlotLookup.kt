package energy.ftw.shared

import kotlin.math.max

/** The slot under a finger on a chart of slots sorted by start. */
public object SlotLookup {
    /**
     * The last slot that starts at or before [ms]. In a gap that is the
     * slot before it, the one a stepped line still draws there. Before the
     * first slot it is the first, past the last it is the last, so a finger
     * beyond either edge stays on a slot and its marker never vanishes.
     * Null only when there are no slots. One binary search.
     */
    public fun <T> clamped(slots: List<T>, ms: Double, start: (T) -> Double): Int? {
        if (slots.isEmpty()) return null
        var lo = 0
        var hi = slots.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (start(slots[mid]) <= ms) lo = mid + 1 else hi = mid
        }
        return max(lo - 1, 0)
    }
}
