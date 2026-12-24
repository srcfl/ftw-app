package energy.ftw.kit.state

import energy.ftw.demo.DemoCar
import energy.ftw.demo.DemoCars
import energy.ftw.demo.LoopbackCarrier
import energy.ftw.demo.SimulatedBox
import energy.ftw.demo.SimulatedHouse
import energy.ftw.demo.opaque
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarCharge
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.format.level
import energy.ftw.kit.format.shownName
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.CarIdentifiedBy
import energy.ftw.wire.protocol.CarSocSource
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The model half of CarWireTests in CarsTests.swift: the car's level is the
 * car's own and says how old it is. The wire half (the registry's names, a
 * car and a charger's car as the box writes them, a minted id) is in
 * `:wire`'s CarsTests.kt; `CarField`'s and the watch's names
 * (`WatchGlance.CarSource`) come with the watch, which is the iPhone's.
 */
class CarWireTests {
    companion object {
        /**
         * Fredrik's box on 17 October 2026, its VIN left out: the Tesla, an
         * hour old from Home Assistant, with nothing delivered since.
         */
        const val HOME_BOX: String =
            """{"cars":[{"id":"264348898b35373ce3d9c9473fae9704","box_minted":true,"name":"Car 1","make":"Tesla","capacity_wh":76000,""" +
                """"soc_permille":720,"soc_source":"vehicle","soc_age_s":4067,"energy_since_wh":0,"soc_estimate":false,"charge_limit_permille":800,""" +
                """"goal":{"target_permille":800,"ready_by_min":420,"days":127,"finish_at_limit":false},"surplus_only":false,"sources":["tesla-ha"]}],"removed":null}"""
    }

    @Test
    fun theHomeBoxsCarReadsAsTheCarsOwnLevelAnHourOld() {
        AppWords.withLanguage(Language.EN) {
            val wire = assertNotNull(parseJson(HOME_BOX.encodeToByteArray()))
            val car = assertNotNull(wire["cars"]?.array?.firstOrNull()?.let(Car::fromJson))
            assertEquals("264348898b35373ce3d9c9473fae9704", car.id)
            assertTrue(car.boxMinted)
            assertEquals("Car 1", car.shownName)
            assertEquals(76_000.0, car.capacityWh)
            assertEquals(listOf("tesla-ha"), car.sources)
            assertEquals(Car.Goal(targetPermille = 800, readyByMin = 420, days = 127, finishAtLimit = false), car.goal)
            val read = CarTextTests.t
            val level = assertNotNull(car.level(answeredAtMs = read))
            assertEquals(72.0, level.pct)
            assertEquals(CarSocSource.VEHICLE, level.source)
            assertFalse(level.estimate)
            assertEquals(read - 4_067_000, level.atMs)
            // Never fake live: an old reading says how old it is, and stays
            // the car's own while nothing has flowed.
            assertEquals("72 %", CarText.percent(level))
            assertEquals("from the car · 1 h ago", CarText.origin(level, read, CarTextTests.stockholm))
            assertEquals("from the car · 4 h ago", CarText.origin(level, read + 3 * 3_600_000, CarTextTests.stockholm))
            // The car's limit is said only where it keeps FTW from the goal.
            assertEquals("The car stops at 80 %, under its goal.", CarText.limit(car, goalPct = 90.0))
            assertNull(CarText.limit(car, goalPct = 80.0))
            assertNull(CarText.limit(car, goalPct = null))
            // Off the charger, the next thing that happens.
            val goal = CarsModel.schedule(assertNotNull(car.goal), read, CarTextTests.stockholm)
            val next = assertNotNull(CarText.unplugged(goal, levelPct = 72.0, nowMs = read, zone = CarTextTests.stockholm))
            assertTrue(next.startsWith("Plug it in, and it is charged by "))
            assertTrue(next.endsWith(" 07:00."))
            assertEquals("It has reached its goal.", CarText.unplugged(goal, levelPct = 80.0, nowMs = read, zone = CarTextTests.stockholm))
            assertNull(CarText.unplugged(null, levelPct = 72.0, nowMs = read, zone = CarTextTests.stockholm))
            assertEquals(EVText.Level.Origin.CAR_EARLIER, level.asLevel(read).origin)
            assertEquals("vehicle", level.legacySource)
        }
    }

