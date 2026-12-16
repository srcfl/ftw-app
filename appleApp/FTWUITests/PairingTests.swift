import XCTest

/// The pairing screen. A phone with no home opens on a start screen with
/// one button, Discover FTW box, and nothing looks before it is tapped. Then
/// it looks for a new box beside it over Bluetooth, and offers nothing else;
/// a look that sees no box ends at the start screen again. The box iOS's
/// card hands over connects without another tap; Connect is there only once
/// that stopped.
/// The simulator has no Bluetooth, so a pretend box stands in
/// (`-FTWNearby found`, `none` or `again`); it hands over no pairing link,
/// so its connecting stops at "did not answer", with Connect to try again.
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

    /// The start screen: one button, and nothing looks until it is tapped,
    /// though the pretend box is in range from the start.
    @MainActor
    func testTheStartScreenWaitsForDiscover() throws {
        let app = launch(nearby: "found", appearance: "Dark", text: "UICTContentSizeCategoryL")
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        XCTAssertEqual(discover.label, "Hitta FTW-box")
        XCTAssertTrue(discover.isHittable)
        XCTAssertTrue(app.windows.firstMatch.frame.contains(discover.frame))
        // The ring and the button under it stand in the middle of the
        // screen: 127 points of ring, a gap of 54, then the button.
        let window = app.windows.firstMatch.frame
        let block = (discover.frame.minY - 181 + discover.frame.maxY) / 2
        XCTAssertEqual(block, window.midY, accuracy: 30, "the start is not in the middle of the screen")
        XCTAssertEqual(discover.frame.midX, window.midX, accuracy: 2)
        // The terms are accepted at this first tap, and read from here.
        XCTAssertTrue(app.descendants(matching: .any)["pair.terms"].firstMatch.exists, "no terms under Discover")
        Thread.sleep(forTimeInterval: 4)
        XCTAssertFalse(app.descendants(matching: .any)["pair.nearby"].firstMatch.exists, "a box came on show before Discover")
        XCTAssertFalse(app.descendants(matching: .any)["pair.looking"].firstMatch.exists, "the app looked before Discover")
        XCTAssertTrue(discover.exists)
        checkNothingElseIsOffered(app, atTheStart: true)
        shoot(app, "pair-start")
    }

    /// A look that sees no box ends at the start screen again, with no word
    /// of failure. The second look finds the box.
    /// Bluetooth switched off is no dead end: the sentence, and Back to the
    /// start, where Discover looks again once it is on.
    @MainActor
    func testBluetoothOffSaysSoAndHasAWayBack() throws {
        let app = launch(nearby: "off", appearance: "Dark", text: "UICTContentSizeCategoryL")
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        discover.tap()
        let trouble = app.staticTexts["pair.trouble"]
        XCTAssertTrue(trouble.waitForExistence(timeout: 10))
        XCTAssertEqual(trouble.label, "Slå på Bluetooth för att hitta en ny box nära dig.")
        let back = app.buttons["pair.back"]
        XCTAssertTrue(back.waitForExistence(timeout: 5))
        let picture = app.screenshot()
        Shots.keep(picture, as: "bluetooth-off")
        let shot = XCTAttachment(screenshot: picture)
        shot.name = "bluetooth-off"
        shot.lifetime = .keepAlways
        add(shot)
        back.tap()
        XCTAssertTrue(discover.waitForExistence(timeout: 5))
        XCTAssertFalse(trouble.exists)
        XCTAssertFalse(back.exists)
        // On again: the look finds the box.
        discover.tap()
        XCTAssertTrue(app.descendants(matching: .any)["pair.nearby"].firstMatch.waitForExistence(timeout: 10))
    }

    @MainActor
    func testALookThatSeesNoBoxComesBackToTheStart() throws {
        let app = launch(nearby: "again", appearance: "Dark", text: "UICTContentSizeCategoryL")
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        discover.tap()
        let looking = app.descendants(matching: .any)["pair.looking"].firstMatch
        XCTAssertTrue(looking.waitForExistence(timeout: 5))
        XCTAssertEqual(looking.label, "Letar efter din box. Håll iPhonen nära den.")
        XCTAssertFalse(discover.exists, "Discover offered while a look is under way")
        shoot(app, "pair-looking")

        // The look runs out after eight seconds: the start screen again.
        XCTAssertTrue(discover.waitForExistence(timeout: 15))
        XCTAssertFalse(app.staticTexts["Ingen box hittad"].exists)
        XCTAssertFalse(app.buttons["pair.primary"].exists)
        checkNothingElseIsOffered(app, atTheStart: true)

        // The pretend box turns up a moment into the second look, and goes
        // on by itself.
        discover.tap()
        let box = app.descendants(matching: .any)["pair.nearby"].firstMatch
        let found = NSPredicate(format: "label CONTAINS %@", "FTW-box hittad")
        XCTAssertEqual(XCTWaiter.wait(for: [expectation(for: found, evaluatedWith: box)], timeout: 10), .completed, box.label)
        XCTAssertFalse(discover.exists)
        XCTAssertTrue(app.buttons["pair.primary"].waitForExistence(timeout: 10))
    }

    @MainActor
    private func checkFound(appearance: String, text: String) throws {
        let originalAppearance = XCUIDevice.shared.appearance
        XCUIDevice.shared.appearance = appearance == "Dark" ? .dark : .light
        defer { XCUIDevice.shared.appearance = originalAppearance }
        let app = launch(nearby: "found", appearance: appearance, text: text)
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        discover.tap()
        // The box is found and connects by itself, with no tap. The pretend
        // box hands over no link, so that ends in "did not answer", and
        // Connect, the one prominent action, tries again.
        let box = app.descendants(matching: .any)["pair.nearby"].firstMatch
        XCTAssertTrue(box.waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Boxen svarade inte. Håll dig nära den och försök igen."].waitForExistence(timeout: 10))
        XCTAssertTrue(box.label.contains("FTW-box hittad"), box.label)
        XCTAssertTrue(box.label.contains("FTW-7K2P"), box.label)
        XCTAssertFalse(discover.exists)
        checkNothingElseIsOffered(app)
        let connect = app.buttons["pair.primary"]
        XCTAssertTrue(connect.waitForExistence(timeout: 10))
        XCTAssertEqual(connect.label, "Anslut den här boxen")
        XCTAssertTrue(connect.isHittable)
        XCTAssertTrue(app.windows.firstMatch.frame.contains(connect.frame))
        XCTAssertEqual(app.buttons.matching(identifier: "pair.primary").count, 1, "more than one prominent action")
        shoot(app, "pair-found-\(appearance)-\(text)")
    }

    /// No QR, no pairing code, no picture and no guide: the search is the
    /// whole screen, over the line that leads to About FTW. The start alone
    /// offers the demo, for whoever has no box; past it the demo is gone.
    @MainActor
    private func checkNothingElseIsOffered(_ app: XCUIApplication, atTheStart: Bool = false) {
        for gone in ["pair.enterCode", "pair.picture", "pair.start", "pair.code", "pair.address"] {
            XCTAssertFalse(app.descendants(matching: .any)[gone].exists, "\(gone) is still on the pairing screen")
        }
        for label in ["Skanna QR-koden", "Ange parkod"] {
            XCTAssertFalse(app.buttons[label].exists, "\(label) is still on the pairing screen")
        }
        XCTAssertEqual(app.buttons["pair.demo"].exists, atTheStart, "the demo belongs on the start screen and nowhere else")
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

    /// The way in without a box: the stores' reviewers have none, and
    /// `store/review-notes.txt` sends them here.
    @MainActor
    func testTheStartOffersTheDemoAndItOpensOnThePowerFlow() {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWStartOver", "YES", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 20))
        let demo = app.buttons["pair.demo"]
        XCTAssertTrue(demo.waitForExistence(timeout: 5), "no demo on the start screen")
        XCTAssertEqual(demo.label, "Try the live demo")
        let start = XCTAttachment(screenshot: app.screenshot()); start.name = "start"; start.lifetime = .keepAlways; add(start)
        demo.tap()
        XCTAssertTrue(app.descendants(matching: .any)["now.node.grid"].firstMatch.waitForExistence(timeout: 30), "the demo did not open on the power flow")
        let home = XCTAttachment(screenshot: app.screenshot()); home.name = "demo"; home.lifetime = .keepAlways; add(home)
    }
}
