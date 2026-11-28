package energy.ftw.shared.charts

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Traces fed by frames that come as readings land through FTW Cloud, up to
 * five a second, most of them carrying another device's news. Ported from
 * FTWSharedTests/LiveOnArrivalTests.swift.
 */
class LiveOnArrivalTests {
    @Test
    fun aRepeatedValueAddsAPointOnlyOnceASecond() {
        val last = LiveSample(t = 10_000.0, v = 1_200.0)
        assertFalse(LiveSample.adds(LiveSample(t = 10_200.0, v = 1_200.0), last))
        assertTrue(LiveSample.adds(LiveSample(t = 10_200.0, v = 1_210.0), last))
        assertTrue(LiveSample.adds(LiveSample(t = 10_200.0, v = 1_200.0, seen = false), last))
        assertTrue(LiveSample.adds(LiveSample(t = 11_000.0, v = 1_200.0), last))
        assertFalse(LiveSample.adds(LiveSample(t = 10_000.0, v = 1_300.0), last))
        assertTrue(LiveSample.adds(LiveSample(t = 0.0, v = 0.0), null))
    }

    /**
     * A reading that lands while the last one still slides starts its own
     * slide where the head is drawn, never where the last slide was going.
     */
    @Test
    fun aReadingMidSlideSlidesOnFromWhereTheHeadIs() {
        val t0 = 1_000_000.0
        val samples = (0 until 10).map { LiveSample(t = t0 + it * 1_000.0, v = 1_000 + (it % 2) * 300.0) }.toMutableList()
        fun build(s: List<LiveSample>): LiveSeries =
            LiveSeries.build(s, sourceGapMs = 3_500.0, windowMs = 300_000.0, nowMs = s.last().t, size = CGSize(300.0, 100.0), floor = 3_000.0)
        val a = build(samples)
        samples.add(LiveSample(t = t0 + 10_000, v = 2_000.0))
        val b = build(samples)
        samples.add(LiveSample(t = t0 + 10_200, v = 500.0))
        val c = build(samples)
        assertTrue(a.domain == b.domain && b.domain == c.domain)

        val drawn = assertNotNull(b.sliding(a, progress = 0.4)?.lastOrNull())
        val start = assertNotNull(c.sliding(b.midSlide(a, progress = 0.4), progress = 0.0)?.lastOrNull())
        assertTrue(abs(start.t - drawn.t) < 0.001 && abs(start.v - drawn.v) < 0.001)

        // From the last slide's end instead, the head would jump.
        val jump = assertNotNull(c.sliding(b, progress = 0.0)?.lastOrNull())
        assertTrue(abs(jump.v - drawn.v) > 1)
    }
}
