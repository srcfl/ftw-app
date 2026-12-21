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
    /// link opens the home, the home asks for its devices, and nothing
    /// looks until the owner says so. Then the box looks, the device is
    /// added, its plan turned on, and the home is live and asks no more.
    /// Settings then has the one way to add a device, with by hand inside
    /// it, and no row for the plan.
    /// `TEST_RUNNER_FTW_E2E_NO_DEVICES=1` beside such a box, with a device
    /// on its network for it to find. With `TEST_RUNNER_FTW_E2E_PLAN=later`
    /// the plan is left for later, and turned on from its row in Settings.
    @MainActor
    func testAHomeWithoutDevicesAsksForThemAndGoesLive() throws {
        let link = try given("FTW_E2E_LINK")
        _ = try given("FTW_E2E_NO_DEVICES")
        let app = launch(["-FTWPairLink", link])
        XCTAssertTrue(app.descendants(matching: .any)["pair.offer"].firstMatch.waitForExistence(timeout: 15), "the link was let go")
        app.buttons["pair.primary"].tap()

        let asks = app.buttons["start.add"]
        XCTAssertTrue(asks.waitForExistence(timeout: 90), "the home did not ask for its devices: \(app.staticTexts.allElementsBoundByIndex.prefix(8).map(\.label))")
        XCTAssertTrue(app.buttons["Hem"].exists, "the home's own tabs are not there")
        XCTAssertFalse(app.descendants(matching: .any)["devices.looking"].firstMatch.exists, "the box looked before the owner asked")
        keep(app, "e2e-home-asks")

        asks.tap()
        let looking = app.descendants(matching: .any)["devices.looking"].firstMatch
        XCTAssertTrue(looking.waitForExistence(timeout: 30), "the box did not start to look")
        keep(app, "e2e-looking")

        // By hand is there at once, beside the look: nobody waits for a look
        // to name a device they know. Back from the list returns to the look.
        let atOnce = app.buttons["devices.addByHand"]
        XCTAssertTrue(atOnce.waitForExistence(timeout: 5), "by hand is not offered while the box looks")
        atOnce.tap()
        XCTAssertTrue(app.descendants(matching: .any)["devices.driver.solis"].firstMatch.waitForExistence(timeout: 60), "no list of devices to add by hand")
        keep(app, "e2e-by-hand-at-once")
        app.buttons["devices.back"].tap()
        XCTAssertTrue(looking.waitForExistence(timeout: 30), "Back from the list did not return to the look")
        let add = app.buttons["devices.add"], done = app.buttons["devices.done"], again = app.buttons["devices.again"], turnOn = app.buttons["plan.turnOn"]
        let deadline = Date().addingTimeInterval(240)
        var added = 0
        while Date() < deadline, !(done.exists || again.exists || turnOn.exists) {
            if let button = try? add.snapshot(), button.isEnabled, add.isHittable {
                keep(app, "e2e-offer")
                add.tap()
                added += 1
                Thread.sleep(forTimeInterval: 2)
            }
            Thread.sleep(forTimeInterval: 0.5)
        }
        XCTAssertFalse(again.exists, "the look failed")
        XCTAssertGreaterThan(added, 0, "no device was found")
        let later = ProcessInfo.processInfo.environment["FTW_E2E_PLAN"] == "later"
        let planRow = app.buttons["settings.plan"], settings = app.buttons["Inställningar"]
        if turnOn.waitForExistence(timeout: 10) {
            if later {
                app.buttons["plan.later"].tap()
                XCTAssertTrue(turnOn.waitForNonExistence(timeout: 10), "Later did not leave the plan's step")
            } else {
                answerThePlan(app)
            }
        } else {
            XCTAssertFalse(later, "the box offered no plan to leave for later")
            done.tap()
        }
        home(app, later ? "devices-live-no-plan" : "devices-live", wait: 120)

        // Settings: the one way to add a device at any time, and the plan's
        // row only while a plan waits to be turned on.
        settings.tap()
        let addRow = app.buttons["settings.devices"]
        XCTAssertTrue(addRow.waitForExistence(timeout: 10), "Settings has no Add a device")
        if later {
            XCTAssertTrue(planRow.waitForExistence(timeout: 30), "Settings does not offer the plan left for later")
            keep(app, "e2e-settings-plan-waits")
            planRow.tap()
            XCTAssertTrue(turnOn.waitForExistence(timeout: 10), "the plan's row did not open the plan")
            answerThePlan(app)
        }
        XCTAssertTrue(planRow.waitForNonExistence(timeout: 90), "Settings still offers a plan that is on")
        keep(app, "e2e-settings")

        // Add a device, from Settings: the box looks again, the device it
        // already reads is not offered twice, and by hand is inside the
        // same page whatever the look found.
        addRow.tap()
        XCTAssertTrue(app.descendants(matching: .any)["devices.looking"].firstMatch.waitForExistence(timeout: 60), "Add a device did not start a look")
        let ended = XCTWaiter.wait(for: [expectation(for: NSPredicate(format: "exists == true"), evaluatedWith: done)], timeout: 180)
        XCTAssertEqual(ended, .completed, "the look from Settings did not end")
        XCTAssertFalse(add.exists, "a device the box already reads was offered again")
        keep(app, "e2e-settings-look")
        let byHand = app.buttons["devices.addByHand"]
        XCTAssertTrue(byHand.exists, "the devices' page does not offer by hand")
        byHand.tap()
        XCTAssertTrue(app.descendants(matching: .any)["devices.driver.solis"].firstMatch.waitForExistence(timeout: 60), "no list of devices to add by hand")
        keep(app, "e2e-by-hand")
        app.buttons["devices.back"].tap()
        XCTAssertTrue(done.waitForExistence(timeout: 10), "Back from the list did not return to the look's end")
        done.tap()
        XCTAssertTrue(addRow.waitForExistence(timeout: 10), "leaving the devices' page did not return to Settings")
        app.buttons["Hem"].tap()
        home(app, later ? "plan-on-from-settings" : "home-again", wait: 120)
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
        XCTAssertFalse(app.buttons["start.add"].exists, "a home with devices asks for them")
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
