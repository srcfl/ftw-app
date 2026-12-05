import XCTest

/// What a tester could not reach in the car view (Erik, 31 Oct 2026): the
/// goal sat under the plan, a swipe that started on the plan did not
/// scroll, and neither the level ring nor Plan opened the goal. The car
/// view is the Charging tab since HannesB's design (Fredrik, 5 Dec 2026):
/// the car clock holds the plan, and the goal card opens the goal.
final class CarReachTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL",
            "-FTWTab", "car", "-FTWDemoCars", "one", "-FTWDemoCar", "car",
        ]
        app.launch()
        return app
    }

    /// The goal's sheet: the goals per day on a box with `car.goals`, as
    /// the demo is, or the one goal's editor on a box without.
    @MainActor
    private func goalOpened(_ app: XCUIApplication) -> Bool {
        let week = app.descendants(matching: .any)["goals.sheet"]
        let one = app.descendants(matching: .any)["goal.editor"]
        let end = Date().addingTimeInterval(5)
        while Date() < end {
            if week.exists || one.exists { return true }
            Thread.sleep(forTimeInterval: 0.2)
        }
        return false
    }

    @MainActor
    func testASwipeUpOnTheClockScrollsThePage() throws {
        let app = launch()
        let clock = app.descendants(matching: .any)["car.dial"].firstMatch
        XCTAssertTrue(clock.waitForExistence(timeout: 15), "no car clock")
        Thread.sleep(forTimeInterval: 2)
        let before = clock.frame.minY
        // On the ring at twelve, where up and down cross the ring: the page's.
        let from = clock.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.12))
        from.press(forDuration: 0.02, thenDragTo: from.withOffset(CGVector(dx: 0, dy: -200)), withVelocity: .fast, thenHoldForDuration: 0.3)
        Thread.sleep(forTimeInterval: 1)
        XCTAssertLessThan(clock.frame.minY, before - 100, "a swipe up on the clock left the page where it was")
    }

    @MainActor
    func testTheGoalIsOnTheFirstScreen() throws {
        let app = launch()
        let goal = app.descendants(matching: .any)["car.goal"].firstMatch
        XCTAssertTrue(goal.waitForExistence(timeout: 15), "no goal on the car view")
        XCTAssertTrue(app.windows.firstMatch.frame.contains(goal.frame), "the goal is below the first screen")
    }

    @MainActor
    func testATapOnTheGoalOpensIt() throws {
        let app = launch()
        let goal = app.descendants(matching: .any)["car.goal"].firstMatch
        XCTAssertTrue(goal.waitForExistence(timeout: 15), "no goal on the car view")
        goal.tap()
        XCTAssertTrue(goalOpened(app), "a tap on the goal did not open it")
    }

    @MainActor
    func testATapOnTheChosenPlanOpensTheGoal() throws {
        let app = launch()
        let plan = app.buttons["car.control.plan"]
        XCTAssertTrue(plan.waitForExistence(timeout: 15), "no Plan button")
        // The demo car charges on its plan, so Plan is the chosen one.
        XCTAssertTrue(plan.isSelected, "Plan is not chosen in the demo")
        plan.tap()
        XCTAssertTrue(goalOpened(app), "a tap on the chosen Plan did not open the goal")
    }
}
