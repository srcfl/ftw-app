import XCTest

/// The pairing screen from a cold open, for a screen recording: a look that
/// finds the box, one that finds none until the owner looks again, and a box
/// with no network that gets the iPhone's Wi-Fi, or a typed one after a
/// wrong password. Each ends as the box starts to hand over its link. A pretend box stands in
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
        let again = app.buttons["pair.discover"]
        XCTAssertTrue(again.waitForExistence(timeout: 20))
        Thread.sleep(forTimeInterval: 2.5)
        again.tap()
        connect(app)
    }

    @MainActor
    func testABoxWithNoNetworkGetsTheIPhonesWiFi() throws {
        let app = try open(nearby: "offline")
        connect(app)
        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 10))
        Thread.sleep(forTimeInterval: 2.5)
        share.tap()
        XCTAssertTrue(app.buttons["pair.primary"].waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 3)
    }

    @MainActor
    func testATypedNetworkAfterAWrongPassword() throws {
        let app = try open(nearby: "offline")
        connect(app)
        let type = app.buttons["pair.typeWifi"]
        XCTAssertTrue(type.waitForExistence(timeout: 10))
        Thread.sleep(forTimeInterval: 2)
        type.tap()
        let name = app.textFields["pair.wifiName"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        name.typeText("Orion")
        let password = app.textFields["pair.wifiPassword"]
        password.tap()
        password.typeText("wrong password")
        app.buttons["pair.joinWifi"].tap()
        Thread.sleep(forTimeInterval: 4)
        password.tap()
        password.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20) + "correct horse")
        app.buttons["pair.joinWifi"].tap()
        XCTAssertTrue(app.buttons["pair.primary"].waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 3)
    }

    /// The devices after pairing, on a pretend box.
    @MainActor
    func testTheDevicesOneAtATime() throws {
        let env = ProcessInfo.processInfo.environment
        try XCTSkipUnless(env["FTW_PAIR_TOUR"] == "1", "Set TEST_RUNNER_FTW_PAIR_TOUR=1 to tour the pairing screen.")
        let lang = env["FTW_LANG"] ?? "sv"
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDeviceSetup", "pretend", "-AppleLanguages", "(\(lang))", "-AppleLocale", lang == "sv" ? "sv_SE" : "en_US"]
        app.launch()
        let add = app.buttons["devices.add"]
        XCTAssertTrue(add.waitForExistence(timeout: 15))
        for _ in 0..<2 {
            Thread.sleep(forTimeInterval: 2.5)
            add.tap()
            Thread.sleep(forTimeInterval: 2.5)
        }
        add.tap()
        Thread.sleep(forTimeInterval: 3)
        app.buttons["devices.skip"].tap()
        XCTAssertTrue(app.buttons["devices.done"].waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 3.5)
    }

    @MainActor
    private func open(nearby: String) throws -> XCUIApplication {
        let env = ProcessInfo.processInfo.environment
        try XCTSkipUnless(env["FTW_PAIR_TOUR"] == "1", "Set TEST_RUNNER_FTW_PAIR_TOUR=1 to tour the pairing screen.")
        let lang = env["FTW_LANG"] ?? "sv"
        let app = XCUIApplication()
        app.launchArguments = ["-FTWNearby", nearby, "-AppleLanguages", "(\(lang))", "-AppleLocale", lang == "sv" ? "sv_SE" : "en_US"]
        app.launch()
        // The start screen, a moment to see it, then Discover.
        let discover = app.buttons["pair.discover"]
        XCTAssertTrue(discover.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 2)
        discover.tap()
        return app
    }

    /// Waits for the box, which goes on by itself, and lets its mark settle.
    @MainActor
    private func connect(_ app: XCUIApplication) {
        XCTAssertTrue(app.descendants(matching: .any)["pair.nearby"].firstMatch.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 3)
    }
}
