@file:OptIn(DebugBuildOnly::class)

package energy.ftw.app

import energy.ftw.kit.identity.Vault
import energy.ftw.kit.identity.WrappingSource
import energy.ftw.kit.store.MemoryStore
import energy.ftw.shared.DebugBuildOnly
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** A debug build's fixed passkey wraps the device key under a PRF the vault opens again. */
class DebugBuildTest {
    @Test
    fun theFixedPasskeyPairsAndUnlocks() = runTest {
        val vault = Vault(MemoryStore())
        val passkeys = FixedPasskeys()
        val wrapping = vault.enrollWrappingKey(passkeys)
        assertEquals(WrappingSource.PRF, wrapping.source)
        val key = vault.deviceKey(wrapping)
        val again = vault.unlockWrappingKey(passkeys)
        assertContentEquals(key.publicKey, vault.deviceKey(again).publicKey)
    }
}
