import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// Settings › Version: the box's version, and one button that updates a
/// native box (xorath, 16 Nov 2026; Fredrik: "just a button").
@Suite struct BoxVersionTests {
    static func check(_ pairs: [(String, JSON)]) -> VersionCheck {
        var base: [(String, JSON)] = [
            ("current", "v0.164.0"), ("native", true), ("latest", "v0.165.0"), ("update_available", true),
            ("install_ready", true), ("full_backup_required", false),
        ]
        for (k, v) in pairs {
            if let i = base.firstIndex(where: { $0.0 == k }) { base[i].1 = v } else { base.append((k, v)) }
        }
        return VersionCheck(.object(base))
    }

    @Test func theOfferFollowsTheBoxsOwnOrder() {
        #expect(UpdateOffer(Self.check([])) == .update("v0.165.0"))
        #expect(UpdateOffer(Self.check([("update_available", false)])) == .current)
        #expect(UpdateOffer(Self.check([("update_available", false), ("err", "github 502")])) == .checkFailed)
        // A failed check blocks the button, as on the box's page.
        #expect(UpdateOffer(Self.check([("err", "github 502")])) == .checkFailed)
        #expect(UpdateOffer(Self.check([("full_backup_required", true)])) == .storedData("v0.165.0"))
        #expect(UpdateOffer(Self.check([("install_ready", false)])) == .notReady("v0.165.0"))
        // Stored data comes before the slots, and both before a retry.
        #expect(UpdateOffer(Self.check([("full_backup_required", true), ("install_ready", false), ("last_failed", "v0.165.0")])) == .storedData("v0.165.0"))
        #expect(UpdateOffer(Self.check([("last_failed", "v0.165.0")])) == .retry("v0.165.0"))
        // An older failure does not hold back a newer release.
        #expect(UpdateOffer(Self.check([("last_failed", "v0.164.1")])) == .update("v0.165.0"))
        #expect(UpdateOffer(Self.check([])).target == "v0.165.0")
        #expect(UpdateOffer(Self.check([("install_ready", false)])).target == nil)
        #expect(UpdateOffer(Self.check([("install_ready", false)])).newer == "v0.165.0")
    }

    @Test func theStepsLightAsTheBoxReports() {
        let pulling = UpdateStatus(["state": "pulling", "action": "update", "step": 1, "total_steps": 3,
                                    "progress_current": 12_300_000, "progress_total": 31_400_000, "progress_unit": "bytes"])
        let steps = BoxVersion.steps(pulling, outcome: nil)
        #expect(steps.map(\.mark) == [.now, .waiting, .waiting])
        AppWords.$language.withValue(.en) {
            #expect(BoxVersion.steps(pulling, outcome: nil).first?.detail == "12.3\u{00A0}MB of 31.4\u{00A0}MB")
        }
        AppWords.$language.withValue(.sv) {
            #expect(BoxVersion.steps(pulling, outcome: nil).first?.detail == "12,3\u{00A0}MB av 31,4\u{00A0}MB")
            #expect(BoxVersion.steps(pulling, outcome: nil).map(\.title) == ["Hämta", "Packa upp och kontrollera", "Starta den nya versionen"])
        }
        let restarting = UpdateStatus(["state": "restarting", "step": 3, "total_steps": 3])
        #expect(BoxVersion.steps(restarting, outcome: nil).map(\.mark) == [.done, .done, .now])
        #expect(BoxVersion.steps(restarting, outcome: .done).map(\.mark) == [.done, .done, .done])
        #expect(BoxVersion.steps(restarting, outcome: .failed("x")).map(\.mark) == [.done, .done, .failed])
        // A run that stopped before it began marks the first step.
        #expect(BoxVersion.steps(nil, outcome: .failed("x")).map(\.mark) == [.failed, .waiting, .waiting])
    }