    @Test
    fun anEstimateSaysWhatFlowedSinceTheReading() {
        AppWords.withLanguage(Language.EN) {
            val zone = CarTextTests.stockholm
            val read = CarTextTests.t
            val at = read - 2 * 3_600_000
            var car = Car(
                id = Car.mintId(), name = "", make = "Tesla", socPermille = 220, socSource = "vehicle", socAgeS = (read - at) / 1000,
                energySinceWh = 6_000.0, socEstimate = true,
            )
            val level = assertNotNull(car.level(answeredAtMs = read))
            assertEquals("≈ 22 %", CarText.percent(level))
            assertEquals("from the car ${AppWords.clock(at, zone)} + 6.0 kWh", CarText.origin(level, read, zone))
            assertEquals(EVText.Level.Origin.ESTIMATED, level.asLevel(read).origin)
            assertEquals("inferred", level.legacySource)
            assertEquals("Tesla", car.shownName)

            car = car.copy(socSource = "assumed", socAgeS = null)
            val assumed = assertNotNull(car.level(answeredAtMs = read))
            assertTrue(assumed.estimate && assumed.atMs == null)
            assertEquals("assumed at plug-in", CarText.origin(assumed, read, zone))
            assertEquals("assumed", assumed.legacySource)

            car = car.copy(socSource = "manual", socEstimate = false, socAgeS = 20.0 * 60, energySinceWh = 0.0)
            val set = assertNotNull(car.level(answeredAtMs = read))
            assertEquals("set by hand · 20 min ago", CarText.origin(set, read, zone))
            assertEquals(EVText.Level.Origin.YOU, set.asLevel(read).origin)

            car = car.copy(socPermille = null)
            assertNull(car.level(answeredAtMs = read))
        }
    }

    /** The charger half; the result's car and charger are read in `:wire`'s test of the same name. */
    @Test
    fun aChargerNamesItsCarAndTheResultCarriesIt() {
        val json = """{"id":"easee","driver_name":"easee","plugged_in":true,"max_charge_w":11000,"session":"s9","car_identified_by":"asking",""" +
            """"choose":["6f1d2a3b4c5d6e7f8091a2b3c4d5e6f7","0a1b2c3d4e5f60718293a4b5c6d7e8f9"],"soc_source":"unknown"}"""
        val lp = Loadpoint.from(assertNotNull(parseJson(json.encodeToByteArray())))
        val c = assertNotNull(lp.chargerCar)
        assertTrue(c.asking && c.carId.isEmpty() && c.session == "s9")
        assertEquals(2, c.choose.size)
        assertNull(lp.socPct)
        AppWords.withLanguage(Language.EN) {
            assertEquals("On Easee · 11 kW max", CarText.charger(lp))
        }
        // Nothing plugged in names no car, whatever the fields say.
        val out = Loadpoint.from(assertNotNull(parseJson("""{"id":"easee","plugged_in":false,"car_id":"x"}""".encodeToByteArray())))
        assertNull(out.chargerCar)
    }

    /** The goal's days; the minted id is checked in `:wire`'s test of the same name. */
    @Test
    fun aMintedIDIsOneTheBoxTakes() {
        // A goal's days: once is 0, every day all seven.
        assertEquals(0, CarsModel.goalDays(recurring = false, days = 0b0011111))
        assertEquals(127, CarsModel.goalDays(recurring = true, days = 0))
        assertEquals(0b0011111, CarsModel.goalDays(recurring = true, days = 0b0011111))
    }
}

/**
 * The car list against the demo box: a Core with cars, and one from
 * before. The widgets' and the watch's record of the cars (`CarShare.entry`,
 * `CarEntry`) comes with A9; the lines of these tests that read it are left
 * out, and every other line is kept.
 */
