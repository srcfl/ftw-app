package energy.ftw.charts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.shared.charts.ScrubStep

/**
 * The finger on one chart. The overlay that draws the marker and the hero
 * that reads the value are the only views that read it, so a touch
 * redraws those two and nothing else. The slot is a clamped index that
 * never animates; the haptic counters move in the same update as it.
 * Two fingers hold a span of slots instead.
 *
 * Snapshot state, as an iPhone model is `@Observable`; one thread, the
 * main one.
 */
public class ScrubModel {
    /** The slot under one finger; null when no finger is down or two are. */
    public var index: Int? by mutableStateOf(null)
        private set

    /** The slots between two fingers, both ends included. */
    public var span: IntRange? by mutableStateOf(null)
        private set

    /** What was last touched, kept so the marker fades out where it was. */
    public var shown: Shown? by mutableStateOf(null)
        private set

    /** Bumped per selection tick and per light impact. */
    public var ticks: Long by mutableStateOf(0L)
        private set
    public var bumps: Long by mutableStateOf(0L)
        private set

    public sealed interface Shown {
        public data class Slot(val index: Int) : Shown

        public data class Span(val range: IntRange) : Shown
    }

    public val isDown: Boolean get() = index != null || span != null

    private var step = ScrubStep()
    private var spanStep = ScrubStep()

    /** A new number for each span, so the step sees every change as a crossing. */
    private var spanKey = 0

    /** One finger is over slot [next]. Work happens only on a new slot. */
    public fun move(next: Int, landmark: Boolean, atMs: Double = ScrubStep.monotonicMs()) {
        if (next == index && span == null) return
        if (span != null) {
            span = null
            spanStep = spanStep.lift()
        }
        step = step.move(next, landmark, atMs).step
        index = next
        show(Shown.Slot(next))
    }

    /**
     * Two fingers hold slots [a] and [b]. A span that forms gives a light
     * impact, as its ends do; a moved end ticks.
     */
    public fun spread(a: Int, b: Int, atMs: Double = ScrubStep.monotonicMs()) {
        val next = minOf(a, b)..maxOf(a, b)
        if (next == span) return
        val forming = span == null
        if (index != null) {
            index = null
            step = step.lift()
        }
        // One number per span, so the step's floor and crossing rules hold.
        // A count, not the ends packed in an Int: packed, 1..65536 and
        // 0..131072 were the same number and a moved end went silent.
        spanKey += 1
        spanStep = spanStep.move(spanKey, landmark = forming, atMs = atMs).step
        span = next
        show(Shown.Span(next))
    }

    /** Every finger lifted, or the gesture ended. */
    public fun lift() {
        if (!isDown) return
        step = step.lift()
        spanStep = spanStep.lift()
        index = null
        span = null
    }

    private fun show(next: Shown) {
        if (shown != next) shown = next
        val t = step.ticks + spanStep.ticks
        val b = step.bumps + spanStep.bumps
        if (ticks != t) ticks = t
        if (bumps != b) bumps = b
    }
}
