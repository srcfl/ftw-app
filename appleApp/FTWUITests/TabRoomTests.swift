import XCTest

/// A page's foot ends over the floating tab menu, in the demo on whatever
/// phone runs it: the last row of Settings, and the Approve and Decline
/// buttons an assistant's request holds at its foot. Both once lay under
/// the menu (Fredrik, 8 Dec 2026).
final class TabRoomTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    func testFeetEndOverTheMenu() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDemo", "YES", "-FTWTab", "home", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let list = app.collectionViews.firstMatch
        XCTAssertTrue(list.waitForExistence(timeout: 15))
        let menu = app.buttons["Settings"].firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: 5))
        let top = menu.frame.minY

        // Settings' last row, at the end of the list.
        for _ in 0..<6 { list.swipeUp() }
        Thread.sleep(forTimeInterval: 2)
        let last = app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Exit demo'")).firstMatch
        XCTAssertTrue(last.exists, "no Exit demo row")
        XCTAssertLessThanOrEqual(last.frame.maxY, top, "the last row lies under the menu")

        // A request's two buttons.
        for _ in 0..<6 { list.swipeDown() }
        let access = app.buttons["settings.access"]
        for _ in 0..<8 where !(access.exists && access.isHittable && access.frame.maxY < top - 40) { list.swipeUp(velocity: .slow) }
        access.tap()
        let request = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'access.request.'")).firstMatch
        XCTAssertTrue(request.waitForExistence(timeout: 10))
        request.tap()
        let decline = app.buttons["request.decline"]
        XCTAssertTrue(decline.waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 1)
        XCTAssertLessThanOrEqual(app.buttons["request.approve"].frame.maxY, top, "Approve lies under the menu")
        XCTAssertLessThanOrEqual(decline.frame.maxY, top, "Decline lies under the menu")
    }
}
