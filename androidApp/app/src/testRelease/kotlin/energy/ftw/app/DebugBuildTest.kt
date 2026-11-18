package energy.ftw.app

import energy.ftw.kit.identity.PasskeyAuthenticator
import energy.ftw.kit.identity.PasskeyOutcome
import energy.ftw.wire.identity.CloudEndpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A release build carries no way to point the app elsewhere: no fixed
 * passkey, no FTW Cloud override in its BuildConfig, the pinned endpoint,
 * and a client that refuses cleartext.
 */
class DebugBuildTest {
    @Test
    fun aReleaseHasNoFixedPasskeyAndNoOverride() {
        assertFailsWith<ClassNotFoundException> { Class.forName("energy.ftw.app.FixedPasskeys") }
        val fields = BuildConfig::class.java.declaredFields.map { it.name }.toSet()
        for (name in listOf("CLOUD_URL", "CLOUD_KEY", "FAKE_PASSKEY")) assertTrue(name !in fields, name)
        assertEquals(CloudEndpoint.current, BuildOverrides.cloudEndpoint)
        val platform = object : PasskeyAuthenticator {
            override val isAvailable = true

            override suspend fun register(label: String, userHandle: ByteArray, excludeCredentialIDs: List<String>) = PasskeyOutcome("x", null)

            override suspend fun assert(credentialIDs: List<String>) = PasskeyOutcome("x", null)
        }
        assertSame(platform, BuildOverrides.passkeys(platform))
        assertTrue(BuildOverrides.cloudClient().connectionSpecs.none { !it.isTls })
    }
}
