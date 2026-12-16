import Foundation
import Testing
@testable import FTWKit

/// A box that answers the device setup as a test says.
@MainActor
final class ScriptedSetupBox: DeviceSetupBox {
    private var looks: [JSON]
    private var tests: [JSON]
    var startError: (any Error)?
    /// The first starts that find no box yet.
    var startFailures = 0
    var addError: (any Error)?
    private var calls: [(APIMethod, String, JSON?)] = []

    init(looks: [JSON], tests: [JSON] = []) {
        self.looks = looks
        self.tests = tests
    }

    var asked: [String] { calls.map { "\($0.0.rawValue) \($0.1)" } }
    var adds: [JSON] { calls.filter { $0.1 == "/api/devices/add" }.compactMap(\.2) }

    func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON? {
        do {
            calls.append((method, path, body))
            switch path {
            case "/api/discovery" where method == .post:
                if let startError { throw startError }
                if startFailures > 0 {
                    startFailures -= 1
                    throw BoxAPIError(code: "E_NO_ANSWER", help: "", status: nil)
                }
                return .object([("state", .string("scanning"))])
            case "/api/discovery":
                return looks.count > 1 ? looks.removeFirst() : looks.first
            case "/api/drivers/test":
                return tests.count > 1 ? tests.removeFirst() : tests.first
            case "/api/devices/add":
                if let addError { throw addError }
                return .object([("status", .string("ok"))])
            default:
                return nil
            }
        }
    }
}

@Suite @MainActor struct DeviceSetupTests {
    static let scanning = JSON.object([("state", .string("scanning"))])

    static func device(_ ip: String, _ name: String, reads: [String], configured: String? = nil) -> JSON {
        var suggestion: [(String, JSON)] = [
            ("name", .string(name)), ("manufacturer", .string("Maker")),
            ("capabilities", .array(reads.map { .string($0) })),
            ("driver", .object([("name", .string(name.lowercased())), ("lua", .string("\(name.lowercased()).lua"))])),
        ]
        if let configured { suggestion.append(("configured", .string(configured))) }
        return .object([("ip", .string(ip)), ("port", .number(502)), ("protocol", .string("modbus")), ("suggestion", .object(suggestion))])
    }

    static let found = JSON.object([
        ("state", .string("done")), ("site_meter", .bool(false)),
        ("devices", .array([
            device("192.168.1.21", "Meter", reads: ["meter"]),
            device("192.168.1.20", "Inverter", reads: ["meter", "pv", "battery"]),
            device("192.168.1.22", "Old", reads: ["pv"], configured: "old"),
            .object([("ip", .string("192.168.1.30")), ("port", .number(502)), ("protocol", .string("modbus"))]),
            .object([("ip", .string("192.168.1.40")), ("port", .number(80)), ("protocol", .string("http"))]),
        ])),
    ])

    static func tried(_ ok: Bool, type: String = "meter", watts: Double = -600) -> JSON {
        .object([("ok", .bool(ok)), ("readings", .array([.object([("type", .string(type)), ("raw_w", .number(watts))])]))])
    }

    @Test func theBoxLooksAndEachDeviceIsAddedOrLeftOut() async {
        let box = ScriptedSetupBox(looks: [Self.scanning, Self.scanning, Self.found], tests: [Self.tried(true)])
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        #expect(setup.phase == .offering)
        #expect(setup.offers.map(\.name) == ["Meter", "Inverter"])
        #expect(setup.alreadySetUp.map(\.configured) == ["old"])
        #expect(setup.unrecognised == 1)
        // The first meter measures the whole home, until one does.
        #expect(setup.current?.name == "Meter")
        #expect(setup.measuresHome)

        await setup.add()
        #expect(box.asked.suffix(2) == ["POST /api/drivers/test", "POST /api/devices/add"])
        #expect(box.adds.first?["site_meter"]?.bool == true)
        #expect(box.adds.first?["driver"]?["lua"]?.string == "meter.lua")
        #expect(setup.outcomes["192.168.1.21:502"] == .added(reading: "Grid 0.6 kW"))
        #expect(setup.current?.name == "Inverter")
        #expect(!setup.measuresHome)

        await setup.skip()
        #expect(setup.phase == .done)
        #expect(setup.added.map(\.name) == ["Meter"])
        #expect(setup.outcomes["192.168.1.20:502"] == .skipped)
    }

    @Test func aTypeCodeIsNotAModelName() {
        #expect(DeviceSetupModel.modelName("SH10RT") == "SH10RT")
        #expect(DeviceSetupModel.modelName("0x0E0E") == nil)
        #expect(DeviceSetupModel.modelName("0X1f") == nil)
        #expect(DeviceSetupModel.modelName("") == nil)
        #expect(DeviceSetupModel.modelName(nil) == nil)
        #expect(DeviceSetupModel.modelName("0x") == "0x")
    }

