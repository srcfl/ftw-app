package energy.ftw.kit.support

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pattern every `:kit` model follows (androidApp/AGENTS.md, Shared vs
 * UI): state in Compose snapshot state, a private setter, computed
 * properties as plain getters. These prove it works in a plain JVM test, with the
 * runtime and no compiler plugin: a test reads and writes the state, and
 * Compose's own read observer tracks each property apart, through a
 * computed getter too, as a view that reads it would be.
 */
class ObservationTests {
    /** A model shaped as the ported ones are. */
    private class Model {
        var phase by mutableStateOf("idle")
            private set
        var uptimeMs by mutableStateOf(0.0)
            private set

        /** Reads [phase] alone. */
        val isStreaming: Boolean get() = phase == "streaming"

        fun stream() {
            phase = "streaming"
        }

        fun tick(ms: Double) {
            uptimeMs = ms
        }
    }

    /** What [read] reads, as a frame that runs it would record it. */
    private fun reads(read: () -> Unit): Set<Any> {
        val seen = mutableSetOf<Any>()
        Snapshot.observe(readObserver = { seen += it }) { read() }
        return seen
    }

    @Test
    fun aTestReadsAndWritesTheState() {
        val m = Model()
        assertEquals(false, m.isStreaming)
        m.stream()
        m.tick(1_000.0)
        assertEquals(true, m.isStreaming)
        assertEquals(1_000.0, m.uptimeMs)
    }

    @Test
    fun eachPropertyIsTrackedApartThroughAComputedGetter() {
        val m = Model()
        val phase = reads { m.phase }
        val streaming = reads { m.isStreaming }
        val uptime = reads { m.uptimeMs }
        assertEquals(1, phase.size)
        // The computed getter reads the one state object under it.
        assertEquals(phase, streaming)
        assertEquals(1, uptime.size)
        assertEquals(emptySet(), phase intersect uptime)
    }

    @Test
    fun aWriteReachesOnlyWhatReadIt() {
        val m = Model()
        val phase = reads { m.isStreaming }
        val changed = mutableListOf<Set<Any>>()
        val handle = Snapshot.registerApplyObserver { set, _ -> changed += set }
        try {
            m.tick(5.0)
            Snapshot.sendApplyNotifications()
            assertEquals(emptySet(), changed.flatten().toSet() intersect phase)
            m.stream()
            Snapshot.sendApplyNotifications()
            assertEquals(phase, changed.last().toSet() intersect phase)
        } finally {
            handle.dispose()
        }
    }
}
