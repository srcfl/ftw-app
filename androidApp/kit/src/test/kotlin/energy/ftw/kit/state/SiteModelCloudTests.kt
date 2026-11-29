@file:OptIn(DebugBuildOnly::class)

package energy.ftw.kit.state

import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.carrier.CarrierStatus
import energy.ftw.kit.carrier.FakeCloudService
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.protocol.CachedSnapshot
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.carrier.FakeCloudBox
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.identity.CloudIdentity
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.protocol.FieldDef
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.protocol.HistChunk
import energy.ftw.wire.protocol.Proto
import energy.ftw.wire.protocol.Source
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.io.path.createTempDirectory
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A box session the test speaks for frame by frame: hello_ok with or
 * without FTW Cloud, then a snapshot of readings.
 */
class ScriptedBox : Carrier {
    override val kind: CarrierKind = CarrierKind.TUNNEL
    override var status: CarrierStatus = CarrierStatus.Connecting
        private set
    private var onFrame: (ByteArray) -> Unit = {}
    private var onStatus: (CarrierStatus) -> Unit = {}
    val sent = mutableListOf<String>()

    /**
     * The box's HTTP API through the passthrough: method, path and body in,
     * status and JSON out.
     */
    var api: ((String, String, String) -> Pair<Int, String>)? = null

    class Call(val method: String, val path: String, val body: String)

    val calls = mutableListOf<Call>()

    /**
     * The box's history: each `hist.query` gets these tiles, then
     * `hist.end`. Null answers nothing.
     */
    var history: List<HistChunk>? = null

    override fun send(frame: ByteArray): Boolean {
        if (!status.isOpen) return false
        val f = runCatching { Frame.decode(frame) }.getOrNull() ?: return true
        sent += f.envelope.t
        val id = f.envelope.id
        val history = history
        if (f.envelope.t == "hist.query" && id != null && history != null) {
            for (c in history) reply("hist.chunk", id, c.wire)
            reply("hist.end", id, Cbor.map("resActual" to Cbor.Text("5m"), "gaps" to Cbor.Array(emptyList())))
            return true
        }
        val b = f.envelope.b
        if (f.envelope.t != "api.req" || id == null || b == null) return true
        val method = b["method"]?.string ?: ""
        val path = b["path"]?.string ?: ""
        val body = b["body"]?.byteString?.decodeToString() ?: ""
        calls += Call(method, path, body)
        val (status, json) = api?.invoke(method, path, body) ?: (404 to "{}")
        val answer = {
            reply("api.head", id, Cbor.map("status" to Cbor.int(status), "headers" to Cbor.map("content-type" to Cbor.Text("application/json"))))
            reply("api.chunk", id, Cbor.map("seq" to Cbor.int(0), "data" to Cbor.Bytes(json.encodeToByteArray())))
            reply("api.end", id, Cbor.EMPTY_MAP)
        }
        if (holding) held += answer else answer()
        return true
    }

    /** While true, the box keeps its API answers until [release], as a slow box does. */
    var holding = false
    private val held = mutableListOf<() -> Unit>()

    /** Sends the answers it kept, in order. */
    fun release() {
        holding = false
        val out = held.toList()
        held.clear()
        out.forEach { it() }
    }

    private fun reply(t: String, id: UInt, body: Cbor) {
        val frame = runCatching { Frame.encodeBulk(Envelope(t, id, body)) }.getOrNull() ?: return
        onFrame(frame)
    }

