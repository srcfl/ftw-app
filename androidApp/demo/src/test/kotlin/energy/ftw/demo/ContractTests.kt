package energy.ftw.demo

import energy.ftw.wire.protocol.Contract
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The demo box's part of ContractTests.swift. `Contract` is held to
 * protocol/registry.yaml by `:wire`'s `ContractTests`; this holds the
 * simulated box to `Contract`.
 */
class ContractTests {
    /** The demo box is not the box, but it may not invent the box's names. */
    @Test
    fun theDemoBoxSpeaksOnlyRegistryNames() {
        val modes = Contract.MODES.map { it.key }.toSet()
        assertTrue(SimulatedBox.MODES.all { it.key in modes })
        assertTrue(SimulatedBox.MODES.all { m -> Contract.MODES.firstOrNull { it.key == m.key }?.tier == m.tier })
        assertTrue(Contract.CAPABILITIES.containsAll(SimulatedBox.CAPS.toSet()))
    }
}