    /// A Face ID the owner dismissed is no fault: the device stays on offer
    /// with nothing said, and Add asks again. Any other refusal has words.
    @Test func aDismissedFaceIDSaysNothingAndTheDeviceStaysOnOffer() async {
        let box = ScriptedSetupBox(looks: [Self.found], tests: [Self.tried(true), Self.tried(true)])
        box.addError = BoxAPIError(code: "E_NEEDS_STEP_UP", help: "", status: nil)
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        await setup.add()
        #expect(setup.phase == .offering)
        #expect(setup.message == nil)
        #expect(setup.added.isEmpty)
        box.addError = BoxAPIError(code: "E_NO_ANSWER", help: "", status: nil)
        await setup.add()
        #expect(setup.message == "That didn't work. Try again.")
        box.addError = nil
        await setup.add()
        #expect(setup.added.count == 1)
        #expect(setup.message == nil)
    }

    /// Devices found and every one left out is not "no devices found".
    @Test func devicesAllLeftOutAreNotNoneFound() async {
        let fresh = JSON.object([
            ("state", .string("done")), ("site_meter", .bool(false)),
            ("devices", .array([Self.device("192.168.1.21", "Meter", reads: ["meter"]),
                                Self.device("192.168.1.20", "Inverter", reads: ["pv"])])),
        ])
        let box = ScriptedSetupBox(looks: [fresh])
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        #expect(!setup.leftAllOut)
        while setup.phase == .offering { await setup.skip() }
        #expect(setup.phase == .done)
        #expect(setup.leftAllOut)
        #expect(!setup.offers.isEmpty)

        let none = DeviceSetupModel(box: ScriptedSetupBox(looks: [.object([("state", .string("done")), ("devices", .array([]))])]), tick: {})
        await none.start()
        #expect(none.phase == .done)
        #expect(!none.leftAllOut)
    }

    @Test func aDeviceThatDoesNotAnswerIsNotAdded() async {
        let box = ScriptedSetupBox(looks: [Self.found], tests: [Self.tried(false), Self.tried(true, type: "pv", watts: 2400)])
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        await setup.add()
        #expect(setup.phase == .offering)
        #expect(setup.current?.name == "Meter")
        #expect(setup.message?.contains("192.168.1.21") == true)
        #expect(box.adds.isEmpty)
        // Tried again, it answers.
        await setup.add()
        #expect(setup.outcomes["192.168.1.21:502"] == .added(reading: "Solar 2.4 kW"))
        #expect(setup.message == nil)
    }

    @Test func aDeviceSetUpMeanwhileCountsAsAdded() async {
        let box = ScriptedSetupBox(looks: [Self.found], tests: [Self.tried(true)])
        box.addError = BoxAPIError(code: "HTTP_409", help: "", status: 409)
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        await setup.add()
        #expect(setup.current?.name == "Inverter")
        #expect(setup.added.map(\.name) == ["Meter"])
    }

    @Test func anAddTheBoxRefusesStaysOnOffer() async {
        let box = ScriptedSetupBox(looks: [Self.found], tests: [Self.tried(true)])
        box.addError = BoxAPIError(code: "HTTP_400", help: "Your box couldn't do that.", status: 400)
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        await setup.add()
        #expect(setup.phase == .offering)
        #expect(setup.current?.name == "Meter")
        #expect(setup.message == "Your box couldn't do that.")
        #expect(setup.outcomes.isEmpty)
    }

    @Test func aBoxThatDoesNotAnswerYetIsAskedAgain() async {
        let box = ScriptedSetupBox(looks: [Self.found], tests: [Self.tried(true)])
        box.startFailures = 3
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        #expect(setup.phase == .offering)
        #expect(box.asked.prefix(4) == ["POST /api/discovery", "POST /api/discovery", "POST /api/discovery", "POST /api/discovery"])
    }

    @Test func aBoxTooOldToLookSaysWhereElse() async {
        let box = ScriptedSetupBox(looks: [])
        box.startError = BoxAPIError(code: "HTTP_404", help: "That's no longer on your box.", status: 404)
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        #expect(setup.phase == .failed)
        #expect(setup.message == "Your box can't look for devices yet. You can set them up on the box's page.")
    }

    @Test func aLookThatFailsOrNeverEndsSaysSo() async {
        let failed = ScriptedSetupBox(looks: [Self.scanning, .object([("state", .string("failed"))])])
        let setup = DeviceSetupModel(box: failed, tick: {})
        await setup.start()
        #expect(setup.phase == .failed)
        #expect(setup.message == "Your box could not look at the network. Try again.")

        let endless = ScriptedSetupBox(looks: [Self.scanning])
        let waiting = DeviceSetupModel(box: endless, tick: {})
        await waiting.start()
        #expect(waiting.phase == .failed)
        #expect(waiting.message == "Your box took too long to look. Try again.")
        #expect(endless.asked.count == 1 + DeviceSetupModel.lookTicks)
    }

    @Test func nothingFoundIsDoneAtOnce() async {
        let box = ScriptedSetupBox(looks: [.object([("state", .string("done")), ("devices", .array([]))])])
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        #expect(setup.phase == .done)
        #expect(setup.offers.isEmpty)
    }
}
