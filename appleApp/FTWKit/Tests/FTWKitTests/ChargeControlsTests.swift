import Foundation
import Testing
@testable import FTWKit
import FTWDemo
import FTWShared

/// The three charging controls a tester found only on the box's page
/// (xorath, 14 Nov 2026): the speed Charge now runs at, the home battery's
/// help for a while, and the car's "Only spare solar". Against the demo
/// box, each one command with its receipt.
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

    /// The battery's help: a reserve and a time, Stop in the same place,
    /// and why it stopped last.
    @Test func theHomeBatteryHelpsForAWhileAndSaysWhyItStopped() async throws {
        try await AppWords.$language.withValue(.en) {
            let rig = Rig(.one, car: .car)
            let (home, box) = try rig.start()
            await rig.run(2_000)
            let model = home.loadpoints
            let lp = try #require(model.points.first)
            #expect(!lp.boostActive)
            #expect(ChargeText.batteryHint(lp, surplusOnly: false).blocks == false)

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
            #expect(ChargeText.left(untilMs: until, nowMs: rig.scheduler.nowMs) == "29\u{00A0}min")

            await rig.settle { await model.stopBoost(on) }
            #expect(box.lastCommandArgs?["cancel"]?.bool == true)
            #expect(box.house.boostUntilMs == nil)
            #expect(model.outcome(boost: on)?.text == "Stopped. The home battery keeps its power.")
            let off = try #require(model.points.first)
            #expect(!off.boostActive)
            #expect(ChargeText.batteryHint(off, surplusOnly: false).text == "Last time it stopped because you stopped it.")

            // Only spare solar holds the battery back, and says so.
            #expect(ChargeText.batteryHint(off, surplusOnly: true) == ("Turn off Only spare solar to use the home battery.", true))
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

            // An unplug ends it, and the view says why.
            await rig.settle { await model.startBoost(off, reservePct: 30, durationS: 3_600) }
            box.setCarPluggedIn(false)
            model.reread()
            await rig.run(2_000)
            let gone = try #require(model.points.first)
            #expect(!gone.boostActive)
            #expect(ChargeText.batteryHint(gone, surplusOnly: false).text == "Last time it stopped because the car was unplugged.")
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
    /// once just after the time, so Start comes back with the reason
    /// (Codex on srcfl/ftw-app#194).
    @Test func aBoostWhoseTimeIsUpGoesBackToStart() async throws {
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
            #expect(ChargeText.batteryHint(after, surplusOnly: false).text == "Last time it stopped because its time was up.")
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
            #expect(ChargeText.left(untilMs: 65 * 60_000 + 30_000, nowMs: 0) == "1\u{00A0}h 5\u{00A0}min")
            #expect(ChargeText.left(untilMs: 60 * 60_000 + 59_000, nowMs: 0) == "1\u{00A0}h")
            #expect(ChargeText.left(untilMs: 20_000, nowMs: 0) == "1\u{00A0}min")
            #expect(ChargeWords.text("Only spare solar") == "Bara solöverskott")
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
        let view = try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .appendingPathComponent("../../../FTW/Car/ChargeControls.swift").standardizedFileURL, encoding: .utf8)
        let said = try Regex(#"(?:ChargeWords\.(?:text|format)\(|en = )"((?:[^"\\]|\\.)*)""#)
        let words = (source + view).matches(of: said).compactMap { $0.output[1].substring.map(String.init) }
        #expect(words.count > 30)
        for word in words where !word.contains("\\(") {
            #expect(ChargeWords.sv[word] != nil || NodeWords.sv[word] != nil || AppWords.sv[word] != nil, "no Swedish for \"\(word)\"")
        }
    }
}
