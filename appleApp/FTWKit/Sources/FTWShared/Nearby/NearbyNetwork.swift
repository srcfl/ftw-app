import Foundation

/// A Wi-Fi network for a new box beside the phone, as the phone writes it on
/// the box's setup service. The app writes one the owner types; its Wi-Fi
/// sharing extension writes the one iOS shares. Proposed, with Bluetooth
/// setup: the box's side is `internal/nearby` in srcfl/ftw (`ParseWifi`),
/// which reads these bytes and refuses anything else.
///
/// The characteristic takes a write on an encrypted link only, so the phone
/// pairs with the box first (AccessorySetupKit does). The box answers the
/// write at once and joins after it; what it reads out says how that went.
public enum NearbyNetwork {
    /// The box's setup service (FTWKit's `NearbyWire.service`).
    public static let service = "7B1F0001-6C5E-4F2A-9D3B-F7A2E5C40B17"
    /// Write a network here.
    public static let characteristic = "7B1F0005-6C5E-4F2A-9D3B-F7A2E5C40B17"

    /// The longest network name Wi-Fi has, in bytes.
    public static let longestName = 32

    /// Why a network cannot go to the box as given.
    public enum Trouble: Error, Equatable, Sendable {
        /// No name, or one longer than Wi-Fi allows.
        case name
        /// Not a WPA password: 8 to 63 plain characters, or 64 hex digits.
        case password
    }

    static let version: UInt8 = 1
    static let hidden: UInt8 = 1 << 0
    static let wpa3Only: UInt8 = 1 << 1

    /// The bytes for a network: the version, flags, the name's length, the
    /// name, then the password (none for an open network).
    public static func bytes(name: Data, password: String, hidden: Bool = false, wpa3Only: Bool = false) throws(Trouble) -> Data {
        guard !name.isEmpty, name.count <= longestName else { throw .name }
        guard fits(password) else { throw .password }
        var flags: UInt8 = 0
        if hidden { flags |= Self.hidden }
        if wpa3Only { flags |= Self.wpa3Only }
        return Data([version, flags, UInt8(name.count)]) + name + Data(password.utf8)
    }

    /// The same, for a name typed as text.
    public static func bytes(name: String, password: String, hidden: Bool = false) throws(Trouble) -> Data {
        try bytes(name: Data(name.utf8), password: password, hidden: hidden)
    }

    /// No password (an open network), a WPA passphrase, or the 64 hex digits
    /// of a WPA key.
    static func fits(_ password: String) -> Bool {
        let bytes = Array(password.utf8)
        if bytes.isEmpty { return true }
        if bytes.count == 64 { return bytes.allSatisfy { $0.isHexDigit } }
        return (8...63).contains(bytes.count) && bytes.allSatisfy { (0x20...0x7e).contains($0) }
    }
}

private extension UInt8 {
    var isHexDigit: Bool { (0x30...0x39).contains(self) || (0x41...0x46).contains(self) || (0x61...0x66).contains(self) }
}
