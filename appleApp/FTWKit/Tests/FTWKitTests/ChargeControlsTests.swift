import Foundation
import Testing
@testable import FTWKit
import FTWDemo
import FTWShared

/// Charge now in one place (xorath, 14 Dec 2026): its speed, for how long
/// and the home battery's help, with one Start; and the car's "Only spare
/// solar". Against the demo box, each command with its receipt.
@MainActor
@Suite struct ChargeControlsTests {
    typealias Rig = CarsFlowTests.Rig

    func keys(_ args: CBOR?) -> [String] {
        guard case .map(let entries)? = args else { return [] }
        return entries.compactMap(\.key.string)
    }

    /// Charge now starts at the speed chosen here, and a new speed moves a
    /// running Charge now as the same hold, at once.
    @Test func theSpeedStartsChargeNowAndMovesARunningOne() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            let lp = try #require(model.points.first)
            // The demo charger: 4.14 to 11 kW on three phases at 230 V.
            #expect(EVText.current(lp).minA == 6)
            #expect(model.speed(lp) == 16)
            #expect(ChargeText.speed(lp, amps: 16) == "16\u{00A0}A · 11\u{00A0}kW")

            // Not charging now: the choice waits on this phone, and nothing
            // goes to the box.
            let sent = box.receivedCommands.count
            await model.setSpeed(lp, amps: 10)
            #expect(box.receivedCommands.count == sent)
            #expect(model.speed(lp) == 10)
            #expect(model.speedChosen[lp.id] == 10)
            // Outside the charger's range, its end.
            await model.setSpeed(lp, amps: 2)
            #expect(model.speed(lp) == 6)
            await model.setSpeed(lp, amps: 10)

            await rig.settle { await model.chargeNow(lp) }
            #expect(box.receivedCommands.last == Contract.opLoadpointHold)
            #expect(box.lastCommandArgs?["power_w"]?.double == 6_900)
            #expect(box.house.manualHoldW == 6_900)
            let holding = try #require(model.points.first)
            #expect(EVText.isHolding(holding))
            #expect(model.speed(holding) == 10)

            // While it runs, a let-go sends the new speed as the same hold.
            let move = Task { await model.setSpeed(holding, amps: 8) }
            await rig.run(100)
            // The speed asked for shows at once, the box's after its answer.
            #expect(model.speed(holding) == 8)
            #expect(model.holdStep[holding.id]?.ask == .chargeNow)
            #expect(model.holdSending(holding))
            await rig.run(3_000)
            await move.value
            #expect(box.house.manualHoldW == 5_520)
            #expect(model.holdStep[holding.id]?.result == .applied(observed: 5_520))
            #expect(model.speedWanted[holding.id] == nil)
            let moved = try #require(model.points.first)
            #expect(model.speed(moved) == 8)

