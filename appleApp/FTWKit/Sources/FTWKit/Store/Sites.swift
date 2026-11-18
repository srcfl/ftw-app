import Foundation

/// One paired home, as this phone remembers it.
public struct StoredSite: Codable, Equatable, Sendable, Identifiable {
    public var siteId: String
    public var label: String
    /// Pinned optically. What stops the relay impersonating a box.
    public var boxStaticKey: Data
    /// Long-lived. The rotating relay handle is derived from it and only it.
    /// Nil for a home paired before the v2 payload, which cannot be reached.
    public var rendezvousSecret: Data?
    /// Single use, spent in the first handshake. Kept until then.
    public var pairingCode: Data?
    public var lanHint: String?
    /// A local choice on this phone, kept across restarts.
    public var cloudPaused: Bool? = nil
    /// The home id at FTW Cloud, where the box session is reached without
    /// the relay. From a v3 QR, or from the box at its first hello. Nil for
    /// a box that has not linked.
    public var cloudHome: String?
    public var addedAtMs: Double
    public var lastSeenAtMs: Double

    public var id: String { siteId }

    public init(siteId: String, label: String, boxStaticKey: Data, rendezvousSecret: Data?, pairingCode: Data?, lanHint: String?, cloudHome: String? = nil, addedAtMs: Double, lastSeenAtMs: Double) {
        self.siteId = siteId
        self.label = label
        self.boxStaticKey = boxStaticKey
        self.rendezvousSecret = rendezvousSecret
        self.pairingCode = pairingCode
        self.lanHint = lanHint
        self.cloudHome = cloudHome
        self.addedAtMs = addedAtMs
        self.lastSeenAtMs = lastSeenAtMs
    }
}

/// The homes this phone is paired to, and which one it opens.
///
/// Storing a home is a fact; making it the one the app shows is a decision,
/// so the two are separate calls.
@MainActor
public final class SiteList {
    private let store: SecureStore
    static let sitesKey = "sites"
    static let currentKey = "current-site"

    public init(store: SecureStore) {
        self.store = store
    }

    public func all() -> [StoredSite] {
        store.getJSON([StoredSite].self, Self.sitesKey) ?? []
    }

    public func get(_ siteId: String) -> StoredSite? {
        all().first { $0.siteId == siteId }
    }

    /// Adds or replaces one home. Throws `SecureStoreUnavailable` when the
    /// store cannot say which homes it holds, and then writes nothing (a
    /// list written then would drop the others), or when it did not keep
    /// the list. A home that returns from here is stored.
    public func put(_ site: StoredSite) throws {
        var rows = try held().filter { $0.siteId != site.siteId }
        rows.append(site)
        try store.writeJSON(Self.sitesKey, rows)
    }

    /// Changes one home, if it is here. Throws as `put`, so a store that
    /// cannot answer never passes for a home that is not here.
    public func update(_ siteId: String, _ change: (inout StoredSite) -> Void) throws {
        guard var row = try held().first(where: { $0.siteId == siteId }) else { return }
        change(&row)
        try put(row)
    }

    /// The home the app opens: the pointer, else the first row. A pointer
    /// left behind after its row is gone is ignored rather than trusted.
    public func current() -> StoredSite? {
        let rows = all()
        if let id = store.get(Self.currentKey).map({ String(decoding: $0, as: UTF8.self) }),
           let row = rows.first(where: { $0.siteId == id }) {
            return row
        }
        return rows.first
    }

    public func setCurrent(_ siteId: String) {
        store.put(Self.currentKey, Array(siteId.utf8))
    }

    /// The homes as the store holds them, or an error when it cannot answer.
    private func held() throws -> [StoredSite] {
        try store.read(Self.sitesKey).flatMap { try? JSONDecoder().decode([StoredSite].self, from: Data($0)) } ?? []
    }

    public func clear() {
        store.remove(Self.sitesKey)
        store.remove(Self.currentKey)
    }

    /// Six hex characters of the box key's digest, so two boxes look
    /// different. The same name the web app shows for the same box.
    public nonisolated static func fingerprint(_ boxStaticKey: Bytes) -> String {
        Array(Primitives.sha256(boxStaticKey).prefix(3)).hex.uppercased()
    }

    /// A local id for a box, never sent anywhere.
    public nonisolated static func siteID(_ boxStaticKey: Bytes) -> String {
        Array(Primitives.sha256(boxStaticKey).prefix(8)).hex
    }
}
