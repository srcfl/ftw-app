package energy.ftw.kit.state

import androidx.compose.runtime.snapshots.Snapshot
import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.protocol.CachedSnapshot
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.CloudHome
import energy.ftw.shared.PriceEntry
import energy.ftw.shared.PriceSlot
import energy.ftw.shared.Prices
import energy.ftw.shared.PlanGlance
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.parseJson
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.identity.CloudIdentity
import energy.ftw.wire.protocol.BoxInfo
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.FieldDef
import energy.ftw.wire.protocol.ModeInfo
import energy.ftw.wire.protocol.Source
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// From HomeCacheTests.swift. Open on the last truth: after the app is
// killed, the next launch has the prices, the mode label, Now's nodes and
// the car's watts before the box has said hello; nothing kept unlocks a
// control; and the box saying the same again changes nothing on screen.
//
// Left out, each with what it needs:
// `theWidgetsRecordsAreReadBackWhenNothingIsSealed` (the widgets' records,
// `AppGroupFiles` and `CacheReader`, A9); the chargers' half of `CloudStampTests` (FTW Cloud's chargers on
// `LoadpointsModel`, which take `CarEntry`, A9).

// The stamp

class StampedTests {
    @Test
    fun theSameValueAgainChangesNothing() {
        val shown = Stamped(42, asOfMs = 1_000.0, origin = StampOrigin.BOX)
        assertNull(shown.taking(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.BOX)))
        assertNull(shown.taking(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.CLOUD)))
        // The box confirming what the cache said moves its origin and age.
        val kept = Stamped(42, asOfMs = 1_000.0, origin = StampOrigin.CACHE)
        assertEquals(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.BOX), kept.taking(Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.BOX)))
    }

    @Test
    fun anOlderCopyNeverReplacesWhatTheBoxSaid() {
        val shown = Stamped(42, asOfMs = 2_000.0, origin = StampOrigin.BOX)
        assertNull(shown.taking(Stamped(41, asOfMs = 1_000.0, origin = StampOrigin.CLOUD)))
        assertEquals(Stamped(43, asOfMs = 3_000.0, origin = StampOrigin.CLOUD), shown.taking(Stamped(43, asOfMs = 3_000.0, origin = StampOrigin.CLOUD)))
        // Anything the box says replaces the cache, however old the cache.
        val kept = Stamped(42, asOfMs = 5_000.0, origin = StampOrigin.CACHE)
        assertEquals(40, kept.taking(Stamped(40, asOfMs = 1_000.0, origin = StampOrigin.BOX))?.value)
        assertEquals(1, Stamped.taking(Stamped(1, asOfMs = 0.0, origin = StampOrigin.BOX), over = null)?.value)
    }

    @Test
    fun aStampReadBackIsTheCache() {
        val s = Stamped(PriceEntry(0.0, Prices("SE3", "SEK", emptyList(), stale = false)), asOfMs = 7.0, origin = StampOrigin.CLOUD)
        val text = s.json(PriceEntry::json).toString()
        val back = Stamped.decode(checkNotNull(parseJson(text))) { checkNotNull(PriceEntry.decode(it)) }
        assertEquals(s, back)
        assertEquals(StampOrigin.CACHE, back.cached.origin)
        assertEquals(7.0, back.cached.asOfMs)
    }

    /**
     * A home file from a build before the relay was retired names the box's
     * own session "relay". It reads as the box's, and is written back as
     * "box".
     */
    @Test
    fun anOldRelayStampReadsAsTheBoxs() {
        val old = """{"asOfMs":7,"origin":"relay","value":42}"""
        val back = Stamped.decode(checkNotNull(parseJson(old))) { checkNotNull((it as? JsonPrimitive)?.content?.toInt()) }
        assertEquals(Stamped(42, asOfMs = 7.0, origin = StampOrigin.BOX), back)
        assertEquals(JsonPrimitive("box"), (back.json { JsonPrimitive(it) } as JsonObject)["origin"])
        assertEquals(StampOrigin.BOX, StampOrigin.of("box"))
        assertNull(StampOrigin.of("tunnel"))
    }
}

