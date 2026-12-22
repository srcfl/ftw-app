import Foundation
import Testing
@testable import FTWKit
import FTWDemo

@MainActor
@Suite struct DemoHomeTests {
    /// The demo: every screen's model against the simulated box, with no
    /// passkey, no relay and nothing written.
    func demo() async -> (AppModel, HomeModels, ManualScheduler) {
        let scheduler = ManualScheduler()
        let app = AppModel(store: MemoryStore(), files: nil, passkeys: nil, scheduler: scheduler, build: "test", ua: "test", demo: SimulatedBox.loopback)
        app.startDemo()
        let home = app.home!
        await run(scheduler, 1_000)
        return (app, home, scheduler)
    }

    func run(_ s: ManualScheduler, _ ms: Double, step: Double = 50) async {
        var left = ms
        while left > 0 {
            for _ in 0..<10 { await Task.yield() }
            s.advance(min(step, left))
            left -= step
        }
        for _ in 0..<10 { await Task.yield() }
    }

    @Test func demoStatisticsUsesTheRealSettingsRoutesWithoutSendingReports() async throws {
        let (_, home, s) = await demo()
        let d = try #require(UserDefaults(suiteName: "ftw-demo-consent-\(UUID().uuidString)"))
        let c = CloudConsent(defaults: d)
        let refresh = Task { await c.refresh(home.site) }
        await run(s, 1_000)
        await refresh.value
        #expect(c.box?.on == true)
        #expect(c.statisticsReady)
        #expect(c.box?.stats == false)
        let enable = Task { await c.accept(home.site) }
        await run(s, 1_000)
        #expect(await enable.value)
        #expect(c.box?.stats == true && c.box?.termsAccepted == true)
        let disable = Task { await c.turnOff(home.site) }
        await run(s, 1_000)
        #expect(await disable.value)
        #expect(c.box?.stats == false)
    }

    @Test func theDemoStreamsAndSaysItIsLive() async {
        let (app, home, s) = await demo()
        #expect(app.isDemo)
        #expect(home.site.session.phase == .streaming)
        await run(s, 2_000)
        #expect(home.site.carrier == .relay)
        #expect(home.site.isLive)
        #expect(home.site.explanation.situation != .noData)
        #expect(home.nodes.live.points(Contract.FID.gridW, sinceMs: 0).count >= 2)
    }

    @Test func pricesSavingsAndStatusFill() async {
        let (_, home, s) = await demo()
        home.prices.activate()
        home.savings.activate()
        home.status.activate()
        await run(s, 3_000)
        #expect(home.prices.prices?.currency == "SEK")
        #expect(home.savings.week?.value.totals?.priced == true)
        #expect(home.status.fresh)
        #expect(Flow.fuse(status: home.status.status!) != nil)
    }

    @Test func leavingTheDemoTouchesNoSavedHome() async {
        let (app, _, _) = await demo()
        app.exitDemo()
        #expect(app.home == nil)
        #expect(!app.isDemo)
    }

    /// A build without FTWDemo has no simulated home to open.
    @Test func noDemoWithoutTheDemoModule() {
        let app = AppModel(store: MemoryStore(), files: nil, passkeys: nil, scheduler: ManualScheduler(), build: "test", ua: "test")
        #expect(!app.canDemo)
        app.startDemo()
        #expect(app.home == nil)
        #expect(!app.isDemo)
    }

    /// The demo writes nothing a widget could mistake for a home.
    @Test func theDemoLeavesNothingForWidgets() async throws {
        let scheduler = ManualScheduler()
        let shared = AppGroupFiles(directory: URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("ftw-shared-\(UUID().uuidString)"))
        let app = AppModel(store: MemoryStore(), files: nil, shared: shared, passkeys: nil, scheduler: scheduler, build: "test", ua: "test", demo: SimulatedBox.loopback)
        app.startDemo()
        let home = try #require(app.home)
        home.prices.activate()
        home.charging.activate()
        await run(scheduler, 7_000)
        #expect(home.prices.prices != nil)
        #expect(shared.siteIDs(PriceEntry.self).isEmpty)
        #expect(shared.siteIDs(CarEntry.self).isEmpty)
    }
}

@MainActor
@Suite struct ShellTests {
    @MainActor
    struct World {
        let scheduler = ManualScheduler()
        let store = MemoryStore()
        let files: SealedFiles
        let box: SimulatedBox
        let endpoint: FakeTunnelBox
        let cloud: FakeCloudService
        let code = randomBytes(16)
        static let home = "abcdefghijklmnopqrstuvwx23"
        let passkeys = FakePasskeys()
        let shared = AppGroupFiles(directory: URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("ftw-shared-\(UUID().uuidString)"))
        let widgetWakes = Counter()

        init() {
            files = SealedFiles(directory: URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("ftw-test-\(UUID().uuidString)"), store: store)
            box = SimulatedBox(scheduler: scheduler)
            box.moreCaps = [Contract.capCloudTun]
            endpoint = FakeTunnelBox(simulated: box)
            endpoint.code = code
            cloud = FakeCloudService(scheduler: scheduler)
            cloud.tunBox = endpoint
            cloud.pending = [CloudWire.pairingHash(home: Self.home, code: code)]
        }

        func app() -> AppModel {
            AppModel(store: store, files: files, shared: shared, sharedWritten: { [widgetWakes] in widgetWakes.count += 1 }, passkeys: passkeys, scheduler: scheduler, build: "test", ua: "test", cloudEndpoint: cloud.endpoint, makeSocket: sockets)
        }

