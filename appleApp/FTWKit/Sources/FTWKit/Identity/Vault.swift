import Foundation

/// The device key and the copies that unlock it.
///
///     device key    X25519 static for Noise, stored AES-GCM wrapped once per
///                   credential.
///     wrapping key  from passkey PRF, at enrollment and before privileged
///                   acts. Never stored.
///     local key     random, in the Keychain, no prompt in front of it. It is
///                   what lets reading the house cost no Face ID.
///
/// The local copy is the cache key's claim and no more: it resists an
/// offline read of the disk, not someone holding the unlocked phone, who can
/// simply open the app and look. PRF still guards enrollment and the writes
/// that need a step-up.
///
/// The sealed plaintext is PKCS#8, the same bytes the web app seals, so a
/// record either one writes opens in the other given the same passkey.
///
/// A store that cannot answer, as the Keychain before the first unlock,
/// never reads as an empty vault: everything that reads the record throws
/// `SecureStoreUnavailable` then, and a record that is there but does not
/// read throws `VaultError` (`E_VAULT_UNREADABLE`). A new device key is made
/// only when the store says there is none, so the key a box trusts is never
/// written over. What a box holds this phone to is written with `write`, so
/// a write the store did not keep throws rather than passing for done.
@MainActor
public final class Vault {
    public static let localCredentialID = "local"
    /// The box names a phone by this many characters of its key.
    public static let boxDeviceIDChars = 8

    static let vaultKey = "device-key"
    static let localWrapKey = "local-wrap-key"
    static let userHandleKey = "user-handle"
    static let witnessKey = "passkey-witnesses"

    /// DER header of a PKCS#8 X25519 private key; the scalar is the last 32.
    nonisolated static let pkcs8Prefix: Bytes = [0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x04, 0x22, 0x04, 0x20]

    public struct VaultError: Error, Equatable, HelpfulError {
        public let code: String
        public let message: String
        public let help: String
    }

    struct Copy: Codable, Equatable {
        var credentialId: String
        var source: WrappingSource
        var iv: Data
        var ct: Data
    }

    struct Record: Codable, Equatable {
        var publicKey: Data
        var copies: [Copy]
    }

    private let store: SecureStore

    public init(store: SecureStore) {
        self.store = store
    }

    // MARK: Reads that never prompt

    // Each throws SecureStoreUnavailable when the store cannot answer, and
    // VaultError when the record does not read.

    public var isEnrolled: Bool {
        get throws { try record != nil }
    }

    public var devicePublic: Bytes? {
        get throws { try record.map { $0.publicKey.byteArray } }
    }

    /// The name this phone answers to on the box's list of paired phones,
    /// worked out locally so it is here exactly when the box is not.
    public var deviceIDOnBox: String? {
        get throws { try devicePublic.map { String(Base64url.encode($0).prefix(Self.boxDeviceIDChars)) } }
    }

    public var credentialIDs: [String] {
        get throws { try record?.copies.map(\.credentialId) ?? [] }
    }

    /// Only the copies a passkey stands behind. The local copy is not one.
    public var passkeyCredentialIDs: [String] {
        get throws { try record?.copies.filter { $0.source == .prf }.map(\.credentialId) ?? [] }
    }

    /// Passkeys made for this phone whose provider gives no PRF, as
    /// Bitwarden does (xorath, 29 Nov 2026). They wrap no copy, but a
    /// ceremony with one still says the owner is holding the phone.
    public var witnessCredentialIDs: [String] {
        get throws {
            guard let bytes = try store.read(Self.witnessKey) else { return [] }
            return (try? JSONDecoder().decode([String].self, from: Data(bytes))) ?? []
        }
    }

    /// Every passkey this phone can name, wrapped or not.
    public var knownPasskeys: [String] {
        get throws {
            let wrapped = try passkeyCredentialIDs
            return wrapped + (try witnessCredentialIDs).filter { !wrapped.contains($0) }
        }
    }

    private func addWitness(_ credentialID: String) throws {
        var ids = try witnessCredentialIDs
        guard !ids.contains(credentialID) else { return }
        ids.append(credentialID)
        try store.write(Self.witnessKey, Array(try JSONEncoder().encode(ids)))
    }