// A home after a kill

/**
 * One home on one phone across launches: the sealed files and a clock,
 * with the demo box behind it. The iPhone's also keeps the widgets' files
 * (`shared`, A9).
 */
class KeptHome(private val test: TestScope) {
    val scheduler = ManualScheduler(CarTextTests.t)
    val files = SealedFiles(createTempDirectory("ftw-home-").toFile(), MemoryStore())

    /** A launch: the models of one home, started, not connected. */
    fun launch(): HomeModels {
        val site = SiteModel("home", "test", "test", scheduler, test.backgroundScope, files)
        val home = HomeModels(site, test.backgroundScope)
        site.start()
        return home
    }

    /** What Now shows: the prices, the mode, the plan and the chargers. */
    fun look(home: HomeModels) {
        home.prices.activate()
        home.nodes.mode.activate()
        home.nodes.plan.activate(forecast = true)
        home.loadpoints.activate()
    }

    fun run(ms: Double, step: Double = 50.0) {
        var left = ms
        while (left > 0) {
            test.runCurrent()
            scheduler.advance(min(step, left))
            left -= step
        }
        test.runCurrent()
    }

    /**
     * Lets every write queued on the files' own thread land. The iPhone's
     * rig yields to its writing tasks between steps; here they run on a
     * thread of their own, and a waited write must not be overtaken by
     * one queued before it.
     */
    fun drain() {
        files.writeLater("drain", ByteArray(0))?.get()
    }

    class Killed(val home: HomeModels, val nodes: List<EnergyNode>, val car: NodeReading)

    /**
     * A first launch that streams until everything Now shows has arrived,
     * then goes to the background, where the app writes what it holds,
     * and is killed.
     */
    fun liveThenKilled(): Killed {
        val home = launch()
        home.site.connect(SimulatedBox.loopback(scheduler))
        look(home)
        run(3_000.0)
        assertTrue(home.site.heardFromBox)
        assertEquals(StampOrigin.BOX, home.nodes.plan.stamped?.origin)
        val readings = NowFlow.readings(home.site, home.loadpoints)
        val car = assertNotNull(readings.firstOrNull { it.node == EnergyNode.CAR })
        drain()
        home.site.suspend()
        home.site.destroy()
        return Killed(home, readings.map { it.node }, car)
    }
}

class HomeCacheTests {
    @Test
    fun afterAKillEverythingNowShowsIsThereBeforeHello() = runTest {
        val w = KeptHome(this)
        val killed = w.liveThenKilled()
        val live = killed.home
        val label = assertNotNull(live.nodes.mode.label)
        val plan = assertNotNull(live.nodes.plan.plan)
        val prices = assertNotNull(live.prices.prices)

        // Ten minutes later the app opens again, and nothing has connected.
        w.run(10 * 60_000.0, step = 5_000.0)
        val cold = w.launch()
        assertFalse(cold.site.heardFromBox)
        assertEquals(SessionPhase.IDLE, cold.site.session.phase)

        // The plan, dated, and never "no plan".
        assertEquals(plan, cold.nodes.plan.plan)
        assertEquals(StampOrigin.CACHE, cold.nodes.plan.stamped?.origin)
        val moment = cold.nodes.planShare.moment(nowMs = w.scheduler.nowMs)
        assertEquals(PlanGlance.State.PLAN, moment.state)
        assertNotNull(moment.ageText)
        assertTrue(moment.events.isNotEmpty())
        assertTrue(moment.summary != NO_PLAN_YET)
        assertFalse(moment.placeholder)

        // The prices, the forecast and the planner's style behind the label.
        assertEquals(prices, cold.prices.prices)
        assertEquals(StampOrigin.CACHE, cold.prices.window?.origin)
        assertTrue(cold.nodes.plan.forecast.isNotEmpty())
        assertEquals(label, cold.nodes.mode.label)

        // Now's nodes, in their places, and the car at its last watts with
        // their age, never 0 W from nowhere.
        val readings = NowFlow.readings(cold.site, cold.loadpoints)
        assertEquals(killed.nodes, readings.map { it.node })
        val car = assertNotNull(readings.firstOrNull { it.node == EnergyNode.CAR })
        assertEquals(killed.car.watts, car.watts)
        assertNotNull(car.watts)
        assertEquals(CarrierKind.CACHE, car.freshness.carrier)
        assertFalse(car.freshness.live)
        assertTrue((car.freshness.ageMs ?: 0.0) >= 10 * 60_000)
        assertNotNull(cold.loadpoints.points.firstOrNull()?.schedule)
    }

