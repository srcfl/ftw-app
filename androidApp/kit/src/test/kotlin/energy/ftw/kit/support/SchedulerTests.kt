package energy.ftw.kit.support

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** New on Android: the two schedulers keep the contract the carriers and the session lean on. */
class SchedulerTests {
    /** Timers run in the order they fall due, the same moment in the order they were set, and a cancelled one never. */
    @Test
    fun theManualClockRunsTimersInOrder() {
        val clock = ManualScheduler(nowMs = 0.0)
        val ran = mutableListOf<String>()
        clock.after(20.0) { ran += "b" }
        clock.after(10.0) {
            ran += "a"
            clock.after(0.0) { ran += "a+0" }
        }
        clock.after(20.0) { ran += "c" }
        clock.after(15.0) { ran += "never" }.cancel()
        assertEquals(3, clock.pendingCount)
        clock.advance(20.0)
        assertEquals(listOf("a", "a+0", "b", "c"), ran)
        assertEquals(20.0, clock.nowMs)
        assertEquals(0, clock.pendingCount)
    }

    /** The live clock runs each action in the scope it was given, once its time has passed, and a cancel stops it. */
    @Test
    fun theLiveClockRunsInItsScope() = runTest {
        val clock = LiveScheduler(this)
        val ran = mutableListOf<String>()
        clock.after(100.0) { ran += "kept" }
        val dropped = clock.after(100.0) { ran += "dropped" }
        advanceTimeBy(99)
        runCurrent()
        assertEquals(emptyList(), ran)
        dropped.cancel()
        dropped.cancel()
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("kept"), ran)
    }
}