    @Test func aRunIsToldFromTheOneBefore() {
        let status = UpdateStatus(["state": "pulling", "action": "update", "started_at": "2026-11-16T10:00:00.5Z"])
        var run = BoxVersion.Run(target: "v0.165.0", from: "v0.164.0", startedAt: "2026-11-16T10:00:00.5Z", sending: false)
        #expect(BoxVersion.matches(status, run))
        run.startedAt = "2026-11-16T09:00:00Z"
        #expect(!BoxVersion.matches(status, run))
        // The accepted reply was lost: anything newer than the run before.
        run.startedAt = nil
        run.prior = "2026-11-16T09:00:00Z"
        #expect(BoxVersion.matches(status, run))
        run.prior = "2026-11-16T10:00:00.5Z"
        #expect(!BoxVersion.matches(status, run))
        #expect(!BoxVersion.matches(UpdateStatus(["state": "restarting", "action": "rollback", "started_at": "x"]), BoxVersion.Run(target: "", from: "", sending: false)))
    }

    @Test func theHeadlineSaysWhereTheRunIs() {
        let run = BoxVersion.Run(target: "v0.165.0", from: "v0.164.0", status: UpdateStatus(["state": "restarting", "step": 3]), sending: false)
        AppWords.$language.withValue(.en) {
            #expect(BoxVersion.headline(run, running: "v0.164.0", streaming: false) == "Your box is restarting. This phone reconnects by itself.")
            #expect(BoxVersion.headline(run, running: "v0.164.0", streaming: true) == "Starting v0.165.0…")
            var done = run
            done.outcome = .done
            #expect(BoxVersion.headline(done, running: "v0.165.0", streaming: true) == "v0.165.0 runs on your box.")
            var failed = run
            failed.outcome = .failed("New Core did not reach readiness; previous Core is running")
            #expect(BoxVersion.headline(failed, running: "v0.164.0", streaming: true) == "v0.165.0 did not start, so your box went back to v0.164.0.")
        }
        AppWords.$language.withValue(.sv) {
            #expect(BoxVersion.headline(run, running: "v0.164.0", streaming: false) == "Boxen startar om. Telefonen ansluter igen av sig själv.")
        }
    }

    /// A version in a sentence breaks nowhere; other words keep theirs.
    @Test func aVersionKeepsToOneLine() {
        #expect(UpdateWords.whole("v0.164.0-beta.1") == "v0.164.0\u{2011}beta.1")
        #expect(UpdateWords.whole("0.164.0-beta.1") == "0.164.0\u{2011}beta.1")
        #expect(UpdateWords.whole("Home-made") == "Home-made")
        #expect(UpdateWords.whole("12.3\u{00A0}MB") == "12.3\u{00A0}MB")
    }

