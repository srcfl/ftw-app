package energy.ftw.devicecheck

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import energy.ftw.kit.checks.ApprovalVectors
import energy.ftw.kit.checks.IdentityChecks
import energy.ftw.kit.checks.IdentityVectors
import org.junit.Test
import org.junit.runner.RunWith

/**
 * :kit's identity checks on a device, where Conscrypt, not the JDK, does
 * HKDF, AES-GCM, X25519 and P-256. The checks are the JVM tests' own, from
 * :kit's test fixtures; the vector files are test assets read in place from
 * appleApp/, never copies.
 */
@RunWith(AndroidJUnit4::class)
class KitOnDeviceTest {
    private fun asset(name: String): String =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes().decodeToString() }

    @Test
    fun prfOutputGivesTheWrapKey() = IdentityChecks.prfWrapKey(IdentityVectors.parse(asset(IdentityVectors.FILE)))

    @Test
    fun webAppVaultCopyOpens() = IdentityChecks.vaultCopyOpens(IdentityVectors.parse(asset(IdentityVectors.FILE)))

    @Test
    fun softwareKeySignsAnApprovalThatVerifies() =
        IdentityChecks.approvalSignedAndVerified(ApprovalVectors.parse(asset(ApprovalVectors.FILE)))
}
