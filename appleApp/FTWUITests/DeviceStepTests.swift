import XCTest

/// The last step of a new box's first minute: its devices, one at a time.
/// A pretend box (`-FTWDeviceSetup pretend`) looks for two seconds and finds
/// a meter, a hybrid inverter that answers on the second try, a charger and
/// a Modbus port nobody recognises.
final class DeviceStepTests: XCTestCase {
    @MainActor
    func testTheDevicesAreAddedOneAtATime() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDeviceSetup", "pretend", "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"]
        app.launch()

        let looking = app.descendants(matching: .any)["devices.looking"].firstMatch
        XCTAssertTrue(looking.waitForExistence(timeout: 10))
        XCTAssertTrue(looking.label.contains("Letar efter enheter i ditt nätverk…"), looking.label)
        XCTAssertEqual(app.buttons["devices.later"].label, "Gör det senare")
        shoot(app, "devices-looking")

        // The meter first, offered as the one that measures the whole home.
        let add = app.buttons["devices.add"]
        XCTAssertTrue(add.waitForExistence(timeout: 15))
        XCTAssertEqual(add.label, "Lägg till")
        XCTAssertEqual(app.buttons["devices.skip"].label, "Hoppa över")
        XCTAssertEqual(count(app), "1 AV 3")
        XCTAssertTrue(app.staticTexts["Grid meter"].exists)
        XCTAssertTrue(app.staticTexts["192.168.1.21"].exists)
        let home = app.switches["devices.measuresHome"]
        XCTAssertTrue(home.exists)
        XCTAssertEqual(home.value as? String, "1")
        shoot(app, "devices-meter")
        add.tap()

        // The hybrid: it reads the home too, but the home has its meter now.
        XCTAssertTrue(waitFor(app, count: "2 AV 3"))
        XCTAssertTrue(app.staticTexts["Hybrid inverter"].exists)
        XCTAssertEqual(app.switches["devices.measuresHome"].value as? String, "0")
        add.tap()
        // It does not answer the first time, and says what to check.
        let problem = app.staticTexts["devices.problem"]
        XCTAssertTrue(problem.waitForExistence(timeout: 10))
        XCTAssertTrue(problem.label.contains("Hybrid inverter på 192.168.1.20 svarade inte."), problem.label)
        XCTAssertEqual(count(app), "2 AV 3")
        shoot(app, "devices-no-answer")
        add.tap()
        XCTAssertTrue(waitFor(app, count: "3 AV 3"))
        XCTAssertFalse(app.staticTexts["devices.problem"].exists)

        // The charger is left out.
        app.buttons["devices.skip"].tap()
        let done = app.buttons["devices.done"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        XCTAssertEqual(done.label, "Till mitt hem")
        XCTAssertTrue(app.staticTexts["Ditt hem är klart."].exists)
        XCTAssertEqual(app.staticTexts.matching(NSPredicate(format: "label == %@", "Tillagd")).count, 2)
        XCTAssertTrue(app.staticTexts["Hoppade över"].exists)
        XCTAssertTrue(app.staticTexts["Sol 3,4 kW"].exists, "the hybrid's reading")
        XCTAssertTrue(app.staticTexts["1 till svarade som FTW inte känner till än."].exists)
        shoot(app, "devices-done")
        done.tap()
        XCTAssertTrue(app.descendants(matching: .any)["devices.summary"].waitForNonExistence(timeout: 5))
    }

    /// Devices found and every one left out is said as that, not as none
    /// found, with where to add them later.
    @MainActor
    func testDevicesAllLeftOutAreSaidSo() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDeviceSetup", "pretend", "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"]
        app.launch()
        let skip = app.buttons["devices.skip"]
        XCTAssertTrue(skip.waitForExistence(timeout: 15))
        skip.tap()
        XCTAssertTrue(waitFor(app, count: "2 AV 3"))
        skip.tap()
        XCTAssertTrue(waitFor(app, count: "3 AV 3"))
        skip.tap()
        let done = app.buttons["devices.done"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Inga enheter tillagda"].exists)
        XCTAssertTrue(app.staticTexts["Du hoppade över dem för nu. Lägg till dem när du vill under Inställningar, Leta efter enheter."].exists)
        XCTAssertFalse(app.staticTexts["Ditt hem är klart."].exists)
        XCTAssertFalse(app.staticTexts["Inga enheter hittades"].exists)
        XCTAssertEqual(app.staticTexts.matching(NSPredicate(format: "label == %@", "Hoppade över")).count, 3)
        shoot(app, "devices-all-skipped")
    }

    @MainActor
    private func count(_ app: XCUIApplication) -> String {
        app.staticTexts["devices.count"].label
    }

    @MainActor
    private func waitFor(_ app: XCUIApplication, count want: String) -> Bool {
        let deadline = Date().addingTimeInterval(10)
        while Date() < deadline {
            if app.staticTexts["devices.count"].exists, count(app) == want { return true }
            Thread.sleep(forTimeInterval: 0.2)
        }
        return false
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        let picture = app.screenshot()
        Shots.keep(picture, as: name)
        let shot = XCTAttachment(screenshot: picture)
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
