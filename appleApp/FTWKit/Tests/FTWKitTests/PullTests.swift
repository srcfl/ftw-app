import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// Pull to refresh (Fredrik, 30 Nov 2026: "när man drar nedåt i appen så
/// vill jag att det ska tydligt visas att den uppdaterar", "då ska det ju
/// vara en force"): everything on screen is asked for again, however young
/// its answer, and the spinner stays until those answers have landed.
@MainActor
@Suite struct PullTests {
    /// A pull beside the rig, which alone moves the clock.
    static func pull(_ w: ReturnRig, for ms: Double = 3_000) async -> (done: Bool, tookMs: Double) {
        let started = w.scheduler.nowMs
        var ended: Double?
        let task = Task { @MainActor in
            await w.site.pull()
            ended = w.scheduler.nowMs
        }
        await w.run(ms)
        await task.value
        return (ended != nil, (ended ?? w.scheduler.nowMs) - started)
    }

    /// Fresh answers are asked for again on a pull, and only what is on
    /// screen: History's reads stay unasked while History is not looked at.
    @Test func aPullAsksAgainForWhatIsOnScreen() async throws {
        let w = ReturnRig()
        w.dial()
        w.lookAtNow()
        await w.run(3_000)
        #expect(w.site.isLive)
        let before = w.box.asks.count
        // Within the minute every answer stands: looking again asks nothing.
        await w.run(5_000)
        #expect(w.box.asks.count == before)

        let (done, took) = await Self.pull(w)
        #expect(done)
        let asked = w.asks(since: before)
        #expect(asked.contains("GET /api/loadpoints"))
        #expect(asked.contains("GET /api/planner/prefs"))
        #expect(asked.contains("plan.get"))
        #expect(asked.contains("price.get"))
        #expect(!asked.contains { $0.hasPrefix("GET /api/energy/daily") })
        // The spinner shows long enough to be seen, and no longer than
        // the answers take.
        #expect(took >= SiteModel.pullLeastMs)
        #expect(took < SiteModel.pullWaitMs)
        #expect(w.site.pullWork == 0)
    }

    /// A pull while the carrier is gone waits for the stream, then asks.
    @Test func aPullWithoutAStreamAsksOnceTheBoxIsBack() async throws {
        let w = ReturnRig()
        w.dial()
        w.lookAtNow()
        await w.run(3_000)
        w.site.suspend()
        await w.run(1_000)
        w.site.setVisible(true)
        let before = w.box.asks.count
        let started = w.scheduler.nowMs
        var ended: Double?
        let task = Task { @MainActor in
            await w.site.pull()
            ended = w.scheduler.nowMs
        }
        await w.run(1_500)
        #expect(ended == nil)
        w.dial()
        await w.run(3_000)
        await task.value
        #expect(ended != nil)
        #expect((ended ?? .infinity) - started < SiteModel.pullWaitMs)
        #expect(w.asks(since: before).contains("GET /api/loadpoints"))
        #expect(w.site.pullWork == 0)
    }

    /// A pull with nothing to ask for, and no stream, gives up after its
    /// wait rather than spin for ever.
    @Test func aPullNeverSpinsForEver() async throws {
        let w = ReturnRig()
        let (done, took) = await Self.pull(w, for: SiteModel.pullWaitMs + 1_000)
        #expect(done)
        #expect(took >= SiteModel.pullWaitMs)
    }

    /// The box keeps its release check for half an hour; a pull in
    /// Settings has it ask for releases now (Fredrik, 30 Nov 2026: the box
    /// said nothing was new five minutes after a beta came out).
    @Test func aPullAsksTheBoxForReleasesNow() async throws {
        let (rig, home, box) = try await BoxVersionTests.open()
        let version = home.version
        await BoxVersionTests.drive(rig) { await version.load() }
        #expect(box.receivedQueries.contains("GET /api/version/check"))
        #expect(!box.receivedQueries.contains("GET /api/version/check force=1"))
        // A second look within its age reads nothing; a pull reads now.
        let n = box.receivedQueries.count
        await BoxVersionTests.drive(rig) { await version.load(maxAgeMs: 60_000) }
        #expect(box.receivedQueries.count == n)
        await BoxVersionTests.drive(rig) { await version.load(maxAgeMs: 60_000, force: true) }
        #expect(box.receivedQueries[n...].contains("GET /api/version/check force=1"))
        #expect(version.offer == .update("v0.165.0-beta.1"))
    }
}
