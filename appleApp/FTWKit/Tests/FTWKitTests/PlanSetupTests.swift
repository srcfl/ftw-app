import Foundation
import Testing
@testable import FTWKit

/// A box with one battery, whose plan goes through `states` once it was
/// asked to turn it on. Nil: the box is restarting and does not answer.
@MainActor
private final class PlanBox: DeviceSetupBox {
    static let off = """
        {"state":"off","site_meter":true,"price_zone":"","fuse_a":0,"phases":3,"devices":[{"driver":"sungrow","name":"Sungrow SH","capacity_wh":0}]}
        """
    static let zones = """
        {"zones":[{"code":"FI","country":"Finland","name":"Finland"},{"code":"NO1","country":"Norway","name":"Norway — Oslo"},
        {"code":"SE3","country":"Sweden","name":"Sweden — Stockholm"},{"code":"SE4","country":"Sweden","name":"Sweden — Malmö"}]}
        """

    let plan: String
    var states: [String?]
    var looks = #"{"state":"done","site_meter":false,"devices":[]}"#
    var refusal: (any Error)?
    private(set) var sent: JSON?

    init(_ plan: String = PlanBox.off, states: [String?] = ["working", nil, "on"]) {
        self.plan = plan
        self.states = states
    }

    func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON? {
        func json(_ s: String) throws -> JSON { try JSON(parsing: Array(s.utf8)) }
        switch path {
        case "/api/prices/zones": return try json(Self.zones)
        case "/api/discovery": return try json(looks)
        case "/api/drivers/test": return try json(#"{"ok":true}"#)
        case "/api/setup/plan" where method == .post:
            if let refusal { throw refusal }
            sent = body
            return nil
        case "/api/setup/plan" where sent != nil:
            guard let state = states.count > 1 ? states.removeFirst() : states[0] else { throw BoxAPIError(code: "E_NO_ANSWER", help: "", status: nil) }
            return .object([("state", .string(state))])
        case "/api/setup/plan": return try json(plan)
        default: return nil
        }
    }
}

@Suite @MainActor struct PlanSetupTests {
    private func loaded(_ box: PlanBox, country: String = "Finland") async -> PlanSetupModel {
        let plan = PlanSetupModel(box: box, tick: {}, country: country)
        await plan.load()
        return plan
    }

    @Test func threeAnswersTurnOnThePlan() async throws {
        let box = PlanBox()
        let plan = await loaded(box, country: "Sweden")
        #expect(plan.offered)
        AppWords.$language.withValue(.en) {
            #expect(plan.areas.map { $0.map(\.label) } == [["SE3 · Stockholm", "SE4 · Malmö"], ["Finland", "NO1 · Oslo", "Not in the list"]])
            #expect(PlanSetupModel.Fuse(amps: 20, phases: 3).label == "20 A, 3 phases")
        }
        // Of several areas the owner chooses, and nothing is guessed.
        #expect(plan.area == nil && plan.fuse == nil && !plan.ready)
        plan.area = plan.areas[0][0]
        plan.fuse = .init(amps: 20, phases: 3)
        #expect(!plan.ready)
        plan.batteries[0].size = "9,6"
        #expect(plan.ready)

        // The box restarts on the way and does not answer for a while.
        await plan.turnOn()
        #expect(plan.isOn && plan.message == nil)
        let sent = try #require(box.sent)
        #expect(sent["price_zone"]?.string == "SE3" && sent["fuse_a"]?.number == 20 && sent["phases"]?.number == 3)
        #expect(sent["batteries"]?["sungrow"]?.number == 9_600 && sent["confirmed"]?.bool == true)
    }

    @Test func aBatterysSizeIsANumberAHomeCanHave() async {
        let plan = await loaded(PlanBox())
        // A country that is one area is chosen.
        #expect(plan.area?.code == "FI")
        plan.fuse = .init(amps: 25, phases: 3)
        for (typed, good) in [("", false), ("0", false), ("9600", false), ("x", false), ("0.5", true), (" 10 ", true), ("9.6", true)] {
            plan.batteries[0].size = typed
            #expect(plan.ready == good, "\(typed)")
        }
    }

