import XCTest

/// The app's pictures on ftw.energy/box, in English and Swedish: the first
/// screen, the home asking for its devices, the plan's three answers and the
/// home. Whole screens, taken on an iPhone 17 simulator with the status bar
/// set (`xcrun simctl status_bar … override --time 09:41 …`) and the dark
/// look. Skipped unless `TEST_RUNNER_FTW_BOX_SHOTS` names a folder.
///
/// `TEST_RUNNER_FTW_WALK_LINK` is a pairing link a new box made: the home
/// that asks is a real one with no device yet, as a new box's is. Without it
/// that picture is left out. The plan is the pretend box's and the home is
/// the demo's, so nothing in the pictures is anybody's own.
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
        let tongues = [("en", "en_US", "", "20 A, 3 phases", "9.6"), ("sv", "sv_SE", "-sv", "20 A, 3 faser", "9,6")]
        for (language, locale, tail, fuse, size) in tongues {
            // The first screen.
            var app = launch(["-FTWStartOver", "YES"], language, locale)
            XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 20))
            shoot("ftw-box-start\(tail)")

            // The plan, on the pretend box, once its devices are in.
            app = launch(["-FTWStartOver", "YES", "-FTWDeviceSetup", "pretend"], language, locale)
            let add = app.buttons["devices.add"]
            let turnOn = app.buttons["plan.turnOn"]
            let end = Date().addingTimeInterval(120)
            while !turnOn.exists, Date() < end {
                if add.exists, add.isEnabled { add.tap() }
                Thread.sleep(forTimeInterval: 1)
            }
            XCTAssertTrue(turnOn.waitForExistence(timeout: 5), "the plan was not offered (\(language))")
            for (row, answer) in [("plan.area", "SE3 · Stockholm"), ("plan.fuse", fuse)] {
                app.buttons[row].tap()
                XCTAssertTrue(app.buttons[answer].waitForExistence(timeout: 5), "\(answer) is not offered")
                app.buttons[answer].tap()
            }
            app.textFields["plan.size"].tap()
            app.textFields["plan.size"].typeText(size)
            shoot("ftw-box-plan\(tail)")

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
        XCTAssertTrue(app.buttons["start.add"].waitForExistence(timeout: 150), "the home did not ask for its devices")
        Thread.sleep(forTimeInterval: 2)
        shoot("ftw-box-ask")
        // The same home, opened again in Swedish.
        app = launch(["-FTWPasskey", "pretend"], "sv", "sv_SE")
        XCTAssertTrue(app.buttons["start.add"].waitForExistence(timeout: 90), "the home did not ask again")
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
