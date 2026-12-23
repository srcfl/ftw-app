import Foundation
import Network

/// The box's own page: what it serves on the home network, where a home's
/// devices are added and its settings kept. The app opens it in the browser
/// and never reads it. Always with a port, only ever a home address.
///
/// The box's guide is at `/setup` (srcfl/ftw, `web/setup.js`), and takes a
/// step in its address: `?step=3` is its devices step, which the box's own
/// Settings open the same way.
public enum BoxPage {
    /// The box's guide from its first step, for a home with no device yet:
    /// the home, its devices, its prices, then Start.
    public static func setup(hint: String?) -> String { url(hint: hint) + "/setup" }

    /// The guide's devices step, for a home that has been through the guide
    /// and has a new device.
    public static func devices(hint: String?) -> String { url(hint: hint) + "/setup?step=3" }

    /// The page's address. `hint` is what pairing stored, such as
    /// `10.0.0.2:8080`. Anything that is not on the home network becomes
    /// `http://ftw.local:8080`.
    public static func url(hint: String?) -> String {
        let fallback = "http://ftw.local:8080"
        var raw = (hint ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.isEmpty || raw.contains("@") { return fallback }
        let lower = raw.lowercased()
        if lower.hasPrefix("http://") { raw.removeFirst(7) }
        else if lower.hasPrefix("https://") { raw.removeFirst(8) }
        else if lower.contains("://") { return fallback }
        if let cut = raw.firstIndex(where: { $0 == "/" || $0 == "?" || $0 == "#" }) { raw = String(raw[..<cut]) }
        raw = raw.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let (host, port) = hostPort(raw), localName(host), (1...65535).contains(port) else { return fallback }
        return "http://\(host.contains(":") ? "[\(host)]" : host):\(port)"
    }

    private static func hostPort(_ raw: String) -> (String, Int)? {
        if raw.hasPrefix("[") {
            guard let end = raw.firstIndex(of: "]") else { return nil }
            var host = String(raw[raw.index(after: raw.startIndex)..<end])
            if let zone = host.firstIndex(of: "%") { host = String(host[..<zone]) }
            let rest = raw[raw.index(after: end)...]
            if rest.isEmpty { return (host.lowercased(), 8080) }
            guard rest.hasPrefix(":"), let port = Int(rest.dropFirst()) else { return nil }
            return (host.lowercased(), port)
        }
        if let colon = raw.lastIndex(of: ":"), raw.firstIndex(of: ":") == colon, raw[raw.index(after: colon)...].allSatisfy(\.isNumber) {
            let host = String(raw[..<colon])
            guard let port = Int(raw[raw.index(after: colon)...]), !host.isEmpty else { return nil }
            return (host.lowercased(), port)
        }
        var host = raw
        if let zone = host.firstIndex(of: "%") { host = String(host[..<zone]) }
        return host.isEmpty ? nil : (host.lowercased(), 8080)
    }

    /// A name the phone can open the box at: the home network's own names,
    /// and a private or link-local address. Never the phone itself: a link
    /// made in a browser on the box carries `localhost` or `127.0.0.1`,
    /// which on the phone is the phone.
    private static func localName(_ host: String) -> Bool {
        if host.hasSuffix(".local") || host.hasSuffix(".home.arpa") { return true }
        return isHomeIP(host)
    }

    /// A private or link-local address. Loopback is not one.
    private static func isHomeIP(_ host: String) -> Bool {
        if let v4 = ipv4(host) {
            let b = v4
            return b[0] == 10 || (b[0] == 172 && (16...31).contains(b[1])) || (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
        }
        let bare = host.split(separator: "%").first.map(String.init) ?? host
        guard let v6 = IPv6Address(bare) else { return false }
        let b = Array(v6.rawValue)
        return (b[0] & 0xfe) == 0xfc || (b[0] == 0xfe && (b[1] & 0xc0) == 0x80)
    }


    /// Four decimal octets, 0 to 255, without a leading zero.
    private static func ipv4(_ host: String) -> [Int]? {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return nil }
        var out: [Int] = []
        for part in parts {
            if part.isEmpty || part.count > 3 || part.contains(where: { !$0.isNumber }) || (part.count > 1 && part.first == "0") { return nil }
            guard let n = Int(part), n <= 255 else { return nil }
            out.append(n)
        }
        return out
    }
}
