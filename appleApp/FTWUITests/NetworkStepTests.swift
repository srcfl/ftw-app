import XCTest

/// A new box with no network gets one before it pairs: the iPhone's Wi-Fi,
/// one typed, or a cable. The pretend box (`-FTWNearby offline`) has no
/// network until it is given one; it refuses the password `wrong password`.
/// It hands over no pairing link, so once online the next step stops at
/// the box's answer, which is where the passkey would follow.
final class NetworkStepTests: XCTestCase {
    @MainActor
    func testABoxWithNoNetworkGetsTheIPhonesWiFiThenConnects() throws {
        let app = launch()
        try connect(app)

        // The box says what it needs, and one prominent action shares the
        // iPhone's Wi-Fi; typing a network and a cable are the quiet ways.
        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 10))
        XCTAssertEqual(share.label, "Dela Wi-Fi")
        XCTAssertTrue(share.isHittable)
        XCTAssertEqual(app.buttons["pair.typeWifi"].label, "Välj ett nätverk")
        XCTAssertEqual(app.buttons["pair.cable"].label, "Använd kabel")
        XCTAssertFalse(app.buttons["pair.primary"].exists, "Connect stays while the box has no network")
        XCTAssertTrue(nearby(app).label.contains("Boxen behöver Wi-Fi för att ansluta. Dela iPhonens Wi-Fi med den."), nearby(app).label)
        shoot(app, "network-share")

        share.tap()
        XCTAssertTrue(app.buttons["pair.stopWaiting"].waitForExistence(timeout: 5))
        XCTAssertTrue(nearby(app).label.contains("Ansluter till Wi-Fi…"), nearby(app).label)
        shoot(app, "network-joining")

        // Online, it goes on to pair by itself: the box is asked for its link.
        XCTAssertTrue(app.staticTexts["Boxen svarade inte. Håll dig nära den och försök igen."].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["pair.shareWifi"].exists)
        XCTAssertTrue(app.buttons["pair.primary"].exists)
    }

    @MainActor
    func testATypedNetworkWithAWrongPasswordSaysSoThenJoins() throws {
        let app = launch()
        try connect(app)
        let type = app.buttons["pair.typeWifi"]
        XCTAssertTrue(type.waitForExistence(timeout: 10))
        type.tap()

        let name = app.textFields["pair.wifiName"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        let join = app.buttons["pair.joinWifi"]
        XCTAssertEqual(join.label, "Anslut till nätverket")
        XCTAssertFalse(join.isEnabled, "a network with no name can be joined")
        XCTAssertEqual(app.buttons["pair.shareInstead"].label, "Dela iPhonens Wi-Fi")
        name.typeText("Orion")
        let password = app.textFields["pair.wifiPassword"]
        password.tap()
        password.typeText("wrong password")
        shoot(app, "network-typed")
        join.tap()

        let refused = app.staticTexts["Nätverket godtog inte lösenordet. Kontrollera det och försök igen."]
        XCTAssertTrue(refused.waitForExistence(timeout: 10))
        // The form stays, with the name kept, for another try, and iOS does
        // not take the network's password for a login to save.
        XCTAssertTrue(app.textFields["pair.wifiName"].exists)
        XCTAssertEqual(app.textFields["pair.wifiName"].value as? String, "Orion")
        XCTAssertFalse(app.staticTexts["Save Password?"].exists)
        XCTAssertFalse(app.staticTexts["Spara lösenord?"].exists)
        shoot(app, "network-wrong-password")

        XCTAssertEqual(password.value as? String, "wrong password")
        password.tap()
        password.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20) + "correct horse")
        app.buttons["pair.joinWifi"].tap()
        XCTAssertTrue(app.staticTexts["Boxen svarade inte. Håll dig nära den och försök igen."].waitForExistence(timeout: 15))
        XCTAssertFalse(app.textFields["pair.wifiName"].exists)
    }

    /// iOS that cannot share (as here, a simulator, or outside the EU)
    /// leaves the form, said once.
    @MainActor
    func testAnIPhoneThatCannotShareOffersTheForm() throws {
        let app = launch(share: "unavailable")
        try connect(app)
        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 10))
        share.tap()
        XCTAssertTrue(app.staticTexts["Den här iPhonen kan inte dela sitt Wi-Fi här. Välj ett nätverk och skriv in lösenordet."].waitForExistence(timeout: 10))
        XCTAssertTrue(app.textFields["pair.wifiName"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["pair.shareInstead"].exists, "offers a share that cannot work")
        XCTAssertTrue(app.buttons["pair.joinWifi"].exists)
    }

    /// A cable is waited for; the owner can stop waiting and choose again.
    @MainActor
    func testWaitingForACableCanBeStopped() throws {
        let app = launch()
        try connect(app)
        let cable = app.buttons["pair.cable"]
        XCTAssertTrue(cable.waitForExistence(timeout: 10))
        cable.tap()
        let stop = app.buttons["pair.stopWaiting"]
        XCTAssertTrue(stop.waitForExistence(timeout: 5))
        XCTAssertTrue(nearby(app).label.contains("Sätt en nätverkskabel i boxen. Den ansluter av sig själv."), nearby(app).label)
        shoot(app, "network-cable")
        stop.tap()
        XCTAssertTrue(app.buttons["pair.shareWifi"].waitForExistence(timeout: 5))
    }

    // MARK: -

    /// Discover starts the look; the box iOS's card hands over goes on by
    /// itself, to the network step: no Connect to tap.
    @MainActor
    private func connect(_ app: XCUIApplication) throws {
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        discover.tap()
        XCTAssertTrue(nearby(app).waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["pair.primary"].exists, "Connect offered for a box that goes on by itself")
    }

    @MainActor
    private func nearby(_ app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)["pair.nearby"].firstMatch
    }

    @MainActor
    private func launch(share: String = "shared") -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWNearby", "offline", "-FTWNearbyShare", share,
                               "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"]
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
