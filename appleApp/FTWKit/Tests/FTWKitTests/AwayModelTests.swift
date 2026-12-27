import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// Home and Away: whether the plan expects a lived-in house or an empty
/// one, with a return time (srcfl/ftw-app#374, srcfl/ftw#2552). The box
/// holds the choice; the phone shows what the box said and nothing else.
@Suite struct AwayModelTests {
    static func status(_ text: String) throws -> AwayModel.Status? {
        AwayModel.Status(try JSON(parsing: Array(text.utf8)))
    }

    @Test func theBoxsAnswerDecodes() throws {
        let away = try #require(try Self.status(#"{"enabled":true,"profile":"away","active_profile":"away","away_until_ms":1799420400000,"samples":2016}"#))
        #expect(away.away)
        #expect(away.untilMs == 1_799_420_400_000)

        let noEnd = try #require(try Self.status(#"{"enabled":true,"profile":"away","away_until_ms":0}"#))
        #expect(noEnd.away)
        #expect(noEnd.untilMs == nil)

        let home = try #require(try Self.status(#"{"enabled":true,"profile":"home","away_until_ms":0}"#))
        #expect(!home.away)
        #expect(home.untilMs == nil)

        // The write's answer has the same two fields.
        let wrote = try #require(try Self.status(#"{"status":"ok","profile":"away","away_until_ms":1799420400000}"#))
        #expect(wrote == away)
    }

    /// A box from before the plan followed the choice sends no
    /// `away_until_ms`, and one with no forecast says `enabled: false`:
    /// neither is an answer to show.
    @Test func aBoxThatDoesNotPlanForAnEmptyHouseOffersNothing() throws {
        #expect(try Self.status(#"{"enabled":true,"profile":"away","active_profile":"away","samples":2016}"#) == nil)
        #expect(try Self.status(#"{"enabled":false}"#) == nil)
        #expect(try Self.status(#"{"enabled":false,"profile":"home","away_until_ms":0}"#) == nil)
        #expect(try Self.status(#"{"error":"loadmodel disabled"}"#) == nil)
    }

    /// The box is home again by itself at the return time, with no timer:
    /// a time that has passed is home here too.
    @Test func aReturnTimeThatHasPassedIsHome() {
        let s = AwayModel.Status(away: true, untilMs: 10_000)
        #expect(s.isAway(atMs: 9_999))
        #expect(!s.isAway(atMs: 10_000))
        #expect(AwayModel.Status(away: true).isAway(atMs: 1e15))
        #expect(!AwayModel.Status(away: false).isAway(atMs: 0))
        // Home carries no return time.
        #expect(AwayModel.Status(away: false, untilMs: 10_000).untilMs == nil)
    }

    /// The return time goes as a whole number: Core reads an int64 and
    /// refuses a float.
    @Test func theBodyIsTheChoiceAndAWholeNumber() {
        func text(_ ask: AwayModel.Ask) -> String { String(decoding: AwayModel.body(ask).encoded(), as: UTF8.self) }
        #expect(text(.home) == #"{"profile":"home"}"#)
        #expect(text(.away(untilMs: nil)) == #"{"profile":"away"}"#)
        #expect(text(.away(untilMs: 1_799_420_400_000)) == #"{"profile":"away","until_ms":1799420400000}"#)
        #expect(text(.away(untilMs: 1_799_420_400_000.4)) == #"{"profile":"away","until_ms":1799420400000}"#)
    }