        var sockets: WebSocketFactory {
            { [self] url, events in
                cloud.roster.formUnion(endpoint.paired)
                return cloud.factory(url, events)
            }
        }

        var pairingURL: String {
            Enrollment(boxStaticPublic: endpoint.staticKey.publicKey, pairingCode: code, lanHint: "", rendezvousSecret: randomBytes(32), home: Self.home).url()
        }

        func run(_ ms: Double, step: Double = 20) async {
            var left = ms
            while left > 0 {
                for _ in 0..<10 { await Task.yield() }
                scheduler.advance(min(step, left))
                left -= step
            }
            for _ in 0..<10 { await Task.yield() }
        }
    }

    /// A phone with no box says what FTW runs on; a box newer than the
    /// app sends its owner to the App Store.
    @Test func aPhoneWithNoBoxIsToldWhereToStart() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let pair = PairModel(app: app)
        #expect(pair.noBoxYet)
        #expect(!pair.appBehind)
        await pair.pair(world.pairingURL.replacingOccurrences(of: "#v3.", with: "#v4."))
        #expect(pair.appBehind)
        await pair.pair(world.pairingURL.replacingOccurrences(of: "#v3.", with: "#v1."))
        #expect(!pair.appBehind)
        app.recovering = true
        #expect(!pair.noBoxYet)
        app.recovering = false

