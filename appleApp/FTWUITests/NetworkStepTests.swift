import XCTest

/// A new box with no network gets one before it pairs: the iPhone's Wi-Fi,
/// one typed, or a cable. iOS is asked to share at once, with no tap of the
/// app's before its own; the app's own step shows when that is turned down
/// or cannot be. The pretend box (`-FTWNearby offline`) has no network until
/// it is given one; it refuses the password `wrong password`. It hands over
/// no pairing link, so once online the next step stops at the box's answer,
/// which is where the passkey would follow.
final class NetworkStepTests: XCTestCase {
    @MainActor
    func testABoxWithNoNetworkGetsTheIPhonesWiFiWithoutATap() throws {
        let app = launch()
        try connect(app)

        // Found, then iOS shares the Wi-Fi by itself and the box joins:
        // each said under its own headline, with no button of the app's.
        wait(app, says: "Ansluter till Wi-Fi…")
        XCTAssertTrue(nearby(app).label.contains("Det tar några sekunder."), nearby(app).label)
        XCTAssertTrue(app.buttons["pair.stopWaiting"].exists)
        XCTAssertFalse(app.buttons["pair.shareWifi"].exists, "Share Wi-Fi offered though iOS was asked already")
        shoot(app, "network-joining")
        wait(app, says: "Ansluten till Wi-Fi")
        XCTAssertFalse(app.buttons["pair.primary"].exists, "Connect offered while the screen says the box is online")
        shoot(app, "network-joined")
        wait(app, says: "Säkra din box")
        XCTAssertTrue(nearby(app).label.contains("En passkey släpper bara in den här iPhonen."), nearby(app).label)

        // The pretend box hands over no link: the reason, and Connect.
        XCTAssertTrue(app.staticTexts["Boxen svarade inte. Håll dig nära den och försök igen."].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["pair.shareWifi"].exists)
        XCTAssertTrue(app.buttons["pair.primary"].exists)
        XCTAssertFalse(nearby(app).label.contains("Redo att ansluta"), "ready to connect beside a reason why not")
    }

    @MainActor
    func testATypedNetworkWithAWrongPasswordSaysSoThenJoins() throws {
        // The owner said no to sharing: the step is the app's own, with
        // nothing said in an error's voice.
        let app = launch(share: "declined")
        try connect(app)
        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 10))
        XCTAssertEqual(share.label, "Dela Wi-Fi")
        XCTAssertTrue(nearby(app).label.contains("Anslut boxen till Wi-Fi"), nearby(app).label)
        XCTAssertTrue(nearby(app).label.contains("Dela iPhonens Wi-Fi med den."), nearby(app).label)
        XCTAssertFalse(app.staticTexts["Wi-Fi delades inte. Dela det, eller välj ett nätverk och skriv in lösenordet."].exists)
        XCTAssertEqual(app.buttons["pair.cable"].label, "Använd kabel")
        shoot(app, "network-share")
        let type = app.buttons["pair.typeWifi"]
        XCTAssertEqual(type.label, "Skriv ett nätverk")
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
    /// leaves the form, by itself and with no reason to read.
    @MainActor
    func testAnIPhoneThatCannotShareOffersTheForm() throws {
        let app = launch(share: "unavailable")
        try connect(app)
        XCTAssertTrue(app.textFields["pair.wifiName"].waitForExistence(timeout: 10))
        XCTAssertTrue(nearby(app).label.contains("Skriv nätverkets namn och lösenord."), nearby(app).label)
        XCTAssertFalse(app.staticTexts["Den här iPhonen kan inte dela sitt Wi-Fi här. Välj ett nätverk och skriv in lösenordet."].exists)
        XCTAssertFalse(app.buttons["pair.shareInstead"].exists, "offers a share that cannot work")
        XCTAssertTrue(app.buttons["pair.joinWifi"].exists)
    }

    /// A cable is waited for; the owner can stop waiting and choose again.
    @MainActor
    func testWaitingForACableCanBeStopped() throws {
        let app = launch(share: "declined")
        try connect(app)
        let cable = app.buttons["pair.cable"]
        XCTAssertTrue(cable.waitForExistence(timeout: 10))
        cable.tap()
        let stop = app.buttons["pair.stopWaiting"]
        XCTAssertTrue(stop.waitForExistence(timeout: 5))
        XCTAssertTrue(nearby(app).label.contains("Sätt i en nätverkskabel"), nearby(app).label)
        XCTAssertTrue(nearby(app).label.contains("Boxen ansluter av sig själv."), nearby(app).label)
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
        // The words come as the mark has drawn itself.
        wait(app, says: "FTW-box hittad")
        XCTAssertFalse(app.buttons["pair.primary"].exists, "Connect offered for a box that goes on by itself")
    }

    /// Waits until the words under the mark hold `words`.
    @MainActor
    private func wait(_ app: XCUIApplication, says words: String, file: StaticString = #filePath, line: UInt = #line) {
        let box = nearby(app)
        let end = Date().addingTimeInterval(15)
        while Date() < end {
            if box.exists, box.label.contains(words) { return }
            Thread.sleep(forTimeInterval: 0.05)
        }
        XCTFail("never said \(words): \(box.exists ? box.label : "no box")", file: file, line: line)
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
