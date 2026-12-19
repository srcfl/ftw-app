import XCTest

/// The ways in for a box that is already set up, against a real box: a link
/// from outside, a link pasted, a short code, and a picture of the QR. A
/// pretend passkey makes the key (`-FTWPasskey pretend`), and the app pairs
/// through FTW Cloud and opens on the home. Each is skipped unless given
/// what it needs, which the box makes and spends once:
///
///     TEST_RUNNER_FTW_E2E_LINK='https://app.ftw.energy/p#v3.…'
///     TEST_RUNNER_FTW_E2E_CODE='XXXX-XXXX' TEST_RUNNER_FTW_E2E_BOX='192.168.1.2:8080'
///     TEST_RUNNER_FTW_E2E_PICTURE=1   the newest picture in Photos is a QR
final class PairByCodeE2E: XCTestCase {
    @MainActor
    func testALinkFromOutsideOpensTheHome() throws {
        let link = try given("FTW_E2E_LINK")
        let app = launch(["-FTWPairLink", link])
        XCTAssertTrue(app.descendants(matching: .any)["pair.offer"].firstMatch.waitForExistence(timeout: 15), "the link was let go")
        app.buttons["pair.primary"].tap()
        home(app, "link")
    }

    @MainActor
    func testAPastedLinkOpensTheHome() throws {
        let link = try given("FTW_E2E_LINK")
        let app = launch([])
        let code = openCode(app)
        code.typeText(link)
        XCTAssertTrue(app.textFields["pair.address"].waitForNonExistence(timeout: 5))
        app.buttons["pair.connectCode"].tap()
        home(app, "pasted")
    }

    @MainActor
    func testAShortCodeOpensTheHome() throws {
        let short = try given("FTW_E2E_CODE"), box = try given("FTW_E2E_BOX")
        let app = launch([])
        let code = openCode(app)
        code.typeText(short)
        let address = app.textFields["pair.address"]
        address.tap()
        address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 24) + box)
        app.buttons["pair.connectCode"].tap()
        home(app, "code")
    }

    @MainActor
    func testAPictureOfTheQROpensTheHome() throws {
        _ = try given("FTW_E2E_PICTURE")
        let app = launch([])
        openCamera(app)
        app.buttons["pair.picture"].tap()
        let newest = app.scrollViews.images.matching(NSPredicate(format: "identifier BEGINSWITH 'PXGGridLayout'")).firstMatch
        XCTAssertTrue(newest.waitForExistence(timeout: 20), "the photos did not open")
        Thread.sleep(forTimeInterval: 1)
        newest.tap()
        home(app, "picture")
    }

    private func given(_ name: String) throws -> String {
        let value = ProcessInfo.processInfo.environment[name] ?? ""
        try XCTSkipIf(value.isEmpty, "Set TEST_RUNNER_\(name).")
        return value
    }

    @MainActor
    private func launch(_ more: [String]) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWStartOver", "YES", "-FTWNearby", "none", "-FTWPasskey", "pretend",
                               "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"] + more
        app.launch()
        return app
    }

    @MainActor
    private func openCamera(_ app: XCUIApplication) {
        let row = app.buttons["pair.scan"]
        XCTAssertTrue(row.waitForExistence(timeout: 15))
        row.tap()
        XCTAssertTrue(app.staticTexts["pair.title"].waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 0.6)
    }

    @MainActor
    private func openCode(_ app: XCUIApplication) -> XCUIElement {
        openCamera(app)
        app.buttons["pair.enterCode"].tap()
        let code = app.textFields["pair.code"]
        XCTAssertTrue(code.waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 0.6)
        code.tap()
        return code
    }

    /// The home opens as soon as the phone has its key, so a home alone
    /// proves nothing: the box has let the phone in once its readings are
    /// live. Grid's own value says so.
    @MainActor
    private func home(_ app: XCUIApplication, _ name: String) {
        let problem = app.staticTexts["pair.problem"]
        XCTAssertTrue(app.buttons["Hem"].waitForExistence(timeout: 60), "no home: \(problem.exists ? problem.label : "nothing said")")
        let grid = app.descendants(matching: .any)["now.node.grid"].firstMatch
        let live = NSPredicate(format: "value CONTAINS 'live' AND NOT value CONTAINS 'inte live'")
        let seen = XCTWaiter.wait(for: [expectation(for: live, evaluatedWith: grid)], timeout: 45)
        let shot = app.screenshot()
        Shots.keep(shot, as: "e2e-\(name)")
        let kept = XCTAttachment(screenshot: shot)
        kept.name = "e2e-\(name)"
        kept.lifetime = .keepAlways
        add(kept)
        XCTAssertEqual(seen, .completed, "the box did not let the phone in: \(grid.exists ? "\(grid.value ?? "")" : "no grid")")
    }
}
