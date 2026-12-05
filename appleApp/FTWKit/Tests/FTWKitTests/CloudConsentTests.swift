import Foundation
import Testing
@testable import FTWKit

@MainActor
@Suite struct CloudConsentTests {
    func defaults() throws -> UserDefaults {
        try #require(UserDefaults(suiteName: "ftw-consent-\(UUID().uuidString)"))
    }
    static let currentPolicy = #"{"policy":"ftw-project-stats-2026-10-v3","cloud_policy":"ftw-cloud-2026-10-v3","cloud_includes_statistics":true,"available":false}"#
    static let granted = #"{"state":"on","policy":"ftw-cloud-2026-10-v3","cloudPolicy":"ftw-cloud-2026-10-v3","cloudTermsAccepted":true,"statisticsPolicy":"ftw-project-stats-2026-10-v3","statisticsActive":true,"connected":true}"#
    func home(role: String = Contract.roleOwner, caps: [String] = [Contract.capCloudLink, Contract.capAPIPassthrough], cloud: Bool = false) async throws -> CloudSite {
        let w = try CloudSite()
        w.open()
        w.site.connect(w.boxSession)
        w.boxSession.api = { method, path, _ in
            switch (method, path) {
            case ("GET", "/api/cloud/stats-policy"): return (200, Self.currentPolicy)
            case ("POST", "/api/cloud/grant"): return (200, Self.granted)
            case ("DELETE", "/api/cloud"): return (200, #"{"state":"revoking","link":"ending"}"#)
            case ("GET", "/api/cloud"): return (200, #"{"state":"off","purgedAtMs":1791821000000}"#)
            default: return (404, #"{"code":"E_NOT_FOUND"}"#)
            }
        }
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs: w.uptime, cloud: cloud ? w.identity : nil, role: role, caps: caps)
        await w.run(20)
        return w
    }
    @Test func oldAnswersAndCheckboxesDoNotAcceptTheNewCloudTerms() async throws {
        let d = try defaults()
        d.set("ftw-cloud-2026-10", forKey: CloudConsent.Keys.answered)
        d.set(true, forKey: "FTWCloudStats")
        let c = CloudConsent(defaults: d)
        let w = try await home()
        #expect(!c.answered)
        #expect(c.shouldAsk(w.site))
        _ = c.shouldAsk(w.site)
        #expect(w.boxSession.calls.isEmpty)
    }
    @Test func acceptingCloudUsesOneBundledGrantAndNoSeparateStatisticsRequest() async throws {
        let w = try await home()
        let d = try defaults()
        let c = CloudConsent(defaults: d)
        #expect(await c.accept(w.site))
        #expect(c.answered && c.box?.stats == true && c.box?.termsAccepted == true)
        let posts = w.boxSession.calls.filter { $0.method == "POST" }
        #expect(posts.map(\.path) == ["/api/cloud/grant"])
        let body = try JSON(parsing: Bytes(posts[0].body.utf8))
        #expect(body["policy"]?.string == CloudConsent.policy)
        #expect(body["scopes"]?.array?.compactMap(\.string) == Contract.cloudScopes)
        #expect(d.string(forKey: CloudConsent.Keys.asked(w.site.siteId!)) == CloudConsent.policy)
        #expect(!c.statisticsReady) // approval gate off; only the choice is saved
    }
    @Test func aLegacyCloudHomeMustAcceptEvenWhenItWasAlreadyOn() async throws {
        let w = try await home(cloud: true)
        let d = try defaults()
        d.set(true, forKey: CloudConsent.Keys.asked(w.site.siteId!))
        let c = CloudConsent(defaults: d)
        #expect(await c.accept(w.site))
        #expect(w.boxSession.calls.contains { $0.path == "/api/cloud/grant" })
    }
    // A box on other terms gets no grant under ours, and the person is
    // still let in (Fredrik, 23 Nov 2026: the app never holds them shut).
    @Test func aBoxOnOtherTermsGetsNoGrantButThePersonIsLetIn() async throws {
        for p in [#"{"policy":"ftw-project-stats-2026-10-v1","available":true}"#, #"{"policy":"future-policy","cloud_policy":"future","cloud_includes_statistics":true}"#] {
            let w = try await home()
            w.boxSession.api = { _, _, _ in (200, p) }
            let d = try defaults()
            let c = CloudConsent(defaults: d)
            #expect(await c.accept(w.site))
            #expect(c.answered && !c.shouldAsk(w.site))
            #expect(w.boxSession.calls.allSatisfy { $0.method == "GET" })
            #expect(d.string(forKey: CloudConsent.Keys.grant(w.site.siteId!)) == CloudConsent.policy, "owed until the box can take it")
        }
    }
    @Test func aFailedGrantIsGivenWhenTheBoxCanTakeIt() async throws {
        let w = try await home()
        w.boxSession.api = { _, path, _ in path == "/api/cloud/stats-policy" ? (200, Self.currentPolicy) : (503, #"{"code":"E_UNAVAILABLE"}"#) }
        let d = try defaults()
        let c = CloudConsent(defaults: d)
        #expect(await c.accept(w.site))
        #expect(c.answered && !c.shouldAsk(w.site))
        #expect(d.string(forKey: CloudConsent.Keys.grant(w.site.siteId!)) == CloudConsent.policy)
        w.boxSession.api = { method, path, _ in
            switch (method, path) {
            case ("GET", "/api/cloud/stats-policy"): return (200, Self.currentPolicy)
            case ("POST", "/api/cloud/grant"): return (200, Self.granted)
            default: return (200, #"{"state":"off"}"#)
            }
        }
        await c.finishPendingAcceptance(w.site)
        #expect(c.box?.termsAccepted == true)
        #expect(d.string(forKey: CloudConsent.Keys.grant(w.site.siteId!)) == nil)
        await c.finishPendingAcceptance(w.site)
        #expect(w.boxSession.calls.filter { $0.method == "POST" }.count == 2, "one failed, one given, none after")
    }
    @Test func anAcceptedHomeIsNotGrantedAgainOnEveryFrame() async throws {
        let w = try await home()
        let c = CloudConsent(defaults: try defaults())
        await c.accept(w.site)
        _ = c.shouldAsk(w.site)
        #expect(w.boxSession.calls.filter { $0.method == "POST" }.count == 1)
    }
    @Test func turningCloudOffDoesNotTurnItBackOnAtRestart() async throws {
        let d = try defaults()
        let w = try await home()
        let c = CloudConsent(defaults: d)
        await c.accept(w.site)
        #expect(await c.turnOff(w.site))
        #expect(w.boxSession.calls.last?.path == "/api/cloud")
        let later = try await home()
        _ = CloudConsent(defaults: d).shouldAsk(later.site)
        #expect(later.boxSession.calls.isEmpty)
    }
    @Test func acceptingAnotherHomeDoesNotSilentlyEnableThisOne() async throws {
        let d = try defaults()
        d.set(CloudConsent.policy,forKey:CloudConsent.Keys.answered)
        d.set(CloudConsent.policy,forKey:CloudConsent.Keys.asked("another-home"))
        let w = try await home()
        let c = CloudConsent(defaults:d)
        #expect(c.shouldAsk(w.site))
        #expect(w.boxSession.calls.isEmpty)
    }
    @Test func aViewerCannotGrantTheHomeScope() async throws {
        let w = try await home(role: Contract.roleViewer)
        let c = CloudConsent(defaults: try defaults())
        #expect(await c.accept(w.site))
        #expect(c.answered)
        #expect(w.boxSession.calls.isEmpty)
    }
    @Test func anOldBoxGetsItsGrantAfterAnUpdate() async throws {
        let w = try await home(caps: [Contract.capAPIPassthrough])
        let d = try defaults()
        let c = CloudConsent(defaults: d)
        #expect(await c.accept(w.site))
        #expect(c.answered && w.boxSession.calls.isEmpty)
        #expect(d.string(forKey: CloudConsent.Keys.grant(w.site.siteId!)) == CloudConsent.policy)
    }
    // Pairing accepts the terms (Fredrik, 23 Nov 2026): no consent sheet
    // after it, even for a screen made before it, and the box gets its
    // grant once.
    @Test func pairingAcceptsTheTerms() async throws {
        let w = try await home()
        let d = try defaults()
        let c = CloudConsent(defaults: d)
        #expect(c.shouldAsk(w.site))
        CloudConsent.acceptByPairing(w.site.siteId!, defaults: d)
        #expect(!c.shouldAsk(w.site))
        await c.finishPendingAcceptance(w.site)
        await c.finishPendingAcceptance(w.site)
        #expect(w.boxSession.calls.filter { $0.method == "POST" }.map(\.path) == ["/api/cloud/grant"])
        let viewer = try await home(role: Contract.roleViewer)
        CloudConsent.acceptByPairing(viewer.site.siteId!, defaults: d)
        await c.finishPendingAcceptance(viewer.site)
        #expect(viewer.boxSession.calls.isEmpty, "a viewer grants nothing")
        #expect(d.string(forKey: CloudConsent.Keys.grant(viewer.site.siteId!)) == nil)
    }
    // Accepted once, at pairing (Fredrik, 28 Nov 2026): the gate a later
    // launch makes asks nothing, and only terms newer than the ones
    // accepted bring the consent screen back.
    @Test func afterPairingOnlyNewTermsAskAgain() async throws {
        let w = try await home()
        let d = try defaults()
        CloudConsent.acceptByPairing(w.site.siteId!, defaults: d)
        #expect(!CloudConsent(defaults: d).shouldAsk(w.site))
        d.set("ftw-cloud-2026-10-v2", forKey: CloudConsent.Keys.answered)
        d.set("ftw-cloud-2026-10-v2", forKey: CloudConsent.Keys.asked(w.site.siteId!))
        #expect(CloudConsent(defaults: d).shouldAsk(w.site))
    }
    // Statistics are part of the terms, with no choice of their own and no
    // local sharing without Cloud (Fredrik, 28 Nov 2026).
    @Test func theTermsSayStatisticsComeWithThem() {
        #expect(CloudConsent.included.contains("FTW Cloud terms include project statistics"))
        #expect(!CloudConsent.included.contains("Local users"))
        #expect(CloudWords.sv[CloudConsent.included]?.contains("Lokala") == false)
        #expect(CloudWords.sv["Contribute to statistics"] == nil)
    }
    @Test func oldStatisticsStateIsNeverShownAsTheNewScope() throws {
        let old = CloudConsent.BoxState(try JSON(parsing: Bytes(#"{"state":"on","purposes":["serve","stats"]}"#.utf8)))
        #expect(!old.stats && !old.termsAccepted)
    }
    @Test func theNewTermsCanBeReviewedAgain() throws {
        let d = try defaults()
        d.set(CloudConsent.policy, forKey: CloudConsent.Keys.answered)
        let c = CloudConsent(defaults: d)
        #expect(c.answered)
        c.review()
        #expect(!c.answered)
    }
    @Test func readingTermsCreatesNoReconnectIntentAndNoGrant() async throws {
        let w=try await home();let c=CloudConsent(defaults:try defaults())
        c.review()
        await c.finishPendingAcceptance(w.site)
        #expect(w.boxSession.calls.isEmpty)
    }
    @Test func onlyExplicitPerHomeReconnectAcceptanceCanFinishAGrant() async throws {
        let w=try await home();let c=CloudConsent(defaults:try defaults())
        c.prepareReconnect("another-home")
        await c.finishPendingAcceptance(w.site)
        #expect(w.boxSession.calls.isEmpty)
        c.prepareReconnect(w.site.siteId!)
        #expect(w.boxSession.calls.isEmpty)
        await c.finishPendingAcceptance(w.site)
        await c.finishPendingAcceptance(w.site)
        #expect(w.boxSession.calls.filter{$0.method=="POST"}.count==1)
        #expect(c.answered)
    }
    @Test func decliningAgainCancelsThePendingReconnectGrant() async throws {
        let w=try await home();let c=CloudConsent(defaults:try defaults())
        c.prepareReconnect(w.site.siteId!)
        c.cancelReconnect(w.site.siteId!)
        await c.finishPendingAcceptance(w.site)
        #expect(w.boxSession.calls.isEmpty)
    }
    // An owner who accepted on the box's own page is not asked again.
    @Test func anOwnerWhoAcceptedOnTheBoxIsNotAskedAgain() async throws {
        let w = try await home()
        w.boxSession.api = { method, path, _ in
            switch (method, path) {
            case ("GET", "/api/cloud"): return (200, Self.granted)
            case ("GET", "/api/cloud/stats-policy"): return (200, Self.currentPolicy)
            default: return (404, #"{"code":"E_NOT_FOUND"}"#)
            }
        }
        let d = try defaults()
        let c = CloudConsent(defaults: d)
        #expect(c.shouldAsk(w.site))
        #expect(await c.adoptBoxAcceptance(w.site))
        #expect(c.answered && !c.shouldAsk(w.site))
        #expect(w.boxSession.calls.allSatisfy { $0.method == "GET" }, "taking the box's answer never grants")
    }
    @Test func aBoxThatIsOffOrOnOlderTermsIsNotTakenAsAnAnswer() async throws {
        let old = #"{"state":"on","cloudPolicy":"ftw-cloud-2026-10","cloudTermsAccepted":true,"connected":true}"#
        let off = #"{"state":"off","cloudPolicy":"ftw-cloud-2026-10-v3","cloudTermsAccepted":true}"#
        for box in [old, off] {
            let w = try await home()
            w.boxSession.api = { _, path, _ in path == "/api/cloud" ? (200, box) : (200, Self.currentPolicy) }
            let c = CloudConsent(defaults: try defaults())
            #expect(await c.adoptBoxAcceptance(w.site) == false)
            #expect(!c.answered)
        }
    }
    @Test func theWordsAreInBothLanguages() {
        for key in [CloudConsent.included, CloudConsent.statisticsDetails, CloudConsent.statisticsPrivacy, CloudConsent.statisticsWaiting, CloudConsent.pairingNote, "Accept Cloud terms", "Use the box locally", "Review Cloud terms"] {
            #expect(CloudWords.sv[key] != nil, "Missing translation: \(key)")
        }
    }
}
