import Foundation
import Testing
@testable import FTWKit

/// A box that says which devices it reads, which it has known, and whether
/// a plan waits. Nil is a box that does not answer.
@MainActor
private final class StartBox: SetupBox {
    var drivers: String?
    var known: String? = #"{"devices":[]}"#
    var plan: String? = #"{"state":"on","site_meter":true,"devices":[]}"#
    private(set) var asked: [String] = []

    init(drivers: String?) { self.drivers = drivers }

    func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON? {
        asked.append("\(method.rawValue) \(path)")
        func json(_ s: String) throws -> JSON { try JSON(parsing: Array(s.utf8)) }
        switch path {
        case "/api/drivers":
            guard let drivers else { throw BoxAPIError(code: "E_NO_ANSWER", help: "", status: nil) }
            return try json(drivers)
        case "/api/devices":
            guard let known else { throw BoxAPIError(code: "E_NO_ANSWER", help: "", status: nil) }
            return try json(known)
        case "/api/setup/plan":
            guard let plan else { throw BoxAPIError(code: "E_NO_ANSWER", help: "", status: nil) }
            return try json(plan)
        case "/api/prices/zones": return try json(#"{"zones":[{"code":"SE3","country":"Sweden","name":"Sweden — Stockholm"}]}"#)
        default: return nil
        }
    }
}

/// Pairing ends at the home. What is left of its setup, the home asks for.
@Suite @MainActor struct HomeStartTests {
    static let waiting = #"{"state":"off","site_meter":true,"price_zone":"","fuse_a":0,"phases":3,"devices":[{"driver":"solis","name":"Solis hybrid","capacity_wh":0}]}"#

    @Test func aHomeWithoutDevicesAsksForThem() async {
        let box = StartBox(drivers: "{}")
        let start = HomeStartModel(box: box, owner: { true }, tick: {})
        #expect(!start.addsDevices && !start.turnsOnPlan)
        await start.load()
        #expect(start.addsDevices)
        #expect(!start.turnsOnPlan)
        // No device, no plan to ask about.
        #expect(box.asked == ["GET /api/drivers", "GET /api/devices"])

        box.drivers = #"{"solis":{"Status":0,"TickCount":12}}"#
        await start.load()
        #expect(!start.addsDevices)
        #expect(start.devices == 1)
    }

    @Test func aBatteryThatWaitsForItsPlanIsOffered() async {
        let box = StartBox(drivers: #"{"solis":{"Status":0},"meter":{"Status":0}}"#)
        box.plan = Self.waiting
        let start = HomeStartModel(box: box, owner: { true }, tick: {})
        await start.load()
        #expect(start.devices == 2)
        #expect(start.turnsOnPlan)
        #expect(start.plan.batteries.map(\.name) == ["Solis hybrid"])

        // A box that does not answer for a moment leaves the offer as it was.
        box.plan = nil
        await start.load()
        #expect(start.turnsOnPlan)

        // Turned on, from here or from the box's own page: no longer offered.
        box.plan = #"{"state":"on","site_meter":true,"devices":[{"driver":"solis","name":"Solis hybrid","capacity_wh":9600}]}"#
        await start.load()
        #expect(!start.turnsOnPlan)
        #expect(!start.plan.offered)
    }

    /// A driver that did not start is not among those the box reads, yet the
    /// home has its device: the box remembers each one it has known, and
    /// such a home is not asked for devices.
    @Test func aDriverThatDidNotStartIsStillADevice() async {
        let box = StartBox(drivers: "{}")
        box.known = #"{"devices":[{"device_id":"a1","driver_name":"solis","make":"Ginlong Solis"}]}"#
        let start = HomeStartModel(box: box, owner: { true }, tick: {})
        await start.load()
        #expect(!start.addsDevices)
        #expect(start.devices == 1)
        // The plan is asked about for devices the box reads, not for these.
        #expect(box.asked == ["GET /api/drivers", "GET /api/devices"])
        #expect(!start.turnsOnPlan)

        // A box that reads none and cannot say what it has known says nothing.
        let quiet = StartBox(drivers: "{}")
        quiet.known = nil
        let unknown = HomeStartModel(box: quiet, owner: { true }, tick: {})
        await unknown.load()
        #expect(unknown.devices == nil && !unknown.addsDevices)
    }

    /// A box that does not answer leaves what is known as it is, and one
    /// that never answered is not taken to be empty.
    @Test func aBoxThatDoesNotAnswerIsNotTakenToBeEmpty() async {
        let box = StartBox(drivers: nil)
        let start = HomeStartModel(box: box, owner: { true }, tick: {})
        await start.load()
        #expect(start.devices == nil && !start.addsDevices)

        box.drivers = "{}"
        await start.load()
        #expect(start.addsDevices)
        box.drivers = nil
        await start.load()
        #expect(start.addsDevices)
        // An answer that is no list of devices says nothing either.
        box.drivers = "[]"
        await start.load()
        #expect(start.addsDevices)
    }

    @Test func onlyAnOwnerIsAsked() async {
        let box = StartBox(drivers: "{}")
        var owner = false
        let start = HomeStartModel(box: box, owner: { owner }, tick: {})
        await start.load()
        #expect(box.asked.isEmpty)
        #expect(!start.addsDevices && !start.pointsToBoxPage)
        owner = true
        await start.load()
        #expect(start.addsDevices && start.pointsToBoxPage)
        owner = false
        await start.load()
        #expect(!start.addsDevices && !start.pointsToBoxPage)
    }
}
