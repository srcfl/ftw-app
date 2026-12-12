import XCTest

/// Every car's goal, also for a car that is away (xorath, 14 Nov 2026: his
/// wife's car, off the charger, had no way to its goal). With two cars the
/// car's name over the ring is a menu of them, and each car's page in
/// Settings › Cars opens its goal. The tour that photographs it is skipped unless asked
/// for:
///
///     TEST_RUNNER_FTW_SHOTS=1 TEST_RUNNER_FTW_LOOK=light xcodebuild test … \
///       -only-testing:FTWUITests/EveryCarGoalTour/testShots -resultBundlePath goal.xcresult
///     xcrun xcresulttool export attachments --path goal.xcresult --output-path goal
///
/// `FTW_LOOK` is dark or light, `FTW_SIZE` large for the largest text, and
/// `FTW_LANG` sv for Swedish.
final class EveryCarGoalTour: XCTestCase {
    static let zoe = "0a1b2c3d4e5f60718293a4b5c6d7e8f9"

    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func launch(_ more: [String], lang: String = "en", look: String? = nil, large: Bool = false) -> XCUIApplication {
        let app = XCUIApplication()
        var args = [
            "-FTWDemo", "YES",
            "-AppleLanguages", "(\(lang))", "-AppleLocale", lang == "sv" ? "sv_SE" : "en_US",
            "-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL",
            "-FTWDemoCars", "two", "-FTWDemoCar", "car",
        ]
        if let look { args += ["-appearance", look] }
        app.launchArguments = args + more
        app.launch()
        // A launch has at times opened on pairing, as if without its
        // arguments: once more.
        if !app.buttons["tab.now"].waitForExistence(timeout: 15) {
            app.terminate()
            app.launch()
        }
        return app
    }

    private func shoot(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }

    private func text(_ app: XCUIApplication, _ part: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", part)).firstMatch
    }

    /// The car's name over the ring, which opens the list of cars.
    @MainActor
    private func names(_ app: XCUIApplication) -> XCUIElement {
        let button = app.buttons["car.pick"]
        XCTAssertTrue(button.waitForExistence(timeout: 15), "the car's name opens no list of cars")
        return button
    }

    @MainActor
    private func pick(_ app: XCUIApplication, _ name: String) {
        names(app).tap()
        let item = app.buttons["car.pick.\(Self.zoe)"].exists ? app.buttons["car.pick.\(Self.zoe)"] : app.buttons[name]
        XCTAssertTrue(item.waitForExistence(timeout: 5), "\(name) is not in the list")
        item.tap()
    }

    /// The car on the charger opens; the title picks the car that is away,
    /// and its goal is one tap from there.
    @MainActor
    func testTheTitlePicksTheCarThatIsAwayAndItsGoal() throws {
        let app = launch(["-FTWTab", "car"])
        // The pill says the car and what it does: "Model Y · Plugged in".
        // The demo's cars arrive a moment after the view, which says Not
        // plugged in until they do.
        let first = names(app)
        let plugged = expectation(for: NSPredicate(format: "label BEGINSWITH 'Model Y'"), evaluatedWith: first)
        XCTAssertEqual(XCTWaiter().wait(for: [plugged], timeout: 15), .completed, "the pill says \(first.label)")
        pick(app, "Zoe")
        let pill = app.buttons["car.pick"]
        XCTAssertTrue(pill.waitForExistence(timeout: 5))
        // The pill names a car on the charger, and otherwise says that
        // none is (c827e6f): Zoe is away.
        XCTAssertEqual(pill.label, "Not plugged in", "the pill does not say Zoe is away")
        // Zoe has no goal: one button opens it (71b89f6), the goals per day
        // on a box with `car.goals`, as the demo is, or the one goal's
        // editor on a box without, and saving keeps it.
        let create = text(app, "Create charging goal")
        XCTAssertTrue(create.waitForExistence(timeout: 5), "no way to Zoe's goal")
        create.tap()
        let week = app.descendants(matching: .any)["goals.sheet"]
        let one = app.descendants(matching: .any)["goal.editor"]
        let end = Date().addingTimeInterval(5)
        while !week.exists, !one.exists, Date() < end { Thread.sleep(forTimeInterval: 0.2) }
        XCTAssertTrue(week.exists || one.exists, "Zoe's goal did not open")
        if week.exists {
            // A goal for next time: the sheet's suggested hour and level.
            app.buttons["Only next time"].tap()
            let on = app.switches["goals.on"]
            XCTAssertTrue(on.waitForExistence(timeout: 5))
            if on.value as? String != "1" { on.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap() }
            XCTAssertEqual(on.value as? String, "1", "the goal for next time is not on")
            app.buttons["goals.done"].tap()
        } else {
            app.buttons["Save"].tap()
        }
        XCTAssertTrue(app.descendants(matching: .any)["car.goal"].waitForExistence(timeout: 10), "Zoe's goal never saved")
        XCTAssertTrue(text(app, "Goal saved").waitForExistence(timeout: 5))
    }

