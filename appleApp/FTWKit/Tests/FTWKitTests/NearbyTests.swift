import Foundation
import FTWShared
import Testing
@testable import FTWKit

@Suite struct NearbyWireTests {
    /// Made outside this code, with X25519, HKDF-SHA256 and ChaCha20-Poly1305
    /// from Python's `cryptography`: phone key 01..20, box key 65..84, nonce
    /// c8..d3. A box written in another language must make the same bytes.
    static let phoneKey = Data(hex: "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20")
    static let request = Data(hex: "0107a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c")
    static let reply = Data(hex: "015714769d116bf76436ae74bc793d2c30ad1903c59ac5273805c7e2698b410c36c8c9cacbcccdcecfd0d1d2d39904803673f39cf481a7cbcc71ecac875006739835368079042a87ff62a6bd3d308165f553475903146a16e055e8f526b75e17a62bd9e6004e")
    static let link = "https://app.ftw.energy/p#v3.nearby-vector"

    @Test func opensTheVectorMadeOutsideThisCode() throws {
        let ask = try NearbyWire.Ask(rawKey: Self.phoneKey)
        #expect(ask.request == Self.request)
        #expect(try ask.open(Self.reply) == Self.link)
    }

    @Test func aReplyCrossesInPiecesAndOpensOnlyForItsAsk() throws {
        let ask = NearbyWire.Ask()
        let reply = try NearbyWire.answer(to: ask.request, link: EnrollmentTests.v3)
        var assembler = NearbyWire.Assembler()
        var whole: Data?
        // 20 bytes is what the oldest Bluetooth link carries at a time.
        for chunk in NearbyWire.chunks(reply, size: 20) {
            #expect(chunk.count <= 20)
            #expect(whole == nil)
            whole = try assembler.add(chunk)
        }
        #expect(try ask.open(#require(whole)) == EnrollmentTests.v3)
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.Ask().open(reply) }
    }

    @Test func aChangedReplyAndAStrangeRequestAreRefused() throws {
        let ask = try NearbyWire.Ask(rawKey: Self.phoneKey)
        var changed = Self.reply
        changed[changed.count - 1] ^= 1
        #expect(throws: NearbyWire.Fault.malformed) { try ask.open(changed) }
        #expect(throws: NearbyWire.Fault.malformed) { try ask.open(Data()) }
        #expect(throws: NearbyWire.Fault.malformed) { try ask.open(Data([1, 2, 3])) }
        #expect(throws: NearbyWire.Fault.refused("owned")) { try ask.open(NearbyWire.refusal("owned")) }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.answer(to: Data([2]) + Self.request.dropFirst(), link: "x") }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.answer(to: Data([1, 2, 3]), link: "x") }
    }

    @Test func anAssemblerRefusesMoreThanItWasPromised() throws {
        var assembler = NearbyWire.Assembler()
        #expect(try assembler.add(Data([0])) == nil)
        #expect(try assembler.add(Data([2, 7])) == nil)
        #expect(throws: NearbyWire.Fault.malformed) { try assembler.add(Data([8, 9])) }
        var empty = NearbyWire.Assembler()
        #expect(throws: NearbyWire.Fault.malformed) { try empty.add(Data([0, 0])) }
    }

    @Test func readsWhatABoxSaysOfItself() throws {
        let info = try NearbyWire.info(Data(#"{"v":1,"name":"FTW-7K2P","state":"new"}"#.utf8))
        #expect(info == NearbyWire.Info(name: "FTW-7K2P", state: "new"))
        #expect(info.isNew)
        #expect(!NearbyWire.Info(name: "FTW-7K2P", state: "owned").isNew)
        #expect(!NearbyWire.Info(v: 2, name: "FTW-7K2P", state: "new").isNew)
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.info(Data("{}".utf8)) }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.info(Data(#"{"v":1,"name":"","state":"new"}"#.utf8)) }
        // A box too old to say whether it is online is taken as online.
        #expect(info.isOnline)
        let offline = try NearbyWire.info(Data(#"{"v":1,"name":"FTW-7K2P","state":"new","online":false,"wifi":"password"}"#.utf8))
        #expect(!offline.isOnline)
        #expect(offline.wifi == "password")
    }

    /// The app and its Wi-Fi extension write to the service this file names.
    @Test func theNetworkGoesToTheSameService() {
        #expect(NearbyNetwork.service == NearbyWire.service)
    }
}

@Suite @MainActor struct NearbyFinderTests {
    static let box = NearbyBox(id: "radio-1", name: "FTW-7K2P")
    static let online = NearbyWire.Info(name: "FTW-7K2P", state: "new", online: true)
    static func offline(_ wifi: String? = nil) -> NearbyWire.Info {
        NearbyWire.Info(name: "FTW-7K2P", state: "new", online: false, wifi: wifi)
    }

    /// A finder that reads the box at once while it joins.
    private func finder(_ radio: ScriptedRadio) -> NearbyFinder {
        NearbyFinder(radio: radio, patience: Patience().wait, joinLook: {})
    }

    /// The box on show, found.
    private func found(_ radio: ScriptedRadio) async throws -> NearbyFinder {
        let finder = finder(radio)
        radio.send(.box(Self.box))
        finder.look()
        try await settle { finder.phase == .found(Self.box) }
        return finder
    }

    @Test func aBoxThatIsOnlineIsReadyToPair() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.online)
        let finder = try await found(radio)
        #expect(try await finder.ready())
        #expect(finder.phase == .found(Self.box))
    }

    @Test func aBoxWithNoWayOutAsksForANetworkAndTheIPhoneSharesIts() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline(), Self.offline(), Self.offline("joining"), Self.online)
        let finder = try await found(radio)
        #expect(try await finder.ready() == false)
        #expect(finder.phase == .network(Self.box))
        #expect(await finder.share())
        #expect(radio.sharesAsked == 1)
        #expect(finder.phase == .found(Self.box))
        #expect(finder.networkTrouble == nil)
    }

    @Test func anOldWordFromAnEarlierTryIsNotTakenForThisOne() async throws {
        let radio = ScriptedRadio()
        // The box still says the last try's password was wrong until the
        // network iOS shares arrives.
        radio.says(Self.offline("password"), Self.offline("password"), Self.offline("joining"), Self.offline("password"))
        let finder = try await found(radio)
        #expect(try await finder.ready() == false)
        #expect(await finder.share() == false)
        #expect(finder.networkTrouble == .password)
        #expect(finder.phase == .network(Self.box))
        // It took the word only after the box said it was joining.
        #expect(try await radio.info(Self.box).wifi == "password")
    }

    @Test func theScreenSaysJoiningFromTheTapWhileIOSStillAnswers() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline(), Self.offline("joining"), Self.online)
        radio.sharesAfter(.milliseconds(200))
        let finder = try await found(radio)
        _ = try await finder.ready()
        #expect(finder.phase == .network(Self.box))
        let sharing = Task { await finder.share() }
        // iOS has not answered yet, and the Share button is already gone.
        try await Task.sleep(for: .milliseconds(60))
        #expect(finder.phase == .joining(Self.box))
        #expect(await sharing.value)
        #expect(finder.phase == .found(Self.box))
    }

    @Test func aShareTheOwnerTurnsDownOrIOSCannotMakeLeavesTyping() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline())
        radio.shares(.declined, .unavailable)
        let finder = try await found(radio)
        _ = try await finder.ready()
        #expect(await finder.share() == false)
        #expect(finder.networkTrouble == .declined)
        #expect(finder.canShare)
        #expect(await finder.share() == false)
        #expect(finder.networkTrouble == .unavailable)
        #expect(!finder.canShare)
        #expect(finder.phase == .network(Self.box))
    }

    @Test func aTypedNetworkGoesToTheBoxAndAWrongPasswordSaysSo() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline(), Self.offline("joining"), Self.offline("password"))
        let finder = try await found(radio)
        _ = try await finder.ready()
        #expect(try await finder.give(name: "Orion", password: "a wrong one") == false)
        #expect(radio.networks == [try NearbyNetwork.bytes(name: "Orion", password: "a wrong one")])
        #expect(finder.networkTrouble == .password)
        #expect(finder.phase == .network(Self.box))
        // A password Wi-Fi could not have never leaves the phone.
        await #expect(throws: NearbyNetwork.Trouble.password) { try await finder.give(name: "Orion", password: "short") }
        #expect(radio.networks.count == 1)

        radio.says(Self.offline("joining"), Self.online)
        #expect(try await finder.give(name: "Orion", password: "correct horse"))
        #expect(finder.phase == .found(Self.box))
    }

    @Test func aBoxThatNeverComesOnlineIsSlow() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline(), Self.offline("joining"))
        let finder = try await found(radio)
        _ = try await finder.ready()
        #expect(await finder.share() == false)
        #expect(finder.networkTrouble == .slow)
        #expect(finder.phase == .network(Self.box))
    }

    @Test func iOSsCardLooksAsLongAsItIsUpAndNoBoxFoundComesWhenItCloses() async throws {
        let radio = ScriptedRadio()
        let patience = Patience()
        let finder = NearbyFinder(radio: radio, patience: patience.wait)
        finder.look()
        radio.send(.picking)
        try await settle { finder.phase == .looking }
        // The finder's own patience runs out behind the card: still looking.
        patience.runOut()
        try await Task.sleep(for: .milliseconds(50))
        #expect(finder.phase == .looking)
        // The card closes with no box chosen: no box found.
        radio.send(.dismissed)
        try await settle { finder.phase == .nothing }
        // A box chosen on a card opened again still shows.
        radio.send(.picking)
        try await settle { finder.phase == .looking }
        radio.send(.box(Self.box))
        try await settle { finder.phase == .found(Self.box) }
    }

    @Test func aBoxChosenOnTheCardIsBeingReachedUntilItShowsOrTimeRunsOut() async throws {
        let radio = ScriptedRadio()
        let patience = Patience()
        let finder = NearbyFinder(radio: radio, patience: patience.wait)
        finder.look()
        radio.send(.picking)
        radio.send(.chosen)
        try await settle { finder.reaching }
        #expect(finder.phase == .looking)
        radio.send(.box(Self.box))
        try await settle { finder.phase == .found(Self.box) }
        #expect(!finder.reaching)

        // One that never answers: after twice the patience, look again.
        let silent = ScriptedRadio()
        let second = Patience()
        let other = NearbyFinder(radio: silent, patience: second.wait)
        other.look()
        silent.send(.chosen)
        try await settle { other.reaching }
        second.runOut()
        try await Task.sleep(for: .milliseconds(50))
        #expect(other.reaching && other.phase == .looking)
        second.runOut()
        try await settle { other.phase == .nothing }
        #expect(!other.reaching)
    }

    @Test func aBoxTheCardCouldNotSetUpIsLostAndOneNeverChosenIsNot() async throws {
        let radio = ScriptedRadio()
        let finder = NearbyFinder(radio: radio, patience: Patience().wait)
        finder.look()
        radio.send(.picking)
        radio.send(.failed)
        try await settle { finder.phase == .nothing }
        #expect(finder.lost)
        // A card closed with no box chosen loses nothing.
        finder.lookAgain()
        #expect(!finder.lost)
        // The new look listens a moment after it is asked for.
        try await Task.sleep(for: .milliseconds(40))
        radio.send(.picking)
        radio.send(.dismissed)
        try await settle { finder.phase == .nothing }
        #expect(!finder.lost)
    }

    @Test func bluetoothComingOnDoesNotEndTheReachingAndALinkThatDropsIsReachedAgain() async throws {
        let radio = ScriptedRadio()
        let patience = Patience()
        let finder = NearbyFinder(radio: radio, patience: patience.wait)
        finder.look()
        radio.send(.picking)
        radio.send(.chosen)
        try await settle { finder.reaching }
        // Core Bluetooth says it is on a moment after the card closes.
        radio.send(.available)
        try await Task.sleep(for: .milliseconds(40))
        #expect(finder.reaching && finder.phase == .looking)
        radio.send(.box(Self.box))
        try await settle { finder.phase == .found(Self.box) }
        // The link drops: the box is reached again, not looked for.
        radio.send(.gone(Self.box.id))
        radio.send(.chosen)
        try await settle { finder.reaching }
        #expect(finder.phase == .looking)
        // It never comes back: after twice the patience it is lost.
        patience.runOut()
        patience.runOut()
        patience.runOut()
        try await settle { finder.phase == .nothing }
        #expect(finder.lost)
    }

    @Test func aSharedNetworkThatNeverReachesTheBoxSaysSo() async throws {
        // iOS said shared, but the box never starts to join: the network
        // went nowhere, and the owner can share again or type it.
        let radio = ScriptedRadio()
        radio.says(Self.offline())
        let finder = try await found(radio)
        _ = try await finder.ready()
        #expect(await finder.share() == false)
        #expect(finder.networkTrouble == .notReceived)
        #expect(finder.phase == .network(Self.box))
        #expect(radio.reads <= NearbyFinder.firstWordLooks + 1)
    }

    @Test func aCableIsWaitedForAndNoWiFiWordStopsIt() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline("password"), Self.offline("password"), Self.offline("password"), Self.online)
        let finder = try await found(radio)
        _ = try await finder.ready()
        #expect(await finder.cable())
        #expect(finder.phase == .found(Self.box))
        #expect(!finder.byCable)

        radio.says(Self.offline())
        _ = try await finder.ready()
        #expect(await finder.cable() == false)
        #expect(finder.networkTrouble == .noCable)
    }

    @Test func theOwnerStopsWaitingAndChoosesAgain() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline())
        let finder = NearbyFinder(radio: radio, patience: Patience().wait, joinLook: { try? await Task.sleep(for: .milliseconds(20)) })
        radio.send(.box(Self.box))
        finder.look()
        try await settle { finder.phase == .found(Self.box) }
        _ = try await finder.ready()
        let waiting = Task { await finder.cable() }
        try await settle { finder.phase == .joining(Self.box) }
        finder.stopWaiting()
        #expect(await waiting.value == false)
        #expect(finder.phase == .network(Self.box))
        #expect(finder.networkTrouble == nil)
    }

    /// The time ran out while nobody read the box, as after a while in the
    /// background: it is read once more before it is said to be slow.
    @Test func aBoxReadLateIsOnlineIfItSaysSoAndSlowOnlyIfNot() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline(), Self.online)
        let late = NearbyFinder(radio: radio, patience: Patience().wait, joinLook: {}, joinWait: .zero)
        radio.send(.box(Self.box))
        late.look()
        try await settle { late.phase == .found(Self.box) }
        _ = try await late.ready()
        #expect(await late.share())
        #expect(late.networkTrouble == nil)
        #expect(late.phase == .found(Self.box))

        let other = ScriptedRadio()
        other.says(Self.offline(), Self.offline("joining"))
        let slow = NearbyFinder(radio: other, patience: Patience().wait, joinLook: {}, joinWait: .zero)
        other.send(.box(Self.box))
        slow.look()
        try await settle { slow.phase == .found(Self.box) }
        _ = try await slow.ready()
        #expect(await slow.share() == false)
        #expect(slow.networkTrouble == .slow)
        #expect(other.reads == 2)
    }

    /// The owner stopped waiting while the box joined a network. The box
    /// goes on with it and takes no other meanwhile, so the next network
    /// waits until the box has said how the last one went.
    @Test func aBoxStillJoiningTheLastNetworkGetsTheNextWhenThatEnds() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline())
        let look = Patience()
        let finder = NearbyFinder(radio: radio, patience: Patience().wait, joinLook: look.wait)
        radio.send(.box(Self.box))
        finder.look()
        try await settle { finder.phase == .found(Self.box) }
        _ = try await finder.ready()
        let first = Task { try await finder.give(name: "Guest", password: "a wrong one") }
        try await settle { finder.phase == .joining(Self.box) && radio.networks.count == 1 }
        finder.stopWaiting()
        look.runOut()
        #expect(try await first.value == false)
        #expect(finder.phase == .network(Self.box))
        look.reset()

        // Still joining Guest twice, then refused there; then Orion, joined.
        radio.says(Self.offline("joining"), Self.offline("joining"), Self.offline("password"),
                   Self.offline("joining"), Self.online)
        let second = Task { try await finder.give(name: "Orion", password: "correct horse") }
        for _ in 0..<400 where radio.networks.count < 2 {
            look.runOut()
            try await Task.sleep(for: .milliseconds(3))
        }
        // The box was read to the end of the last join before it got the next.
        #expect(radio.readsWhenGiven == [1, 4])
        for _ in 0..<400 where finder.phase == .joining(Self.box) {
            look.runOut()
            try await Task.sleep(for: .milliseconds(3))
        }
        #expect(try await second.value)
        #expect(finder.networkTrouble == nil)
        #expect(radio.networks.count == 2)
    }

    /// The join the owner stopped waiting for got the box online after
    /// all: the next share has nothing to ask iOS for.
    @Test func aJoinTheOwnerStoppedWaitingForThatWorkedNeedsNoShare() async throws {
        let radio = ScriptedRadio()
        radio.says(Self.offline())
        let look = Patience()
        let finder = NearbyFinder(radio: radio, patience: Patience().wait, joinLook: look.wait)
        radio.send(.box(Self.box))
        finder.look()
        try await settle { finder.phase == .found(Self.box) }
        _ = try await finder.ready()
        let first = Task { try await finder.give(name: "Orion", password: "correct horse") }
        try await settle { finder.phase == .joining(Self.box) && radio.networks.count == 1 }
        finder.stopWaiting()
        look.runOut()
        #expect(try await first.value == false)
        look.reset()

        radio.says(NearbyWire.Info(name: "FTW-7K2P", state: "new", online: true, wifi: "joined"))
        #expect(await finder.share())
        #expect(radio.sharesAsked == 0)
        #expect(finder.phase == .found(Self.box))
    }

    /// A box that is online on a network that leads nowhere gets another.
    /// Being online says nothing of the new one until the box has said it
    /// is joining it.
    @Test func aBoxOnlineOnANetworkThatLeadsNowhereGetsAnother() async throws {
        let onOld = NearbyWire.Info(name: "FTW-7K2P", state: "new", online: true, wifi: "joined")
        let switching = NearbyWire.Info(name: "FTW-7K2P", state: "new", online: true, wifi: "joining")
        let radio = ScriptedRadio()
        let finder = try await found(radio)
        #expect(try await finder.ready())
        finder.needNetwork()
        #expect(finder.phase == .network(Self.box))

        // Typed: the box says joining from the write on.
        radio.says(switching, switching, onOld)
        let before = radio.reads
        #expect(try await finder.give(name: "Orion", password: "correct horse"))
        #expect(radio.reads == before + 3)
        #expect(finder.phase == .found(Self.box))

        // Shared: iOS hands the network over a moment later, and the box
        // is on the old one until then.
        finder.needNetwork()
        radio.says(onOld, onOld, switching, onOld)
        let then = radio.reads
        #expect(await finder.share())
        #expect(radio.reads == then + 4)
    }

    /// The owner stopped waiting for the box's link. The ask on its way
    /// ends by itself, the next one is sent only then, and the first one's
    /// end does not take the screen back from the second.
    @Test func anAskTheOwnerStoppedWaitingForEndsBeforeTheNextIsSent() async throws {
        let radio = ScriptedRadio(link: EnrollmentTests.v3)
        radio.asksAfter(.milliseconds(120))
        let finder = try await found(radio)
        let first = Task { try await finder.link() }
        try await settle { finder.phase == .connecting(Self.box) && radio.asked.count == 1 }
        finder.letGo()
        #expect(finder.phase == .found(Self.box))
        let second = Task { try await finder.link() }
        try await settle { finder.phase == .connecting(Self.box) }
        _ = try? await first.value
        // The first has ended; the second is the one on show.
        #expect(finder.phase == .connecting(Self.box))
        #expect(try await second.value == EnrollmentTests.v3)
        #expect(radio.asked.count == 2)
        #expect(!radio.asksCrossed)
        #expect(finder.phase == .found(Self.box))
    }

    @Test func aTypedNetworkIsMadeFitForTheBox() throws {
        #expect(NearbyNetwork.tidied("  Orion \n") == "Orion")
        // 32 bytes is all Wi-Fi has room for, cut between characters.
        #expect(NearbyNetwork.clipped(String(repeating: "a", count: 40)).utf8.count == 32)
        #expect(NearbyNetwork.clipped(String(repeating: "å", count: 20)) == String(repeating: "å", count: 16))
        #expect(NearbyNetwork.clipped("Orion") == "Orion")
        // iOS's dash and curly quotes, back as they were typed.
        #expect(NearbyNetwork.plain("it\u{2019}s\u{2014}\u{201C}ok\u{201D}") == "it's--\"ok\"")
        #expect(NearbyNetwork.plain("correct horse") == "correct horse")
        #expect(NearbyNetwork.isPlain("correct horse!"))
        #expect(!NearbyNetwork.isPlain("lösenord123"))
        #expect(!NearbyNetwork.isPlain("pass😀word"))
        // The other apostrophe, either way; none without one.
        #expect(NearbyNetwork.otherSpelling("Anna's") == "Anna\u{2019}s")
        #expect(NearbyNetwork.otherSpelling("Anna\u{2019}s") == "Anna's")
        #expect(NearbyNetwork.otherSpelling("Orion") == nil)
        // A network that does not say its name carries the flag for it.
        #expect(try NearbyNetwork.bytes(name: "Orion", password: "", hidden: true)[1] == 1)
        // An open network has no password, and none is sent.
        #expect(try NearbyNetwork.bytes(name: "Orion", password: "") == Data([1, 0, 5]) + Data("Orion".utf8))
    }

    @Test func aBoxWithAnOwnerIsNotReady() async throws {
        let radio = ScriptedRadio()
        radio.says(NearbyWire.Info(name: "FTW-7K2P", state: "owned", online: true))
        let finder = try await found(radio)
        await #expect(throws: NearbyTrouble.owned) { try await finder.ready() }
    }

    @Test func aClosedCardIsNoBoxFound() async throws {
        let radio = ScriptedRadio()
        let finder = finder(radio)
        finder.look()
        radio.send(.dismissed)
        try await settle { finder.phase == .nothing }
    }

    @Test func showsTheFirstBoxAndHandsItsLinkOn() async throws {
        let radio = ScriptedRadio(link: EnrollmentTests.v3)
        let finder = NearbyFinder(radio: radio)
        #expect(finder.phase == .off)
        finder.look()
        #expect(finder.phase == .looking)
        radio.send(.box(Self.box))
        radio.send(.box(NearbyBox(id: "radio-2", name: "FTW-OTHER")))
        try await settle { finder.phase == .found(Self.box) }
        #expect(try await finder.link() == EnrollmentTests.v3)
        // Still on show: a cancelled Face ID asks the same box again.
        #expect(finder.phase == .found(Self.box))
        #expect(radio.asked == ["radio-1"])
    }

    @Test func aBoxThatLeavesIsTakenOffShow() async throws {
        let radio = ScriptedRadio(link: EnrollmentTests.v3)
        let finder = NearbyFinder(radio: radio)
        finder.look()
        radio.send(.box(Self.box))
        try await settle { finder.phase == .found(Self.box) }
        radio.send(.gone("radio-1"))
        try await settle { finder.phase == .looking }
        radio.send(.unavailable(.off))
        try await settle { finder.trouble == .off }
        finder.stop()
        #expect(finder.phase == .off)
        #expect(finder.trouble == nil)
    }

    @Test func saysWhyABoxGaveNoLink() async throws {
        for (reply, trouble) in [(NearbyWire.refusal("owned"), NearbyTrouble.owned), (NearbyWire.refusal("offline"), .offline),
                                (NearbyWire.refusal("busy"), .failed), (Data([9, 9]), .failed)] {
            let radio = ScriptedRadio(reply: reply)
            let finder = NearbyFinder(radio: radio)
            finder.look()
            radio.send(.box(Self.box))
            try await settle { finder.phase == .found(Self.box) }
            await #expect(throws: trouble) { try await finder.link() }
            #expect(finder.phase == .found(Self.box))
        }
        let silent = ScriptedRadio(failure: .unreachable)
        let finder = NearbyFinder(radio: silent)
        finder.look()
        silent.send(.box(Self.box))
        try await settle { finder.phase == .found(Self.box) }
        await #expect(throws: NearbyTrouble.unreachable) { try await finder.link() }
    }

    @Test func withoutARadioItNeverLooks() async {
        let finder = NearbyFinder(radio: nil)
        finder.look()
        #expect(finder.phase == .off)
        finder.lookAgain()
        #expect(finder.phase == .off)
        await #expect(throws: NearbyTrouble.unreachable) { try await finder.link() }
    }

    @Test func aLookThatSeesNoBoxSaysSoAndTheOwnerLooksAgain() async throws {
        let radio = ScriptedRadio(link: EnrollmentTests.v3)
        let patience = Patience()
        let finder = NearbyFinder(radio: radio, patience: patience.wait)
        finder.look()
        #expect(finder.phase == .looking)
        patience.runOut()
        try await settle { finder.phase == .nothing }
        #expect(finder.box == nil)

        // Another look starts the radio over, and its box comes on show.
        finder.lookAgain()
        #expect(finder.phase == .looking)
        try await settle { radio.looks == 2 }
        radio.send(.box(Self.box))
        try await settle { finder.phase == .found(Self.box) }
        // A box on show stays on show, however long it has been.
        patience.runOut()
        try await Task.sleep(for: .milliseconds(30))
        #expect(finder.phase == .found(Self.box))
    }

    @Test func aBoxThatTurnsUpLateStillComesOnShow() async throws {
        let radio = ScriptedRadio(link: EnrollmentTests.v3)
        let patience = Patience()
        let finder = NearbyFinder(radio: radio, patience: patience.wait)
        finder.look()
        patience.runOut()
        try await settle { finder.phase == .nothing }
        // Nobody asked again: the radio was listening all along.
        radio.send(.box(Self.box))
        try await settle { finder.phase == .found(Self.box) }
        #expect(radio.looks == 1)
        // It leaves, and the look that follows runs out as the first did.
        radio.send(.gone("radio-1"))
        try await settle { finder.phase == .looking }
        patience.runOut()
        try await settle { finder.phase == .nothing }
    }

    @Test func bluetoothThatCannotLookIsNotABoxNotFound() async throws {
        let radio = ScriptedRadio(link: EnrollmentTests.v3)
        let patience = Patience()
        let finder = NearbyFinder(radio: radio, patience: patience.wait)
        finder.look()
        radio.send(.unavailable(.off))
        try await settle { finder.trouble == .off }
        patience.runOut()
        try await Task.sleep(for: .milliseconds(30))
        #expect(finder.phase == .looking)
        #expect(finder.trouble == .off)

        // Switched back on: the sentence goes and the look starts over.
        patience.reset()
        radio.send(.available)
        try await settle { finder.trouble == nil }
        #expect(finder.phase == .looking)
        patience.runOut()
        try await settle { finder.phase == .nothing }
    }

    /// The finder reads the radio on its own task; give it a moment.
    private func settle(_ done: @MainActor () -> Bool) async throws {
        for _ in 0..<200 where !done() { try await Task.sleep(for: .milliseconds(5)) }
        #expect(done())
    }
}

