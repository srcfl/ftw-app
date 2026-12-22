@file:OptIn(DebugBuildOnly::class)

package energy.ftw.kit.state

import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.nearby.NearbyFinder
import energy.ftw.kit.nearby.NearbyFinderTests
import energy.ftw.kit.nearby.NearbySighting
import energy.ftw.kit.nearby.NearbyTrouble
import energy.ftw.kit.nearby.NearbyWire
import energy.ftw.kit.nearby.NetworkTrouble
import energy.ftw.kit.nearby.Patience
import energy.ftw.kit.nearby.ScriptedRadio
import energy.ftw.kit.nearby.WifiShare
import energy.ftw.kit.nearby.help
import energy.ftw.kit.nearby.sleep
import energy.ftw.shared.nearby.NearbyNetwork
import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.FakePasskeys
import energy.ftw.kit.HttpSend
import energy.ftw.kit.access.ApprovalKeyring
import energy.ftw.kit.access.ApprovalUnlock
import energy.ftw.kit.access.OfferKeys
import energy.ftw.kit.access.OfferLink
import energy.ftw.kit.access.OfferLookup
import energy.ftw.kit.carrier.FakeCloudService
import energy.ftw.kit.carrier.FakeTunnelBox
import energy.ftw.kit.carrier.WebSocketFactory
import energy.ftw.kit.carrier.holdsKey
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Explanation
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.identity.Enrollment
import energy.ftw.kit.identity.LocalPairing
import energy.ftw.kit.identity.LocalPairingError
import energy.ftw.kit.identity.LocalPairingException
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.store.StoredSite
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.support.Scheduler
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.randomBytes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The twin of AppModelTests.swift. Left out, each with what it needs:
// `demoStatisticsUsesTheRealSettingsRoutesWithoutSendingReports`
// (CloudConsent, A7); `theDemoLeavesNothingForWidgets` and
// `widgetsGetThePricesAndTheCar` (the widgets' records, A9). Lines left
// out of a ported test are marked where they stood.

/** A socket factory for a test that dials nothing: the demo has no socket. */
internal val noSockets: WebSocketFactory = WebSocketFactory { _, _ -> error("this test dials no socket") }

/** Waits up to 0.4 s for a write made off this thread, as the iPhone's tests wait for theirs. */
internal fun landed(done: () -> Boolean) {
    repeat(200) {
        if (done()) return
        Thread.sleep(2)
    }
}

class DemoHomeTests {
    private class Demo(val app: AppModel, val home: HomeModels, val scheduler: ManualScheduler)

    /**
     * The demo: every screen's model against the simulated box, with no
     * passkey, no relay and nothing written.
     */
    private fun TestScope.demo(): Demo {
        val scheduler = ManualScheduler()
        val app = AppModel(
            MemoryStore(), files = null, passkeys = null, scope = backgroundScope, scheduler = scheduler,
            build = "test", ua = "test", makeSocket = noSockets, demo = { SimulatedBox.loopback(it) },
        )
        app.startDemo()
        val home = checkNotNull(app.home)
        run(scheduler, 1_000.0)
        return Demo(app, home, scheduler)
    }

    private fun TestScope.run(s: ManualScheduler, ms: Double, step: Double = 50.0) {
        var left = ms
        while (left > 0) {
            runCurrent()
            s.advance(min(step, left))
            left -= step
        }
        runCurrent()
    }

    @Test
    fun theDemoStreamsAndSaysItIsLive() = runTest {
        val d = demo()
        assertTrue(d.app.isDemo)
        assertEquals(SessionPhase.STREAMING, d.home.site.session.phase)
        run(d.scheduler, 2_000.0)
        assertEquals(CarrierKind.RELAY, d.home.site.carrier)
        assertTrue(d.home.site.isLive)
        assertNotEquals(Explanation.Situation.NO_DATA, d.home.site.explanation.situation)
        assertTrue(d.home.nodes.live.points(Contract.FID.GRID_W, sinceMs = 0.0).size >= 2)
    }

    @Test
    fun pricesAndSavingsFill() = runTest {
        val d = demo()
        d.home.prices.activate()
        d.home.savings.activate()
        run(d.scheduler, 3_000.0)
        assertEquals("SEK", d.home.prices.prices?.currency)
        assertEquals(true, d.home.savings.week?.value?.totals?.priced)
    }

    @Test
    fun leavingTheDemoTouchesNoSavedHome() = runTest {
        val d = demo()
        d.app.exitDemo()
        assertNull(d.app.home)
        assertFalse(d.app.isDemo)
    }

    /** A build without `:demo` has no simulated home to open. */
    @Test
    fun noDemoWithoutTheDemoModule() = runTest {
        val app = AppModel(
            MemoryStore(), files = null, passkeys = null, scope = backgroundScope, scheduler = ManualScheduler(),
            build = "test", ua = "test", makeSocket = noSockets,
        )
        assertFalse(app.canDemo)
        app.startDemo()
        assertNull(app.home)
        assertFalse(app.isDemo)
    }
}

class ShellTests {
    /**
     * A phone and a home behind FTW Cloud: the simulated box behind the
     * tunnel, its QR, and the sealed files and store a launch reads. The
     * iPhone's World also holds the widgets' files and counts their wakes
     * (A9).
     */
    class World(private val test: TestScope) {
        val scheduler = ManualScheduler()
        val store = MemoryStore()
        val files = SealedFiles(createTempDirectory("ftw-test-").toFile(), store)
        val box = SimulatedBox(scheduler)
        val endpoint = FakeTunnelBox(box)
        val cloud = FakeCloudService(scheduler)
        val code: ByteArray = randomBytes(16)
        val passkeys = FakePasskeys()
        /** Where pairing records the FTW Cloud terms as accepted. */
        val defaults = MemoryDefaults()

        init {
            box.moreCaps = listOf(Contract.CAP_CLOUD_TUN)
            endpoint.code = code
            cloud.tunBox = endpoint
            cloud.pending += CloudWire.pairingHash(HOME, code)
        }

        fun app(clock: Scheduler = scheduler): AppModel = AppModel(
            store, files, passkeys, test.backgroundScope, clock, build = "test", ua = "test",
            cloudEndpoint = cloud.endpoint, makeSocket = sockets,
        )

        /** FTW Cloud's roster lists each phone the box has paired. */
        val sockets: WebSocketFactory = WebSocketFactory { url, events ->
            cloud.roster = cloud.roster + endpoint.paired.filter { !cloud.roster.holdsKey(it) }
            cloud.factory.open(url, events)
        }

        val pairingURL: String
            get() = Enrollment(endpoint.staticKey.publicKey, code, "", randomBytes(32), home = HOME).url()

        fun run(ms: Double, step: Double = 20.0) {
            var left = ms
            while (left > 0) {
                test.runCurrent()
                scheduler.advance(min(step, left))
                left -= step
            }
            test.runCurrent()
        }

        /** Pairs [app] with this home's QR, as the pairing screen does. */
        fun pair(app: AppModel, url: String = pairingURL) {
            val pair = PairModel(app, defaults)
            val t = test.task { pair.pair(url) }
            run(500.0)
            t.value
        }

        companion object {
            const val HOME: String = "abcdefghijklmnopqrstuvwx23"
        }
    }

    @Test
    fun pairStreamCloseAndReopenFromCache() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        assertNull(app.home)

        world.pair(app)
        val site = assertNotNull(app.site)
        assertEquals(SessionPhase.STREAMING, site.session.phase)
        assertEquals(CarrierKind.TUNNEL, site.carrier)
        assertEquals(1, world.passkeys.registrations)

