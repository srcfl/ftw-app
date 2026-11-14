import XCTest

/// Every car's goal, also for a car that is away (xorath, 14 Nov 2026: his
/// wife's car, off the charger, had no way to its goal). With two cars the
/// car view's title lists them, and each car's page in Settings › Cars
/// opens its goal. The tour that photographs it is skipped unless asked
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
        if !app.tabBars.firstMatch.waitForExistence(timeout: 15) {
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

    /// The car view's title, which opens the list of cars.
    @MainActor
    private func title(_ app: XCUIApplication) -> XCUIElement {
        let bar = app.navigationBars.firstMatch
        XCTAssertTrue(bar.waitForExistence(timeout: 15))
        let button = bar.buttons.matching(NSPredicate(format: "label == %@ OR label == %@", "Car", "Bilen")).firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 10), "the title opens no list of cars")
        return button
    }

    @MainActor
    private func pick(_ app: XCUIApplication, _ name: String) {
        title(app).tap()
        let item = app.buttons["car.pick.\(Self.zoe)"].exists ? app.buttons["car.pick.\(Self.zoe)"] : app.buttons[name]
        XCTAssertTrue(item.waitForExistence(timeout: 5), "\(name) is not in the list")
        item.tap()
    }

    /// The car on the charger opens; the title picks the car that is away,
    /// and its goal is one tap from there.
    @MainActor
    func testTheTitlePicksTheCarThatIsAwayAndItsGoal() throws {
        let app = launch(["-FTWTab", "car"])
        XCTAssertTrue(app.staticTexts["car.name"].waitForExistence(timeout: 15))
        XCTAssertEqual(app.staticTexts["car.name"].label, "Model Y")
        pick(app, "Zoe")
        XCTAssertTrue(text(app, "Zoe").waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["car.charger"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["car.charger"].label, "Not plugged in")
        // Zoe has no goal: the suggested one, in one tap.
        let use = text(app, "Use 80")
        XCTAssertTrue(use.waitForExistence(timeout: 5), "no way to Zoe's goal")
        use.tap()
        XCTAssertTrue(app.descendants(matching: .any)["car.goal"].waitForExistence(timeout: 10), "Zoe's goal never saved")
        XCTAssertTrue(text(app, "Goal saved").exists)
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
        XCTAssertTrue(app.descendants(matching: .any)["goal.editor"].waitForExistence(timeout: 5), "the goal did not open")
        app.navigationBars.buttons["Save"].tap()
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
        XCTAssertTrue(app.staticTexts["car.name"].waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 3)
        title(app).tap()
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
