package energy.ftw.kit.identity

import energy.ftw.kit.FakePasskeys
import energy.ftw.kit.VectorFiles
import energy.ftw.kit.checks.IdentityChecks
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.runNow
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SiteList
import energy.ftw.shared.Words.Language
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import energy.ftw.wire.support.randomBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

// IdentityTests.swift, whole but for PairingImageTests (PairingImage is not
// ported) and the two Base64url lines, which :wire's Base64urlTest holds.

/** Vectors produced by running the web app's own identity code. */
class CrossImplementationTest {
    private val v = VectorFiles.identity

    @Test
    fun aVaultCopyTheWebAppSealedOpensUnderTheSamePasskey() = IdentityChecks.vaultCopyOpens(v)

    /** Not in Swift: the wrap key itself, against a value worked out apart from this code. */
    @Test
    fun thePrfOutputGivesTheWebAppsWrapKey() = IdentityChecks.prfWrapKey(v)

    @Test
    fun pairingURLAndNamesMatchTheWebApp() {
        val e = Enrollment.parseScanned(v.enrollment.url)
        assertEquals(v.enrollment.boxStaticPublic, e.boxStaticPublic.hex)
        assertEquals(v.enrollment.pairingCode, e.pairingCode.hex)
        assertEquals(v.enrollment.lanHint, e.lanHint)
        assertEquals(v.enrollment.rendezvousSecret, e.rendezvousSecret.hex)
        assertEquals(v.enrollment.url, e.url())
        assertEquals(v.enrollment.siteId, SiteList.siteID(e.boxStaticPublic))
        assertEquals(v.enrollment.fingerprint, SiteList.fingerprint(e.boxStaticPublic))
        val pub = bytesFromHex(v.vaultCopy.publicKey)
        assertEquals(v.enrollment.deviceIdOnBox, Base64url.encode(pub).take(8))
    }
}

class PairingImageTest {
    /**
     * A QR as a picture's pixels, the way a screenshot of the box's
     * Settings page holds it: eight pixels a module and a quiet zone, as on
     * a screen. Swift draws it with Core Image; ZXing draws it here.
     */
    private fun picture(text: String): Triple<IntArray, Int, Int> {
        val modules = com.google.zxing.qrcode.QRCodeWriter().encode(
            text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to "M", com.google.zxing.EncodeHintType.MARGIN to 0),
        )
        val scale = 8
        val quiet = 40
        val side = modules.width * scale + 2 * quiet
        val pixels = IntArray(side * side) { WHITE }
        for (y in 0 until modules.height) for (x in 0 until modules.width) {
            if (!modules[x, y]) continue
            for (dy in 0 until scale) for (dx in 0 until scale) pixels[(quiet + y * scale + dy) * side + quiet + x * scale + dx] = BLACK
        }
        return Triple(pixels, side, side)
    }

    @Test
    fun aPictureOfThePairingQRGivesTheLink() {
        val url = Enrollment(ByteArray(32) { 7 }, ByteArray(16) { 1 }, "", ByteArray(32) { 9 }).url()
        val (pixels, width, height) = picture(url)
        assertEquals(url, PairingImage.link(pixels, width, height))
    }

    @Test
    fun anyOtherPictureGivesNothing() {
        val (pixels, width, height) = picture("https://example.com/p#v2.nope")
        assertNull(PairingImage.link(pixels, width, height))
        // Swift's other case is bytes that are no picture; here, pixels that
        // hold nothing, and fewer pixels than the size claims.
        assertNull(PairingImage.link(IntArray(64 * 64) { WHITE }, 64, 64))
        assertNull(PairingImage.link(IntArray(10), 64, 64))
    }

    /**
     * Android's own: a camera frame's brightness plane, rows longer than the
     * picture and the last one cut at its width, as CameraX gives it, goes
     * through the same reader and gives every code, an assistant's too.
     */
    @Test
    fun aCameraFrameGivesEveryCode() {
        val url = Enrollment(ByteArray(32) { 7 }, ByteArray(16) { 1 }, "", ByteArray(32) { 9 }).url()
        for (text in listOf(url, "https://app.ftw.energy/a#r1.b2ZmZXI")) {
            val (pixels, width, height) = picture(text)
            val stride = width + 64
            val plane = ByteArray(stride * (height - 1) + width) { 0xff.toByte() }
            for (y in 0 until height) for (x in 0 until width) {
                plane[y * stride + x] = if (pixels[y * width + x] == BLACK) 0 else 0xff.toByte()
            }
            assertEquals(listOf(text), PairingImage.codes(plane, width, height, stride))
        }
        assertEquals(emptyList(), PairingImage.codes(ByteArray(64 * 64) { 0xff.toByte() }, 64, 64))
        assertEquals(emptyList(), PairingImage.codes(ByteArray(10), 64, 64))
        assertEquals(emptyList(), PairingImage.codes(ByteArray(64 * 64), 64, 64, rowStride = 32))
    }

    private companion object {
        const val WHITE: Int = -1
        const val BLACK: Int = 0xFF000000.toInt()
    }
}