    // MARK: The device key

    /// The device key, created on first use. It is this phone's identity, so
    /// pairing a second box reuses it rather than orphaning the first.
    /// Throws `VaultError`, and `SecureStoreUnavailable` when the store
    /// cannot answer or did not keep a new key.
    public func deviceKey(_ wrapping: WrappingKey) throws -> Primitives.KeyPair {
        guard let record = try record else { return try create(wrapping) }
        guard let copy = record.copies.first(where: { $0.credentialId == wrapping.credentialID }) else {
            throw noCopy(wrapping.credentialID)
        }
        var pkcs8 = try unseal(wrapping.key, copy)
        defer { wipe(&pkcs8) }
        return try Primitives.keyPair(fromSecret: Array(pkcs8.suffix(32)))
    }

    /// Wrap the device key under another credential. `current` must already
    /// open it: prove you can unlock before you widen access.
    public func addCredential(current: WrappingKey, next: WrappingKey) throws {
        guard let record = try record else { throw emptyVault() }
        guard let copy = record.copies.first(where: { $0.credentialId == current.credentialID }) else {
            throw noCopy(current.credentialID)
        }
        var pkcs8 = try unseal(current.key, copy)
        defer { wipe(&pkcs8) }
        var copies = record.copies.filter { $0.credentialId != next.credentialID }
        copies.append(try seal(next, pkcs8))
        try write(Record(publicKey: record.publicKey, copies: copies))
    }

    /// Refuses the last copy, which would strand the device key for good.
    public func removeCredential(_ credentialID: String) throws {
        guard let record = try record else { throw emptyVault() }
        let copies = record.copies.filter { $0.credentialId != credentialID }
        if copies.count == record.copies.count { return }
        if copies.isEmpty {
            throw VaultError(code: "E_VAULT_LAST_COPY", message: "refusing to remove the only wrapped copy", help: AppWords.text("That is the only passkey that can unlock this device. Add another one first."))
        }
        try write(Record(publicKey: record.publicKey, copies: copies))
    }

    /// Forget this device's identity. Callers leaving a home clear the sites
    /// and the cached readings as well; see `AppModel.leave`.
    public func reset() {
        store.remove(Self.vaultKey)
        store.remove(Self.localWrapKey)
        store.remove(Self.userHandleKey)
        store.remove(Self.witnessKey)
    }

    // MARK: Wrapping keys

    /// The local key: random, in the Keychain, no ceremony in front of it.
    /// Made only when the Keychain says there is none; one it cannot read,
    /// as before the first unlock, throws rather than being replaced.
    public func localWrappingKey() throws -> WrappingKey {
        if let existing = try store.read(Self.localWrapKey), existing.count == 32 {
            return WrappingKey(credentialID: Self.localCredentialID, source: .local, key: existing)
        }
        let key = randomBytes(32)
        try store.write(Self.localWrapKey, key)
        return WrappingKey(credentialID: Self.localCredentialID, source: .local, key: key)
    }

    /// The key for connecting, without a prompt, or nil when only passkey
    /// copies exist. Reading your own house is not a privilege.
    public func silentWrappingKey() throws -> WrappingKey? {
        guard let record = try record else { throw emptyVault() }
        return record.copies.contains { $0.credentialId == Self.localCredentialID } ? try localWrappingKey() : nil
    }

    /// Add the local copy, so the next start never prompts.
    public func ensureLocalCopy(_ current: WrappingKey) throws {
        guard let record = try record else { throw emptyVault() }
        if record.copies.contains(where: { $0.credentialId == Self.localCredentialID }) { return }
        try addCredential(current: current, next: try localWrappingKey())
    }

