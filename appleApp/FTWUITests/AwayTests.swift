import XCTest

/// Home or Away, in Plan's mode sheet (srcfl/ftw-app#374): the demo box
/// plans for an empty house, so the choice is drawn there. Away goes at
/// once, a return time is set under it, Plan's mode row says "Away until …",
/// and Home takes it back. The box's choice keeps its tick until the box
/// has answered. At the largest text size every row is still in reach.
///
/// `TEST_RUNNER_FTW_AWAY_SHOTS` names a folder for the pictures.
/// `TEST_RUNNER_FTW_AWAY_REAL=1` runs the same walk on the home this phone
/// is paired with, whose box must plan for an empty house (FTW 0.207).
///
///     xcodebuild test -project FTW.xcodeproj -scheme FTW \
///       -destination 'platform=iOS Simulator,name=iPhone SE (3rd generation)' \
///       -only-testing:FTWUITests/AwayTests
final class AwayTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func launchDemo(text: String = "UICTContentSizeCategoryL", language: String = "en", locale: String = "en_US") -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES",
            "-AppleLanguages", "(\(language))", "-AppleLocale", locale,
            "-UIPreferredContentSizeCategoryName", text,
        ]
        app.launch()
        XCTAssertTrue(app.buttons["now.node.home"].waitForExistence(timeout: 15), "Now never drew the home")
        return app
    }

    @MainActor
    func testAwayAReturnTimeAndHomeAgain() throws {
        walk(launchDemo())
    }

    /// The same on a real home: the phone is paired already, the box runs
    /// a plan, and nothing here is the demo's.
    @MainActor
    func testOnARealHomeAwayReachesTheBox() throws {
        try XCTSkipIf(ProcessInfo.processInfo.environment["FTW_AWAY_REAL"] != "1", "Set TEST_RUNNER_FTW_AWAY_REAL=1 on a phone paired with a box.")
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = ["-FTWPasskey", "pretend", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["now.node.grid"].waitForExistence(timeout: 60), "the home never drew its grid")
        walk(app)
    }

    /// Away, a return time, Plan's row, no return time, and Home again.
    @MainActor
    private func walk(_ app: XCUIApplication) {
        let mode = planMode(app)
        XCTAssertFalse(mode.label.contains("Away"), mode.label)
        mode.tap()

        let home = app.buttons["mode.choice.home"]
        let away = app.buttons["mode.choice.away"]
        XCTAssertTrue(app.buttons["mode.choice.plan"].waitForExistence(timeout: 5))
        shoot(app, "away-0-sheet")
        reveal(away, in: app)
        XCTAssertTrue(home.waitForExistence(timeout: 5), "the sheet offers no Home or Away")
        XCTAssertTrue(home.isSelected, "the box is at home")
        XCTAssertFalse(away.isSelected)
        shoot(app, "away-1-home")

        away.tap()
        expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: away)
        waitForExpectations(timeout: 10)
        XCTAssertFalse(home.isSelected)
        let foot = app.staticTexts["mode.away.foot"]
        XCTAssertTrue(foot.waitForExistence(timeout: 3))
        XCTAssertEqual(foot.label, "Away until you choose Home.")

        // A return time: the switch asks for this hour tomorrow.
        let timed = app.switches["mode.away.timed"]
        reveal(timed, in: app)
        XCTAssertTrue(timed.waitForExistence(timeout: 3), "no switch for a return time under Away")
        XCTAssertEqual(timed.value as? String, "0")
        flip(timed)
        let until = app.datePickers["mode.away.until"]
        XCTAssertTrue(until.waitForExistence(timeout: 10), "no time under the switch")
        expectation(for: NSPredicate(format: "label == 'Your box goes back to Home by itself at that time.'"), evaluatedWith: foot)
        waitForExpectations(timeout: 10)
        reveal(until, in: app)
        shoot(app, "away-2-until")

        // Plan's row says so.
        app.buttons["mode.close"].tap()
        XCTAssertTrue(app.buttons["mode.close"].waitForNonExistence(timeout: 5))
        // The row names the return in full, "Away until tomorrow 17:00",
        // the tile in brief, "Away · Mon 17:00".
        expectation(for: NSPredicate(format: "label CONTAINS 'Away until tomorrow' OR label CONTAINS 'Away · '"), evaluatedWith: mode)
        waitForExpectations(timeout: 10)
        shoot(app, "away-3-plan")

        // No return time again, then Home.
        mode.tap()
        XCTAssertTrue(app.buttons["mode.choice.plan"].waitForExistence(timeout: 5))
        reveal(timed, in: app)
        XCTAssertEqual(timed.value as? String, "1")
        flip(timed)
        XCTAssertTrue(until.waitForNonExistence(timeout: 10), "the time stayed after the switch went off")
        expectation(for: NSPredicate(format: "label == 'Away until you choose Home.'"), evaluatedWith: foot)
        waitForExpectations(timeout: 10)

        reveal(home, in: app)
        home.tap()
        expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: home)
        waitForExpectations(timeout: 10)
        XCTAssertFalse(away.isSelected)
        XCTAssertTrue(timed.waitForNonExistence(timeout: 5), "the return time stayed under Home")
        shoot(app, "away-4-home-again")
        app.buttons["mode.close"].tap()
        XCTAssertTrue(app.buttons["mode.close"].waitForNonExistence(timeout: 5))
        expectation(for: NSPredicate(format: "NOT (label CONTAINS 'Away')"), evaluatedWith: mode)
        waitForExpectations(timeout: 10)
    }

    /// In Swedish: Hemma and Borta, and Plan's row says "Borta".
    @MainActor
    func testInSwedishItIsHemmaAndBorta() throws {
        let app = launchDemo(language: "sv", locale: "sv_SE")
        let mode = planMode(app)
        mode.tap()
        let home = app.buttons["mode.choice.home"]
        let away = app.buttons["mode.choice.away"]
        XCTAssertTrue(app.buttons["mode.choice.plan"].waitForExistence(timeout: 5))
        reveal(away, in: app)
        XCTAssertTrue(home.waitForExistence(timeout: 5))
        XCTAssertTrue(home.label.hasPrefix("Hemma"), home.label)
        XCTAssertTrue(away.label.hasPrefix("Borta"), away.label)
        reveal(away, in: app)
        away.tap()
        expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: away)
        waitForExpectations(timeout: 10)
        shoot(app, "away-sv")
        app.buttons["mode.close"].tap()
        expectation(for: NSPredicate(format: "label CONTAINS 'Borta'"), evaluatedWith: mode)
        waitForExpectations(timeout: 10)
        // Home again, for the next test.
        mode.tap()
        XCTAssertTrue(app.buttons["mode.choice.plan"].waitForExistence(timeout: 5))
        reveal(home, in: app)
        XCTAssertTrue(home.waitForExistence(timeout: 5))
        home.tap()
        expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: home)
        waitForExpectations(timeout: 10)
    }

    /// At the largest accessibility size the rows are long: each is still
    /// reached by a scroll and takes its tap, and the time has its room.
    @MainActor
    func testAtTheLargestTextEveryRowIsInReach() throws {
        let app = launchDemo(text: "UICTContentSizeCategoryAccessibilityXXXL")
        planMode(app).tap()
        let home = app.buttons["mode.choice.home"]
        let away = app.buttons["mode.choice.away"]
        XCTAssertTrue(app.buttons["mode.choice.plan"].waitForExistence(timeout: 5))
        reveal(away, in: app)
        XCTAssertTrue(away.waitForExistence(timeout: 5), "the sheet offers no Home or Away")
        XCTAssertTrue(away.isHittable, "Away is out of reach")
        away.tap()
        expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: away)
        waitForExpectations(timeout: 10)
        let timed = app.switches["mode.away.timed"]
        reveal(timed, in: app)
        XCTAssertTrue(timed.isHittable, "the return time's switch is out of reach")
        flip(timed)
        expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: timed)
        waitForExpectations(timeout: 10)
        // The time's row is below the switch, and drawn once it is near.
        let until = app.datePickers["mode.away.until"]
        reveal(until, in: app)
        XCTAssertTrue(until.waitForExistence(timeout: 10), "no time under the switch")
        shoot(app, "away-ax5")
        let window = app.windows.firstMatch.frame
        XCTAssertLessThanOrEqual(until.frame.maxX, window.maxX + 1, "the time runs off the screen: \(until.frame)")
        XCTAssertGreaterThanOrEqual(until.frame.minX, window.minX - 1, "the time runs off the screen: \(until.frame)")
        // Home again, for the next test.
        reveal(home, in: app, up: true)
        home.tap()
        expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: home)
        waitForExpectations(timeout: 10)
    }

    /// A switch in a list row takes its tap on the switch itself.
    @MainActor
    private func flip(_ toggle: XCUIElement) {
        let knob = toggle.switches.firstMatch
        if knob.exists { knob.tap() } else { toggle.tap() }
    }

    /// Plan's mode row, once the box has spoken: the row rests until then.
    @MainActor
    private func planMode(_ app: XCUIApplication) -> XCUIElement {
        let tab = app.buttons["tab.plan"]
        XCTAssertTrue(tab.waitForExistence(timeout: 10))
        Thread.sleep(forTimeInterval: 3)
        tab.tap()
        let mode = app.buttons["plan.mode"]
        XCTAssertTrue(mode.waitForExistence(timeout: 5))
        return mode
    }

    /// Scrolls the mode sheet a little at a time until a row is drawn and
    /// its middle, where a tap lands, clears the receipt bar at its foot,
    /// or, going up, the bar at its head. The list draws a row only near
    /// the screen, so one below it does not exist yet. Short, slow drags
    /// keep the other rows in place.
    @MainActor
    private func reveal(_ row: XCUIElement, in app: XCUIApplication, up: Bool = false) {
        let window = app.windows.firstMatch.frame
        let list = app.collectionViews.firstMatch
        // Far off, at the largest text on a small phone: whole swipes
        // until the list has drawn it.
        for _ in 0..<16 where !row.exists {
            if up { list.swipeDown() } else { list.swipeUp() }
            Thread.sleep(forTimeInterval: 0.4)
        }
        for _ in 0..<14 {
            if row.exists {
                let mid = row.frame.midY
                if !up, mid <= window.maxY - 100 { break }
                if up, mid >= window.minY + 140, row.isHittable { break }
            }
            let from = CGVector(dx: 0.5, dy: up ? 0.4 : 0.8)
            let to = CGVector(dx: 0.5, dy: up ? 0.7 : 0.5)
            list.coordinate(withNormalizedOffset: from)
                .press(forDuration: 0.1, thenDragTo: list.coordinate(withNormalizedOffset: to), withVelocity: .slow, thenHoldForDuration: 0.3)
            Thread.sleep(forTimeInterval: 0.6)
        }
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        let picture = app.screenshot()
        let shot = XCTAttachment(screenshot: picture)
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
        if let dir = ProcessInfo.processInfo.environment["FTW_AWAY_SHOTS"], !dir.isEmpty {
            try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
            try? picture.pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
        }
    }
}
