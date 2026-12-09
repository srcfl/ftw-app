import XCTest

/// A tab chosen from another opens at its top, as in HannesB's drawing
/// (docs/01). The tabs are no longer made again on each switch, so each
/// page goes to its top itself.
final class TabEntryTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    func testHistoryChosenAgainOpensAtItsTop() throws {
        try opensAtTop(tab: "history", mark: "history.span", list: { $0.scrollViews.firstMatch })
    }

    @MainActor
    func testSettingsChosenAgainOpensAtItsTop() throws {
        try opensAtTop(tab: "home", mark: "settings.notify", list: { $0.collectionViews.firstMatch })
    }

    /// Now, Plan and Charging fit one screen at the standard size; at the
    /// largest they scroll, and go to their top in the same way.
    @MainActor
    func testNowChosenAgainOpensAtItsTopAtTheLargestText() throws {
        try opensAtTop(tab: "now", mark: "now.node.grid", list: { $0.scrollViews.firstMatch }, more: Self.largest, away: "tab.history")
    }

    @MainActor
    func testPlanChosenAgainOpensAtItsTopAtTheLargestText() throws {
        try opensAtTop(tab: "plan", mark: "plan.mode", list: { $0.scrollViews.firstMatch }, more: Self.largest)
    }

    @MainActor
    func testChargingChosenAgainOpensAtItsTopAtTheLargestText() throws {
        try opensAtTop(tab: "car", mark: "car.dial", list: { $0.scrollViews.firstMatch }, more: Self.largest)
    }

    static let largest = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]

    @MainActor
    private func opensAtTop(tab: String, mark: String, list: (XCUIApplication) -> XCUIElement, more: [String] = [], away: String = "tab.now") throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDemo", "YES", "-FTWTab", tab, "-AppleLanguages", "(en)", "-AppleLocale", "en_US"] + more
        app.launch()
        let page = list(app)
        XCTAssertTrue(page.waitForExistence(timeout: 15))
        let top = app.descendants(matching: .any)[mark].firstMatch
        XCTAssertTrue(top.waitForExistence(timeout: 10), "no \(mark)")
        Thread.sleep(forTimeInterval: 1)
        let y = top.frame.minY

        for _ in 0..<4 { page.swipeUp() }
        Thread.sleep(forTimeInterval: 1)
        XCTAssertFalse(top.exists && top.isHittable && abs(top.frame.minY - y) < 2, "the page did not scroll")

        app.buttons[away].tap()
        Thread.sleep(forTimeInterval: 1)
        app.buttons["tab.\(tab)"].tap()
        XCTAssertTrue(top.waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 1)
        XCTAssertEqual(top.frame.minY, y, accuracy: 2, "\(tab) did not open at its top")
    }
}
