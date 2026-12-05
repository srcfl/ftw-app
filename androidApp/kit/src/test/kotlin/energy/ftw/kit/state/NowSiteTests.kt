package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.protocol.CachedSnapshot
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.BoxInfo
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Contract.FID
import energy.ftw.wire.protocol.Proto
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * New on Android: NowFlow and StatusLine read through the real site model,
 * the real mode and the real chargers' model, fed frame by frame by
 * [ScriptedBox] or opened on what an earlier launch sealed. The iPhone
 * proves the same rules against the demo box over the loopback
 * (`StatusLineSiteTests`, `HomeCacheTests`, `CarsTests`); the first two
 * are ported, and `CarsTests` comes with the cars (A4).
 *
 * One expectation of the faked site is gone: "LIVE" with no field on
 * screen. The site model is never live without a reading (no field grades
 * as never), so it cannot be reached; StatusLineTests'
 * `liveWithNothingKnownSaysLiveAlone` holds the line's own rule for it.
 */
class NowSiteTests {

    /** 10:00 UTC, as the faked site's clock was. */
    private val ten = 1_791_799_200_000.0

    /**
     * A site that hears what [say] says through a scripted box, after an
     * ordinary hello unless [hello] is false.
     */
    private fun TestScope.streaming(hello: Boolean = true, scheduler: ManualScheduler = ManualScheduler(ten), say: (ScriptedBox) -> Unit): SiteModel {
        val site = SiteModel("s1", "t", "t", scheduler, backgroundScope, files = null)
        site.start()
        val boxSession = ScriptedBox()
        site.connect(boxSession)
        boxSession.open(scheduler.nowMs)
        if (hello) boxSession.helloOk(uptimeMs = 60_000, cloud = null)
        say(boxSession)
        scheduler.advance(20.0)
        return site
    }

    /** A snap with the box's own source table, so a test can set what each says. */
    private fun ScriptedBox.snapWith(
        fields: Map<Int, Int>,
        sources: Map<String, String> = mapOf("p1meter" to "live"),
        dispatchBlockedBy: List<String> = emptyList(),
    ) {
        say(
            "snap",
            Cbor.map(
                "uptimeMs" to Cbor.int(60_000), "controlRev" to Cbor.int(1),
                "dict" to Cbor.map(fields.keys.map { it.toString() to Cbor.map("name" to Cbor.Text("f$it"), "unit" to Cbor.Text("W"), "srcId" to Cbor.Text("p1meter")) }),
                "fields" to Cbor.map(fields.map { (k, v) -> k.toString() to Cbor.int(v) }),
                "sources" to Cbor.map(
                    sources.map { (id, state) ->
                        id to Cbor.map(
                            "kind" to Cbor.Text("driver"), "name" to Cbor.Text(id), "lastOkMs" to Cbor.int(59_800),
                            "staleAfterMs" to Cbor.int(10_000), "state" to Cbor.Text(state),
                        )
                    },
                ),
                "dispatchBlockedBy" to Cbor.Array(dispatchBlockedBy.map { Cbor.Text(it) }),
            ),
        )
    }

    /** Sealed files as an earlier launch left them for home s1. */
    private fun files(home: HomeCache? = null, snapshot: CachedSnapshot? = null): SealedFiles {
        val files = SealedFiles(createTempDirectory("ftw-now-").toFile(), MemoryStore())
        home?.let { files.writeJson("home-s1", it.json) }
        snapshot?.let { files.writeJson("snapshot-s1", it.json) }
        return files
    }

    @Test
    fun theChargerFillsInTheCarWhereTheStreamLeavesItOut() = runTest {
        val scheduler = ManualScheduler(ten)
        val site = streaming(scheduler = scheduler) { box ->
            box.api = { _, path, _ ->
                if (path == "/api/loadpoints") {
                    200 to """{"loadpoints":[{"id":"garage","plugged_in":true,"current_power_w":7400,"soc_source":"assumed","current_soc":0.55,"plan_pending":false,"plan_outdated":false}]}"""
                } else {
                    404 to "{}"
                }
            }
            box.snapWith(mapOf(FID.GRID_W to 9_000, FID.LOAD_W to 1_600))
        }
        val points = LoadpointsModel(site, backgroundScope, charging = null)
        points.activate()
        repeat(5) {
            runCurrent()
            scheduler.advance(20.0)
        }
        assertEquals(EVText.Level(55.0, EVText.Level.Origin.ASSUMED), points.carLevel)
        val car = NowFlow.readings(site, points).first { it.node == EnergyNode.CAR }
        assertEquals(7_400.0, car.watts)
        assertEquals(55.0, car.levelPct)
        assertEquals(true, car.levelAssumed)
        // The charger's figure carries the charger's own freshness.
        assertEquals(points.freshness, car.freshness)
        assertEquals(1_600.0, NowFlow.readings(site, points).first { it.node == EnergyNode.HOME }.watts)
    }

