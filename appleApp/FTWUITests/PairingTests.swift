import XCTest

/// The pairing screen. A phone with no home opens on a start screen with
/// one button, Discover FTW box, and nothing looks before it is tapped. Then
/// it looks for a new box beside it over Bluetooth, and offers nothing else;
/// a look that sees no box ends at the start screen again. The box iOS's
/// card hands over connects without another tap; Connect is there only once
/// that stopped.
///
/// Further down the start one row leads a box that is already set up to the
/// camera, and from there to the typed code, a pasted link and a picture. A
/// link from outside asks "Connect this box?" and pairs nothing by itself.
/// The simulator has no camera, so its frame says so; on a phone the test
/// waits for the camera's picture.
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
        // The ring, the button and the terms under it stand in the middle
        // of the room over the row: 127 points of ring, a gap of 54, then
        // the button, and 27 points to the terms' foot.
        let window = app.windows.firstMatch.frame
        let row = app.buttons["pair.scan"]
        XCTAssertTrue(row.exists, "no way in for a box that is already set up")
        let block = (discover.frame.minY - 181 + discover.frame.maxY + 27) / 2
        XCTAssertEqual(block, (window.minY + 59 + row.frame.minY) / 2, accuracy: 30, "the start is not in the middle of its room")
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

    /// The search is the whole screen, over the line that leads to About
    /// FTW. The start alone offers the other ways: one row to the camera,
    /// for a box that is already set up, and the demo, for whoever has none.
    @MainActor
    private func checkNothingElseIsOffered(_ app: XCUIApplication, atTheStart: Bool = false) {
        for gone in ["pair.enterCode", "pair.picture", "pair.start", "pair.code", "pair.address"] {
            XCTAssertFalse(app.descendants(matching: .any)[gone].exists, "\(gone) is still on the pairing screen")
        }
        XCTAssertEqual(app.buttons["pair.scan"].exists, atTheStart, "the row for a box already set up belongs on the start screen and nowhere else")
        XCTAssertEqual(app.buttons["pair.demo"].exists, atTheStart, "the demo belongs on the start screen and nowhere else")
        XCTAssertTrue(app.buttons["Om FTW"].exists, "the way to About FTW is gone")
    }

    /// The row is easy to see and to hit: as wide as the page, at least 72
    /// points tall, its words the size of the app's own text, and on the
    /// screen under Discover without a scroll.
    @MainActor
    func testABoxAlreadySetUpHasItsOwnRow() throws {
        for (appearance, text) in [("Dark", "UICTContentSizeCategoryL"), ("Light", "UICTContentSizeCategoryL"), ("Dark", "UICTContentSizeCategoryAccessibilityXXXL")] {
            let app = launch(nearby: "found", appearance: appearance, text: text)
            let discover = app.buttons["pair.discover"]
            guard discover.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
            let row = app.buttons["pair.scan"]
            XCTAssertTrue(row.waitForExistence(timeout: 5))
            XCTAssertEqual(row.label, "Har du redan en box?, Skanna QR-koden")
            let window = app.windows.firstMatch.frame
            XCTAssertGreaterThanOrEqual(row.frame.height, 72)
            XCTAssertGreaterThanOrEqual(row.frame.width, min(window.width - 44, 480))
            XCTAssertTrue(window.contains(row.frame))
            XCTAssertTrue(row.isHittable)
            XCTAssertGreaterThan(row.frame.minY, discover.frame.midY, "the row is not under Discover")
            keep(app, "way-1-start-\(appearance)-\(text.suffix(4))")
        }
    }

    /// The row opens the camera's frame with the other ways under it, and
    /// Back leads out again, from the typed code through the camera.
    @MainActor
    func testTheRowOpensTheCameraAndTheOtherWays() throws {
        let app = launch(nearby: "found", appearance: "Dark", text: "UICTContentSizeCategoryL")
        let row = app.buttons["pair.scan"]
        guard row.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        row.tap()
        answerCamera()
        let camera = app.descendants(matching: .any)["pair.camera"].firstMatch
        XCTAssertTrue(camera.waitForExistence(timeout: 5), "the camera's frame did not open")
        #if targetEnvironment(simulator)
        let shows = "none"
        #else
        let shows = "showing"
        #endif
        let value = NSPredicate(format: "value == %@", shows)
        XCTAssertEqual(XCTWaiter.wait(for: [expectation(for: value, evaluatedWith: camera)], timeout: 10), .completed, "the camera says \(camera.value ?? "nothing")")
        XCTAssertEqual(app.staticTexts["pair.title"].label, "Skanna QR-koden")
        XCTAssertGreaterThanOrEqual(camera.frame.height, 180)
        XCTAssertFalse(app.buttons["pair.discover"].exists)
        let window = app.windows.firstMatch.frame
        for way in ["pair.enterCode", "pair.picture"] {
            XCTAssertTrue(app.buttons[way].isHittable, way)
            XCTAssertTrue(window.contains(app.buttons[way].frame), way)
        }
        keep(app, "way-2-camera")

        app.buttons["pair.enterCode"].tap()
        let code = app.textFields["pair.code"]
        XCTAssertTrue(code.waitForExistence(timeout: 5))
        XCTAssertTrue(app.textFields["pair.address"].exists)
        XCTAssertFalse(app.buttons["pair.connectCode"].isEnabled, "nothing typed, and Connect is on")
        keep(app, "way-3-code")
        // A code no box has made: refused before anything is sent.
        code.tap()
        code.typeText("ABC")
        app.buttons["pair.connectCode"].tap()
        XCTAssertTrue(app.staticTexts["pair.problem"].waitForExistence(timeout: 5))
        keep(app, "way-4-wrong-code")

        app.buttons["pair.back"].tap()
        XCTAssertTrue(camera.waitForExistence(timeout: 5), "Back from the code does not lead to the camera")
        app.buttons["pair.back"].tap()
        XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 5), "Back from the camera does not lead to the start")
        XCTAssertFalse(app.staticTexts["pair.problem"].exists)
        // And Discover still finds the box.
        app.buttons["pair.discover"].tap()
        XCTAssertTrue(app.descendants(matching: .any)["pair.nearby"].firstMatch.waitForExistence(timeout: 10))
    }

    /// A whole link says where its box is: the address is not asked for.
    @MainActor
    func testAWholeLinkNeedsNoAddress() throws {
        let app = launch(nearby: "found", appearance: "Dark", text: "UICTContentSizeCategoryL")
        let row = app.buttons["pair.scan"]
        guard row.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        row.tap()
        answerCamera()
        XCTAssertTrue(app.staticTexts["pair.title"].waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 0.5)
        app.buttons["pair.enterCode"].tap()
        let code = app.textFields["pair.code"]
        XCTAssertTrue(code.waitForExistence(timeout: 5))
        XCTAssertTrue(app.textFields["pair.address"].exists)
        code.tap()
        code.typeText(Self.link)
        XCTAssertTrue(app.textFields["pair.address"].waitForNonExistence(timeout: 5), "a whole link still asks for an address")
        XCTAssertTrue(app.buttons["pair.connectCode"].isEnabled)
        keep(app, "way-5-link")
    }

    /// A link the iPhone Camera opened is shown as an offer, with Connect
    /// and Not now; it is not let go, and it pairs nothing by itself.
    @MainActor
    func testALinkFromOutsideAsksBeforeItConnects() throws {
        for appearance in ["Dark", "Light"] {
            let app = launch(nearby: "found", appearance: appearance, text: "UICTContentSizeCategoryL", more: ["-FTWStartOver", "YES", "-FTWPairLink", Self.link])
            let offer = app.descendants(matching: .any)["pair.offer"].firstMatch
            XCTAssertTrue(offer.waitForExistence(timeout: 10), "the link was let go")
            XCTAssertTrue(offer.label.contains("Anslut den här boxen?"), offer.label)
            let connect = app.buttons["pair.primary"]
            XCTAssertEqual(connect.label, "Anslut den här boxen")
            XCTAssertTrue(connect.isHittable)
            XCTAssertTrue(app.descendants(matching: .any)["pair.terms"].firstMatch.exists, "no terms where the link connects")
            XCTAssertFalse(app.buttons["pair.discover"].exists)
            Thread.sleep(forTimeInterval: 3)
            XCTAssertTrue(connect.exists, "the link went on by itself")
            keep(app, "way-6-offer-\(appearance)")
            app.buttons["pair.notNow"].tap()
            XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 5), "Not now does not lead to the start")
            XCTAssertFalse(offer.exists)
        }
    }

    /// Pair a home, in Settings, opens the same start over the home that is
    /// open, here the demo, with Back to it and no second demo on offer.
    @MainActor
    func testPairAHomeInSettingsOpensTheStart() {
        let app = launch(nearby: "found", appearance: "Dark", text: "UICTContentSizeCategoryL", more: ["-FTWStartOver", "YES"])
        let demo = app.buttons["pair.demo"]
        XCTAssertTrue(demo.waitForExistence(timeout: 10))
        demo.tap()
        let settings = app.buttons["Inställningar"]
        XCTAssertTrue(settings.waitForExistence(timeout: 30))
        settings.tap()
        let pair = app.buttons["Parkoppla ett hem"]
        for _ in 0..<5 where !pair.isHittable { app.swipeUp() }
        pair.tap()
        XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 10), "no Discover behind Pair a home")
        XCTAssertTrue(app.buttons["pair.scan"].isHittable, "no way in by QR behind Pair a home")
        XCTAssertFalse(demo.exists)
        keep(app, "way-8-pair-a-home")
        app.buttons["pair.back"].tap()
        XCTAssertTrue(settings.waitForExistence(timeout: 10), "Back does not lead to the home")
        XCTAssertFalse(app.buttons["pair.discover"].exists)
    }

    /// Broken on purpose: the app's own start, with what was wrong.
    @MainActor
    func testALinkThatIsNoPairingCodeSaysSo() {
        let app = launch(nearby: "found", appearance: "Dark", text: "UICTContentSizeCategoryL", more: ["-FTWStartOver", "YES", "-FTWPairLink", "https://app.ftw.energy/p#v3.broken"])
        XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Länken är ingen FTW-kod för parkoppling."].exists)
        XCTAssertTrue(app.buttons["pair.scan"].isHittable)
        keep(app, "way-7-broken-link")
    }

    /// The vector the parsers are tested with: no box has this key.
    private static let link = "https://app.ftw.energy/p#v3.AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE.AgICAgICAgICAgICAgICAg.MTAuMC4wLjI6ODA4MA.AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM.Zmp6eXI2N2J1enB5bmNxbWpsaXdnZXp2ZGU"

    /// iOS asks for the camera once on a phone; the simulator never does.
    @MainActor
    private func answerCamera() {
        #if !targetEnvironment(simulator)
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for yes in ["Tillåt", "Allow", "OK"] where system.buttons[yes].waitForExistence(timeout: 2) {
            system.buttons[yes].tap()
            return
        }
        #endif
    }

    @MainActor
    private func keep(_ app: XCUIApplication, _ name: String) {
        Thread.sleep(forTimeInterval: 0.6)
        Shots.keep(app.screenshot(), as: name)
        shoot(app, name)
    }

    @MainActor
    private func launch(nearby: String, appearance: String, text: String, more: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        // The app opens dark by its own setting; the test picks the look.
        app.launchArguments = ["-FTWNearby", nearby,
                               "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE",
                               "-UIPreferredContentSizeCategoryName", text,
                               "-appearance", appearance == "Dark" ? "dark" : "light"] + more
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
