import XCTest

/// A test's pictures also land in a folder when one is named
/// (`TEST_RUNNER_FTW_WALK_DIR`), for whoever wants to look at the states
/// without opening the result bundle.
enum Shots {
    static func keep(_ shot: XCUIScreenshot, as name: String) {
        guard let folder = ProcessInfo.processInfo.environment["FTW_WALK_DIR"], !folder.isEmpty else { return }
        try? shot.pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).png"))
    }
}