            // The same speed again sends nothing.
            let before = box.receivedCommands.count
            await model.setSpeed(moved, amps: 8)
            #expect(box.receivedCommands.count == before)
        }
    }

    /// One Start: the car first, then the battery for as long. The battery
    /// alone never starts a car, so it is never sent alone before Charge
    /// now. What ends by itself is said with its time, every change keeps
    /// or moves it, and Back to the plan ends both.
    @Test func oneStartChargesTheCarForATimeWithTheBatterysHelp() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            @MainActor func now() throws -> Loadpoint { try #require(model.points.first) }
            let lp = try now()
            #expect(ChargeText.times(lp) == [1_800, 3_600, 7_200, 14_400])
            #expect(ChargeText.endsNote(lp, zone: model.zone) == nil)

            let order = ChargeOrder(amps: 10, durationS: 3_600, reservePct: 40)
            let sent = box.receivedCommands.count
            let began = rig.scheduler.nowMs
            await rig.settle { await model.start(lp, order) }
            #expect(Array(box.receivedCommands[sent...]) == [Contract.opLoadpointHold, Contract.opLoadpointBoost])
            #expect(box.house.manualHoldW == 6_900)
            #expect(model.speedChosen[lp.id] == 10)
            let ends = try #require(box.house.manualUntilMs)
            #expect(abs(ends - began - 3_600_000) < 5_000)
            let help = try #require(box.house.boostUntilMs)
            #expect(abs(help - ends) < 10_000)
            #expect(box.house.boostReserve == 0.4)
            var on = try now()
            #expect(EVText.isHolding(on))
            #expect(on.boostActive)
            #expect(on.manual?.expiresAtMs == ends)
            #expect(ChargeText.endsNote(on, zone: model.zone) == "Back to the plan at \(AppWords.clock(ends, zone: model.zone)). The home battery helps until then.")
            #expect(ChargeText.time(on, chosen: nil, zone: model.zone) == "Until \(AppWords.clock(ends, zone: model.zone))")

            // Another speed keeps the end.
            await rig.run(60_000)
            on = try now()
            await rig.settle { await model.setSpeed(on, amps: 8) }
            #expect(box.house.manualHoldW == 5_520)
            #expect(abs(try #require(box.house.manualUntilMs) - ends) < 5_000)

            // Another time moves both ends, at the same speed.
            on = try now()
            let moved = rig.scheduler.nowMs
            await rig.settle { await model.setTime(on, durationS: 7_200) }
            #expect(box.house.manualHoldW == 5_520)
            #expect(abs(try #require(box.house.manualUntilMs) - moved - 7_200_000) < 5_000)
            #expect(abs(try #require(box.house.boostUntilMs) - moved - 7_200_000) < 10_000)
            #expect(box.house.boostReserve == 0.4)

            // The battery alone off, and on again for what is left.
            on = try now()
            await rig.settle { await model.setHelp(on, reservePct: nil) }
            #expect(box.house.boostUntilMs == nil)
            #expect(box.house.manualHoldW == 5_520)
            on = try now()
            await rig.settle { await model.setHelp(on, reservePct: 35) }
            #expect(abs(try #require(box.house.boostUntilMs) - moved - 7_200_000) < 10_000)

            // Without a time Charge now runs on, the battery for four hours.
            on = try now()
            let open = rig.scheduler.nowMs
            await rig.settle { await model.setTime(on, durationS: nil) }
            #expect(box.house.manualHoldW == 5_520)
            #expect(box.house.manualUntilMs == nil)
            #expect(abs(try #require(box.house.boostUntilMs) - open - 14_400_000) < 10_000)
            on = try now()
            #expect(ChargeText.endsNote(on, zone: model.zone) == "The home battery helps until \(AppWords.clock(try #require(on.boostExpiresAtMs), zone: model.zone)).")

            // Back to the plan ends the battery's help with it.
            await rig.settle { await model.backToPlan(on) }
            #expect(box.house.manualHoldW == nil)
            #expect(box.house.boostUntilMs == nil)
            #expect(model.outcome(hold: on)?.text == "Back to the plan. FTW decides when to charge.")

            // Pause does too, and a Start without the battery sends none.
            on = try now()
            await rig.settle { await model.start(on, ChargeOrder(amps: 16, reservePct: 30)) }
            #expect(box.house.boostUntilMs != nil)
            on = try now()
            await rig.settle { await model.pause(on) }
            #expect(box.house.manualHoldW == 0)
            #expect(box.house.boostUntilMs == nil)
            let before = box.receivedCommands.count
            on = try now()
            await rig.settle { await model.start(on, ChargeOrder(amps: 16)) }
            #expect(Array(box.receivedCommands[before...]) == [Contract.opLoadpointHold])
            #expect(box.lastCommandArgs?["hold_s"]?.int == 0)
        }
    }

    /// A refused charge asks no battery. A refused battery leaves the car
    /// charging and the reason standing until the next charge command.
    @Test func aRefusalStopsOnlyWhatWasRefused() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            let lp = try #require(model.points.first)

            let sent = box.receivedCommands.count
            await rig.settle { await model.start(lp, ChargeOrder(amps: 10, durationS: 20_000, reservePct: 30)) }
            #expect(Array(box.receivedCommands[sent...]) == [Contract.opLoadpointHold])
            #expect(box.house.manualHoldW == nil)
            #expect(model.outcome(hold: lp)?.tone == .failed)

            let low = Int((box.house.socFraction * 100).rounded(.up)) + 5
            await rig.settle { await model.start(lp, ChargeOrder(amps: 10, durationS: 1_800, reservePct: low)) }
            #expect(box.house.manualHoldW == 6_900)
            #expect(box.house.boostUntilMs == nil)
            #expect(model.outcome(boost: lp)?.tone == .failed)
            #expect(model.outcome(boost: lp)?.text == "The home battery is too low: it is at or under what it keeps.")
            let on = try #require(model.points.first)
            await rig.settle { await model.backToPlan(on) }
            #expect(model.outcome(boost: lp) == nil)
        }
    }

    /// The box ends a timed Charge now and says so on no stream: the phone
    /// reads the chargers once just after, and the plan stands again. The
    /// widgets' and the watch's Charge now still runs without a time.
    @Test func whenTheTimeIsUpThePlanStandsAgain() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            // The plan charges the car this quarter, so it draws on when
            // Charge now ends and the stream gives no reason to read.
            box.house.carTopUpAtMs = rig.scheduler.nowMs
            let lp = try #require(model.points.first)
            await rig.settle { await model.start(lp, ChargeOrder(amps: 16, durationS: 60)) }
            #expect(EVText.holdChoice(try #require(model.points.first)) == .chargeNow)
            await rig.run(65_000)
            #expect(EVText.holdChoice(try #require(model.points.first)) == .plan)
            #expect(box.house.manualHoldW == nil)

            await rig.settle { await model.chargeNow(lp) }
            #expect(box.lastCommandArgs?["hold_s"]?.int == 0)
        }
    }

    /// A box from before it said when Charge now ends takes half an hour at
    /// most and forgets it at a restart: no time is offered there, and the
    /// rest works.
    @Test func anOlderBoxOffersNoTime() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            box.saysHoldEnd = false
            await rig.run(2_000)
            let model = home.loadpoints
            model.reread()
            await rig.run(2_000)
            let lp = try #require(model.points.first)
            #expect(ChargeText.times(lp).isEmpty)
            await rig.settle { await model.start(lp, ChargeOrder(amps: 10, reservePct: 30)) }
            let on = try #require(model.points.first)
            #expect(EVText.isHolding(on))
            #expect(on.manual?.expiresAtMs == nil)
            #expect(ChargeText.time(on, chosen: nil, zone: model.zone) == "Until I stop it")
            #expect(ChargeText.leftS(on, nowMs: rig.scheduler.nowMs) == nil)
        }
    }

    /// The battery's help: a reserve and a time, and why it stopped last.
    @Test func theHomeBatteryHelpsForAWhileAndSaysWhyItStopped() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            let lp = try #require(model.points.first)
            #expect(!lp.boostActive)
            #expect(ChargeText.batteryHint(lp, surplusOnly: false) == nil)

            let start = Task { await model.startBoost(lp, reservePct: 40, durationS: 1_800) }
            await rig.run(100)
            // Sent at once: the receipt has three slots and no MEASURED.
            #expect(model.boostSending(lp))
            #expect(model.receipt(boost: lp)?.slots == [.sent, .accepted, .confirmed])
            #expect(model.outcome(boost: lp)?.text == "Sending to FTW…")
            await rig.run(3_000)
            await start.value
            #expect(box.receivedCommands.last == Contract.opLoadpointBoost)
            #expect(box.lastCommandArgs?["duration_s"]?.int == 1_800)
            #expect(box.lastCommandArgs?["min_battery_soc_pct"]?.int == 40)
            #expect(box.house.boostUntilMs != nil)
            #expect(box.house.boostReserve == 0.4)
            #expect(model.boostStep[lp.id]?.result == .applied(observed: 1))
            #expect(model.outcome(boost: lp)?.text == "The home battery may now charge the car.")
            #expect(model.receipt(boost: lp)?.confirmed == true)
            let on = try #require(model.points.first)
            #expect(on.boostActive)
            #expect(on.boostReservePct == 40)
            let until = try #require(on.boostExpiresAtMs)
            #expect(ChargeText.endsNote(on, zone: model.zone) == "The home battery helps until \(AppWords.clock(until, zone: model.zone)).")

            await rig.settle { await model.stopBoost(on) }
            #expect(box.lastCommandArgs?["cancel"]?.bool == true)
            #expect(box.house.boostUntilMs == nil)
            #expect(model.outcome(boost: on)?.text == "Stopped. The home battery keeps its power.")
            let off = try #require(model.points.first)
            #expect(!off.boostActive)
            // The owner stopped it: nothing to explain.
            #expect(ChargeText.batteryHint(off, surplusOnly: false) == nil)

            // Only spare solar holds the battery back, and says so.
            #expect(try #require(ChargeText.batteryHint(off, surplusOnly: true)) == ("Turn off Only spare solar to use the home battery.", true))
            box.house.surplusOnly = true
            await rig.settle { await model.startBoost(off, reservePct: 30, durationS: 3_600) }
            #expect(model.boostStep[off.id]?.result == .refused("Only spare solar is on, so the home battery waits."))
            #expect(model.receipt(boost: off)?.refused == "Only spare solar is on, so the home battery waits.")
            box.house.surplusOnly = false

            // A battery at or under what it is to keep says so (xorath,
            // 21 Nov 2026), and nothing starts.
            let low = Int((box.house.socFraction * 100).rounded(.up)) + 5
            await rig.settle { await model.startBoost(off, reservePct: low, durationS: 3_600) }
            #expect(box.lastCommandArgs?["min_battery_soc_pct"]?.int == low)
            #expect(model.receipt(boost: off)?.refused == "The home battery is too low: it is at or under what it keeps.")
            #expect(box.house.boostUntilMs == nil)

            // An unplug ends it.
            await rig.settle { await model.startBoost(off, reservePct: 30, durationS: 3_600) }
            box.setCarPluggedIn(false)
            model.reread()
            await rig.run(2_000)
            let gone = try #require(model.points.first)
            #expect(!gone.boostActive)
            #expect(gone.boostStopReason == "vehicle_unplugged")
            // What the owner did not do is explained.
            var limited = gone
            limited.boostStopReason = "fuse_safety_block"
            #expect(try #require(ChargeText.batteryHint(limited, surplusOnly: false)) == ("Last time it stopped because the main fuse was at its limit.", false))
        }
    }

    /// Core names why it refuses a boost; a reason this app does not know,
    /// or none from an older box, keeps the plain sentence. The keep level
    /// steps by five and stops at its ends.
    @Test func aRefusedBoostSaysWhyAndTheLevelStepsByFive() {
        AppWords.$language.withValue(.en) {
            func refusal(_ reason: String?) -> String {
                var args: [String: CBOR] = ["op": .text(Contract.opLoadpointBoost)]
                if let reason { args["reason"] = .text(reason) }
                return ChargeText.boostRefusal(CmdResult(cmdId: "c", state: .rejected, errorCode: "E_UNAVAILABLE", errorArgs: args))
            }
            #expect(refusal("battery_reserve_reached") == "The home battery is too low: it is at or under what it keeps.")
            #expect(refusal("core_mode") == "The home's mode does not let the battery charge the car.")
            #expect(refusal("vehicle_unplugged") == "The car is not plugged in.")
            #expect(refusal("something_new") == "The home battery cannot charge the car right now.")
            #expect(refusal(nil) == "The home battery cannot charge the car right now.")
            for reason in ["battery_reserve_reached", "vehicle_unplugged", "surplus_only", "core_mode", "battery_hold",
                           "site_safety_block", "loadpoint_driver_unavailable", "battery_unavailable"] {
                #expect(ChargeText.refused(reason) != nil, "\(reason)")
            }

            #expect(ChargeText.reserve(30, up: true) == 35)
            #expect(ChargeText.reserve(30, up: false) == 25)
            #expect(ChargeText.reserve(95, up: true) == 95)
            #expect(ChargeText.reserve(5, up: false) == 5)
        }
        AppWords.$language.withValue(.sv) {
            #expect(ChargeText.refused("battery_reserve_reached") == "Husets batteri är för lågt: det är nere på eller under det som sparas.")
        }
    }

    /// A boost the box ends when its time is up says so on no stream, and
    /// a car that charges on draws as before: the phone reads the chargers
    /// once just after the time, so the page stops saying it helps (Codex
    /// on srcfl/ftw-app#194).
    @Test func aBoostWhoseTimeIsUpIsReadAgain() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            // The plan charges the car this quarter, so it draws on when the
            // battery's time is up and the stream gives no reason to read.
            box.house.carTopUpAtMs = rig.scheduler.nowMs
            let lp = try #require(model.points.first)
            await rig.settle { await model.startBoost(lp, reservePct: 5, durationS: 60) }
            #expect(model.points.first?.boostActive == true)
            #expect(model.drawing == "on")
            await rig.run(65_000)
            #expect(model.drawing == "on")
            let after = try #require(model.points.first)
            #expect(!after.boostActive)
            #expect(after.boostStopReason == "expired")
            #expect(ChargeText.endsNote(after, zone: model.zone) == nil)
        }
    }

    /// Only spare solar is the car's own choice: a car that is away keeps
    /// it for its next plug-in, and the goal stays as it was.
    @Test func onlySpareSolarIsTheCarsOwnChoice() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.two, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let cars = home.cars
            let tesla = try #require(cars.car(DemoCars.modelY))
            let zoe = try #require(cars.car(DemoCars.zoe))
            #expect(!cars.surplusOnly(zoe))

            let away = Task { await cars.setSurplusOnly(zoe, true) }
            await rig.run(100)
            // The switch shows the choice at once, the receipt that it left.
            #expect(cars.surplusOnly(zoe))
            #expect(cars.surplusSending(zoe))
            #expect(cars.receipt(surplus: zoe)?.slots == [.sent, .accepted, .confirmed])
            await rig.run(3_000)
            await away.value
            #expect(box.receivedCommands.last == Contract.opCarGoalSet)
            // The choice alone: the goal is not sent, so it stays.
            #expect(Set(keys(box.lastCommandArgs)) == ["id", "surplus_only"])
            #expect(box.cars?.first(where: { $0.id == zoe.id })?.surplusOnly == true)
            #expect(cars.car(zoe.id)?.surplusOnly == true)
            #expect(cars.surplusOnly(try #require(cars.car(zoe.id))))
            #expect(cars.outcome(surplus: zoe)?.text == "Saved. The car charges only from spare solar.")
            // A car that is away moves nothing on the charger.
            #expect(!box.house.surplusOnly)

            await rig.settle { await cars.setSurplusOnly(tesla, true) }
            #expect(box.house.surplusOnly)
            #expect(cars.car(tesla.id)?.goal == tesla.goal)
            #expect(cars.car(tesla.id)?.surplusOnly == true)

            let solar = try #require(cars.car(tesla.id))
            await rig.settle { await cars.setSurplusOnly(solar, false) }
            #expect(!box.house.surplusOnly)
            #expect(cars.outcome(surplus: tesla)?.text == "Saved. FTW may buy power to reach the goal.")
        }
    }

    /// Where the car view shows the charger: a box from before cars keeps
    /// the choice on the charger, and a visitor's plug-in on its session.
    @Test func theChargersOwnChoiceOnABoxWithoutCarsAndForAVisitor() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.old)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            let lp = try #require(model.points.first)
            await rig.settle { await model.setSurplusOnly(lp, true) }
            #expect(box.receivedCommands.last == Contract.opLoadpointSurplusOnlySet)
            #expect(box.lastCommandArgs?["id"]?.string == "garage")
            #expect(box.house.surplusOnly)
            #expect(model.points.first?.surplusOnly == true)
            #expect(model.surplusStep[lp.id]?.result == .applied(observed: 1))

            let visit = Rig(.asking)
            let (visitHome, visitBox) = try visit.start()
            await visit.run(2_000)
            let asking = try #require(visitHome.loadpoints.points.first)
            await visit.settle { await visitHome.loadpoints.setSurplusOnly(asking, true) }
            #expect(visitBox.receivedCommands.last == Contract.opCarGoalSet)
            #expect(visitBox.lastCommandArgs?["charger_id"]?.string == "garage")
            #expect(visitBox.lastCommandArgs?["id"] == nil)
            #expect(visitBox.house.surplusOnly)
            #expect(visitHome.loadpoints.points.first?.surplusOnly == true)
        }
    }

    @Test func theWordsSaySpeedTimeAndWhyInBothLanguages() throws {
        let lp = Loadpoint(["id": "garage", "min_charge_w": 4_140, "max_charge_w": 11_000, "phases": 3, "voltage_v": 230])
        AppWords.$language.withValue(.sv) {
            #expect(ChargeText.speed(lp, amps: 10) == "10\u{00A0}A · 6,9\u{00A0}kW")
            #expect(ChargeText.duration(1_800) == "30\u{00A0}min")
            #expect(ChargeText.duration(14_400) == "4\u{00A0}h")
            #expect(ChargeWords.text("Only spare solar") == "Bara solöverskott")
            // What Start will do, before it is pressed.
            let utc = TimeZone(identifier: "UTC")!
            #expect(ChargeText.startNote(ChargeOrder(amps: 10, durationS: 3_600, reservePct: 30), nowMs: 0, zone: utc) == "Tillbaka till planen kl. 01:00.")
            #expect(ChargeText.startNote(ChargeOrder(amps: 10), nowMs: 0, zone: utc) == "Kör tills du går tillbaka till planen eller kopplar ur.")
            #expect(ChargeText.startNote(ChargeOrder(amps: 10, reservePct: 30), nowMs: 0, zone: utc)
                == "Kör tills du går tillbaka till planen eller kopplar ur. Husets batteri hjälper till i högst 4\u{00A0}h.")
        }
        // Each of Core's stop reasons is said, in both languages.
        let reasons = ["cancelled", "expired", "vehicle_unplugged", "ev_target_reached", "departure_reached", "surplus_only",
                       "site_safety_block", "loadpoint_driver_unavailable", "battery_unavailable", "battery_reserve_reached",
                       "battery_hold", "core_mode", "fuse_safety_block", "import_limit_block", "restart_lease_invalid"]
        for reason in reasons {
            let en = AppWords.$language.withValue(.en) { ChargeText.stopped(reason) }
            let sv = AppWords.$language.withValue(.sv) { ChargeText.stopped(reason) }
            #expect(en != nil, "no words for \(reason)")
            #expect(sv != nil && sv != en, "no Swedish for \(reason)")
        }
        #expect(ChargeText.stopped("new_reason") == nil)
        // Every sentence the controls say has its Swedish.
        let source = try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .appendingPathComponent("../../Sources/FTWKit/Format/ChargeText.swift").standardizedFileURL, encoding: .utf8)
        let view = try ["ChargeControls", "ChargeNowSheet"].map {
            try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent()
                .appendingPathComponent("../../../FTW/Car/\($0).swift").standardizedFileURL, encoding: .utf8)
        }.joined()
        let said = try Regex(#"(?:ChargeWords\.(?:text|format)\(|en = )"((?:[^"\\]|\\.)*)""#)
        let words = (source + view).matches(of: said).compactMap { $0.output[1].substring.map(String.init) }
        #expect(words.count > 30)
        for word in words where !word.contains("\\(") {
            #expect(ChargeWords.sv[word] != nil || NodeWords.sv[word] != nil || AppWords.sv[word] != nil, "no Swedish for \"\(word)\"")
        }
    }
}