class EnrollmentTest {
    private val good = Enrollment(ByteArray(32) { 1 }, ByteArray(16) { 2 }, "10.0.0.2:8080", ByteArray(32) { 3 })

    private fun error(url: String): EnrollmentError = assertFailsWith<EnrollmentError>(url) { Enrollment.parseScanned(url) }

    @Test
    fun acceptsAURLAndABareFragment() {
        val url = good.url()
        assertEquals(good, Enrollment.parseScanned(url))
        assertEquals(good, Enrollment.parseScanned("  $url\n"))
        val fragment = url.substring(url.indexOf('#'))
        assertEquals(good, Enrollment.parseScanned(fragment))
    }

    @Test
    fun refusesAnotherHostOrPath() {
        val url = good.url()
        for (bad in listOf(
            url.replace("app.ftw.energy", "app.ftw.energy.evil.example"),
            url.replace("https://", "http://"),
            url.replace("/p#", "/q#"),
            "https://example.com/p" + url.substring(url.indexOf('#')),
        )) {
            error(bad)
        }
    }

    @Test
    fun versionErrorsNameTheSideThatIsBehind() {
        val url = good.url()
        AppWords.withLanguage(Language.EN) {
            val v1 = error(url.replace("#v2.", "#v1."))
            assertEquals("E_QR_VERSION", v1.code)
            assertTrue(v1.help.contains("box needs a software update"))
            // How, on a box of its own and inside Home Assistant.
            assertTrue(v1.help.contains("On the box's page open More → Version and choose Update FTW, or in Home Assistant open Settings → Updates."))
            assertFalse(v1.updatesApp)
            val v4 = error(url.replace("#v2.", "#v4."))
            assertTrue(v4.help.contains("newer version of the app"))
            assertTrue(v4.updatesApp)
        }
        // The sentences in the app's language.
        AppWords.withLanguage(Language.SV) {
            assertEquals(EnrollmentError("E_QR_VERSION", "payload version v1", EnrollmentError.BOX_TOO_OLD), error(url.replace("#v2.", "#v1.")))
            // Home Assistant speaks Swedish too; the box's page does not.
            val old = EnrollmentError("E", "", EnrollmentError.BOX_TOO_OLD).help
            assertTrue("Öppna More → Version på boxens sida och välj \u201DUpdate FTW\u201D" in old, old)
            assertTrue("öppna Inställningar → Uppdateringar i Home Assistant" in old, old)
            for (english in listOf(EnrollmentError.BOX_TOO_OLD, EnrollmentError.APP_TOO_OLD, EnrollmentError.WRONG_CODE, EnrollmentError.SCAN_AGAIN)) {
                assertTrue(EnrollmentError("E", "", english).help != english, "no Swedish for \"$english\"")
            }
        }
    }

    @Test
    fun readsAV3CodeAndTheHomeItNames() {
        val e = Enrollment.parseScanned(V3)
        assertEquals(good.copy(home = "fjzyr67buzpyncqmjliwgezvde"), e)
        assertEquals(V3, e.url())
        // v2 stays as it was, with no home.
        assertNull(Enrollment.parseScanned(good.url()).home)
        assertTrue(good.url().contains("#v2."))
    }

