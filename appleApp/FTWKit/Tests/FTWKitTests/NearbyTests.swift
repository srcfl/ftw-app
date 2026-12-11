import CryptoKit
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

    /// The reset's vector, made the same way: the phone's key 01..20, the
    /// box's 65..84, the box's number a0..af. The box's own tests check the
    /// same request against the same keys.
    static let boxPublic = Data(hex: "5714769d116bf76436ae74bc793d2c30ad1903c59ac5273805c7e2698b410c36")
    static let nonce = Data(hex: "a0a1a2a3a4a5a6a7a8a9aaabacadaeaf")
    static let resetRequest = Data(hex: "010207a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c66207b268af94686ce876c621d4bf5af8b983280ff9f552f0854bcef2037309a")

    @Test func aResetsProofIsTheVectorMadeOutsideThisCode() throws {
        #expect(NearbyWire.challengeAsk == Data([1, 1]))
        #expect(try NearbyWire.nonce(in: Data([1]) + Self.nonce) == Self.nonce)
        let ask = try NearbyWire.resetAsk(deviceKey: Self.phoneKey, boxKey: Self.boxPublic, nonce: Self.nonce)
        #expect(ask == Self.resetRequest)
        // Another number makes another proof: one heard is no use later.
        var other = Self.nonce
        other[0] ^= 1
        #expect(try NearbyWire.resetAsk(deviceKey: Self.phoneKey, boxKey: Self.boxPublic, nonce: other) != ask)
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.resetAsk(deviceKey: Self.phoneKey, boxKey: Self.boxPublic, nonce: Data([1, 2, 3])) }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.resetAsk(deviceKey: Self.phoneKey, boxKey: Data([9]), nonce: Self.nonce) }
    }

    /// The name the phone looks for is the name the box says: the box's
    /// tests name the same key the same way (FTW-AE216C for 01..20).
    @Test func namesABoxAsTheBoxNamesItself() {
        #expect(BoxReset.name(ofBox: Bytes(1...32)) == "FTW-AE216C")
    }

    @Test func readsTheBoxsRepliesToAReset() throws {
        try NearbyWire.resetDone(Data([1]))
        #expect(throws: NearbyWire.Fault.refused("denied")) { try NearbyWire.resetDone(NearbyWire.refusal("denied")) }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.resetDone(Data()) }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.resetDone(Data([1, 0])) }
        #expect(throws: NearbyWire.Fault.refused("busy")) { try NearbyWire.nonce(in: NearbyWire.refusal("busy")) }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.nonce(in: Data([1, 2, 3])) }
        #expect(throws: NearbyWire.Fault.malformed) { try NearbyWire.nonce(in: Data()) }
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

@Suite @MainActor struct BoxResetTests {
    static let patience: Duration = .milliseconds(60)

    @Test func anOwnersPhoneResetsTheBoxBesideIt() async throws {
        let phone = Primitives.generateKeyPair()
        let box = ResetBox(owners: [phone.publicKey])
        // Another box in range is not the one: its name is not this box's.
        box.others = [NearbyBox(id: "radio-9", name: "FTW-OTHER1")]
        try await BoxReset.send(radio: box, boxName: box.name, deviceKey: phone.secretKey, boxKey: box.key.publicKey)
        #expect(box.resets == 1)
        #expect(box.asked == ["radio-1", "radio-1"])
        // The link to the box is let go once it has answered.
        #expect(box.closed)
    }

    @Test func aPhoneThatIsNoOwnersIsDenied() async throws {
        let box = ResetBox(owners: [Primitives.generateKeyPair().publicKey])
        let stranger = Primitives.generateKeyPair()
        await #expect(throws: BoxResetTrouble.denied) {
            try await BoxReset.send(radio: box, boxName: box.name, deviceKey: stranger.secretKey, boxKey: box.key.publicKey)
        }
        #expect(box.resets == 0)
        // The key of another box makes no proof for this one.
        let owner = Primitives.generateKeyPair()
        let owned = ResetBox(owners: [owner.publicKey])
        await #expect(throws: BoxResetTrouble.denied) {
            try await BoxReset.send(radio: owned, boxName: owned.name, deviceKey: owner.secretKey, boxKey: Primitives.generateKeyPair().publicKey)
        }
        #expect(owned.resets == 0)
    }

    @Test func saysWhyTheBoxWasNotReset() async throws {
        let phone = Primitives.generateKeyPair()
        // Not beside the phone: nothing of that name turns up.
        let away = ResetBox(owners: [phone.publicKey])
        away.absent = true
        await #expect(throws: BoxResetTrouble.radio(.unreachable)) {
            try await BoxReset.send(radio: away, boxName: away.name, deviceKey: phone.secretKey, boxKey: away.key.publicKey, patience: Self.patience)
        }
        #expect(away.asked.isEmpty)
        // Bluetooth is off.
        let off = ResetBox(owners: [phone.publicKey])
        off.trouble = .off
        await #expect(throws: BoxResetTrouble.radio(.off)) {
            try await BoxReset.send(radio: off, boxName: off.name, deviceKey: phone.secretKey, boxKey: off.key.publicKey, patience: Self.patience)
        }
        // The box cannot reset itself, or goes quiet halfway.
        let stuck = ResetBox(owners: [phone.publicKey])
        stuck.refusal = "failed"
        await #expect(throws: BoxResetTrouble.failed) {
            try await BoxReset.send(radio: stuck, boxName: stuck.name, deviceKey: phone.secretKey, boxKey: stuck.key.publicKey)
        }
        let silent = ResetBox(owners: [phone.publicKey])
        silent.failure = .unreachable
        await #expect(throws: BoxResetTrouble.radio(.unreachable)) {
            try await BoxReset.send(radio: silent, boxName: silent.name, deviceKey: phone.secretKey, boxKey: silent.key.publicKey)
        }
        for trouble in [BoxResetTrouble.noBox, .noKey, .radio(.off), .radio(.notAllowed), .radio(.unreachable), .denied, .failed] {
            #expect(!trouble.help.isEmpty)
        }
    }

    /// The whole of it in the app: a paired phone confirms with Face ID,
    /// resets its box and forgets the home, so pairing is what shows next.
    @Test func theAppResetsItsBoxAndForgetsTheHome() async throws {
        let world = OneDoorShellTests.World()
        world.simulated.moreCaps = [Contract.capCloudTun]
        let app = world.app()
        let pairing = Task { await PairModel(app: app).pair(world.qr(home: OneDoorShellTests.World.home)) }
        await world.run(500)
        await pairing.value
        #expect(app.home != nil)
        let device = try #require(try app.vault.devicePublic)
        let tunnel = try #require(world.tunnelBox)
        #expect(app.boxNearbyName == BoxReset.name(ofBox: world.boxKey))

        // Face ID declined: nothing is sent and the home stays.
        let box = ResetBox(key: tunnel.staticKey, owners: [device])
        world.passkeys.cancel = true
        await #expect(throws: BoxResetTrouble.self) { try await app.factoryResetBox(radio: { _ in box }) }
        #expect(box.asked.isEmpty)
        #expect(app.home != nil)
        world.passkeys.cancel = false

        // A box that does not know this phone: the home stays too.
        let strange = ResetBox(key: tunnel.staticKey, owners: [])
        await #expect(throws: BoxResetTrouble.denied) { try await app.factoryResetBox(radio: { _ in strange }) }
        #expect(app.home != nil)

        var named: [String] = []
        try await app.factoryResetBox(radio: { name in
            named.append(name)
            return box
        })
        #expect(named == [box.name])
        #expect(box.resets == 1)
        #expect(app.home == nil)
        #expect(app.needsPairing)
        #expect(app.sites.all().isEmpty)
        #expect(try app.vault.isEnrolled == false)
        #expect(app.boxNearbyName == nil)
        // With no home there is no box to reset.
        await #expect(throws: BoxResetTrouble.noBox) { try await app.factoryResetBox(radio: { _ in box }) }
    }
}

