import XCTest

/// A new box's first minute against a real box, end to end except the
/// radio: the pretend radio hands over the box's real pairing link, a
/// pretend passkey makes the key (`-FTWPasskey pretend`), the app pairs
/// through FTW Cloud and opens the home, which asks for its devices; the
/// box then looks, and the app tries and adds through its link to the box,
/// turns on the plan where there is one, and the home is live. Skipped
/// unless given a link the box made:
///
///     TEST_RUNNER_FTW_E2E_LINK='https://app.ftw.energy/p#v3.…' \
///     [TEST_RUNNER_FTW_E2E_DEVICE='Sungrow'] xcodebuild test … -only-testing:FTWUITests/OnboardingE2E
final class OnboardingE2E: XCTestCase {
    @MainActor
    func testANewBoxFromFoundToItsHomeAndItsDevices() throws {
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
        // and asks for them in the flow's place.
        let asks = app.buttons["start.add"]
        XCTAssertTrue(asks.waitForExistence(timeout: 90), "the home did not ask for its devices: \(app.staticTexts.allElementsBoundByIndex.prefix(6).map(\.label))")
        XCTAssertTrue(app.buttons["Hem"].exists, "the home's own tabs are not there")
        XCTAssertFalse(app.descendants(matching: .any)["devices.looking"].firstMatch.exists, "the box looked before the owner asked")
        shoot(app, "e2e-home-asks")
        asks.tap()
        let looking = app.descendants(matching: .any)["devices.looking"].firstMatch
        XCTAssertTrue(looking.waitForExistence(timeout: 30), "the box did not start to look")
        shoot(app, "e2e-looking")

        let add = app.buttons["devices.add"]
        let done = app.buttons["devices.done"]
        let again = app.buttons["devices.again"]
        let turnOn = app.buttons["plan.turnOn"]
        let deadline = Date().addingTimeInterval(240)
        while Date() < deadline {
            if done.exists || again.exists || turnOn.exists { break }
            if add.exists, add.isEnabled {
                if let want = env["FTW_E2E_DEVICE"], !want.isEmpty {
                    XCTAssertTrue(app.descendants(matching: .any)["devices.offer"].firstMatch.label.contains(want) ||
                                  app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", want)).count > 0,
                                  "the offer is not \(want)")
                }
                shoot(app, "e2e-offer")
                add.tap()
                // Tried, then added: the next offer or the end.
                let reading = app.descendants(matching: .any)["devices.reading"].firstMatch
                _ = reading.waitForExistence(timeout: 30)
                Thread.sleep(forTimeInterval: 1)
                continue
            }
            Thread.sleep(forTimeInterval: 0.5)
        }
        if again.exists {
            XCTFail("the look failed: \(app.staticTexts["devices.problem"].label)")
            return
        }
        if turnOn.exists {
            // A battery FTW can control: the devices end with its plan.
            shoot(app, "e2e-plan")
            for (row, answer) in [("plan.area", "SE3 · Stockholm"), ("plan.fuse", "20 A, 3 faser")] {
                app.buttons[row].tap()
                XCTAssertTrue(app.buttons[answer].waitForExistence(timeout: 5), "\(answer) is not offered")
                app.buttons[answer].tap()
            }
            app.textFields["plan.size"].tap()
            app.textFields["plan.size"].typeText("9.6")
            turnOn.tap()
            XCTAssertTrue(turnOn.waitForNonExistence(timeout: 200), "the plan did not turn on")
        } else {
            XCTAssertTrue(done.waitForExistence(timeout: 5))
            shoot(app, "e2e-done")
            if let want = env["FTW_E2E_DEVICE"], !want.isEmpty {
                XCTAssertTrue(app.staticTexts["Tillagd"].exists, "nothing was added")
            }
            done.tap()
        }
        // The home again, and now it has something to show: the box lets
        // the phone in, its readings are live, and it asks for nothing.
        XCTAssertTrue(app.buttons["Hem"].waitForExistence(timeout: 30), "no home after the devices")
        let grid = app.descendants(matching: .any)["now.node.grid"].firstMatch
        let live = NSPredicate(format: "value CONTAINS 'live' AND NOT value CONTAINS 'inte live'")
        XCTAssertEqual(XCTWaiter.wait(for: [expectation(for: live, evaluatedWith: grid)], timeout: 90), .completed, "the home is not live: \(grid.exists ? "\(grid.value ?? "")" : "no grid")")
        XCTAssertFalse(asks.exists, "the home still asks for devices")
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