    @Test
    fun beforeTheFirstFrameTheLastLaunchsNodesKeepTheirPlaces() = runTest {
        val files = files(home = HomeCache("s1", nodes = listOf(EnergyNode.SOLAR, EnergyNode.BATTERY)))
        val cold = SiteModel("s1", "t", "t", ManualScheduler(ten), backgroundScope, files)
        cold.start()
        val nodes = NowFlow.readings(cold, LoadpointsModel(cold, backgroundScope, charging = null)).map { it.node }
        assertEquals(listOf(EnergyNode.SOLAR, EnergyNode.BATTERY, EnergyNode.HOME, EnergyNode.GRID), nodes)
    }

    @Test
    fun theFactsFollowTheSite() = runTest {
        AppWords.withLanguage(Language.EN) {
            val live = streaming { it.snap(uptimeMs = 60_000, gridW = 1) }
            assertEquals("LIVE · FTW IN CONTROL", line(live))
            // A manual mode is the household's own choice.
            val manual = streaming(hello = false) {
                it.helloWithModes()
                it.snapMode(uptimeMs = 60_000, mode = DEMO_MODES.indexOfFirst { m -> m.key == "idle" })
            }
            assertEquals("LIVE · YOU'RE IN CONTROL", line(manual))
            // A cache: the oldest reading's clock time, on the household's
            // clock the last launch kept.
            val scheduler = ManualScheduler(ten)
            val hello = HomeCache.Hello(emptyList(), emptyList(), BoxInfo("box", "t", "UTC"), Contract.ROLE_OWNER, emptyList())
            val snapshot = CachedSnapshot("s1", ten - 60_000, SessionState(fields = mapOf(FID.GRID_W to 1.0)))
            val cached = SiteModel("s1", "t", "t", scheduler, backgroundScope, files(HomeCache("s1", hello = hello), snapshot))
            cached.start()
            assertEquals("NOT LIVE · AS OF 09:59 · FTW IN CONTROL", line(cached))
            // Out of reach, with and without a network: the wait passes 20 s.
            repeat(21) { scheduler.advance(1_000.0) }
            assertEquals("AS OF 09:59 · CAN'T REACH THE BOX ›", line(cached))
            assertEquals("AS OF 09:59 · PHONE OFFLINE", line(cached, online = false))
            // A quiet device and a blocked dispatch.
            val quiet = streaming { it.snapWith(mapOf(FID.GRID_W to 1), sources = mapOf("p1meter" to "live", "inv" to "down")) }
            assertEquals("LIVE · ▲ 1 DEVICE QUIET", line(quiet))
            val paused = streaming { it.snapWith(mapOf(FID.GRID_W to 1), dispatchBlockedBy = listOf("meter")) }
            assertEquals("LIVE · ▲ PAUSED · METER STALE", line(paused))
            val starting = streaming(hello = false) {
                it.say(
                    "hello_ok",
                    Cbor.map(
                        "proto" to Cbor.int(Proto.MAX), "mode" to Cbor.Text("booting"),
                        "box" to Cbor.map("id" to Cbor.Text("box"), "build" to Cbor.Text("t"), "tz" to Cbor.Text("UTC")),
                        "boot" to Cbor.map("phase" to Cbor.Text("vacuum"), "pct" to Cbor.int(40), "etaMs" to Cbor.Null),
                    ),
                )
            }
            assertEquals("BOX STARTING · 40 %", line(starting))
        }
    }

    /**
     * The real mode model, followed from tap to answer: the receipt holds
     * the line while the change is on its way and for four seconds after
     * the box answered.
     */
    @Test
    fun aReceiptHoldsTheLineForFourSecondsAfterTheAnswer() = runTest {
        val home = ModeHome(this)
        val mode = home.mode
        fun receipt() = StatusLine.receipt(mode, nowMs = home.scheduler.nowMs)
        assertNull(receipt())
        // Not streaming yet: the change waits for the stream.
        val first = task { mode.set("idle") }
        home.run(0.0)
        assertEquals(StatusLine.Receipt.WAITING, receipt())
        home.stream()
        assertEquals(StatusLine.Receipt.SENT, receipt())
        val cmd = home.box.commands.single()
        home.box.ack(cmd)
        assertEquals(StatusLine.Receipt.ACCEPTED, receipt())
        home.box.result(cmd, "applied")
        home.run(0.0)
        first.value
        home.run(3_999.0, step = 1.0)
        assertEquals(StatusLine.Receipt.CONFIRMED, receipt())
        home.run(1.0)
        assertNull(receipt())
        // Each other answer, once the receipt has gone.
        fun answer(state: String, error: String? = null, to: String = "charge"): StatusLine.Receipt? {
            home.run(ModeModel.DONE_SHOWN_MS, step = 500.0)
            val change = task { mode.set(to) }
            home.run(0.0)
            val c = home.box.commands.last()
            home.box.ack(c)
            home.box.result(c, state, error)
            home.run(0.0)
            change.value
            return receipt()
        }
        assertEquals(StatusLine.Receipt.REFUSED, answer("rejected", "E_PRECONDITION"))
        assertEquals(StatusLine.Receipt.UNCONFIRMED, answer("unconfirmed", to = "peak_shaving"))
        assertNull(answer("superseded", to = "self_consumption"))
    }

    private fun TestScope.line(site: SiteModel, online: Boolean = true): String =
        StatusLine.make(StatusLine.facts(site, ModeModel(site, backgroundScope), demo = false, online = online, noCarrier = false, receipt = null)).text
}