    /// A key for a device enrolling now: one prompt, no questions. Where PRF
    /// is missing this still returns a key, the local one, and `source` says
    /// so. A decline is rethrown; any other platform failure falls back.
    public func enrollWrappingKey(_ passkeys: PasskeyAuthenticator?, label: String = Origin.rpName) async throws -> WrappingKey {
        guard let passkeys, passkeys.isAvailable else { return try localWrappingKey() }
        // A store that cannot answer is not a platform failure: it reaches
        // the caller before anyone is asked for Face ID.
        let handle = try userHandle()
        let exclude = try credentialIDs
        do {
            let outcome = try await passkeys.register(label: label, userHandle: handle, excludeCredentialIDs: exclude)
            if let prf = outcome.prfOutput {
                return PRF.wrappingKey(credentialID: outcome.credentialID, prfOutput: prf)
            }
            // Some platforms register the passkey and only evaluate PRF on an
            // assertion. One more prompt now, while the person is looking,
            // beats a vault nothing can open later.
            if outcome.prfEnabled {
                let asserted = try await passkeys.assert(credentialIDs: [outcome.credentialID])
                if let prf = asserted.prfOutput {
                    return PRF.wrappingKey(credentialID: asserted.credentialID, prfOutput: prf)
                }
            }
            // A passkey with no PRF wraps nothing, but the phone keeps its
            // name, so a change on the box can still ask for it.
            try addWitness(outcome.credentialID)
            return try localWrappingKey()
        } catch is PasskeyCancelled {
            throw PasskeyCancelled()
        } catch {
            return try localWrappingKey()
        }
    }

    /// For a phone paired again that knows no passkey of its own: make one
    /// now, while the person is pairing, so a change on the box can ask for
    /// it. Its PRF, where the provider gives one, wraps another copy; else
    /// the phone keeps its name. A decline or a failure leaves the phone as
    /// it was: pairing goes on without it (xorath, 29 Nov 2026: pairing
    /// again saved no new passkey).
    public func addPasskey(_ passkeys: PasskeyAuthenticator?, current: WrappingKey, label: String = Origin.rpName) async throws {
        guard let passkeys, passkeys.isAvailable, try knownPasskeys.isEmpty else { return }
        let handle = try userHandle()
        let exclude = try credentialIDs
        guard let outcome = try? await passkeys.register(label: label, userHandle: handle, excludeCredentialIDs: exclude) else { return }
        if let prf = outcome.prfOutput {
            try addCredential(current: current, next: PRF.wrappingKey(credentialID: outcome.credentialID, prfOutput: prf))
        } else {
            try addWitness(outcome.credentialID)
        }
    }

    /// The key for a device already enrolled: one prompt, or the local copy
    /// when no passkey can answer.
    public func unlockWrappingKey(_ passkeys: PasskeyAuthenticator?) async throws -> WrappingKey {
        guard let record = try record else { throw emptyVault() }
        let ids = record.copies.filter { $0.source == .prf }.map(\.credentialId)
        if !ids.isEmpty, let passkeys, passkeys.isAvailable {
            do {
                let outcome = try await passkeys.assert(credentialIDs: ids)
                if let prf = outcome.prfOutput {
                    return PRF.wrappingKey(credentialID: outcome.credentialID, prfOutput: prf)
                }
            } catch is PasskeyCancelled {
                // A decline stays a decline. "Set this device up again" would
                // tell someone who tapped cancel to throw away a working phone.
                throw PasskeyCancelled()
            } catch {}
        }
        if record.copies.contains(where: { $0.credentialId == Self.localCredentialID }) {
            return try localWrappingKey()
        }
        throw locked()
    }

    // MARK: Private

    /// The record, nil only when the store says there is none. A record
    /// that is there but does not decode is not absence either: it throws,
    /// and only `reset` clears it.
    private var record: Record? {
        get throws {
            guard let raw = try store.read(Self.vaultKey) else { return nil }
            guard let record = try? JSONDecoder().decode(Record.self, from: Data(raw)) else { throw unreadable() }
            return record
        }
    }

    private func write(_ record: Record) throws {
        try store.writeJSON(Self.vaultKey, record)
    }

    func userHandle() throws -> Bytes {
        if let existing = try store.read(Self.userHandleKey) { return existing }
        // Stable per install, so a second passkey replaces the first in the
        // platform's list instead of stacking up identical entries.
        let handle = randomBytes(16)
        try store.write(Self.userHandleKey, handle)
        return handle
    }