    /// "Away until Fri 16:00", in the household's zone and language.
    @Test func theLineNamesTheReturn() {
        let zone = CarTextTests.stockholm
        // Noon on Monday 12 October 2026 in Stockholm.
        let now = CarTextTests.t
        let hour: Double = 3_600_000
        #expect(AwayModel.line(untilMs: nil, nowMs: now, zone: zone) == "Away")
        #expect(AwayModel.line(untilMs: now + 4 * hour, nowMs: now, zone: zone) == "Away until today 16:00")
        #expect(AwayModel.line(untilMs: now + 28 * hour, nowMs: now, zone: zone) == "Away until tomorrow 16:00")
        #expect(AwayModel.line(untilMs: now + 100 * hour, nowMs: now, zone: zone) == "Away until Fri 16:00")
        AppWords.$language.withValue(.sv) {
            #expect(AwayModel.line(untilMs: nil, nowMs: now, zone: zone) == "Borta")
            #expect(AwayModel.line(untilMs: now + 28 * hour, nowMs: now, zone: zone) == "Borta till imorgon 16:00")
        }
        // In the width of a tile: the clock alone for a return today, the
        // weekday within the week, and the date alone past it.
        #expect(AwayModel.brief(untilMs: nil, nowMs: now, zone: zone) == "Away")
        #expect(AwayModel.brief(untilMs: now + 4 * hour, nowMs: now, zone: zone) == "Away · 16:00")
        #expect(AwayModel.brief(untilMs: now + 28 * hour, nowMs: now, zone: zone) == "Away · Tue 16:00")
        #expect(AwayModel.brief(untilMs: now + 100 * hour, nowMs: now, zone: zone) == "Away · Fri 16:00")
        #expect(AwayModel.brief(untilMs: now + 30 * 24 * hour, nowMs: now, zone: zone) == "Away · 11 Nov")
        AppWords.$language.withValue(.sv) {
            #expect(AwayModel.brief(untilMs: now + 100 * hour, nowMs: now, zone: zone) == "Borta · fre 16:00")
        }
    }

    /// A new return time starts from this hour tomorrow, on the hour.
    @Test func theSuggestedReturnIsThisHourTomorrow() {
        let hour: Double = 3_600_000
        let now = CarTextTests.t + 17 * 60_000
        let s = AwayModel.suggestedUntilMs(nowMs: now)
        #expect(s.truncatingRemainder(dividingBy: hour) == 0)
        #expect(s - now > 24 * hour && s - now <= 25 * hour)
    }

    /// Every sentence handed to `AwayWords` has Swedish. Read from the
    /// sources, so a new one without Swedish fails here.
    @Test func everySentenceHasSwedish() throws {
        let source = try RepoFiles.read("appleApp/FTWKit/Sources/FTWKit/State/AwayModel.swift")
            + RepoFiles.read("appleApp/FTW/UI/ModeSheet.swift")
            + RepoFiles.read("appleApp/FTW/UI/PlanView.swift")
        let call = #/AwayWords\.(?:text|format)\("((?:[^"\\]|\\.)*)"/#
        let english = Set(source.matches(of: call).map { String($0.1) })
        #expect(english.count >= 12)
        for en in english.sorted() {
            #expect(AwayWords.sv[en] != nil, "no Swedish for \"\(en)\"")
        }
        for (en, sv) in AwayWords.sv {
            #expect(!sv.isEmpty)
            #expect(en.components(separatedBy: "%@").count == sv.components(separatedBy: "%@").count, "\(en)")
        }
        AppWords.$language.withValue(.sv) {
            #expect(AwayWords.text("Home") == "Hemma")
            #expect(AwayWords.text("Away") == "Borta")
        }
    }

    // MARK: Against the simulated box

    @MainActor
    static func open(_ setUp: (SimulatedBox) -> Void = { _ in }) async throws -> (DemoRig, HomeModels, SimulatedBox) {
        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        setUp(box)
        await rig.run(1_500)
        home.away.activate()
        await rig.run(1_000)
        // The home goes back whole: the model does not own its site.
        return (rig, home, box)
    }

    /// The demo's clock moves only as the rig drives it, so each call runs
    /// beside the rig.
    @MainActor
    static func drive(_ rig: DemoRig, ms: Double = 2_000, _ work: @escaping @MainActor () async -> Void) async {
        let task = Task { @MainActor in await work() }
        await rig.run(ms)
        await task.value
    }

    @MainActor
    static func writes(_ box: SimulatedBox) -> Int { box.receivedRequests.filter { $0 == "POST /api/loadmodel/profile" }.count }
    @MainActor
    static func reads(_ box: SimulatedBox) -> Int { box.receivedRequests.filter { $0 == "GET /api/loadmodel" }.count }

