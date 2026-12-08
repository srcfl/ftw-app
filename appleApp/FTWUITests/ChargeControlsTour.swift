import XCTest

/// The three charging controls beside the car view's bar (xorath, 14 Nov
/// 2026), against the demo box: "Only spare solar" with the goal, Charge
/// now's speed and the home battery. They live in the sheet the goal's
/// More row opens, since the page fits one screen. Each answers with its
/// receipt. The tour that photographs them is skipped unless asked for:
///
///     TEST_RUNNER_FTW_SHOTS=1 TEST_RUNNER_FTW_LOOK=light xcodebuild test … \
///       -only-testing:FTWUITests/ChargeControlsTour/testShots -resultBundlePath charge.xcresult
///     xcrun xcresulttool export attachments --path charge.xcresult --output-path charge
///
/// `FTW_LOOK` is dark or light, `FTW_SIZE` large for the largest text, and
/// `FTW_LANG` sv for Swedish.
final class ChargeControlsTour: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func launch(lang: String = "en", look: String? = nil, large: Bool = false) -> XCUIApplication {
        let app = XCUIApplication()
        var args = [
            "-FTWDemo", "YES",
            "-AppleLanguages", "(\(lang))", "-AppleLocale", lang == "sv" ? "sv_SE" : "en_US",
            "-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL",
            "-FTWTab", "car", "-FTWDemoCars", "one", "-FTWDemoCar", "car",
        ]
        if let look { args += ["-appearance", look] }
        app.launchArguments = args
        app.launch()
        // After a run that left Charge now on, the next launch has at times
        // opened on pairing, as if without its arguments: once more.
        if !app.buttons["car.control.plan"].waitForExistence(timeout: 15) {
            app.terminate()
            app.launch()
        }
        return app
    }

    /// Open the sheet with the level, the costs and the controls.
    @MainActor
    private func openMore(_ app: XCUIApplication) {
        if app.buttons["car.more.done"].exists { return }
        let more = app.buttons["car.more"]
        XCTAssertTrue(more.waitForExistence(timeout: 15), "no More row")
        more.tap()
        XCTAssertTrue(app.buttons["car.more.done"].waitForExistence(timeout: 5), "the sheet never opened")
    }

    /// Back to the page, where the bar is.
    @MainActor
    private func closeMore(_ app: XCUIApplication) {
        let done = app.buttons["car.more.done"]
        guard done.exists else { return }
        done.tap()
        _ = app.buttons["car.more"].waitForExistence(timeout: 5)
        Thread.sleep(forTimeInterval: 0.5)
    }

    /// Back to the plan, so no Charge now and no Live Activity outlive the
    /// run.
    @MainActor
    private func leave(_ app: XCUIApplication) {
        closeMore(app)
        let plan = app.buttons["car.control.plan"]
        if plan.exists { reveal(app, plan) }
        if plan.exists, plan.isHittable { plan.tap() }
        Thread.sleep(forTimeInterval: 2)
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

    /// Bring an element into view between the title and the tab bar, or
    /// inside the sheet when it is open, by slow swipes held at their end
    /// so nothing flies on. The first swipe in the sheet raises it to full
    /// height.
    @MainActor
    private func reveal(_ app: XCUIApplication, _ element: XCUIElement) {
        XCTAssertTrue(element.waitForExistence(timeout: 15), "\(element) never showed")
        let window = app.windows.firstMatch
        let tabs = app.buttons["tab.home"]
        let sheet = app.buttons["car.more.done"].exists
        for _ in 0..<14 {
            let floor = sheet ? window.frame.maxY - 40 : tabs.exists ? tabs.frame.minY - 12 : window.frame.maxY - 140
            let frame = element.frame
            if frame.minY > window.frame.minY + 130, frame.maxY < floor, element.isHittable { break }
            let from = window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: sheet ? 0.75 : 0.45))
            let dy: CGFloat = frame.maxY >= floor ? -160 : 160
            from.press(forDuration: 0.02, thenDragTo: from.withOffset(CGVector(dx: 0, dy: dy)), withVelocity: .slow, thenHoldForDuration: 0.3)
            Thread.sleep(forTimeInterval: 0.5)
        }
    }

    /// A switch's own knob, at the row's trailing end.
    private func flip(_ toggle: XCUIElement) {
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
    }

    @MainActor
    func testTheControlsAnswerWithTheirReceipts() throws {
        let app = launch()

        openMore(app)
        let solar = app.switches["car.surplus"]
        reveal(app, solar)
        flip(solar)
        XCTAssertTrue(text(app, "The car charges only from spare solar.").waitForExistence(timeout: 10), "no receipt for Only spare solar")
        // The battery waits while it is on.
        let battery = app.buttons["car.battery.button"]
        reveal(app, battery)
        XCTAssertTrue(text(app, "Turn off Only spare solar").waitForExistence(timeout: 5))
        XCTAssertFalse(battery.isEnabled)
        reveal(app, solar)
        flip(solar)
        XCTAssertTrue(text(app, "FTW may buy power to reach the goal.").waitForExistence(timeout: 10))

        reveal(app, battery)
        XCTAssertTrue(battery.isEnabled)
        battery.tap()
        XCTAssertTrue(text(app, "The home battery may now charge the car.").waitForExistence(timeout: 10), "the battery never started")
        XCTAssertTrue(text(app, "Time left").exists)
        battery.tap()
        XCTAssertTrue(text(app, "The home battery keeps its power.").waitForExistence(timeout: 10), "the battery never stopped")

        // Charge now, then a slower speed while it runs.
        closeMore(app)
        let chargeNow = app.buttons["car.control.chargeNow"]
        reveal(app, chargeNow)
        chargeNow.tap()
        XCTAssertTrue(text(app, "The plan waits until you go back to it.").waitForExistence(timeout: 15), "Charge now never answered")
        openMore(app)
        let speed = app.sliders["car.speed"]
        reveal(app, speed)
        speed.adjust(toNormalizedSliderPosition: 0.4)
        XCTAssertTrue(text(app, "Charging at 6.9").waitForExistence(timeout: 15), "the new speed never reached the box")
        leave(app)
    }

    /// Each state for review, in the look, size and language asked for.
    @MainActor
    func testShots() throws {
        let env = ProcessInfo.processInfo.environment
        try XCTSkipUnless(env["FTW_SHOTS"] == "1", "Set TEST_RUNNER_FTW_SHOTS=1 to photograph the controls.")
        let lang = env["FTW_LANG"] ?? "en"
        let look = env["FTW_LOOK"]
        let large = env["FTW_SIZE"] == "large"
        let tag = "\(look ?? "dark")\(large ? "-large" : "")\(lang == "sv" ? "-sv" : "")"
        let app = launch(lang: lang, look: look, large: large)

        openMore(app)
        let solar = app.switches["car.surplus"]
        reveal(app, solar)
        Thread.sleep(forTimeInterval: 2)
        shoot(app, "1-goal-solar-\(tag)")

        // The battery's whole block, down to the line under its button.
        let battery = app.buttons["car.battery.button"]
        let slot = app.descendants(matching: .any)["car.battery.slot"]
        reveal(app, slot)
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "2-speed-battery-\(tag)")

        battery.tap()
        XCTAssertTrue(app.descendants(matching: .any)["car.receipt"].waitForExistence(timeout: 10))
        Thread.sleep(forTimeInterval: 3)
        reveal(app, slot)
        shoot(app, "3-battery-on-\(tag)")

        closeMore(app)
        let chargeNow = app.buttons["car.control.chargeNow"]
        reveal(app, chargeNow)
        chargeNow.tap()
        Thread.sleep(forTimeInterval: 4)
        openMore(app)
        let speed = app.sliders["car.speed"]
        reveal(app, speed)
        speed.adjust(toNormalizedSliderPosition: 0.4)
        Thread.sleep(forTimeInterval: 4)
        shoot(app, "4-charge-now-speed-\(tag)")

        reveal(app, solar)
        flip(solar)
        Thread.sleep(forTimeInterval: 3)
        shoot(app, "5-solar-on-\(tag)")
        reveal(app, slot)
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "6-battery-waits-\(tag)")
        leave(app)
    }
}
