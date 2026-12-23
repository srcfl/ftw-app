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

    /// A home whose box has no device yet, as a new box's has none: the
    /// link opens the home, and the home says where its devices are added,
    /// on the box's own page or by an assistant. The app adds none. Once
    /// the box reads a device the home is live and asks no more, and
    /// Settings keeps the way to the box's page, with the plan's row only
    /// while a plan waits to be turned on.
    /// `TEST_RUNNER_FTW_E2E_NO_DEVICES=1` beside such a box. Whoever runs
    /// the test adds a device on the box once the log says `E2E WAITING`;
    /// the test waits `TEST_RUNNER_FTW_E2E_DEVICE_WAIT` seconds
    /// for it (300 without it). With `TEST_RUNNER_FTW_E2E_PLAN=on` the
    /// plan is turned on from its row in Settings.
    @MainActor
    func testAHomeWithoutDevicesSaysWhereTheyAreAddedAndGoesLive() throws {
        let link = try given("FTW_E2E_LINK")
        _ = try given("FTW_E2E_NO_DEVICES")
        let app = launch(["-FTWPairLink", link])
        XCTAssertTrue(app.descendants(matching: .any)["pair.offer"].firstMatch.waitForExistence(timeout: 15), "the link was let go")
        app.buttons["pair.primary"].tap()

        let page = app.buttons["start.page"]
        XCTAssertTrue(page.waitForExistence(timeout: 90), "the home did not say where its devices are added: \(app.staticTexts.allElementsBoundByIndex.prefix(8).map(\.label))")
        XCTAssertTrue(app.buttons["Hem"].exists, "the home's own tabs are not there")
        XCTAssertTrue(app.buttons["start.assistant"].exists, "the home does not offer the assistant")

        // The box's own page opens in Safari; the app is there again after.
        page.tap()
        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        XCTAssertTrue(safari.wait(for: .runningForeground, timeout: 20), "the box's page did not open in Safari")
        Thread.sleep(forTimeInterval: 3)
        keep(safari, "e2e-box-page")
        app.activate()
        XCTAssertTrue(page.waitForExistence(timeout: 10), "the home was not there again")
        keep(app, "e2e-home-asks")
        print("E2E WAITING: add a device on the box now")

        // The device is added on the box, outside the app.
        let patience = ProcessInfo.processInfo.environment["FTW_E2E_DEVICE_WAIT"].flatMap(Double.init) ?? 300
        home(app, "devices-live", wait: patience)

        // Settings: the way to the box's page, and the plan's row only
        // while a plan waits to be turned on.
        app.buttons["Inställningar"].tap()
        XCTAssertTrue(app.buttons["settings.page"].waitForExistence(timeout: 10), "Settings has no way to the box's page")
        let planRow = app.buttons["settings.plan"]
        if ProcessInfo.processInfo.environment["FTW_E2E_PLAN"] == "on" {
            XCTAssertTrue(planRow.waitForExistence(timeout: 30), "Settings does not offer the plan")
            keep(app, "e2e-settings-plan-waits")
            planRow.tap()
            XCTAssertTrue(app.buttons["plan.turnOn"].waitForExistence(timeout: 10), "the plan's row did not open the plan")
            answerThePlan(app)
            XCTAssertTrue(planRow.waitForNonExistence(timeout: 90), "Settings still offers a plan that is on")
        }
        keep(app, "e2e-settings")
        app.buttons["Hem"].tap()
        home(app, "home-again", wait: 120)
    }

    /// The plan's three answers, and Turn on the plan. The box restarts
    /// with the plan on; the step leaves when it is back.
    @MainActor
    private func answerThePlan(_ app: XCUIApplication) {
        for (row, answer) in [("plan.area", "SE3 · Stockholm"), ("plan.fuse", "20 A, 3 faser")] {
            app.buttons[row].tap()
            XCTAssertTrue(app.buttons[answer].waitForExistence(timeout: 5), "\(answer) is not offered")
            app.buttons[answer].tap()
        }
        app.textFields["plan.size"].tap()
        app.textFields["plan.size"].typeText("9.6")
        keep(app, "e2e-plan")
        let turnOn = app.buttons["plan.turnOn"]
        turnOn.tap()
        XCTAssertTrue(turnOn.waitForNonExistence(timeout: 200), "the plan did not turn on")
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
    private func home(_ app: XCUIApplication, _ name: String, wait: TimeInterval = 45) {
        let problem = app.staticTexts["pair.problem"]
        XCTAssertTrue(app.buttons["Hem"].waitForExistence(timeout: 60), "no home: \(problem.exists ? problem.label : "nothing said")")
        let grid = app.descendants(matching: .any)["now.node.grid"].firstMatch
        let live = NSPredicate(format: "value CONTAINS 'live' AND NOT value CONTAINS 'inte live'")
        let seen = XCTWaiter.wait(for: [expectation(for: live, evaluatedWith: grid)], timeout: wait)
        keep(app, "e2e-\(name)")
        XCTAssertEqual(seen, .completed, "the box did not let the phone in: \(grid.exists ? "\(grid.value ?? "")" : "no grid")")
        // A home that reads its devices asks for none.
        XCTAssertFalse(app.buttons["start.page"].exists, "a home with devices asks for them")
    }

    @MainActor
    private func keep(_ app: XCUIApplication, _ name: String) {
        let shot = app.screenshot()
        Shots.keep(shot, as: name)
        let kept = XCTAttachment(screenshot: shot)
        kept.name = name
        kept.lifetime = .keepAlways
        add(kept)
    }
}
