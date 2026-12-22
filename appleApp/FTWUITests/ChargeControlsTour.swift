import XCTest

/// Charge now's sheet (xorath, 14 Dec 2026), against the demo box: speed,
/// time and the home battery before Start, and the same rows changing it
/// while it runs; and "Only spare solar", in the sheet the goal's More row
/// opens. Each answers with its receipt. The tour that photographs them is
/// skipped unless asked for:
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

    /// Open Charge now's sheet from the bar.
    @MainActor
    private func openChargeNow(_ app: XCUIApplication) {
        let segment = app.buttons["car.control.chargeNow"]
        reveal(app, segment)
        segment.tap()
        XCTAssertTrue(app.sliders["car.speed"].waitForExistence(timeout: 5), "Charge now's sheet never opened")
        Thread.sleep(forTimeInterval: 0.7)
    }

    @MainActor
    private func closeChargeNow(_ app: XCUIApplication) {
        let close = app.buttons["charge.close"]
        if close.exists { close.tap() }
        Thread.sleep(forTimeInterval: 0.7)
    }

    /// Back to the plan, so no Charge now and no Live Activity outlive the
    /// run.
    @MainActor
    private func leave(_ app: XCUIApplication) {
        closeMore(app)
        closeChargeNow(app)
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
        let sheet = app.buttons["car.more.done"].exists || app.buttons["charge.close"].exists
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
        closeMore(app)
        openChargeNow(app)
        let battery = app.switches["car.battery"]
        XCTAssertTrue(text(app, "Turn off Only spare solar").waitForExistence(timeout: 5))
        XCTAssertFalse(battery.isEnabled)
        closeChargeNow(app)
        openMore(app)
        reveal(app, solar)
        flip(solar)
        XCTAssertTrue(text(app, "FTW may buy power to reach the goal.").waitForExistence(timeout: 10))
        closeMore(app)

        // Speed, time and battery first; nothing starts before Start.
        openChargeNow(app)
        app.sliders["car.speed"].adjust(toNormalizedSliderPosition: 0.4)
        app.buttons["charge.time"].tap()
        let hour = app.buttons["1\u{00A0}h"]
        XCTAssertTrue(hour.waitForExistence(timeout: 5), "no hour to choose")
        hour.tap()
        XCTAssertTrue(battery.isEnabled)
        flip(battery)
        XCTAssertTrue(text(app, "Keep at least").waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["charge.back"].exists, "something started by itself")
        app.buttons["charge.start"].tap()
        XCTAssertTrue(text(app, "Charging at 6.9").waitForExistence(timeout: 15), "Start never charged the car")
        XCTAssertTrue(text(app, "The home battery helps until then.").waitForExistence(timeout: 10), "the battery never joined")

        // While it runs the same rows change it, and back ends both.
        openChargeNow(app)
        XCTAssertFalse(app.buttons["charge.start"].exists)
        flip(battery)
        XCTAssertTrue(text(app, "The home battery keeps its power.").waitForExistence(timeout: 10), "the battery never stopped")
        app.buttons["charge.back"].tap()
        XCTAssertTrue(text(app, "Back to the plan. FTW decides when to charge.").waitForExistence(timeout: 15), "the plan never came back")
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

        closeMore(app)
        openChargeNow(app)
        shoot(app, "2-charge-now-\(tag)")
        let battery = app.switches["car.battery"]
        app.sliders["car.speed"].adjust(toNormalizedSliderPosition: 0.4)
        app.buttons["charge.time"].tap()
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "3-times-\(tag)")
        app.buttons["1\u{00A0}h"].tap()
        reveal(app, battery)
        flip(battery)
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "4-chosen-\(tag)")
        let start = app.buttons["charge.start"]
        reveal(app, start)
        start.tap()
        Thread.sleep(forTimeInterval: 5)
        shoot(app, "5-running-\(tag)")
        openChargeNow(app)
        Thread.sleep(forTimeInterval: 2)
        shoot(app, "6-running-sheet-\(tag)")
        leave(app)
    }
}
