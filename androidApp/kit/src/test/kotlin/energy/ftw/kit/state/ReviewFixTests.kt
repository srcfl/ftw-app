package energy.ftw.kit.state

import energy.ftw.kit.FlakyStore
import energy.ftw.kit.LockedStore
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.Vault
import energy.ftw.kit.protocol.CachedSnapshot
import energy.ftw.kit.protocol.CommandError
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.kit.store.SiteList
import energy.ftw.kit.store.StoredSite
import energy.ftw.kit.store.withWriterHeld
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.Freshness
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.wire.carrier.FakeCloudBox
import energy.ftw.wire.identity.CloudIdentity
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The twin of ReviewFixTests.swift. Left out:
 * `theCloudSaysWhenItsGradeNextChanges`, whose subject is `CloudView`
 * (CloudViewTests.kt in `:wire`). The band's own half of
 * `aLongWaitSaysCantReachWithTheLastReading` is in FreshnessTests.kt in
 * `:shared`.
 */
class ReviewFixTests {
    /**
     * Every open used to say "Reconnecting to your box", because a carrier
     * made a moment earlier was woken at once. A cold start says it is
     * connecting, and says reconnecting only once the carrier really drops.
     */
    @Test
    fun aColdStartSaysConnectingNeverReconnecting() = runTest {
        AppWords.withLanguage(Language.EN) {
            val world = ShellTests.World(this)
            val first = world.app()
            world.pair(first)
            first.suspend()

            val app = world.app()
            app.launch()
            val site = assertNotNull(app.site)
            val said = mutableListOf<String>()
            repeat(40) {
                world.run(20.0, step = 10.0)
                val message = site.freshness(noCarrier = false).message
                if (said.lastOrNull() != message) said += message
            }
            assertEquals(SessionPhase.STREAMING, site.session.phase)
            assertTrue(said.contains("Connecting to your box"))
            assertFalse(said.contains("Reconnecting to your box"), "$said")

            world.cloud.close(1006)
            world.run(40.0, step = 10.0)
            assertEquals("Reconnecting to your box", site.freshness(noCarrier = false).message)
        }
    }

    /**
     * A command on a carrier that is not open fails at once, not after the
     * five seconds an ack would get.
     */
    @Test
    fun aCommandOnAClosedCarrierFailsAtOnce() = runTest {
        val scheduler = ManualScheduler()
        val site = SiteModel("s1", "t", "t", scheduler, backgroundScope, files = null)
        site.start()
        val relay = ScriptedBox()
        site.connect(relay)
        val started = scheduler.nowMs
        val e = assertFailsWith<CommandError> {
            site.command(Contract.OP_SET_MODE, listOf("mode" to Cbor.Text("self_consumption")))
        }
        assertEquals("E_NO_ACK", e.code)
        assertTrue(scheduler.nowMs - started < 100)
        assertTrue(relay.sent.isEmpty())
    }

    /**
     * Before the first unlock the store cannot answer. Nothing is then
     * written: no new wrap key over the old one, no cache key, no list of
     * homes with the others dropped, and no pairing. Swift's list of homes
     * drops the write without a word; Kotlin's says so.
     */
    @Test
    fun aLockedKeychainLeadsToNoWrite() = runTest {
        val store = LockedStore()
        val vault = Vault(store)
        assertFailsWith<SecureStoreUnavailable> { vault.localWrappingKey() }
        val files = SealedFiles(createTempDirectory("ftw-locked-").toFile(), store)
        files.write("snapshot-s1", byteArrayOf(1, 2, 3))
        assertNull(files.read("snapshot-s1"))
        assertFailsWith<SecureStoreUnavailable> {
            SiteList(store).put(StoredSite("s1", "Home", ByteArray(32) { 1 }, null, null, null, addedAtMs = 0, lastSeenAtMs = 0))
        }

        val app = AppModel(store, files, passkeys = null, scope = backgroundScope, scheduler = ManualScheduler(), build = "t", ua = "t", makeSocket = noSockets)
        app.launch()
        app.connect()
        assertTrue(store.writes.isEmpty(), "${store.writes}")
    }

