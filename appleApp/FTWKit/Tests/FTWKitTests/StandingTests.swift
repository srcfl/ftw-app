import Foundation
import Testing
@testable import FTWKit
import FTWShared

/// Tabs stay alive behind the one in front. A screen that reads only what
/// the box said about itself reads `standing`, which a reading leaves
/// alone; otherwise every reading draws all five tabs again.
@MainActor
@Suite struct StandingTests {
    @Test func aReadingLeavesStandingAlone() async throws {
        let scheduler = ManualScheduler()
        let site = SiteModel(siteId: nil, build: "test", ua: "test", scheduler: scheduler, files: nil)
        let relay = ScriptedBox()
        site.start()
        site.connect(relay)
        relay.open(scheduler.nowMs)
        relay.helloOk(uptimeMs: 60_000, cloud: nil)
        relay.snap(uptimeMs: 60_000, gridW: 500)
        scheduler.advance(100)
        for _ in 0..<5 { await Task.yield() }
        #expect(site.standing.phase == .streaming)
        #expect(site.standing.fieldIDs == [Contract.FID.gridW])

        let standing = Changes { _ = site.standing }
        let session = Changes { _ = site.session }
        func delta(_ i: Int, _ fields: [(String, CBOR)]) async {
            scheduler.advance(1_000)
            relay.say("delta", .map([("seq", .int(Int64(i))), ("uptimeMs", .int(Int64(60_000 + i * 1_000))), ("fields", .map(fields))]))
            for _ in 0..<5 { await Task.yield() }
        }
        for i in 1...5 { await delta(i, [("\(Contract.FID.gridW)", .int(Int64(500 + i)))]) }
        #expect(site.session.fields[Contract.FID.gridW] == 505)
        #expect(session.count > 0)
        #expect(standing.count == 0)

        // A field the home did not have is news, and so is the mode.
        await delta(6, [("\(Contract.FID.pvW)", .int(-1_200))])
        #expect(standing.count == 1)
        #expect(site.standing.fieldIDs == [Contract.FID.gridW, Contract.FID.pvW])
        await delta(7, [("\(Contract.FID.mode)", .int(0))])
        #expect(standing.count == 2)
        #expect(site.standing.modeIndex == 0)
    }

    /// A new home's first seconds, as the box sends them: its meter not read
    /// once and dispatch stopped for it, then read. A box says that dispatch
    /// runs again by leaving the empty list out, and the line must not go on
    /// saying that the home is paused.
    @Test func theLineFollowsAMeterFromItsFirstReading() async throws {
        let scheduler = ManualScheduler()
        let site = SiteModel(siteId: nil, build: "test", ua: "test", scheduler: scheduler, files: nil)
        let mode = ModeModel(site: site)
        let relay = ScriptedBox()
        site.start()
        site.connect(relay)
        relay.open(scheduler.nowMs)
        relay.helloOk(uptimeMs: 60_000, cloud: nil)
        relay.snap(uptimeMs: 60_000, gridW: 0)
        var seq: Int64 = 0
        func delta(_ gridW: Int64, meter state: String? = nil, blocked: [String]? = nil) async {
            scheduler.advance(1_000)
            seq += 1
            let up = 60_000 + seq * 1_000
            var body: [(String, CBOR)] = [("seq", .int(seq)), ("uptimeMs", .int(up)), ("fields", .map(["2": .int(gridW)]))]
            if let state {
                body.append(("sources", .map(["p1meter": .map([
                    ("kind", .text("driver")), ("name", .text("P1 meter")), ("lastOkMs", .int(state == "never" ? -1 : up)),
                    ("staleAfterMs", .int(10_000)), ("state", .text(state)),
                ])])))
            }
            if let blocked { body.append(("dispatchBlockedBy", .array(blocked.map { .text($0) }))) }
            relay.say("delta", .map(body))
            for _ in 0..<5 { await Task.yield() }
        }
        func line() -> String {
            AppWords.$language.withValue(.en) {
                StatusLine.make(StatusLine.facts(site: site, mode: mode, demo: false, online: true, noCarrier: false, receipt: nil)).text
            }
        }
        await delta(0, meter: "never", blocked: ["p1meter"])
        #expect(site.session.dispatchBlockedBy == ["p1meter"])
        #expect(line() == "NO READING YET")
        // The readings alone change nothing about dispatch.
        await delta(0)
        #expect(site.session.dispatchBlockedBy == ["p1meter"])
        await delta(3_300, meter: "live")
        #expect(site.session.dispatchBlockedBy.isEmpty)
        #expect(line() == "LIVE · FTW IN CONTROL")
        // A meter that stops still says so.
        await delta(3_300, meter: "stale", blocked: ["p1meter"])
        #expect(line().hasSuffix("▲ PAUSED · METER STALE"))
    }
}