    @MainActor
    @Test func homeAwayAndHomeAgain() async throws {
        let (rig, home, box) = try await Self.open()
        let away = home.away
        #expect(away.offered)
        #expect(away.canChange)
        #expect(!away.isAway)
        #expect(away.line == nil)

        await Self.drive(rig) { await away.set(.away(untilMs: nil)) }
        #expect(box.awayProfile)
        #expect(box.awayUntilMs == 0)
        #expect(away.isAway)
        #expect(away.untilMs == nil)
        #expect(away.line == "Away")
        #expect(away.problem == nil)

        await Self.drive(rig) { await away.set(.home) }
        #expect(!box.awayProfile)
        #expect(!away.isAway)
        #expect(away.line == nil)
        #expect(Self.writes(box) == 2)
        withExtendedLifetime(home) {}
    }

    /// Away until a time: the box holds it, the line names it, and when the
    /// time comes the house is home again with nothing sent, and the box
    /// is asked what it holds.
    @MainActor
    @Test func awayUntilATimeEndsByItself() async throws {
        let (rig, home, box) = try await Self.open()
        let away = home.away
        let until = rig.scheduler.nowMs + 4 * 3_600_000
        await Self.drive(rig) { await away.set(.away(untilMs: until)) }
        #expect(box.awayProfile)
        #expect(box.awayUntilMs == until)
        #expect(away.isAway)
        #expect(away.untilMs == until)
        #expect(away.line == AwayModel.line(untilMs: until, nowMs: rig.scheduler.nowMs, zone: CarTextTests.stockholm))

        // No end again, and a time again: both are the box's to hold.
        await Self.drive(rig) { await away.set(.away(untilMs: nil)) }
        #expect(away.isAway && away.untilMs == nil)
        let soon = rig.scheduler.nowMs + 60_000
        await Self.drive(rig) { await away.set(.away(untilMs: soon)) }
        #expect(away.untilMs == soon)

        let readsBefore = Self.reads(box)
        let writesBefore = Self.writes(box)
        await rig.run(65_000, step: 500)
        #expect(!away.isAway, "the return time has passed")
        #expect(away.line == nil)
        #expect(Self.reads(box) > readsBefore, "the box is asked again at the return")
        #expect(Self.writes(box) == writesBefore, "nothing is sent for the return")
        #expect(away.status?.away == false)
        withExtendedLifetime(home) {}
    }

    /// While a choice is on its way the box's state keeps its place: the
    /// screen never shows Away before the box has said so.
    @MainActor
    @Test func aChoiceOnItsWayShowsTheBoxsState() async throws {
        let (rig, home, box) = try await Self.open { $0.answerDelayMs = 3_000 }
        let away = home.away
        await rig.run(4_000)
        #expect(away.offered)
        let task = Task { @MainActor in await away.set(.away(untilMs: nil)) }
        await rig.run(1_000)
        #expect(away.pending == .away(untilMs: nil))
        #expect(!away.isAway, "the box has not answered")
        #expect(away.line == nil)
        #expect(!away.canChange, "one change at a time")
        await rig.run(4_000)
        _ = await task.value
        #expect(away.pending == nil)
        #expect(away.isAway)
        #expect(box.awayProfile)
        withExtendedLifetime(home) {}
    }

    /// A failed write says the box's own words and changes nothing.
    @MainActor
    @Test func aFailedWriteSaysWhyAndKeepsTheBoxsState() async throws {
        let (rig, home, box) = try await Self.open { $0.awayFails = "disk full" }
        let away = home.away
        await Self.drive(rig) { await away.set(.away(untilMs: nil)) }
        #expect(away.problem == "persist failed: disk full")
        #expect(away.foot == "persist failed: disk full")
        #expect(!away.isAway)
        #expect(!box.awayProfile)

        box.awayFails = nil
        await Self.drive(rig) { await away.set(.away(untilMs: nil)) }
        #expect(away.problem == nil)
        #expect(away.isAway)
        withExtendedLifetime(home) {}
    }