    /**
     * After 20 s without a connection the band stops counting and says when
     * the last reading was.
     */
    @Test
    fun aLongWaitSaysCantReachWithTheLastReading() = runTest {
        AppWords.withLanguage(Language.EN) {
            val scheduler = ManualScheduler()
            val site = SiteModel("s1", "t", "t", scheduler, backgroundScope, files = null)
            site.start()
            site.connect(ScriptedBox())
            var band = site.freshness(noCarrier = false)
            assertEquals("0s", band.wait)
            repeat(19) { scheduler.advance(1_000.0) }
            band = site.freshness(noCarrier = false)
            assertEquals("19s", band.wait)
            repeat(2) { scheduler.advance(1_000.0) }
            band = site.freshness(noCarrier = false)
            assertEquals("Can't reach your box", band.message)
            assertNull(band.wait)
            assertEquals(Freshness.Tone.LOST, band.tone)
        }
    }

    /** While live, the clock moves with the frames: one change a second, not a frame and a tick. */
    @Test
    fun theClockMovesWithTheFrames() = runTest {
        val scheduler = ManualScheduler()
        val site = SiteModel("s1", "t", "t", scheduler, backgroundScope, files = null)
        site.start()
        val relay = ScriptedBox()
        site.connect(relay)
        relay.open(scheduler.nowMs)
        relay.helloOk(uptimeMs = 60_000, cloud = null)
        relay.snap(uptimeMs = 60_000, gridW = 500)
        scheduler.advance(20.0)
        var changes = 0
        site.observe { changes += 1 }
        for (i in 1..10) {
            scheduler.advance(1_000.0)
            relay.say("delta", Cbor.map("seq" to Cbor.int(i), "uptimeMs" to Cbor.int(60_000 + i * 1_000), "fields" to Cbor.map("2" to Cbor.int(500 + i))))
        }
        scheduler.advance(20.0)
        assertTrue(site.isLive)
        assertTrue(changes <= 12, "$changes changes in 10 s of 1 Hz frames")
        assertEquals(scheduler.nowMs - 20, site.nowMs)

        // Silence: the clock wakes once to say the stream went quiet.
        scheduler.advance(SiteModel.STREAM_QUIET_AFTER_MS + 10)
        assertEquals(SourceState.LAGGING, site.srcState)
    }

    /**
     * Found in the simulator: while a burst waited for its frame, the band
     * read the newest relay state and said "Live via encrypted relay" as
     * the card still said "Not live right now". Both read one snapshot now.
     */
    @Test
    fun theBandAndTheCardsNeverDisagree() = runTest {
        val scheduler = ManualScheduler()
        val site = SiteModel("s1", "t", "t", scheduler, backgroundScope, files = null)
        site.start()
        val relay = ScriptedBox()
        site.connect(relay)
        relay.open(scheduler.nowMs)
        relay.helloOk(uptimeMs = 60_000, cloud = null)
        relay.snap(uptimeMs = 60_000, gridW = 500)
        // Within the frame: whatever is shown agrees with itself.
        assertEquals(site.session.phase == SessionPhase.STREAMING, site.carrier == CarrierKind.RELAY)
        assertTrue(!site.isLive || site.carrier == CarrierKind.RELAY)
        scheduler.advance(20.0)
        assertTrue(site.carrier == CarrierKind.RELAY && site.session.phase == SessionPhase.STREAMING && site.isLive)
    }

    /** The same home is not written twice, and the background writes once. */
    @Test
    fun theSameSnapshotIsNotWrittenTwice() = runTest {
        val w = CloudSite(this)
        w.open()
        w.site.connect(w.relay)
        w.relay.open(w.scheduler.nowMs)
        w.relay.helloOk(uptimeMs = w.uptime, cloud = null)
        w.relay.snap(uptimeMs = w.uptime, gridW = 700)
        w.run(40.0)
        // The snapshot timer's write runs off this thread; let it land.
        landed { w.files.read("snapshot-s1") != null }
        w.site.persistNow(wait = true)
        // Each write draws a new nonce, so equal bytes prove no second write.
        val first = w.files.read("snapshot-s1")
        w.site.persistNow(wait = true)
        w.site.suspend()
        assertNotNull(first)
        assertContentEquals(first, w.files.read("snapshot-s1"))
    }

