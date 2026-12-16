import Foundation
import Testing
@testable import FTWKit

/// A store that holds its values but can stop answering and stop keeping,
/// as the Keychain does before the first unlock or when an item will not
/// open. While `unreadable`, or for a key in `unreadableKeys`, `get` gives
/// nil and `read` throws, yet a write still lands, as one under a fresh item
/// would. A key `refuses` names is never kept: `write` throws, and `put`
/// drops it without a word.
@MainActor
final class FlakyStore: SecureStore {
    private let held = MemoryStore()
    var unreadable = false
    var unreadableKeys: Set<String> = []
    var refuses: (String) -> Bool = { _ in false }
    private(set) var writes: [String] = []

    private func answers(_ key: String) -> Bool { !unreadable && !unreadableKeys.contains(key) }

    func get(_ key: String) -> Bytes? { answers(key) ? held.get(key) : nil }

    func read(_ key: String) throws -> Bytes? {
        if !answers(key) { throw SecureStoreUnavailable(status: -25308) }
        return held.get(key)
    }

    func put(_ key: String, _ value: Bytes) {
        writes.append(key)
        if !refuses(key) { held.put(key, value) }
    }

    func write(_ key: String, _ value: Bytes) throws {
        writes.append(key)
        if refuses(key) { throw SecureStoreUnavailable(status: -34018) }
        held.put(key, value)
    }

    func remove(_ key: String) { held.remove(key) }
}

