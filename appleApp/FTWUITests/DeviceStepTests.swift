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

        // The charger is left out, and the hybrid is a battery FTW can
        // control: the setup ends with the plan.
        app.buttons["devices.skip"].tap()
        let turnOn = app.buttons["plan.turnOn"]
        XCTAssertTrue(turnOn.waitForExistence(timeout: 5))
        XCTAssertEqual(turnOn.label, "Slå på planen")
        XCTAssertFalse(turnOn.isEnabled, "nothing is answered")
        XCTAssertEqual(app.buttons["plan.later"].label, "Senare")
        shoot(app, "plan")

        app.buttons["plan.area"].tap()
        XCTAssertTrue(app.buttons["SE3 · Stockholm"].waitForExistence(timeout: 5))
        shoot(app, "plan-areas")
        app.buttons["SE3 · Stockholm"].tap()
        app.buttons["plan.fuse"].tap()
        XCTAssertTrue(app.buttons["20 A, 3 faser"].waitForExistence(timeout: 5))
        app.buttons["20 A, 3 faser"].tap()
        XCTAssertFalse(turnOn.isEnabled, "the battery has no size yet")
        app.textFields["plan.size"].tap()
        app.textFields["plan.size"].typeText("9,6")
        XCTAssertEqual(app.buttons["plan.area"].value as? String, "SE3 · Stockholm")
        XCTAssertEqual(app.buttons["plan.fuse"].value as? String, "20 A, 3 faser")
        XCTAssertTrue(turnOn.isEnabled)
        XCTAssertTrue(turnOn.isHittable, "the keyboard covers the button")
        shoot(app, "plan-answered")
        turnOn.tap()
        XCTAssertTrue(app.staticTexts["Boxen sparar och startar om. Det tar ungefär en halv minut."].waitForExistence(timeout: 3))
        shoot(app, "plan-turning-on")
        XCTAssertTrue(turnOn.waitForNonExistence(timeout: 15), "the home did not open once the plan was on")
    }

    /// A home with nothing to control ends with its devices.
    @MainActor
    func testAHomeWithNothingToControlEndsWithItsDevices() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDeviceSetup", "pretend", "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"]
        app.launch()
        XCTAssertTrue(app.buttons["devices.add"].waitForExistence(timeout: 15))
        app.buttons["devices.add"].tap()
        XCTAssertTrue(waitFor(app, count: "2 AV 3"))
        app.buttons["devices.skip"].tap()
        XCTAssertTrue(waitFor(app, count: "3 AV 3"))
        app.buttons["devices.skip"].tap()
        let done = app.buttons["devices.done"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        XCTAssertEqual(done.label, "Till mitt hem")
        XCTAssertTrue(app.staticTexts["Ditt hem är klart."].exists)
        XCTAssertEqual(app.staticTexts.matching(NSPredicate(format: "label == %@", "Tillagd")).count, 1)
        XCTAssertEqual(app.staticTexts.matching(NSPredicate(format: "label == %@", "Hoppade över")).count, 2)
        XCTAssertTrue(app.staticTexts["Elnät 0,6 kW"].exists, "the meter's reading")
        XCTAssertTrue(app.staticTexts["1 till svarade som FTW inte känner till än."].exists)
        shoot(app, "devices-done")
        done.tap()
        XCTAssertTrue(app.descendants(matching: .any)["devices.summary"].waitForNonExistence(timeout: 5))
    }

    /// A device the look did not know is added by hand: its row and fields
    /// are there by name, a fault in the form is seen without a scroll, also
    /// with the keyboard up, and once added its address is not said to be
    /// unknown any more.
    @MainActor
    func testADeviceIsAddedByHand() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDeviceSetup", "pretend", "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"]
        app.launch()
        let skip = app.buttons["devices.skip"]
        XCTAssertTrue(skip.waitForExistence(timeout: 15))
        for next in ["2 AV 3", "3 AV 3"] {
            skip.tap()
            XCTAssertTrue(waitFor(app, count: next))
        }
        skip.tap()
        let byHand = app.buttons["devices.addByHand"]
        XCTAssertTrue(byHand.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["192.168.1.30"].exists, "the address nobody recognised")
        byHand.tap()

        let huawei = app.buttons["devices.driver.huawei"]
        XCTAssertTrue(huawei.waitForExistence(timeout: 5))
        huawei.tap()
        let address = app.textFields["devices.address"]
        XCTAssertTrue(address.waitForExistence(timeout: 5))
        XCTAssertEqual(address.value as? String, "192.168.1.30")
        XCTAssertTrue(app.buttons["devices.otherPort"].exists)
        shoot(app, "devices-form")
        address.tap()
        address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 16) + "8.8.8.8")
        let add = app.buttons["devices.add"]
        add.tap()
        let problem = app.staticTexts["devices.problem"]
        XCTAssertTrue(problem.waitForExistence(timeout: 5))
        XCTAssertEqual(problem.label, "Ange en adress i hemmets nätverk, till exempel 192.168.1.50.")
        XCTAssertTrue(problem.isHittable, "the fault is off the screen")
        XCTAssertLessThanOrEqual(problem.frame.maxY, add.frame.minY)
        shoot(app, "devices-form-fault")

        address.tap()
        address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 16) + "192.168.1.30")
        add.tap()
        let later = app.buttons["plan.later"], done = app.buttons["devices.done"]
        let deadline = Date().addingTimeInterval(15)
        while Date() < deadline, !later.exists, !done.exists { Thread.sleep(forTimeInterval: 0.3) }
        if later.exists { later.tap() }
        else {
            XCTAssertTrue(done.exists, "the device was not added")
            XCTAssertTrue(app.staticTexts["Tillagd"].exists)
            XCTAssertFalse(app.staticTexts["1 till svarade som FTW inte känner till än."].exists, "an added address is still said to be unknown")
            XCTAssertTrue(byHand.exists, "no way to add another")
            shoot(app, "devices-by-hand-done")
        }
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
        XCTAssertTrue(app.staticTexts["Du hoppade över dem för nu. Lägg till dem när du vill under Inställningar, Lägg till en enhet."].exists)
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