    /**
     * The app leaves the screen as `AppPhase` has it: one write queued,
     * then one waited for. What was shown last is on disk when the system
     * may stop the app, and stays there.
     */
    @Test
    fun theReadingShownLastIsTheOneKept() = runTest {
        // The second reading of two waits for the next display frame, so the
        // queued write has the first and the waited one the second.
        for (readings in listOf(listOf(800), listOf(800, 900))) {
            val w = CloudSite(this)
            w.open()
            w.site.connect(w.relay)
            w.relay.open(w.scheduler.nowMs)
            w.relay.helloOk(uptimeMs = w.uptime, cloud = null)
            w.relay.snap(uptimeMs = w.uptime, gridW = 700)
            w.run(40.0)
            fun kept() = w.files.readJson("snapshot-s1")?.let(CachedSnapshot::decode)?.fields?.get(Contract.FID.GRID_W)
            w.files.withWriterHeld {
                for (gridW in readings) w.relay.snap(uptimeMs = w.uptime, gridW = gridW)
                w.site.setVisible(false)
                w.site.suspend()
                assertEquals(readings.last().toDouble(), kept(), "on disk when suspend returns")
            }
            assertEquals(readings.last().toDouble(), kept(), "once the queue is empty")
        }
    }

    /**
     * A disk that takes nothing, or a store with no key to give yet, loses
     * what is written. Once writes land again every file is written, though
     * nothing on screen has changed since.
     */
    @Test
    fun aWriteThatDidNotLandIsMadeAgain() = runTest {
        for (fault in listOf("disk", "store")) {
            val dir = createTempDirectory("ftw-lost-").toFile()
            val store = FlakyStore()
            val files = SealedFiles(dir, store)
            // A file where the directory goes: no write can land.
            val inTheWay = dir.resolve("sealed")
            if (fault == "disk") inTheWay.writeText("") else store.unreadable = true

            val scheduler = ManualScheduler()
            val site = SiteModel("s1", "t", "t", scheduler, backgroundScope, files)
            site.keepFile("own") { JsonPrimitive("kept") }
            site.start()
            val relay = ScriptedBox()
            site.connect(relay)
            relay.open(scheduler.nowMs)
            relay.helloOk(uptimeMs = 60_000, cloud = FakeCloudBox(1).let { CloudIdentity(it.pk, it.boot) })
            relay.snap(uptimeMs = 60_000, gridW = 500)
            scheduler.advance(20.0)
            site.persistNow()
            site.persistNow(wait = true)
            val names = listOf("cloud-s1", "home-s1", "own-s1", "snapshot-s1")
            assertTrue(names.all { files.read(it) == null }, fault)

            if (fault == "disk") inTheWay.delete() else store.unreadable = false
            site.persistNow(wait = true)
            assertEquals(names, names.filter { files.read(it) != null }, fault)
        }
    }

    /**
     * Numbers never step back: a cloud copy older than the cache on screen
     * waits until the cloud has something newer.
     */
    @Test
    fun anOlderCopyNeverReplacesANewerOne() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = 111)
        // The cache was written a minute ago; the cloud's copy is from five
        // minutes ago and has gone stale.
        val old = w.live(gridW = 900)
        w.scheduler.advance(300_000.0)
        val s = SessionState(fields = mapOf(Contract.FID.GRID_W to 111.0))
        w.files.writeJson("snapshot-s1", CachedSnapshot("s1", w.scheduler.nowMs - 60_000, s).json)
        w.service.held = listOf(old)
        w.open()
        w.connectCloud()
        w.run(60.0)
        assertEquals(111.0, w.site.session.fields[Contract.FID.GRID_W])
        assertEquals(CarrierKind.CACHE, w.site.carrier)

        // A fresh live from the box is newer than the cache, and takes over.
        w.service.push(w.live(gridW = 1200))
        w.run(60.0)
        assertEquals(1200.0, w.site.session.fields[Contract.FID.GRID_W])
        assertEquals(CarrierKind.CLOUD, w.site.carrier)
        val at = assertNotNull(w.site.fieldAtMs[Contract.FID.GRID_W])
        assertTrue(abs(at - w.scheduler.nowMs) < 200)
    }

    /** Envelopes that land in one burst reach the screens as one change. */
    @Test
    fun aBurstIsOneChange() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        w.service.held = listOf(w.live(gridW = 1000))
        w.open()
        w.connectCloud()
        w.run(60.0)
        var changes = 0
        w.site.observe { changes += 1 }
        w.service.push(w.live(gridW = 1100))
        w.service.push(w.live(gridW = 1150))
        w.service.push(w.live(gridW = 1200))
        w.run(60.0)
        assertEquals(1200.0, w.site.session.fields[Contract.FID.GRID_W])
        assertTrue(changes <= 2, "$changes changes for one burst")
    }

    /** Waits up to 0.4 s for a write made off this thread, as the iPhone's tests wait for theirs. */
    private fun landed(done: () -> Boolean) {
        repeat(200) {
            if (done()) return
            Thread.sleep(2)
        }
    }
}
