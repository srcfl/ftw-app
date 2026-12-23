import XCTest

/// The app's pictures on ftw.energy/box, in English and Swedish: the first
/// screen, the home asking for its devices and the home. Whole screens,
/// taken on an iPhone 17 simulator with the status bar set
/// (`xcrun simctl status_bar … override --time 09:41 …`) and the dark look.
/// Skipped unless `TEST_RUNNER_FTW_BOX_SHOTS` names a folder.
///
/// `TEST_RUNNER_FTW_WALK_LINK` is a pairing link a new box made: the home
/// that asks is a real one with no device yet, as a new box's is. Without it
/// that picture is left out. The home is the demo's, so nothing in the
/// pictures is anybody's own. The app adds no device: the guide on the box's
/// own page does, and that page's picture is taken in a browser.
final class BoxPageShots: XCTestCase {
    private var dir = ""

    override func setUpWithError() throws {
        dir = ProcessInfo.processInfo.environment["FTW_BOX_SHOTS"] ?? ""
        try XCTSkipIf(dir.isEmpty, "Set TEST_RUNNER_FTW_BOX_SHOTS to take the box page's pictures.")
        try FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        continueAfterFailure = true
    }

    @MainActor
    func testThePictures() throws {
        let tongues = [("en", "en_US", ""), ("sv", "sv_SE", "-sv")]
        for (language, locale, tail) in tongues {
            // The first screen.
            var app = launch(["-FTWStartOver", "YES"], language, locale)
            XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 20))
            shoot("ftw-box-start\(tail)")

            // The home, live: the demo's.
            app = launch(["-FTWDemo", "YES", "-FTWTab", "now"], language, locale)
            Thread.sleep(forTimeInterval: 4)
            shoot("ftw-box-home\(tail)")
        }

        // The home that asks for its devices: a real one, paired by the link.
        let link = ProcessInfo.processInfo.environment["FTW_WALK_LINK"] ?? ""
        guard !link.isEmpty else { return }
        var app = launch(["-FTWStartOver", "YES", "-FTWNearby", "offline", "-FTWNearbyLink", link, "-FTWPasskey", "pretend"], "en", "en_US")
        XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 20))
        app.buttons["pair.discover"].tap()
        XCTAssertTrue(app.buttons["start.page"].waitForExistence(timeout: 150), "the home did not ask for its devices")
        Thread.sleep(forTimeInterval: 2)
        shoot("ftw-box-ask")
        // The same home, opened again in Swedish.
        app = launch(["-FTWPasskey", "pretend"], "sv", "sv_SE")
        XCTAssertTrue(app.buttons["start.page"].waitForExistence(timeout: 90), "the home did not ask again")
        Thread.sleep(forTimeInterval: 2)
        shoot("ftw-box-ask-sv")
    }

    @MainActor
    private func launch(_ arguments: [String], _ language: String, _ locale: String) -> XCUIApplication {
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = arguments + ["-AppleLanguages", "(\(language))", "-AppleLocale", locale]
        app.launch()
        return app
    }

    @MainActor
    private func shoot(_ name: String) {
        // A line hands over to the next in half a second: the picture is of
        // the state, not of the change.
        Thread.sleep(forTimeInterval: 0.8)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
    }
}
