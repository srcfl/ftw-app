import XCTest

/// How full a plugged-in car is, asked for by itself when nothing on the
/// box reads it (Heddan, 22 Dec 2026): over the home once per plug-in, and
/// on Charging until somebody has said.
final class LevelAskTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func launch(_ more: [String], text: String = "UICTContentSizeCategoryL") -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES", "-FTWDemoCars", "silent",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-UIPreferredContentSizeCategoryName", text,
        ] + more
        app.launch()
        return app
    }

    /// Drags the battery to about 60 %, taps Set and waits for the question to go.
    @MainActor
    private func answer(_ app: XCUIApplication) {
        let drag = app.descendants(matching: .any)["car.level.drag"]
        XCTAssertTrue(drag.waitForExistence(timeout: 15), "the level is not asked for")
        Thread.sleep(forTimeInterval: 1)
        drag.coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: drag.coordinate(withNormalizedOffset: CGVector(dx: 0.6, dy: 0.5)))
        let set = app.buttons["car.level.set"]
        XCTAssertEqual(set.label, "Set 60\u{a0}%")
        set.tap()
        XCTAssertTrue(set.waitForNonExistence(timeout: 30), "the question stays after the answer")
    }

    @MainActor
    func testTheHomeAsksAndAnAnswerClosesIt() {
        let app = launch(["-FTWLevelAsked", ""])
        answer(app)
        XCTAssertTrue(app.buttons["tab.home"].isHittable)
    }

    @MainActor
    func testChargingAsksAndTheClockComesBack() {
        let app = launch(["-FTWTab", "car"])
        answer(app)
        XCTAssertTrue(app.buttons["car.control.plan"].isHittable)
    }

    /// On an iPhone SE the question stands where the clock, which holds the
    /// buttons' receipt, would; the receipt shows all the same.
    @MainActor
    func testAButtonsReceiptShowsWhileTheLevelIsAskedFor() {
        let app = launch(["-FTWTab", "car"])
        let pause = app.buttons["car.control.pause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["car.level.set"].waitForExistence(timeout: 10), "the level is not asked for")
        XCTAssertFalse(app.descendants(matching: .any)["car.receipt"].exists)
        pause.tap()
        XCTAssertTrue(app.descendants(matching: .any)["car.receipt"].firstMatch.waitForExistence(timeout: 5), "no receipt for Pause")
        XCTAssertTrue(app.buttons["car.level.set"].exists)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "receipt"
        shot.lifetime = .keepAlways
        add(shot)
    }

    /// At the largest text the question waits under the buttons.
    @MainActor
    func testTheQuestionLeavesTheButtonsInReachAtTheLargestText() {
        let app = launch(["-FTWTab", "car"], text: "UICTContentSizeCategoryAccessibilityXXXL")
        let plan = app.buttons["car.control.plan"]
        XCTAssertTrue(plan.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 2)
        XCTAssertTrue(plan.isHittable, "Plan cannot be tapped")
        let set = app.buttons["car.level.set"]
        XCTAssertTrue(set.exists, "the level is not asked for")
        XCTAssertGreaterThan(set.frame.minY, plan.frame.maxY)
    }
}
