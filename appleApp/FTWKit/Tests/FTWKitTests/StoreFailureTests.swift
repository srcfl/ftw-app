import Foundation
import Testing
@testable import FTWKit

/// A store that holds its values but can stop answering and stop keeping,
/// as the Keychain does before the first unlock or when an item will not
/// open. While `unreadable`, `get` gives nil and `read` throws, yet a write
/// still lands, as one under a fresh item would. A key `refuses` names is
/// never kept: `write` throws, and `put` drops it without a word.
@MainActor
final class FlakyStore: SecureStore {
    private let held = MemoryStore()
    var unreadable = false
    var refuses: (String) -> Bool = { _ in false }

    func get(_ key: String) -> Bytes? { unreadable ? nil : held.get(key) }

    func read(_ key: String) throws -> Bytes? {
        if unreadable { throw SecureStoreUnavailable(status: -25308) }
        return held.get(key)
    }

    func put(_ key: String, _ value: Bytes) {
        if !refuses(key) { held.put(key, value) }
    }

    func write(_ key: String, _ value: Bytes) throws {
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
}