/// A radio that says what a test tells it to and answers as a box would.
final class ScriptedRadio: NearbyRadio, @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: AsyncStream<NearbySighting>.Continuation?
    private var waiting: [NearbySighting] = []
    private var askedIDs: [String] = []
    private var looked = 0
    private let link: String?
    private let reply: Data?
    private let failure: NearbyTrouble?
    /// What the box says of itself, read after read: the last one stays.
    /// None said: new and online.
    private var infos: [NearbyWire.Info] = []
    private var given: [Data] = []
    private var shares: [WifiShare] = []
    private var shared = 0
    private var read = 0
    private var queued: [Data] = []
    private var shareWait: Duration?
    private var askWait: Duration?
    private var asking = 0
    private var crossed = false
    private var readsThen: [Int] = []

    init(link: String? = nil, reply: Data? = nil, failure: NearbyTrouble? = nil) {
        self.link = link
        self.reply = reply
        self.failure = failure
    }

    /// The box answers these asks first, one an ask, then as it was made to.
    func answers(_ replies: Data...) { lock.withLock { queued = replies } }
    /// The box says these, one a read.
    func says(_ infos: NearbyWire.Info...) { lock.withLock { self.infos = infos } }
    /// iOS takes this long to answer a share, as it does after the owner's yes.
    func sharesAfter(_ wait: Duration) { lock.withLock { shareWait = wait } }
    /// iOS answers these, one a share.
    func shares(_ answers: WifiShare...) { lock.withLock { shares = answers } }
    /// The box takes this long to answer an ask.
    func asksAfter(_ wait: Duration) { lock.withLock { askWait = wait } }
    /// Two asks were on their way to the box at once, which it refuses.
    var asksCrossed: Bool { lock.withLock { crossed } }
    /// How many times the box had been read when it was given each network.
    var readsWhenGiven: [Int] { lock.withLock { readsThen } }
    var networks: [Data] { lock.withLock { given } }
    var sharesAsked: Int { lock.withLock { shared } }
    var reads: Int { lock.withLock { read } }

    /// A box told nothing says it is new and online.
    func info(_ box: NearbyBox) async throws -> NearbyWire.Info {
        lock.withLock {
            read += 1
            guard let first = infos.first else { return NearbyWire.Info(name: box.name, state: "new", online: true) }
            if infos.count > 1 { infos.removeFirst() }
            return first
        }
    }

    func give(_ box: NearbyBox, network: Data) async throws {
        lock.withLock {
            given.append(network)
            readsThen.append(read)
        }
    }

    func shareWifi(_ box: NearbyBox) async -> WifiShare {
        if let wait = lock.withLock({ shareWait }) { try? await Task.sleep(for: wait) }
        return lock.withLock {
            shared += 1
            return shares.isEmpty ? .shared : shares.removeFirst()
        }
    }

    var asked: [String] { lock.withLock { askedIDs } }
    /// How many times the radio was asked to look.
    var looks: Int { lock.withLock { looked } }

    func send(_ sighting: NearbySighting) {
        lock.withLock {
            if let continuation { continuation.yield(sighting) } else { waiting.append(sighting) }
        }
    }

    func sightings() -> AsyncStream<NearbySighting> {
        AsyncStream { continuation in
            lock.withLock {
                looked += 1
                waiting.forEach { continuation.yield($0) }
                waiting = []
                self.continuation = continuation
            }
        }
    }

    func ask(_ box: NearbyBox, request: Data) async throws -> Data {
        let wait = lock.withLock {
            askedIDs.append(box.id)
            asking += 1
            if asking > 1 { crossed = true }
            return askWait
        }
        defer { lock.withLock { asking -= 1 } }
        if let wait { try? await Task.sleep(for: wait) }
        if let next = lock.withLock({ queued.isEmpty ? nil : queued.removeFirst() }) { return next }
        if let failure { throw failure }
        if let reply { return reply }
        return try NearbyWire.answer(to: request, link: link ?? "")
    }
}

/// A finder's patience, which a test ends by hand: each `runOut` lets one
/// look that is waiting, or the next one to wait, see that it found nothing.
final class Patience: @unchecked Sendable {
    private let lock = NSLock()
    private var spent = 0

    var wait: @Sendable () async -> Void {
        { [self] in
            while !Task.isCancelled {
                let out = lock.withLock {
                    guard spent > 0 else { return false }
                    spent -= 1
                    return true
                }
                if out { return }
                try? await Task.sleep(for: .milliseconds(2))
            }
        }
    }

    func runOut() { lock.withLock { spent += 1 } }
    /// Forgets a `runOut` no look took.
    func reset() { lock.withLock { spent = 0 } }
}

private extension Data {
    init(hex: String) {
        var bytes = [UInt8]()
        var rest = Substring(hex)
        while rest.count >= 2 {
            bytes.append(UInt8(rest.prefix(2), radix: 16) ?? 0)
            rest = rest.dropFirst(2)
        }
        self.init(bytes)
    }
}