    override fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit) {
        this.onFrame = onFrame
        this.onStatus = onStatus
    }

    override fun wake() {}

    override fun close(reason: String) {
        status = CarrierStatus.Closed(reason, retryable = false)
    }

    /** The box session drops, as the phone sees it. */
    fun drop() {
        status = CarrierStatus.Closed("gone", retryable = true)
        onStatus(status)
    }

    fun open(at: Double) {
        status = CarrierStatus.Open(at)
        onStatus(status)
    }

    fun say(t: String, body: Cbor) {
        val frame = runCatching { Frame.encodeBulk(Envelope(t, b = body)) }.getOrNull() ?: return
        onFrame(frame)
    }

    fun helloOk(
        uptimeMs: Long,
        cloud: CloudIdentity?,
        role: String = Contract.ROLE_OWNER,
        caps: List<String> = listOf(Contract.CAP_CLOUD_LINK, Contract.CAP_API_PASSTHROUGH),
    ) {
        val body = mutableListOf(
            "proto" to Cbor.int(Proto.MAX), "mode" to Cbor.Text("full"),
            "box" to Cbor.map("id" to Cbor.Text("box"), "build" to Cbor.Text("t"), "tz" to Cbor.Text("Europe/Stockholm")),
            "clock" to Cbor.map("source" to Cbor.Text("ntp"), "syncedAtMs" to Cbor.int(0), "uptimeMs" to Cbor.int(uptimeMs)),
            "caps" to Cbor.Array(caps.map { Cbor.Text(it) }), "role" to Cbor.Text(role), "modes" to Cbor.Array(emptyList()),
            "subscribed" to Cbor.Bool(true),
        )
        if (cloud != null) {
            body += "cloud" to Cbor.map(
                "pk" to Cbor.Bytes(cloud.pk), "home" to Cbor.Text(cloud.home), "boot" to Cbor.Bytes(cloud.boot),
                "sources" to Cbor.map(cloud.sources.entries.sortedBy { it.key }.map { (k, v) -> k to Cbor.Text(v) }),
                "loadpoints" to Cbor.EMPTY_MAP,
            )
        }
        say("hello_ok", Cbor.map(body))
    }

    fun snap(uptimeMs: Long, gridW: Int) {
        say(
            "snap",
            Cbor.map(
                "uptimeMs" to Cbor.int(uptimeMs), "controlRev" to Cbor.int(1),
                "dict" to Cbor.map("2" to Cbor.map("name" to Cbor.Text("grid"), "unit" to Cbor.Text("W"), "srcId" to Cbor.Text("p1meter"))),
                "fields" to Cbor.map("2" to Cbor.int(gridW)),
                "sources" to Cbor.map(
                    "p1meter" to Cbor.map(
                        "kind" to Cbor.Text("driver"), "name" to Cbor.Text("P1 meter"), "lastOkMs" to Cbor.int(uptimeMs - 200),
                        "staleAfterMs" to Cbor.int(10_000), "state" to Cbor.Text("live"),
                    ),
                ),
                "dispatchBlockedBy" to Cbor.Array(emptyList()),
            ),
        )
    }
}

/**
 * A home with FTW Cloud on: a box that signs, the service, and a site model
 * that reads them. Left out against the iPhone: the widgets' files and the
 * push tokens (A8, A9).
 */
class CloudSite(private val test: TestScope, noClock: Boolean = false) {
    val scheduler = ManualScheduler()
    val store = MemoryStore()
    val files = SealedFiles(createTempDirectory("ftw-test-").toFile(), store)
    val service = FakeCloudService(scheduler)
    val device: Primitives.KeyPair = Primitives.generateKeyPair()
    val box = FakeCloudBox(1)
    val identity: CloudIdentity
    lateinit var site: SiteModel
    val boxSession = ScriptedBox()

    init {
        box.start = scheduler.nowMs.toLong() - 60_000
        box.noClock = noClock
        identity = CloudIdentity(box.pk, box.boot, sources = mapOf("m" to "p1meter"))
        service.roster = listOf(device.publicKey)
    }

    val at: Long get() = scheduler.nowMs.toLong()
    val uptime: Long get() = at - box.start

    /**
     * What an earlier launch left: the box's word on FTW Cloud, and a home
     * on screen a minute ago.
     */
    fun keepFromEarlierLaunch(gridW: Int? = 111) {
        files.writeJson("cloud-s1", CloudCache(identity, null).json)
        if (gridW == null) return
        val s = SessionState(
            fields = mapOf(Contract.FID.GRID_W to gridW.toDouble()),
            uptimeMs = 50_000.0,
            sources = mapOf("p1meter" to Source("driver", "P1 meter", 49_800.0, 10_000.0, SourceState.LIVE)),
            dict = mapOf(Contract.FID.GRID_W to FieldDef("grid", "W", "p1meter")),
        )
        files.writeJson("snapshot-s1", CachedSnapshot("s1", scheduler.nowMs - 60_000, s).json)
    }

    fun open() {
        site = SiteModel("s1", "test", "test", scheduler, test.backgroundScope, files)
        site.start()
    }

    fun connectCloud() {
        site.connectCloud(device, service.factory, service.endpoint)
    }