    /// Settings › Cars › Zoe opens Zoe's goal.
    @MainActor
    func testACarsPageInSettingsOpensItsGoal() throws {
        let app = launch(["-FTWTab", "home"])
        let cars = app.buttons["settings.cars"]
        XCTAssertTrue(cars.waitForExistence(timeout: 15))
        for _ in 0..<4 where !cars.isHittable { app.swipeUp() }
        cars.tap()
        let zoe = app.buttons["settings.car.\(Self.zoe)"]
        XCTAssertTrue(zoe.waitForExistence(timeout: 10))
        zoe.tap()
        let goal = app.buttons["car.settings.goal"]
        XCTAssertTrue(goal.waitForExistence(timeout: 10), "Zoe's page has no goal")
        goal.tap()
        // The goals per day on a box with `car.goals`, as the demo is, or
        // the one goal's editor on a box without.
        let week = app.descendants(matching: .any)["goals.sheet"]
        let one = app.descendants(matching: .any)["goal.editor"]
        let end = Date().addingTimeInterval(5)
        while !week.exists, !one.exists, Date() < end { Thread.sleep(forTimeInterval: 0.2) }
        XCTAssertTrue(week.exists || one.exists, "the goal did not open")
        if week.exists {
            // Zoe has no goal: the week opens empty on the weekdays, so turn
            // the goal on for them, at the suggested time and level.
            let on = app.switches["goals.on"]
            XCTAssertTrue(on.waitForExistence(timeout: 5), "no switch for the chosen days")
            on.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            app.buttons["goals.done"].tap()
        } else {
            app.navigationBars.buttons["Save"].tap()
        }
        XCTAssertTrue(text(app, "by 07:00").waitForExistence(timeout: 10), "the page never showed the saved goal")
    }

    /// Each step for review, in the look, size and language asked for.
    @MainActor
    func testShots() throws {
        let env = ProcessInfo.processInfo.environment
        try XCTSkipUnless(env["FTW_SHOTS"] == "1", "Set TEST_RUNNER_FTW_SHOTS=1 to photograph every car's goal.")
        let lang = env["FTW_LANG"] ?? "en"
        let look = env["FTW_LOOK"]
        let large = env["FTW_SIZE"] == "large"
        let tag = "\(look ?? "dark")\(large ? "-large" : "")\(lang == "sv" ? "-sv" : "")"

        var app = launch(["-FTWTab", "car"], lang: lang, look: look, large: large)
        let menu = names(app)
        Thread.sleep(forTimeInterval: 3)
        menu.tap()
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "1-title-lists-cars-\(tag)")
        let item = app.buttons["car.pick.\(Self.zoe)"].exists ? app.buttons["car.pick.\(Self.zoe)"] : app.buttons["Zoe"]
        item.tap()
        Thread.sleep(forTimeInterval: 2)
        shoot(app, "2-away-car-\(tag)")
        app.terminate()

        app = launch(["-FTWTab", "home"], lang: lang, look: look, large: large)
        let cars = app.buttons["settings.cars"]
        XCTAssertTrue(cars.waitForExistence(timeout: 15))
        for _ in 0..<6 where !cars.isHittable { app.swipeUp() }
        cars.tap()
        let zoe = app.buttons["settings.car.\(Self.zoe)"]
        XCTAssertTrue(zoe.waitForExistence(timeout: 10))
        zoe.tap()
        Thread.sleep(forTimeInterval: 2)
        shoot(app, "3-settings-car-goal-\(tag)")
    }
}