    /// A time that has passed is never sent; one the box refuses is said
    /// in the box's words, and the state stays.
    @MainActor
    @Test func aTimeThatHasPassedIsNotSent() async throws {
        let (rig, home, box) = try await Self.open()
        let away = home.away
        await Self.drive(rig) { await away.set(.away(untilMs: rig.scheduler.nowMs - 1_000)) }
        #expect(Self.writes(box) == 0)
        #expect(away.problem == "That time has passed. Choose a later one.")
        #expect(!away.isAway)

        // More than a year ahead: the box refuses it.
        await Self.drive(rig) { await away.set(.away(untilMs: rig.scheduler.nowMs + 400 * 86_400_000)) }
        #expect(Self.writes(box) == 1)
        #expect(away.problem == "until_ms must be within a year")
        #expect(!away.isAway)
        #expect(!box.awayProfile)
        withExtendedLifetime(home) {}
    }

    /// A box from before the plan followed the choice: nothing is drawn
    /// and nothing can be sent.
    @MainActor
    @Test func anOlderBoxIsOfferedNoChoice() async throws {
        let (rig, home, box) = try await Self.open { $0.plansAway = false }
        let away = home.away
        #expect(away.phase == .absent)
        #expect(!away.offered)
        #expect(!away.canChange)
        #expect(away.line == nil)
        await Self.drive(rig) { await away.set(.away(untilMs: nil)) }
        #expect(Self.writes(box) == 0)
        #expect(!box.awayProfile)
        withExtendedLifetime(home) {}
    }

    @MainActor
    @Test func aBoxWithNoForecastIsOfferedNoChoice() async throws {
        let (_, home, _) = try await Self.open { $0.forecastsLoad = false }
        let away = home.away
        #expect(away.phase == .absent)
        #expect(!away.offered)
        withExtendedLifetime(home) {}
    }

    // MARK: A viewer, and a connection that goes

    /// A paired phone on a scripted box, as an owner or a viewer.
    @MainActor
    static func site(role: String, api: @escaping (String, String, String) -> (Int, String)) async throws -> CloudSite {
        let w = try CloudSite()
        w.open()
        w.site.connect(w.relay)
        w.relay.api = api
        w.relay.open(w.scheduler.nowMs)
        w.relay.helloOk(uptimeMs: w.uptime, cloud: nil, role: role, caps: [Contract.capAPIPassthrough])
        // A first reading: the session streams, so a change could go.
        w.relay.snap(uptimeMs: w.uptime, gridW: 100)
        await w.run(20)
        return w
    }

    static let awayNow = #"{"enabled":true,"profile":"away","away_until_ms":0}"#

    /// A viewer sees that the house stands empty and cannot change it:
    /// nothing is sent.
    @MainActor
    @Test func aViewerSeesItAndCannotChangeIt() async throws {
        let w = try await Self.site(role: Contract.roleViewer) { method, path, _ in
            (method, path) == ("GET", "/api/loadmodel") ? (200, Self.awayNow) : (403, #"{"error":"owner only"}"#)
        }
        let away = AwayModel(site: w.site)
        away.activate()
        await w.run(200)
        #expect(away.offered)
        #expect(away.isAway)
        #expect(away.line == "Away")
        #expect(!away.mayChange)
        #expect(!away.canChange)
        #expect(away.foot == "Only the owner of this home can change that.")
        let took = await away.set(.home)
        #expect(!took)
        #expect(w.relay.calls.filter { $0.method == "POST" }.isEmpty)
        #expect(away.isAway)
        // The model does not own its site: the test holds it to the end.
        withExtendedLifetime(w) {}
    }

    /// A box that refuses, whatever it says: its state stays on screen.
    @MainActor
    @Test func aRefusalLeavesTheBoxsState() async throws {
        let w = try await Self.site(role: Contract.roleOwner) { method, path, _ in
            (method, path) == ("GET", "/api/loadmodel") ? (200, Self.awayNow) : (403, "{}")
        }
        let away = AwayModel(site: w.site)
        away.activate()
        await w.run(200)
        #expect(away.canChange)
        let task = Task { @MainActor in await away.set(.home) }
        await w.run(500)
        let took = await task.value
        #expect(!took)
        #expect(away.isAway, "the box still says Away")
        #expect(away.problem == SiteModel.statusHelp(403, nil))
        #expect(away.pending == nil)
        withExtendedLifetime(w) {}
    }
}
