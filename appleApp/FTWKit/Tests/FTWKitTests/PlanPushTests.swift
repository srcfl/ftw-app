import Foundation
import Testing
@testable import FTWKit
import FTWDemo

/// The plan reaches the car the moment the box replans. A box that pushes
/// its plan redraws each car from the push; an older box is read once when
/// FTW Cloud says a cable went in, each quarter while a car is plugged in,
/// and every 15 s while it says the plan is being made.
@MainActor
@Suite struct PlanPushTests {
    typealias Rig = CarFlowTests.Rig

    func reads(_ box: SimulatedBox) -> Int { box.receivedRequests.filter { $0 == "GET /api/loadpoints" }.count }

    /// The bytes srcfl/ftw pins in TestThePlanWithChargersVector.
    @Test func thePlanWithChargersDecodesFromTheBoxsBytes() throws {
        let hex = "a6637265760765736c6f747381a765677269645719012c66726561736f6e70657870656e736976655f696d706f72746773746172744d731b000001a131ea48806862617474657279573904af6a6475726174696f6e4d731a000dbba06a70726963654d696e6f7218576b736f635065726d696c6c65190280657374616c65f4686365696c696e6757f668636861726765727382a962696465656173656567676f616c5265761acafebabe6770656e64696e67f467746f74616c5768191ce86777696e646f777381a3627768191ce865656e644d731b000001a1325825806773746172744d731b000001a131ea4880686f75746461746564f469706c7567676564496ef56b73686f727466616c6c57681904b06c677269644465666572726564f5a9626964666761726167656563617249647820303132333435363738396162636465663031323334353637383961626364656667676f616c526576076770656e64696e67f567746f74616c5768006777696e646f777380686f75746461746564f569706c7567676564496ef46c677269644465666572726564f468757074696d654d731a0036ee80"
        let plan = Plan(try decodeCBOR(Bytes(hex: hex)))
        #expect(plan.rev == 7)
        #expect(plan.slots.first?.socPermille == 640)
        let chargers = try #require(plan.chargers)
        #expect(chargers == [
            PlanCharger(id: "easee", pluggedIn: true, gridDeferred: true, goalRev: 3_405_691_582, windows: [Loadpoint.Window(fromMs: 1_791_838_800_000, toMs: 1_791_846_000_000, peakW: nil, energyWh: 7_400)], totalWh: 7_400, shortfallWh: 1_200),
            PlanCharger(id: "garage", carId: "0123456789abcdef0123456789abcdef", pluggedIn: false, pending: true, outdated: true, goalRev: 7, windows: [], totalWh: 0),
        ])
        // A plan from a box without chargers says so with nil, not an empty
        // list.
        #expect(Plan(Plan(rev: 1, uptimeMs: 0, slots: [], stale: false, ceilingW: nil).wire).chargers == nil)
        #expect(Plan(plan.wire) == plan)
    }

    /// The bytes srcfl/ftw#2185 pins in TestPlanCarSlotsVector: each
    /// charger's slots with power, what the charge costs and whether the
    /// level is the box's estimate.
    @Test func theCarsSlotsDecodeFromTheBoxsBytes() throws {
        let hex = "a6637265760865736c6f747382a6656772696457192cec66726561736f6e6469646c656773746172744d731b000001a131ea4880686261747465727957006a6475726174696f6e4d731a000dbba06a70726963654d696e6f721864a6656772696457192cec66726561736f6e6469646c656773746172744d731b000001a131f80420686261747465727957006a6475726174696f6e4d731a000dbba06a70726963654d696e6f721864657374616c65f4686365696c696e6757f668636861726765727381ab62696465656173656565736c6f747382a56177192af8656772696457192af86773746172744d731b000001a131ea48806a6475726174696f6e4d731a000dbba06b736f635065726d696c6c651901b1a56177192af8656772696457191b586773746172744d731b000001a131f804206a6475726174696f6e4d731a000dbba06b736f635065726d696c6c651901da67676f616c526576076770656e64696e67f467746f74616c576819157c6777696e646f777381a362776819157c65656e644d731b000001a13205bfc06773746172744d731b000001a131ea4880686f75746461746564f469636f73744d696e6f7219036169706c7567676564496ef56b736f63457374696d617465f56c677269644465666572726564f468757074696d654d731a0036ee80"
        let plan = Plan(try decodeCBOR(Bytes(hex: hex)))
        #expect(plan.rev == 8)
        let car = try #require(plan.chargers?.first)
        #expect(car.id == "easee" && car.pluggedIn && car.goalRev == 7)
        #expect(car.windows == [Loadpoint.Window(fromMs: 1_791_838_800_000, toMs: 1_791_840_600_000, peakW: nil, energyWh: 5_500)])
        #expect(car.totalWh == 5_500)
        #expect(car.slots == [
            PlanCharger.Slot(startMs: 1_791_838_800_000, durationMs: 900_000, w: 11_000, gridW: 11_000, socPermille: 433),
            PlanCharger.Slot(startMs: 1_791_839_700_000, durationMs: 900_000, w: 11_000, gridW: 7_000, socPermille: 474),
        ])
        #expect(car.slots[1].endMs == 1_791_840_600_000)
        #expect(car.costMinor == 865)
        #expect(car.socEstimate)
        #expect(Plan(plan.wire) == plan)
        // A charger from a box before the slots: none, no cost, no estimate,
        // also from a cache written before them.
        let old = PlanCharger(id: "easee", pluggedIn: true, goalRev: 1, windows: [], totalWh: 0)
        #expect(old.slots.isEmpty && old.costMinor == nil && !old.socEstimate)
        var json = try JSONSerialization.jsonObject(with: JSONEncoder().encode(car)) as! [String: Any]
        json["slots"] = nil
        json["costMinor"] = nil
        json["socEstimate"] = nil
        let cached = try JSONDecoder().decode(PlanCharger.self, from: JSONSerialization.data(withJSONObject: json))
        #expect(cached.slots.isEmpty && cached.costMinor == nil && !cached.socEstimate && cached.windows == car.windows)
    }

    /// The car's clock reads the slots, and a box before them its windows.
    @Test func theClockReadsTheSlotsOrTheWindows() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        home.loadpoints.activate()
        await rig.run(1_500)
        box.replan()
        await rig.run(1_500)
        let lp = try #require(home.loadpoints.points.first)
        let clock = home.loadpoints.clockSlots(lp)
        #expect(!clock.fromWindows)
        #expect(!clock.slots.isEmpty)
        // Only slots with power, each a run of whole quarters or less.
        #expect(clock.slots.allSatisfy { $0.w > 0 && $0.endMs > $0.startMs })
        let planned = try #require(home.loadpoints.windows["garage"]).compactMap(\.energyWh).reduce(0, +)
        let slotted = clock.slots.map { $0.w * ($0.endMs - $0.startMs) / 3_600_000 }.reduce(0, +)
        #expect(abs(planned - slotted) < 50)
        #expect(home.loadpoints.clockCost(lp) != nil)

        box.slotsInPlan = false
        box.replan()
        await rig.run(1_500)
        let old = home.loadpoints.clockSlots(try #require(home.loadpoints.points.first))
        #expect(old.fromWindows && !old.slots.isEmpty)
        #expect(home.loadpoints.clockCost(try #require(home.loadpoints.points.first)) == nil)
    }

    /// Charging opens before any push: the plan it asks for brings each
    /// charger's slots and cost, as a pushed one does.
    @Test func theAskedPlanBringsTheSlotsAndTheCost() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        home.loadpoints.activate()
        home.nodes.plan.activate()
        await rig.run(3_000)
        let lp = try #require(home.loadpoints.points.first)
        #expect(!home.loadpoints.clockSlots(lp).fromWindows)
        let cost = try #require(home.loadpoints.clockCost(lp))
        #expect(cost.minor > 0 && cost.wh > 0)
    }

    @Test func aPushedPlanMovesTheCarsWindowsWithoutARead() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        home.loadpoints.activate()
        await rig.run(1_500)
        #expect(reads(box) == 1)
        let before = try #require(home.loadpoints.windows["garage"]?.first)

        // The car's level moves on the box, its goal stays: the box replans
        // and pushes, pending at once and then the new plan.
        box.house.carSocFraction = 0.05
        box.replan()
        await rig.run(150)
        #expect(home.loadpoints.points.first?.planPending == true)
        // The box goes on with the plan it has while it makes the next.
        #expect(home.loadpoints.windows["garage"]?.isEmpty == false)
        await rig.run(850)
        let after = try #require(home.loadpoints.windows["garage"]?.first)
        #expect(after.toMs > before.toMs)
        #expect(reads(box) == 1)
        let car = try #require(home.loadpoints.points.first)
        #expect(car.planWindows == [after])
        #expect(!car.planPending)
        #expect(home.loadpoints.shortfallWh["garage"] != nil)
        // Now's strip, the plan view and the watch draw from PlanShare.
        #expect(home.nodes.planShare.entry.charges.first?.toMs == after.toMs)
        #expect(home.nodes.plan.plan?.rev == home.site.session.plan?.rev)

        // Nothing reads the car again while the plan holds.
        await rig.run(60_000, step: 500)
        #expect(reads(box) == 1)
    }

    /// A cable plugged in arrives on the pushed plan: the windows at once,
    /// and one read for the rest of the car.
    @Test func aPlugInOnThePushIsReadOnceForTheRestOfTheCar() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        box.setCarPluggedIn(false)
        await rig.run(1_000)
        home.loadpoints.activate()
        await rig.run(1_500)
        #expect(reads(box) == 1)
        #expect(home.loadpoints.points.first?.pluggedIn == false)

        box.setCarPluggedIn(true)
        // The box says pending as the replan starts; the loopback takes
        // 120 ms. The cable has landed, and the read it asks for has not
        // reached the box yet.
        await rig.run(150)
        #expect(reads(box) == 1)
        #expect(home.loadpoints.points.first?.pluggedIn == true)
        #expect(home.loadpoints.points.first?.planPending == true)
        await rig.run(1_500)
        #expect(reads(box) == 2)
        #expect(home.loadpoints.points.first?.planPending == false)
        #expect(home.loadpoints.windows["garage"]?.isEmpty == false)
        await rig.run(60_000, step: 500)
        #expect(reads(box) == 2)
    }

    /// A goal changed elsewhere (the box's page, another phone) moves the
    /// goal revision on the push: the car is read once for its new goal.
    @Test func aGoalChangedElsewhereIsReadOnce() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        home.loadpoints.activate()
        await rig.run(1_500)
        // A first push gives the goal's revision.
        box.replan()
        await rig.run(1_000)
        #expect(reads(box) == 1)

        box.house.schedule = (0.95, 6 * 60, true, 0b0011111, 0)
        box.replan()
        await rig.run(1_500)
        #expect(reads(box) == 2)
        #expect(home.loadpoints.points.first?.schedule?.socPct == 95)
        await rig.run(60_000, step: 500)
        #expect(reads(box) == 2)
    }

    /// A read the box answered before the cable went in, landing after the
    /// push that says it is in, leaves the cable in.
    @Test func aReadOnTheWireKeepsTheCableANewerPushGave() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        box.setCarPluggedIn(false)
        await rig.run(1_000)
        home.loadpoints.activate()
        await rig.run(1_500)
        #expect(home.loadpoints.points.first?.pluggedIn == false)

        box.answerDelayMs = 2_000
        home.loadpoints.reread()
        await rig.run(300)
        #expect(reads(box) == 2)
        box.setCarPluggedIn(true)
        await rig.run(1_000)
        #expect(home.loadpoints.points.first?.pluggedIn == true)
        // The answer made before the cable went in lands now.
        await rig.run(1_500)
        #expect(home.loadpoints.points.first?.pluggedIn == true)
    }

    /// An older box pushes nothing. FTW Cloud's copy says the cable went in,
    /// and that is one read, which brings the plan.
    @Test func anOldBoxIsReadOnceWhenFTWCloudSaysTheCableWentIn() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        box.pushesPlan = false
        box.setCarPluggedIn(false)
        await rig.run(1_000)
        home.loadpoints.activate()
        await rig.run(1_500)
        #expect(reads(box) == 1)

        box.setCarPluggedIn(true)
        await rig.run(1_000)
        #expect(reads(box) == 1)
        #expect(home.loadpoints.points.first?.pluggedIn == false)

        let car = CarEntry.Car(loadpointID: "garage", pluggedIn: true, socPct: 20, socSource: "assumed", socReadAtMs: nil, powerW: 0, targetSocPct: 80)
        home.site.cloudCars = Stamped([car], asOfMs: rig.scheduler.nowMs, origin: .cloud)
        await rig.run(1_500)
        #expect(reads(box) == 2)
        #expect(home.loadpoints.points.first?.pluggedIn == true)
        #expect(home.loadpoints.windows["garage"]?.isEmpty == false)
        #expect(home.nodes.planShare.entry.charges.isEmpty == false)

        // The same cable again is no news.
        home.site.cloudCars = Stamped([car], asOfMs: rig.scheduler.nowMs, origin: .cloud)
        await rig.run(60_000, step: 500)
        #expect(reads(box) == 2)
    }

    /// An older box that says its plan is being made is asked again about
    /// every 15 s, and no longer once the plan is there.
    @Test func anOldBoxMakingItsPlanIsAskedEvery15s() async throws {
        let rig = Rig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        box.pushesPlan = false
        box.replanMs = 40_000
        // Now asks for the plan, which comes without chargers: an older box.
        home.nodes.plan.activate()
        home.loadpoints.activate()
        await rig.run(2_000)
        #expect(home.site.session.plan != nil)
        #expect(home.site.session.plan?.chargers == nil)

        box.house.schedule = (0.95, 7 * 60, true, 0b0011111, 0)
        box.replan()
        home.loadpoints.reread()
        await rig.run(1_000)
        #expect(home.loadpoints.points.first?.planPending == true)
        let pending = reads(box)
        await rig.run(30_000, step: 250)
        #expect(reads(box) - pending >= 2)
        #expect(reads(box) - pending <= 3)

        // The plan is made at 40 s: the next ask finds it, and that is all.
        await rig.run(16_000, step: 250)
        #expect(home.loadpoints.points.first?.planPending == false)
        #expect(home.loadpoints.windows["garage"]?.isEmpty == false)
        let done = reads(box)
        await rig.run(60_000, step: 500)
        #expect(reads(box) <= done + 1)
    }
}
