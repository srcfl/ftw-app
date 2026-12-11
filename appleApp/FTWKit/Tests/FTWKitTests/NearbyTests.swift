import Foundation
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
    }
}

@Suite @MainActor struct NearbyFinderTests {
    static let box = NearbyBox(id: "radio-1", name: "FTW-7K2P")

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
        for (reply, trouble) in [(NearbyWire.refusal("owned"), NearbyTrouble.owned), (NearbyWire.refusal("busy"), .failed), (Data([9, 9]), .failed)] {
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

    init(link: String? = nil, reply: Data? = nil, failure: NearbyTrouble? = nil) {
        self.link = link
        self.reply = reply
        self.failure = failure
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
        lock.withLock { askedIDs.append(box.id) }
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
