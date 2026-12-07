import Foundation

/// Where FTW lives, decided once. The QR host, the passkey's relying party
/// and the web app's origin are the same string by construction.
public enum Origin {
    /// The one origin, and the host in every pairing QR.
    public static let appHost = "app.ftw.energy"

    /// The passkey relying party. The app subdomain, never the registrable
    /// domain: PRF output is bound to the RP ID, so its scope decides who may
    /// derive the keys. Changing it strands every passkey.
    public static let rpID = appHost
    public static let rpName = "FTW"

    /// The repository. A fork changes this line, as LICENSING.md asks: the
    /// links in About FTW must lead to the fork's own source.
    /// `BuildSource` pins them to the build's commit.
    public static let sourceURL = URL(string: "https://github.com/srcfl/ftw-app")!

    /// The privacy policy, which App Review asks to be easy to find in the
    /// app, and the support page beside it. Swedish where the app speaks it.
    public static func privacyURL(_ language: AboutWords.Language = AboutWords.language) -> URL {
        site(language, "privacy")
    }

    public static func supportURL(_ language: AboutWords.Language = AboutWords.language) -> URL {
        site(language, "support")
    }

    /// The FTW Cloud terms that pairing accepts: the privacy page's section
    /// that names them, on ftw.energy. Swedish where the app speaks it.
    public static func termsURL(_ language: AboutWords.Language = AboutWords.language) -> URL {
        URL(string: "https://ftw.energy/\(language == .sv ? "sv/" : "")privacy#statistics")!
    }

    /// What the box sends FTW research when its owner shares: the privacy
    /// page's section on it. Swedish where the app speaks it.
    public static func researchURL(_ language: AboutWords.Language = AboutWords.language) -> URL {
        URL(string: "https://ftw.energy/\(language == .sv ? "sv/" : "")privacy#research")!
    }

    /// Help, first: how to let an assistant such as Claude or ChatGPT
    /// read the box, on the start page. Swedish where the app speaks it.
    public static func assistantURL(_ language: AboutWords.Language = AboutWords.language) -> URL {
        URL(string: "https://ftw.energy/\(language == .sv ? "sv/" : "")start#assistant")!
    }

    /// Help, second: the FTW community on Discord. ftw.energy redirects to
    /// the current invite, so a new invite never needs a new app; the
    /// Swedish address opens the Swedish channel.
    public static func discordURL(_ language: AboutWords.Language = AboutWords.language) -> URL {
        site(language, "discord")
    }

    /// The one page for someone with no FTW yet: what it runs on and how
    /// to start.
    public static let startURL = URL(string: "https://ftw.energy/start")!

    /// FTW Energy in the App Store, for a box newer than this app.
    public static let appStoreURL = URL(string: "https://apps.apple.com/app/ftw-energy/id6822024949")!

    private static func site(_ language: AboutWords.Language, _ page: String) -> URL {
        URL(string: "https://ftw.energy/\(language == .sv ? "sv/" : "")\(page)")!
    }
}