    @Test
    fun aV3CodeMustNameAHome() {
        val segments = V3.split('.')
        val cases = listOf(
            segments.dropLast(1).joinToString(".") to "E_QR_SHAPE",
            "$V3.AA" to "E_QR_SHAPE",
            good.url() + "." + segments.last() to "E_QR_SHAPE",
            (segments.dropLast(1) + Base64url.encode("NOT-A-HOME-AT-ALL-12345678".encodeToByteArray())).joinToString(".") to "E_QR_HOME",
            (segments.dropLast(1) + Base64url.encode("fjzyr67buzpyncqmjliwgezvd".encodeToByteArray())).joinToString(".") to "E_QR_HOME",
            (segments.dropLast(1) + "!!").joinToString(".") to "E_QR_ENCODING",
        )
        for ((url, code) in cases) assertEquals(code, error(url).code, url)
    }

    @Test
    fun refusesNonCanonicalBase64AndWrongLengths() {
        error(good.copy(rendezvousSecret = ByteArray(16) { 3 }).url())
    }

    companion object {
        /**
         * v3 is v2 and the home id at FTW Cloud: the same code the box's
         * `appenroll` makes, the web app's and the iPhone's parsers read.
         */
        const val V3 = "https://app.ftw.energy/p#v3.AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE.AgICAgICAgICAgICAgICAg.MTAuMC4wLjI6ODA4MA.AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM.Zmp6eXI2N2J1enB5bmNxbWpsaXdnZXp2ZGU"
    }
}

class VaultTest {
    @Test
    fun enrollingMakesAPasskeyCopyAndALocalOne() {
        val vault = Vault(MemoryStore())
        val passkeys = FakePasskeys()
        val wrapping = runNow { vault.enrollWrappingKey(passkeys) }
        assertEquals(WrappingSource.PRF, wrapping.source)
        val pair = vault.deviceKey(wrapping)
        vault.ensureLocalCopy(wrapping)
        assertEquals(listOf("Y3JlZC0x", "local"), vault.credentialIDs.sorted())
        assertEquals(listOf("Y3JlZC0x"), vault.passkeyCredentialIDs)

        // Reading needs no prompt at all.
        val silent = assertNotNull(vault.silentWrappingKey())
        assertContentEquals(pair.publicKey, vault.deviceKey(silent).publicKey)
        assertContentEquals(pair.publicKey, vault.devicePublic)
    }

    @Test
    fun aDeclineIsRethrownAndAFailureFallsBack() {
        val vault = Vault(MemoryStore())
        val passkeys = FakePasskeys()
        passkeys.cancel = true
        assertFailsWith<PasskeyCancelled> { runNow { vault.enrollWrappingKey(passkeys) } }
        passkeys.cancel = false
        passkeys.fail = true
        assertEquals(WrappingSource.LOCAL, runNow { vault.enrollWrappingKey(passkeys) }.source)
    }

    @Test
    fun prfThatArrivesOnlyOnAssertionCostsOneMorePrompt() {
        val vault = Vault(MemoryStore())
        val passkeys = FakePasskeys()
        passkeys.prfOnlyOnAssert = true
        val wrapping = runNow { vault.enrollWrappingKey(passkeys) }
        assertEquals(WrappingSource.PRF, wrapping.source)
        assertEquals(listOf(listOf("Y3JlZC0x")), passkeys.assertions)
    }

    @Test
    fun theLastCopyCannotBeRemoved() {
        val vault = Vault(MemoryStore())
        vault.deviceKey(vault.localWrappingKey())
        assertFailsWith<Vault.VaultError> { vault.removeCredential(Vault.LOCAL_CREDENTIAL_ID) }
    }

