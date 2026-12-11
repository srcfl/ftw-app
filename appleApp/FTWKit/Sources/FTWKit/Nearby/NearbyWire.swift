import CryptoKit
import Foundation

/// A box says over Bluetooth that it is here. A new box hands the phone
/// beside it the v3 pairing link its Settings QR shows, sealed to a key the
/// phone made for this one ask, so the phone pairs without the box's page.
/// The link then takes the path a scanned QR takes.
///
/// A phone paired as an owner can also send the box back to how it came, a
/// factory reset: the box gives a number to use once, and the phone answers
/// with a proof made from the key it paired with and the box's own.
///
/// Foundation and CryptoKit only: the stand-in box radio a Mac runs in the
/// lab compiles this file as it is.
public enum NearbyWire {
    /// The box's setup service, advertised only while the box has no owner.
    public static let service = "7B1F0001-6C5E-4F2A-9D3B-F7A2E5C40B17"
    /// Read: what the box says of itself, as JSON (`Info`).
    public static let info = "7B1F0002-6C5E-4F2A-9D3B-F7A2E5C40B17"
    /// Write the ask here; the reply comes back as notifications.
    public static let pair = "7B1F0003-6C5E-4F2A-9D3B-F7A2E5C40B17"
    /// An owner's asks for a factory reset go here the same way.
    public static let reset = "7B1F0004-6C5E-4F2A-9D3B-F7A2E5C40B17"

    public static let version: UInt8 = 1
    static let refused: UInt8 = 0
    static let keyBytes = 32
    static let label = Data("ftw.nearby.pair.v1".utf8)
    static let resetLabel = Data("ftw.nearby.reset.v1".utf8)
    /// The number a box gives for one reset.
    static let nonceBytes = 16
    /// A pairing link is a few hundred bytes; nothing near this is one.
    static let longest = 4_096

    /// What a box says of itself before anyone pairs. Read in the clear, so
    /// it holds nothing a stranger in range may not know.
    public struct Info: Codable, Equatable, Sendable {
        /// The protocol version the box speaks.
        public let v: Int
        /// This box's own name, as on its label.
        public let name: String
        /// `new` while the box has no owner. Only a new box pairs this way.
        public let state: String

        public init(v: Int = Int(NearbyWire.version), name: String, state: String) {
            self.v = v
            self.name = name
            self.state = state
        }

        public var isNew: Bool { v == Int(NearbyWire.version) && state == "new" }
    }

    public static func info(_ data: Data) throws -> Info {
        guard data.count <= 512, let info = try? JSONDecoder().decode(Info.self, from: data),
              !info.name.isEmpty, info.name.count <= 32 else { throw Fault.malformed }
        return info
    }

    public enum Fault: Error, Equatable, Sendable {
        /// The bytes are not this protocol's, or were changed on the way.
        case malformed
        /// The box said no, with its reason: `owned`, `busy` or `failed`.
        case refused(String)
    }

    /// One ask for a pairing link. The key lives as long as the ask.
    public struct Ask: Sendable {
        private let key: Curve25519.KeyAgreement.PrivateKey

        public init() { key = Curve25519.KeyAgreement.PrivateKey() }

        /// With a given key, for a test vector.
        init(rawKey: Data) throws { key = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: rawKey) }

        /// What the phone writes: the version, then its public key.
        public var request: Data { Data([NearbyWire.version]) + key.publicKey.rawRepresentation }