        // Long enough for the snapshot to be written.
        world.run(SiteModel.SNAPSHOT_INTERVAL_MS + 500, step = 250.0)
        site.persistNow()
        val id = checkNotNull(site.siteId)
        landed { world.files.read("snapshot-$id") != null }

        // A cold start paints the cache before any socket opens, and never
        // asks for a passkey to read.
        val again = world.app()
        again.launch()
        val cold = assertNotNull(again.site)
        assertEquals(CarrierKind.CACHE, cold.carrier)
        assertNotNull(cold.session.fields[Contract.FID.GRID_W])
        assertEquals(SourceState.STALE, cold.srcState)
        assertNotNull(cold.ageMs)
        world.run(500.0)
        assertEquals(SessionPhase.STREAMING, cold.session.phase)
        assertEquals(CarrierKind.TUNNEL, cold.carrier)
        assertTrue(world.passkeys.assertions.isEmpty())
    }

    /**
     * Pairing accepts the FTW Cloud terms, as the pairing screen says
     * under its buttons (iPhone pull request 220): the terms do not ask
     * again for the home that was just paired. Android's own test of
     * Swift's `PairModel.pair`.
     */
    @Test
    fun pairingAcceptsTheCloudTerms() = runTest {
        val world = World(this)
        val app = world.app()
        val consent = CloudConsent(world.defaults)
        world.pair(app)
        val site = assertNotNull(app.site)
        assertFalse(consent.shouldAsk(site))
        assertFalse(CloudConsent(world.defaults).shouldAsk(site))
    }

    /** A phone with no box says what FTW runs on; one with a box does not. */
    @Test
    fun aPhoneWithNoBoxIsToldWhereToStart() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val pair = PairModel(app, MemoryDefaults())
        assertTrue(pair.noBoxYet)
        app.recovering = true
        assertFalse(pair.noBoxYet)
        app.recovering = false
        val url = world.pairingURL
        pair.start(backgroundScope) { pair(url) }
        world.run(1_000.0)
        assertNotNull(app.home)
        assertFalse(PairModel(app, MemoryDefaults()).noBoxYet)
    }

    /**
     * Cancel while the passkey sheet is up ends the pairing: nothing is
     * kept and no home opens when the sheet would have answered. The
     * iPhone's Cancel does not reach its pairing `Task`.
     */
    @Test
    fun cancelStopsAPairingInFlight() = runTest {
        val world = World(this)
        val gate = CompletableDeferred<Unit>()
        world.passkeys.gate = gate
        val app = world.app()
        app.launch()
        val pair = PairModel(app, MemoryDefaults())
        val url = world.pairingURL
        pair.start(backgroundScope) { pair(url) }
        world.run(100.0)
        assertEquals(PairModel.Stage.PAIRING, pair.stage)
        assertEquals(1, world.passkeys.registrations)
        pair.cancel()
        gate.complete(Unit)
        world.run(1_000.0)
        assertEquals(PairModel.Stage.INTRO, pair.stage)
        assertNull(app.home)
        assertTrue(app.sites.all().isEmpty())
    }

    /**
     * A second start ends the first, so a pairing never runs twice: the
     * one passkey sheet that answers pairs once.
     */
    @Test
    fun aPairingStartedAgainRunsOnce() = runTest {
        val world = World(this)
        val gate = CompletableDeferred<Unit>()
        world.passkeys.gate = gate
        val app = world.app()
        app.launch()
        val pair = PairModel(app, MemoryDefaults())
        val url = world.pairingURL
        val first = pair.start(backgroundScope) { pair(url) }
        world.run(100.0)
        pair.start(backgroundScope) { pair(url) }
        world.run(100.0)
        assertTrue(first.isCancelled)
        gate.complete(Unit)
        world.run(1_000.0)
        assertEquals(2, world.passkeys.registrations)
        assertEquals(1, app.sites.all().size)
        assertNotNull(app.home)
    }

    /**
     * Android's own: a rotation keeps the step, the address and the code,
     * never the house password; a pairing under way starts over from the
     * intro, since its work ended with the screen.
     */
    @Test
    fun aRotationKeepsWhatWasTyped() = runTest {
        val app = World(this).app()
        val before = PairModel(app, MemoryDefaults())
        before.enterCode()
        before.boxAddress = "10.0.2.2:8080"
        before.code = "S2YE-9JGQ"
        before.password = "secret"
        val saved = before.saved()
        assertFalse(saved.any { it.contains("secret") })
        val after = PairModel(app, MemoryDefaults()).apply { restore(saved) }
        assertEquals(PairModel.Stage.ENTERING_CODE, after.stage)
        assertEquals("10.0.2.2:8080", after.boxAddress)
        assertEquals("S2YE-9JGQ", after.code)
        assertEquals("", after.password)
        before.stage = PairModel.Stage.PAIRING
        assertEquals(PairModel.Stage.INTRO, PairModel(app, MemoryDefaults()).apply { restore(before.saved()) }.stage)
        // Something that is not a saved screen changes nothing.
        assertEquals(PairModel.Stage.INTRO, PairModel(app, MemoryDefaults()).apply { restore(listOf("nonsense")) }.stage)
    }

    /**
     * Pair a home, from Settings: the same start as a phone with no home
     * has, where Discover looks, and Back leads to the home that is open. A
     * link to that very home is asked about there, not let go.
     */
    @Test
    fun pairingOneMoreHomeHasTheSameStartAndAWayBack() = runTest {
        val world = World(this)
        val app = world.app()
        val url = world.pairingURL
        world.pair(app, url)
        assertFalse(app.needsPairing)

        app.pairingAnother = true
        assertTrue(app.needsPairing)
        val pair = PairModel(app, MemoryDefaults())
        assertTrue(pair.noBoxYet)
        assertFalse(pair.canDemo)
        assertEquals(PairModel.Chapter.Start, pair.chapter)
        assertEquals(PairModel.Back.HOME, pair.back)
        pair.scan()
        assertEquals(PairModel.Back.START, pair.back)
        pair.goBack()
        assertEquals(PairModel.Back.HOME, pair.back)
        pair.goBack()
        assertFalse(app.pairingAnother)
        assertFalse(app.needsPairing)
        assertNotNull(app.home)

        app.offer(url)
        assertNull(app.offeredLink)
        app.pairingAnother = true
        app.offer(url)
        assertEquals(url, app.offeredLink)
    }

    /**
     * The start's second way in: the camera, from there the typed code, and
     * Back the same way out. Nothing typed for one try is held for the next.
     */
    @Test
    fun theCameraAndTheCodeLeadBackToTheStart() = runTest {
        val pair = PairModel(World(this).app(), MemoryDefaults())
        assertNull(pair.back)
        assertFalse(pair.byCode)
        pair.scan()
        assertEquals(PairModel.Stage.SCANNING, pair.stage)
        assertTrue(pair.byCode)
        assertEquals(PairModel.Back.START, pair.back)
        pair.enterCode()
        assertEquals(PairModel.Back.SCAN, pair.back)
        pair.code = "S2YE-9JGQ"
        pair.password = "secret"
        pair.goBack()
        assertEquals(PairModel.Stage.SCANNING, pair.stage)
        assertEquals("", pair.password)
        pair.goBack()
        assertEquals(PairModel.Stage.INTRO, pair.stage)
        assertNull(pair.back)
        assertFalse(pair.byCode)
        assertEquals(PairModel.Chapter.Start, pair.chapter)
    }

    /**
     * Back while the box is asked about a code ends that ask: what it
     * answers later changes nothing on the screen.
     */
    @Test
    fun backEndsACodeOnItsWay() = runTest {
        val pair = PairModel(World(this).app(), MemoryDefaults())
        pair.scan()
        pair.enterCode()
        pair.code = "S2YE-9JGQ"
        val gate = CompletableDeferred<Unit>()
        val local = LocalPairing(HttpSend {
            gate.await()
            throw LocalPairingException(LocalPairingError.UNREACHABLE)
        })
        pair.start(backgroundScope) { connectCode(local) }
        testScheduler.runCurrent()
        assertTrue(pair.codeBusy)
        pair.goBack()
        assertFalse(pair.codeBusy)
        gate.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(PairModel.Stage.SCANNING, pair.stage)
        assertNull(pair.message)
    }

    /** A picture without a code says so where the other ways still are. */
    @Test
    fun aPictureWithoutACodeLeavesTheCameraOpen() = runTest {
        val pair = PairModel(World(this).app(), MemoryDefaults())
        pair.scan()
        pair.noCodeFound()
        assertEquals(PairModel.Stage.SCANNING, pair.stage)
        assertEquals(NodeWords.text("There is no FTW pairing code in that picture. Try a closer screenshot of the QR."), pair.message)
        pair.enterCode()
        assertNull(pair.message)
    }

    /**
     * A whole link, or a code copied with its address, says where the box
     * is; a code typed by hand does not.
     */
    @Test
    fun aLinkSaysWhereItsBoxIs() = runTest {
        val world = World(this)
        val pair = PairModel(world.app(), MemoryDefaults())
        for (typed in listOf(world.pairingURL, "  ${world.pairingURL}\n", "http://ftw.local:8080/#S2YE-9JGQ")) {
            pair.code = typed
            assertTrue(pair.codeHasAddress, typed)
        }
        for (typed in listOf("", "S2YE-9JGQ", "s2ye 9jgq", "ftw.local:8080", "https://ftw.energy")) {
            pair.code = typed
            assertFalse(pair.codeHasAddress, typed)
        }
    }

    /**
     * A box newer than this app: the sentence says update the app, and the
     * screen offers Google Play beside it. The offer leaves with the
     * sentence, as the iPhone's App Store button does.
     */
    @Test
    fun aBoxNewerThanTheAppOffersGooglePlay() = runTest {
        AppWords.withLanguage(Language.EN) {
            val world = World(this)
            val pair = PairModel(world.app(), MemoryDefaults())
            val link = Enrollment(ByteArray(32) { 1 }, ByteArray(16) { 2 }, "10.0.0.2:8080", ByteArray(32) { 3 }).url()
            val newer = task { pair.pair(link.replace("#v2.", "#v4.")) }
            world.run(5.0)
            newer.value
            assertEquals(PairModel.Stage.INTRO, pair.stage)
            assertTrue(pair.message!!.contains("newer version of the app"), pair.message)
            assertTrue(pair.appBehind)
            pair.scan()
            assertFalse(pair.appBehind)
            val older = task { pair.pair(link.replace("#v2.", "#v1.")) }
            world.run(5.0)
            older.value
            assertTrue(pair.message!!.contains("box needs a software update"), pair.message)
            assertFalse(pair.appBehind)
        }
    }

    /** A paired, streaming phone on [world]'s clocks, and its home. */
    private fun streaming(world: World): SiteModel {
        val app = world.app()
        world.pair(app)
        world.run(5_000.0, step = 250.0)
        val site = assertNotNull(app.site)
        assertEquals(SourceState.LIVE, site.srcState)
        return site
    }

    /** Asserts the newest reading is dated now, by the wall clock as it reads now. */
    private fun datedNow(world: World, site: SiteModel, label: String) {
        val now = world.scheduler.nowMs
        val at = assertNotNull(site.readingAtMs, label)
        val stamp = assertNotNull(site.readingStampMs, label)
        assertTrue(at <= now && now - at < 2_000, "$label: read ${now - at} ms ago")
        assertTrue(stamp <= now && now - stamp < 2_000, "$label: stamped ${now - stamp} ms ago")
    }

    /**
     * Android's own: the phone's wall clock steps while the stream runs,
     * as the emulator's did when its network came back (11 minutes back,
     * then forward again); its timers do not. The stream stays live and
     * each reading is dated now.
     */
    @Test
    fun aClockThatStepsKeepsTheStreamLive() = runTest {
        val world = World(this)
        val site = streaming(world)
        datedNow(world, site, "before")
        world.scheduler.stepWallClock(-11 * 60_000.0)
        world.run(10_000.0, step = 250.0)
        assertEquals(SourceState.LIVE, site.srcState)
        datedNow(world, site, "after the clock stepped back")
        world.scheduler.stepWallClock(11 * 60_000.0)
        world.run(10_000.0, step = 250.0)
        assertEquals(SourceState.LIVE, site.srcState)
        datedNow(world, site, "after the clock stepped forward")
    }

    /**
     * Never fake live: readings that stop right after the wall clock
     * stepped back go quiet on time. Measured on the wall clock, the last
     * one stayed live for as long as the step.
     */
    @Test
    fun aStreamThatStopsAfterAStepBackGoesQuietOnTime() = runTest {
        val world = World(this)
        val site = streaming(world)
        world.scheduler.stepWallClock(-5 * 60_000.0)
        world.box.send = {}
        world.run(SiteModel.STREAM_QUIET_AFTER_MS - 500, step = 250.0)
        assertEquals(SourceState.LIVE, site.srcState)
        world.run(1_000.0, step = 250.0)
        assertEquals(SourceState.LAGGING, site.srcState)
    }

    /** A wall clock set forward by less than a minute dates the next readings now, not by the old clock. */
    @Test
    fun aSmallStepForwardDatesReadingsNow() = runTest {
        val world = World(this)
        val site = streaming(world)
        world.scheduler.stepWallClock(30_000.0)
        world.run(2_000.0, step = 250.0)
        datedNow(world, site, "after a 30 s step forward")
    }

    /**
     * A reading delivered a minute late keeps the box's time, a minute
     * ago, rather than being read as a clock that was set.
     */
    @Test
    fun aLateReadingKeepsItsTime() = runTest {
        val world = World(this)
        val site = streaming(world)
        val send = assertNotNull(world.box.send)
        val held = mutableListOf<ByteArray>()
        world.box.send = { held += it }
        world.run(65_000.0, step = 1_000.0)
        world.box.send = {}
        // The first frame held: the box took it 65 s ago.
        send(held.first())
        world.run(100.0)
        val stamp = assertNotNull(site.readingStampMs)
        val ago = world.scheduler.nowMs - stamp
        assertTrue(ago in 63_000.0..67_000.0, "stamped $ago ms ago")
    }

    @Test
    fun aLinkToTheSameBoxIsALeftoverNotAnInvitation() = runTest {
        val world = World(this)
        val app = world.app()
        val url = world.pairingURL
        world.pair(app, url)
        app.offer(url)
        assertNull(app.offeredLink)
        val other = Enrollment(Primitives.generateKeyPair().publicKey, randomBytes(16), "", randomBytes(32)).url()
        app.offer(other)
        assertEquals(other, app.offeredLink)
        assertNotNull(PairModel(app, MemoryDefaults()).offeredFingerprint)
        assertFalse(PairModel(app, MemoryDefaults()).offersKnownBox)
        assertEquals(PairModel.Chapter.Offer, PairModel(app, MemoryDefaults()).chapter)
    }

    /**
     * A home that no longer lets this phone in gets a new link from the
     * same box: it is asked about, and not called a different box.
     */
    @Test
    fun aNewLinkFromABoxThatShutThisPhoneOutIsAskedAbout() = runTest {
        val world = World(this)
        val app = world.app()
        val url = world.pairingURL
        world.pair(app, url)
        app.recovering = true
        app.offer(url)
        assertEquals(url, app.offeredLink)
        val pair = PairModel(app, MemoryDefaults())
        assertTrue(pair.offersKnownBox)
        assertEquals(PairModel.Chapter.Offer, pair.chapter)
        // Not now leaves the link, and the phone where it was.
        pair.declineOffer()
        assertNull(app.offeredLink)
        assertFalse(pair.offersKnownBox)
        assertTrue(app.recovering)
    }

    /**
     * The pairing scanner reads an assistant's consent QR as its link: the
     * home this phone opens shows the offer, and nothing pairs. With no
     * home it says to connect the box first.
     */
    @Test
    fun aConsentQRInThePairingScannerOpensTheOffer() = runTest {
        AppWords.withLanguage(Language.EN) {
            val world = World(this)
            val link = "https://app.ftw.energy/a#r1.b2ZmZXI"
            val app = world.app()
            app.launch()
            val first = PairModel(app, MemoryDefaults())
            val scanned = task { first.pair(link) }
            world.run(20.0)
            scanned.value
            assertEquals(PairModel.Stage.INTRO, first.stage)
            assertEquals(NodeWords.text("That is an assistant's QR code. Connect your box first, then scan it with the phone's camera."), first.message)
            assertNull(app.accessLink)
            assertEquals(0, world.passkeys.registrations)

            world.pair(app)
            val siteId = assertNotNull(app.site?.siteId)
            // Another home listed first: the one this phone opens still wins.
            val paired = assertNotNull(app.sites.get(siteId))
            app.sites.put(StoredSite("other", "Cabin", ByteArray(32) { 1 }, null, null, null, addedAtMs = 0, lastSeenAtMs = 0))
            app.sites.put(paired)
            assertEquals("other", app.sites.all().first().siteId)
            // Back on the scanner from the home, as "Scan a new pairing QR" is.
            app.recovering = true
            val again = PairModel(app, MemoryDefaults())
            val offered = task { again.pair(link) }
            world.run(20.0)
            offered.value
            assertEquals(OfferLink.parse(link), app.accessLink)
            assertFalse(app.needsPairing)
            assertEquals(siteId, app.site?.siteId)
            assertEquals(1, world.passkeys.registrations)
        }
    }

    @Test
    fun aConfigureWriteGoesThrough() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        val site = assertNotNull(app.site)
        val body = buildJsonObject {
            put("soc", 0.7)
            put("time_of_day_min_utc", 300)
            put("recurring", true)
            put("days", 0)
            put("surplus_unlock_bat_soc", 0)
        }
        val t = task { site.callBox(ApiMethod.PUT, "/api/loadpoints/garage/schedule", body = body) }
        world.run(300.0)
        t.value
        assertEquals(0.7, world.box.house.schedule?.socFraction)
    }

    /**
     * Closing the passkey sheet at start is not a lost key: the screen says
     * so and offers to try again, instead of sending the person to pair.
     */
    @Test
    fun aCancelledUnlockIsNotALostKey() = runTest {
        AppWords.withLanguage(Language.EN) {
            val world = World(this)
            val app = world.app()
            world.pair(app)
            // A device enrolled before the local copy existed asks once more.
            runCatching { app.vault.removeCredential(Vault.LOCAL_CREDENTIAL_ID) }
            assertNull(app.vault.silentWrappingKey())
            world.passkeys.cancel = true
            val again = world.app()
            again.launch()
            world.run(100.0)
            assertEquals("Unlocking was cancelled. Try again to open your home.", again.connectHelp)
        }
    }

    /**
     * Every help text a connect can show has Swedish. Read from the
     * source, so a new one cannot slip through.
     */
    @Test
    fun everyConnectHelpHasSwedish() {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        val pattern = Regex("""AppWords\.text\("((?:[^"\\]|\\.)*)"\)""")
        var seen = 0
        for (file in listOf("androidApp/kit/src/main/kotlin/energy/ftw/kit/state/AppModel.kt", "androidApp/kit/src/main/kotlin/energy/ftw/kit/identity/Vault.kt")) {
            for (match in pattern.findAll(File(root, file).readText())) {
                val english = match.groupValues[1].replace("\\\"", "\"")
                seen += 1
                assertNotNull(AppWords.sv[english], "no Swedish for \"$english\" in $file")
            }
        }
        assertTrue(seen >= 7)
        assertNotNull(AppWords.sv[Vault.LOCKED_HELP])
        assertNotNull(AppWords.sv[Vault.UNREADABLE_HELP])
        AppWords.withLanguage(Language.SV) {
            assertTrue(AppWords.text(Vault.LOCKED_HELP).startsWith("Enheten kan inte längre"))
        }
    }

    @Test
    fun noKeyIsSaidPlainlyAndNothingRetries() = runTest {
        AppWords.withLanguage(Language.EN) {
            val world = World(this)
            val app = world.app()
            world.pair(app)
            // The identity is gone while the home's row survives.
            app.vault.reset()
            val again = world.app()
            again.launch()
            world.run(100.0)
            assertEquals("This device has no key for that home.", again.connectHelp)
        }
    }

    @Test
    fun signingOutClearsTheKeyTheHomeAndTheCache() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        app.site?.persistNow()
        app.leave()
        assertNull(app.home)
        assertFalse(app.vault.isEnrolled)
        assertTrue(app.sites.all().isEmpty())
        assertTrue(world.store.keys.isEmpty(), "${world.store.keys}")
        // Left out (A9): the widgets lose their records and are told.
    }

    /** New on Android, from AppModel.swift's `leave`: each paired home's approval key goes with it. */
    @Test
    fun signingOutForgetsEachHomesApprovalKey() = runTest {
        val world = World(this)
        val app = world.app()
        val forgotten = mutableListOf<String>()
        app.approvalKeys = object : ApprovalKeyring {
            override suspend fun unlock(home: String, reason: String): ApprovalUnlock = error("not asked")

            override fun forget(home: String) {
                forgotten += home
            }
        }
        world.pair(app)
        val siteId = assertNotNull(app.site?.siteId)
        app.sites.put(assertNotNull(app.sites.get(siteId)).copy(siteId = "cabin"))
        app.leave()
        assertEquals(listOf(siteId, "cabin"), forgotten)
    }

    /**
     * The system freezes a backgrounded app within seconds. The session
     * closes first, freeing one of the relay's four streams, and a new one
     * opens on return without a passkey.
     */
    @Test
    fun theBackgroundClosesTheSessionAndTheForegroundReopensIt() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        val site = assertNotNull(app.site)
        assertEquals(SessionPhase.STREAMING, site.session.phase)

        app.setVisible(false)
        app.suspend()
        world.run(100.0)
        assertFalse(site.core.hasCarrier)
        assertNull(world.cloud.current)
        assertEquals(CarrierKind.NONE, site.carrier)
        // What was on screen stays, dated.
        assertNotNull(site.session.fields[Contract.FID.GRID_W])
        assertFalse(site.isLive)

        app.setVisible(true)
        world.run(1_000.0)
        assertEquals(SessionPhase.STREAMING, site.session.phase)
        assertTrue(site.isLive || site.srcState == SourceState.LIVE)
        assertEquals(2, world.cloud.dialled.size)
        assertTrue(world.passkeys.assertions.isEmpty())
    }

    /**
     * Coming back, the app passes through inactive before active. The dial
     * starts there, so the handshake runs beside the app switch, and a
     * glance at the system's panels keeps the session and its rate.
     */
    @Test
    fun theReturnDialsAtInactive() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        val site = assertNotNull(app.site)

        // A glance from the front: nothing closes, nothing slows.
        app.glance()
        world.run(100.0)
        assertTrue(site.documentVisible)
        assertTrue(site.core.hasCarrier)
        assertEquals(1, world.cloud.dialled.size)

        app.setVisible(false)
        app.suspend()
        world.run(100.0)
        assertFalse(site.core.hasCarrier)

        // Inactive on the way back: the new carrier dials now.
        app.glance()
        world.run(1_000.0)
        assertEquals(2, world.cloud.dialled.size)
        assertEquals(SessionPhase.STREAMING, site.session.phase)
        assertTrue(site.documentVisible)
        app.setVisible(true)
        world.run(100.0)
        assertEquals(2, world.cloud.dialled.size)
    }

    @Test
    fun decliningCloudOnThisPhoneSurvivesRestartWithoutOpeningASocket() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        assertEquals(SessionPhase.STREAMING, app.site?.session?.phase)
        app.pauseCloud()
        val opened = world.cloud.dialled.size
        app.setVisible(true)
        app.networkOnline()
        app.refresh()
        world.run(500.0)
        assertTrue(app.cloudPaused)
        assertEquals(opened, world.cloud.dialled.size)
        val again = world.app()
        again.launch()
        world.run(500.0)
        assertTrue(again.cloudPaused)
        assertEquals(opened, world.cloud.dialled.size)
        assertTrue(again.vault.isEnrolled)
    }

    @Test
    fun pausingOneHomeDoesNotPauseAnotherPairedHome() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        val original = assertNotNull(app.sites.current())
        val other = original.copy(siteId = "other-paired-home", label = "Other")
        app.sites.put(other)
        app.pauseCloud()
        app.open(other.siteId)
        assertFalse(app.cloudPaused)
        assertEquals(true, app.sites.get(original.siteId)?.cloudPaused)
        assertNotEquals(true, app.sites.get(other.siteId)?.cloudPaused)
    }

    /**
     * New on Android, beside `aConsentQRInThePairingScannerOpensTheOffer`,
     * whose scanner hands the link to `offer`: an assistant's consent link
     * opens its own sheet. It is never offered as
     * a pairing, and the home on screen stays.
     */
    @Test
    fun anAssistantsLinkIsAnOfferNotAPairing() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        val siteId = assertNotNull(app.site?.siteId)
        assertNull(app.accessLink)
        val link = "https://app.ftw.energy/a#r1.b2ZmZXI"
        app.offer(link)
        assertEquals(OfferLink.parse(link), app.accessLink)
        assertEquals(OfferLink("r1", "b2ZmZXI"), app.accessLink)
        assertNull(app.offeredLink)
        assertFalse(app.needsPairing)
        assertEquals(siteId, app.site?.siteId)
        // What a flow checks the offer against: the pinned keys, FTW
        // Cloud's lookup, and the home at FTW Cloud this phone keeps.
        assertEquals(OfferKeys.current, app.offerKeys)
        assertEquals(OfferLookup.RELEASE_BASE, app.offerLookup.base)
        assertEquals(World.HOME, app.cloudHome)
    }

    /** New on Android: the sentence a paused FTW Cloud leaves, with its Swedish from CloudWords.swift. */
    @Test
    fun aPausedCloudSaysTheBoxKeepsWorking() = runTest {
        val world = World(this)
        val app = world.app()
        world.pair(app)
        AppWords.withLanguage(Language.SV) { app.pauseCloud() }
        assertEquals("Den här telefonen har slutat använda FTW Cloud. Boxen fungerar vidare lokalt.", app.connectHelp)
        assertTrue(app.cloudPaused)
        app.resumeCloud()
        assertFalse(app.cloudPaused)
        assertNotEquals(true, app.sites.current()?.cloudPaused)
        AppWords.withLanguage(Language.EN) { app.pauseCloud() }
        assertEquals("This phone has stopped using FTW Cloud. Your box keeps working locally.", app.connectHelp)
    }

    // A new box's first setup over Bluetooth: Swift's ShellTests of the same names.

    private fun TestScope.nearbyPair(
        world: World,
        app: AppModel,
        radio: ScriptedRadio,
        joinLook: (suspend () -> Unit)? = {},
        cloudPatienceMs: Double = 75_000.0,
        cloudPause: (suspend () -> Unit)? = {},
        cloudSlowMs: Double = 6_000.0,
    ): PairModel =
        PairModel(
            app, world.defaults, nearby = NearbyFinder(radio, backgroundScope, world.scheduler, joinLook = joinLook),
            cloudPatienceMs = cloudPatienceMs, cloudPause = cloudPause, cloudSlowMs = cloudSlowMs,
            foundMoment = {}, onlineMoment = {}, pairedMoment = {},
        )

    /** The box on show, found. */
    private fun TestScope.show(pair: PairModel, radio: ScriptedRadio) {
        pair.lookNearby()
        radio.send(NearbySighting.Box(NearbyFinderTests.box))
        runCurrent()
        assertEquals(NearbyFinderTests.box, pair.nearby.box)
    }

    @Test
    fun aBoxWithNoNetworkIsSharedWiFiWithoutATapAndSaidConnectedBeforeItGoesOn() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(failure = NearbyTrouble.UNREACHABLE)
        radio.says(NearbyFinderTests.offline(), NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        val found = Patience()
        val online = Patience()
        val pair = PairModel(
            app, world.defaults, nearby = NearbyFinder(radio, backgroundScope, world.scheduler, joinLook = {}),
            foundMoment = found::wait, onlineMoment = online::wait, pairedMoment = {},
        )
        assertEquals(PairModel.Chapter.Start, pair.chapter)
        pair.lookNearby()
        assertEquals(PairModel.Chapter.Looking, pair.chapter)
        radio.send(NearbySighting.Box(NearbyFinderTests.box))
        runCurrent()
        // Before the box has gone on by itself it is found, not stopped: no
        // Connect shows for a frame.
        assertEquals(PairModel.Chapter.Found, pair.chapter)
        val going = task { pair.connectFoundBox() }
        runCurrent()
        // Found, for a moment of its own, with nothing asked of the box yet.
        assertTrue(pair.showingFound)
        assertEquals(PairModel.Chapter.Found, pair.chapter)
        assertEquals(0, radio.reads)
        found.runOut()
        runCurrent()
        // No network: the system is asked to share at once, with no tap of ours.
        assertEquals(1, radio.sharesAsked)
        assertEquals(PairModel.Chapter.Online(PairModel.CameOnline.WIFI), pair.chapter)
        assertFalse(pair.waitsForConnect(NearbyFinderTests.box))
        assertTrue(radio.asked.isEmpty())
        // The moment over, it asks the box for its link.
        online.runOut()
        runCurrent()
        going.value
        assertNull(pair.cameOnline)
        assertEquals(1, radio.asked.size)
        // The box did not answer: it waits for Connect, with the reason said.
        assertEquals(PairModel.Chapter.Waiting, pair.chapter)
        assertNotNull(pair.message)
    }

    /**
     * A share the owner turns down is no fault: nothing is said in an
     * error's voice, the other ways are offered, and the system is not
     * asked again by itself.
     */
    @Test
    fun aShareTurnedDownSaysNothingAndIsNotAskedAgainByItself() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio()
        radio.says(NearbyFinderTests.offline())
        radio.shares(WifiShare.DECLINED, WifiShare.DECLINED)
        val pair = nearbyPair(world, app, radio)
        show(pair, radio)
        pair.connectFoundBox()
        assertEquals(1, radio.sharesAsked)
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertNull(pair.message)
        // The owner's own tap asks again.
        pair.shareWifi()
        assertEquals(2, radio.sharesAsked)
        assertNull(pair.message)
    }

    /**
     * A box that has just got its network cannot reach FTW Cloud for a
     * moment yet. It is asked again, quietly, and no word of it is said.
     */
    @Test
    fun aBoxJustOnlineIsWaitedForAndNothingIsSaid() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(link = world.pairingURL)
        radio.answers(NearbyWire.refusal("offline"), NearbyWire.refusal("offline"))
        val pair = nearbyPair(world, app, radio)
        show(pair, radio)
        val connecting = task { pair.connectFoundBox() }
        world.run(500.0)
        connecting.value
        assertEquals(3, radio.asked.size)
        assertNull(pair.message)
        assertEquals(SessionPhase.STREAMING, app.site?.session?.phase)
    }

    /**
     * A box that still cannot reach FTW Cloud when the patience is out is
     * said to be offline, and Connect asks again.
     */
    @Test
    fun aBoxThatStaysOfflineIsSaidSoAfterTheWait() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(reply = NearbyWire.refusal("offline"))
        val pair = nearbyPair(world, app, radio, cloudPatienceMs = 60.0, cloudPause = { world.scheduler.advance(20.0) })
        show(pair, radio)
        pair.connectFoundBox()
        assertTrue(radio.asked.size >= 2)
        assertEquals(NearbyTrouble.OFFLINE.help, pair.message)
        assertTrue(pair.waitsForConnect(NearbyFinderTests.box))
    }

    /**
     * Waits for what a model does on its own tasks. Swift waits real
     * milliseconds for it; here the world's clock moves until it is done.
     */
    private fun TestScope.until(world: World, done: () -> Boolean) {
        runCurrent()
        var waits = 0
        while (!done() && waits < 3000) {
            world.run(5.0)
            waits += 1
        }
        assertTrue(done())
    }

    /** A box on the network step, the share turned down: the owner chooses. */
    private suspend fun TestScope.choosing(world: World, app: AppModel, radio: ScriptedRadio, joinLook: (suspend () -> Unit)? = {}): PairModel {
        app.launch()
        radio.says(NearbyFinderTests.offline())
        radio.shares(WifiShare.DECLINED)
        val pair = nearbyPair(world, app, radio, joinLook = joinLook)
        show(pair, radio)
        pair.connectFoundBox()
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        return pair
    }

    /**
     * Back leads from the typed network to the choices and from there to
     * the start, where Discover looks afresh. Nothing is under way in
     * either place, so nothing is left running.
     */
    @Test
    fun backLeadsFromTheTypedNetworkToTheChoicesAndThenToTheStart() = runTest {
        val world = World(this)
        val radio = ScriptedRadio()
        val app = world.app()
        val pair = choosing(world, app, radio)
        assertEquals(PairModel.Back.START, pair.back)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        assertEquals(PairModel.Back.CHOICES, pair.back)
        pair.goBack()
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertFalse(pair.typingNetwork)
        // What was typed is there when the form opens again.
        assertEquals("Fjord", pair.wifiName)

        pair.goBack()
        assertEquals(PairModel.Chapter.Start, pair.chapter)
        assertNull(pair.back)
        assertNull(pair.message)
        assertTrue(pair.wifiName.isEmpty())
        assertNull(pair.nearby.box)

        // Discover looks again, and the system is asked to share once more.
        radio.shares(WifiShare.DECLINED)
        pair.lookNearby()
        until(world) { radio.looks >= 2 }
        assertEquals(2, radio.looks)
        radio.send(NearbySighting.Box(NearbyFinderTests.box))
        until(world) { pair.nearby.box != null }
        pair.connectFoundBox()
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertEquals(2, radio.sharesAsked)
    }

    /** Bluetooth that cannot look is no dead end: Back leads to the start. */
    @Test
    fun aLookBluetoothCannotMakeHasAWayBack() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio()
        val pair = PairModel(app, world.defaults, nearby = NearbyFinder(radio, backgroundScope, world.scheduler, patience = Patience()::wait))
        pair.lookNearby()
        // Android's own: Back ends any look, since no system card stands over it; the iPhone has none here.
        assertEquals(PairModel.Back.START, pair.back)
        radio.send(NearbySighting.Unavailable(NearbyTrouble.OFF))
        until(world) { pair.nearby.trouble != null }
        assertEquals(PairModel.Chapter.Looking, pair.chapter)
        assertEquals(PairModel.Back.START, pair.back)
        pair.goBack()
        assertEquals(PairModel.Chapter.Start, pair.chapter)
        assertNull(pair.nearby.trouble)
    }

    /**
     * The name goes without the spaces around it, and the password as it
     * was typed, before a keyboard made a dash and curly quotes of it.
     */
    @Test
    fun theTypedNetworkGoesAsItWasTyped() = runTest {
        val world = World(this)
        val radio = ScriptedRadio(failure = NearbyTrouble.UNREACHABLE)
        val app = world.app()
        val pair = choosing(world, app, radio)
        pair.typingNetwork = true
        assertFalse(pair.canJoinTyped)
        pair.wifiName = "   "
        assertFalse(pair.canJoinTyped)
        pair.wifiName = "  Fjord "
        pair.wifiPassword = "it’s—“ok”"
        assertTrue(pair.canJoinTyped)
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        pair.joinTypedNetwork()
        assertEquals(listOf(NearbyNetwork.bytes(name = "Fjord", password = "it's--\"ok\"").toList()), radio.networks.map { it.toList() })
        assertEquals("Fjord", pair.wifiName)
    }

    /**
     * A password Wi-Fi cannot have never leaves the phone, and the
     * sentence says which rule it broke; the cursor goes to it.
     */
    @Test
    fun aPasswordWiFiCannotHaveSaysWhy() = runTest {
        val world = World(this)
        val radio = ScriptedRadio()
        val app = world.app()
        val pair = choosing(world, app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "kort"
        pair.joinTypedNetwork()
        assertEquals(NodeWords.text("A Wi-Fi password is 8 to 63 characters."), pair.message)
        assertEquals(PairModel.NetworkField.PASSWORD, pair.faultyField)
        pair.wifiPassword = "lösenord123"
        pair.joinTypedNetwork()
        assertEquals(NodeWords.text("A Wi-Fi password has only plain letters, digits and signs: no å, ä, ö or emoji."), pair.message)
        assertEquals(PairModel.NetworkField.PASSWORD, pair.faultyField)
        assertEquals("lösenord123", pair.wifiPassword)
        assertTrue(radio.networks.isEmpty())
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        // A password the network refuses: the cursor goes to it, and it is
        // kept to be mended.
        pair.wifiPassword = "a wrong one"
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.offline("password"))
        pair.joinTypedNetwork()
        assertEquals(NetworkTrouble.PASSWORD.help, pair.message)
        assertEquals(PairModel.NetworkField.PASSWORD, pair.faultyField)
        assertEquals("a wrong one", pair.wifiPassword)
        assertEquals("Fjord", pair.wifiName)
        assertFalse(pair.offersHidden)
    }

    /**
     * A name the box cannot see is tried once more with its apostrophe the
     * other way: the two look alike and the keyboard types only one.
     */
    @Test
    fun aNameTheBoxCannotSeeIsTriedWithItsApostropheTheOtherWay() = runTest {
        val world = World(this)
        val radio = ScriptedRadio(failure = NearbyTrouble.UNREACHABLE)
        val app = world.app()
        val pair = choosing(world, app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Anna's"
        pair.wifiPassword = "correct horse"
        radio.says(
            NearbyFinderTests.offline("joining"), NearbyFinderTests.offline("notfound"),
            NearbyFinderTests.offline("joining"), NearbyFinderTests.online,
        )
        pair.joinTypedNetwork()
        assertEquals(
            listOf(
                NearbyNetwork.bytes(name = "Anna's", password = "correct horse").toList(),
                NearbyNetwork.bytes(name = "Anna’s", password = "correct horse").toList(),
            ),
            radio.networks.map { it.toList() },
        )
        // The name that joined is the one on the screen.
        assertEquals("Anna’s", pair.wifiName)
    }

    /**
     * A network the box cannot see may be one that does not say its name:
     * the screen offers to try it as one, and the box then asks for it.
     */
    @Test
    fun aNetworkTheBoxCannotSeeIsOfferedAsAHiddenOne() = runTest {
        val world = World(this)
        val radio = ScriptedRadio(failure = NearbyTrouble.UNREACHABLE)
        val app = world.app()
        val pair = choosing(world, app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct horse"
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.offline("notfound"))
        pair.joinTypedNetwork()
        assertEquals(NetworkTrouble.NOT_FOUND.help, pair.message)
        assertTrue(pair.offersHidden)
        assertNull(pair.faultyField)
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        pair.joinTypedNetwork(hidden = true)
        assertEquals(
            NearbyNetwork.bytes(name = "Fjord", password = "correct horse", hidden = true).toList(),
            radio.networks.lastOrNull()?.toList(),
        )
        assertFalse(pair.offersHidden)
        assertEquals(2, radio.networks.size)
    }

    /**
     * The Bluetooth link drops while the owner types and comes back: the
     * form is there again with what was typed, and the system is not asked
     * to share a second time by itself.
     */
    @Test
    fun whatWasTypedSurvivesALinkThatDropsAndComesBack() = runTest {
        val world = World(this)
        val radio = ScriptedRadio()
        val app = world.app()
        val pair = choosing(world, app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct ho"
        radio.send(NearbySighting.Gone(NearbyFinderTests.box.id))
        radio.send(NearbySighting.Chosen)
        until(world) { pair.nearby.box == null && pair.nearby.reaching }
        assertEquals(PairModel.Chapter.Looking, pair.chapter)
        assertTrue(pair.nearby.reaching)
        radio.send(NearbySighting.Box(NearbyFinderTests.box))
        until(world) { pair.nearby.box != null }
        pair.connectFoundBox()
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertTrue(pair.typingNetwork)
        assertEquals("Fjord", pair.wifiName)
        assertEquals("correct ho", pair.wifiPassword)
        assertEquals(1, radio.sharesAsked)
        assertNull(pair.message)
    }

    /**
     * The owner stops waiting while the box joins: the network step is
     * back with what was typed and nothing said.
     */
    @Test
    fun stoppingAJoinLeavesTheFormAsItWas() = runTest {
        val world = World(this)
        val radio = ScriptedRadio()
        val app = world.app()
        val pair = choosing(world, app, radio, joinLook = { world.scheduler.sleep(15.0) })
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct horse"
        radio.says(NearbyFinderTests.offline("joining"))
        val joining = task { pair.joinTypedNetwork() }
        until(world) { pair.chapter == PairModel.Chapter.Joining(cable = false) }
        assertNull(pair.back)
        pair.stopWaiting()
        world.run(100.0)
        joining.value
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertNull(pair.message)
        assertTrue(pair.typingNetwork)
        assertEquals("correct horse", pair.wifiPassword)
        // The box went on and is online: the next way in sees it at once.
        radio.says(NearbyFinderTests.offline("joined"), NearbyFinderTests.online)
        val cable = task { pair.useCable() }
        until(world) { pair.cameOnline != null || pair.message != null }
        world.run(100.0)
        cable.value
        assertNull(pair.nearby.networkTrouble)
    }

    /**
     * A box that says for a while that it cannot reach FTW Cloud is said
     * to be waited for, in no error's voice, and the owner may stop. The
     * try that was stopped says nothing when it ends. Another network is
     * offered, and the box is given one as a box with none is.
     */
    @Test
    fun aBoxWaitedForIsSaidSoAndTheOwnerMayStopAndChooseAnotherNetwork() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(reply = NearbyWire.refusal("offline"))
        radio.shares(WifiShare.DECLINED)
        val pair = nearbyPair(
            world, app, radio, cloudPatienceMs = 30_000.0, cloudPause = { world.scheduler.sleep(10.0) }, cloudSlowMs = 40.0,
        )
        show(pair, radio)
        val connecting = task { pair.connectFoundBox() }
        until(world) { pair.reachingCloud }
        assertTrue(pair.reachingCloud)
        assertEquals(PairModel.Chapter.Securing, pair.chapter)
        assertNull(pair.message)
        assertNull(pair.back)

        pair.stopSecuring()
        assertEquals(PairModel.Chapter.Waiting, pair.chapter)
        assertFalse(pair.reachingCloud)
        assertTrue(pair.cloudUnreachable)
        assertEquals(PairModel.Back.START, pair.back)
        world.run(100.0)
        connecting.value
        assertNull(pair.message)
        assertEquals(PairModel.Chapter.Waiting, pair.chapter)

        val asked = radio.asked.size
        pair.chooseAnotherNetwork()
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertFalse(pair.cloudUnreachable)
        // The box is online on the old network until it says it is joining.
        val onOld = NearbyWire.Info(name = "FTW-7K2P", state = "new", online = true, wifi = "joined")
        val switching = NearbyWire.Info(name = "FTW-7K2P", state = "new", online = true, wifi = "joining")
        radio.says(switching, switching, onOld)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct horse"
        val joining = task { pair.joinTypedNetwork() }
        until(world) { radio.asked.size > asked }
        // Online on the new network: the box is asked for its link again.
        assertEquals(1, radio.networks.size)
        assertTrue(radio.asked.size > asked)
        pair.stopSecuring()
        world.run(100.0)
        joining.value
    }

    /**
     * A box that still cannot reach FTW Cloud when the patience is out:
     * the sentence, Connect, and another network on offer.
     */
    @Test
    fun aBoxThatStaysOfflineIsOfferedAnotherNetwork() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(reply = NearbyWire.refusal("offline"))
        val pair = nearbyPair(world, app, radio, cloudPatienceMs = 60.0, cloudPause = { world.scheduler.advance(20.0) })
        show(pair, radio)
        pair.connectFoundBox()
        assertEquals(NearbyTrouble.OFFLINE.help, pair.message)
        assertTrue(pair.cloudUnreachable)
        assertEquals(PairModel.Chapter.Waiting, pair.chapter)
        // A box that did not answer at all is not on a network that leads
        // nowhere: no other network is offered.
        val quiet = ScriptedRadio(failure = NearbyTrouble.UNREACHABLE)
        val other = nearbyPair(world, app, quiet)
        show(other, quiet)
        other.connectFoundBox()
        assertEquals(NearbyTrouble.UNREACHABLE.help, other.message)
        assertFalse(other.cloudUnreachable)
    }

    /**
     * A passkey sheet the owner dismissed is no fault: the box waits, with
     * nothing said, and Connect asks for the passkey again.
     */
    @Test
    fun aPasskeySheetDismissedLeavesTheBoxWaitingAndConnectAsksAgain() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(link = world.pairingURL)
        val pair = nearbyPair(world, app, radio)
        world.passkeys.cancel = true
        show(pair, radio)
        val first = task { pair.connectFoundBox() }
        world.run(200.0)
        first.value
        assertEquals(PairModel.Chapter.Waiting, pair.chapter)
        assertNull(pair.message)
        assertFalse(pair.cloudUnreachable)
        assertNull(app.site)

        world.passkeys.cancel = false
        val second = task { pair.connectNearby() }
        world.run(500.0)
        second.value
        assertEquals(2, radio.asked.size)
        assertEquals(SessionPhase.STREAMING, app.site?.session?.phase)
    }

    /**
     * The box the look finds goes on by itself once; after a failure it
     * waits for the owner's Connect, and a Connect tries again.
     */
    @Test
    fun aFoundBoxConnectsByItselfOnceThenWaitsForConnect() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(failure = NearbyTrouble.UNREACHABLE)
        val pair = nearbyPair(world, app, radio)
        show(pair, radio)
        assertFalse(pair.waitsForConnect(NearbyFinderTests.box))
        pair.connectFoundBox()
        assertNotNull(pair.message)
        assertFalse(pair.connectingNearby)
        assertTrue(pair.waitsForConnect(NearbyFinderTests.box))
        assertEquals(NearbyFinder.Phase.Found(NearbyFinderTests.box), pair.nearby.phase)
        // A box whose link dropped and came back goes on by itself again,
        // three times in all; after that only Connect does.
        var asked = radio.asked.size
        pair.connectFoundBox()
        pair.connectFoundBox()
        assertEquals(asked + 2, radio.asked.size)
        asked = radio.asked.size
        pair.connectFoundBox()
        assertEquals(asked, radio.asked.size)
        pair.connectNearby()
        assertEquals(asked + 1, radio.asked.size)

        // A look that lost a box it had says so; the next look starts clean.
        pair.lookEnded()
        assertEquals(NearbyFinder.Phase.Off, pair.nearby.phase)
    }

    /**
     * A new box paired beside the phone opens its home, as a home paired
     * another way does. Its devices are added from there.
     */
    @Test
    fun aBoxPairedBesideThePhoneOpensItsHome() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(link = world.pairingURL)
        val pair = nearbyPair(world, app, radio)
        show(pair, radio)
        // Finding the box was the yes: it connects without a tap.
        val connecting = task { pair.connectFoundBox() }
        world.run(500.0)
        connecting.value
        assertEquals(SessionPhase.STREAMING, app.site?.session?.phase)
        assertFalse(app.needsPairing)
        assertNull(app.setup)
        assertEquals(PairModel.Chapter.Connected, pair.chapter)
        // Making the passkey was the owner's unlock a moment ago: a device
        // added straight away does not ask for it again.
        val asked = world.passkeys.assertions.size
        assertEquals(StepUpOutcome.DONE, app.stepUp())
        assertEquals(asked, world.passkeys.assertions.size)
        // The home's setup opens over it, from the home or from Settings,
        // and closes again.
        app.setUp(AppModel.HomeSetup.DEVICES)
        assertEquals(AppModel.HomeSetup.DEVICES, app.setup)
        app.doneSettingUp()
        assertNull(app.setup)

        val other = World(this)
        val scanned = other.app()
        scanned.launch()
        other.pair(scanned)
        assertNull(scanned.setup)
        assertFalse(scanned.needsPairing)
    }

    /**
     * Android's own: a phone that shares no Wi-Fi never offers to. A box
     * with no network goes to the typed network at once, the typed one
     * joins, and the box pairs.
     */
    @Test
    fun aPhoneThatSharesNoWiFiGoesToTheTypedNetworkAtOnce() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(link = world.pairingURL, sharesWifi = false)
        radio.says(NearbyFinderTests.offline(), NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        val pair = nearbyPair(world, app, radio)
        show(pair, radio)
        pair.connectFoundBox()
        assertEquals(0, radio.sharesAsked)
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertTrue(pair.typingNetwork)
        assertNull(pair.message)

        pair.wifiName = "Fjord"
        pair.wifiPassword = "short"
        pair.joinTypedNetwork()
        assertEquals(NearbyNetwork.Trouble.PASSWORD.help, pair.message)
        assertTrue(radio.networks.isEmpty())

        pair.wifiPassword = "correct horse"
        val joining = task { pair.joinTypedNetwork() }
        world.run(500.0)
        joining.value
        assertEquals(1, radio.networks.size)
        assertEquals("", pair.wifiPassword)
        assertNull(pair.message)
        assertEquals(SessionPhase.STREAMING, app.site?.session?.phase)
        assertFalse(app.needsPairing)
    }

    /**
     * Android's own: the phone pairs with a box that needs a network before
     * the network's form comes, so Android's question and the form do not
     * come at once. A no leaves the form too: the network's write asks again.
     */
    @Test
    fun theNetworksFormWaitsForThePairing() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(sharesWifi = false)
        radio.says(NearbyFinderTests.offline())
        radio.pairs = CompletableDeferred()
        val pair = nearbyPair(world, app, radio)
        show(pair, radio)
        val going = task { pair.connectFoundBox() }
        runCurrent()
        assertEquals(1, radio.securesAsked)
        assertEquals(PairModel.Chapter.Pairing, pair.chapter)
        assertFalse(pair.typingNetwork)
        // Nothing leads back while Android asks.
        assertNull(pair.back)
        radio.pairs?.complete(true)
        runCurrent()
        going.value
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertTrue(pair.typingNetwork)
        assertNull(pair.message)

        // The owner says no: the form comes all the same, with nothing said.
        pair.goBack()
        radio.pairs = CompletableDeferred(false)
        pair.lookNearby()
        runCurrent()
        radio.send(NearbySighting.Box(NearbyFinderTests.box))
        runCurrent()
        pair.connectFoundBox()
        assertEquals(2, radio.securesAsked)
        assertEquals(PairModel.Chapter.Network, pair.chapter)
        assertNull(pair.message)

        // A box that is online needs no network, and no pairing for one.
        val online = ScriptedRadio(link = world.pairingURL, sharesWifi = false)
        val other = nearbyPair(world, app, online)
        show(other, online)
        val connecting = task { other.connectFoundBox() }
        world.run(500.0)
        connecting.value
        assertEquals(0, online.securesAsked)
    }

    /** Android's own: Back leaves the box found and what was typed, and Discover looks afresh. */
    @Test
    fun backFromATypedNetworkWithNoChoicesIsTheStart() = runTest {
        val world = World(this)
        val app = world.app()
        app.launch()
        val radio = ScriptedRadio(sharesWifi = false)
        radio.says(NearbyFinderTests.offline())
        val pair = nearbyPair(world, app, radio)
        show(pair, radio)
        pair.connectFoundBox()
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct horse"
        // A phone that shares no Wi-Fi has no choices to go back to.
        assertEquals(PairModel.Back.START, pair.back)
        pair.goBack()
        assertEquals(PairModel.Chapter.Start, pair.chapter)
        assertNull(pair.back)
        assertEquals("", pair.wifiName)
        assertEquals("", pair.wifiPassword)
        assertFalse(pair.typingNetwork)
        assertNull(pair.message)
        // Discover again finds the box again and goes on by itself.
        pair.lookNearby()
        runCurrent()
        radio.send(NearbySighting.Box(NearbyFinderTests.box))
        runCurrent()
        pair.connectFoundBox()
        assertEquals(PairModel.Chapter.Network, pair.chapter)
    }
}
