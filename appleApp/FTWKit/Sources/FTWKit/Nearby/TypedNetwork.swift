import Foundation

/// A network its owner types, made fit for the box. iOS changes what is
/// typed in a plain field: two hyphens become a dash, a straight quote a
/// curly one. A Wi-Fi password holds none of those, and a network's name may
/// hold either kind.
public extension NearbyNetwork {
    /// The name as it goes to the box: no spaces around it, which a
    /// keyboard's suggestion leaves and nobody means.
    static func tidied(_ name: String) -> String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The longest start of `name` that Wi-Fi has room for (32 bytes), cut
    /// between characters: the field stops there, so no name is too long.
    static func clipped(_ name: String) -> String {
        guard name.utf8.count > longestName else { return name }
        var out = ""
        var bytes = 0
        for character in name {
            bytes += String(character).utf8.count
            if bytes > longestName { break }
            out.append(character)
        }
        return out
    }

    /// The password as it was typed: iOS's dash and curly quotes back as the
    /// hyphens and straight quotes they were made from. A Wi-Fi password is
    /// plain characters only, so none of them was meant.
    static func plain(_ password: String) -> String {
        var out = password
        for (smart, typed) in [("\u{2014}", "--"), ("\u{2013}", "-"), ("\u{2018}", "'"), ("\u{2019}", "'"),
                               ("\u{201C}", "\""), ("\u{201D}", "\""), ("\u{2026}", "...")] {
            out = out.replacingOccurrences(of: smart, with: typed)
        }
        return out
    }

    /// Whether `password` holds only what a Wi-Fi password may: the plain
    /// characters of a keyboard, no å, ä, ö and no emoji.
    static func isPlain(_ password: String) -> Bool {
        password.utf8.allSatisfy { (0x20...0x7e).contains($0) }
    }

    /// The same name with its apostrophes, quotes and dashes the other way:
    /// "Anna's" for "Anna’s" and back. A router's name may hold either, the
    /// two look alike, and the keyboard types only one. Nil for a name with
    /// none of them.
    static func otherSpelling(_ name: String) -> String? {
        let straight = plain(name)
        if straight != name { return straight }
        let curly = name.replacingOccurrences(of: "'", with: "\u{2019}")
        return curly != name ? curly : nil
    }
}
