import XCTest

/// The pairing screen. A phone with no home looks for a new box beside it
/// over Bluetooth, and offers nothing else. The simulator has no Bluetooth,
/// so a pretend box stands in (`-FTWNearby found`, `none` or `again`).
final class PairingTests: XCTestCase {
    @MainActor
    func testABoxBesideThePhoneComesOnShow() throws {
        try checkFound(appearance: "Dark", text: "UICTContentSizeCategoryL")
    }

    @MainActor
    func testABoxBesideThePhoneInLightMode() throws {
        try checkFound(appearance: "Light", text: "UICTContentSizeCategoryL")
    }

    @MainActor
    func testABoxBesideThePhoneAtTheLargestTextSize() throws {
        try checkFound(appearance: "Dark", text: "UICTContentSizeCategoryAccessibilityXXXL")
    }

    /// A look that sees no box says so and offers one thing: to look again.
    /// The second look finds the box.
    @MainActor
    func testNoBoxThenLookingAgainFindsIt() throws {
        let app = launch(nearby: "again", appearance: "Dark", text: "UICTContentSizeCategoryL")
        let looking = app.descendants(matching: .any)["pair.looking"].firstMatch
        guard looking.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        XCTAssertEqual(looking.label, "Letar efter en ny box nära dig")
        XCTAssertFalse(app.buttons["pair.again"].exists, "asked to look again while the first look was under way")
        shoot(app, "pair-looking")

        // The look runs out after eight seconds.
        let again = app.buttons["pair.again"]
        XCTAssertTrue(again.waitForExistence(timeout: 15))
        XCTAssertEqual(again.label, "Leta igen")
        XCTAssertTrue(again.isHittable)
        XCTAssertTrue(app.windows.firstMatch.frame.contains(again.frame))
        XCTAssertEqual(app.descendants(matching: .any)["pair.nothing"].firstMatch.label, "Ingen box hittad")
        XCTAssertFalse(app.buttons["pair.primary"].exists)
        checkNothingElseIsOffered(app)
        shoot(app, "pair-nothing")

        // The pretend box turns up a moment into the second look.
        again.tap()
        let connect = app.buttons["pair.primary"]
        XCTAssertTrue(connect.waitForExistence(timeout: 10))
        XCTAssertTrue(connect.isHittable)
        XCTAssertFalse(app.buttons["pair.again"].exists)
    }

    @MainActor
    private func checkFound(appearance: String, text: String) throws {
        let originalAppearance = XCUIDevice.shared.appearance
        XCUIDevice.shared.appearance = appearance == "Dark" ? .dark : .light
        defer { XCUIDevice.shared.appearance = originalAppearance }
        let app = launch(nearby: "found", appearance: appearance, text: text)
        let connect = app.buttons["pair.primary"]
        guard connect.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        XCTAssertEqual(connect.label, "Anslut den här boxen")
        XCTAssertTrue(connect.isHittable)
        XCTAssertTrue(app.windows.firstMatch.frame.contains(connect.frame))
        XCTAssertEqual(app.buttons.matching(identifier: "pair.primary").count, 1, "more than one prominent action")
        let box = app.descendants(matching: .any)["pair.nearby"].firstMatch
        XCTAssertTrue(box.waitForExistence(timeout: 3))
        XCTAssertTrue(box.label.contains("FTW-box hittad"), box.label)
        XCTAssertTrue(box.label.contains("FTW-7K2P"), box.label)
        XCTAssertFalse(app.buttons["pair.again"].exists)
        checkNothingElseIsOffered(app)
        // The mark has drawn itself and the words have come.
        Thread.sleep(forTimeInterval: 2)
        shoot(app, "pair-found-\(appearance)-\(text)")
    }

    /// No QR, no pairing code, no picture, no demo and no guide: the search
    /// is the whole screen, over the line that leads to About FTW.
    @MainActor
    private func checkNothingElseIsOffered(_ app: XCUIApplication) {
        for gone in ["pair.enterCode", "pair.picture", "pair.demo", "pair.start", "pair.code", "pair.address"] {
            XCTAssertFalse(app.descendants(matching: .any)[gone].exists, "\(gone) is still on the pairing screen")
        }
        for label in ["Skanna QR-koden", "Ange parkod", "Prova demon"] {
            XCTAssertFalse(app.buttons[label].exists, "\(label) is still on the pairing screen")
        }
        XCTAssertTrue(app.buttons["Om FTW"].exists, "the way to About FTW is gone")
    }

    @MainActor
    private func launch(nearby: String, appearance: String, text: String) -> XCUIApplication {
        let app = XCUIApplication()
        // The app opens dark by its own setting; the test picks the look.
        app.launchArguments = ["-FTWNearby", nearby,
                               "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE",
                               "-UIPreferredContentSizeCategoryName", text,
                               "-appearance", appearance == "Dark" ? "dark" : "light"]
        app.launch()
        return app
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
