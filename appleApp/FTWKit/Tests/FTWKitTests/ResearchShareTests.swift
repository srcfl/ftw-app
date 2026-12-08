import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// Research sharing: the owner's own yes to sending the home's days to FTW
/// research (srcfl/ftw#2147), asked once and kept in Settings (Fredrik,
/// 1 Dec 2026: clear that we appreciate it, easy to turn on, never nagging).
@Suite struct ResearchShareTests {
    static func status(_ text: String) throws -> ResearchShare.Status? {
        ResearchShare.Status(try JSON(parsing: Array(text.utf8)))
    }

    @Test func theBoxsAnswerDecodes() throws {
        let s = try #require(try Self.status("""
            {"sharing":true,"allowed":true,"asked":true,"research_id":"ab12","endpoint":"https://research.ftw.energy/v1/episodes",
             "sent_episodes":12,"backfill_done":false,"deletes_pending":0,"last_error":"receiver 503","last_upload_ms":1764576000000,
             "handled_through_day":"2026-11-30"}
            """))
        #expect(s.sharing && s.allowed)
        #expect(s.asked == true)
        #expect(s.sentEpisodes == 12)
        #expect(!s.backfillDone)
        #expect(s.deletesPending == 0)
        #expect(s.lastError == "receiver 503")
        #expect(s.lastUploadMs == 1_764_576_000_000)
        #expect(s.researchID == "ab12")
        #expect(s.endpoint == "https://research.ftw.energy/v1/episodes")

        // A box from before `asked` keeps no answer; optional fields go.
        let first = try #require(try Self.status(#"{"sharing":false,"allowed":true,"endpoint":"x","sent_episodes":0,"backfill_done":false,"deletes_pending":0}"#))
        #expect(first.asked == nil)
        #expect(first.lastError == nil && first.lastUploadMs == nil && first.researchID == nil)

        // Not an answer: no choice in it.
        #expect(try Self.status(#"{"error":"research sharing is not available on this box"}"#) == nil)
        #expect(try Self.status(#"{"sharing":true}"#) == nil)
    }

    /// Off deletes what was sent only where the box says so; a box too old
    /// to say keeps the old promise.
    @Test func stopDeletesDecodesAndAnOlderBoxDeletes() throws {
        let deletes = try #require(try Self.status(#"{"sharing":true,"allowed":true,"stop_deletes":true}"#))
        #expect(deletes.stopDeletes)
        let keeps = try #require(try Self.status(#"{"sharing":true,"allowed":true,"stop_deletes":false,"research_id":"0123456789abcdef0123456789abcdef"}"#))
        #expect(!keeps.stopDeletes)
        #expect(keeps.researchID == "0123456789abcdef0123456789abcdef")
        let older = try #require(try Self.status(#"{"sharing":true,"allowed":true}"#))
        #expect(older.stopDeletes)
        // An empty id is no id.
        #expect(try Self.status(#"{"sharing":true,"allowed":true,"research_id":""}"#)?.researchID == nil)
    }

    /// The phone's copy from before `stopDeletes` still reads, as from an
    /// older box; a new copy reads back as written.
    @Test func thePhonesCopyReadsWithAndWithoutStopDeletes() throws {
        let old = #"{"version":1,"absent":false,"status":{"sharing":true,"allowed":true,"asked":true,"sentEpisodes":3,"backfillDone":false,"deletesPending":0,"researchID":"ab12"}}"#
        let kept = try JSONDecoder().decode(ResearchShare.File.self, from: Data(old.utf8))
        #expect(kept.version == ResearchShare.File.version)
        #expect(kept.status?.stopDeletes == true)
        #expect(kept.status?.sentEpisodes == 3)
        #expect(kept.status?.researchID == "ab12")

        let status = ResearchShare.Status(sharing: true, allowed: true, asked: true, sentEpisodes: 4, stopDeletes: false, researchID: "cd34")
        let data = try JSONEncoder().encode(ResearchShare.File(status: status))
        #expect(try JSONDecoder().decode(ResearchShare.File.self, from: data).status == status)
    }

    /// While sharing, the id to email shows under the fact; otherwise not.
    @Test func theIDLineShowsWhileSharing() {
        let on = ResearchShare.Status(sharing: true, allowed: true, asked: true, researchID: "0123456789abcdef0123456789abcdef")
        var noID = on
        noID.researchID = nil
        var off = on
        off.sharing = false
        AppWords.$language.withValue(.en) {
            #expect(ResearchShare.idLine(on) == "Research id 0123456789abcdef0123456789abcdef")
            #expect(ResearchShare.idLine(noID) == nil)
            #expect(ResearchShare.idLine(off) == nil)
        }
        AppWords.$language.withValue(.sv) {
            #expect(ResearchShare.idLine(on) == "Forsknings-id 0123456789abcdef0123456789abcdef")
        }
    }

    /// The stop says what happens to the days sent: deleted where the box
    /// keeps its old promise, or kept, with the id to email.
    @Test func theStopSaysWhetherTheDaysGo() {
        let id = "0123456789abcdef0123456789abcdef"
        let keeps = ResearchShare.Status(sharing: true, allowed: true, asked: true, stopDeletes: false, researchID: id)
        var deletes = keeps
        deletes.stopDeletes = true
        var noID = keeps
        noID.researchID = nil
        AppWords.$language.withValue(.en) {
            let old = ResearchShare.Stop(title: "Stop sharing and delete everything this box has sent?", message: nil, button: "Stop and delete")
            #expect(ResearchShare.stop(deletes) == old)
            #expect(ResearchShare.stop(nil) == old, "nothing known: the old promise")
            #expect(ResearchShare.stop(keeps) == ResearchShare.Stop(
                title: "Stop sharing?",
                message: "Days already sent stay with research. To have them deleted, email this id to support@sourceful.energy: \(id). Note it first, because the box forgets it when you stop.",
                button: "Stop sharing"))
            #expect(ResearchShare.stop(noID).message == "Days already sent stay with research.")
            #expect(ResearchShare.stop(noID).title == "Stop sharing?")
        }
        AppWords.$language.withValue(.sv) {
            #expect(ResearchShare.stop(deletes).title == "Sluta dela och radera allt som boxen har skickat?")
            #expect(ResearchShare.stop(deletes).button == "Sluta och radera")
            #expect(ResearchShare.stop(keeps) == ResearchShare.Stop(
                title: "Sluta dela?",
                message: "Dygn som redan skickats ligger kvar hos forskningen. Vill du få dem raderade, mejla detta id till support@sourceful.energy: \(id). Spara det först, för boxen glömmer det när du slutar.",
                button: "Sluta dela"))
            #expect(ResearchShare.stop(noID).message == "Dygn som redan skickats ligger kvar hos forskningen.")
        }
    }

    /// The card: an owner, a home that may share and does not, and a box
    /// that keeps the answer and has none yet. Nothing else shows it.
    @Test func theCardAsksOnceAndOnlyAnOwner() {
        let open = ResearchShare.Status(sharing: false, allowed: true, asked: false)
        #expect(ResearchShare.asks(open, owner: true))
        #expect(!ResearchShare.asks(open, owner: false))
        #expect(!ResearchShare.asks(nil, owner: true))
        var s = open
        s.asked = true
        #expect(!ResearchShare.asks(s, owner: true), "answered, yes or not now")
        s = open
        s.sharing = true
        #expect(!ResearchShare.asks(s, owner: true), "already shares")
        s = open
        s.allowed = false
        #expect(!ResearchShare.asks(s, owner: true), "a partner controls the site")
        s = open
        s.asked = nil
        #expect(!ResearchShare.asks(s, owner: true), "a box that keeps no answer would ask forever")
    }

    @Test func theBodyIsTheChoiceAlone() {
        #expect(ResearchShare.body(true).text == #"{"sharing":true}"#)
        #expect(ResearchShare.body(false).text == #"{"sharing":false}"#)
    }

    @Test func theFactSaysOnOrOff() {
        let on = ResearchShare.Status(sharing: true, allowed: true, asked: true, sentEpisodes: 12)
        var one = on
        one.sentEpisodes = 1
        let off = ResearchShare.Status(sharing: false, allowed: true, asked: true)
        var deleting = off
        deleting.deletesPending = 1
        var partner = off
        partner.allowed = false
        var paused = on
        paused.allowed = false
        AppWords.$language.withValue(.en) {
            #expect(ResearchShare.fact(on) == "On. 12 days sent.")
            #expect(ResearchShare.fact(one) == "On. 1 day sent.")
            #expect(ResearchShare.fact(off) == "Off.")
            #expect(ResearchShare.fact(deleting) == "Off. Deleting what was sent…")
            #expect(ResearchShare.fact(partner) == "Off. A partner controls this home.")
            #expect(ResearchShare.fact(paused) == "Paused. A partner controls this home.")
        }
        AppWords.$language.withValue(.sv) {
            #expect(ResearchShare.fact(on) == "På. 12 dygn skickade.")
            #expect(ResearchShare.fact(one) == "På. 1 dygn skickat.")
            #expect(ResearchShare.fact(off) == "Av.")
        }
    }

    @Test func whatGoesOpensThePrivacyPagesSection() {
        #expect(Origin.researchURL(.en).absoluteString == "https://ftw.energy/privacy#research")
        #expect(Origin.researchURL(.sv).absoluteString == "https://ftw.energy/sv/privacy#research")
    }

    /// Every sentence handed to `ResearchWords` has Swedish. Read from the
    /// sources, so a new one without Swedish fails here.
    @Test func everySentenceHasSwedish() throws {
        let source = try RepoFiles.read("appleApp/FTWKit/Sources/FTWKit/State/ResearchShare.swift")
            + RepoFiles.read("appleApp/FTW/UI/ResearchViews.swift")
        let call = #/ResearchWords\.(?:text|format)\("((?:[^"\\]|\\.)*)"/#
        let english = Set(source.matches(of: call).map { String($0.1) })
        #expect(english.count >= 14)
        for en in english.sorted() {
            #expect(ResearchWords.sv[en] != nil, "no Swedish for \"\(en)\"")
        }
        for (en, sv) in ResearchWords.sv {
            #expect(!sv.isEmpty)
            #expect(en.components(separatedBy: "%@").count == sv.components(separatedBy: "%@").count, "\(en)")
        }
        AppWords.$language.withValue(.sv) {
            #expect(ResearchWords.text("Help FTW plan better") == "Hjälp FTW planera bättre")
            #expect(ResearchWords.text("Share") == "Dela")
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
        return (rig, home, box)
    }

    /// The demo's clock moves only as the rig drives it, so each call runs
    /// beside the rig.
    @MainActor
    static func drive(_ rig: DemoRig, _ work: @escaping @MainActor () async -> Void) async {
        let task = Task { @MainActor in await work() }
        await rig.run(2_000)
        await task.value
    }

    @MainActor
    @Test func shareSendsYesAndTheCardGoes() async throws {
        let (rig, home, box) = try await Self.open()
        let research = home.research
        #expect(!research.asks, "nothing asked before the box has said")
        await Self.drive(rig) { await research.load() }
        #expect(research.phase == .ready)
        #expect(research.rowShown)
        #expect(research.asks)
        #expect(!research.on)

        await Self.drive(rig) { await research.answer(true) }
        #expect(box.researchSharing)
        #expect(box.researchAsked)
        #expect(box.receivedRequests.filter { $0 == "POST /api/research/share" }.count == 1)
        #expect(!research.asks)
        #expect(research.on)
        #expect(research.problem == nil)

        // The box sends a day a second.
        await rig.run(5_000)
        await Self.drive(rig) { await research.load() }
        #expect((research.status?.sentEpisodes ?? 0) >= 5)
        #expect(!research.asks)
    }

    @MainActor
    @Test func notNowSendsNoAndNeverAsksAgain() async throws {
        let (rig, home, box) = try await Self.open()
        let research = home.research
        await Self.drive(rig) { await research.load() }
        #expect(research.asks)
        await Self.drive(rig) { await research.answer(false) }
        #expect(box.researchAsked)
        #expect(!box.researchSharing)
        #expect(!research.asks)
        #expect(research.status?.asked == true)
        // Asked again later, the box still says answered.
        await Self.drive(rig) { await research.load() }
        #expect(!research.asks)
        #expect(research.rowShown)
        #expect(!research.on)
    }

    /// A card left open while the owner said yes elsewhere: "Not now" reads
    /// the box first and sends nothing, so nothing sent is deleted.
    @MainActor
    @Test func aStaleNotNowDeletesNothing() async throws {
        let (rig, home, box) = try await Self.open()
        let research = home.research
        await Self.drive(rig) { await research.load() }
        #expect(research.asks)
        // The owner turns it on at the box's own page.
        box.researchAsked = true
        box.researchSharing = true
        await Self.drive(rig) { await research.answer(false) }
        #expect(box.researchSharing)
        #expect(!box.receivedRequests.contains("POST /api/research/share"))
        #expect(!research.asks)
        #expect(research.on)
    }

    /// A failed write says the box's own words and changes nothing.
    @MainActor
    @Test func aFailedWriteSaysTheBoxsWordsAndKeepsTheState() async throws {
        let (rig, home, box) = try await Self.open { $0.researchFails = "disk full" }
        let research = home.research
        await Self.drive(rig) { await research.load() }
        await Self.drive(rig) { await research.answer(true) }
        #expect(research.problem == "disk full")
        #expect(!research.on)
        #expect(research.status?.sharing == false)
        #expect(research.asks, "the card stays for another try")
        #expect(!box.researchSharing)

        box.researchFails = nil
        await Self.drive(rig) { await research.set(true) }
        #expect(research.problem == nil)
        #expect(research.on)
    }

    /// The switch turns off: the box stops, and says so. A key made now
    /// keeps the days; one from before deletes them.
    @MainActor
    @Test func offStopsSharing() async throws {
        let (rig, home, box) = try await Self.open()
        let research = home.research
        await Self.drive(rig) { await research.load() }
        await Self.drive(rig) { await research.set(true) }
        #expect(box.researchSharing)
        #expect(research.status?.stopDeletes == false)
        #expect(research.status?.researchID?.count == 32)
        #expect(research.status.flatMap(ResearchShare.idLine) != nil)
        box.researchStopDeletes = true
        await Self.drive(rig) { await research.load() }
        #expect(research.status?.stopDeletes == true)
        await Self.drive(rig) { await research.set(false) }
        #expect(!box.researchSharing)
        #expect(!research.on)
        AppWords.$language.withValue(.en) {
            #expect(research.status.map(ResearchShare.fact) == "Off.")
        }
    }

    /// A box without the route shows nothing at all.
    @MainActor
    @Test func aBoxWithoutTheRouteShowsNothing() async throws {
        let (rig, home, _) = try await Self.open { $0.keepsResearch = false }
        let research = home.research
        await Self.drive(rig) { await research.load() }
        #expect(research.phase == .absent)
        #expect(!research.rowShown)
        #expect(!research.asks)
    }

    /// A box that does not keep the answer never shows the card; the row
    /// stays.
    @MainActor
    @Test func aBoxThatKeepsNoAnswerNeverAsks() async throws {
        let (rig, home, _) = try await Self.open { $0.keepsResearchAsked = false }
        let research = home.research
        await Self.drive(rig) { await research.load() }
        #expect(research.rowShown)
        #expect(!research.asks)
    }

    /// A partner controls the site: no card, and the switch is off and
    /// still.
    @MainActor
    @Test func aPartnersSiteAsksNothing() async throws {
        let (rig, home, _) = try await Self.open { $0.researchAllowed = false }
        let research = home.research
        await Self.drive(rig) { await research.load() }
        #expect(research.rowShown)
        #expect(!research.asks)
        #expect(!research.on)
        #expect(!research.canToggle)
    }
}
