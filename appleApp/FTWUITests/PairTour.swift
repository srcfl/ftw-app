import XCTest

/// The pairing screen from a cold open, for a screen recording: a look that
/// finds the box, and one that finds none until the owner looks again. Each
/// ends as the box starts to hand over its link. A pretend box stands in
/// for Bluetooth (`-FTWNearby`). `FTW_LANG` is `sv` or `en`. Skipped unless
/// asked for:
///
///     TEST_RUNNER_FTW_PAIR_TOUR=1 xcodebuild test … -only-testing:FTWUITests/PairTour
final class PairTour: XCTestCase {
    @MainActor
    func testTheBoxIsFound() throws {
        let app = try open(nearby: "found")
        connect(app)
    }

    @MainActor
    func testNoBoxThenLookAgain() throws {
        let app = try open(nearby: "again")
        let again = app.buttons["pair.again"]
        XCTAssertTrue(again.waitForExistence(timeout: 20))
        Thread.sleep(forTimeInterval: 2.5)
        again.tap()
        connect(app)
    }

    @MainActor
    private func open(nearby: String) throws -> XCUIApplication {
        let env = ProcessInfo.processInfo.environment
        try XCTSkipUnless(env["FTW_PAIR_TOUR"] == "1", "Set TEST_RUNNER_FTW_PAIR_TOUR=1 to tour the pairing screen.")
        let lang = env["FTW_LANG"] ?? "sv"
        let app = XCUIApplication()
        app.launchArguments = ["-FTWNearby", nearby, "-AppleLanguages", "(\(lang))", "-AppleLocale", lang == "sv" ? "sv_SE" : "en_US"]
        app.launch()
        return app
    }

    /// Waits for the box, lets its mark settle, then taps Connect.
    @MainActor
    private func connect(_ app: XCUIApplication) {
        let connect = app.buttons["pair.primary"]
        XCTAssertTrue(connect.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 6)
        connect.tap()
        Thread.sleep(forTimeInterval: 1.2)
    }
}
