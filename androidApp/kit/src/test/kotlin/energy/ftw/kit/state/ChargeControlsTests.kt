package energy.ftw.kit.state

import energy.ftw.demo.DemoCar
import energy.ftw.demo.DemoCars
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ChargeOrder
import energy.ftw.kit.format.ChargeText
import energy.ftw.kit.format.ChargeWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.task
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.test.runTest
import java.io.File
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Charge now in one place (xorath, 14 Dec 2026): its speed, for how long
 * and the home battery's help, with one Start; and the car's "Only spare
 * solar". Against the demo box, each command with its receipt.
 */
class ChargeControlsTests {
    private val slots3 = listOf(ReceiptLog.Slot.SENT, ReceiptLog.Slot.ACCEPTED, ReceiptLog.Slot.CONFIRMED)

    private fun keys(args: Cbor?): List<String> = (args as? Cbor.Map)?.entries?.mapNotNull { it.key.string } ?: emptyList()

    /**
     * Charge now starts at the speed chosen here, and a new speed moves a
     * running Charge now as the same hold, at once.
     */
    @Test
    fun theSpeedStartsChargeNowAndMovesARunningOne() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.ONE, car = DemoCar.CAR)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val model = home.loadpoints
            val lp = assertNotNull(model.points.firstOrNull())
            // The demo charger: 4.14 to 11 kW on three phases at 230 V.
            assertEquals(6, EVText.current(lp).minA)
            assertEquals(16, model.speed(lp))
            assertEquals("16 A · 11 kW", ChargeText.speed(lp, amps = 16))

            // Not charging now: the choice waits on this phone, and nothing
            // goes to the box.
            val sent = box.receivedCommands.size
            rig.settle(0.0) { model.setSpeed(lp, amps = 10) }
            assertEquals(sent, box.receivedCommands.size)
            assertEquals(10, model.speed(lp))
            assertEquals(10, model.speedChosen[lp.id])
            // Outside the charger's range, its end.
            rig.settle(0.0) { model.setSpeed(lp, amps = 2) }
            assertEquals(6, model.speed(lp))
            rig.settle(0.0) { model.setSpeed(lp, amps = 10) }

            rig.settle { model.chargeNow(lp) }
            assertEquals(Contract.OP_LOADPOINT_HOLD, box.receivedCommands.last())
            assertEquals(6_900.0, box.lastCommandArgs?.get("power_w")?.double)
            assertEquals(6_900.0, box.house.manualHoldW)
            val holding = assertNotNull(model.points.firstOrNull())
            assertTrue(EVText.isHolding(holding))
            assertEquals(10, model.speed(holding))

            // While it runs, a let-go sends the new speed as the same hold.
            val move = task { model.setSpeed(holding, amps = 8) }
            rig.run(100.0)
            // The speed asked for shows at once, the box's after its answer.
            assertEquals(8, model.speed(holding))
            assertEquals(EVText.Step.Ask.ChargeNow, model.holdStep[holding.id]?.ask)
            assertTrue(model.holdSending(holding))
            rig.run(3_000.0)
            move.value
            assertEquals(5_520.0, box.house.manualHoldW)
            assertEquals(EVText.Step.Result.Applied(5_520.0), model.holdStep[holding.id]?.result)
            assertNull(model.speedWanted[holding.id])
            val moved = assertNotNull(model.points.firstOrNull())
            assertEquals(8, model.speed(moved))

            // The same speed again sends nothing.
            val before = box.receivedCommands.size
            rig.settle(0.0) { model.setSpeed(moved, amps = 8) }
            assertEquals(before, box.receivedCommands.size)
        }
    }

    /**
     * One Start: the car first, then the battery for as long. The battery
     * alone never starts a car, so it is never sent alone before Charge
     * now. What ends by itself is said with its time, every change keeps
     * or moves it, and Back to the plan ends both.
     */
    @Test
    fun oneStartChargesTheCarForATimeWithTheBatterysHelp() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.ONE, car = DemoCar.CAR)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val model = home.loadpoints
            fun now(): Loadpoint = assertNotNull(model.points.firstOrNull())
            fun near(want: Double, got: Double?, slack: Double = 10_000.0) = assertTrue(got != null && abs(got - want) < slack, "$got is not near $want")
            val lp = now()
            assertEquals(listOf(1_800, 3_600, 7_200, 14_400), ChargeText.times(lp))
            assertNull(ChargeText.endsNote(lp, model.zone))

            val sent = box.receivedCommands.size
            val began = rig.scheduler.nowMs
            rig.settle { model.start(lp, ChargeOrder(amps = 10, durationS = 3_600, reservePct = 40)) }
            assertEquals(listOf(Contract.OP_LOADPOINT_HOLD, Contract.OP_LOADPOINT_BOOST), box.receivedCommands.drop(sent))
            assertEquals(6_900.0, box.house.manualHoldW)
            assertEquals(10, model.speedChosen[lp.id])
            val ends = assertNotNull(box.house.manualUntilMs)
            near(began + 3_600_000, ends)
            near(ends, box.house.boostUntilMs)
            assertEquals(0.4, box.house.boostReserve)
            var on = now()
            assertTrue(EVText.isHolding(on))
            assertTrue(on.boostActive)
            assertEquals(ends, on.manual?.expiresAtMs)
            assertEquals("Back to the plan at ${AppWords.clock(ends, model.zone)}. The home battery helps until then.", ChargeText.endsNote(on, model.zone))
            assertEquals("Until ${AppWords.clock(ends, model.zone)}", ChargeText.time(on, chosen = null, zone = model.zone))

            // Another speed keeps the end.
            rig.run(60_000.0)
            on = now()
            rig.settle { model.setSpeed(on, amps = 8) }
            assertEquals(5_520.0, box.house.manualHoldW)
            near(ends, box.house.manualUntilMs)

            // Another time moves both ends, at the same speed.
            on = now()
            val moved = rig.scheduler.nowMs
            rig.settle { model.setTime(on, durationS = 7_200) }
            assertEquals(5_520.0, box.house.manualHoldW)
            near(moved + 7_200_000, box.house.manualUntilMs)
            near(moved + 7_200_000, box.house.boostUntilMs)
            assertEquals(0.4, box.house.boostReserve)

            // The battery alone off, and on again for what is left.
            on = now()
            rig.settle { model.setHelp(on, reservePct = null) }
            assertNull(box.house.boostUntilMs)
            assertEquals(5_520.0, box.house.manualHoldW)
            on = now()
            rig.settle { model.setHelp(on, reservePct = 35) }
            near(moved + 7_200_000, box.house.boostUntilMs)

            // Without a time Charge now runs on, the battery for four hours.
            on = now()
            val open = rig.scheduler.nowMs
            rig.settle { model.setTime(on, durationS = null) }
            assertEquals(5_520.0, box.house.manualHoldW)
            assertNull(box.house.manualUntilMs)
            near(open + 14_400_000, box.house.boostUntilMs)
            on = now()
            assertEquals("The home battery helps until ${AppWords.clock(assertNotNull(on.boostExpiresAtMs), model.zone)}.", ChargeText.endsNote(on, model.zone))

            // Back to the plan ends the battery's help with it.
            rig.settle { model.backToPlan(on) }
            assertNull(box.house.manualHoldW)
            assertNull(box.house.boostUntilMs)
            assertEquals("Back to the plan. FTW decides when to charge.", model.holdOutcome(on)?.text)

            // Pause does too, and a Start without the battery sends none.
            on = now()
            rig.settle { model.start(on, ChargeOrder(amps = 16, reservePct = 30)) }
            assertNotNull(box.house.boostUntilMs)
            on = now()
            rig.settle { model.pause(on) }
            assertEquals(0.0, box.house.manualHoldW)
            assertNull(box.house.boostUntilMs)
            val before = box.receivedCommands.size
            on = now()
            rig.settle { model.start(on, ChargeOrder(amps = 16)) }
            assertEquals(listOf(Contract.OP_LOADPOINT_HOLD), box.receivedCommands.drop(before))
            assertEquals(0L, box.lastCommandArgs?.get("hold_s")?.int64)
        }
    }

    /**
     * A refused charge asks no battery. A refused battery leaves the car
     * charging and the reason standing until the next charge command.
     */
    @Test
    fun aRefusalStopsOnlyWhatWasRefused() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.ONE, car = DemoCar.CAR)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val model = home.loadpoints
            val lp = assertNotNull(model.points.firstOrNull())

            val sent = box.receivedCommands.size
            rig.settle { model.start(lp, ChargeOrder(amps = 10, durationS = 20_000, reservePct = 30)) }
            assertEquals(listOf(Contract.OP_LOADPOINT_HOLD), box.receivedCommands.drop(sent))
            assertNull(box.house.manualHoldW)
            assertEquals(EVText.Outcome.Tone.FAILED, model.holdOutcome(lp)?.tone)

            val low = ceil(box.house.socFraction * 100).toInt() + 5
            rig.settle { model.start(lp, ChargeOrder(amps = 10, durationS = 1_800, reservePct = low)) }
            assertEquals(6_900.0, box.house.manualHoldW)
            assertNull(box.house.boostUntilMs)
            assertEquals(EVText.Outcome.Tone.FAILED, model.boostOutcome(lp)?.tone)
            assertEquals("The home battery is too low: it is at or under what it keeps.", model.boostOutcome(lp)?.text)
            val on = assertNotNull(model.points.firstOrNull())
            rig.settle { model.backToPlan(on) }
            assertNull(model.boostOutcome(lp))
        }
    }

    /**
     * The box ends a timed Charge now and says so on no stream: the phone
     * reads the chargers once just after, and the plan stands again. The
     * long press's Charge now still runs without a time.
     */
    @Test
    fun whenTheTimeIsUpThePlanStandsAgain() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.ONE, car = DemoCar.CAR)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val model = home.loadpoints
            // The plan charges the car this quarter, so it draws on when
            // Charge now ends and the stream gives no reason to read.
            box.house.carTopUpAtMs = rig.scheduler.nowMs
            val lp = assertNotNull(model.points.firstOrNull())
            rig.settle { model.start(lp, ChargeOrder(amps = 16, durationS = 60)) }
            assertEquals(EVText.HoldChoice.CHARGE_NOW, EVText.holdChoice(assertNotNull(model.points.firstOrNull())))
            rig.run(65_000.0)
            assertEquals(EVText.HoldChoice.PLAN, EVText.holdChoice(assertNotNull(model.points.firstOrNull())))
            assertNull(box.house.manualHoldW)

            rig.settle { model.chargeNow(lp) }
            assertEquals(0L, box.lastCommandArgs?.get("hold_s")?.int64)
        }
    }

    /**
     * A box from before it said when Charge now ends takes half an hour at
     * most and forgets it at a restart: no time is offered there, and the
     * rest works.
     */
    @Test
    fun anOlderBoxOffersNoTime() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.ONE, car = DemoCar.CAR)
            val (home, box) = rig.start()
            box.saysHoldEnd = false
            rig.run(2_000.0)
            val model = home.loadpoints
            model.reread()
            rig.run(2_000.0)
            val lp = assertNotNull(model.points.firstOrNull())
            assertTrue(ChargeText.times(lp).isEmpty())
            rig.settle { model.start(lp, ChargeOrder(amps = 10, reservePct = 30)) }
            val on = assertNotNull(model.points.firstOrNull())
            assertTrue(EVText.isHolding(on))
            assertNull(on.manual?.expiresAtMs)
            assertEquals("Until I stop it", ChargeText.time(on, chosen = null, zone = model.zone))
            assertNull(ChargeText.leftS(on, rig.scheduler.nowMs))
        }
    }

    /** The battery's help: a reserve and a time, and why it stopped last. */
    @Test
    fun theHomeBatteryHelpsForAWhileAndSaysWhyItStopped() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.ONE, car = DemoCar.CAR)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val model = home.loadpoints
            val lp = assertNotNull(model.points.firstOrNull())
            assertFalse(lp.boostActive)
            assertNull(ChargeText.batteryHint(lp, surplusOnly = false))

            val start = task { model.startBoost(lp, reservePct = 40, durationS = 1_800) }
            rig.run(100.0)
            // Sent at once: the receipt has three slots and no MEASURED.
            assertTrue(model.boostSending(lp))
            assertEquals(slots3, model.boostReceipt(lp)?.slots)
            assertEquals("Sending to FTW…", model.boostOutcome(lp)?.text)
            rig.run(3_000.0)
            start.value
            assertEquals(Contract.OP_LOADPOINT_BOOST, box.receivedCommands.last())
            assertEquals(1_800L, box.lastCommandArgs?.get("duration_s")?.int64)
            assertEquals(40L, box.lastCommandArgs?.get("min_battery_soc_pct")?.int64)
            assertNotNull(box.house.boostUntilMs)
            assertEquals(0.4, box.house.boostReserve)
            assertEquals(EVText.Step.Result.Applied(1.0), model.boostStep[lp.id]?.result)
            assertEquals("The home battery may now charge the car.", model.boostOutcome(lp)?.text)
            assertEquals(true, model.boostReceipt(lp)?.confirmed)
            val on = assertNotNull(model.points.firstOrNull())
            assertTrue(on.boostActive)
            assertEquals(40.0, on.boostReservePct)
            val until = assertNotNull(on.boostExpiresAtMs)
            assertEquals("The home battery helps until ${AppWords.clock(until, model.zone)}.", ChargeText.endsNote(on, model.zone))

            rig.settle { model.stopBoost(on) }
            assertEquals(true, box.lastCommandArgs?.get("cancel")?.bool)
            assertNull(box.house.boostUntilMs)
            assertEquals("Stopped. The home battery keeps its power.", model.boostOutcome(on)?.text)
            val off = assertNotNull(model.points.firstOrNull())
            assertFalse(off.boostActive)
            // The owner stopped it: nothing to explain.
            assertNull(ChargeText.batteryHint(off, surplusOnly = false))

            // Only spare solar holds the battery back, and says so.
            assertEquals(ChargeText.Hint("Turn off Only spare solar to use the home battery.", true), ChargeText.batteryHint(off, surplusOnly = true))
            box.house.surplusOnly = true
            rig.settle { model.startBoost(off, reservePct = 30, durationS = 3_600) }
            assertEquals(EVText.Step.Result.Refused("Only spare solar is on, so the home battery waits."), model.boostStep[off.id]?.result)
            assertEquals("Only spare solar is on, so the home battery waits.", model.boostReceipt(off)?.refused)
            box.house.surplusOnly = false

            // A battery at or under what it is to keep says so (xorath,
            // 21 Nov 2026), and nothing starts.
            val low = ceil(box.house.socFraction * 100).toInt() + 5
            rig.settle { model.startBoost(off, reservePct = low, durationS = 3_600) }
            assertEquals(low.toLong(), box.lastCommandArgs?.get("min_battery_soc_pct")?.int64)
            assertEquals("The home battery is too low: it is at or under what it keeps.", model.boostReceipt(off)?.refused)
            assertNull(box.house.boostUntilMs)

            // An unplug ends it.
            rig.settle { model.startBoost(off, reservePct = 30, durationS = 3_600) }
            box.setCarPluggedIn(false)
            model.reread()
            rig.run(2_000.0)
            val gone = assertNotNull(model.points.firstOrNull())
            assertFalse(gone.boostActive)
            assertEquals("vehicle_unplugged", gone.boostStopReason)
            assertNull(ChargeText.batteryHint(gone, surplusOnly = false))
            // What the owner did not do is explained.
            assertEquals(
                ChargeText.Hint("Last time it stopped because the main fuse was at its limit.", false),
                ChargeText.batteryHint(gone.copy(boostStopReason = "fuse_safety_block"), surplusOnly = false),
            )
        }
    }

    /**
     * Core names why it refuses a boost; a reason this app does not know,
     * or none from an older box, keeps the plain sentence. The keep level
     * steps by five and stops at its ends.
     */
    @Test
    fun aRefusedBoostSaysWhyAndTheLevelStepsByFive() {
        AppWords.withLanguage(Language.EN) {
            fun refusal(reason: String?): String {
                val args = mutableMapOf<String, Cbor>("op" to Cbor.Text(Contract.OP_LOADPOINT_BOOST))
                if (reason != null) args["reason"] = Cbor.Text(reason)
                return ChargeText.boostRefusal(CmdResult(cmdId = "c", state = CmdResult.State.REJECTED, errorCode = "E_UNAVAILABLE", errorArgs = args))
            }
            assertEquals("The home battery is too low: it is at or under what it keeps.", refusal("battery_reserve_reached"))
            assertEquals("The home's mode does not let the battery charge the car.", refusal("core_mode"))
            assertEquals("The car is not plugged in.", refusal("vehicle_unplugged"))
            assertEquals("The home battery cannot charge the car right now.", refusal("something_new"))
            assertEquals("The home battery cannot charge the car right now.", refusal(null))
            for (
                reason in listOf(
                    "battery_reserve_reached", "vehicle_unplugged", "surplus_only", "core_mode", "battery_hold",
                    "site_safety_block", "loadpoint_driver_unavailable", "battery_unavailable",
                )
            ) {
                assertNotNull(ChargeText.refused(reason), reason)
            }

            assertEquals(35, ChargeText.reserve(30, up = true))
            assertEquals(25, ChargeText.reserve(30, up = false))
            assertEquals(95, ChargeText.reserve(95, up = true))
            assertEquals(5, ChargeText.reserve(5, up = false))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Husets batteri är för lågt: det är nere på eller under det som sparas.", ChargeText.refused("battery_reserve_reached"))
        }
    }

    /**
     * A boost the box ends when its time is up says so on no stream, and
     * a car that charges on draws as before: the phone reads the chargers
     * once just after the time, so the page stops saying it helps (Codex on
     * srcfl/ftw-app#194).
     */
    @Test
    fun aBoostWhoseTimeIsUpIsReadAgain() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.ONE, car = DemoCar.CAR)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val model = home.loadpoints
            // The plan charges the car this quarter, so it draws on when the
            // battery's time is up and the stream gives no reason to read.
            box.house.carTopUpAtMs = rig.scheduler.nowMs
            val lp = assertNotNull(model.points.firstOrNull())
            rig.settle { model.startBoost(lp, reservePct = 5, durationS = 60) }
            assertEquals(true, model.points.firstOrNull()?.boostActive)
            assertEquals("on", model.drawing)
            rig.run(65_000.0)
            assertEquals("on", model.drawing)
            val after = assertNotNull(model.points.firstOrNull())
            assertFalse(after.boostActive)
            assertEquals("expired", after.boostStopReason)
            assertNull(ChargeText.endsNote(after, model.zone))
        }
    }

    /**
     * Only spare solar is the car's own choice: a car that is away keeps
     * it for its next plug-in, and the goal stays as it was.
     */
    @Test
    fun onlySpareSolarIsTheCarsOwnChoice() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.TWO, car = DemoCar.CAR)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val cars = home.cars
            val tesla = assertNotNull(cars.car(DemoCars.MODEL_Y))
            val zoe = assertNotNull(cars.car(DemoCars.ZOE))
            assertFalse(cars.surplusOnly(zoe))

            val away = task { cars.setSurplusOnly(zoe, true) }
            rig.run(100.0)
            // The switch shows the choice at once, the receipt that it left.
            assertTrue(cars.surplusOnly(zoe))
            assertTrue(cars.surplusSending(zoe))
            assertEquals(slots3, cars.surplusReceipt(zoe)?.slots)
            rig.run(3_000.0)
            away.value
            assertEquals(Contract.OP_CAR_GOAL_SET, box.receivedCommands.last())
            // The choice alone: the goal is not sent, so it stays.
            assertEquals(setOf("id", "surplus_only"), keys(box.lastCommandArgs).toSet())
            assertEquals(true, box.cars?.firstOrNull { it.id == zoe.id }?.surplusOnly)
            assertEquals(true, cars.car(zoe.id)?.surplusOnly)
            assertTrue(cars.surplusOnly(assertNotNull(cars.car(zoe.id))))
            assertEquals("Saved. The car charges only from spare solar.", cars.surplusOutcome(zoe)?.text)
            // A car that is away moves nothing on the charger.
            assertFalse(box.house.surplusOnly)

            rig.settle { cars.setSurplusOnly(tesla, true) }
            assertTrue(box.house.surplusOnly)
            assertEquals(tesla.goal, cars.car(tesla.id)?.goal)
            assertEquals(true, cars.car(tesla.id)?.surplusOnly)

            val solar = assertNotNull(cars.car(tesla.id))
            rig.settle { cars.setSurplusOnly(solar, false) }
            assertFalse(box.house.surplusOnly)
            assertEquals("Saved. FTW may buy power to reach the goal.", cars.surplusOutcome(tesla)?.text)
        }
    }

    /**
     * Where the car view shows the charger: a box from before cars keeps
     * the choice on the charger, and a visitor's plug-in on its session.
     */
    @Test
    fun theChargersOwnChoiceOnABoxWithoutCarsAndForAVisitor() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarsFlowTests.Rig(this, DemoCars.OLD)
            val (home, box) = rig.start()
            rig.run(2_000.0)
            val model = home.loadpoints
            val lp = assertNotNull(model.points.firstOrNull())
            rig.settle { model.setSurplusOnly(lp, true) }
            assertEquals(Contract.OP_LOADPOINT_SURPLUS_ONLY_SET, box.receivedCommands.last())
            assertEquals("garage", box.lastCommandArgs?.get("id")?.string)
            assertTrue(box.house.surplusOnly)
            assertEquals(true, model.points.firstOrNull()?.surplusOnly)
            assertEquals(EVText.Step.Result.Applied(1.0), model.surplusStep[lp.id]?.result)

            val visit = CarsFlowTests.Rig(this, DemoCars.ASKING)
            val (visitHome, visitBox) = visit.start()
            visit.run(2_000.0)
            val asking = assertNotNull(visitHome.loadpoints.points.firstOrNull())
            visit.settle { visitHome.loadpoints.setSurplusOnly(asking, true) }
            assertEquals(Contract.OP_CAR_GOAL_SET, visitBox.receivedCommands.last())
            assertEquals("garage", visitBox.lastCommandArgs?.get("charger_id")?.string)
            assertNull(visitBox.lastCommandArgs?.get("id"))
            assertTrue(visitBox.house.surplusOnly)
            assertEquals(true, visitHome.loadpoints.points.firstOrNull()?.surplusOnly)
        }
    }

    @Test
    fun theWordsSaySpeedTimeAndWhyInBothLanguages() {
        val lp = Loadpoint.from(
            assertNotNull(parseJson("""{"id":"garage","min_charge_w":4140,"max_charge_w":11000,"phases":3,"voltage_v":230}""".encodeToByteArray())),
        )
        AppWords.withLanguage(Language.SV) {
            assertEquals("10 A · 6,9 kW", ChargeText.speed(lp, amps = 10))
            assertEquals("30 min", ChargeText.duration(1_800))
            assertEquals("4 h", ChargeText.duration(14_400))
            assertEquals("Bara solöverskott", ChargeWords.text("Only spare solar"))
            // What Start will do, before it is pressed.
            val utc = ZoneId.of("UTC")
            assertEquals("Tillbaka till planen kl. 01:00.", ChargeText.startNote(ChargeOrder(amps = 10, durationS = 3_600, reservePct = 30), 0.0, utc))
            assertEquals("Kör tills du går tillbaka till planen eller kopplar ur.", ChargeText.startNote(ChargeOrder(amps = 10), 0.0, utc))
            assertEquals(
                "Kör tills du går tillbaka till planen eller kopplar ur. Husets batteri hjälper till i högst 4\u00a0h.",
                ChargeText.startNote(ChargeOrder(amps = 10, reservePct = 30), 0.0, utc),
            )
        }
        // Each of Core's stop reasons is said, in both languages.
        val reasons = listOf(
            "cancelled", "expired", "vehicle_unplugged", "ev_target_reached", "departure_reached", "surplus_only",
            "site_safety_block", "loadpoint_driver_unavailable", "battery_unavailable", "battery_reserve_reached",
            "battery_hold", "core_mode", "fuse_safety_block", "import_limit_block", "restart_lease_invalid",
        )
        for (reason in reasons) {
            val en = AppWords.withLanguage(Language.EN) { ChargeText.stopped(reason) }
            val sv = AppWords.withLanguage(Language.SV) { ChargeText.stopped(reason) }
            assertNotNull(en, "no words for $reason")
            assertTrue(sv != null && sv != en, "no Swedish for $reason")
        }
        assertNull(ChargeText.stopped("new_reason"))
        // Every sentence the controls say has its Swedish. Kotlin writes the
        // reasons' words as a `when`'s branches, so `-> "` stands for the
        // iPhone's `en = "`, and the empty branch says nothing.
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        val source = File(root, "androidApp/kit/src/main/kotlin/energy/ftw/kit/format/ChargeText.kt").readText()
        val view = listOf("ChargeControls", "ChargeNowSheet").joinToString("") { File(root, "androidApp/app/src/main/kotlin/energy/ftw/app/car/$it.kt").readText() }
        val said = Regex("""(?:ChargeWords\.(?:text|format)\(|en = |-> )"((?:[^"\\]|\\.)*)"""")
        val words = said.findAll(source + view).map { it.groupValues[1] }.toList()
        assertTrue(words.size > 30)
        for (word in words.filter { '$' !in it && it.isNotEmpty() }) {
            assertTrue(ChargeWords.sv[word] != null || NodeWords.sv[word] != null || AppWords.sv[word] != null, "no Swedish for \"$word\"")
        }
    }
}