    fun live(gridW: Int, age: Long = 400): CloudWire.Envelope {
        val h = box.header(at)
        val m = Cbor.map("kind" to Cbor.Text("driver"), "state" to Cbor.Text("live"), "lastOkMs" to Cbor.int(uptime - age), "staleAfterMs" to Cbor.int(10_000))
        return box.seal(
            CloudWire.MSG_LIVE,
            h + listOf(
                "fields" to Cbor.map("2" to Cbor.int(gridW)), "fieldSources" to Cbor.map("2" to Cbor.Array(listOf(Cbor.Text("m")))),
                "sources" to Cbor.map("m" to m), "srcRev" to Cbor.Unsigned(1uL), "ages" to Cbor.map("m" to Cbor.int(age)),
                "dispatchBlockedBy" to Cbor.Array(emptyList()),
            ),
        )
    }

    fun run(ms: Double) {
        var left = ms
        while (left > 0) {
            test.runCurrent()
            scheduler.advance(min(10.0, left))
            left -= 10
        }
        test.runCurrent()
    }
}

/**
 * The twin of SiteModelCloudTests.swift. Lines left out of a ported test
 * are marked where they stood.
 */
class SiteModelCloudTests {
    /**
     * The three layers: the phone's cache at once, the cloud's copy one
     * round trip later, then each change on the same socket.
     */
    @Test
    fun cacheThenTheCloudsCopyThenEachChange() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = 111)
        w.service.held = listOf(w.live(gridW = 1000))
        w.open()
        assertEquals(CarrierKind.CACHE, w.site.carrier)
        assertEquals(111.0, w.site.session.fields[Contract.FID.GRID_W])

        w.connectCloud()
        w.run(60.0)
        assertEquals(CarrierKind.CLOUD, w.site.carrier)
        assertEquals(1000.0, w.site.session.fields[Contract.FID.GRID_W])
        assertTrue(w.site.isLive)
        assertEquals(SourceState.LIVE, w.site.srcState)
        assertEquals("Live via FTW Cloud", AppWords.withLanguage(Language.EN) { w.site.freshness(noCarrier = false).message })
        // Names come from the box's table, never from the service.
        assertEquals("p1meter", w.site.session.dict[Contract.FID.GRID_W]?.srcId)
        assertEquals(SourceState.LIVE, w.site.session.sources["p1meter"]?.state)

        val firstFrame = w.site.lastFrameAtMs
        w.service.push(w.live(gridW = 1200))
        w.run(50.0)
        assertEquals(1200.0, w.site.session.fields[Contract.FID.GRID_W])
        assertNotEquals(firstFrame, w.site.lastFrameAtMs)
    }

    /**
     * The doc's replay case on the phone: a snapshot the service held back
     * an hour arrives, signed and intact, and shows its age, never live.
     */
    @Test
    fun aReplayedSnapshotIsNotLive() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        // The box signed it an hour before the phone opens.
        val old = w.live(gridW = 900)
        w.scheduler.advance(3_600_000.0)
        w.service.held = listOf(old)
        w.open()
        w.connectCloud()
        w.run(60.0)
        assertEquals(CarrierKind.CLOUD, w.site.carrier)
        assertEquals(900.0, w.site.session.fields[Contract.FID.GRID_W])
        assertEquals(SourceState.DOWN, w.site.srcState)
        assertFalse(w.site.isLive)
        assertTrue((w.site.ageMs ?: 0.0) > 3_500_000)
    }

    /** No wall clock on the box and no rule U yet: shown, unverified, never live. */
    @Test
    fun noAnchorIsNeverLive() = runTest {
        val w = CloudSite(this, noClock = true)
        w.keepFromEarlierLaunch(gridW = null)
        w.service.held = listOf(w.live(gridW = 1000))
        w.open()
        w.connectCloud()
        w.run(60.0)
        assertEquals(CarrierKind.CLOUD, w.site.carrier)
        assertEquals(SourceState.STALE, w.site.srcState)
        assertNull(w.site.ageMs)
        assertEquals("FTW Cloud · age unverified", AppWords.withLanguage(Language.EN) { w.site.freshness(noCarrier = false).message })
    }

    /** Rule U from the box session gives the same box a trusted clock. */
    @Test
    fun theBoxSessionAnchorsABoxWithoutAClock() = runTest {
        val w = CloudSite(this, noClock = true)
        w.open()
        w.connectCloud()
        w.site.connect(w.boxSession)
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs = w.uptime, cloud = w.identity)
        w.service.held = listOf(w.live(gridW = 1000))
        w.run(60.0)
        assertEquals(CarrierKind.CLOUD, w.site.carrier)
        assertEquals(SourceState.LIVE, w.site.srcState)
        assertNotNull(w.site.ageMs)
    }

    /**
     * Both paths live: the box's own stream wins, straight from the box at
     * its own rate. When it closes, FTW Cloud carries on at once, and when
     * the cloud fails the box session stays.
     */
    @Test
    fun theFastestLivePathWins() = runTest {
        val w = CloudSite(this)
        w.open()
        w.connectCloud()
        w.site.connect(w.boxSession)
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs = w.uptime, cloud = w.identity)
        w.boxSession.snap(uptimeMs = w.uptime, gridW = 700)
        w.service.held = listOf(w.live(gridW = 1000))
        w.run(60.0)
        assertEquals(CarrierKind.TUNNEL, w.site.carrier)
        assertEquals(700.0, w.site.session.fields[Contract.FID.GRID_W])

        w.service.close(code = 1006)
        w.run(20.0)
        assertEquals(CarrierKind.TUNNEL, w.site.carrier)
        assertEquals("Live, encrypted via FTW Cloud", AppWords.withLanguage(Language.EN) { w.site.freshness(noCarrier = false).message })
    }

    /**
     * The box session closes while FTW Cloud is live: the cloud's readings
     * take over at once, under its own name.
     */
    @Test
    fun theCloudCarriesOnWhenTheBoxSessionCloses() = runTest {
        val w = CloudSite(this)
        w.open()
        w.connectCloud()
        w.site.connect(w.boxSession)
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs = w.uptime, cloud = w.identity)
        w.boxSession.snap(uptimeMs = w.uptime, gridW = 700)
        w.service.held = listOf(w.live(gridW = 1000))
        w.run(60.0)
        assertEquals(CarrierKind.TUNNEL, w.site.carrier)

        w.boxSession.drop()
        w.service.push(w.live(gridW = 1000))
        w.run(20.0)
        assertEquals(CarrierKind.CLOUD, w.site.carrier)
        assertEquals(1000.0, w.site.session.fields[Contract.FID.GRID_W])
    }

    /**
     * A box session that streams live wins over a cloud copy that is not
     * live: never show older data than the phone has.
     */
    @Test
    fun aLiveBoxSessionBeatsAStaleCloud() = runTest {
        val w = CloudSite(this)
        w.open()
        w.connectCloud()
        w.site.connect(w.boxSession)
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs = w.uptime, cloud = w.identity)
        val old = w.live(gridW = 900, age = 120_000)
        w.service.held = listOf(old)
        w.boxSession.snap(uptimeMs = w.uptime, gridW = 700)
        w.run(60.0)
        assertEquals(CarrierKind.TUNNEL, w.site.carrier)
        assertEquals(700.0, w.site.session.fields[Contract.FID.GRID_W])
    }

    /** The box said FTW Cloud is off: the session closes and nothing of it is kept. */
    @Test
    fun aGrantTurnedOffForgetsTheCloud() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        w.service.held = listOf(w.live(gridW = 1000))
        w.open()
        w.connectCloud()
        w.run(60.0)
        assertTrue(w.site.cloudOn)
        w.site.connect(w.boxSession)
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs = w.uptime, cloud = null)
        w.run(30.0)
        assertFalse(w.site.cloudOn)
        assertNotEquals(CarrierKind.CLOUD, w.site.carrier)
        assertNull(w.service.current)
        assertNull(w.files.readJson("cloud-s1")?.let(CloudCache::decode))
    }

    /** A first launch learns FTW Cloud from hello and keeps it for the next. */
    @Test
    fun helloStartsTheCloudAndIsKept() = runTest {
        val w = CloudSite(this)
        w.service.held = listOf(w.live(gridW = 1000))
        w.open()
        w.connectCloud()
        w.run(60.0)
        assertTrue(w.service.dialled.isEmpty())
        w.site.connect(w.boxSession)
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs = w.uptime, cloud = w.identity)
        w.run(60.0)
        assertEquals(1, w.service.dialled.size)
        assertEquals(CarrierKind.CLOUD, w.site.carrier)
        // The cache is written off this thread; under a busy machine it
        // landed after the read and the test failed now and then.
        landed { w.files.readJson("cloud-s1") != null }
        assertEquals(w.identity, w.files.readJson("cloud-s1")?.let(CloudCache::decode)?.identity)
    }

    /** An envelope that does not verify never reaches a screen. */
    @Test
    fun anEnvelopeTheBoxDidNotSignIsDropped() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        w.service.held = listOf(w.live(gridW = 1000))
        w.open()
        w.connectCloud()
        w.run(60.0)
        val forged = w.live(gridW = 5).let { env ->
            val b = env.b
            b[b.size - 3] = (b[b.size - 3].toInt() xor 1).toByte()
            env.copy(b = b)
        }
        w.service.push(forged)
        w.run(50.0)
        assertEquals(1000.0, w.site.session.fields[Contract.FID.GRID_W])
    }

    /**
     * New on Android: the file's home is read as written, as Swift's
     * `Codable` reads `CloudIdentity.home`, and not worked out again from
     * the key. One written from the key reads back the same.
     */
    @Test
    fun theKeptHomeIsReadAsWritten() {
        val identity = CloudIdentity(ByteArray(65) { (it + 4).toByte() }, ByteArray(16) { it.toByte() }, sources = mapOf("m" to "p1meter"))
        val json = CloudCache(identity, null).json.jsonObject
        val written = JsonObject(json + ("identity" to JsonObject(json.getValue("identity").jsonObject + ("home" to JsonPrimitive("h-kept")))))
        val kept = assertNotNull(CloudCache.decode(written)).identity
        assertEquals("h-kept", kept.home)
        assertNotEquals(identity.home, kept.home)
        assertContentEquals(identity.pk, kept.pk)
        assertContentEquals(identity.boot, kept.boot)
        assertEquals(identity.sources, kept.sources)
        assertEquals(identity, CloudCache.decode(json)?.identity)
    }

    /**
     * Prices and cars from the cloud go to the widgets, labelled as read
     * through FTW Cloud. The widgets' records come with A9; until then the
     * prices are checked where the site hands them on (`cloudPrices`), and
     * the cars' half, FTW Cloud's chargers as the widgets' car record
     * (`CarEntry`), is left out where it stood.
     */
    @Test
    fun theWidgetsGetTheCloudsPricesAndCars() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        val t0 = w.at - w.at % 86_400_000
        val prices = w.box.seal(
            CloudWire.MSG_PRICES,
            w.box.header(w.at) + listOf(
                "zone" to Cbor.Text("SE3"), "currency" to Cbor.Text("SEK"), "t0Ms" to Cbor.int(t0), "slotMs" to Cbor.int(900_000),
                "spotMinor" to Cbor.Array(listOf(Cbor.int(42), Cbor.Null, Cbor.int(40))),
                "totalMinor" to Cbor.Array(listOf(Cbor.int(118), Cbor.Null, Cbor.int(115))),
                "vatPermille" to Cbor.int(250),
            ),
        )
        val lp = w.box.seal(
            CloudWire.MSG_LP,
            w.box.header(w.at) + listOf(
                "controlRev" to Cbor.int(3),
                "loadpoints" to Cbor.Array(
                    listOf(
                        Cbor.map(
                            "id" to Cbor.Text("j3HZ"), "src" to Cbor.Text("m"), "plugged" to Cbor.Bool(true),
                            "socPermille" to Cbor.int(430), "socSource" to Cbor.Text("vehicle"), "socAgeS" to Cbor.int(60),
                            "targetPermille" to Cbor.int(800), "powerW" to Cbor.int(2100),
                        ),
                    ),
                ),
                "feedback" to Cbor.Array(emptyList()),
            ),
        )
        w.service.held = listOf(w.live(gridW = 1000), prices, lp)
        w.open()
        w.connectCloud()
        w.run(60.0)
        // The widgets' price record, as the site hands it on.
        val p = assertNotNull(w.site.cloudPrices)
        assertEquals(StampOrigin.CLOUD, p.origin)
        assertEquals(2, p.value.prices.slots.size)
        assertEquals(118.0, p.value.prices.slots.firstOrNull()?.totalMinor)
        // The box's VAT rate rides with them, for the price this phone shows.
        assertEquals(250, p.value.prices.vatPermille)
        // Left out (A9): the widgets' car record, read through FTW Cloud,
        // with the car at 43 % and plugged in.
    }

    /** The background closes the session, as it closes the box's. */
    @Test
    fun theBackgroundClosesTheCloud() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        w.service.held = listOf(w.live(gridW = 1000))
        w.open()
        w.connectCloud()
        w.run(60.0)
        w.site.suspend()
        assertNull(w.service.current)
        assertNotEquals(CarrierKind.CLOUD, w.site.carrier)
        assertNull(w.site.cloudStatus)
        // The readings stay, with their age.
        assertEquals(1000.0, w.site.session.fields[Contract.FID.GRID_W])
    }
}