class CarsFlowTests {
    class Rig(
        val test: TestScope,
        cars: DemoCars,
        car: DemoCar? = null,
        cloud: Boolean = false,
        nowMs: Double = CarTextTests.t,
    ) {
        val scheduler = ManualScheduler(nowMs)
        var box: SimulatedBox? = null
            private set
        val app: AppModel = AppModel(
            MemoryStore(), files = null, passkeys = null, scope = test.backgroundScope, scheduler = scheduler,
            build = "test", ua = "test", makeSocket = noSockets,
            demo = { s ->
                val box = SimulatedBox(s, SimulatedHouse(timeZone = CarTextTests.stockholm))
                box.resultDelayMs = 300.0
                car?.apply(box.house, nowMs = s.nowMs)
                cars.apply(box, nowMs = s.nowMs)
                box.linkedToCloud = cloud
                this.box = box
                LoopbackCarrier(box, s)
            },
        )

        fun start(): Pair<HomeModels, SimulatedBox> {
            app.startDemo()
            val home = assertNotNull(app.home)
            home.loadpoints.activate()
            home.cars.activate()
            return home to assertNotNull(box)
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

        /** Run one command to its end on the manual clock. */
        fun settle(ms: Double = 3_000.0, work: suspend () -> Unit) {
            val task = test.task(work)
            run(ms)
            task.value
        }
    }

    private fun carReads(box: SimulatedBox): Int = box.receivedRequests.count { it == "GET /api/cars" }

    @Test
    fun anOldBoxKeepsTheChargerAsTheCarAndIsNeverAskedForCars() = runTest {
        val rig = Rig(this, DemoCars.OLD)
        val (home, box) = rig.start()
        rig.run(2_000.0)
        assertFalse(home.cars.keepsCars)
        assertEquals(0, carReads(box))
        assertTrue(home.cars.cars.isEmpty())
        val lp = assertNotNull(home.loadpoints.points.firstOrNull())
        assertNull(lp.chargerCar)
        // Today's view: the charger's level, as before.
        assertEquals(EVText.Level.Origin.ASSUMED, home.loadpoints.level(lp)?.origin)
        assertEquals(20.0, home.loadpoints.level(lp)?.pct)
    }

    /**
     * The cable is out and the charger knows no car, yet the car shows
     * with its last level and how old it is. Read once after hello, and
     * not again while nothing moves.
     */
    @Test
    fun aCarWithTheCableOutShowsItsLastLevelAndAge() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this, DemoCars.AWAY)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            assertTrue(home.cars.keepsCars)
            assertEquals(1, carReads(box))
            val car = assertNotNull(home.cars.cars.firstOrNull())
            assertEquals("Model Y", car.shownName)
            assertNull(home.cars.charger(of = car))
            assertEquals(false, home.loadpoints.points.firstOrNull()?.pluggedIn)
            val level = assertNotNull(home.cars.level(car))
            assertEquals(72.0, level.pct)
            assertEquals("from the car · 1 h ago", CarText.origin(level, rig.scheduler.nowMs, CarTextTests.stockholm))
            // "Is the car ready?" says where the car stands, with its level.
            val answer = home.loadpoints.answer(locked = false)
            assertEquals(CarAnswer.Gist.UNPLUGGED, answer.gist)
            assertTrue("Model Y: 72 % · from the car · 1 h ago" in answer.details)