        let task = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await task.value
        #expect(app.site?.session.phase == .streaming)
        #expect(!PairModel(app: app).noBoxYet)
    }

    /// A phone with no home looks for a box beside it, and again when asked.
    /// One that has a home, or is finding its way back to one, does not.
    @Test func onlyAPhoneWithNoHomeLooksForABoxNearby() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let patience = Patience()
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: ScriptedRadio(), patience: patience.wait))
        pair.lookNearby()
        #expect(pair.nearby.phase == .looking)
        patience.runOut()
        for _ in 0..<200 where pair.nearby.phase != .nothing { try await Task.sleep(for: .milliseconds(5)) }
        #expect(pair.nearby.phase == .nothing)
        pair.lookNearby()
        #expect(pair.nearby.phase == .looking)

        pair.nearby.stop()
        app.recovering = true
        pair.lookNearby()
        #expect(pair.nearby.phase == .off)
    }

    /// A box that got the iPhone's Wi-Fi is said to be connected for a
    /// moment, with no Connect button, before it goes on to its link.
    @Test func aBoxWithNoNetworkIsSharedWiFiWithoutATapAndSaidConnectedBeforeItGoesOn() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(failure: .unreachable)
        radio.says(NearbyFinderTests.offline(), NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        let found = Patience()
        let online = Patience()
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio, joinLook: {}),
                             foundMoment: found.wait, onlineMoment: online.wait, pairedMoment: {})
        #expect(pair.chapter == .start)
        pair.lookNearby()
        #expect(pair.chapter == .looking)
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        // Before the box has gone on by itself it is found, not stopped:
        // no Connect shows for a frame.
        #expect(pair.chapter == .found)
        let going = Task { await pair.connectFoundBox() }
        // Found, for a moment of its own, with nothing asked of the box yet.
        for _ in 0..<400 where !pair.showingFound { try await Task.sleep(for: .milliseconds(5)) }
        #expect(pair.chapter == .found)
        #expect(radio.reads == 0)
        found.runOut()
        // No network: iOS is asked to share at once, with no tap of ours.
        for _ in 0..<400 where pair.cameOnline == nil { try await Task.sleep(for: .milliseconds(5)) }
        #expect(radio.sharesAsked == 1)
        #expect(pair.chapter == .online(.wifi))
        #expect(!pair.waitsForConnect(NearbyFinderTests.box))
        #expect(radio.asked.isEmpty)
        // The moment over, it asks the box for its link.
        online.runOut()
        await going.value
        #expect(pair.cameOnline == nil)
        #expect(radio.asked.count == 1)
        // The box did not answer: it waits for Connect, with the reason said.
        #expect(pair.chapter == .waiting)
        #expect(pair.message != nil)
    }

    /// Once the owner has answered iOS, the screen no longer asks them to
    /// share. Nor does it say that the box is joining: iOS takes seconds to
    /// say whether the answer was yes.
    @Test func theScreenStopsAskingWhenTheOwnerHasAnsweredIOS() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(failure: .unreachable)
        radio.says(NearbyFinderTests.offline(), NearbyFinderTests.offline("joining"), NearbyFinderTests.offline("joining"))
        // iOS says nothing of the answer for as long as this test runs.
        radio.sharesAfter(.seconds(60))
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio, joinLook: {}),
                             foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        let going = Task { await pair.connectFoundBox() }
        for _ in 0..<400 where pair.chapter != .asking { try await Task.sleep(for: .milliseconds(2)) }
        #expect(pair.chapter == .asking && !pair.nearby.answered)
        radio.send(.answered)
        for _ in 0..<400 where !pair.nearby.answered { try await Task.sleep(for: .milliseconds(2)) }
        #expect(pair.nearby.answered)
        #expect(pair.chapter == .asking)
        pair.stopWaiting()
        going.cancel()
        await going.value
    }

    /// A share the owner turns down is no fault: nothing is said in an
    /// error's voice, the other ways are offered, and iOS is not asked
    /// again by itself.
    @Test func aShareTurnedDownSaysNothingAndIsNotAskedAgainByItself() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio()
        radio.says(NearbyFinderTests.offline())
        radio.shares(.declined, .declined)
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio, joinLook: {}),
                             foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        await pair.connectFoundBox()
        #expect(radio.sharesAsked == 1)
        #expect(pair.chapter == .network)
        #expect(pair.message == nil)
        // The owner's own tap asks again.
        await pair.shareWifi()
        #expect(radio.sharesAsked == 2)
        #expect(pair.message == nil)
    }

    /// A box that has just got its network cannot reach FTW Cloud for a
    /// moment yet. It is asked again, quietly, and no word of it is said.
    @Test func aBoxJustOnlineIsWaitedForAndNothingIsSaid() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(link: world.pairingURL)
        radio.answers(NearbyWire.refusal("offline"), NearbyWire.refusal("offline"))
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio), cloudPause: {},
                             foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        let connecting = Task { await pair.connectFoundBox() }
        await world.run(500)
        await connecting.value
        #expect(radio.asked.count == 3)
        #expect(pair.message == nil)
        #expect(app.site?.session.phase == .streaming)
    }

    /// A box that still cannot reach FTW Cloud when the patience is out is
    /// said to be offline, and Connect asks again.
    @Test func aBoxThatStaysOfflineIsSaidSoAfterTheWait() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(reply: NearbyWire.refusal("offline"))
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio), cloudPatience: .milliseconds(60),
                             cloudPause: { try? await Task.sleep(for: .milliseconds(20)) },
                             foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        await pair.connectFoundBox()
        #expect(radio.asked.count >= 2)
        #expect(pair.message == NearbyTrouble.offline.help)
        #expect(pair.waitsForConnect(NearbyFinderTests.box))
    }

    /// Waits for what a model does on its own tasks, with patience for a
    /// machine busy with every other test.
    private func until(_ done: @MainActor () -> Bool) async throws {
        for _ in 0..<3000 where !done() { try await Task.sleep(for: .milliseconds(5)) }
        #expect(done())
    }

    /// A box on the network step, the share turned down: the owner chooses.
    private func choosing(_ app: AppModel, _ radio: ScriptedRadio, joinLook: @escaping @Sendable () async -> Void = {}) async throws -> PairModel {
        app.launch()
        radio.says(NearbyFinderTests.offline())
        radio.shares(.declined)
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio, joinLook: joinLook),
                             foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        try await until { pair.nearby.box != nil }
        await pair.connectFoundBox()
        #expect(pair.chapter == .network)
        return pair
    }

    /// Back leads from the typed network to the choices and from there to
    /// the start, where Discover looks afresh. Nothing is under way in
    /// either place, so nothing is left running.
    @Test func backLeadsFromTheTypedNetworkToTheChoicesAndThenToTheStart() async throws {
        let world = World()
        let radio = ScriptedRadio()
        let app = world.app()
        let pair = try await choosing(app, radio)
        #expect(pair.back == .start)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        #expect(pair.back == .choices)
        pair.goBack()
        #expect(pair.chapter == .network)
        #expect(!pair.typingNetwork)
        // What was typed is there when the form opens again.
        #expect(pair.wifiName == "Fjord")

        pair.goBack()
        #expect(pair.chapter == .start)
        #expect(pair.back == nil)
        #expect(pair.message == nil)
        #expect(pair.wifiName.isEmpty)
        #expect(pair.nearby.box == nil)

        // Discover looks again, and iOS is asked to share once more.
        radio.shares(.declined)
        pair.lookNearby()
        try await until { radio.looks >= 2 }
        #expect(radio.looks == 2)
        radio.send(.box(NearbyFinderTests.box))
        try await until { pair.nearby.box != nil }
        await pair.connectFoundBox()
        #expect(pair.chapter == .network)
        #expect(radio.sharesAsked == 2)
    }

    /// Bluetooth that cannot look is no dead end: Back leads to the start.
    @Test func aLookBluetoothCannotMakeHasAWayBack() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio()
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio, patience: Patience().wait))
        pair.lookNearby()
        #expect(pair.back == nil)
        radio.send(.unavailable(.off))
        try await until { pair.nearby.trouble != nil }
        #expect(pair.chapter == .looking)
        #expect(pair.back == .start)
        pair.goBack()
        #expect(pair.chapter == .start)
        #expect(pair.nearby.trouble == nil)
    }

    /// The name goes without the spaces around it, and the password as it
    /// was typed, before iOS made a dash and curly quotes of it.
    @Test func theTypedNetworkGoesAsItWasTyped() async throws {
        let world = World()
        let radio = ScriptedRadio(failure: .unreachable)
        let app = world.app()
        let pair = try await choosing(app, radio)
        pair.typingNetwork = true
        #expect(!pair.canJoinTyped)
        pair.wifiName = "   "
        #expect(!pair.canJoinTyped)
        pair.wifiName = "  Fjord "
        pair.wifiPassword = "it\u{2019}s\u{2014}\u{201C}ok\u{201D}"
        #expect(pair.canJoinTyped)
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        await pair.joinTypedNetwork()
        #expect(radio.networks == [try NearbyNetwork.bytes(name: "Fjord", password: "it's--\"ok\"")])
        #expect(pair.wifiName == "Fjord")
    }

    /// A password Wi-Fi cannot have never leaves the phone, and the
    /// sentence says which rule it broke; the cursor goes to it.
    @Test func aPasswordWiFiCannotHaveSaysWhy() async throws {
        let world = World()
        let radio = ScriptedRadio()
        let app = world.app()
        let pair = try await choosing(app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "kort"
        await pair.joinTypedNetwork()
        #expect(pair.message == "A Wi-Fi password is 8 to 63 characters.")
        #expect(pair.faultyField == .password)
        pair.wifiPassword = "lösenord123"
        await pair.joinTypedNetwork()
        #expect(pair.message == "A Wi-Fi password has only plain letters, digits and signs: no å, ä, ö or emoji.")
        #expect(pair.faultyField == .password)
        #expect(pair.wifiPassword == "lösenord123")
        #expect(radio.networks.isEmpty)
        #expect(pair.chapter == .network)
        // A password the network refuses: the cursor goes to it, and it is
        // kept to be mended.
        pair.wifiPassword = "a wrong one"
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.offline("password"))
        await pair.joinTypedNetwork()
        #expect(pair.message == NetworkTrouble.password.help)
        #expect(pair.faultyField == .password)
        #expect(pair.wifiPassword == "a wrong one")
        #expect(pair.wifiName == "Fjord")
        #expect(!pair.offersHidden)
    }

    /// A name the box cannot see is tried once more with its apostrophe the
    /// other way: the two look alike and the keyboard types only one.
    @Test func aNameTheBoxCannotSeeIsTriedWithItsApostropheTheOtherWay() async throws {
        let world = World()
        let radio = ScriptedRadio(failure: .unreachable)
        let app = world.app()
        let pair = try await choosing(app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Anna's"
        pair.wifiPassword = "correct horse"
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.offline("notfound"),
                   NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        await pair.joinTypedNetwork()
        #expect(radio.networks == [try NearbyNetwork.bytes(name: "Anna's", password: "correct horse"),
                                   try NearbyNetwork.bytes(name: "Anna\u{2019}s", password: "correct horse")])
        // The name that joined is the one on the screen.
        #expect(pair.wifiName == "Anna\u{2019}s")
    }

    /// A network the box cannot see may be one that does not say its name:
    /// the screen offers to try it as one, and the box then asks for it.
    @Test func aNetworkTheBoxCannotSeeIsOfferedAsAHiddenOne() async throws {
        let world = World()
        let radio = ScriptedRadio(failure: .unreachable)
        let app = world.app()
        let pair = try await choosing(app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct horse"
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.offline("notfound"))
        await pair.joinTypedNetwork()
        #expect(pair.message == NetworkTrouble.notFound.help)
        #expect(pair.offersHidden)
        #expect(pair.faultyField == nil)
        #expect(pair.chapter == .network)
        radio.says(NearbyFinderTests.offline("joining"), NearbyFinderTests.online)
        await pair.joinTypedNetwork(hidden: true)
        #expect(radio.networks.last == (try NearbyNetwork.bytes(name: "Fjord", password: "correct horse", hidden: true)))
        #expect(!pair.offersHidden)
        #expect(radio.networks.count == 2)
    }

    /// The Bluetooth link drops while the owner types and comes back: the
    /// form is there again with what was typed, and iOS is not asked to
    /// share a second time by itself.
    @Test func whatWasTypedSurvivesALinkThatDropsAndComesBack() async throws {
        let world = World()
        let radio = ScriptedRadio()
        let app = world.app()
        let pair = try await choosing(app, radio)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct ho"
        radio.send(.gone(NearbyFinderTests.box.id))
        radio.send(.chosen)
        try await until { pair.nearby.box == nil && pair.nearby.reaching }
        #expect(pair.chapter == .looking)
        #expect(pair.nearby.reaching)
        radio.send(.box(NearbyFinderTests.box))
        try await until { pair.nearby.box != nil }
        await pair.connectFoundBox()
        #expect(pair.chapter == .network)
        #expect(pair.typingNetwork)
        #expect(pair.wifiName == "Fjord")
        #expect(pair.wifiPassword == "correct ho")
        #expect(radio.sharesAsked == 1)
        #expect(pair.message == nil)
    }

    /// The owner stops waiting while the box joins: the network step is
    /// back with what was typed and nothing said.
    @Test func stoppingAJoinLeavesTheFormAsItWas() async throws {
        let world = World()
        let radio = ScriptedRadio()
        let app = world.app()
        let pair = try await choosing(app, radio, joinLook: { try? await Task.sleep(for: .milliseconds(15)) })
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct horse"
        radio.says(NearbyFinderTests.offline("joining"))
        let joining = Task { await pair.joinTypedNetwork() }
        try await until { pair.chapter == .joining(cable: false) }
        #expect(pair.back == nil)
        pair.stopWaiting()
        await joining.value
        #expect(pair.chapter == .network)
        #expect(pair.message == nil)
        #expect(pair.typingNetwork)
        #expect(pair.wifiPassword == "correct horse")
        // The box went on and is online: the next way in sees it at once.
        radio.says(NearbyFinderTests.offline("joined"), NearbyFinderTests.online)
        let cable = Task { await pair.useCable() }
        try await until { pair.cameOnline != nil || pair.message != nil }
        await cable.value
        #expect(pair.nearby.networkTrouble == nil)
    }

    /// A box that says for a while that it cannot reach FTW Cloud is said
    /// to be waited for, in no error's voice, and the owner may stop. The
    /// try that was stopped says nothing when it ends. Another network is
    /// offered, and the box is given one as a box with none is.
    @Test func aBoxWaitedForIsSaidSoAndTheOwnerMayStopAndChooseAnotherNetwork() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(reply: NearbyWire.refusal("offline"))
        radio.shares(.declined)
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio, joinLook: {}), cloudPatience: .seconds(30),
                             cloudPause: { try? await Task.sleep(for: .milliseconds(10)) }, cloudSlow: .milliseconds(40),
                             foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        try await until { pair.nearby.box != nil }
        let connecting = Task { await pair.connectFoundBox() }
        try await until { pair.reachingCloud }
        #expect(pair.reachingCloud)
        #expect(pair.chapter == .securing)
        #expect(pair.message == nil)
        #expect(pair.back == nil)

        pair.stopSecuring()
        #expect(pair.chapter == .waiting)
        #expect(!pair.reachingCloud)
        #expect(pair.cloudUnreachable)
        #expect(pair.back == .start)
        await connecting.value
        #expect(pair.message == nil)
        #expect(pair.chapter == .waiting)

        let asked = radio.asked.count
        pair.chooseAnotherNetwork()
        #expect(pair.chapter == .network)
        #expect(!pair.cloudUnreachable)
        // The box is online on the old network until it says it is joining.
        let onOld = NearbyWire.Info(name: "FTW-7K2P", state: "new", online: true, wifi: "joined")
        let switching = NearbyWire.Info(name: "FTW-7K2P", state: "new", online: true, wifi: "joining")
        radio.says(switching, switching, onOld)
        pair.typingNetwork = true
        pair.wifiName = "Fjord"
        pair.wifiPassword = "correct horse"
        let joining = Task { await pair.joinTypedNetwork() }
        try await until { radio.asked.count > asked }
        // Online on the new network: the box is asked for its link again.
        #expect(radio.networks.count == 1)
        #expect(radio.asked.count > asked)
        pair.stopSecuring()
        await joining.value
    }

    /// A box that still cannot reach FTW Cloud when the patience is out:
    /// the sentence, Connect, and another network on offer.
    @Test func aBoxThatStaysOfflineIsOfferedAnotherNetwork() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(reply: NearbyWire.refusal("offline"))
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio), cloudPatience: .milliseconds(60),
                             cloudPause: { try? await Task.sleep(for: .milliseconds(20)) },
                             foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        try await until { pair.nearby.box != nil }
        await pair.connectFoundBox()
        #expect(pair.message == NearbyTrouble.offline.help)
        #expect(pair.cloudUnreachable)
        #expect(pair.chapter == .waiting)
        // A box that did not answer at all is not on a network that leads
        // nowhere: no other network is offered.
        let quiet = ScriptedRadio(failure: .unreachable)
        let other = PairModel(app: app, nearby: NearbyFinder(radio: quiet), foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        other.lookNearby()
        quiet.send(.box(NearbyFinderTests.box))
        try await until { other.nearby.box != nil }
        await other.connectFoundBox()
        #expect(other.message == NearbyTrouble.unreachable.help)
        #expect(!other.cloudUnreachable)
    }

    /// A passkey sheet the owner dismissed is no fault: the box waits, with
    /// nothing said, and Connect asks for the passkey again.
    @Test func aPasskeySheetDismissedLeavesTheBoxWaitingAndConnectAsksAgain() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(link: world.pairingURL)
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio), foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        world.passkeys.cancel = true
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        try await until { pair.nearby.box != nil }
        let first = Task { await pair.connectFoundBox() }
        await world.run(200)
        await first.value
        #expect(pair.chapter == .waiting)
        #expect(pair.message == nil)
        #expect(!pair.cloudUnreachable)
        #expect(app.site == nil)

        world.passkeys.cancel = false
        let second = Task { await pair.connectNearby() }
        await world.run(500)
        await second.value
        #expect(radio.asked.count == 2)
        #expect(app.site?.session.phase == .streaming)
    }

    /// The box iOS's card hands over goes on by itself once; after a
    /// failure it waits for the owner's Connect, and a Connect tries again.
    @Test func aFoundBoxConnectsByItselfOnceThenWaitsForConnect() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(failure: .unreachable)
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio), foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        #expect(!pair.waitsForConnect(NearbyFinderTests.box))
        await pair.connectFoundBox()
        #expect(pair.message != nil)
        #expect(!pair.connectingNearby)
        #expect(pair.waitsForConnect(NearbyFinderTests.box))
        #expect(pair.nearby.phase == .found(NearbyFinderTests.box))
        // A box whose link dropped and came back goes on by itself again,
        // three times in all; after that only Connect does.
        var asked = radio.asked.count
        await pair.connectFoundBox()
        await pair.connectFoundBox()
        #expect(radio.asked.count == asked + 2)
        asked = radio.asked.count
        await pair.connectFoundBox()
        #expect(radio.asked.count == asked)
        await pair.connectNearby()
        #expect(radio.asked.count == asked + 1)

        // A look that lost a box it had says so; the next look starts clean.
        pair.lookEnded()
        #expect(pair.nearby.phase == .off)
    }

    /// A new box paired beside the phone opens its home, as a home paired
    /// another way does. Its devices are added from there.
    @Test func aBoxPairedBesideThePhoneOpensItsHome() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        let radio = ScriptedRadio(link: world.pairingURL)
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio), foundMoment: {}, onlineMoment: {}, pairedMoment: {})
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        // The card's Set Up was the yes: the box connects without a tap.
        let connecting = Task { await pair.connectFoundBox() }
        await world.run(500)
        await connecting.value
        #expect(app.site?.session.phase == .streaming)
        #expect(!app.needsPairing && app.home != nil)
        #expect(pair.chapter == .connected)
        // Making the passkey was Face ID a moment ago: a device added
        // straight away does not ask for it again.
        let asked = world.passkeys.assertions.count
        #expect(await app.stepUp() == .done)
        #expect(world.passkeys.assertions.count == asked)
        // The home is new and has no charger: there is nothing to notify
        // about yet, and the question waits.
        #expect(app.home?.site.isNew == true)
        #expect(app.notificationsCanWait == (app.home?.loadpoints.points.isEmpty ?? true))

        let other = World()
        let scanned = other.app()
        let pairing = Task { await PairModel(app: scanned).pair(other.pairingURL) }
        await other.run(500)
        await pairing.value
        #expect(scanned.site?.session.phase == .streaming)
        #expect(scanned.home != nil)
    }

    @Test func decliningCloudOnThisPhoneSurvivesRestartWithoutOpeningASocket() async throws {
        let world = World()
        let app = world.app()
        let pairing = Task { await PairModel(app: app).pair(world.pairingURL) }
        await world.run(500)
        await pairing.value
        #expect(app.site?.session.phase == .streaming)
        app.pauseCloud()
        let opened = world.cloud.dialled.count
        app.setVisible(true)
        app.networkOnline()
        await app.refresh()
        await world.run(500)
        #expect(app.cloudPaused)
        #expect(world.cloud.dialled.count == opened)
        let again = world.app()
        again.launch()
        await world.run(500)
        #expect(again.cloudPaused)
        #expect(world.cloud.dialled.count == opened)
        #expect(try again.vault.isEnrolled)
    }

    @Test func pausingOneHomeDoesNotPauseAnotherPairedHome() async throws {
        let world=World();let app=world.app()
        let pairing=Task { await PairModel(app:app).pair(world.pairingURL) }
        await world.run(500);await pairing.value
        let original=try #require(app.sites.current())
        var other=original;other.siteId="other-paired-home";other.label="Other"
        try app.sites.put(other)
        app.pauseCloud()
        app.open(other.siteId)
        #expect(!app.cloudPaused)
        #expect(app.sites.get(original.siteId)?.cloudPaused==true)
        #expect(app.sites.get(other.siteId)?.cloudPaused != true)
    }

    @Test func pairStreamCloseAndReopenFromCache() async throws {
        let world = World()
        let app = world.app()
        app.launch()
        #expect(app.home == nil)

        let pair = PairModel(app: app)
        let task = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await task.value
        let site = try #require(app.site)
        #expect(site.session.phase == .streaming)
        #expect(site.carrier == .tunnel)
        #expect(world.passkeys.registrations == 1)

        // Long enough for the snapshot to be written.
        await world.run(SiteModel.snapshotIntervalMs + 500, step: 250)
        site.persistNow()

        // A cold start paints the cache before any socket opens, and never
        // asks for a passkey to read.
        let again = world.app()
        again.launch()
        let cold = try #require(again.site)
        #expect(cold.carrier == .cache)
        #expect(cold.session.fields[Contract.FID.gridW] != nil)
        #expect(cold.srcState == .stale)
        #expect(cold.ageMs != nil)
        await world.run(500)
        #expect(cold.session.phase == .streaming)
        #expect(cold.carrier == .tunnel)
        #expect(world.passkeys.assertions.isEmpty)
    }

    @Test func aLinkToTheSameBoxIsALeftoverNotAnInvitation() async throws {
        let world = World()
        let app = world.app()
        let url = world.pairingURL
        let pair = PairModel(app: app)
        let task = Task { await pair.pair(url) }
        await world.run(500)
        await task.value
        app.offer(url)
        #expect(app.offeredLink == nil)
        let other = Enrollment(boxStaticPublic: Primitives.generateKeyPair().publicKey, pairingCode: randomBytes(16), lanHint: "", rendezvousSecret: randomBytes(32)).url()
        app.offer(other)
        #expect(app.offeredLink == other)
        #expect(PairModel(app: app).offeredFingerprint != nil)
        #expect(!PairModel(app: app).offersKnownBox)
        #expect(PairModel(app: app).chapter == .offer)
    }

    /// A home that no longer lets this phone in gets a new link from the
    /// same box: it is asked about, and not called a different box.
    @Test func aNewLinkFromABoxThatShutThisPhoneOutIsAskedAbout() async throws {
        let world = World()
        let app = world.app()
        let url = world.pairingURL
        let first = PairModel(app: app)
        let task = Task { await first.pair(url) }
        await world.run(500)
        await task.value
        app.recovering = true
        app.offer(url)
        #expect(app.offeredLink == url)
        let pair = PairModel(app: app)
        #expect(pair.offersKnownBox)
        #expect(pair.chapter == .offer)
        // Not now leaves the link, and the phone where it was.
        pair.declineOffer()
        #expect(app.offeredLink == nil)
        #expect(!pair.offersKnownBox)
        #expect(app.recovering)
    }

    /// Pair a home, from Settings: the same start as a phone with no home
    /// has, where Discover looks, and Back leads to the home that is open. A
    /// link to that very home is asked about there, not let go.
    @Test func pairingOneMoreHomeHasTheSameStartAndAWayBack() async throws {
        let world = World()
        let app = world.app()
        let url = world.pairingURL
        let first = PairModel(app: app)
        let task = Task { await first.pair(url) }
        await world.run(500)
        await task.value
        #expect(!app.needsPairing)

        app.pairingAnother = true
        #expect(app.needsPairing)
        let radio = ScriptedRadio()
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio))
        #expect(pair.noBoxYet)
        #expect(pair.chapter == .start)
        #expect(pair.back == .home)
        pair.lookNearby()
        #expect(pair.chapter == .looking)
        pair.lookEnded()
        pair.scan()
        #expect(pair.back == .start)
        pair.goBack()
        #expect(pair.back == .home)
        pair.goBack()
        #expect(!app.pairingAnother)
        #expect(!app.needsPairing)
        #expect(app.home != nil)

        app.offer(url)
        #expect(app.offeredLink == nil, "a leftover link over a home that works")
        app.pairingAnother = true
        app.offer(url)
        #expect(app.offeredLink == url)
    }

    /// The start's second way in: the camera, from there the typed code, and
    /// Back the same way out. Nothing typed for one try is held for the next.
    @Test func theCameraAndTheCodeLeadBackToTheStart() async throws {
        let app = World().app()
        let pair = PairModel(app: app)
        #expect(pair.back == nil)
        pair.scan()
        #expect(pair.stage == .scanning)
        #expect(pair.back == .start)
        pair.enterCode()
        #expect(pair.back == .scan)
        pair.code = "S2YE-9JGQ"
        pair.password = "secret"
        pair.goBack()
        #expect(pair.stage == .scanning)
        #expect(pair.password.isEmpty)
        pair.goBack()
        #expect(pair.stage == .intro)
        #expect(pair.back == nil)
        #expect(pair.chapter == .start)
    }

    /// Back while the box is asked about a code ends that ask: what it
    /// answers later changes nothing on the screen.
    @Test func backEndsACodeOnItsWay() async throws {
        let app = World().app()
        let pair = PairModel(app: app)
        pair.scan()
        pair.enterCode()
        pair.code = "S2YE-9JGQ"
        let gate = AsyncStream<Void>.makeStream()
        let local = LocalPairing { _ in
            for await _ in gate.stream { break }
            throw LocalPairingError.unreachable
        }
        let asking = Task { await pair.connectCode(using: local) }
        while !pair.codeBusy { await Task.yield() }
        pair.goBack()
        #expect(!pair.codeBusy)
        gate.continuation.yield()
        await asking.value
        #expect(pair.stage == .scanning)
        #expect(pair.message == nil)
    }

    /// A picture without a code says so where the other ways still are.
    @Test func aPictureWithoutACodeLeavesTheCameraOpen() {
        let pair = PairModel(app: World().app())
        pair.scan()
        pair.noCodeFound()
        #expect(pair.stage == .scanning)
        #expect(pair.message == NodeWords.text("There is no FTW pairing code in that picture. Try a closer screenshot of the QR."))
        pair.enterCode()
        #expect(pair.message == nil)
    }

    /// A whole link, or a code copied with its address, says where the box
    /// is; a code typed by hand does not.
    @Test func aLinkSaysWhereItsBoxIs() {
        let world = World()
        let pair = PairModel(app: world.app())
        for typed in [world.pairingURL, "  \(world.pairingURL)\n", "http://ftw.local:8080/#S2YE-9JGQ"] {
            pair.code = typed
            #expect(pair.codeHasAddress, "\(typed)")
        }
        for typed in ["", "S2YE-9JGQ", "s2ye 9jgq", "ftw.local:8080", "https://ftw.energy"] {
            pair.code = typed
            #expect(!pair.codeHasAddress, "\(typed)")
        }
    }

    /// The pairing scanner reads an assistant's consent QR as its link: the
    /// home this phone opens shows the offer, and nothing pairs. With no
    /// home it says to connect the box first.
    @Test func aConsentQRInThePairingScannerOpensTheOffer() async throws {
        let world = World()
        let link = "https://app.ftw.energy/a#r1.b2ZmZXI"
        let app = world.app()
        app.launch()
        let first = PairModel(app: app)
        await first.pair(link)
        #expect(first.stage == .intro)
        #expect(first.message == NodeWords.text("That is an assistant's QR code. Connect your box first, then scan it with the iPhone Camera."))
        #expect(app.accessLink == nil)
        #expect(world.passkeys.registrations == 0)

        let pairing = PairModel(app: app)
        let t = Task { await pairing.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        let siteId = try #require(app.site?.siteId)
        // Another home listed first: the one this phone opens still wins.
        let paired = try #require(app.sites.get(siteId))
        try app.sites.put(StoredSite(siteId: "other", label: "Cabin", boxStaticKey: Data(repeating: 1, count: 32), rendezvousSecret: nil, pairingCode: nil, lanHint: nil, addedAtMs: 0, lastSeenAtMs: 0))
        try app.sites.put(paired)
        #expect(app.sites.all().first?.siteId == "other")
        // Back on the scanner from the home, as "Scan a new pairing QR" is.
        app.recovering = true
        let again = PairModel(app: app)
        await again.pair(link)
        #expect(app.accessLink == OfferLink(link))
        #expect(!app.needsPairing)
        #expect(app.site?.siteId == siteId)
        #expect(world.passkeys.registrations == 1)
    }

    @Test func aConfigureWriteGoesThrough() async throws {
        let world = World()
        let app = world.app()
        let pair = PairModel(app: app)
        let t = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        let site = try #require(app.site)
        let task = Task { try await site.callBox(.put, "/api/loadpoints/garage/schedule", body: ["soc": .number(0.7), "time_of_day_min_utc": 300, "recurring": true, "days": 0, "surplus_unlock_bat_soc": 0]) }
        await world.run(300)
        _ = try await task.value
        #expect(world.box.house.schedule?.socFraction == 0.7)
    }

    /// Closing the passkey sheet at start is not a lost key: the screen says
    /// so and offers to try again, instead of sending the person to pair.
    @Test func aCancelledUnlockIsNotALostKey() async throws {
        let world = World()
        let app = world.app()
        let pair = PairModel(app: app)
        let t = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        // A device enrolled before the local copy existed asks once more.
        try? app.vault.removeCredential(Vault.localCredentialID)
        #expect(try app.vault.silentWrappingKey() == nil)
        world.passkeys.cancel = true
        let again = world.app()
        again.launch()
        await world.run(100)
        #expect(again.connectHelp == "Unlocking was cancelled. Try again to open your home.")
    }

    /// Every help text a connect can show has Swedish. Read from the
    /// source, so a new one cannot slip through.
    @Test func everyConnectHelpHasSwedish() throws {
        let pattern = #/AppWords\.text\("((?:[^"\\]|\\.)*)"\)/#
        var seen = 0
        for file in ["appleApp/FTWKit/Sources/FTWKit/State/AppModel.swift", "appleApp/FTWKit/Sources/FTWKit/Identity/Vault.swift"] {
            for match in try RepoFiles.read(file).matches(of: pattern) {
                let english = String(match.1).replacingOccurrences(of: "\\\"", with: "\"")
                seen += 1
                #expect(AppWords.sv[english] != nil, "no Swedish for \"\(english)\" in \(file)")
            }
        }
        #expect(seen >= 7)
        #expect(AppWords.sv[Vault.lockedHelp] != nil)
        AppWords.$language.withValue(.sv) {
            #expect(AppWords.text(Vault.lockedHelp).hasPrefix("Enheten kan inte längre"))
        }
    }

    @Test func noKeyIsSaidPlainlyAndNothingRetries() async throws {
        let world = World()
        let app = world.app()
        let pair = PairModel(app: app)
        let t = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        // The identity is gone while the home's row survives.
        app.vault.reset()
        let again = world.app()
        again.launch()
        await world.run(100)
        #expect(again.connectHelp == "This device has no key for that home.")
    }

    @Test func signingOutClearsTheKeyTheHomeAndTheCache() async throws {
        let world = World()
        let app = world.app()
        let pair = PairModel(app: app)
        let t = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        app.site?.persistNow()
        app.leave()
        #expect(app.home == nil)
        #expect(try app.vault.isEnrolled == false)
        #expect(app.sites.all().isEmpty)
        #expect(world.store.keys.isEmpty)
        // The widgets lose their records and are told.
        #expect(world.shared.siteIDs(PriceEntry.self).isEmpty)
        #expect(world.widgetWakes.count > 0)
    }

    /// iOS freezes a backgrounded app within seconds. The session closes
    /// first, freeing one of the relay's four streams, and a new one opens
    /// on return without a passkey.
    @Test func theBackgroundClosesTheSessionAndTheForegroundReopensIt() async throws {
        let world = World()
        let app = world.app()
        let pair = PairModel(app: app)
        let t = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        let site = try #require(app.site)
        #expect(site.session.phase == .streaming)

        app.setVisible(false)
        app.suspend()
        await world.run(100)
        #expect(!site.core.hasCarrier)
        #expect(world.cloud.current == nil)
        #expect(site.carrier == .none)
        // What was on screen stays, dated.
        #expect(site.session.fields[Contract.FID.gridW] != nil)
        #expect(!site.isLive)

        app.setVisible(true)
        await world.run(1_000)
        #expect(site.session.phase == .streaming)
        #expect(site.isLive || site.srcState == .live)
        #expect(world.cloud.dialled.count == 2)
        #expect(world.passkeys.assertions.isEmpty)
    }

    /// Coming back, iOS passes through inactive before active. The dial
    /// starts there, so the handshake runs beside the app switch, and a
    /// glance at Control Center keeps the session and its rate.
    @Test func theReturnDialsAtInactive() async throws {
        let world = World()
        let app = world.app()
        let pair = PairModel(app: app)
        let t = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        let site = try #require(app.site)

        // A glance from the front: nothing closes, nothing slows.
        app.glance()
        await world.run(100)
        #expect(site.documentVisible)
        #expect(site.core.hasCarrier)
        #expect(world.cloud.dialled.count == 1)

        app.setVisible(false)
        app.suspend()
        await world.run(100)
        #expect(!site.core.hasCarrier)

        // Inactive on the way back: the new carrier dials now.
        app.glance()
        await world.run(1_000)
        #expect(world.cloud.dialled.count == 2)
        #expect(site.session.phase == .streaming)
        #expect(site.documentVisible)
        app.setVisible(true)
        await world.run(100)
        #expect(world.cloud.dialled.count == 2)
    }

    /// Widgets read what the app leaves in the App Group, never the relay.
    @Test func widgetsGetThePricesAndTheCar() async throws {
        let world = World()
        let app = world.app()
        let pair = PairModel(app: app)
        let t = Task { await pair.pair(world.pairingURL) }
        await world.run(500)
        await t.value
        let home = try #require(app.home)
        let siteId = try #require(home.site.siteId)
        home.prices.activate()
        home.charging.activate()
        await world.run(6_000, step: 100)

        let reader = CacheReader(sources: [world.shared])
        #expect(reader.latestSiteID(PriceEntry.self) == siteId)
        let prices = try #require(reader.read(PriceEntry.self, siteId: siteId))
        #expect(prices.value.prices.currency == "SEK")
        #expect(!prices.value.prices.slots.isEmpty)
        // It arrived over the relay, and reads back as the cache.
        #expect(prices.record.carrier == .tunnel)
        #expect(prices.carrier == .cache)
        let car = try #require(reader.read(CarEntry.self, siteId: siteId)?.value.cars.first)
        #expect(car.loadpointID == "garage")
        #expect(car.socSource == world.box.house.carSocSource)
        #expect(car.socReadAtMs != nil)
        #expect(world.widgetWakes.count >= 2)

        // The same car five seconds later is not written again.
        let wakes = world.widgetWakes.count
        await world.run(6_000, step: 100)
        #expect(world.widgetWakes.count == wakes)
    }
}

@MainActor
final class Counter {
    var count = 0
}