/// A box as the reset sees it: it comes on show by its name, gives a number
/// and checks the proof as the real box does, with its own key.
final class ResetBox: NearbyRadio, @unchecked Sendable {
    let key: Primitives.KeyPair
    let name: String
    private let lock = NSLock()
    private var owners: [Bytes]
    private var nonce: Data?
    private var askedIDs: [String] = []
    private var done = 0
    private var ended = false
    /// Boxes that come on show before this one.
    var others: [NearbyBox] = []
    /// The box is not beside the phone.
    var absent = false
    var trouble: NearbyTrouble?
    /// The box's no to a reset it would otherwise do.
    var refusal: String?
    /// The link drops at the first ask.
    var failure: NearbyTrouble?

    init(key: Primitives.KeyPair = Primitives.generateKeyPair(), owners: [Bytes]) {
        self.key = key
        self.owners = owners
        name = BoxReset.name(ofBox: key.publicKey)
    }

    var resets: Int { lock.withLock { done } }
    var asked: [String] { lock.withLock { askedIDs } }
    var closed: Bool { lock.withLock { ended } }

    func sightings() -> AsyncStream<NearbySighting> {
        AsyncStream { continuation in
            continuation.onTermination = { [weak self] _ in self?.lock.withLock { self?.ended = true } }
            if let trouble { continuation.yield(.unavailable(trouble)) }
            others.forEach { continuation.yield(.box($0)) }
            if !absent { continuation.yield(.box(NearbyBox(id: "radio-1", name: name))) }
        }
    }

    func ask(_ box: NearbyBox, request: Data) async throws -> Data {
        lock.withLock { askedIDs.append(box.id) }
        if let failure { throw failure }
        if request == NearbyWire.challengeAsk {
            let fresh = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
            lock.withLock { nonce = fresh }
            return Data([NearbyWire.version]) + fresh
        }
        // The number is spent by the first reset that names it.
        let number = lock.withLock {
            let n = nonce
            nonce = nil
            return n
        }
        guard request.count == 66, request.prefix(2) == Data([NearbyWire.version, 2]), let number else {
            return NearbyWire.refusal("failed")
        }
        let phoneKey = Data(request.dropFirst(2).prefix(32))
        let tag = Data(request.suffix(32))
        guard lock.withLock({ owners.contains(Bytes(phoneKey)) }), try Self.tag(box: key, phoneKey: phoneKey, nonce: number) == tag else {
            return NearbyWire.refusal("denied")
        }
        if let refusal { return NearbyWire.refusal(refusal) }
        lock.withLock { done += 1 }
        return Data([NearbyWire.version])
    }

    /// The box's side of the proof: the same secret from its own key.
    static func tag(box: Primitives.KeyPair, phoneKey: Data, nonce: Data) throws -> Data {
        let mine = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: Data(box.secretKey))
        let phone = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: phoneKey)
        let secret = try mine.sharedSecretFromKeyAgreement(with: phone)
            .hkdfDerivedSymmetricKey(using: SHA256.self, salt: nonce, sharedInfo: Data("ftw.nearby.reset.v1".utf8), outputByteCount: 32)
        return Data(HMAC<SHA256>.authenticationCode(for: phoneKey + Data(box.publicKey), using: secret))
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