    private func create(_ wrapping: WrappingKey) throws -> Primitives.KeyPair {
        let pair = Primitives.generateKeyPair()
        var pkcs8 = Self.pkcs8Prefix + pair.secretKey
        defer { wipe(&pkcs8) }
        try write(Record(publicKey: Data(pair.publicKey), copies: [try seal(wrapping, pkcs8)]))
        return pair
    }

    private func seal(_ wrapping: WrappingKey, _ plain: Bytes) throws -> Copy {
        let iv = randomBytes(12)
        let ct = try Primitives.aesGCMSeal(key: wrapping.key, nonce: iv, plaintext: plain)
        return Copy(credentialId: wrapping.credentialID, source: wrapping.source, iv: Data(iv), ct: Data(ct))
    }

    private func unseal(_ key: Bytes, _ copy: Copy) throws -> Bytes {
        do {
            return try Primitives.aesGCMOpen(key: key, nonce: copy.iv.byteArray, ciphertext: copy.ct.byteArray)
        } catch {
            throw locked()
        }
    }

    /// What to do when no key opens the stored copy. The shell says the
    /// same when a connect fails for a reason it cannot name.
    static let lockedHelp = "This device can no longer unlock its key. On the box's page, open Settings → FTW app, choose Show pairing code and scan a new QR."

    private func locked() -> VaultError {
        VaultError(code: "E_VAULT_LOCKED", message: "no wrapping key opens the stored copy", help: AppWords.text(Self.lockedHelp))
    }

    private func noCopy(_ credentialID: String) -> VaultError {
        VaultError(code: "E_VAULT_NO_COPY", message: "no wrapped copy for credential \(credentialID)", help: AppWords.text("This passkey has not been given access yet. Unlock with the one you set up first."))
    }

    /// The record is there but does not read. Pairing again would make a new
    /// key over it, so the way out is removing this phone first.
    static let unreadableHelp = "This phone can no longer read its key. Choose Remove this phone, then pair it again."

    private func unreadable() -> VaultError {
        VaultError(code: "E_VAULT_UNREADABLE", message: "the stored device key does not decode", help: AppWords.text(Self.unreadableHelp))
    }

    private func emptyVault() -> VaultError {
        VaultError(code: "E_VAULT_EMPTY", message: "no device key has been created", help: AppWords.text("On the box's page, open Settings → FTW app, choose Show pairing code and scan the QR."))
    }
}

/// Proving, right now, that the person holding the phone is its owner.
///
/// The box cannot verify a ceremony happened; `stepUp: true` is this app's
/// word. What it stops is a phone left unlocked on a table being used to
/// reconfigure a house, because this app will not say `true` without the
/// ceremony below running. It never falls back to the local key.
///
/// The ceremony asks for the passkeys this phone knows, wrapped or not;
/// a phone that knows none asks for any passkey for FTW's relying party
/// (xorath, 29 Nov 2026: with the passkey in Bitwarden, which gives no
/// PRF, no passkey was ever asked and updating the box was refused).
public enum StepUpOutcome: Equatable, Sendable {
    case done
    case declined
    case unavailable

    public var help: String? {
        switch self {
        case .done: return nil
        case .declined: return "That needs your face or fingerprint. Try again when you are ready."
        case .unavailable: return Self.noPasskeyHelp
        }
    }
}

extension StepUpOutcome {
    /// What to do when no passkey answers: pairing again makes one.
    public static let noPasskeyHelp = "This phone found no passkey for FTW. On the box's page, open Settings → FTW app, choose Show pairing code and pair this phone again. Keep the passkey it makes."
}

extension Vault {
    public func stepUp(_ passkeys: PasskeyAuthenticator?) async -> StepUpOutcome {
        guard let passkeys, passkeys.isAvailable else { return .unavailable }
        // The passkeys this phone knows; none asks for any passkey for the
        // relying party, as does a store that cannot answer.
        let ids = (try? knownPasskeys) ?? []
        do {
            // The ceremony is what is asked for, not its PRF output: reaching
            // the next line without throwing is what says it ran.
            _ = try await passkeys.assert(credentialIDs: ids)
            return .done
        } catch is PasskeyCancelled {
            return .declined
        } catch {
            return .unavailable
        }
    }
}
