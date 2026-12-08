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

    @MainActor
    private func opensAtTop(tab: String, mark: String, list: (XCUIApplication) -> XCUIElement) throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDemo", "YES", "-FTWTab", tab, "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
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

        app.buttons["tab.now"].tap()
        Thread.sleep(forTimeInterval: 1)
        app.buttons["tab.\(tab)"].tap()
        XCTAssertTrue(top.waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 1)
        XCTAssertEqual(top.frame.minY, y, accuracy: 2, "\(tab) did not open at its top")
    }
}