    @Test
    fun stepUpNeverClaimsACeremonyThatDidNotHappen() {
        val vault = Vault(MemoryStore())
        val passkeys = FakePasskeys()
        // Only a local copy: any passkey for FTW is asked, never none.
        vault.deviceKey(vault.localWrappingKey())
        assertEquals(StepUpOutcome.DONE, runNow { vault.stepUp(passkeys) })
        assertEquals(emptyList(), passkeys.assertions.last())
        passkeys.fail = true
        assertEquals(StepUpOutcome.UNAVAILABLE, runNow { vault.stepUp(passkeys) })
        assertEquals(StepUpOutcome.NO_PASSKEY_HELP, StepUpOutcome.UNAVAILABLE.help)
        passkeys.fail = false

        val other = Vault(MemoryStore())
        val wrapping = runNow { other.enrollWrappingKey(passkeys) }
        other.deviceKey(wrapping)
        assertEquals(StepUpOutcome.DONE, runNow { other.stepUp(passkeys) })
        passkeys.cancel = true
        assertEquals(StepUpOutcome.DECLINED, runNow { other.stepUp(passkeys) })
        passkeys.cancel = false
        passkeys.fail = true
        assertEquals(StepUpOutcome.UNAVAILABLE, runNow { other.stepUp(passkeys) })
    }

    /**
     * A passkey kept where no PRF comes back, as in Bitwarden, wraps no
     * copy, but the phone keeps its name and asks for it when a change on
     * the box needs the owner.
     */
    @Test
    fun aPasskeyWithNoPRFStillProvesTheOwner() {
        val vault = Vault(MemoryStore())
        val passkeys = FakePasskeys(prf = null, credentialID = "Yml0d2FyZGVu")
        val wrapping = runNow { vault.enrollWrappingKey(passkeys) }
        assertEquals(WrappingSource.LOCAL, wrapping.source)
        vault.deviceKey(wrapping)
        assertTrue(vault.passkeyCredentialIDs.isEmpty())
        assertEquals(listOf("Yml0d2FyZGVu"), vault.witnessCredentialIDs)
        assertEquals(StepUpOutcome.DONE, runNow { vault.stepUp(passkeys) })
        assertEquals(listOf("Yml0d2FyZGVu"), passkeys.assertions.last())
        vault.reset()
        assertTrue(vault.witnessCredentialIDs.isEmpty())
    }

    /**
     * A phone paired again that knows no passkey makes one: its PRF wraps
     * a copy, or with none the phone keeps its name. One that knows a
     * passkey asks nothing new, and a decline leaves pairing as it was.
     */
    @Test
    fun pairingAgainMakesTheMissingPasskey() {
        val local = Vault(MemoryStore())
        val key = local.localWrappingKey()
        local.deviceKey(key)
        val withPRF = FakePasskeys()
        runNow { local.addPasskey(withPRF, key) }
        assertEquals(listOf("Y3JlZC0x"), local.passkeyCredentialIDs)
        runNow { local.addPasskey(withPRF, key) }
        assertEquals(1, withPRF.registrations)

        val bare = Vault(MemoryStore())
        val bareKey = bare.localWrappingKey()
        bare.deviceKey(bareKey)
        val declined = FakePasskeys(prf = null)
        declined.cancel = true
        runNow { bare.addPasskey(declined, bareKey) }
        assertTrue(bare.knownPasskeys.isEmpty())
        val noPRF = FakePasskeys(prf = null, credentialID = "Yml0d2FyZGVu")
        runNow { bare.addPasskey(noPRF, bareKey) }
        assertEquals(listOf("Yml0d2FyZGVu"), bare.witnessCredentialIDs)
        assertTrue(bare.passkeyCredentialIDs.isEmpty())
    }

    /** Not in Swift: a decline while unlocking stays a decline, and with no passkey the local copy answers. */
    @Test
    fun unlockingKeepsADeclineAndFallsBackToTheLocalCopy() {
        val vault = Vault(MemoryStore())
        val passkeys = FakePasskeys()
        val wrapping = runNow { vault.enrollWrappingKey(passkeys) }
        val pair = vault.deviceKey(wrapping)
        passkeys.cancel = true
        assertFailsWith<PasskeyCancelled> { runNow { vault.unlockWrappingKey(passkeys) } }
        // Only the passkey copy: a failing platform leaves the vault locked.
        passkeys.cancel = false
        passkeys.fail = true
        assertEquals("E_VAULT_LOCKED", assertFailsWith<Vault.VaultError> { runNow { vault.unlockWrappingKey(passkeys) } }.code)
        vault.ensureLocalCopy(wrapping)
        val local = runNow { vault.unlockWrappingKey(passkeys) }
        assertEquals(WrappingSource.LOCAL, local.source)
        assertContentEquals(pair.publicKey, vault.deviceKey(local).publicKey)
    }
}