/// A store that cannot answer, or did not keep a write, never passes for an
/// empty vault or a stored key.
@MainActor
@Suite struct StoreFailureTests {
    /// The device key a box trusts is never written over because a read failed.
    @Test func anUnreadableStoreNeverReadsAsAnEmptyVault() async throws {
        let store = FlakyStore()
        let vault = Vault(store: store)
        let local = try vault.localWrappingKey()
        let trusted = try vault.deviceKey(local).publicKey
        store.unreadable = true
        #expect(throws: SecureStoreUnavailable.self) { try vault.isEnrolled }
        #expect(throws: SecureStoreUnavailable.self) { try vault.deviceKey(local) }
        #expect(throws: SecureStoreUnavailable.self) { try vault.userHandle() }
        await #expect(throws: SecureStoreUnavailable.self) {
            try await Pairing(vault: vault, sites: SiteList(store: store), passkeys: nil).pair(scanned: EnrollmentTests.v3)
        }
        store.unreadable = false
        #expect(try vault.deviceKey(local).publicKey == trusted)
        #expect(SiteList(store: store).all().isEmpty)
    }

    /// A record that is there but does not read is not absence: it stays
    /// until the phone is removed, and pairing stops before any prompt.
    @Test func aRecordThatDoesNotReadIsNotReplaced() async throws {
        let store = FlakyStore()
        let vault = Vault(store: store)
        let local = try vault.localWrappingKey()
        let broken = Array(#"{"publicKey":7}"#.utf8)
        store.put(Vault.vaultKey, broken)
        #expect(Self.code { try vault.deviceKey(local) } == "E_VAULT_UNREADABLE")
        #expect(Self.code { try vault.isEnrolled } == "E_VAULT_UNREADABLE")
        let passkeys = FakePasskeys()
        await #expect(throws: Vault.VaultError.self) {
            try await Pairing(vault: vault, sites: SiteList(store: store), passkeys: passkeys).pair(scanned: EnrollmentTests.v3)
        }
        #expect(passkeys.registrations == 0 && passkeys.assertions.isEmpty)
        #expect(store.get(Vault.vaultKey) == broken)

        vault.reset()
        #expect(try vault.isEnrolled == false)
        _ = try vault.deviceKey(vault.localWrappingKey())
        #expect(try vault.isEnrolled)
    }

    /// Each write a lost value would strand the person over throws when the
    /// store did not keep it.
    @Test func aWriteTheStoreDidNotKeepFails() async throws {
        func refusing(_ key: String) -> FlakyStore {
            let store = FlakyStore()
            store.refuses = { $0 == key }
            return store
        }

        let noRecord = Vault(store: refusing(Vault.vaultKey))
        #expect(throws: SecureStoreUnavailable.self) { try noRecord.deviceKey(noRecord.localWrappingKey()) }
        #expect(try noRecord.isEnrolled == false)

        #expect(throws: SecureStoreUnavailable.self) { try Vault(store: refusing(Vault.localWrapKey)).localWrappingKey() }
        #expect(throws: SecureStoreUnavailable.self) { try Vault(store: refusing(Vault.userHandleKey)).userHandle() }
        #expect(throws: SecureStoreUnavailable.self) { try SiteList(store: refusing(SiteList.sitesKey)).put(Self.site) }

        // A user handle not kept stops enrolling before the passkey sheet,
        // rather than falling back as a platform failure would.
        let passkeys = FakePasskeys()
        await #expect(throws: SecureStoreUnavailable.self) {
            try await Vault(store: refusing(Vault.userHandleKey)).enrollWrappingKey(passkeys)
        }
        #expect(passkeys.registrations == 0)

        // Pairing returns a home only once it is stored.
        let noSites = refusing(SiteList.sitesKey)
        await #expect(throws: SecureStoreUnavailable.self) {
            try await Pairing(vault: Vault(store: noSites), sites: SiteList(store: noSites), passkeys: nil).pair(scanned: EnrollmentTests.v3)
        }
        #expect(SiteList(store: noSites).all().isEmpty)

        // A record the store will not take back leaves the one it holds.
        let later = FlakyStore()
        let kept = Vault(store: later)
        let local = try kept.localWrappingKey()
        _ = try kept.deviceKey(local)
        try kept.addCredential(current: local, next: WrappingKey(credentialID: "Y3JlZC0x", source: .prf, key: randomBytes(32)))
        let held = later.get(Vault.vaultKey)
        later.refuses = { $0 == Vault.vaultKey }
        #expect(throws: SecureStoreUnavailable.self) {
            try kept.addCredential(current: local, next: WrappingKey(credentialID: "Y3JlZC0y", source: .prf, key: randomBytes(32)))
        }
        #expect(throws: SecureStoreUnavailable.self) { try kept.removeCredential("Y3JlZC0x") }
        #expect(later.get(Vault.vaultKey) == held)
    }

    // MARK: What the person sees

    /// Pairing while the Keychain cannot answer says to try again, asks for
    /// no passkey, writes nothing and opens no home.
    @Test func pairingWithAnUnreadableKeychainSaysTryAgain() async throws {
        let store = FlakyStore()
        store.unreadable = true
        let passkeys = FakePasskeys()
        let app = Self.app(store, passkeys)
        let pair = PairModel(app: app)
        await pair.pair(EnrollmentTests.v3)
        #expect(pair.message == NodeWords.text("That didn't work. Try scanning again."))
        #expect(pair.stage == .intro)
        #expect(app.home == nil)
        #expect(passkeys.registrations == 0 && passkeys.assertions.isEmpty)
        #expect(store.writes.isEmpty, "\(store.writes)")

        // Asked on its own, enrolling stops before the passkey sheet too.
        await #expect(throws: SecureStoreUnavailable.self) { try await app.vault.enrollWrappingKey(passkeys) }
        #expect(passkeys.registrations == 0)
    }

    /// The same failure with a link a box handed over beside the phone:
    /// nothing was scanned, so the sentence does not say to scan again.
    @Test func aNearbyLinkWithAnUnreadableKeychainSaysTryAgainNotScan() async throws {
        let store = FlakyStore()
        store.unreadable = true
        let passkeys = FakePasskeys()
        let app = Self.app(store, passkeys)
        let radio = ScriptedRadio(link: EnrollmentTests.v3)
        let pair = PairModel(app: app, nearby: NearbyFinder(radio: radio))
        pair.lookNearby()
        radio.send(.box(NearbyFinderTests.box))
        for _ in 0..<200 where pair.nearby.box == nil { try await Task.sleep(for: .milliseconds(5)) }
        await pair.connectNearby()
        #expect(radio.asked == ["radio-1"])
        #expect(pair.message == NodeWords.text("That didn't work. Try again."))
        #expect(pair.stage == .intro)
        // Still on show, to ask again.
        #expect(pair.nearby.phase == .found(NearbyFinderTests.box))
        #expect(app.home == nil)
        #expect(passkeys.registrations == 0 && passkeys.assertions.isEmpty)
    }

    /// A home the store did not keep is not opened: pairing says to try
    /// again.
    @Test func pairingThatCouldNotKeepTheHomeSaysTryAgain() async throws {
        let store = FlakyStore()
        store.refuses = { $0 == SiteList.sitesKey }
        let app = Self.app(store, nil)
        let pair = PairModel(app: app)
        await pair.pair(EnrollmentTests.v3)
        #expect(pair.message == NodeWords.text("That didn't work. Try scanning again."))
        #expect(app.home == nil)
        #expect(app.sites.all().isEmpty)
    }

    /// A paired phone whose key cannot be read takes the path any Keychain
    /// read that fails takes on connecting: the locked sentence, with Try
    /// again beside it. Once the Keychain answers, the key is the one the
    /// box trusts.
    @Test func connectingWithAnUnreadableKeyTakesTheLockedPath() async throws {
        let store = FlakyStore()
        let app = Self.app(store, nil)
        _ = try await app.pairing.pair(scanned: EnrollmentTests.v3)
        let trusted = try #require(try app.vault.devicePublic)
        let written = store.writes

        store.unreadableKeys = [Vault.vaultKey]
        app.launch()
        await app.connect()
        #expect(app.connectHelp == AppWords.text(Vault.lockedHelp))
        #expect(store.writes.filter { $0 != SiteList.currentKey } == written)

        store.unreadableKeys = []
        #expect(try app.vault.devicePublic == trusted)
    }

    /// A key that is there but does not read says how to get back in, on
    /// connecting and on pairing, and stays until the phone is removed.
    @Test func aKeyThatDoesNotReadSaysRemoveThisPhone() async throws {
        let store = FlakyStore()
        let passkeys = FakePasskeys()
        let app = Self.app(store, passkeys)
        let broken = Array(#"{"publicKey":7}"#.utf8)
        try app.sites.put(Self.site)
        store.put(Vault.vaultKey, broken)

        app.launch()
        await app.connect()
        #expect(app.connectHelp == AppWords.text(Vault.unreadableHelp))

        let pair = PairModel(app: app)
        await pair.pair(EnrollmentTests.v3)
        #expect(pair.message == AppWords.text(Vault.unreadableHelp))
        #expect(passkeys.registrations == 0 && passkeys.assertions.isEmpty)
        #expect(store.get(Vault.vaultKey) == broken)

        app.leave()
        #expect(try app.vault.isEnrolled == false)
    }

    /// Stopping FTW Cloud is a privacy choice. One the store did not keep,
    /// or could not read the homes to keep, is not claimed: what this
    /// session shows is what the next start keeps.
    @Test func aCloudChoiceTheStoreDidNotKeepIsNotClaimed() async throws {
        for unreadable in [false, true] {
            let store = FlakyStore()
            let app = Self.app(store, nil)
            _ = try await app.pairing.pair(scanned: EnrollmentTests.v3)
            app.launch()
            if unreadable { store.unreadableKeys = [SiteList.sitesKey] } else { store.refuses = { $0 == SiteList.sitesKey } }
            app.pauseCloud()
            store.unreadableKeys = []
            let restarted = Self.app(store, nil)
            restarted.launch()
            #expect(restarted.home != nil)
            #expect(app.cloudPaused == restarted.cloudPaused, "unreadable: \(unreadable)")
            #expect(app.cloudChoiceHelp == CloudWords.text("Not saved. Your earlier choice stands. Try again."))

            // Tried again once the store keeps it, the choice holds and
            // survives the next start.
            store.refuses = { _ in false }
            app.pauseCloud()
            #expect(app.cloudPaused && app.cloudChoiceHelp == nil)
            let again = Self.app(store, nil)
            again.launch()
            #expect(again.cloudPaused)
        }
    }

    /// An assistant's QR while the Keychain cannot answer says to try again,
    /// not that this phone has no home.
    @Test func anAssistantsQRWithAnUnreadableKeychainSaysTryAgain() async throws {
        let store = FlakyStore()
        let app = Self.app(store, nil)
        _ = try await app.pairing.pair(scanned: EnrollmentTests.v3)
        store.unreadableKeys = [Vault.vaultKey]
        let pair = PairModel(app: app)
        await pair.pair("https://app.ftw.energy/a#r1.b2ZmZXI")
        #expect(pair.message == NodeWords.text("That didn't work. Try scanning again."))
        #expect(app.accessLink == nil)
    }

    // MARK: Helpers

    static let site = StoredSite(siteId: "s1", label: "Home", boxStaticKey: Data(repeating: 1, count: 32), rendezvousSecret: Data(repeating: 2, count: 32),
                                 pairingCode: nil, lanHint: nil, cloudHome: "fjzyr67buzpyncqmjliwgezvde", addedAtMs: 0, lastSeenAtMs: 0)

    static func app(_ store: FlakyStore, _ passkeys: FakePasskeys?) -> AppModel {
        // No endpoint, so no test here ever reaches FTW Cloud.
        AppModel(store: store, files: nil, passkeys: passkeys, scheduler: ManualScheduler(), build: "t", ua: "t", cloudEndpoint: nil)
    }

    static func code(_ body: () throws -> Any) -> String? {
        do {
            _ = try body()
            return nil
        } catch let e as Vault.VaultError {
            return e.code
        } catch {
            return "\(error)"
        }
    }
}
