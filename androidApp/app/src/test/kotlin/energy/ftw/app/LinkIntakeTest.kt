package energy.ftw.app

import android.content.Intent
import energy.ftw.kit.access.OfferLink
import energy.ftw.kit.carrier.WebSocketFactory
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.Enrollment
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SiteList
import energy.ftw.kit.support.LiveScheduler
import energy.ftw.shared.Words
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Android's own: how a link that opens the app becomes an offer
 * (`offerLink`), as the iPhone's `onOpenURL` hands it to `AppModel.offer`.
 */
class LinkIntakeTest {
    private fun app(): AppModel {
        val scope = CoroutineScope(Job())
        return AppModel(
            store = MemoryStore(), files = null, passkeys = null, scope = scope, scheduler = LiveScheduler(scope),
            build = "test", ua = "test", makeSocket = WebSocketFactory { _, _ -> error("no socket in this test") },
        )
    }

    private fun link(fill: Int): String = Enrollment(ByteArray(32) { fill.toByte() }, ByteArray(16) { 1 }, "", ByteArray(32) { 9 }, home = "abcdefghijklmnopqrstuvwx23").url()

    @Test
    fun aPairingLinkIsOfferedNotTrusted() {
        val app = app()
        val url = link(7)
        offerLink(app, Intent.ACTION_VIEW, url)
        assertEquals(url, app.offeredLink)
        assertTrue(app.needsPairing)
        assertNull(app.home)
        assertNotNull(PairModel(app, MemoryDefaults()).offeredFingerprint)
    }

    /** A second link while the app runs replaces the first, and the screen shows the new box. */
    @Test
    fun aNewIntentWhileRunningOffersTheNewLink() {
        val app = app()
        val first = link(7)
        val second = link(8)
        offerLink(app, Intent.ACTION_VIEW, first)
        offerLink(app, Intent.ACTION_VIEW, second)
        assertEquals(second, app.offeredLink)
        val box = SiteList.fingerprint(Enrollment.parseScanned(second).boxStaticPublic)
        assertEquals(box, PairModel(app, MemoryDefaults()).offeredFingerprint)
    }

    @Test
    fun aMalformedLinkSaysSo() {
        AppWords.withLanguage(Words.Language.EN) {
            val app = app()
            offerLink(app, Intent.ACTION_VIEW, "https://app.ftw.energy/p#v3.not-a-code")
            val pair = PairModel(app, MemoryDefaults())
            assertNull(pair.offeredFingerprint)
            assertEquals(NodeWords.text("That link is not an FTW pairing code."), pair.message)
        }
    }

    /** The start that is already open lets a broken link go and says so; a whole one it leaves to be asked about. */
    @Test
    fun theOpenStartLetsABrokenLinkGo() {
        AppWords.withLanguage(Words.Language.EN) {
            val app = app()
            val start = PairModel(app, MemoryDefaults())
            start.scan()
            offerLink(app, Intent.ACTION_VIEW, "https://app.ftw.energy/p#v3.not-a-code")
            start.letGoOfBrokenLink()
            assertNull(app.offeredLink)
            assertEquals(PairModel.Stage.INTRO, start.stage)
            assertEquals(NodeWords.text("That link is not an FTW pairing code."), start.message)
            val whole = link(7)
            offerLink(app, Intent.ACTION_VIEW, whole)
            start.letGoOfBrokenLink()
            assertEquals(whole, app.offeredLink)
        }
    }

    /** An assistant's consent link goes to its own notice, never to pairing. */
    @Test
    fun anAssistantsLinkIsNotAPairing() {
        val app = app()
        val url = "https://app.ftw.energy/a#r1.b2ZmZXI"
        offerLink(app, Intent.ACTION_VIEW, url)
        assertEquals(OfferLink.parse(url), app.accessLink)
        assertNull(app.offeredLink)
    }

    /** The icon's launch, a missing link and a link reopened from the recent screens offer nothing. */
    @Test
    fun onlyAnOpenedLinkCounts() {
        val app = app()
        offerLink(app, Intent.ACTION_MAIN, link(7))
        offerLink(app, Intent.ACTION_VIEW, null)
        offerLink(app, Intent.ACTION_VIEW, link(7), fromHistory = true)
        assertNull(app.offeredLink)
        assertNull(app.accessLink)
    }
}