    @Test func releaseNotesJoinWrappedLines() {
        let md = "## Changes in this beta\n\n### Patch Changes\n\n- A battery boost keeps running while the main fuse\n  holds the car back.\n- Second item.\n\nA closing paragraph\nover two lines."
        #expect(ReleaseNotes.blocks(md) == [
            .heading("Changes in this beta"), .heading("Patch Changes"),
            .item("A battery boost keeps running while the main fuse holds the car back."), .item("Second item."),
            .paragraph("A closing paragraph over two lines."),
        ])
    }

    /// Every sentence handed to `UpdateWords` has Swedish. Read from the
    /// sources, so a new one without Swedish fails here.
    @Test func everySentenceHasSwedish() throws {
        let source = try RepoFiles.read("appleApp/FTWKit/Sources/FTWKit/State/BoxVersion.swift")
            + RepoFiles.read("appleApp/FTW/UI/BoxVersionView.swift")
        let call = #/(?:UpdateWords\.(?:text|format)|\bU)\("((?:[^"\\]|\\.)*)"/#
        var english = Set(source.matches(of: call).map { String($0.1) })
        // The steps' titles, named in a list.
        english.formUnion(["Download", "Unpack and check", "Start the new version"])
        #expect(english.count > 30)
        for en in english.sorted() where !en.isEmpty {
            #expect(UpdateWords.sv[en] != nil || AppWords.sv[en] != nil, "no Swedish for \"\(en)\"")
        }
        for (en, sv) in UpdateWords.sv {
            #expect(!sv.isEmpty)
            #expect(en.components(separatedBy: "%@").count == sv.components(separatedBy: "%@").count, "\(en)")
        }
    }

    // MARK: Against the simulated box

    @MainActor
    static func open(_ setUp: (SimulatedUpdate) -> Void = { _ in }) async throws -> (DemoRig, HomeModels, SimulatedBox) {
        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        setUp(box.update)
        await rig.run(1_500)
        return (rig, home, box)
    }

    /// The demo's clock moves only as the rig drives it, so each call runs
    /// beside the rig.
    @MainActor
    static func drive(_ rig: DemoRig, _ ms: Double = 2_000, _ work: @escaping @MainActor () async -> Void) async {
        let task = Task { @MainActor in await work() }
        await rig.run(ms)
        await task.value
    }

    @MainActor
    @Test func anOwnerUpdatesTheBoxAndThePhoneFollowsTheRestart() async throws {
        let (rig, home, box) = try await Self.open()
        let version = home.version
        #expect(version.running == "v0.164.0-beta.1")
        await Self.drive(rig) { await version.load() }
        #expect(version.offer == .update("v0.165.0-beta.1"))
        guard case .native(let check)? = Optional(version.phase) else { Issue.record("not native: \(version.phase)"); return }
        #expect(check.notes.contains("Patch Changes"))

        let task = Task { @MainActor in await version.update() }
        await rig.run(3_000)
        #expect(box.update.accepted == 1)
        #expect(version.run?.status?.state == "pulling")
        #expect(version.steps.first?.mark == .now)
        #expect(version.steps.first?.detail != nil)
        #expect(version.run?.startedAt == box.update.status.startedAt)

        // Download, check, then the box goes away to restart. The phone
        // says no more than the box said before it went.
        var waited = 0.0
        while !box.down, waited < 20_000 { await rig.run(250); waited += 250 }
        await rig.run(250)
        #expect(box.down)
        #expect(version.waitingForBox)
        #expect(version.run?.outcome == nil)
        AppWords.$language.withValue(.en) {
            let said = version.run?.status?.state == "restarting"
                ? "Your box is restarting. This phone reconnects by itself."
                : "Waiting for your box. This phone reconnects by itself."
            #expect(version.headline == said)
        }

        // Back on its own, on the new version.
        waited = 0
        while version.run?.outcome == nil, waited < 20_000 { await rig.run(250); waited += 250 }
        // And what it offers now.
        await rig.run(2_000)
        await task.value
        #expect(!box.down)
        #expect(home.site.session.phase == .streaming)
        #expect(version.run?.outcome == .done)
        #expect(version.running == "v0.165.0-beta.1")
        #expect(version.offer == .current)
        #expect(version.steps.map(\.mark) == [.done, .done, .done])
        AppWords.$language.withValue(.en) {
            #expect(version.headline == "v0.165.0\u{2011}beta.1 runs on your box.")
        }
        // The box was asked once, and its status no longer read.
        #expect(box.receivedRequests.filter { $0 == "POST /api/version/update" }.count == 1)
        let reads = box.receivedRequests.filter { $0 == "GET /api/version/update/status" }.count
        await rig.run(10_000)
        #expect(box.receivedRequests.filter { $0 == "GET /api/version/update/status" }.count == reads)
    }

    @MainActor
    @Test func aVersionThatFailedIsSentAgainOnlyWhenAsked() async throws {
        let (rig, home, box) = try await Self.open { $0.failsToStart = true }
        let version = home.version
        await Self.drive(rig) { await version.load() }
        await Self.drive(rig, 16_000) { await version.update() }
        await rig.run(2_000)
        guard case .failed? = version.run?.outcome else { Issue.record("no failure: \(String(describing: version.run))"); return }
        #expect(version.running == "v0.164.0-beta.1")
        #expect(version.offer == .retry("v0.165.0-beta.1"))
        AppWords.$language.withValue(.en) {
            #expect(version.headline == "v0.165.0\u{2011}beta.1 did not start, so your box went back to v0.164.0\u{2011}beta.1.")
        }

        // "Try this version again" sends retry, and the box takes it.
        await Self.drive(rig, 16_000) { await version.update() }
        await rig.run(2_000)
        #expect(box.update.accepted == 2)
        #expect(version.run?.outcome == .done)
        #expect(version.running == "v0.165.0-beta.1")
    }

    @MainActor
    @Test func aRefusalSaysWhyFromTheBoxsOwnState() async throws {
        let (rig, home, box) = try await Self.open()
        let version = home.version
        await Self.drive(rig) { await version.load() }
        #expect(version.offer == .update("v0.165.0-beta.1"))
        // The release turns out to change stored data after the phone read.
        box.update.fullBackupRequired = true
        await Self.drive(rig, 3_000) { await version.update() }
        #expect(version.run == nil)
        #expect(version.offer == .storedData("v0.165.0-beta.1"))
        #expect(version.problem != nil)
        #expect(box.update.accepted == 0)
        // No button, so nothing goes out.
        await Self.drive(rig) { await version.update() }
        #expect(box.receivedRequests.filter { $0 == "POST /api/version/update" }.count == 1)
    }

    @MainActor
    @Test func dockerAndHomeAssistantSayWhoUpdates() async throws {
        let (rig, home, _) = try await Self.open { $0.install = .docker }
        await Self.drive(rig) { await home.version.load() }
        #expect(home.version.phase == .host(.other))
        #expect(home.version.offer == nil)

        let (ha, haHome, _) = try await Self.open { $0.install = .homeAssistant }
        await Self.drive(ha) { await haHome.version.load() }
        #expect(haHome.version.phase == .host(.homeAssistant("0.164.0-beta.1")))
        AppWords.$language.withValue(.sv) {
            #expect(BoxVersion.sentence(.homeAssistant(nil)) == "Home Assistant installerar FTW:s uppdateringar på den här boxen.")
        }
    }

    /// A Core from before srcfl/ftw#2027 asks for Face ID to read the check.
    /// Opening Settings never runs the ceremony; a button does.
    @MainActor
    @Test func anOlderCoreAsksForProofFirst() async throws {
        let (rig, home, box) = try await Self.open { $0.checkNeedsStepUp = true }
        var ceremonies = 0
        home.site.stepUp = { ceremonies += 1; return .done }
        await Self.drive(rig) { await home.version.load() }
        #expect(home.version.phase == .askFirst)
        #expect(ceremonies == 0)
        // Settings opening again asks nothing more.
        await Self.drive(rig) { await home.version.load() }
        #expect(box.receivedRequests.filter { $0 == "GET /api/version/check" }.count == 1)

        // Declined: nothing is read, and the page says why.
        home.site.stepUp = { ceremonies += 1; return .declined }
        await Self.drive(rig) { await AppWords.$language.withValue(.sv) { await home.version.checkWithProof() } }
        #expect(home.version.phase == .askFirst)
        #expect(home.version.problem == "Det kräver ditt ansikte eller fingeravtryck. Försök igen när du är redo.")

        home.site.stepUp = { ceremonies += 1; return .done }
        await Self.drive(rig) { await home.version.checkWithProof() }
        #expect(ceremonies == 2)
        #expect(home.version.problem == nil)
        #expect(home.version.offer == .update("v0.165.0-beta.1"))
    }

    /// The wire dropped before the request reached the box. The phone
    /// follows the status, finds no run of it once the box answers again,
    /// and gives the button back without sending the request again.
    @MainActor
    @Test func aRequestTheBoxNeverGotGivesTheButtonBack() async throws {
        let (rig, home, box) = try await Self.open()
        let version = home.version
        await Self.drive(rig) { await version.load() }
        box.update.losesNextRequest = true
        await Self.drive(rig, 20_000) { await version.update() }
        await rig.run(10_000)
        #expect(box.update.accepted == 0)
        #expect(box.receivedRequests.filter { $0 == "POST /api/version/update" }.isEmpty)
        #expect(version.run == nil)
        #expect(version.offer == .update("v0.165.0-beta.1"))
        AppWords.$language.withValue(.en) {
            #expect(version.problem == "Your box did not start the update. Nothing has changed.")
        }
        // The status poll stopped with it.
        let reads = box.receivedRequests.filter { $0 == "GET /api/version/update/status" }.count
        await rig.run(10_000)
        #expect(box.receivedRequests.filter { $0 == "GET /api/version/update/status" }.count == reads)

        // The owner presses again, and this time the box gets it.
        await Self.drive(rig, 16_000) { await version.update() }
        await rig.run(2_000)
        #expect(box.update.accepted == 1)
        #expect(version.run?.outcome == .done)
    }

    /// On a Core that wants Face ID for the check, the update the box's own
    /// page started is found once the check is read, as `load` finds it.
    @MainActor
    @Test func theCheckWithProofFindsAnUpdateUnderWay() async throws {
        let (rig, home, box) = try await Self.open {
            $0.checkNeedsStepUp = true
            $0.downloadMs = 6_000
        }
        home.site.stepUp = { .done }
        let version = home.version
        await Self.drive(rig) { await version.load() }
        #expect(version.phase == .askFirst)
        // Started on the box's own page.
        _ = box.update.start(nil, scheduler: rig.scheduler) { [weak box] ms, boot in box?.restartForUpdate(ms, boot: boot) }
        await Self.drive(rig) { await version.checkWithProof() }
        #expect(version.run != nil, "the page offered the update the box already runs")
        #expect(version.run?.startedAt == box.update.status.startedAt)
        var waited = 0.0
        while version.run?.outcome == nil, waited < 30_000 { await rig.run(250); waited += 250 }
        #expect(version.run?.outcome == .done)
        #expect(box.update.accepted == 1)
    }

    /// A 503 other than "self-update disabled" is a native box whose API is
    /// starting, not Docker: the button stays, and nothing was sent again.
    @MainActor
    @Test func aStartingBoxKeepsItsButton() async throws {
        let (rig, home, box) = try await Self.open()
        let version = home.version
        await Self.drive(rig) { await version.load() }
        // The status read before the request, then the request itself.
        box.update.unavailable = 2
        await Self.drive(rig, 3_000) { await version.update() }
        #expect(box.update.accepted == 0)
        #expect(version.run == nil)
        #expect(version.offer == .update("v0.165.0-beta.1"))
        AppWords.$language.withValue(.en) {
            #expect(version.problem == "Your box is still starting. Nothing has changed. Try again in a moment.")
        }
    }

    /// The first read found the box starting. The page reads again by
    /// itself instead of saying "Still trying" for ever.
    @MainActor
    @Test func aFirstReadThatFindsTheBoxStartingIsTriedAgain() async throws {
        let (rig, home, _) = try await Self.open { $0.unavailable = 1 }
        let version = home.version
        await Self.drive(rig) { await version.load() }
        #expect(version.phase == .unknown)
        #expect(version.problem != nil)
        await rig.run(10_000)
        #expect(version.offer == .update("v0.165.0-beta.1"))
        #expect(version.problem == nil)
    }

    @MainActor
    @Test func aRecentAnswerStands() async throws {
        let (rig, home, box) = try await Self.open()
        await Self.drive(rig) { await home.version.load(maxAgeMs: 300_000) }
        await Self.drive(rig) { await home.version.load(maxAgeMs: 300_000) }
        #expect(box.receivedRequests.filter { $0 == "GET /api/version/check" }.count == 1)
        await Self.drive(rig) { await home.version.load() }
        #expect(box.receivedRequests.filter { $0 == "GET /api/version/check" }.count == 2)
    }
}