    @Test
    fun nothingKeptUnlocksAControlUntilTheBoxHasSpoken() = runTest {
        val w = KeptHome(this)
        w.liveThenKilled()
        val cold = w.launch()
        // The caps and the role are there, so the controls are drawn...
        assertTrue(Contract.CAP_PLAN_DISPATCH in cold.site.session.caps)
        assertTrue(cold.nodes.mode.mayControl)
        assertTrue(cold.site.canConfigure)
        // ...and none of them works.
        assertFalse(cold.nodes.mode.canControl)
        assertFalse(cold.site.heardFromBox)

        // A carrier that opens is not the box speaking.
        val box = ScriptedBox()
        cold.site.connect(box)
        box.open(w.scheduler.nowMs)
        w.run(100.0)
        assertEquals(SessionPhase.HANDSHAKING, cold.site.session.phase)
        assertFalse(cold.nodes.mode.canControl)
        assertNotNull(cold.nodes.mode.label)

        // Hello replaces what was kept, and only then does a control work.
        box.helloOk(uptimeMs = 60_000, cloud = null, caps = listOf(Contract.CAP_PLAN_DISPATCH, Contract.CAP_API_PASSTHROUGH))
        w.run(100.0)
        assertTrue(cold.site.heardFromBox)
        assertTrue(cold.nodes.mode.canControl)
    }

    /**
     * Plan's mode row opens on the style the last launch kept, before the
     * box has spoken, and stays inert. With nothing kept it has no word
     * yet, never "Mode".
     */
    @Test
    fun plansModeRowOpensOnTheKeptStyle() = runTest {
        val w = KeptHome(this)
        val fresh = w.launch()
        assertNull(fresh.nodes.mode.label)
        fresh.site.destroy()

        w.liveThenKilled()
        val cold = w.launch()
        val style = assertNotNull(cold.nodes.mode.shownStyle)
        assertEquals("${NodeWords.text("Plan")} · ${NodeWords.text(style.name)}", cold.nodes.mode.label)
        assertFalse(cold.nodes.mode.canControl)
        cold.site.destroy()

        // A home file with no style in it: no style until the box is asked,
        // and the box's answer that it gave none.
        val kept = assertNotNull(w.files.readJson("home-home")?.let(HomeCache::decode)).copy(prefs = null)
        w.files.writeJson("home-home", kept.json)
        val bare = w.launch()
        assertNull(bare.nodes.mode.shownStyle)
        runCatching { bare.nodes.mode.loadPrefs() }
        assertTrue(bare.nodes.mode.prefsMissing)
    }

    /**
     * Hello names the box's uptime now. The cached readings were taken
     * on the clock the cache kept, so their age does not move when hello
     * lands before the first frame.
     */
    @Test
    fun helloDoesNotAgeTheCachedReadingsAgain() = runTest {
        val w = KeptHome(this)
        w.liveThenKilled()
        val keptUptime = assertNotNull(w.files.readJson("snapshot-home")?.let(CachedSnapshot::decode)?.uptimeMs)
        w.run(10 * 60_000.0, step = 5_000.0)
        val cold = w.launch()
        val age = assertNotNull(cold.site.ageMs)
        val battery = assertNotNull(cold.site.freshness(EnergyNode.BATTERY).ageMs)
        assertTrue(age >= 10 * 60_000)
        val box = ScriptedBox()
        cold.site.connect(box)
        box.open(w.scheduler.nowMs)
        // The box kept running while the app was away.
        box.helloOk(uptimeMs = (keptUptime + 10 * 60_000 + 2_000).toLong(), cloud = null)
        w.run(100.0)
        assertTrue(cold.site.heardFromBox)
        assertEquals(CarrierKind.CACHE, cold.site.carrier)
        assertTrue(abs((cold.site.ageMs ?: 0.0) - age) < 1_000)
        assertTrue(abs((cold.site.freshness(EnergyNode.BATTERY).ageMs ?: 0.0) - battery) < 1_000)
    }

