package energy.ftw.shared

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The carrier and source names are the registry's. Ported from the two
 * state lines of FTWKitTests/ContractTests.swift, which compare against
 * `Contract`; here they read protocol/registry.yaml in place.
 */
class ReadingsTests {
    private val registry: String by lazy {
        val root = assertNotNull(System.getProperty("ftw.repoRoot"), "Gradle passes ftw.repoRoot")
        File(root, "protocol/registry.yaml").readText()
    }

    /** A flat list in the registry, `key: [a, b, c]`. */
    private fun list(key: String): List<String> {
        val line = assertNotNull(registry.lines().firstOrNull { it.startsWith("$key:") }, "no $key in the registry")
        return line.substringAfter("[").substringBefore("]").split(",").map { it.trim() }
    }

    @Test
    fun carrierAndSourceStatesAreTheRegistrys() {
        assertEquals(list("carrier_states"), CarrierKind.entries.map { it.raw })
        assertEquals(list("source_states"), SourceState.entries.map { it.raw })
        for (name in list("source_states")) assertNotNull(SourceState.of(name))
        for (name in list("carrier_states")) assertNotNull(CarrierKind.of(name))
    }

    /**
     * Builds before the relay was retired wrote "relay" for the box's own
     * session. It reads as the tunnel, the way that session goes now, and
     * no carrier writes it again.
     */
    @Test
    fun theRetiredRelayReadsAsTheTunnel() {
        assertEquals(CarrierKind.TUNNEL, CarrierKind.of("relay"))
        assertTrue(CarrierKind.entries.none { it.raw == "relay" })
        assertNull(CarrierKind.of("box"))
    }

    /** Fresher states sort first, as Swift's `Comparable` ranks them. */
    @Test
    fun sourceStatesRankFromLiveToNever() {
        assertEquals(
            listOf(SourceState.LIVE, SourceState.LAGGING, SourceState.STALE, SourceState.DOWN, SourceState.NEVER),
            SourceState.entries.shuffled().sorted(),
        )
    }
}