    @Test func aMeterThatDoesNotAnswerIsSaidAndCanBeTriedAgain() async {
        let plan = await loaded(PlanBox(states: ["working", "failed", "on"]))
        plan.fuse = .init(amps: 25, phases: 3)
        plan.batteries[0].size = "10"
        await plan.turnOn()
        #expect(!plan.isOn && !plan.turningOn)
        #expect(plan.message == NodeWords.text("The box could not read your meter, so it only measures for now. Try again."))
        await plan.turnOn()
        #expect(plan.isOn && plan.message == nil)
    }

    /// A Face ID the owner dismissed is no fault; the button asks again.
    @Test func aDismissedFaceIDSaysNothing() async {
        let box = PlanBox()
        box.refusal = BoxAPIError(code: "E_NEEDS_STEP_UP", help: "", status: nil)
        let plan = await loaded(box)
        plan.fuse = .init(amps: 25, phases: 3)
        plan.batteries[0].size = "10"
        await plan.turnOn()
        #expect(plan.message == nil && !plan.turningOn && plan.ready)
    }

    @Test func nothingToControlIsNothingToAsk() async {
        for answer in [
            #"{"state":"off","site_meter":true,"devices":[]}"#,
            PlanBox.off.replacingOccurrences(of: #""site_meter":true"#, with: #""site_meter":false"#),
            PlanBox.off.replacingOccurrences(of: #""off""#, with: #""on""#),
            "{}",
        ] {
            #expect(await !loaded(PlanBox(answer)).offered, "\(answer)")
        }
    }

    /// A box left measuring says why at the end of the setup, rather than
    /// looking done (Viktor's box, 19 December 2026). A plan that is on,
    /// or a box that cannot say, has nothing to explain.
    @Test func aBoxLeftMeasuringSaysWhy() async {
        let noMeter = await loaded(PlanBox(PlanBox.off.replacingOccurrences(of: #""site_meter":true"#, with: #""site_meter":false"#)))
        #expect(noMeter.onlyMeasures == NodeWords.text("FTW only measures for now: none of your devices measures the whole home at the grid. Choose the device that does on the box's page, and FTW can run the plan."))
        let noBattery = await loaded(PlanBox(#"{"state":"off","site_meter":true,"devices":[]}"#))
        #expect(noBattery.onlyMeasures == NodeWords.text("FTW only measures for now: it found no battery it can control."))
        #expect(await loaded(PlanBox(PlanBox.off)).onlyMeasures == nil)
        #expect(await loaded(PlanBox(PlanBox.off.replacingOccurrences(of: #""off""#, with: #""on""#))).onlyMeasures == nil)
        #expect(await loaded(PlanBox("{}")).onlyMeasures == nil)
    }

    /// What an earlier try saved is there again.
    @Test func theAnswersOfAnEarlierTryAreKept() async {
        let plan = await loaded(PlanBox("""
            {"state":"failed","site_meter":true,"price_zone":"SE4","fuse_a":16,"phases":1,"devices":[{"driver":"a","name":"A","capacity_wh":9600},{"driver":"b","name":"B","capacity_wh":10000}]}
            """), country: "Sweden")
        #expect(plan.area?.code == "SE4" && plan.fuse == .init(amps: 16, phases: 1))
        #expect(plan.batteries.map(\.size) == ["9.6", "10"])
        #expect(plan.ready)
    }

    /// The plan follows the last device, added or left out, and a look that
    /// found nothing new.
    @Test func thePlanIsAskedOnceTheDevicesAreDone() async {
        let box = PlanBox()
        box.looks = #"{"state":"done","site_meter":false,"devices":[{"ip":"192.168.1.20","port":502,"protocol":"modbus","suggestion":{"name":"Inverter","capabilities":["meter","battery"],"driver":{"name":"i"}}}]}"#
        for add in [true, false] {
            let setup = DeviceSetupModel(box: box, tick: {})
            await setup.start()
            #expect(setup.phase == .offering && !setup.plan.offered)
            if add { await setup.add() } else { await setup.skip() }
            #expect(setup.phase == .done && setup.plan.offered)
        }
        box.looks = #"{"state":"done","site_meter":true,"devices":[]}"#
        let again = DeviceSetupModel(box: box, tick: {})
        await again.start()
        #expect(again.phase == .done && again.plan.offered)
    }
}