        /// The link in the box's reply. Only the holder of this ask's key
        /// opens it.
        public func open(_ reply: Data) throws -> String {
            guard let kind = reply.first else { throw Fault.malformed }
            if kind == NearbyWire.refused {
                throw Fault.refused(String(decoding: reply.dropFirst().prefix(32), as: UTF8.self))
            }
            guard kind == NearbyWire.version, reply.count > 1 + NearbyWire.keyBytes else { throw Fault.malformed }
            let boxKey = Data(reply.dropFirst().prefix(NearbyWire.keyBytes))
            let sealed = Data(reply.dropFirst(1 + NearbyWire.keyBytes))
            do {
                let box = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: boxKey)
                let secret = try NearbyWire.secret(mine: key, theirs: box, phone: key.publicKey.rawRepresentation, box: boxKey)
                let plain = try ChaChaPoly.open(ChaChaPoly.SealedBox(combined: sealed), using: secret)
                guard let link = String(data: plain, encoding: .utf8), !link.isEmpty else { throw Fault.malformed }
                return link
            } catch let fault as Fault {
                throw fault
            } catch {
                throw Fault.malformed
            }
        }
    }

    /// The box's side: the link sealed to the key in the phone's request.
    public static func answer(to request: Data, link: String) throws -> Data {
        guard request.count == 1 + keyBytes, request.first == version else { throw Fault.malformed }
        let phoneKey = Data(request.dropFirst())
        do {
            let phone = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: phoneKey)
            let mine = Curve25519.KeyAgreement.PrivateKey()
            let boxKey = mine.publicKey.rawRepresentation
            let secret = try NearbyWire.secret(mine: mine, theirs: phone, phone: phoneKey, box: boxKey)
            let sealed = try ChaChaPoly.seal(Data(link.utf8), using: secret)
            return Data([version]) + boxKey + sealed.combined
        } catch {
            throw Fault.malformed
        }
    }

    /// The box's no, with one short word for why.
    public static func refusal(_ reason: String) -> Data { Data([refused]) + Data(reason.utf8.prefix(32)) }

    /// One key for one ask: both public keys salt it, so a reply to another
    /// ask never opens.
    private static func secret(
        mine: Curve25519.KeyAgreement.PrivateKey, theirs: Curve25519.KeyAgreement.PublicKey, phone: Data, box: Data
    ) throws -> SymmetricKey {
        try mine.sharedSecretFromKeyAgreement(with: theirs)
            .hkdfDerivedSymmetricKey(using: SHA256.self, salt: phone + box, sharedInfo: label, outputByteCount: 32)
    }

    // MARK: A factory reset

    /// The ask for a number to use once.
    public static var challengeAsk: Data { Data([version, 1]) }

    /// The number in the box's reply to `challengeAsk`.
    public static func nonce(in reply: Data) throws -> Data {
        guard let kind = reply.first else { throw Fault.malformed }
        if kind == refused { throw Fault.refused(String(decoding: reply.dropFirst().prefix(32), as: UTF8.self)) }
        guard kind == version, reply.count == 1 + nonceBytes else { throw Fault.malformed }
        return Data(reply.dropFirst())
    }

    /// The reset an owner's phone sends: its key, and a tag over both keys.
    /// The tag's key comes from the secret the phone's key and the box's
    /// share, salted with the box's number, so only a paired phone makes it
    /// and it is good once.
    public static func resetAsk(deviceKey: Data, boxKey: Data, nonce: Data) throws -> Data {
        guard nonce.count == nonceBytes, boxKey.count == keyBytes else { throw Fault.malformed }
        do {
            let mine = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: deviceKey)
            let box = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: boxKey)
            let phoneKey = mine.publicKey.rawRepresentation
            let key = try mine.sharedSecretFromKeyAgreement(with: box)
                .hkdfDerivedSymmetricKey(using: SHA256.self, salt: nonce, sharedInfo: resetLabel, outputByteCount: 32)
            let tag = HMAC<SHA256>.authenticationCode(for: phoneKey + boxKey, using: key)
            return Data([version, 2]) + phoneKey + Data(tag)
        } catch {
            throw Fault.malformed
        }
    }

    /// Reads the box's reply to a reset: nothing when the box did it, its
    /// refusal when it did not (`denied` or `failed`).
    public static func resetDone(_ reply: Data) throws {
        guard let kind = reply.first else { throw Fault.malformed }
        if kind == refused { throw Fault.refused(String(decoding: reply.dropFirst().prefix(32), as: UTF8.self)) }
        guard kind == version, reply.count == 1 else { throw Fault.malformed }
    }

    /// A reply is longer than one notification: two bytes of length, then
    /// the reply, cut to what the link carries at a time.
    public static func chunks(_ reply: Data, size: Int) -> [Data] {
        let framed = Data([UInt8(reply.count >> 8), UInt8(reply.count & 0xff)]) + reply
        let step = max(size, 3)
        return stride(from: 0, to: framed.count, by: step).map { framed.subdata(in: $0..<min($0 + step, framed.count)) }
    }

    /// Puts a reply together again from its notifications.
    public struct Assembler: Sendable {
        private var bytes = Data()
        public init() {}

        /// The whole reply once its last piece is in; nil until then.
        public mutating func add(_ chunk: Data) throws -> Data? {
            bytes.append(chunk)
            guard bytes.count >= 2 else { return nil }
            let length = Int(bytes[bytes.startIndex]) << 8 | Int(bytes[bytes.startIndex + 1])
            guard length > 0, length <= NearbyWire.longest, bytes.count <= length + 2 else { throw Fault.malformed }
            return bytes.count == length + 2 ? Data(bytes.dropFirst(2)) : nil
        }
    }
}
