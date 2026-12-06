import XCTest

/// Now's price card (HannesB's design, Fredrik 5 Dec 2026): a finger that
/// moves reads the quarters and opens nothing; a tap opens the price view.
/// `TEST_RUNNER_FTW_FRAMES=YES` logs the overlay's draws each second
/// (category "frames").
///
///     xcodebuild test … -only-testing:FTWUITests/NowPriceCardTests
final class NowPriceCardTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func launch() -> (XCUIApplication, XCUIElement) {
        let env = ProcessInfo.processInfo.environment
        let lang = env["FTW_LANG"] ?? "en"
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDemo", "YES", "-FTWFrameLog", env["FTW_FRAMES"] ?? "NO", "-AppleLanguages", "(\(lang))", "-AppleLocale", lang == "sv" ? "sv_SE" : "en_US"]
        app.launch()
        // The research ask stands over Now until it is answered once.
        let notNow = app.buttons["research.notNow"]
        if notNow.waitForExistence(timeout: 5) { notNow.tap() }
        let card = app.buttons["now.price"]
        XCTAssertTrue(card.waitForExistence(timeout: 15))
        // Now scrolls; bring the whole card above the tab bar.
        let bar = app.tabBars.firstMatch
        for _ in 0..<3 where card.frame.maxY > bar.frame.minY {
            app.swipeUp(velocity: .slow)
        }
        return (app, card)
    }

    @MainActor
    private func sweep(_ card: XCUIElement, from a: CGFloat, to b: CGFloat, velocity: XCUIGestureVelocity, hold: TimeInterval = 0.4) {
        let from = card.coordinate(withNormalizedOffset: CGVector(dx: a, dy: 0.7))
        let to = card.coordinate(withNormalizedOffset: CGVector(dx: b, dy: 0.7))
        from.press(forDuration: 0.05, thenDragTo: to, withVelocity: velocity, thenHoldForDuration: hold)
    }

    /// A drag across the chart, past both edges, leaves Now where it is.
    /// The card keeps its frame throughout.
    @MainActor
    func testADragReadsTheChartAndOpensNothing() throws {
        let (app, card) = launch()
        let frame = card.frame
        sweep(card, from: 0.05, to: 1.05, velocity: .fast, hold: 0.5)
        sweep(card, from: 0.9, to: -0.05, velocity: .default, hold: 0.5)
        sweep(card, from: 0.3, to: 0.4, velocity: .slow, hold: 1)
        XCTAssertFalse(app.navigationBars["Electricity price"].exists, "a drag opened the price")
        XCTAssertFalse(app.navigationBars["Plan"].exists, "a drag opened the plan")
        XCTAssertTrue(app.buttons["now.node.home"].isHittable)
        // Now scrolls, so a sideways drag may nudge it a fraction of a
        // point; a jump under the finger is more.
        XCTAssertEqual(card.frame.minY, frame.minY, accuracy: 1, "the card moved")
        XCTAssertEqual(card.frame.width, frame.width, accuracy: 1, "the card changed size")
        XCTAssertEqual(card.frame.height, frame.height, accuracy: 1, "the card changed size")
    }

    /// At the largest text Now is a list that scrolls; the price card and
    /// the pass card sit at its foot, kept as a picture in the result.
    @MainActor
    func testTheCardsAtTheLargestText() throws {
        let env = ProcessInfo.processInfo.environment
        let lang = env["FTW_LANG"] ?? "sv"
        let app = XCUIApplication()
        app.launchArguments = ["-FTWDemo", "YES", "-AppleLanguages", "(\(lang))", "-AppleLocale", lang == "sv" ? "sv_SE" : "en_US",
                               "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        app.launch()
        let plan = app.buttons["now.plan"]
        XCTAssertTrue(plan.waitForExistence(timeout: 15))
        var tries = 0
        while !plan.isHittable, tries < 12 {
            app.swipeUp()
            tries += 1
        }
        XCTAssertTrue(plan.isHittable, "the pass card cannot be reached at the largest text")
        Thread.sleep(forTimeInterval: 2)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "cards-ax5"
        shot.lifetime = .keepAlways
        add(shot)
    }

    /// A tap on the price over the chart opens the price view. A tap on a
    /// run in the band chooses that run instead.
    @MainActor
    func testATapOpensThePrice() throws {
        let (app, card) = launch()
        card.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.12)).tap()
        XCTAssertTrue(app.navigationBars["Electricity price"].waitForExistence(timeout: 5), "a tap did not open the price")
    }
}
