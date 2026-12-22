import XCTest

/// The plan view opens on the dial; a finger round the ring reads the
/// plan without moving the page; VoiceOver reads the dial at now.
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
        let app = launch()
        let dial = dial(app)
        XCTAssertTrue(dial.waitForExistence(timeout: 15), "no plan dial")
        XCTAssertEqual(dial.label, "Plan dial")
        // The demo's plan and prices arrive a moment after the view.
        let priced = NSPredicate(format: "value CONTAINS 'öre' AND value CONTAINS 'Battery'")
        XCTAssertEqual(XCTWaiter().wait(for: [expectation(for: priced, evaluatedWith: dial)], timeout: 10), .completed, "the dial does not read now: \(dial.value ?? "")")
    }

    /// The dial's frame once two reads in a row agree.
    @MainActor
    private func rested(_ dial: XCUIElement) -> CGRect {
        var frame = dial.frame
        for _ in 0..<20 {
            Thread.sleep(forTimeInterval: 0.3)
            let now = dial.frame
            if now == frame { break }
            frame = now
        }
        return frame
    }

    /// A drag round the ring reads the plan; the page stays where it is.
    @MainActor
    func testAFingerRoundTheRingKeepsThePageStill() throws {
        let app = launch(["-FTWPlanStyle", "dial"])
        let dial = dial(app)
        XCTAssertTrue(dial.waitForExistence(timeout: 15))
        // The demo's plan and prices arrive a moment after the view and set
        // the page out; the drag is measured against the page once it rests.
        let priced = NSPredicate(format: "value CONTAINS 'öre' AND value CONTAINS 'Battery'")
        XCTAssertEqual(XCTWaiter().wait(for: [expectation(for: priced, evaluatedWith: dial)], timeout: 15), .completed, "the dial never read the plan")
        let frame = rested(dial)
        // Two points on the ring, 60° apart, so the straight drag stays on it.
        func ring(_ degrees: Double) -> XCUICoordinate {
            let a = degrees * .pi / 180
            return dial.coordinate(withNormalizedOffset: CGVector(dx: 0.5 + 0.4 * sin(a), dy: 0.5 - 0.4 * cos(a)))
        }
        ring(30).press(forDuration: 0.05, thenDragTo: ring(90), withVelocity: .slow, thenHoldForDuration: 0.6)
        ring(200).press(forDuration: 0.05, thenDragTo: ring(140), withVelocity: .default, thenHoldForDuration: 0.6)
        // The hand springs back past twelve and reaches over the dial's top
        // for a moment, so this too is measured at rest.
        let after = rested(dial)
        XCTAssertEqual(after.minY, frame.minY, accuracy: 1, "the page moved under the finger")
        XCTAssertEqual(after.midX, frame.midX, accuracy: 1, "the page moved under the finger")
        XCTAssertEqual(after.width, frame.width, accuracy: 1, "the dial changed size")
        XCTAssertTrue(app.navigationBars["Plan"].exists)
    }
}
