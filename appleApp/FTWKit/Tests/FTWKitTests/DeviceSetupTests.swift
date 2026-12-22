import Foundation
import Testing
@testable import FTWKit

/// Something done once, at a moment a test picks: a tap at a look's first tick.
@MainActor
final class Once {
    var act: (() async -> Void)?
    func run() async {
        let now = act
        act = nil
        await now?()
    }
}

/// A box that answers the device setup as a test says.
@MainActor
final class ScriptedSetupBox: DeviceSetupBox {
    private var looks: [JSON]
    private var tests: [JSON]
    var startError: (any Error)?
    var catalog: JSON?
    /// The first starts that find no box yet.
    var startFailures = 0
    /// The first asks for the catalog that find no box yet.
    var catalogFailures = 0
    /// What the box reads now and has known. Nil is a box that does not say.
    var drivers: JSON?
    var devices: JSON?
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
            case "/api/drivers":
                return drivers
            case "/api/devices":
                return devices
            case "/api/drivers/catalog":
                if catalogFailures > 0 {
                    catalogFailures -= 1
                    throw BoxAPIError(code: "E_NO_ANSWER", help: "", status: nil)
                }
                return catalog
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
        #expect(setup.message == "Your box can't look for devices yet.")
        #expect(setup.page == "http://ftw.local:8080")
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
        #expect(setup.nothingKnown)
    }

    /// The scan saw a Solis it does not know. The owner picks Huawei or Solis, with the port the dongle actually uses.
    @Test func aDeviceTheScanDoesNotKnowCanBeAddedByHand() async throws {
        let seen = JSON.object([
            ("state", .string("done")),
            ("devices", .array([.object([("ip", .string("192.168.1.50")), ("port", .number(502)), ("protocol", .string("modbus"))])])),
        ])
        let box = ScriptedSetupBox(looks: [seen], tests: [Self.tried(false), Self.tried(true, type: "battery", watts: -800)])
        box.catalog = Self.catalog
        let setup = DeviceSetupModel(box: box, pageHint: "10.0.0.2:8080", tick: {})
        await setup.start()
        #expect(setup.nothingKnown)
        #expect(setup.unrecognised == 1)
        #expect(setup.page == "http://10.0.0.2:8080")
        await setup.beginManual()
        #expect(setup.phase == .choosing)
        #expect(setup.matching("").map(\.catalogID) == ["huawei", "solis", "goodwe", "meter"])
        #expect(setup.matching("Huawei").map(\.catalogID) == ["huawei"])
        #expect(setup.address == "192.168.1.50")
        let huawei = try #require(setup.catalog.first { $0.catalogID == "huawei" })
        setup.pick(huawei)
        #expect(setup.portText == "502")
        #expect(setup.unitText == "1")
        #expect(setup.note(for: huawei).otherPort == 6607)
        #expect(setup.note(for: huawei).lines.contains { $0.contains("FusionSolar") })
        setup.editAddress("8.8.8.8")
        #expect(!setup.confirmManual())
        #expect(setup.message == "Enter an address on the home network, such as 192.168.1.50.")
        setup.editAddress("192.168.1.50")
        setup.usePort(6607)
        #expect(setup.confirmManual())
        await setup.add()
        #expect(setup.message?.contains("FusionSolar") == true)
        #expect(setup.message?.contains("6607") == true)
        await setup.add()
        #expect(setup.added.map(\.name) == ["Huawei SUN2000 Hybrid Inverter"])
        // Added, it is known: nothing is left that FTW does not know, and
        // the next device's form starts empty.
        #expect(setup.unrecognised == 0)
        #expect(setup.address.isEmpty)
        let driver = box.adds.first?["driver"]
        #expect(driver?["name"]?.string == "huawei")
        #expect(driver?["lua"]?.string == "drivers/huawei.lua")
        #expect(driver?["capabilities"]?["modbus"]?["host"]?.string == "192.168.1.50")
        #expect(driver?["capabilities"]?["modbus"]?["port"]?.number == 6_607.0)
        #expect(driver?["capabilities"]?["modbus"]?["unit_id"]?.number == 1.0)
        #expect(driver?["battery_telemetry_only"]?.bool == true)
        #expect(driver?["config"] == nil)
    }

    /// By hand is there at once: an owner who knows the device does not wait
    /// for the look. The look is left, the box gives its list, and Back
    /// from the list looks again, to the look's own end.
    @Test func byHandIsThereWhileTheBoxLooks() async {
        let box = ScriptedSetupBox(looks: [Self.found], tests: [Self.tried(true)])
        box.catalog = Self.catalog
        let once = Once()
        let setup = DeviceSetupModel(box: box, tick: { await once.run() })
        // The owner taps it at the look's first tick.
        once.act = { await setup.beginManual() }
        await setup.start()
        #expect(setup.phase == .choosing)
        #expect(!setup.catalog.isEmpty)
        #expect(setup.backLooksAgain)
        // The look was left: the box was never asked what it had found.
        #expect(box.asked == ["POST /api/discovery", "GET /api/drivers/catalog", "GET /api/drivers"])

        await setup.start()
        #expect(setup.phase == .offering)
        #expect(setup.lookEnded && !setup.backLooksAgain)
    }

    /// A device FTW reads already is not tried again when it is named by
    /// hand: many take one caller at a time, and the try would hang on the
    /// one FTW holds. It is said to be there. One whose driver no longer
    /// runs, and another port at the same address, are tried as any other.
    @Test func aDeviceTheBoxAlreadyReadsIsNotTriedAgain() async throws {
        let nothing = JSON.object([("state", .string("done")), ("site_meter", .bool(true)), ("devices", .array([]))])
        let box = ScriptedSetupBox(looks: [nothing], tests: [Self.tried(true, type: "battery", watts: -800)])
        box.catalog = Self.catalog
        box.drivers = .object([("solis", .object([]))])
        box.devices = .object([("devices", .array([
            .object([("driver_name", .string("solis")), ("endpoint", .string("modbus://192.168.1.65:502"))]),
            .object([("driver_name", .string("gone")), ("endpoint", .string("modbus://192.168.1.70:502"))]),
        ]))])
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        await setup.beginManual()
        let huawei = try #require(setup.catalog.first { $0.catalogID == "huawei" })
        setup.pick(huawei)
        setup.editAddress("192.168.1.65")
        setup.usePort(502)
        #expect(!setup.confirmManual())
        #expect(setup.message == "FTW already reads a device at this address.")
        #expect(setup.phase == .choosing)
        #expect(!box.asked.contains("POST /api/drivers/test"))

        // The device whose driver is gone is no longer read: it is tried.
        setup.editAddress("192.168.1.70")
        #expect(setup.confirmManual())
        setup.back()
        // Another port at the first address is another device.
        setup.pick(huawei)
        setup.editAddress("192.168.1.65")
        setup.usePort(6607)
        #expect(setup.confirmManual())
        #expect(setup.message == nil)
        #expect(DeviceSetupModel.place(ofEndpoint: "modbus://[FE80::1]:502") == "fe80::1:502")
        #expect(DeviceSetupModel.place(ofEndpoint: "192.168.1.65") == nil)
    }

    /// A look that failed still has the list by hand, and Back from it
    /// tries the look again.
    @Test func aLookThatFailedStillHasTheListByHand() async {
        let box = ScriptedSetupBox(looks: [JSON.object([("state", .string("failed"))])])
        box.catalog = Self.catalog
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        #expect(setup.phase == .failed)
        await setup.beginManual()
        #expect(setup.phase == .choosing && setup.message == nil)
        #expect(!setup.catalog.isEmpty)
        #expect(setup.backLooksAgain)
    }

    /// A new box restarts once right after it is paired. An owner whose
    /// look found nothing and who then opens the list waits for it, and
    /// gets it: the box is asked again until it answers. One that stays
    /// away is said so.
    @Test func aBoxOnItsWayBackIsAskedAgainForItsList() async {
        let nothing = JSON.object([("state", .string("done")), ("site_meter", .bool(false)), ("devices", .array([]))])
        let box = ScriptedSetupBox(looks: [nothing])
        box.catalog = Self.catalog
        let setup = DeviceSetupModel(box: box, tick: {})
        await setup.start()
        #expect(setup.phase == .done && setup.nothingKnown)
        box.catalogFailures = 3
        await setup.beginManual()
        #expect(setup.phase == .choosing)
        #expect(box.asked.filter { $0 == "GET /api/drivers/catalog" }.count == 4)
        #expect(!setup.catalog.isEmpty)
        #expect(setup.message == nil)
        #expect(!setup.catalogLoading)

        let away = ScriptedSetupBox(looks: [nothing])
        away.catalog = Self.catalog
        let waiting = DeviceSetupModel(box: away, tick: {})
        await waiting.start()
        away.catalogFailures = DeviceSetupModel.startTries + 1
        await waiting.beginManual()
        #expect(waiting.catalog.isEmpty)
        #expect(waiting.message == "That didn't work. Try again.")
        // Asked again, it is there.
        await waiting.beginManual()
        #expect(!waiting.catalog.isEmpty)
    }

    @Test func theBoxPageIsAHomeAddressWithItsPort() {
        #expect(DeviceSetupModel.page(of: nil) == "http://ftw.local:8080")
        #expect(DeviceSetupModel.page(of: "") == "http://ftw.local:8080")
        #expect(DeviceSetupModel.page(of: "ftw.local") == "http://ftw.local:8080")
        #expect(DeviceSetupModel.page(of: "http://FTW.Local:8080/") == "http://ftw.local:8080")
        #expect(DeviceSetupModel.page(of: "10.0.0.2:8080") == "http://10.0.0.2:8080")
        #expect(DeviceSetupModel.page(of: "10.1.2.3") == "http://10.1.2.3:8080")
        #expect(DeviceSetupModel.page(of: "8.8.8.8") == "http://ftw.local:8080")
        #expect(DeviceSetupModel.page(of: "https://example.com") == "http://ftw.local:8080")
        #expect(DeviceSetupModel.page(of: "evil.com:8080") == "http://ftw.local:8080")
        #expect(DeviceSetupModel.homeAddress("192.168.1.50")?.host == "192.168.1.50")
        #expect(DeviceSetupModel.homeAddress("192.168.1.50:6607")?.port == 6607)
        #expect(DeviceSetupModel.homeAddress("10.0.0.2")?.host == "10.0.0.2")
        #expect(DeviceSetupModel.homeAddress("172.16.0.1")?.host == "172.16.0.1")
        #expect(DeviceSetupModel.homeAddress("169.254.1.1")?.host == "169.254.1.1")
        #expect(DeviceSetupModel.homeAddress("8.8.8.8") == nil)
        #expect(DeviceSetupModel.homeAddress("ftw.local") == nil)
        #expect(DeviceSetupModel.homeAddress("10.00.0.1") == nil)
    }

    private static var catalog: JSON {
        func entry(_ id: String, _ name: String, protocols: [String], reads: [String], readOnly: Bool = false, version: String = "1.0.0") -> JSON {
            .object([
                ("id", .string(id)), ("name", .string(name)), ("manufacturer", .string(name)),
                ("path", .string("drivers/\(id).lua")), ("filename", .string("\(id).lua")),
                ("protocols", .array(protocols.map { .string($0) })),
                ("capabilities", .array(reads.map { .string($0) })),
                ("read_only", .bool(readOnly)), ("version", .string(version)),
                ("connection_defaults", .object([("port", .number(502)), ("unit_id", .number(1))])),
                ("setup_hint", .string("Ask your installer.")),
            ])
        }
        return .object([("entries", .array([
            entry("solis", "Solis hybrid inverter", protocols: ["modbus"], reads: ["meter", "pv", "battery"]),
            entry("huawei", "Huawei SUN2000 Hybrid Inverter", protocols: ["modbus"], reads: ["meter", "pv", "battery"], readOnly: true, version: "2.2.2"),
            entry("goodwe", "GoodWe hybrid", protocols: ["modbus"], reads: ["pv", "battery"], version: "1.0.2"),
            entry("cloud", "Cloud", protocols: ["http"], reads: ["pv"]),
            entry("meter", "Grid meter", protocols: ["modbus"], reads: ["meter"]),
        ]))])
    }
}