/** Not in Swift, which tests pairing through its shell: the order Pairing promises. */
class PairingTest {
    @Test
    fun aV2CodeFailsBeforeAnyPrompt() {
        val store = MemoryStore()
        val passkeys = FakePasskeys()
        val pairing = Pairing(Vault(store), SiteList(store), passkeys) { 1_000L }
        val v2 = Enrollment(ByteArray(32) { 1 }, ByteArray(16) { 2 }, "", ByteArray(32) { 3 }).url()
        val e = assertFailsWith<EnrollmentError> { runNow { pairing.pair(v2) } }
        assertEquals("E_QR_HOME", e.code)
        assertEquals(0, passkeys.registrations)
        assertTrue(SiteList(store).all().isEmpty())
        val bad = assertFailsWith<EnrollmentError> { runNow { pairing.pair("not a code") } }
        assertEquals("E_QR_NOT_FTW", bad.code)
        assertEquals(0, passkeys.registrations)
    }

    @Test
    fun aV3CodeStoresTheHomePinnedToItsBox() {
        val store = MemoryStore()
        val passkeys = FakePasskeys()
        val vault = Vault(store)
        val pairing = Pairing(vault, SiteList(store), passkeys) { 1_792_000_000_000L }
        val site = runNow { pairing.pair(EnrollmentTest.V3) }
        val e = Enrollment.parseScanned(EnrollmentTest.V3)
        assertEquals(SiteList.siteID(e.boxStaticPublic), site.siteId)
        assertEquals("Home", site.label)
        assertContentEquals(e.boxStaticPublic, site.boxStaticKey)
        assertEquals("10.0.0.2:8080", site.lanHint)
        assertEquals("fjzyr67buzpyncqmjliwgezvde", site.cloudHome)
        assertEquals(1_792_000_000_000L, site.addedAtMs)
        assertEquals(site, SiteList(store).current())
        assertEquals(1, passkeys.registrations)
        // The local copy is made, so the next start never prompts.
        assertNotNull(vault.silentWrappingKey())

        // Pairing again asks the passkey that is there, and keeps the label.
        SiteList(store).update(site.siteId) { it.copy(label = "Stugan") }
        val again = runNow { pairing.pair(EnrollmentTest.V3) }
        assertEquals("Stugan", again.label)
        assertEquals(1, passkeys.registrations)
        assertEquals(listOf(listOf("Y3JlZC0x")), passkeys.assertions)
        assertEquals(1, SiteList(store).all().size)
    }

    @Test
    fun pairingAgainWithNoPasskeyKnownMakesOne() {
        val store = MemoryStore()
        val vault = Vault(store)
        // First paired where no passkey could be made: the local key alone.
        runNow { Pairing(vault, SiteList(store), null) { 1_000L }.pair(EnrollmentTest.V3) }
        assertTrue(vault.knownPasskeys.isEmpty())

        val passkeys = FakePasskeys(prf = null, credentialID = "Yml0d2FyZGVu")
        runNow { Pairing(vault, SiteList(store), passkeys) { 2_000L }.pair(EnrollmentTest.V3) }
        assertEquals(1, passkeys.registrations)
        assertEquals(listOf("Yml0d2FyZGVu"), vault.knownPasskeys)
        assertEquals(StepUpOutcome.DONE, runNow { vault.stepUp(passkeys) })
    }

    @Test
    fun theFakeNeverSuspends() {
        // Guards runNow: a block that finishes at once returns its value.
        assertEquals(3, runNow { 3 })
        try {
            runNow<Unit> { throw IllegalStateException("thrown") }
            fail("runNow swallowed an exception")
        } catch (e: IllegalStateException) {
            assertEquals("thrown", e.message)
        }
    }
}
