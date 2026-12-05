import XCTest

/// The plan view opens on the dial, the lanes are one tap away and the
/// phone keeps the choice; a finger round the ring reads the plan without
/// moving the page; VoiceOver reads the dial at now.
///
///     xcodebuild test -project FTW.xcodeproj -scheme FTW \
///       -destination 'platform=iOS Simulator,name=iPhone 17 Pro Max' \
///       -only-testing:FTWUITests/PlanDialTests
final class PlanDialTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func launch(_ more: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES", "-FTWTab", "plan",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL",
        ] + more
        app.launch()
        return app
    }

    private func dial(_ app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)["plan.dial"].firstMatch
    }

    /// One element that starts at now and reads the time, the price and
    /// what the plan does then.
    @MainActor
    func testVoiceOverReadsTheDialAtNow() throws {
        let app = launch(["-FTWPlanStyle", "dial"])
        let dial = dial(app)
        XCTAssertTrue(dial.waitForExistence(timeout: 15), "no plan dial")
        XCTAssertEqual(dial.label, "Plan dial")
        // The demo's plan and prices arrive a moment after the view.
        let priced = NSPredicate(format: "value CONTAINS 'öre' AND value CONTAINS 'Battery'")
        XCTAssertEqual(XCTWaiter().wait(for: [expectation(for: priced, evaluatedWith: dial)], timeout: 10), .completed, "the dial does not read now: \(dial.value ?? "")")
    }

    /// A drag round the ring reads the plan; the page stays where it is.
    @MainActor
    func testAFingerRoundTheRingKeepsThePageStill() throws {
        let app = launch(["-FTWPlanStyle", "dial"])
        let dial = dial(app)
        XCTAssertTrue(dial.waitForExistence(timeout: 15))
        let frame = dial.frame
        // Two points on the ring, 60° apart, so the straight drag stays on it.
        func ring(_ degrees: Double) -> XCUICoordinate {
            let a = degrees * .pi / 180
            return dial.coordinate(withNormalizedOffset: CGVector(dx: 0.5 + 0.4 * sin(a), dy: 0.5 - 0.4 * cos(a)))
        }
        ring(30).press(forDuration: 0.05, thenDragTo: ring(90), withVelocity: .slow, thenHoldForDuration: 0.6)
        ring(200).press(forDuration: 0.05, thenDragTo: ring(140), withVelocity: .default, thenHoldForDuration: 0.6)
        XCTAssertEqual(dial.frame, frame, "the page moved under the finger")
        XCTAssertTrue(app.navigationBars["Plan ahead"].exists)
    }

    /// A car topped up for a quarter now and charged in the night toward
    /// one goal (Erik, 31 Oct 2026): the plan's sentence says the goal is
    /// still ahead after the quarter, and when, not "to 100 %" as if the
    /// quarter got the car there. The story under the dial went in #140;
    /// the lanes' strip reads the sentence, so the test reads it there.
    @MainActor
    func testAWindowOnTheWaySaysTheGoalIsAhead() throws {
        let app = launch(["-FTWPlanStyle", "lanes", "-FTWDemoCar", "steps"])
        let strip = app.descendants(matching: .any)["plan.strip"].firstMatch
        XCTAssertTrue(strip.waitForExistence(timeout: 15), "no strip on the lanes")
        let ahead = NSPredicate(format: "value CONTAINS 'and later, toward'")
        XCTAssertEqual(XCTWaiter().wait(for: [expectation(for: ahead, evaluatedWith: strip)], timeout: 10), .completed, "the sentence reads: \(strip.value ?? "")")
        // The car's first window is the one on the way: it names the goal
        // as ahead and by when, never ", to" as if it got there.
        let sentence = strip.value as? String ?? ""
        let car = try XCTUnwrap(sentence.range(of: "car charges", options: .caseInsensitive), "no car in: \(sentence)")
        let window = sentence[car.upperBound...].prefix { $0 != "." }
        XCTAssertTrue(window.contains("and later, toward") && window.contains(" by "), "the window does not say the goal is ahead: \(window)")
        XCTAssertFalse(window.contains(", to "), "a window on the way says it reaches the goal: \(window)")
    }

    /// The lanes are one tap away, and the phone remembers the choice: a
    /// new launch opens on the lanes until the viewer taps the dial again.
    /// The toggle says Clock and Bars (HannesB's design, Fredrik 5 Dec 2026).
    @MainActor
    func testTheLanesAreOneTapAwayAndStay() throws {
        var app = launch()
        let style = app.segmentedControls["plan.style"]
        XCTAssertTrue(style.waitForExistence(timeout: 15), "no dial or lanes switch")
        if !dial(app).exists { style.buttons["Clock"].tap() }
        XCTAssertTrue(dial(app).waitForExistence(timeout: 5), "the dial is not the default")
        XCTAssertTrue(style.isHittable, "the switch is not in reach")

        style.buttons["Bars"].tap()
        XCTAssertTrue(dial(app).waitForNonExistence(timeout: 5), "the dial stayed")
        XCTAssertTrue(style.buttons["Bars"].isSelected)

        app.terminate()
        app = launch()
        XCTAssertTrue(app.segmentedControls["plan.style"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.segmentedControls["plan.style"].buttons["Bars"].isSelected, "the choice was not kept")
        XCTAssertFalse(dial(app).exists)

        // Back to the dial, as the next run expects.
        app.segmentedControls["plan.style"].buttons["Clock"].tap()
        XCTAssertTrue(dial(app).waitForExistence(timeout: 5))
    }
}
