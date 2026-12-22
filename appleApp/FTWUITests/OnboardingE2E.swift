import XCTest

/// A new box's first minute against a real box, end to end except the
/// radio: the pretend radio hands over the box's real pairing link, a
/// pretend passkey makes the key (`-FTWPasskey pretend`), the app pairs
/// through FTW Cloud and opens the home, which says where its devices are
/// added and opens the box's own page. The app adds none: whoever runs the
/// test adds a device on the box once the log says `E2E WAITING`, and the
/// home is live. Skipped unless given a link the box made:
///
///     TEST_RUNNER_FTW_E2E_LINK='https://app.ftw.energy/p#v3.…' \
///     [TEST_RUNNER_FTW_E2E_DEVICE_WAIT=300] xcodebuild test … -only-testing:FTWUITests/OnboardingE2E
final class OnboardingE2E: XCTestCase {
    @MainActor
    func testANewBoxFromFoundToItsHomeAndItsPowerFlow() throws {
        let env = ProcessInfo.processInfo.environment
        let link = env["FTW_E2E_LINK"] ?? ""
        try XCTSkipIf(link.isEmpty, "Set TEST_RUNNER_FTW_E2E_LINK to a link the box made.")
        let app = XCUIApplication()
        // From nothing every time: a home an earlier run left is forgotten.
        app.launchArguments = ["-FTWStartOver", "YES", "-FTWNearby", "found", "-FTWNearbyLink", link, "-FTWPasskey", "pretend",
                               "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"]
        app.launch()

        // Discover starts the look; the box iOS's card hands over connects
        // by itself.
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 15) else { throw XCTSkip("This simulator already holds a paired home.") }
        discover.tap()
        let box = app.descendants(matching: .any)["pair.nearby"].firstMatch
        XCTAssertTrue(box.waitForExistence(timeout: 15))
        shoot(app, "e2e-found")

        // Paired through FTW Cloud, the home opens. It has no device yet,
        // and says where they are added in the flow's place.
        let page = app.buttons["start.page"]
        XCTAssertTrue(page.waitForExistence(timeout: 90), "the home did not say where its devices are added: \(app.staticTexts.allElementsBoundByIndex.prefix(6).map(\.label))")
        XCTAssertTrue(app.buttons["Hem"].exists, "the home's own tabs are not there")
        XCTAssertTrue(app.buttons["start.assistant"].exists, "the home does not offer the assistant")

        // The box's own page opens in Safari; the app is there again after.
        page.tap()
        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        XCTAssertTrue(safari.wait(for: .runningForeground, timeout: 20), "the box's page did not open in Safari")
        Thread.sleep(forTimeInterval: 3)
        shoot(safari, "e2e-box-page")
        app.activate()
        XCTAssertTrue(page.waitForExistence(timeout: 10), "the home was not there again")
        shoot(app, "e2e-home-asks")
        print("E2E WAITING: add a device on the box now")

        // The device is added on the box, outside the app. The home then
        // has something to show: the box lets the phone in, its readings
        // are live, and it asks for nothing.
        let patience = env["FTW_E2E_DEVICE_WAIT"].flatMap(Double.init) ?? 300
        let grid = app.descendants(matching: .any)["now.node.grid"].firstMatch
        let live = NSPredicate(format: "value CONTAINS 'live' AND NOT value CONTAINS 'inte live'")
        XCTAssertEqual(XCTWaiter.wait(for: [expectation(for: live, evaluatedWith: grid)], timeout: patience), .completed, "the home is not live: \(grid.exists ? "\(grid.value ?? "")" : "no grid")")
        XCTAssertFalse(page.exists, "the home still asks for devices")
        shoot(app, "e2e-home")
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