    @Test
    fun anArrivalEqualToWhatIsShownChangesNothing() = runTest {
        val w = KeptHome(this)
        val home = w.launch()
        home.site.connect(SimulatedBox.loopback(w.scheduler))
        w.look(home)
        w.run(3_000.0)
        assertEquals(StampOrigin.BOX, home.nodes.plan.stamped?.origin)
        assertEquals(StampOrigin.BOX, home.prices.window?.origin)
        assertEquals(StampOrigin.BOX, home.nodes.mode.prefsStamp?.origin)

        val confirmed = home.nodes.plan.receivedAtMs
        // What a screen reading these would be redrawn by.
        val read = mutableSetOf<Any>()
        Snapshot.observe(readObserver = { read += it }) {
            home.nodes.plan.stamped
            home.prices.window
            home.nodes.mode.prefsStamp
        }
        assertTrue(read.isNotEmpty())
        val changed = mutableSetOf<Any>()
        val handle = Snapshot.registerApplyObserver { set, _ -> changed.addAll(set) }
        try {
            // The box says it all again, the same.
            val asks = task {
                home.nodes.plan.load()
                home.prices.load()
                home.nodes.mode.loadPrefs()
            }
            w.run(1_000.0)
            asks.value
            Snapshot.sendApplyNotifications()
            assertTrue((changed intersect read).isEmpty())
        } finally {
            handle.dispose()
        }
        // It still counts as the box confirming its plan, for the widget.
        assertTrue((home.nodes.plan.receivedAtMs ?: 0.0) > (confirmed ?: Double.POSITIVE_INFINITY))
    }

    @Test
    fun withNothingKeptThePlanWaitsForAnAnswerBeforeSayingNone() = runTest {
        val w = KeptHome(this)
        val home = w.launch()
        val waiting = home.nodes.planShare.moment(nowMs = w.scheduler.nowMs)
        assertEquals(PlanGlance.State.WAITING, waiting.state)
        assertTrue(waiting.placeholder)
        assertTrue(waiting.summary != NO_PLAN_YET)
        home.site.connect(SimulatedBox.loopback(w.scheduler))
        w.look(home)
        w.run(3_000.0)
        val answered = home.nodes.planShare.moment(nowMs = w.scheduler.nowMs)
        assertEquals(PlanGlance.State.PLAN, answered.state)
        assertNull(answered.ageText)
    }

    @Test
    fun pricesAreKeptOverMidnight() = runTest {
        val w = KeptHome(this)
        val live = w.liveThenKilled().home
        val prices = assertNotNull(live.prices.prices)
        // The next launch is after midnight. The box streams and has not
        // answered for the new day's prices yet.
        val zone = ZoneId.systemDefault()
        val midnight = Instant.ofEpochMilli(w.scheduler.nowMs.toLong()).atZone(zone).toLocalDate().plusDays(1)
            .atStartOfDay(zone).toInstant().toEpochMilli().toDouble()
        w.run(midnight - w.scheduler.nowMs + 30 * 60_000, step = 60_000.0)
        val cold = w.launch()
        cold.prices.activate()
        val box = ScriptedBox()
        cold.site.connect(box)
        box.open(w.scheduler.nowMs)
        box.helloOk(uptimeMs = 60_000, cloud = null, caps = listOf(Contract.CAP_PRICE_SPOT, Contract.CAP_API_PASSTHROUGH))
        box.snap(uptimeMs = 60_000, gridW = 500)
        w.run(1_000.0)
        assertEquals(SessionPhase.STREAMING, cold.site.session.phase)
        assertTrue("price.get" in box.sent)
        // Yesterday's tomorrow is today: the window stays until a new one
        // lands.
        assertEquals(prices, cold.prices.prices)
        assertEquals(StampOrigin.CACHE, cold.prices.window?.origin)
    }

