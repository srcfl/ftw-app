import XCTest

/// A new box's first minute against a real box, end to end except the
/// radio: the pretend radio hands over the box's real pairing link, a
/// pretend passkey makes the key (`-FTWPasskey pretend`), the app pairs
/// through FTW Cloud, and the device step looks, tries and adds through the
/// app's link to the box. Skipped unless given a link the box made:
///
///     TEST_RUNNER_FTW_E2E_LINK='https://app.ftw.energy/p#v3.…' \
///     [TEST_RUNNER_FTW_E2E_DEVICE='Sungrow'] xcodebuild test … -only-testing:FTWUITests/OnboardingE2E
final class OnboardingE2E: XCTestCase {
    @MainActor
    func testANewBoxFromFoundToItsDevices() throws {
        let env = ProcessInfo.processInfo.environment
        let link = env["FTW_E2E_LINK"] ?? ""
        try XCTSkipIf(link.isEmpty, "Set TEST_RUNNER_FTW_E2E_LINK to a link the box made.")
        let app = XCUIApplication()
        app.launchArguments = ["-FTWNearby", "found", "-FTWNearbyLink", link, "-FTWPasskey", "pretend",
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

        // Paired through FTW Cloud, the app goes on to the devices.
        let looking = app.descendants(matching: .any)["devices.looking"].firstMatch
        XCTAssertTrue(looking.waitForExistence(timeout: 90), "no device step after pairing: \(app.staticTexts.allElementsBoundByIndex.prefix(6).map(\.label))")
        shoot(app, "e2e-looking")

        let add = app.buttons["devices.add"]
        let done = app.buttons["devices.done"]
        let again = app.buttons["devices.again"]
        let deadline = Date().addingTimeInterval(240)
        while Date() < deadline {
            if done.exists || again.exists { break }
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
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        shoot(app, "e2e-done")
        if let want = env["FTW_E2E_DEVICE"], !want.isEmpty {
            XCTAssertTrue(app.staticTexts["Tillagd"].exists, "nothing was added")
        }
        done.tap()
        // The home, live: its own tabs, Home first.
        XCTAssertTrue(app.buttons["Hem"].waitForExistence(timeout: 30), "no home after the devices")
        Thread.sleep(forTimeInterval: 4)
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
