package energy.ftw.kit.identity

import energy.ftw.kit.AboutWords
import energy.ftw.kit.VectorFiles
import energy.ftw.kit.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The tests of Origin and PhoneRemoval in AboutTests.swift. The rest of
 * that file tests BuildSource, LicenseText and AboutWords, not ported yet.
 */
class AboutTest {
    /**
     * A store review asks for the privacy policy inside the app. The pages
     * are srcfl/ftw-web's, in English and Swedish. Swift also checks that
     * the default follows `AboutWords.language`; here the caller always
     * passes the language, so there is no default to check.
     */
    @Test
    fun privacyAndSupportFollowTheLanguage() {
        assertEquals("https://ftw.sourceful.energy/privacy", Origin.privacyURL(AboutWords.Language.EN))
        assertEquals("https://ftw.sourceful.energy/sv/privacy", Origin.privacyURL(AboutWords.Language.SV))
        assertEquals("https://ftw.sourceful.energy/support", Origin.supportURL(AboutWords.Language.EN))
        assertEquals("https://ftw.sourceful.energy/sv/support", Origin.supportURL(AboutWords.Language.SV))
    }

    /** The Origin line of `theClientLicenseIsBundledAndPriorRightsRemain`; the rest reads LicenseText. */
    @Test
    fun priorRightsRemainInTheSourceArchive() {
        assertEquals("https://github.com/srcfl/ftw-app-source-archive", Origin.SOURCE_ARCHIVE_URL)
    }

    /** Not in Swift, which pins the RP ID in AGENTS.md: changing it strands every passkey. */
    @Test
    fun theRelyingPartyIsTheAppSubdomain() {
        assertEquals("app.ftw.energy", Origin.RP_ID)
        assertEquals(Origin.APP_HOST, Enrollment.HOST)
    }

    // Removing this phone

    @Test
    fun theBoxNamesThePhoneByItsKey() {
        val vectors = VectorFiles.identity
        val name = PhoneRemoval.nameOnBox(vectors.enrollment.deviceIdOnBox)
        assertEquals("Phone ${vectors.enrollment.deviceIdOnBox}", name)
        assertEquals("Choose Remove next to Phone abcd1234.", PhoneRemoval.boxSteps("abcd1234", AboutWords.Language.EN).last())
        assertEquals("Välj Remove bredvid Phone abcd1234.", PhoneRemoval.boxSteps("abcd1234", AboutWords.Language.SV).last())
    }

    @Test
    fun theNameOnTheBoxIsTheVaultsOwn() {
        val vault = Vault(MemoryStore())
        assertNull(vault.deviceIDOnBox)
        vault.deviceKey(vault.localWrappingKey())
        val id = assertNotNull(vault.deviceIDOnBox)
        assertEquals(Vault.BOX_DEVICE_ID_CHARS, id.length)
        assertTrue(PhoneRemoval.nameOnBox(id).endsWith(id))
    }
}