    @Test
    fun theHomeFileIsWrittenOnlyWhenItSaysSomethingNew() = runTest {
        val w = KeptHome(this)
        val home = w.launch()
        home.site.connect(SimulatedBox.loopback(w.scheduler))
        w.look(home)
        w.run(3_000.0)
        w.drain()
        home.site.persistNow(wait = true)
        val first = assertNotNull(w.files.read("home-home"))
        home.site.persistNow(wait = true)
        // Sealed with a fresh nonce each time: the same bytes mean no write.
        assertContentEquals(first, w.files.read("home-home"))
        val kept = assertNotNull(w.files.readJson("home-home")?.let(HomeCache::decode))
        assertEquals(true, kept.hello?.caps?.contains(Contract.CAP_PLAN_DISPATCH))
        assertEquals(true, kept.nodes?.contains(EnergyNode.GRID))
        assertEquals(false, kept.chargers?.value?.points?.isEmpty())
    }
}

class CloudStampTests {
    /**
     * FTW Cloud's prices and chargers reach the models as the cloud's,
     * before the box session has said anything.
     */
    @Test
    fun theCloudsPricesAndCarsAreStampedAsTheClouds() = runTest {
        val w = CloudSite(this)
        w.keepFromEarlierLaunch(gridW = null)
        val t0 = w.at - w.at % 86_400_000
        val prices = w.box.seal(
            CloudWire.MSG_PRICES,
            w.box.header(w.at) + listOf(
                "zone" to Cbor.Text("SE3"), "currency" to Cbor.Text("SEK"), "t0Ms" to Cbor.int(t0), "slotMs" to Cbor.int(900_000),
                "spotMinor" to Cbor.Array(listOf(Cbor.int(42), Cbor.int(40))), "totalMinor" to Cbor.Array(listOf(Cbor.int(118), Cbor.int(115))),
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
        val priceModel = PriceModel(w.site, backgroundScope)
        w.connectCloud()
        w.run(60.0)
        assertEquals(StampOrigin.CLOUD, priceModel.window?.origin)
        assertEquals(118.0, priceModel.prices?.slots?.firstOrNull()?.totalMinor)
        // Left out (A9): the chargers stamped as the cloud's, at 43 % and
        // 2,100 W.
        assertFalse(w.site.heardFromBox)
    }
}

// The files' stored form

/**
 * [e] as Swift's JSONEncoder writes the same value with `.sortedKeys`:
 * keys in order, and a whole number without a fraction. Without
 * `.sortedKeys` JSONEncoder fixes no key order, and kotlinx spells a
 * Double as `7.0` or `1.7917992E12` where JSONEncoder writes `7` and
 * `1791799200000`; both decoders read either. Every name, every nesting,
 * every value and which optionals are left out stay as written.
 */
internal fun swiftText(e: JsonElement): String = when (e) {
    is JsonObject -> e.entries.sortedBy { it.key }.joinToString(",", "{", "}") { (k, v) -> "${JsonPrimitive(k)}:${swiftText(v)}" }
    is JsonArray -> e.joinToString(",", "[", "]") { swiftText(it) }
    is JsonNull -> "null"
    is JsonPrimitive -> when {
        e.isString || e.content == "true" || e.content == "false" -> e.toString()
        else -> BigDecimal(e.content).stripTrailingZeros().toPlainString()
    }
}

/**
 * New on Android (review finding F3): the sealed files a launch opens on
 * are pinned to the JSON Swift's `Codable` writes for the same value. Each
 * test writes a full value and an empty one, compares each with the text
 * the iPhone writes, then reads that text back.
 */
class StoredFormTests {
    private val t = CarTextTests.t

    @Test
    fun aHomeFileIsTheJSONTheIPhoneWrites() {
        val lp = Loadpoint(
            id = "garage", pluggedIn = true, powerW = 7_400.5, socPct = 55.0, socSource = "vehicle",
            charger = Loadpoint.Charger(known = true, available = false, reason = "offline"),
            planWindows = listOf(Loadpoint.Window(t + 3_600_000, t + 7_200_000, null, 7_400.0)),
            schedule = Loadpoint.Schedule(80.0, 300, 420, 20.0, true, 0b0011111, false),
        )
        val home = HomeCache(
            siteId = "home",
            hello = HomeCache.Hello(
                caps = listOf(Contract.CAP_API_PASSTHROUGH, Contract.CAP_PLAN_DISPATCH),
                modes = listOf(ModeInfo("planner_passive_arbitrage", "Passive arbitrage", "Charge cheap.", "primary")),
                box = BoxInfo("box-1", "0.160.0", "Europe/Stockholm"),
                role = Contract.ROLE_OWNER,
                scopes = listOf("ftw.live.read", "ftw.setup.write"),
            ),
            prefs = Stamped(ModeModel.Prefs(0.3, "not_allowed", "planner_passive_arbitrage"), asOfMs = t - 100_000, origin = StampOrigin.BOX),
            prices = Stamped(
                PriceEntry(t - 36_000_000, Prices("SE3", "SEK", listOf(PriceSlot(t - 36_000_000, 900_000.0, 42.0, 118.5)), stale = false, vatPermille = 250), "Europe/Stockholm"),
                asOfMs = t - 50_000,
                origin = StampOrigin.CLOUD,
            ),
            chargers = Stamped(LoadpointsModel.Chargers(listOf(lp), mapOf("garage" to lp.planWindows)), asOfMs = t, origin = StampOrigin.BOX),
            nodes = listOf(EnergyNode.GRID, EnergyNode.SOLAR, EnergyNode.BATTERY, EnergyNode.HOME, EnergyNode.CAR),
        )
        val window = """{"energyWh":7400,"fromMs":1791802800000,"toMs":1791806400000}"""
        val charger = "{" +
            """"boostActive":false,"capacitySource":"","charger":{"available":false,"known":true,"reason":"offline"},""" +
            """"chargingDeclined":false,"commandedKnown":false,"commandedReason":"","goalComplete":false,"gridDeferred":false,""" +
            """"id":"garage","inlinePlan":false,"manualActive":false,"manualRestoreUnconfirmed":false,"manualSaveError":false,""" +
            """"planOutdated":false,"planPending":false,"planWindows":[$window],"pluggedIn":true,"powerW":7400.5,""" +
            """"schedule":{"clockMin":420,"days":31,"finishAtVehicleLimit":false,"recurring":true,"socPct":80,"surplusUnlockPct":20,"timeOfDayMinUTC":300},""" +
            """"sessionWh":0,"socPct":55,"socRetention":"","socSource":"vehicle","surplusOnly":false,"vehicleDriver":"","vehicleStale":false""" +
            "}"
        val swift = "{" +
            """"chargers":{"asOfMs":1791799200000,"origin":"box","value":{"points":[$charger],"windows":{"garage":[$window]}}},""" +
            """"hello":{"box":{"build":"0.160.0","id":"box-1","tz":"Europe/Stockholm"},"caps":["api.passthrough","plan.dispatch"],""" +
            """"modes":[{"key":"planner_passive_arbitrage","label":"Passive arbitrage","tier":"primary","tooltip":"Charge cheap."}],""" +
            """"role":"owner","scopes":["ftw.live.read","ftw.setup.write"]},""" +
            """"nodes":["grid","solar","battery","home","car"],""" +
            """"prefs":{"asOfMs":1791799100000,"origin":"box","value":{"batteryExport":"not_allowed","mappedMode":"planner_passive_arbitrage","safetyK":0.3}},""" +
            """"prices":{"asOfMs":1791799150000,"origin":"cloud","value":{"fromMs":1791763200000,""" +
            """"prices":{"currency":"SEK","slots":[{"durationMs":900000,"spotMinor":42,"startMs":1791763200000,"totalMinor":118.5}],""" +
            """"stale":false,"vatPermille":250,"zone":"SE3"},"timeZone":"Europe/Stockholm"}},""" +
            """"siteId":"home","version":1""" +
            "}"
        assertEquals(swift, swiftText(home.json))
        assertEquals(home, HomeCache.decode(checkNotNull(parseJson(swift))))
        assertEquals(home, HomeCache.decode(checkNotNull(parseJson(home.json.toString()))))

        // Every optional left out: the plan, the forecast and the cars,
        // which the iPhone keeps too, are nil there as well.
        val bare = HomeCache("home")
        assertEquals("""{"siteId":"home","version":1}""", swiftText(bare.json))
        assertEquals(bare, HomeCache.decode(checkNotNull(parseJson("""{"siteId":"home","version":1}"""))))
        // A box with no zone is a hello the iPhone cannot write: BoxInfo's
        // `tz` is not optional.
        assertNull(HomeCache.decode(checkNotNull(parseJson(swift.replace(""","tz":"Europe/Stockholm"}""", "}")))))
    }

    /**
     * New on Android: the cars the home file keeps (`HomeCache.cars`, A4)
     * are the JSON Swift's synthesised `Codable` writes for `[Car]`, every
     * stored property by its name and a nil optional left out.
     */
    @Test
    fun aHomeFileKeepsTheCarsAsTheIPhoneWritesThem() {
        val tesla = Car(
            id = "6f1d2a3b4c5d6e7f8091a2b3c4d5e6f7", name = "Model Y", boxMinted = true, make = "Tesla", vin = "", capacityWh = 76_000.0,
            maxW = 11_000.0, phases = 3, socPermille = 720, socSource = "vehicle", socAgeS = 4_067.0, energySinceWh = 0.0, socEstimate = false,
            chargeLimitPermille = 800, goal = Car.Goal(targetPermille = 800, readyByMin = 420, days = 127, finishAtLimit = false),
            surplusOnly = true, identifiers = listOf("tag:1"), sources = listOf("tesla-ha"),
        )
        val zoe = Car(id = "0a1b2c3d4e5f60718293a4b5c6d7e8f9", name = "Zoe")
        val home = HomeCache("home", cars = Stamped(listOf(tesla, zoe), asOfMs = t, origin = StampOrigin.BOX))
        val swift = "{" +
            """"cars":{"asOfMs":1791799200000,"origin":"box","value":[""" +
            """{"boxMinted":true,"capacityWh":76000,"chargeLimitPermille":800,"energySinceWh":0,""" +
            """"goal":{"days":127,"finishAtLimit":false,"readyByMin":420,"targetPermille":800},"id":"6f1d2a3b4c5d6e7f8091a2b3c4d5e6f7",""" +
            """"identifiers":["tag:1"],"make":"Tesla","maxW":11000,"name":"Model Y","phases":3,"socAgeS":4067,"socEstimate":false,""" +
            """"socPermille":720,"socSource":"vehicle","sources":["tesla-ha"],"surplusOnly":true,"vin":""},""" +
            """{"boxMinted":false,"capacityWh":0,"energySinceWh":0,"id":"0a1b2c3d4e5f60718293a4b5c6d7e8f9","identifiers":[],"make":"",""" +
            """"maxW":0,"name":"Zoe","phases":0,"socEstimate":false,"socSource":"","sources":[],"surplusOnly":false,"vin":""}]},""" +
            """"siteId":"home","version":1""" +
            "}"
        assertEquals(swift, swiftText(home.json))
        assertEquals(home, HomeCache.decode(checkNotNull(parseJson(swift))))
        // A later launch reads them as the cache's.
        assertEquals(StampOrigin.CACHE, HomeCache.decode(checkNotNull(parseJson(swift)))?.asRead?.cars?.origin)
        // A car without a property JSONDecoder needs is no file at all.
        assertNull(HomeCache.decode(checkNotNull(parseJson(swift.replace(""""phases":0,""", "")))))
    }

    @Test
    fun aSnapshotIsTheJSONTheIPhoneWrites() {
        val state = SessionState(
            uptimeMs = 3_600_000.0,
            controlRev = 7uL,
            fields = mapOf(Contract.FID.MODE to 0.0, Contract.FID.GRID_W to 512.5),
            sources = mapOf("p1meter" to Source("meter", "P1 meter", 3_599_800.0, 10_000.0, SourceState.LIVE)),
            dispatchBlockedBy = listOf("site_meter_stale"),
            dict = mapOf(Contract.FID.MODE to FieldDef("mode", null, null), Contract.FID.GRID_W to FieldDef("grid_w", "W", "p1meter")),
        )
        val snapshot = CachedSnapshot("home", t, state)
        // Integer keys as text, as JSONEncoder writes a dictionary keyed by
        // Int; a field the box computes itself names no unit and no source.
        val swift = "{" +
            """"controlRev":7,"dict":{"1":{"name":"mode"},"2":{"name":"grid_w","srcId":"p1meter","unit":"W"}},""" +
            """"dispatchBlockedBy":["site_meter_stale"],"fields":{"1":0,"2":512.5},"savedAtMs":1791799200000,"siteId":"home",""" +
            """"sources":{"p1meter":{"kind":"meter","lastOkMs":3599800,"name":"P1 meter","staleAfterMs":10000,"state":"live"}},""" +
            """"uptimeMs":3600000""" +
            "}"
        assertEquals(swift, swiftText(snapshot.json))
        assertEquals(snapshot, CachedSnapshot.decode(checkNotNull(parseJson(swift))))
        assertEquals(snapshot, CachedSnapshot.decode(checkNotNull(parseJson(snapshot.json.toString()))))

        val empty = CachedSnapshot("home", t, SessionState())
        val bare = """{"controlRev":0,"dict":{},"dispatchBlockedBy":[],"fields":{},"savedAtMs":1791799200000,"siteId":"home","sources":{},"uptimeMs":0}"""
        assertEquals(bare, swiftText(empty.json))
        assertEquals(empty, CachedSnapshot.decode(checkNotNull(parseJson(bare))))
    }

    @Test
    fun aCloudCacheIsTheJSONTheIPhoneWrites() {
        val pk = byteArrayOf(4, 1, 2, 3)
        val boot = byteArrayOf(9, 8, 7, 6)
        val identity = CloudIdentity(pk, boot, sources = mapOf("m" to "p1meter"), loadpoints = mapOf("l" to "garage"), cars = mapOf("o-c1" to "c1"))
        val cache = CloudCache(identity, CloudHome.Offset(boot, offsetMs = 1_788_199_200_000, learnedAtMs = 1_791_799_200_000))
        val home = CloudWire.homeId(pk)
        // The home id is stored as computed from the key, and `[UInt8]` is
        // an array of numbers.
        val swift = "{" +
            """"identity":{"boot":[9,8,7,6],"cars":{"o-c1":"c1"},"home":"$home","loadpoints":{"l":"garage"},"pk":[4,1,2,3],"sources":{"m":"p1meter"}},""" +
            """"offset":{"boot":[9,8,7,6],"learnedAtMs":1791799200000,"offsetMs":1788199200000}""" +
            "}"
        assertEquals(swift, swiftText(cache.json))
        assertEquals(cache, CloudCache.decode(checkNotNull(parseJson(swift))))
        assertEquals(cache, CloudCache.decode(checkNotNull(parseJson(cache.json.toString()))))

        // An older build kept no cars, and no anchor has been learned yet.
        val first = CloudCache(CloudIdentity(pk, boot), null)
        val bare = """{"identity":{"boot":[9,8,7,6],"home":"$home","loadpoints":{},"pk":[4,1,2,3],"sources":{}}}"""
        assertEquals(bare, swiftText(first.json))
        assertEquals(first, CloudCache.decode(checkNotNull(parseJson(bare))))
    }
}

/** `PlanWord.noPlanYet` in English: the word is internal to :shared. */
private const val NO_PLAN_YET = "No plan from your box yet"
