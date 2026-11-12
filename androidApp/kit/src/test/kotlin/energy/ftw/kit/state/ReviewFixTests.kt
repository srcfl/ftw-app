package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.protocol.CachedSnapshot
import energy.ftw.kit.protocol.CommandError
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.Freshness
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The site model's tests in ReviewFixTests.swift. Left out, each with
 * what it needs: `aColdStartSaysConnectingNeverReconnecting` (the shell's
 * world, `AppModel` and `PairModel`), `aLockedKeychainLeadsToNoWrite`
 * (`AppModel`; its store half is in StoreTest.kt), and
 * `theCloudSaysWhenItsGradeNextChanges`, whose subject is `CloudView`
 * (CloudViewTests.kt in `:wire`). The band's own half of
 * `aLongWaitSaysCantReachWithTheLastReading` is in FreshnessTests.kt in
 * `:shared`.
 */
class ReviewFixTests {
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
