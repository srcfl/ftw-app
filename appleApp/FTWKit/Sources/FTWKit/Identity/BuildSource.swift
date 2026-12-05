import Foundation

/// The build's version and revision. Future official clients use the bundled
/// client license; their source repository is private.
public struct BuildSource: Equatable, Sendable {
    public enum Revision: Equatable, Sendable {
        /// A clean tree at a known commit. The links pin it.
        case commit(String)
        /// Uncommitted changes on top of `base`, or no commit known at all.
        /// The links go to the repository, which may not hold this code.
        case local(base: String?)
    }

    public let version: String
    public let build: String
    public let revision: Revision

    /// What the build phase wrote: 40 hex digits for a clean tree, the same
    /// with `-dirty` for uncommitted changes, and nothing when no commit was
    /// known. Anything else is a local build too.
    public init(version: String, build: String, recorded: String?) {
        self.version = version
        self.build = build
        let text = (recorded ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if Self.isCommit(text) {
            revision = .commit(text)
        } else if text.hasSuffix(Self.dirtySuffix), Self.isCommit(String(text.dropLast(Self.dirtySuffix.count))) {
            revision = .local(base: String(text.dropLast(Self.dirtySuffix.count)))
        } else {
            revision = .local(base: nil)
        }
    }

    static let dirtySuffix = "-dirty"

    static func isCommit(_ text: String) -> Bool {
        text.count == 40 && text.allSatisfy { $0.isHexDigit && !$0.isUppercase }
    }

    public var commit: String? {
        if case .commit(let sha) = revision { return sha }
        return nil
    }

    public var isLocal: Bool { commit == nil }

    /// Seven characters, as GitHub shows a commit.
    public static func short(_ sha: String) -> String { String(sha.prefix(7)) }

    /// Relative links in historical notices refer to the frozen public source.
    public var documentBaseURL: URL {
        Origin.sourceArchiveURL.appending(path: "blob/965c3b6644de9c91ffc9762ad91cad5cc856a9bd/")
    }

    /// "0.1.0 (1)", as Settings shows an app's version.
    public var versionText: String { "\(version) (\(build))" }

    /// The commit as the screen names it.
    public var revisionText: String {
        switch revision {
        case .commit(let sha): return Self.short(sha)
        case .local: return AboutWords.text("Local build")
        }
    }

    /// Details for a local build.
    public var localNote: String? {
        switch revision {
        case .commit: return nil
        case .local(let base?):
            return AboutWords.format("Built from uncommitted changes on top of %@.", Self.short(base))
        case .local(nil):
            return AboutWords.text("Built without a known commit.")
        }
    }
}