            // No timer asks again.
            rig.run(120_000.0, step = 1_000.0)
            assertEquals(1, carReads(box))
        }
    }

    @Test
    fun theCarOnTheChargerShowsItsOwnLevelThere() = runTest {
        val rig = Rig(this, DemoCars.ONE, car = DemoCar.CAR)
        val (home, box) = rig.start()
        rig.run(2_000.0)
        val lp = assertNotNull(home.loadpoints.points.firstOrNull())
        assertEquals(DemoCars.MODEL_Y, lp.chargerCar?.carId)
        assertEquals(CarIdentifiedBy.ONLY, lp.chargerCar?.by)
        val car = assertNotNull(home.cars.car(on = lp))
        assertEquals("garage", home.cars.charger(of = car)?.id)
        assertEquals(car.id, home.cars.ordered.firstOrNull()?.id)
        assertEquals(CarSocSource.VEHICLE, home.cars.level(car)?.source)
        assertEquals(64.0, home.loadpoints.level(lp)?.pct)
        assertEquals(EVText.Level.Origin.CAR, home.loadpoints.level(lp)?.origin)
        // The plan the box pushes when it replans names the car.
        box.replan()
        rig.run(1_000.0)
        assertEquals(DemoCars.MODEL_Y, home.site.session.plan?.chargers?.firstOrNull()?.carId)
        // Read once after hello; the first read of the chargers asks nothing
        // more, and nor does the replan's push of the same car.
        assertEquals(1, carReads(box))
    }

    /**
     * A car no source reads is asked about once per plug-in, until someone
     * says its level; the next plug-in asks again.
     */
    @Test
    fun aCarThatReportsNoLevelIsAskedAboutOncePerPlugIn() = runTest {
        val rig = Rig(this, DemoCars.SILENT)
        val (home, box) = rig.start()
        assertNull(home.cars.levelAsk(asked = ""))
        rig.run(2_000.0)
        val car = assertNotNull(home.cars.cars.firstOrNull())
        assertTrue(home.cars.needsLevel(car))
        val ask = assertNotNull(home.cars.levelAsk(asked = ""))
        assertEquals(car.id, ask.carId)
        assertEquals(home.loadpoints.points.firstOrNull()?.chargerCar?.session, ask.session)
        val asked = ask.addedTo("")
        assertNull(home.cars.levelAsk(asked))
        // Asked is not answered: the car's page still asks.
        assertTrue(home.cars.needsLevel(car))

        rig.settle(2_000.0) { home.cars.setLevel(car, pct = 45.0) }
        val told = assertNotNull(home.cars.cars.firstOrNull())
        assertEquals(45.0, home.cars.level(told)?.pct)
        assertFalse(home.cars.needsLevel(told))
        assertNull(home.cars.levelAsk(asked = ""))

        box.setCarPluggedIn(false)
        home.loadpoints.reread()
        rig.run(2_000.0)
        assertFalse(home.cars.needsLevel(assertNotNull(home.cars.cars.firstOrNull())))
        box.setCarPluggedIn(true)
        home.loadpoints.reread()
        rig.run(12_000.0)
        assertNotEquals(ask.session, assertNotNull(home.cars.levelAsk(asked)).session)
    }

    /**
     * A car with a source may report by itself, so nothing opens over the
     * home; its page asks until it does. A car that reported is not asked
     * about, nor one the box cannot name.
     */
    @Test
    fun onlyACarNothingReadsIsAskedAboutOverTheHome() = runTest {
        val guessed = Rig(this, DemoCars.ONE)
        val (one, _) = guessed.start()
        guessed.run(2_000.0)
        assertTrue(one.cars.needsLevel(assertNotNull(one.cars.cars.firstOrNull())))
        assertNull(one.cars.levelAsk(asked = ""))

        val read = Rig(this, DemoCars.ONE, car = DemoCar.CAR)
        val (two, _) = read.start()
        read.run(2_000.0)
        assertFalse(two.cars.needsLevel(assertNotNull(two.cars.cars.firstOrNull())))

        val asking = Rig(this, DemoCars.ASKING)
        val (three, _) = asking.start()
        asking.run(2_000.0)
        assertNull(three.cars.levelAsk(asked = ""))
    }

    /** The plug-ins asked about: the newest eight, none twice. */
    @Test
    fun thePlugInsAskedAboutStayFew() {
        val asked = (1..10).fold("") { all, i -> CarsModel.LevelAsk(session = "s$i", carId = "c").addedTo(all) }
        assertEquals("s3,s4,s5,s6,s7,s8,s9,s10", asked)
        assertEquals("s4,s5,s6,s7,s8,s9,s10,s3", CarsModel.LevelAsk(session = "s3", carId = "c").addedTo(asked))
    }

    /** Two cars and no answer: the charger asks, and one tap names the car. */
    @Test
    fun twoCarsWithNoAnswerAskAndOneTapNamesTheCar() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this, DemoCars.ASKING)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val lp = assertNotNull(home.cars.asking.firstOrNull())
            assertEquals(listOf("Model Y", "Zoe"), home.cars.choices(lp).map { it.shownName })
            assertTrue(home.cars.unnamed(lp))
            // An unnamed car's level is never a number.
            assertNull(home.loadpoints.level(lp))

            val tap = task { home.cars.choose(lp, carId = DemoCars.ZOE) }
            rig.run(100.0)
            assertEquals(CarsModel.Choice(carId = DemoCars.ZOE), home.cars.choice["garage"])
            assertEquals("Sending your choice…", home.cars.choiceText(assertNotNull(home.cars.choice["garage"])).text)
            rig.run(200.0)
            assertEquals(true, home.cars.choice["garage"]?.acked)
            rig.run(2_000.0)
            tap.value
            assertEquals(Contract.OP_SESSION_CAR_SET, box.receivedCommands.last())
            val c = assertNotNull(home.cars.choice["garage"])
            assertEquals(CarsModel.Choice.Result.Applied, c.result)
            assertEquals("FTW now plans for Zoe.", home.cars.choiceText(c).text)
            assertTrue(home.cars.choiceReceipt(c).confirmed)
            val named = assertNotNull(home.loadpoints.points.firstOrNull())
            assertEquals(DemoCars.ZOE, named.chargerCar?.carId)
            assertEquals(CarIdentifiedBy.TAP, named.chargerCar?.by)
            assertTrue(home.cars.asking.isEmpty())
            assertEquals("Zoe", home.cars.car(on = named)?.shownName)
            assertEquals(20.0, home.loadpoints.level(named)?.pct)
        }
    }

    @Test
    fun noneOfTheseMakesAVisitorAndAnEndedPlugInIsRefused() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this, DemoCars.ASKING)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val lp = assertNotNull(home.cars.asking.firstOrNull())
            // The car leaves before the tap lands: the box refuses it.
            box.setCarPluggedIn(false)
            box.setCarPluggedIn(true)
            rig.settle { home.cars.choose(lp, carId = DemoCars.MODEL_Y) }
            assertEquals(CarsModel.Choice.Result.Refused("That plug-in has ended."), home.cars.choice["garage"]?.result)

            rig.run(2_000.0)
            val again = assertNotNull(home.cars.asking.firstOrNull())
            val tap = task { home.cars.choose(again, carId = null) }
            rig.run(2_000.0)
            tap.value
            val c = assertNotNull(home.cars.choice["garage"])
            assertEquals(CarsModel.Choice.Result.Applied, c.result)
            assertEquals("FTW now charges it as a visitor's car.", home.cars.choiceText(c).text)
            assertEquals(CarIdentifiedBy.NONE, home.loadpoints.points.firstOrNull()?.chargerCar?.by)
        }
    }

    @Test
    fun theGoalAndTheLevelAreTheCarsOwn() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this, DemoCars.TWO)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val tesla = assertNotNull(home.cars.car(DemoCars.MODEL_Y))
            val zoe = assertNotNull(home.cars.car(DemoCars.ZOE))

            // A goal for the car that is away: kept on the car.
            rig.settle { home.cars.saveGoal(zoe, socPct = 60.0, clock = 6 * 60 + 30, recurring = true, days = 0b0011111) }
            assertEquals(Contract.OP_CAR_GOAL_SET, box.receivedCommands.last())
            assertEquals(LoadpointsModel.GoalSave.Saved, home.cars.goalSave[zoe.id])
            assertEquals(Car.Goal(targetPermille = 600, readyByMin = 390, days = 0b0011111, finishAtLimit = false), home.cars.car(zoe.id)?.goal)
            assertEquals(390, box.cars?.firstOrNull { it.id == zoe.id }?.goal?.readyByMin)

            // A goal for the car on the charger plans that charger.
            rig.settle { home.cars.saveGoal(tesla, socPct = 90.0, clock = 7 * 60, recurring = false, days = 0) }
            assertEquals(Car.Goal(targetPermille = 900, readyByMin = 420, days = 0, finishAtLimit = false), home.cars.car(tesla.id)?.goal)
            assertEquals(0.9, box.house.schedule?.socFraction)
            assertEquals(false, box.house.schedule?.recurring)

            rig.settle { home.cars.removeGoal(zoe) }
            assertEquals(LoadpointsModel.GoalSave.Removed, home.cars.goalSave[zoe.id])
            assertNull(home.cars.car(zoe.id)?.goal)

            // The level, as the car's own: set by hand, now.
            val level = task { home.cars.setLevel(zoe, pct = 55.0) }
            rig.run(100.0)
            assertEquals(EVText.Step(EVText.Step.Ask.Level(55.0)), home.cars.levelStep[zoe.id])
            assertEquals(55.0, home.cars.chosenLevel(zoe))
            rig.run(2_000.0)
            level.value
            assertEquals(Contract.OP_CAR_SOC_SET, box.receivedCommands.last())
            assertEquals(EVText.Step.Result.Applied(0.55), home.cars.levelStep[zoe.id]?.result)
            val after = assertNotNull(home.cars.car(zoe.id)?.let { home.cars.level(it) })
            assertEquals(55.0, after.pct)
            assertEquals(CarSocSource.MANUAL, after.source)
            assertEquals("set by hand · just now", CarText.origin(after, rig.scheduler.nowMs, CarTextTests.stockholm))
        }
    }

    @Test
    fun theOwnerKeepsTheListAddRenameCapacitySourcesRemove() = runTest {
        val rig = Rig(this, DemoCars.ONE)
        val (home, box) = rig.start()
        rig.run(2_000.0)
        assertTrue(home.cars.canEdit)
        val tesla = assertNotNull(home.cars.car(DemoCars.MODEL_Y))

        rig.settle { home.cars.update(tesla, name = "  Teslan ", capacityWh = 75_000.0) }
        assertEquals(CarsModel.Edit.Saved, home.cars.edit[tesla.id])
        assertEquals("Teslan", home.cars.car(tesla.id)?.name)
        assertEquals(75_000.0, home.cars.car(tesla.id)?.capacityWh)

        // The power and the phases go together; a rename leaves them alone.
        assertEquals(CarCharge(11_040, 3), home.cars.car(tesla.id)?.let { CarCharge(it) })
        rig.settle { home.cars.update(tesla, charge = CarCharge(7_360, 2)) }
        assertEquals(CarCharge(7_360, 2), home.cars.car(tesla.id)?.let { CarCharge(it) })
        assertEquals("Teslan", home.cars.car(tesla.id)?.name)
        rig.settle { home.cars.update(tesla, charge = CarCharge.unset) }
        assertEquals(CarCharge.unset, home.cars.car(tesla.id)?.let { CarCharge(it) })

        // The sources this box could bind: the car's, then the box's others.
        assertEquals("tesla-ha", home.cars.sourceChoices(tesla).firstOrNull())
        rig.settle { home.cars.update(tesla, sources = emptyList()) }
        assertEquals(emptyList(), home.cars.car(tesla.id)?.sources)

        rig.settle { home.cars.add(name = "Zoe", capacityWh = 52_000.0) }
        assertEquals(CarsModel.Edit.Saved, home.cars.edit[CarsModel.NEW_CAR_KEY])
        val zoe = assertNotNull(home.cars.cars.firstOrNull { it.name == "Zoe" })
        assertTrue(Car.isId(zoe.id))
        assertEquals(52_000.0, zoe.capacityWh)
        assertEquals(CarCharge.unset, CarCharge(zoe))

        rig.settle { home.cars.remove(zoe) }
        assertEquals(CarsModel.Edit.Removed, home.cars.edit[zoe.id])
        assertNull(home.cars.car(zoe.id))
        assertEquals(listOf(zoe.id), box.removed)
        assertEquals(listOf(Contract.OP_CAR_REMOVE), box.receivedCommands.takeLast(1))
    }

    /**
     * FTW Cloud's car class moves a car's level as the box sends it: newer
     * than the box's last answer here, and only for a car the list has.
     */
    @Test
    fun theCloudsCarClassMovesTheLevel() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this, DemoCars.TWO, car = DemoCar.CAR)
            val (home, _) = rig.start()
            rig.run(2_000.0)
            val read = assertNotNull(home.cars.readAtMs)
            val before = assertNotNull(home.cars.car(DemoCars.ZOE))
            // Ten minutes on, the Tesla reports 66 % through the cloud.
            val at = read + 600_000
            val tesla = Car(id = DemoCars.MODEL_Y, name = "", socPermille = 660, socSource = CarSocSource.VEHICLE.raw, socAgeS = 20.0)
            val stranger = Car(id = Car.mintId(), name = "", socPermille = 300, socSource = "vehicle", socAgeS = 1.0)
            home.cars.take(cloud = Stamped(listOf(tesla, stranger), at, StampOrigin.CLOUD))
            val level = assertNotNull(home.cars.car(DemoCars.MODEL_Y)?.let { home.cars.level(it) })
            assertEquals(66.0, level.pct)
            assertEquals(at - 20_000, level.atMs)
            assertEquals(StampOrigin.CLOUD, home.cars.stamp?.origin)
            // The list keeps its own cars and names; a car it has not read
            // is not added from the cloud, which names nothing.
            assertEquals(listOf(DemoCars.MODEL_Y, DemoCars.ZOE), home.cars.cars.map { it.id })
            assertEquals("Model Y", home.cars.car(DemoCars.MODEL_Y)?.name)
            // The car the cloud did not mention keeps its reading's time.
            val zoe = assertNotNull(home.cars.car(DemoCars.ZOE))
            assertEquals(before.level(answeredAtMs = read)?.atMs, home.cars.level(zoe)?.atMs)
            // An older copy changes nothing.
            val old = tesla.copy(socPermille = 500)
            home.cars.take(cloud = Stamped(listOf(old), read - 1_000, StampOrigin.CLOUD))
            assertEquals(66.0, home.cars.car(DemoCars.MODEL_Y)?.let { home.cars.level(it) }?.pct)
        }
    }

    /**
     * Never fake live: a plugged-in car the box cannot name has no level on
     * Now or in the car's node, and never borrows another car's; its
     * charger still has a way in.
     */
    @Test
    fun aVisitorNeverShowsAnotherCarsLevel() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this, DemoCars.ASKING)
            val (home, _) = rig.start()
            rig.run(2_000.0)
            assertNull(home.loadpoints.carLevel)
            assertNull(home.cars.shownCar)
            assertNull(NowFlow.readings(home.site, home.loadpoints).firstOrNull { it.node == EnergyNode.CAR }?.levelPct)
            val lp = assertNotNull(home.cars.asking.firstOrNull())
            rig.settle { home.cars.choose(lp, carId = null) }
            assertEquals(listOf("garage"), home.cars.visitors.map { it.id })
            assertNull(home.loadpoints.carLevel)
            assertNull(home.cars.shownCar)

            // With every cable out, the first car's last level shows.
            val away = Rig(this, DemoCars.AWAY)
            val (other, _) = away.start()
            away.run(2_000.0)
            assertEquals(72.0, other.loadpoints.carLevel?.pct)
            assertEquals(DemoCars.MODEL_Y, other.cars.shownCar?.id)
            assertEquals(72.0, NowFlow.readings(other.site, other.loadpoints).firstOrNull { it.node == EnergyNode.CAR }?.levelPct)
        }
    }

    /**
     * The notification's table keeps the box's order, whichever car is
     * plugged in, so a category's buttons always mean the same cars.
     */
    @Test
    fun theNotificationTableKeepsTheBoxsOrder() = runTest {
        val rig = Rig(this, DemoCars.ASKING)
        val (home, _) = rig.start()
        rig.run(2_000.0)
        val lp = assertNotNull(home.cars.asking.firstOrNull())
        rig.settle { home.cars.choose(lp, carId = DemoCars.ZOE) }
        assertEquals(listOf(DemoCars.ZOE, DemoCars.MODEL_Y), home.cars.ordered.map { it.id })
        assertEquals(listOf(DemoCars.MODEL_Y, DemoCars.ZOE), home.site.carNames.map { it.id })
        val table = mapOf(SimulatedBox.opaque(DemoCars.ZOE) to DemoCars.ZOE, SimulatedBox.opaque(DemoCars.MODEL_Y) to DemoCars.MODEL_Y)
        val cars = SiteModel.cloudCars(home.site.carNames, table)
        assertEquals(listOf(DemoCars.MODEL_Y, DemoCars.ZOE), cars?.map { it.id })
        assertEquals(listOf(SimulatedBox.opaque(DemoCars.MODEL_Y), SimulatedBox.opaque(DemoCars.ZOE)), cars?.map { it.opaque })
        assertNull(SiteModel.cloudCars(home.site.carNames, null))
        // A car the table lacks is left out until it is asked for again.
        assertEquals(listOf(DemoCars.ZOE), SiteModel.cloudCars(home.site.carNames, mapOf(SimulatedBox.opaque(DemoCars.ZOE) to DemoCars.ZOE))?.map { it.id })
    }

    /**
     * A car added after hello is missing from FTW Cloud's table: the app
     * asks for hello again, without a sub, and the stream runs on.
     */
    @Test
    fun aNewCarAsksForTheCloudTableAgainOnce() = runTest {
        val rig = Rig(this, DemoCars.ONE, cloud = true)
        val (home, box) = rig.start()
        rig.run(2_000.0)
        assertEquals(listOf(DemoCars.MODEL_Y), home.site.session.cloud?.cars?.values?.sorted())
        assertEquals(1, box.hellos)
        val subs = box.subs
        rig.settle { home.cars.add(name = "Zoe", capacityWh = 52_000.0) }
        rig.run(1_000.0)
        val zoe = assertNotNull(home.cars.cars.firstOrNull { it.name == "Zoe" })
        assertEquals(2, box.hellos)
        assertEquals(subs, box.subs)
        assertEquals(SessionPhase.STREAMING, home.site.session.phase)
        assertEquals(true, home.site.session.cloud?.cars?.values?.contains(zoe.id))
        // The table now has every car: nothing more to ask.
        rig.settle {
            try {
                home.cars.load()
            } catch (_: Exception) {
            }
        }
        assertEquals(2, box.hellos)
    }

    @Test
    fun aGoalToTheCarsLimitStaysOneAndARetriedAddKeepsItsID() = runTest {
        val rig = Rig(this, DemoCars.ONE)
        val (home, box) = rig.start()
        rig.run(2_000.0)
        val tesla = assertNotNull(home.cars.car(DemoCars.MODEL_Y))
        rig.settle { home.cars.saveGoal(tesla, socPct = 100.0, clock = 7 * 60, recurring = true, days = 0x7F, finishAtLimit = true) }
        assertEquals(true, home.cars.car(tesla.id)?.goal?.finishAtLimit)

        // A box that never answers: the add is not confirmed, and the next
        // try sends the same id.
        box.neverConfirm = true
        rig.settle(40_000.0) { home.cars.add(name = "Zoe", capacityWh = 52_000.0) }
        box.neverConfirm = false
        rig.settle { home.cars.add(name = "Zoe", capacityWh = 52_000.0) }
        assertEquals(1, home.cars.cars.count { it.name == "Zoe" })
        assertEquals(1, box.cars?.count { it.name == "Zoe" })
    }

    /**
     * The box adds the car after the app stopped waiting for its answer.
     * The same add again is that car; another car is one of its own.
     */
    @Test
    fun anotherCarGetsItsOwnIDAfterAnAddTheBoxNeverConfirmed() = runTest {
        val rig = Rig(this, DemoCars.ONE)
        val (home, box) = rig.start()
        rig.run(2_000.0)
        box.resultDelayMs = 20_000.0
        repeat(2) {
            rig.settle(25_000.0) { home.cars.add(name = "Volvo", capacityWh = 70_000.0) }
            assertNotEquals(CarsModel.Edit.Saved, home.cars.edit[CarsModel.NEW_CAR_KEY])
            assertEquals(listOf("Volvo"), box.cars?.drop(1)?.map { it.name })
        }
        box.resultDelayMs = 300.0
        rig.settle { home.cars.add(name = "Zoe", capacityWh = 52_000.0) }
        assertEquals(CarsModel.Edit.Saved, home.cars.edit[CarsModel.NEW_CAR_KEY])
        assertEquals(listOf("Volvo", "Zoe"), box.cars?.drop(1)?.map { it.name })
        assertEquals(listOf(70_000.0, 52_000.0), box.cars?.drop(1)?.map { it.capacityWh })
    }

    /**
     * An old box refuses the car ops it does not know, and the words say
     * what happens now.
     */
    @Test
    fun aRefusedCarOpSaysWhatHappensNow() {
        AppWords.withLanguage(Language.EN) {
            val r = CmdResult(cmdId = "c", state = CmdResult.State.REJECTED, errorCode = "E_PRECONDITION", errorArgs = mapOf("reason" to Cbor.Text("elsewhere")))
            assertEquals("That car is on another charger.", CarText.refusal(r))
            assertEquals("Another car already has that VIN or tag.", CarText.refusal(CmdResult(cmdId = "c", state = CmdResult.State.REJECTED, errorCode = "E_DUPLICATE")))
            assertEquals(
                "FTW no longer has this car.",
                CarText.refusal(CmdResult(cmdId = "c", state = CmdResult.State.REJECTED, errorCode = "E_NOT_FOUND", errorArgs = mapOf("reason" to Cbor.Text("car")))),
            )
        }
        // New on Android: an unavailable subsystem other than the cars says
        // what any op says, as Swift's `case … where` falls through.
        AppWords.withLanguage(Language.EN) {
            val other = CmdResult(cmdId = "c", state = CmdResult.State.REJECTED, errorCode = "E_UNAVAILABLE", errorArgs = mapOf("subsystem" to Cbor.Text("x")))
            assertNotEquals("Your box does not keep cars yet. It may need an update.", CarText.refusal(other))
            assertEquals(EVText.refusal(other), CarText.refusal(other))
        }
    }
}
