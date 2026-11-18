package energy.ftw.app.platform

import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.SecurityError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import energy.ftw.kit.identity.PasskeyCancelled
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * What a ceremony comes to, as on iPhone: a closed sheet is a cancel, and
 * everything else stays a failure the vault answers with the local key.
 */
class PasskeysTest {
    @Test
    fun aClosedSheetIsACancelAndNothingElseIs() {
        assertTrue(Passkeys.meaning("create", CreateCredentialCancellationException()) is PasskeyCancelled)
        assertTrue(Passkeys.meaning("get", GetCredentialCancellationException()) is PasskeyCancelled)
        // No provider, no passkey, and an RP that does not vouch for this app
        // (no assetlinks.json yet) are failures, never a cancel.
        for (e in listOf(
            CreateCredentialNoCreateOptionException(),
            CreateCredentialProviderConfigurationException(),
            NoCredentialException(),
            CreatePublicKeyCredentialDomException(SecurityError(), "RP ID cannot be validated"),
        )) {
            assertSame(e, Passkeys.meaning("x", e))
        }
    }
}
